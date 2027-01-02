package com.cockpitlab.car;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;

import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.core.cam.Tapes;
import com.cockpitlab.droid.Decoder;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 摄像头画面的总管：自己一个线程、一套 OpenGL。收核心送来的 H.264，一路只解一次，同一张画面分给几个去处：手机、小窗、设置页上的小图。
 *
 * 去处那一头不取画面也不会卡住这里：交换画面不等待，显卡上一张还没画完的去处这一张就跳过。界面线程只管递话，从不等这里。
 * 解码器停住了就悄悄换一个，见 Tapes；最后一张还留在屏上，来得及就看不出来。
 * 显卡和仪表系统合用，那边一出事，这个线程就可能一直等在显卡里。CarEyes 用 trouble() 看着，不行了就整个丢下，另起一套。
 */
final class Optics {
    /** 四路都是这么大 */
    static final int W = 1280, H = 960;
    /** 没人看了还留一会儿：隔几秒又打转向，马上就有画面，也少开一次解码器；这时半秒只解一张，不费什么 */
    private static final long STAY = 8000;
    /** 这么久没有新的就当画面停了 */
    private static final long QUIET = 1000;
    /** 打不开、坏了，隔多久再试，一直不行就越试越慢；坏了 FRESH 以上又有人来看，不用等，马上试 */
    private static final long SOON = 700, MOST = 30000, FRESH = 3000;
    /** 隔多久看一次各路好不好；解码器坏了悄悄换几次，还不行才说出来 */
    private static final long LOOK = 200;
    private static final int QUIETLY = 2;
    private static final String CANNOT = "画面解不出来，过几秒自己再试", DEAD = "车机的视频解码停了，重启一次车机多半就好";
    /** 显卡这么久还没画完一张，就是没跟上；这一个线程停过 HALT 以上，过后 CALM 以内都不怪解码器 */
    private static final long BEHIND = 250, HALT = 400, CALM = 1500;
    /** 解码器说放上去了，这边却这么久没收到 */
    private static final long LOST = 3000;
    /** 看了这么久记一行日志 */
    private static final long SAY = 60000;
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
        /** 慢慢来就行。一路画面的几个去处都这样时，只解半秒一张的完整画面 */
        boolean slow;
        /** drawn 说够了，不是出错 */
        private boolean enough;
        /** 画面上的点各取原图哪里，放在显卡里 */
        private int grid;
        private boolean flat;
        /** 上一张画完没有，去问它；0 是画完了 */
        private long fence, fenceAt;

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

    private final Eyes.Back back;
    private final HandlerThread thread = new HandlerThread("optics", Process.THREAD_PRIORITY_DISPLAY);
    final Handler h;
    private final Map<String, Feed> feeds = new HashMap<String, Feed>();
    /** 现在所有的去处 */
    private final List<Out> all = new CopyOnWriteArrayList<Out>();
    /** 从核心那边接着的画面 */
    private final List<Eyes.Watch> taps = new CopyOnWriteArrayList<Eyes.Watch>();
    /** 用哪种解码器听它的；uses 是这里开着、还没收完的 */
    private final Tapes tapes;
    private final List<Tapes.Use> uses = new CopyOnWriteArrayList<Tapes.Use>();
    /** 给日志攒的：各路怎么样；画了几轮、一共花了多久、最久一轮，微秒；显卡没跟上跳过几张 */
    private final Map<String, Sum> sums = new TreeMap<String, Sum>();
    private long rounds, spent, worst, skips, lived, lookedAt, haltAt;
    private EGLDisplay dpy;
    private EGLContext ctx;
    private EGLConfig cfg;
    private EGLSurface idle;
    private int prog, pos, uv, box, mat, cells;
    private final float[] m = new float[16];
    /** 能问显卡画完没有 */
    private boolean sync;
    private volatile boolean busy, over, heard = true;
    private volatile String sick;
    private int mute;

    Optics(Eyes.Back back, Tapes tapes) {
        this.back = back;
        this.tapes = tapes;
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
        for (Tapes.Use u : uses) u.close(SystemClock.uptimeMillis());
        for (Out o : all) if (!o.left) o.broke(why);
    }

