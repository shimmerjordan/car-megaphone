package com.car.talk.phone;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import com.car.talk.link.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * 车上摄像头的画面：几路画在一整块画布上，垫在网页下面。哪一路画在哪由网页说，名字、说明、按钮也是网页画的。
 *
 * 收画面是 {@link EyeLink} 的线程，解码一个线程（eye-dec），画一个线程（eye-gl）。怎么转、怎么翻、怎么拉直，照车机送来的表画，见 {@link EyeLink.Lay}。
 * 停住的画面会骗人，所以一停就涂黑，由网页写上原因。
 */
@SuppressLint("ViewConstructor")
final class EyeView extends SurfaceView implements SurfaceHolder.Callback, EyeLink.Ear, EyeTape.Host {
    /** say 是每个位置为什么没有画面，有画面的是空的；end 是车机说看不了，点一下才再试。在画的那个线程上叫 */
    interface Ear { void eye(JSONObject o); }

    /** 多久没有新画面就算停了；隔多久看一次；顺利播了这么久，解码器以前坏过几次就不算了 */
    private static final long STILL = 2500, LOOK = 500, STEADY = 10000;
    /** 截图：单独一路长边多少，几路拼在一起每一格多宽、多高 */
    private static final int LONG = 1280, TILE_W = 960, TILE_H = 720;

    /** 一个位置 */
    private static final class Cell {
        /** 拿着这个 Cell 用的：要看哪一路，正在用的解码器，解码要用的参数，连着坏了几次，这以前不再开 */
        String id = "";
        EyeTape tape;
        byte[] head;
        int bads;
        long wait;
        /** 出过画面的解码器。换了一路以后，上一路晚到的一张不能画出来 */
        EyeTape good;
        volatile Surface in;
        volatile String note = "", trouble = "";
        /** 下面都在画的那个线程上用。来了几张还没取；有没有画面；最近一张、头一张的时刻；停过 */
        int fresh, tex, grid, mesh, count, x, y, w, h;
        boolean live, still;
        long seen, since;
        float wide = 4 / 3f;
        SurfaceTexture st;
        final float[] m = new float[16];
    }

    private final EyeLink.Road road;
    private final Ear ear;
    private final Cell[] all = new Cell[EyeLink.MOST];
    private final HandlerThread gl = new HandlerThread("eye-gl", Process.THREAD_PRIORITY_DISPLAY), dec = new HandlerThread("eye-dec", Process.THREAD_PRIORITY_DISPLAY);
    private final Handler h, d;
    /** 拿着 this 用。want 是要看哪几路；resting 是切到后台、锁屏了 */
    private String[] want = {};
    private EyeLink link;
    private boolean resting, ready, over;
    /** 画不了了。关掉这一页再进来会重新开一套 */
    private volatile boolean sick;
    private volatile String line = "";
    private volatile boolean end;
    private String told = "";

    EyeView(Context c, EyeLink.Road road, Ear ear) {
        super(c);
        this.road = road;
        this.ear = ear;
        for (int i = 0; i < all.length; i++) all[i] = new Cell();
        gl.start();
        dec.start();
        d = new Handler(dec.getLooper());
        h = new Handler(gl.getLooper()) {
            /* 画的时候出了没料到的错，只是看不了画面，不能把整个软件带倒 */
            @Override public void dispatchMessage(Message m) {
                try { super.dispatchMessage(m); }
                catch (RuntimeException e) { if (!sick) sick(e); }
            }
        };
        getHolder().addCallback(this);
        h.post(new Runnable() { @Override public void run() {
            start();
            synchronized (EyeView.this) { ready = true; }
            go();
        } });
    }

    // ------------------------------------------------------------ 外面叫的，任何线程，不等

    /** 看哪几路。位置不能串，同一路一直放在同一个位置，不看的留空。tap 是人刚点的 */
    void watch(String[] ids, boolean tap) {
        EyeLink l;
        synchronized (this) { want = ids; l = link; }
        for (int i = 0; i < all.length; i++) {
            String id = i < ids.length ? ids[i] : "";
            Cell c = all[i];
            synchronized (c) {
                if (tap) c.wait = 0;
                if (c.id.equals(id)) continue;
                c.id = id;
                drop(c);
                c.note = c.trouble = "";
            }
        }
        if (tap && end) { end = false; line = "正在连接"; }
        if (l != null) l.watch(ids, tap); else go();
        tell();
    }

