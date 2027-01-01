package com.cockpitlab.car;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.os.Process;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;

import com.cockpitlab.core.cam.Cams;
import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.droid.Decoder;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 摄像头画面的总管：自己一个线程、一套 OpenGL。一路摄像头只开一次，同一张画面分给几个去处：手机、小窗、设置页上的小图。
 * 环视的几路没有摄像头可开，收核心送来的 H.264，一路也只解一次。
 *
 * 去处那一头不取画面也不会卡住这里：交换画面不等待。界面线程只管递话，从不等这里。
 * 显卡和仪表系统合用，那边一出事，这个线程就可能一直等在显卡里。CarEyes 用 trouble() 看着，不行了就整个丢下，另起一套。
 */
final class Optics {
    /** 没人看了还留一会儿。环视的留久一点：隔几秒又打转向，马上就有画面，也少开一次解码器；这时半秒只解一张，不费什么 */
    private static final long LINGER = 2500, STAY = 8000;
    /** 这么久没有新的就当画面停了；安卓的摄像头这么久没有画面就重开 */
    private static final long QUIET = 1000, DEAD = 5000;
    /** 打不开的隔多久再试：安卓的摄像头、环视的解码器。一直不行就越试越慢 */
    private static final long AGAIN = 3000, SOON = 700, AGAIN_MOST = 30000;
    /** 叫解码器收，这么久还没收完就是卡住了。卡住了 JAMS 个就先不开新的，开了也是卡住 */
    private static final long LATE = 2000;
    private static final int JAMS = 3;
    /** 连着这么多次没有应声，就是卡住了，见 trouble */
    private static final int MUTE = 12;
    private static final int RECORDABLE = 0x3142;
    /** 拉直用的格子，横着几格、竖着几格 */
    private static final int NX = 32, NY = 24;

    /** 画面的一个去处。都在本线程上调用 */
    abstract static class Out {
        final Eyes.Look look;
        final int w, h;
        /** 两张之间至少隔多久，毫秒 */
        long gap;
        private long last;
        Surface surface;
        private EGLSurface egl;
        /** 圆角和边框，像素。0 就是不要 */
        float round, line;
        boolean dead;
        /** 已经说了不要，剩下的只是收尾，画不上去也不算出错。任何线程 */
        volatile boolean left;
        /** 要放进去的框比画面宽多少倍，见 Eyes.Look.corners */
        float wider = 1;
        /** 慢慢来就行。一路画面的几个去处都这样时，环视只解半秒一张的完整画面 */
        boolean slow;
        /** drawn 说够了，不是出错 */
        private boolean enough;
        /** 画面上的点各取原图哪里，放在显卡里 */
        private int grid;
        private boolean flat;

        Out(Eyes.Look look, int w, int h) { this.look = look; this.w = w; this.h = h; }

        /** 一张画好了，还没交换。返回 false 表示这个去处够了，可以收 */
        abstract boolean drawn(long ns);
        /** 打不开或者断了。返回 true 表示还想等它好 */
        abstract boolean failed(String why);
        /** 这个去处画不上去了，已经丢掉。还要的话得从头再来。任何线程 */
        abstract void broke(String why);
        /** 有一阵没有新画面了 */
        void quiet() { }
        void gone() { }
    }

    private final CameraManager cm;
    private final Eyes.Back back;
    private final HandlerThread thread = new HandlerThread("optics", Process.THREAD_PRIORITY_DISPLAY);
    final Handler h;
    private final Map<String, Feed> feeds = new HashMap<String, Feed>();
    /** 现在所有的去处 */
    private final List<Out> all = new CopyOnWriteArrayList<Out>();
    /** 从核心那边接着的画面 */
    private final List<Eyes.Watch> taps = new CopyOnWriteArrayList<Eyes.Watch>();
    /** 已经叫它收的解码器，收完的划掉 */
    private final List<Decoder> old = new ArrayList<Decoder>();
    private EGLDisplay dpy;
    private EGLContext ctx;
    private EGLConfig cfg;
    private EGLSurface idle;
    private int prog, pos, uv, box, mat, cells;
    private final float[] m = new float[16];
    private volatile boolean busy, over, heard = true;
    private volatile String sick;
    private int mute;