    /** 线程还在。丢下以后还在，就是还卡着 */
    boolean alive() { return thread.isAlive(); }

    // ------------------------------------------------------------ 加去处、减去处，任何线程

    void add(final String cam, final Out o) {
        busy = true;
        all.add(o);
        // 正好在丢下这一套的时候来的，当场说，不然谁也不会告诉它
        boolean ok = !over && h.post(() -> {
            if (o.dead || o.left || over) return;
            try { start(); }
            catch (RuntimeException e) { busy = !feeds.isEmpty(); drop(o); o.broke("画面处理开不起来：" + e.getMessage()); return; }
            Feed f = feed(cam);
            f.outs.add(o);
            f.joined();
            if (f.bad != null && !o.failed(f.bad)) { drop(o); f.outs.remove(o); }
            f.open();
            // 手上有刚到的画面就先放上去，不等下一张
            long now = SystemClock.uptimeMillis();
            if (f.any && !f.quiet && now - f.seen < QUIET && f.outs.contains(o)) f.give(o, now);
        });
        if (!ok) o.broke("画面那边正在重新来");
    }

    /** 这一路马上就要看：先开起来。一会儿没有人来看，自己就关了 */
    void soon(final String cam) {
        busy = true;
        h.post(() -> {
            if (over) return;
            try { start(); } catch (RuntimeException e) { busy = !feeds.isEmpty(); return; }
            Feed f = feed(cam);
            f.rush();
            f.open();
        });
    }

    private Feed feed(String cam) {
        Feed f = feeds.get(cam);
        if (f == null) feeds.put(cam, f = new Feed(cam));
        f.used = SystemClock.uptimeMillis();
        // 又有人要看，就不用再等下一次重试了
        if (f.bad != null && f.used - f.failedAt > FRESH) f.bad = null;
        busy = true;
        h.removeCallbacks(watch);
        h.postDelayed(watch, LOOK);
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
        if (o.fence != 0) GLES30.glDeleteSync(o.fence);
        o.egl = null;
        o.grid = 0;
        o.fence = 0;
    }

    /** 换一块画布接着画。then 里换 */
    void swap(final Out o, final Runnable then) { h.post(() -> { if (!o.dead) { off(o); then.run(); } }); }