    /** 每个位置画在哪：x、y、宽、高，像素，从这块画布的左上角算。宽是 0 就不画 */
    void place(final int[][] at) {
        h.post(new Runnable() { @Override public void run() {
            for (int i = 0; i < all.length; i++) {
                int[] r = i < at.length ? at[i] : new int[4];
                all[i].x = r[0]; all[i].y = r[1]; all[i].w = r[2]; all[i].h = r[3];
            }
            draw.run();
        } });
    }

    /** 切到后台、锁屏：马上停，车机那边也就不录了。回来再接着看 */
    void rest(boolean yes) {
        synchronized (this) {
            if (resting == yes) return;
            resting = yes;
        }
        if (yes) halt(); else go();
    }

    /** 车机刚连上，别等下一次重连 */
    void again() {
        EyeLink l;
        synchronized (this) { l = link; }
        if (l != null) l.again();
    }

    /** 不看了，线程和显卡里的东西都收掉 */
    void quit() {
        synchronized (this) { over = true; }
        halt();
        /* 解码器都放开画布以后才能收画布 */
        d.post(new Runnable() { @Override public void run() {
            h.post(new Runnable() { @Override public void run() { try { stop(); } finally { gl.quitSafely(); } } });
            dec.quitSafely();
        } });
    }

    /** 把看得见的存成一张图：only 是只要第几个位置，-1 是几路拼在一起。没有画面返回 null。会等，不能在界面线程上 */
    Bitmap shot(final int only) throws IOException {
        FutureTask<Bitmap> t = new FutureTask<Bitmap>(new Callable<Bitmap>() { @Override public Bitmap call() { return snap(only); } });
        if (!h.post(t)) return null;
        try { return t.get(4, TimeUnit.SECONDS); }
        catch (Exception e) { Log.w("EyeView", "截不下来: " + e); throw new IOException("没截下来，再试一次"); }
    }

    private void sick(RuntimeException e) {
        Log.e("EyeView", "画不出来: " + e);
        sick = true;
        halt();
        line = "手机画不出画面，返回再进来试试";
        tell();
    }

    private void go() {
        EyeLink l;
        String[] ids;
        synchronized (this) {
            if (!ready || resting || over || sick || link != null || want.length == 0) return;
            link = l = new EyeLink(road, this);
            ids = want;
        }
        line = "正在连接";
        end = false;
        l.start(ids);
        h.removeCallbacks(look);
        h.postDelayed(look, LOOK);
        tell();
    }

    private void halt() {
        EyeLink l;
        synchronized (this) { l = link; link = null; }
        if (l != null) l.close();
        h.removeCallbacks(look);
        blank();
    }

    /** 几路都盖上，解码器也收掉：连接断了、停住了 */
    private void blank() {
        for (Cell c : all) synchronized (c) { drop(c); c.head = null; c.note = c.trouble = ""; }
        h.removeCallbacks(draw);
        h.post(draw);
    }

    /** 拿着 c 叫 */
    private static void drop(Cell c) {
        if (c.tape != null) c.tape.close();
        c.tape = c.good = null;
    }

    // ------------------------------------------------------------ 收到了什么，在 EyeLink 的线程上

    @Override public void line(String why, boolean end) {
        boolean cut = why.length() > 0 && line.length() == 0;
        line = why;
        this.end = end;
        if (cut || end) blank();
        tell();
    }

    @Override public void note(int i, String why) {
        if (why.equals(all[i].note)) return;
        all[i].note = why;
        tell();
    }

    @Override public void lay(final int i, final EyeLink.Lay l) { h.post(new Runnable() { @Override public void run() { grid(all[i], l); } }); }

    @Override public void film(int i, char kind, byte[] data, long us) {
        Cell c = all[i];
        EyeTape t;
        synchronized (c) {
            synchronized (this) { if (link == null) return; }
            if (kind == 'C') c.head = data;
            if (c.tape == null) {
                if (c.head == null || c.in == null || SystemClock.uptimeMillis() < c.wait) return;
                c.tape = new EyeTape(c.in, c.bads > 1, d, this);
                if (kind != 'C') c.tape.frame('C', c.head, us);
            }
            t = c.tape;
        }
        t.frame(kind, data, us);
    }