    Optics(CameraManager cm, Eyes.Back back) {
        this.cm = cm;
        this.back = back;
        thread.start();
        // 这里出了没料到的错，只换掉这一套，不连累整个进程
        h = new Handler(thread.getLooper()) {
            @Override public void dispatchMessage(Message x) {
                try { super.dispatchMessage(x); } catch (RuntimeException e) { if (sick == null) sick = "画摄像头的线程出错了：" + e; }
            }
        };
    }

    // ------------------------------------------------------------ 看着它，在界面线程上

    /** 手上有活，要一直看着 */
    boolean busy() { return busy; }

    /** 隔一会儿来问一次，问完就走，不等回话。不能用了就说为什么，好好的是 null。数次数不看钟：整台车机停顿一下不算 */
    String trouble() {
        if (sick != null) return sick;
        if (!heard) return ++mute < MUTE ? null : "画摄像头的线程卡住了";
        heard = false;
        mute = 0;
        h.post(() -> heard = true);
        return null;
    }

    /** 不用这一套了：核心那边的画面替它断开，不然那几路会一直当有人在看；再告诉所有的去处 */
    void lost(String why) {
        over = true;
        for (Eyes.Watch w : taps) w.close();
        for (Out o : all) if (!o.left) o.broke(why);
    }

    /** 线程还在。丢下以后还在，就是还卡着 */
    boolean alive() { return thread.isAlive(); }

    // ------------------------------------------------------------ 加去处、减去处，任何线程

    void add(final String cam, final Size size, final Out o) {
        busy = true;
        all.add(o);
        // 正好在丢下这一套的时候来的，当场说，不然谁也不会告诉它
        boolean ok = !over && h.post(() -> {
            if (o.dead || o.left || over) return;
            try { start(); }
            catch (RuntimeException e) { busy = !feeds.isEmpty(); drop(o); o.broke("画面处理开不起来：" + e.getMessage()); return; }
            Feed f = feed(cam, size);
            f.outs.add(o);
            f.joined();
            if (f.bad != null && !o.failed(f.bad)) { drop(o); f.outs.remove(o); }
            f.open();
            // 手上有刚到的画面就先放上去，不等下一张
            long now = SystemClock.uptimeMillis();
            if (f.seen > 0 && !f.quiet && now - f.seen < QUIET && f.outs.contains(o)) f.give(o, now);
        });
        if (!ok) o.broke("画面那边正在重新来");
    }

    /** 这一路马上就要看：先开起来。一会儿没有人来看，自己就关了 */
    void soon(final String cam, final Size size) {
        busy = true;
        h.post(() -> {
            if (over) return;
            try { start(); } catch (RuntimeException e) { busy = !feeds.isEmpty(); return; }
            Feed f = feed(cam, size);
            f.rush();
            f.open();
        });
    }

    private Feed feed(String cam, Size size) {
        Feed f = feeds.get(cam);
        if (f == null) feeds.put(cam, f = Cams.ring(cam) ? new Ring(cam, size) : new Camera(cam, size));
        f.used = SystemClock.uptimeMillis();
        // 又有人要看，就不用再等下一次重试了
        if (f.bad != null && f.used - f.failedAt > AGAIN) f.bad = null;
        busy = true;
        h.removeCallbacks(watch);
        h.postDelayed(watch, 300);
        return f;
    }

    void remove(final Out o) { wipe(o, 0, null); }