    /** 没人看的关掉，画面停了的说一声，解码器停住的换一个，打不开的过一会儿再试 */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis(), d = now - lookedAt;
            // 该来的时候没来，是这个线程自己停过
            if (lookedAt != 0 && d > LOOK + HALT) haltAt = now;
            lookedAt = now;
            tapes.rest(now + back.rest());
            boolean stall = haltAt != 0 && now - haltAt < CALM || behind(now) > BEHIND;
            lived += Math.min(d, LOOK * 2);
            for (Feed f : new ArrayList<Feed>(feeds.values())) {
                f.mind(now, stall, Math.min(d, LOOK * 2));
                if (f.outs.isEmpty()) {
                    if (now - f.used > STAY) { f.close(); feeds.remove(f.id); }
                    else if (now - f.used > QUIET) f.left();
                    continue;
                }
                if (f.bad != null) { if (now - f.failedAt > f.wait) { f.bad = null; f.open(); } continue; }
                if (f.seen > 0 && !f.quiet && now - f.seen > QUIET) { f.quiet = true; for (Out o : new ArrayList<Out>(f.outs)) o.quiet(); }
            }
            if (lived > SAY) say();
            if (feeds.isEmpty()) { busy = false; lookedAt = 0; } else h.postDelayed(this, LOOK);
        }
    };

    // ------------------------------------------------------------ 显卡跟不跟得上，给日志攒的数

    /** 显卡有多久没画完交给它的了，毫秒。问不了的时候是 0 */
    private long behind(long now) {
        long a = 0;
        for (Out o : all) if (!done(o)) a = Math.max(a, now - o.fenceAt);
        return a;
    }

    /** 这个去处的上一张，显卡画完了 */
    private boolean done(Out o) {
        if (o.fence == 0) return true;
        if (GLES30.glClientWaitSync(o.fence, 0, 0) == GLES30.GL_TIMEOUT_EXPIRED) return false;
        GLES30.glDeleteSync(o.fence);
        o.fence = 0;
        return true;
    }

    /** 一路攒的数：流畅地看了多久、画了几轮、最长停了多久；解了几张、平均和最久花几毫秒、积多了跳过几次；换过几次解码器；现在用哪种 */
    private static final class Sum {
        long ms, n, gap, out, took, most, jump, swaps;
        String how = "";
    }

    private Sum sum(String id) {
        Sum s = sums.get(id);
        if (s == null) sums.put(id, s = new Sum());
        return s;
    }

    /** 看画面卡在哪一步全靠这一行 */
    private void say() {
        for (Feed f : feeds.values()) f.count();
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Sum> e : sums.entrySet()) {
            Sum s = e.getValue();
            if (s.ms < 1000) continue;
            b.append(b.length() == 0 ? "" : "；").append(back.title(e.getKey())).append(' ').append(s.n * 10000 / s.ms / 10.0).append(" 张/秒，最长停 ").append(s.gap).append(" 毫秒，")
                    .append(s.how).append("解一张 ").append(s.out == 0 ? 0 : s.took / s.out).append(" 毫秒（最久 ").append(s.most).append('）');
            if (s.jump > 0) b.append("，积多了跳过 ").append(s.jump).append(" 次");
            if (s.swaps > 0) b.append("，换了 ").append(s.swaps).append(" 次解码器");
        }
        if (b.length() > 0) back.note("画面：" + b + "。画一轮 " + (rounds == 0 ? 0 : spent / rounds / 100 / 10.0) + " 毫秒（最久 " + worst / 1000 + "），"
                + (sync ? "显卡没跟上，跳过 " + skips + " 张" : "这块显卡问不了跟没跟上"));
        sums.clear();
        rounds = spent = worst = skips = lived = 0;
    }

    // ------------------------------------------------------------ 一路画面

    /** 收核心送来的，自己解，解好的在 in 里。那边断了由核心去重开，这里一直等着 */
    private final class Feed {
        final String id;
        final List<Out> outs = new ArrayList<Out>();
        private SurfaceTexture st;
        private Surface in;
        private int name;
        private Decoder tape;
        private Tapes.Use use;
        private Eyes.Watch from;
        /** quiet 是说过画面停了；any 是手上这块画布已经有画面 */
        boolean quiet, any;
        /** 第几次打开。上一次的回话来晚了就不理 */
        private int turn;
        long used, seen, failedAt, wait;
        /** 这一次打开的时间；上次记日志的时间 */
        private long openAt, notedAt;
        String bad;
        /** 来了几张还没取。攒了几张就只画最新的。due 是已经排上了，还没轮到 */
        private int fresh;
        private boolean due;
        /** 出画面之前换过几次解码器；坏的话已经告诉过核心，好了也要说一声；正半秒只解一张 */
        private int tries;
        private boolean told, slow;
        /** 最近一轮画在什么时候，只在看流畅画面的时候记；0 是没有 */
        private long wentAt;

        Feed(String id) { this.id = id; }

        void leave(Out o) { if (outs.remove(o)) { used = SystemClock.uptimeMillis(); left(); } }

        void open() {
            if (tape != null || bad != null) return;
            quiet = false;
            seen = 0;
            fresh = 0;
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
            st.setDefaultBufferSize(W, H);
            due = any = false;
            openAt = SystemClock.uptimeMillis();
            final Runnable take = () -> { if (me == turn) { due = false; frame(); } };
            // 四路合用这一个线程，排上了就别再动：每来一张都重新排到最后，显卡忙的时候就有一路一直轮不到
            st.setOnFrameAvailableListener(x -> {
                if (me != turn) return;
                fresh++;
                if (!due) { due = true; h.post(take); }
            }, h);
            in = new Surface(st);
            begin(me);
        }

        private void begin(final int me) {
            long now = SystemClock.uptimeMillis();
            tapes.rest(now + back.rest());
            final Tapes.Use u = use = tapes.open(now);
            if (u == null) { fail(cannot()); return; }
            uses.add(u);
            tape = new Decoder(in, W, H, u.soft(), null, new Decoder.Host() {
                @Override public void shown() { }
                @Override public void bad(final String why) { h.post(() -> { if (me == turn) { u.failed(SystemClock.uptimeMillis()); renew(u.name() + why); } }); }
                @Override public void ended(final String why) { h.post(() -> { if (me == turn) fail(why); }); }
            });
            slow = lazy();
            tape.keys(slow);
            tap();
        }

        private String cannot() { return tapes.dead(SystemClock.uptimeMillis()) ? DEAD : CANNOT; }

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

        /** 隔一会儿来一次：解码器还好吗，顺便攒数。d 是离上次多久 */
        void mind(long now, boolean stall, long d) {
            if (tape == null) return;
            // 第一张要等多久看摄像头，几秒也有，从解出来以后才算
            if (!tape.born()) openAt = now;
            if (!slow && any && !outs.isEmpty()) sum(id).ms += d;
            if (any && now - seen < QUIET) use.fine();
            String why = use.mind(now, tape.late(), tape.born(), tape.slow(), stall);
            if (why == null && !stall && tape.going() && now - Math.max(openAt, seen) > LOST) { use.failed(now); why = use.name() + "解出来了，画面却没有过来"; }
            if (why != null) renew(why);
        }

        /** 解码器不行了，换一个。最后一张还在屏上，所以先不作声；换了几次都不出画面才说 */
        private void renew(String why) {
            long now = SystemClock.uptimeMillis();
            boolean give = ++tries > QUIETLY;
            if (now - notedAt > 5000 || notedAt == 0) { notedAt = now; back.note(back.title(id) + "：" + why + (give ? "" : "，换一个")); }
            if (give) { tries = 0; fail(cannot()); return; }
            sum(id).swaps++;
            long a = seen, b = wentAt;
            close();
            open();
            // 停了多久接着算，久了照样要遮起来
            if (bad == null) { seen = a; wentAt = b; }
        }

        /** 解码器手上的数收过来 */
        void count() {
            if (tape == null) return;
            int[] t = tape.tally();
            Sum s = sum(id);
            s.how = use.name();
            s.out += t[0];
            s.took += t[0] * (long) t[2];
            s.most = Math.max(s.most, t[3]);
            s.jump += t[4];
        }

        private void fail(String why) {
            boolean was = seen > 0;
            told = true;
            close();
            bad = why;
            wait = was || wait == 0 ? SOON : Math.min(MOST, wait * 2);
            failedAt = SystemClock.uptimeMillis();
            back.cam(id, why);
            for (Out o : new ArrayList<Out>(outs)) if (!o.failed(why)) { drop(o); outs.remove(o); }
        }

        void close() {
            turn++;
            untap();
            count();
            wentAt = 0;
            final Tapes.Use u = use;
            final Decoder d = tape;
            final Surface a = in;
            final SurfaceTexture b = st;
            final int t = name;
            tape = null;
            use = null;
            in = null;
            st = null;
            name = 0;
            if (b != null) b.setOnFrameAvailableListener(null);
            final Runnable free = () -> { if (a != null) a.release(); if (b != null) b.release(); };
            // 解码器还往这块画布上写，等它停了再放。那时画面线程要是已经走了，就当场放
            final Runnable then = () -> {
                if (!h.post(() -> {
                    free.run();
                    if (t != 0 && dpy != null) { EGL14.eglMakeCurrent(dpy, idle, idle, ctx); GLES20.glDeleteTextures(1, new int[]{t}, 0); }
                    // 收得回来了，说明缓过来了：等着再试的不用再等
                    for (Feed f : feeds.values()) if (CANNOT.equals(f.bad) || DEAD.equals(f.bad)) f.failedAt = f.wait = 0;
                })) free.run();
            };
            if (d == null) { then.run(); return; }
            u.close(SystemClock.uptimeMillis());
            d.close(() -> { u.ended(); uses.remove(u); then.run(); });
        }

        /** 几个去处都不着急 */
        private boolean lazy() {
            for (Out o : outs) if (!o.slow) return false;
            return !outs.isEmpty();
        }

        /** 多了一个去处 */
        void joined() { if (!lazy()) rush(); }

        /** 少了一个去处 */
        void left() { if (tape != null && !slow && (outs.isEmpty() || lazy())) { tape.keys(slow = true); wentAt = 0; } }

        /** 马上要看流畅的：从手上这一组重新送一遍，不用等下一张完整的 */
        void rush() {
            if (tape == null || !slow) return;
            slow = false;
            tape.keys(false);
            untap();
            tap();
        }

        private void frame() {
            long t = System.nanoTime();
            EGL14.eglMakeCurrent(dpy, idle, idle, ctx);
            try { for (; fresh > 0; fresh--) st.updateTexImage(); }
            catch (RuntimeException e) { use.failed(SystemClock.uptimeMillis()); renew(use.name() + "解出来的画面取不出来：" + e.getMessage()); return; }
            long now = SystemClock.uptimeMillis();
            if (!any) { any = true; tries = 0; if (told) { told = false; back.cam(id, null); } }
            seen = now;
            quiet = false;
            for (Out o : new ArrayList<Out>(outs)) give(o, now);
            if (!slow && !outs.isEmpty()) {
                Sum s = sum(id);
                s.n++;
                if (wentAt != 0) s.gap = Math.max(s.gap, now - wentAt);
                wentAt = now;
            }
            t = (System.nanoTime() - t) / 1000;
            rounds++;
            spent += t;
            worst = Math.max(worst, t);
            if (t > HALT * 1000) haltAt = SystemClock.uptimeMillis();
        }

        void give(Out o, long now) {
            // 留 6 毫秒的余地，免得 30 帧的摄像头要 15 帧时忽快忽慢
            if (o.dead || o.left || now - o.last < o.gap - 6) return;
            // 上一张显卡还没画完，再交给它只会越排越长，还会把这个线程也拖住
            if (!done(o)) { skips++; return; }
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
            if (sync) { o.fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0); o.fenceAt = SystemClock.uptimeMillis(); }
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
        int[] v = new int[2];
        if (!EGL14.eglInitialize(d, v, 0, v, 1)) throw new IllegalStateException("EGL " + EGL14.eglGetError());
        // 3 代的才能问显卡画完没有。没有就用 2 代的，画出来一样
        sync = context(d, 3);
        if (!sync && !context(d, 2)) throw new IllegalStateException("没有合用的画面格式");
        idle = EGL14.eglCreatePbufferSurface(d, cfg, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        dpy = d;
        try {
            if (!EGL14.eglMakeCurrent(d, idle, idle, ctx)) throw new IllegalStateException("EGL " + EGL14.eglGetError());
            program();
        } catch (RuntimeException e) { stop(); throw e; }
    }

    private boolean context(EGLDisplay d, int version) {
        int[] n = new int[1], want = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, version == 3 ? EGLExt.EGL_OPENGL_ES3_BIT_KHR : EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT, RECORDABLE, 1, EGL14.EGL_NONE};
        EGLConfig[] c = new EGLConfig[1];
        if (!EGL14.eglChooseConfig(d, want, 0, c, 0, 1, n, 0) || n[0] < 1) {
            want[12] = EGL14.EGL_NONE;
            if (!EGL14.eglChooseConfig(d, want, 0, c, 0, 1, n, 0) || n[0] < 1) return false;
        }
        EGLContext x = EGL14.eglCreateContext(d, c[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, version, EGL14.EGL_NONE}, 0);
        if (x == null || x.equals(EGL14.EGL_NO_CONTEXT)) return false;
        cfg = c[0];
        ctx = x;
        return true;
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