    // ------------------------------------------------------------ 解码器说的

    @Override public void shown(EyeTape t) { for (Cell c : all) synchronized (c) { if (c.tape == t) c.good = t; } }

    /** 头两次换一个新的，再不行就用软件解。车机那边不用重来：参数留着，等下一张完整的就行 */
    @Override public void bad(EyeTape t, String why) {
        for (Cell c : all) synchronized (c) {
            if (c.tape != t) continue;
            drop(c);
            c.bads++;
            c.wait = SystemClock.uptimeMillis() + Math.min(8000, 250L << Math.min(5, c.bads));
            c.trouble = "手机的" + why + "，正在重试";
            Log.w("EyeView", c.id + " 第 " + c.bads + " 次：" + why);
        }
        tell();
    }

    // ------------------------------------------------------------ 告诉网页

    private void tell() { h.removeCallbacks(say); h.post(say); }

    private final Runnable say = new Runnable() {
        @Override public void run() {
            synchronized (EyeView.this) { if (over) return; }       // 已经退了，别说给接着打开的那一次听
            try {
                JSONArray l = new JSONArray();
                for (Cell c : all) {
                    String id;
                    synchronized (c) { id = c.id; }
                    l.put(id.length() == 0 || c.live ? "" : line.length() > 0 ? line : c.trouble.length() > 0 ? c.trouble : c.note.length() > 0 ? c.note : c.still ? "画面停了，在等" : "正在打开");
                }
                JSONObject o = new JSONObject().put("say", l).put("end", end);
                if (o.toString().equals(told)) return;
                told = o.toString();
                ear.eye(o);
            } catch (JSONException ignore) { }
        }
    };

    // ------------------------------------------------------------ 画，都在 eye-gl 上

    private EGLDisplay dpy;
    private EGLConfig cfg;
    private EGLContext ctx;
    private EGLSurface idle, win;
    private int prog, pos, uv, mat, side, wide, high;