    /** 收之前先送几张全透明的。副屏上窗口直接没了的话，最后一张会一直留着 */
    void wipe(final Out o, final int n, final Runnable then) {
        o.left = true;
        final Runnable end = () -> {
            for (int i = 0; i < n && blank(o); i++) SystemClock.sleep(18);
            drop(o);
            leave(o);
            if (then != null) then.run();
        };
        // 这一套已经丢下、线程也走了，就当场收
        if (!h.post(end)) end.run();
    }

    private void leave(Out o) { for (Feed f : feeds.values()) f.leave(o); }

    /** 变成全透明的。在本线程上 */
    boolean blank(Out o) {
        if (o.egl == null || !EGL14.eglMakeCurrent(dpy, o.egl, o.egl, ctx)) return false;
        GLES20.glClearColor(0, 0, 0, 0);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        return EGL14.eglSwapBuffers(dpy, o.egl);
    }

    /** 都收掉，不等。线程正卡着的话，醒了再收 */
    void quit() {
        h.post(() -> {
            try {
                h.removeCallbacks(watch);
                for (Feed f : new ArrayList<Feed>(feeds.values())) { for (Out o : new ArrayList<Out>(f.outs)) drop(o); f.outs.clear(); f.close(); }
                feeds.clear();
            } finally { try { stop(); } finally { thread.quitSafely(); } }
        });
    }

    private void drop(Out o) {
        if (o.dead) return;
        o.dead = true;
        all.remove(o);
        off(o);
        o.gone();
    }

    /** 放开它的画布 */
    private void off(Out o) {
        if (dpy == null) return;
        EGL14.eglMakeCurrent(dpy, idle, idle, ctx);
        if (o.egl != null) EGL14.eglDestroySurface(dpy, o.egl);
        if (o.grid != 0) GLES20.glDeleteBuffers(1, new int[]{o.grid}, 0);
        o.egl = null;
        o.grid = 0;
    }

    /** 换一块画布接着画。then 里换 */
    void swap(final Out o, final Runnable then) { h.post(() -> { if (!o.dead) { off(o); then.run(); } }); }