    /** 网页说停了多久就盖上，见 STILL */
    private final Runnable look = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            boolean any = false;
            for (Cell c : all) {
                if (!c.live) continue;
                if (now - c.seen > STILL) { c.live = false; c.still = any = true; }
                else if (now - c.since > STEADY) synchronized (c) { c.bads = 0; }
            }
            if (any) { draw.run(); tell(); }
            h.postDelayed(this, LOOK);
        }
    };

    private final Runnable draw = new Runnable() {
        @Override public void run() {
            h.removeCallbacks(this);
            if (dpy == null || sick) return;
            EGLSurface s = win == null ? idle : win;
            if (!EGL14.eglMakeCurrent(dpy, s, s, ctx)) return;
            for (Cell c : all) take(c);
            if (win == null) return;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            clear();
            for (Cell c : all) if (c.live && c.w > 0) paint(c, c.x, high - c.y - c.h, c.w, c.h, 1);
            EGL14.eglSwapBuffers(dpy, win);
        }
    };

    /** 取最新的一张。没在屏上也要取，不然解码器会堵住 */
    private void take(Cell c) {
        boolean good;
        synchronized (c) { good = c.tape != null && c.good == c.tape; }
        if (!good && c.live) { c.live = c.still = false; tell(); }
        if (c.fresh == 0 || c.st == null) return;
        for (; c.fresh > 0; c.fresh--) c.st.updateTexImage();
        if (!good || c.count == 0) return;
        c.seen = SystemClock.uptimeMillis();
        if (c.live) return;
        c.live = true;
        c.still = false;
        c.since = c.seen;
        c.trouble = "";
        tell();
    }

    private static void clear() {
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
    }

    /** 按原来的比例放在框的正中，多出来的留黑。top 是 -1 就上下倒着画：显卡读出来是从下往上的 */
    private void paint(Cell c, int x, int y, int w, int h, int top) {
        int a = Math.min(w, Math.round(h * c.wide)), b = Math.min(h, Math.round(w / c.wide));
        c.st.getTransformMatrix(c.m);
        GLES20.glViewport(x + (w - a) / 2, y + (h - b) / 2, a, b);
        GLES20.glUseProgram(prog);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, c.tex);
        GLES20.glUniformMatrix4fv(mat, 1, false, c.m, 0);
        GLES20.glUniform1f(side, top);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, c.grid);
        GLES20.glEnableVertexAttribArray(pos);
        GLES20.glEnableVertexAttribArray(uv);
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 20, 0);
        GLES20.glVertexAttribPointer(uv, 3, GLES20.GL_FLOAT, false, 20, 8);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, c.mesh);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, c.count, GLES20.GL_UNSIGNED_SHORT, 0);
    }

    /** 把车机送来的表交给显卡。每点五个数：画面上的 x、y，原图的 x、y，留多少 */
    private void grid(Cell c, EyeLink.Lay l) {
        if (dpy == null) return;
        EGL14.eglMakeCurrent(dpy, idle, idle, ctx);
        FloatBuffer b = ByteBuffer.allocateDirect(l.at.length / 3 * 20).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int j = 0, k = 0; j <= l.m; j++) for (int i = 0; i <= l.n; i++, k += 3) b.put(i * 2f / l.n - 1).put(1 - j * 2f / l.m).put(l.at, k, 3);
        ShortBuffer t = ByteBuffer.allocateDirect(l.n * l.m * 12).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int j = 0; j < l.m; j++) for (int i = 0; i < l.n; i++) {
            int k = j * (l.n + 1) + i, u = k + l.n + 1;
            t.put((short) k).put((short) (k + 1)).put((short) u).put((short) u).put((short) (k + 1)).put((short) (u + 1));
        }
        b.position(0);
        t.position(0);
        if (c.grid != 0) GLES20.glDeleteBuffers(2, new int[]{c.grid, c.mesh}, 0);
        int[] v = new int[2];
        GLES20.glGenBuffers(2, v, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, c.grid = v[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, b.capacity() * 4, b, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, c.mesh = v[1]);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, t.capacity() * 2, t, GLES20.GL_STATIC_DRAW);
        c.count = t.capacity();
        c.wide = l.wide;
    }

    private Bitmap snap(int only) {
        if (dpy == null || !EGL14.eglMakeCurrent(dpy, idle, idle, ctx)) return null;
        int n = 0, have = 0;
        for (int i = 0; i < all.length; i++) { if (only < 0 || only == i) { if (all[i].live) have++; } if (named(i)) n++; }
        if (have == 0) return null;
        float a = only < 0 ? 0 : all[only].wide;
        int cols = n > 1 ? 2 : 1, w = only < 0 ? cols * TILE_W : Math.round(a < 1 ? LONG * a : LONG), t = only < 0 ? (n + cols - 1) / cols * TILE_H : Math.round(a < 1 ? LONG : LONG / a);
        int[] f = new int[1], x = new int[1];
        GLES20.glGenTextures(1, x, 0);
        GLES20.glGenFramebuffers(1, f, 0);
        try {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, x[0]);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, t, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f[0]);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, x[0], 0);
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("画布做不出来");
            clear();
            if (only >= 0) paint(all[only], 0, 0, w, t, -1);
            else for (int i = 0, k = 0; i < all.length; i++) if (named(i)) { if (all[i].live) paint(all[i], k % cols * TILE_W, k / cols * TILE_H, TILE_W, TILE_H, -1); k++; }
            ByteBuffer b = ByteBuffer.allocateDirect(w * t * 4).order(ByteOrder.nativeOrder());
            GLES20.glReadPixels(0, 0, w, t, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b);
            b.rewind();
            Bitmap r = Bitmap.createBitmap(w, t, Bitmap.Config.ARGB_8888);
            r.copyPixelsFromBuffer(b);
            return r;
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            GLES20.glDeleteFramebuffers(1, f, 0);
            GLES20.glDeleteTextures(1, x, 0);
        }
    }
    private boolean named(int i) { synchronized (all[i]) { return all[i].id.length() > 0; } }

    // ------------------------------------------------------------ 画布来了、走了

    @Override public void surfaceCreated(final SurfaceHolder s) {
        h.post(new Runnable() { @Override public void run() {
            away();
            if (dpy == null || !s.getSurface().isValid()) return;
            EGLSurface e = EGL14.eglCreateWindowSurface(dpy, cfg, s.getSurface(), new int[]{EGL14.EGL_NONE}, 0);
            if (e != null && e != EGL14.EGL_NO_SURFACE) win = e;
        } });
    }

    @Override public void surfaceChanged(SurfaceHolder s, int format, final int w, final int t) { h.post(new Runnable() { @Override public void run() { wide = w; high = t; draw.run(); } }); }

    /** 系统等着收回这块画布，要先让画的那边放手 */
    @Override public void surfaceDestroyed(SurfaceHolder s) {
        final CountDownLatch gone = new CountDownLatch(1);
        if (!h.post(new Runnable() { @Override public void run() { try { away(); } finally { gone.countDown(); } } })) return;
        try { gone.await(500, TimeUnit.MILLISECONDS); } catch (InterruptedException ignore) { }
    }

    private void away() {
        if (win == null || dpy == null) return;
        EGL14.eglMakeCurrent(dpy, idle, idle, ctx);
        EGL14.eglDestroySurface(dpy, win);
        win = null;
    }

    // ------------------------------------------------------------ OpenGL

    private void start() {
        EGLDisplay e = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2], n = new int[1];
        EGLConfig[] c = new EGLConfig[1];
        if (!EGL14.eglInitialize(e, v, 0, v, 1) || !EGL14.eglChooseConfig(e, new int[]{EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE}, 0, c, 0, 1, n, 0) || n[0] < 1) throw new IllegalStateException("EGL " + EGL14.eglGetError());
        cfg = c[0];
        ctx = EGL14.eglCreateContext(e, cfg, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        idle = EGL14.eglCreatePbufferSurface(e, cfg, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        dpy = e;
        if (!EGL14.eglMakeCurrent(dpy, idle, idle, ctx)) throw new IllegalStateException("EGL " + EGL14.eglGetError());
        prog = GLES20.glCreateProgram();
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, "attribute vec2 a;attribute vec3 b;varying vec3 t;uniform float s;uniform mat4 m;void main(){gl_Position=vec4(a.x,a.y*s,0.,1.);t=vec3((m*vec4(b.x,1.-b.y,0.,1.)).xy,b.z);}"));
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec3 t;uniform samplerExternalOES i;void main(){gl_FragColor=vec4(texture2D(i,t.xy).rgb*clamp(t.z,0.,1.),1.);}"));
        GLES20.glLinkProgram(prog);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(prog));
        pos = GLES20.glGetAttribLocation(prog, "a");
        uv = GLES20.glGetAttribLocation(prog, "b");
        mat = GLES20.glGetUniformLocation(prog, "m");
        side = GLES20.glGetUniformLocation(prog, "s");
        for (final Cell x : all) {
            int[] t = new int[1];
            GLES20.glGenTextures(1, t, 0);
            x.tex = t[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, x.tex);
            for (int k : new int[]{GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER}) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, GLES20.GL_LINEAR);
            for (int k : new int[]{GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T}) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, GLES20.GL_CLAMP_TO_EDGE);
            x.st = new SurfaceTexture(x.tex);
            x.st.setOnFrameAvailableListener(new SurfaceTexture.OnFrameAvailableListener() {
                @Override public void onFrameAvailable(SurfaceTexture s) { x.fresh++; h.removeCallbacks(draw); h.post(draw); }
            }, h);
            x.in = new Surface(x.st);
        }
    }

    private static int shader(int type, String text) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, text);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetShaderInfoLog(s));
        return s;
    }

    /** 排着队的不能清掉：界面可能正等着 away 放开画布，清掉它就白等半秒。后面的看到 dpy 是空的，什么也不做 */
    private void stop() {
        for (Cell c : all) {
            if (c.in != null) c.in.release();
            if (c.st != null) c.st.release();
            c.in = null;
            c.st = null;
            c.live = false;
        }
        if (dpy == null) return;
        away();
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (idle != null) EGL14.eglDestroySurface(dpy, idle);
        if (ctx != null) EGL14.eglDestroyContext(dpy, ctx);
        EGL14.eglReleaseThread();
        dpy = null;
    }
}