    /** 没人看的关掉，断了流的说一声，打不开的过一会儿再试 */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            for (Feed f : new ArrayList<Feed>(feeds.values())) {
                if (f.outs.isEmpty()) {
                    if (now - f.used > f.stay()) { f.close(); feeds.remove(f.id); }
                    else if (now - f.used > QUIET) f.left();
                    continue;
                }
                if (f.bad != null) { if (now - f.failedAt > f.wait) { f.bad = null; f.open(); } continue; }
                long still = now - Math.max(f.seen, f.asked);
                if (still > DEAD && f.fails()) f.fail(f.seen == 0 ? "打开了，但一直没有画面" : "画面断了");
                else if (still > QUIET && f.seen > 0 && !f.quiet) { f.quiet = true; for (Out o : new ArrayList<Out>(f.outs)) o.quiet(); }
            }
            if (feeds.isEmpty()) busy = false; else h.postDelayed(this, 300);
        }
    };

    // ------------------------------------------------------------ 一路画面

    /** 画面从哪里来由下面两种各自去办，都送到 in 里 */
    private abstract class Feed {
        final String id;
        final Size size;
        final List<Out> outs = new ArrayList<Out>();
        SurfaceTexture st;
        Surface in;
        int name;
        boolean opening, quiet;
        /** 第几次打开。上一次的回话来晚了就不理 */
        int turn;
        long used, asked, seen, failedAt, wait;
        String bad;
        /** 来了几张还没取。攒了几张就只画最新的 */
        private int fresh;

        Feed(String id, Size size) { this.id = id; this.size = size; }

        abstract boolean running();
        abstract void begin(int me);
        /** 停掉来源。放开画布以后要做 then，任何线程 */
        abstract void end(Runnable then);
        /** 一直没有画面算不算坏了，要重开 */
        boolean fails() { return true; }
        /** 没人看了还留多久；头一次没成隔多久再试 */
        long stay() { return LINGER; }
        long again() { return AGAIN; }
        /** 多了一个去处，少了一个去处 */
        void joined() { }
        void left() { }
        /** 马上要看流畅的 */
        void rush() { }

        void leave(Out o) { if (outs.remove(o)) { used = SystemClock.uptimeMillis(); left(); } }

        void open() {
            if (running() || opening || bad != null) return;
            opening = true;
            quiet = false;
            seen = 0;
            fresh = 0;
            asked = SystemClock.uptimeMillis();
            try { ready(); } catch (RuntimeException e) { fail("画面处理出错了：" + e.getMessage()); }
        }

        private void ready() {
            final int me = ++turn;
            EGL14.eglMakeCurrent(dpy, idle, idle, ctx);
            int[] t = new int[1];
            GLES20.glGenTextures(1, t, 0);
            name = t[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            st = new SurfaceTexture(name);
            st.setDefaultBufferSize(size.getWidth(), size.getHeight());
            final Runnable take = () -> { if (me == turn) frame(); };
            st.setOnFrameAvailableListener(x -> { if (me == turn) { fresh++; h.removeCallbacks(take); h.post(take); } }, h);
            in = new Surface(st);
            begin(me);
        }

        void fail(String why) {
            boolean was = seen > 0;
            close();
            bad = why;
            // 一直打不开的，越试越慢，不和原厂的应用抢
            wait = was || wait == 0 ? again() : Math.min(AGAIN_MOST, wait * 2);
            failedAt = SystemClock.uptimeMillis();
            back.cam(id, why);
            for (Out o : new ArrayList<Out>(outs)) if (!o.failed(why)) { drop(o); outs.remove(o); }
        }

        void close() {
            turn++;
            opening = false;
            final Surface a = in;
            final SurfaceTexture b = st;
            final int t = name;
            in = null;
            st = null;
            name = 0;
            if (b != null) b.setOnFrameAvailableListener(null);
            final Runnable free = () -> { if (a != null) a.release(); if (b != null) b.release(); };
            end(() -> {
                // 画面线程已经走了，就在这里放
                if (!h.post(() -> {
                    free.run();
                    if (t != 0 && dpy != null) { EGL14.eglMakeCurrent(dpy, idle, idle, ctx); GLES20.glDeleteTextures(1, new int[]{t}, 0); }
                })) free.run();
            });
        }

        void first() { back.cam(id, null); }

        private void frame() {
            EGL14.eglMakeCurrent(dpy, idle, idle, ctx);
            try { for (; fresh > 0; fresh--) st.updateTexImage(); }
            catch (RuntimeException e) { fail("画面取不出来"); return; }
            long now = SystemClock.uptimeMillis();
            if (seen == 0) first();
            seen = now;
            quiet = false;
            for (Out o : new ArrayList<Out>(outs)) give(o, now);
        }

        void give(Out o, long now) {
            // 留 6 毫秒的余地，免得 30 帧的摄像头要 15 帧时忽快忽慢
            if (o.dead || o.left || now - o.last < o.gap - 6) return;
            o.last = now;
            boolean on;
            try { on = show(o, st.getTimestamp()); }
            catch (RuntimeException e) { on = false; }
            if (on) return;
            // 显卡重置过，手上这一套就全不能用了
            if (!o.enough && EGL14.eglGetError() == EGL14.EGL_CONTEXT_LOST && sick == null) sick = "显卡重置过";
            drop(o);
            leave(o);
            if (!o.enough && !o.left) o.broke("画面送不过去");
        }

        private boolean show(Out o, long ns) {
            if (o.egl == null) {
                EGLSurface e = o.surface == null ? EGL14.eglCreatePbufferSurface(dpy, cfg, new int[]{EGL14.EGL_WIDTH, o.w, EGL14.EGL_HEIGHT, o.h, EGL14.EGL_NONE}, 0)
                        : EGL14.eglCreateWindowSurface(dpy, cfg, o.surface, new int[]{EGL14.EGL_NONE}, 0);
                if (e == null || e == EGL14.EGL_NO_SURFACE) return false;
                o.egl = e;
            }
            if (!EGL14.eglMakeCurrent(dpy, o.egl, o.egl, ctx)) return false;
            // 那一头不取也不等它
            if (o.surface != null) EGL14.eglSwapInterval(dpy, 0);
            draw(o);
            if (!o.drawn(ns)) { o.enough = true; return false; }
            if (o.surface == null) return true;
            EGLExt.eglPresentationTimeANDROID(dpy, o.egl, ns);
            return EGL14.eglSwapBuffers(dpy, o.egl);
        }

        private void draw(Out o) {
            if (o.grid == 0) o.grid = lay(o);
            st.getTransformMatrix(m);
            GLES20.glViewport(0, 0, o.w, o.h);
            GLES20.glClearColor(0, 0, 0, 0);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glUseProgram(prog);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name);
            GLES20.glUniform4f(box, o.w, o.h, o.round, o.line);
            GLES20.glUniformMatrix4fv(mat, 1, false, m, 0);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, o.grid);
            GLES20.glEnableVertexAttribArray(pos);
            GLES20.glEnableVertexAttribArray(uv);
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 20, 0);
            GLES20.glVertexAttribPointer(uv, 3, GLES20.GL_FLOAT, false, 20, 8);
            if (o.flat) GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            else {
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, cells);
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, NX * NY * 6, GLES20.GL_UNSIGNED_SHORT, 0);
            }
        }

        /** 算好画面上每个点取原图哪里，交给显卡。每点五个数：画面上的 x、y，原图的 x、y，留多少。要读出来的上下倒着画：显卡读出来是从下往上的 */
        private int lay(Out o) {
            float[] g = back.mesh(id, o.look, o.wider, NX, NY), c = o.look.corners(o.wider);
            o.flat = g == null;
            int n = o.flat ? 1 : NX, k = o.flat ? 1 : NY, top = o.surface == null ? -1 : 1;
            FloatBuffer b = ByteBuffer.allocateDirect((n + 1) * (k + 1) * 20).order(ByteOrder.nativeOrder()).asFloatBuffer();
            for (int j = 0, a = 0; j <= k; j++) for (int i = 0; i <= n; i++, a++) {
                b.put(i * 2f / n - 1).put(top * (1 - j * 2f / k));
                if (o.flat) b.put(c[a * 2]).put(c[a * 2 + 1]).put(1); else b.put(g, a * 3, 3);
            }
            b.position(0);
            return buffer(GLES20.GL_ARRAY_BUFFER, b.capacity() * 4, b);
        }
    }

    private static int buffer(int kind, int bytes, java.nio.Buffer b) {
        int[] v = new int[1];
        GLES20.glGenBuffers(1, v, 0);
        GLES20.glBindBuffer(kind, v[0]);
        GLES20.glBufferData(kind, bytes, b, GLES20.GL_STATIC_DRAW);
        return v[0];
    }

    /** 安卓的一路摄像头 */
    private final class Camera extends Feed {
        private CameraDevice dev;

        Camera(String id, Size size) { super(id, size); }

        @Override boolean running() { return dev != null; }

        /** 本来就开着、有画面的，不会再报一次，这里补上，免得一直当成没开成 */
        @Override void joined() { if (dev != null && seen > 0) back.cam(id, null); }

        @SuppressLint("MissingPermission")
        @Override void begin(final int me) {
            try {
                cm.openCamera(id, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice d) {
                        if (me != turn) { d.close(); return; }
                        opening = false;
                        dev = d;
                        ask(me);
                    }
                    @Override public void onDisconnected(CameraDevice d) { d.close(); if (me == turn) fail("被别的应用占去了"); }
                    @Override public void onError(CameraDevice d, int code) { d.close(); if (me == turn) fail(say(code)); }
                }, h);
            } catch (CameraAccessException e) { fail(e.getReason() == CameraAccessException.CAMERA_IN_USE ? say(1) : e.getReason() == CameraAccessException.MAX_CAMERAS_IN_USE ? say(2) : e.getReason() == CameraAccessException.CAMERA_DISABLED ? say(3) : say(4)); }
            catch (SecurityException e) { fail("没有允许使用摄像头"); }
            catch (RuntimeException e) { fail("打不开：" + e.getMessage()); }
        }

        private void ask(final int me) {
            try {
                final CaptureRequest.Builder b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                b.addTarget(in);
                dev.createCaptureSession(Collections.singletonList(in), new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        if (me != turn || dev == null) return;
                        try { s.setRepeatingRequest(b.build(), null, h); }
                        catch (CameraAccessException | RuntimeException e) { fail("开始不了：" + e.getMessage()); }
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession s) { if (me == turn) fail("这一路的画面格式用不了"); }
                }, h);
            } catch (CameraAccessException | RuntimeException e) { fail("开始不了：" + e.getMessage()); }
        }

        @Override void end(Runnable then) {
            if (dev != null) { try { dev.close(); } catch (RuntimeException e) { /* 摄像头服务先没了 */ } }
            dev = null;
            then.run();
        }
    }

    /** 环视的一路：收核心送来的 H.264，自己解。断了由核心去重开，这里一直等着 */
    private final class Ring extends Feed {
        private Decoder tape;
        private Eyes.Watch from;
        /** 解码器连着坏了几次；坏的话已经告诉过核心，好了也要说一声 */
        private int bads;
        private boolean told, slow;

        Ring(String id, Size size) { super(id, size); }

        @Override boolean running() { return tape != null; }
        @Override boolean fails() { return false; }
        @Override long stay() { return STAY; }
        @Override long again() { return SOON; }

        @Override void begin(final int me) {
            int jams = 0;
            for (Iterator<Decoder> i = old.iterator(); i.hasNext(); ) {
                long t = i.next().closing();
                if (t < 0) i.remove(); else if (t > LATE) jams++;
            }
            if (jams >= JAMS) { fail("解码器卡住了，等它缓过来"); return; }
            final Decoder d = tape = new Decoder(in, size.getWidth(), size.getHeight(), bads > 1, null, new Decoder.Host() {
                @Override public void shown() { }
                @Override public void bad(final String why) { h.post(() -> { if (me == turn) ill(why); }); }
            });
            opening = false;
            slow = lazy();
            d.keys(slow);
            tap();
        }

        private void tap() {
            from = back.raw(id, tape);
            if (from == null) fail("环视摄像头已经关掉了"); else taps.add(from);
        }

        private void untap() {
            if (from == null) return;
            from.close();
            taps.remove(from);
            from = null;
        }

        /** 解码器不行了。卡住的多半是显卡里的那个，下一次直接换软件的 */
        private void ill(String why) {
            bads += tape.stuck() ? 2 : 1;
            fail(why);
        }

        @Override void fail(String why) {
            told = true;
            super.fail(why);
        }

        /** 几个去处都不着急 */
        private boolean lazy() {
            for (Out o : outs) if (!o.slow) return false;
            return !outs.isEmpty();
        }

        @Override void joined() { if (!lazy()) rush(); }

        /** 从手上这一组重新送一遍，不用等下一张完整的 */
        @Override void rush() {
            if (tape == null || !slow) return;
            slow = false;
            tape.keys(false);
            untap();
            tap();
        }

        @Override void left() { if (tape != null && !slow && (outs.isEmpty() || lazy())) tape.keys(slow = true); }

        @Override void first() { bads = 0; if (told) { told = false; back.cam(id, null); } }

        @Override void end(Runnable then) {
            untap();
            Decoder d = tape;
            tape = null;
            if (d == null) { then.run(); return; }
            d.close(then);
            old.add(d);
        }
    }

    private static String say(int code) {
        return code == 1 ? "被别的应用占着" : code == 2 ? "车机不让同时开这么多路" : code == 3 ? "系统不让用摄像头" : code == 5 ? "系统的摄像头服务出错了" : "摄像头出错了";
    }

    /** 在 drawn 里调用：把刚画好的读出来。b 是用来倒一下手的，w×h×4 大 */
    static Bitmap read(int w, int h, ByteBuffer b) {
        b.clear();
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b);
        b.rewind();
        Bitmap a = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        a.copyPixelsFromBuffer(b);
        return a;
    }

    // ------------------------------------------------------------ OpenGL

    private void start() {
        if (dpy != null) return;
        EGLDisplay d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2], n = new int[1];
        if (!EGL14.eglInitialize(d, v, 0, v, 1)) throw new IllegalStateException("EGL " + EGL14.eglGetError());
        EGLConfig[] c = new EGLConfig[1];
        int[] want = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT, RECORDABLE, 1, EGL14.EGL_NONE};
        if (!EGL14.eglChooseConfig(d, want, 0, c, 0, 1, n, 0) || n[0] < 1) {
            want[12] = EGL14.EGL_NONE;
            if (!EGL14.eglChooseConfig(d, want, 0, c, 0, 1, n, 0) || n[0] < 1) throw new IllegalStateException("没有合用的画面格式");
        }
        cfg = c[0];
        ctx = EGL14.eglCreateContext(d, cfg, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        idle = EGL14.eglCreatePbufferSurface(d, cfg, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        dpy = d;
        try {
            if (!EGL14.eglMakeCurrent(d, idle, idle, ctx)) throw new IllegalStateException("EGL " + EGL14.eglGetError());
            program();
        } catch (RuntimeException e) { stop(); throw e; }
    }

    private void stop() {
        EGLDisplay d = dpy;
        if (d == null) return;
        // 先记下没有了：线程走了以后，别的线程来收尾时就不会再去碰显卡
        dpy = null;
        EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (idle != null) EGL14.eglDestroySurface(d, idle);
        if (ctx != null) EGL14.eglDestroyContext(d, ctx);
        EGL14.eglReleaseThread();
    }

    private void program() {
        prog = GLES20.glCreateProgram();
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, "attribute vec2 a;attribute vec3 b;varying vec3 t;varying vec2 o;uniform vec4 s;uniform mat4 m;"
                + "void main(){gl_Position=vec4(a,0.,1.);t=vec3((m*vec4(b.x,1.-b.y,0.,1.)).xy,b.z);o=(a*.5+.5)*s.xy;}"));
        // 圆角外面和镜头看不到的地方透明，边上一圈浅灰。颜色已经乘过透明度
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec3 t;varying vec2 o;uniform samplerExternalOES i;uniform vec4 s;"
                + "void main(){vec3 c=texture2D(i,t.xy).rgb;float k=clamp(t.z,0.,1.);if(s.z>0.){vec2 q=abs(o-s.xy*.5)-s.xy*.5+s.z;float d=length(max(q,0.))+min(max(q.x,q.y),0.)-s.z;"
                + "k*=clamp(-d,0.,1.);c=mix(c,vec3(.72,.75,.78),clamp(d+s.w,0.,1.));}gl_FragColor=vec4(c*k,k);}"));
        GLES20.glLinkProgram(prog);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(prog));
        pos = GLES20.glGetAttribLocation(prog, "a");
        uv = GLES20.glGetAttribLocation(prog, "b");
        box = GLES20.glGetUniformLocation(prog, "s");
        mat = GLES20.glGetUniformLocation(prog, "m");
        ShortBuffer t = ByteBuffer.allocateDirect(NX * NY * 12).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
            int k = j * (NX + 1) + i, b = k + NX + 1;
            for (int z : new int[]{k, k + 1, b, b, k + 1, b + 1}) t.put((short) z);
        }
        t.position(0);
        cells = buffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, NX * NY * 12, t);
    }

    private static int shader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetShaderInfoLog(s));
        return s;
    }
}
