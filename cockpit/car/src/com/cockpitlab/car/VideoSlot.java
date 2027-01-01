package com.cockpitlab.car;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.theme.Film;
import com.cockpitlab.core.theme.MediaBox;
import com.cockpitlab.droid.Pack;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 副屏上一次放一段没有声音的视频，铺在网页底下。只打开自有轮播目录里的，和安装包里自带的背景（名字以 @ 开头）。
 *
 * 能单独一层的（网页说的 flat）用 SurfaceView：系统直接把它叠上去，不用每一帧都把我们的窗口重画一遍。别的用 TextureView。
 * 有的机器上 SurfaceView 可能不出画面：看出来就换 TextureView，连着两次都这样，这块屏以后就不再试。
 */
final class VideoSlot {
    interface Events {
        /** 有画面了，网页可以给它让位 */
        void on(int seq);
        /** 放完了，why 不空是为什么放不了 */
        void end(int seq, String why);
        void log(String text);
    }

    private static final long GIVE_MS = 4000, LOOK_MS = 500;
    private static final Set<String> FRESH = new HashSet<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final FrameLayout root;
    private final Context ctx;
    private final File dir;
    private final Events events;
    private final int width;
    private final Film.Beat beat = new Film.Beat();
    private final Choreographer.FrameCallback tock;
    private ZoneLayer layer;
    private View view;
    private Surface surface;
    private volatile Reel reel;
    private Map<String, Object> args;
    private int seq, vw, vh;
    /** flat 是用的 SurfaceView；lit 是有画面了；given 是系统给过画布；lost 是画布没了、等着再给；told 是已经记过怎么放的 */
    private boolean flat, lit, given, lost, told;
    private Film.Eye eye;
    private int dark, looks;

    VideoSlot(FrameLayout root, int width, Events events) {
        this.root = root;
        this.width = width;
        this.events = events;
        ctx = root.getContext();
        dir = new File(ctx.getFilesDir(), "cockpit/garage/media");
        mark = new File(ctx.getFilesDir(), "cockpit/video-old-" + width);
        tock = at -> beat.screen(at, (long) (1e9 / hz()));
    }

    // ------------------------------------------------------------ 网页说的

    /** 编号没变，就只是挪了位置、换了透明度，接着放 */
    void show(String json) {
        if (json == null || json.isEmpty()) { close(); return; }
        Map<String, Object> m;
        try { m = Json.obj(Json.parse(json)); } catch (Json.ParseError e) { return; }
        int next = (int) Json.num(m, "seq", 0);
        boolean same = layer != null && next == seq;
        if (!same) doubt = "";
        boolean fit = flat == flat(m);
        args = m;
        seq = next;
        // 接着放下一段时画布留着：上一段的最后一帧停在那儿，等下一段出来，中间不黑
        if (!same || !fit) start(layer != null && fit);
        else if (!place()) fail("视频区域尺寸无效");
    }

    private boolean flat(Map<String, Object> m) { return Json.bool(m, "flat", false) && doubt.isEmpty() && !old(); }

    private void start(boolean keep) {
        if (keep) stop(); else drop();
        String name = Json.str(args, "name", "");
        boolean own = name.matches("@\\w{1,20}");
        if (!own && (!MediaBox.okName(name) || !MediaBox.mimeOf(name).startsWith("video/") || !new File(dir, name).isFile())) { fail("找不到这个视频"); return; }
        flat = flat(args);
        dark = looks = 0;
        // 上一段就在这块画布上放得好好的，这一段放不了就是片子的事
        eye = new Film.Eye(flat && !(keep && !eye.blame()), SystemClock.uptimeMillis());
        final Reel[] me = new Reel[1];
        reel = me[0] = new Reel(() -> path(name), Json.bool(args, "loop", false), flat, !own, beat, new Reel.Events() {
            private void post(Runnable r) { ui.post(() -> { if (reel == me[0]) r.run(); }); }
            @Override public void size(int w, int h) { post(() -> open(w, h)); }
            @Override public void first() { post(() -> { lit = true; events.on(seq); tell(); }); }
            @Override public void end(String why) { post(() -> { if (why.isEmpty()) over(); else trouble(why); }); }
        });
        Choreographer.getInstance().postFrameCallback(tock);
        reel.start();
        ui.postDelayed(watch, LOOK_MS);
    }

    /** 自带的背景先从安装包里取出来，放在缓存里，每个进程第一次用时取一遍 */
    private String path(String name) throws IOException {
        if (!name.startsWith("@")) return new File(dir, name).getPath();
        File f = new File(ctx.getCacheDir(), "loop-" + width + "-" + name.substring(1) + ".mp4"), part = new File(f.getPath() + ".part");
        synchronized (FRESH) {
            if (f.isFile() && FRESH.contains(name)) return f.getPath();
            try (InputStream in = Pack.open("web/loop/" + name.substring(1) + ".mp4"); FileOutputStream to = new FileOutputStream(part)) {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) > 0; ) to.write(b, 0, n);
            }
            if (!part.renameTo(f)) throw new IOException("背景取不出来");
            FRESH.add(name);
        }
        return f.getPath();
    }

    // ------------------------------------------------------------ 画布

    /** 知道画面多大了才开画布：SurfaceView 一开始就摆成该有的大小，不用再变 */
    private void open(int w, int h) {
        vw = w;
        vh = h;
        eye.step(SystemClock.uptimeMillis());
        if (layer == null) {
            layer = new ZoneLayer(ctx);
            view = flat ? plane() : sheet();
            layer.addView(view, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        } else if (surface != null) reel.surface(surface);
        if (!place()) fail("视频区域尺寸无效");
    }

    private View plane() {
        final SurfaceView v = new SurfaceView(ctx);
        v.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder s) { if (view == v) give(s.getSurface()); }
            @Override public void surfaceChanged(SurfaceHolder s, int format, int w, int h) { }
            @Override public void surfaceDestroyed(SurfaceHolder s) { if (view == v) lose(); }
        });
        return v;
    }

    private View sheet() {
        final TextureView v = new TextureView(ctx);
        v.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { if (view == v) { give(new Surface(t)); fit(); } }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { if (view == v) fit(); }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { if (view == v) { Surface s = surface; lose(); if (s != null) s.release(); } return true; }
        });
        return v;
    }

    private void give(Surface s) {
        surface = s;
        given = true;
        eye.step(SystemClock.uptimeMillis());
        if (reel != null) reel.surface(s);
        // 现在正排着版，等排完再重来
        if (lost) ui.post(() -> { if (lost && surface != null) start(true); });
    }

    /** 画布没了，又不是我们自己收的：换了上下次序，或者系统把窗口藏起来过。多半马上再给一块，到时候从头放 */
    private void lose() {
        lost = lost || reel != null;
        halt();
        surface = null;
        ui.removeCallbacks(gone);
        if (lost) ui.postDelayed(gone, GIVE_MS);
    }

    private final Runnable gone = () -> { if (lost) fail("系统把画布收走了"); };

    private boolean place() {
        if (layer == null) return true;
        float k = root.getWidth() / (float) width;
        int w = Math.round((float) Json.num(args, "w", 0) * k), h = Math.round((float) Json.num(args, "h", 0) * k);
        if (w < 1 || h < 1 || w > root.getWidth() * 3 || h > root.getHeight() * 3) return false;
        boolean whole = Json.bool(args, "contain", false);
        layer.look((float) Json.num(args, "opacity", 100), (float) Json.num(args, "feather", 0), Json.str(args, "sides", ""));
        // 放得下整张时上下左右会空出来：网页在这里开了洞，不垫黑就看到原厂画面了
        layer.setBackgroundColor(whole && Json.bool(args, "solid", false) ? Color.BLACK : 0);
        ZoneLayer.put(root, layer, (int) Json.num(args, "z", 0), Math.round((float) Json.num(args, "x", 0) * k), Math.round((float) Json.num(args, "y", 0) * k), w, h);
        if (flat) {
            // 铺满时比那块地方大，多出来的在屏外面，或者被网页盖着
            float s = whole ? Math.min(w / (float) vw, h / (float) vh) : Math.max(w / (float) vw, h / (float) vh);
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) view.getLayoutParams();
            int a = Math.round(vw * s), b = Math.round(vh * s);
            if (p.width != a || p.height != b) { p.width = a; p.height = b; view.setLayoutParams(p); }
        } else { ((TextureView) view).setOpaque(!whole); fit(); }
        return true;
    }

    private void fit() {
        float w = view.getWidth(), h = view.getHeight();
        if (w <= 0 || h <= 0) return;
        float s = Json.bool(args, "contain", false) ? Math.min(w / vw, h / vh) : Math.max(w / vw, h / vh);
        Matrix m = new Matrix();
        m.setScale(vw * s / w, vh * s / h, w / 2, h / 2);
        ((TextureView) view).setTransform(m);
    }

    // ------------------------------------------------------------ 盯着它

    private float hz() {
        float f = root.getDisplay() == null ? 60 : root.getDisplay().getRefreshRate();
        return f > 20 && f < 200 ? f : 60;
    }

    private final Runnable watch = new Runnable() {
        @Override public void run() {
            Reel r = reel;
            if (r == null) return;
            Choreographer.getInstance().postFrameCallback(tock);
            String no = eye.look(SystemClock.uptimeMillis(), layer != null, given, r.sent, r.seen, r.only);
            if (!no.isEmpty()) { trouble(no); return; }
            if (r.sent > 20 + looks * 40 && (flat ? looks < 3 : !doubt.isEmpty() && looks < 5)) { looks++; if (flat) look(r); else sure(); }
            ui.postDelayed(this, LOOK_MS);
        }
    };

    /** 缩成一小块，看是不是黑的。三次都黑，再和片子里的对一下：片子不黑，就是没出画面 */
    private void look(final Reel r) {
        final Bitmap b = Bitmap.createBitmap(32, 12, Bitmap.Config.ARGB_8888);
        final long at = r.at;
        final String name = Json.str(args, "name", "");
        try {
            PixelCopy.request((SurfaceView) view, b, k -> {
                if (reel != r || k != PixelCopy.SUCCESS) return;
                if (light(b) > 24) { eye.saw(); if (times > 0) { times = 0; mark.delete(); } return; }
                if (++dark < 3) return;
                new Thread(() -> { if (truth(name, at) > 48) ui.post(() -> { if (reel == r) back("放出来全是黑的"); }); }, "reel-look").start();
            }, ui);
        } catch (IllegalArgumentException e) { /* 画布刚好没了 */ }
    }

    private int truth(String name, long at) {
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        try {
            m.setDataSource(path(name));
            Bitmap b = m.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST, 32, 12);
            return b == null ? 0 : light(b);
        } catch (IOException | RuntimeException e) { return 0; }
        finally { m.release(); }
    }

    /** 最亮的一点有多亮 */
    private static int light(Bitmap b) {
        int most = 0;
        for (int y = 0; y < b.getHeight(); y++) for (int x = 0; x < b.getWidth(); x++) {
            int c = b.getPixel(x, y);
            most = Math.max(most, Math.max(Color.red(c), Math.max(Color.green(c), Color.blue(c))));
        }
        return most;
    }

    // ------------------------------------------------------------ 这台车能不能用 SurfaceView

    /** 这块屏连着几次不行，是哪一版座舱、哪一版系统。好过一次就重新数，升级过就重新试 */
    private final File mark;
    /** 为什么换成了 TextureView。空的就是没换 */
    private String doubt = "";
    private int times = -1;

    /** 放不下去了。单独一层放、还没看到过画面的，换一种放法再来一遍 */
    private void trouble(String why) { if (eye.blame()) back(why); else fail(why); }

    private void back(String why) {
        doubt = why;
        start(false);
    }

    /** 换了以后真的有画面，才怪 SurfaceView；片子自己坏的不算 */
    private void sure() {
        Bitmap b = ((TextureView) view).getBitmap(32, 12);
        if (b == null || light(b) <= 24) return;
        looks = 5;
        old();
        events.log((++times < 2 ? "视频这次换一种放法：" : "视频以后都换一种放法：") + doubt);
        try { Files.write(mark.toPath(), (times + " " + here()).getBytes(StandardCharsets.UTF_8)); } catch (IOException e) { /* 下次再试一遍 */ }
    }

    private boolean old() {
        if (times < 0) try {
            String s = mark.isFile() ? new String(Files.readAllBytes(mark.toPath()), StandardCharsets.UTF_8) : "";
            times = s.length() > 2 && s.substring(2).equals(here()) ? s.charAt(0) - '0' : 0;
        } catch (IOException e) { times = 0; }
        return times > 1;
    }

    private static String here() { return App.host().version() + " " + Build.FINGERPRINT; }

    // ------------------------------------------------------------ 说给外面听的

    /** 每次打开画面只记一次，是怎么放的 */
    private void tell() {
        if (told) return;
        told = true;
        events.log("视频出来了：" + reel.how + "，" + (flat ? "单独一层" : "画在窗口里"));
    }

    private int lastSent, lastLate;
    private long lastAt;
    private Reel lastReel;

    /** 从上次问到现在：一秒放几帧（want 是该放几帧）、丢了几帧。没在放、刚开始放是空的。任何线程可调用 */
    synchronized String stat() {
        Reel r = reel;
        long now = SystemClock.uptimeMillis();
        String s = "";
        if (r != null && r == lastReel && lastSent > 0) s = Json.write(Json.map("fps", Math.round((r.sent - lastSent) * 10000f / Math.max(1, now - lastAt)) / 10.0, "want", Math.round(r.want * 10) / 10.0, "late", r.late - lastLate, "flat", flat));
        lastReel = r;
        lastSent = r == null ? 0 : r.sent;
        lastLate = r == null ? 0 : r.late;
        lastAt = now;
        return s;
    }

    /** 正在用的 SurfaceView：取窗口的画面时取不到它，要另外取 */
    SurfaceView under() { View v = view; return lit && v instanceof SurfaceView ? (SurfaceView) v : null; }

    // ------------------------------------------------------------ 停

    /** 放完一段。最后一帧留着，等网页说下一段；一秒没说就收掉 */
    private void over() {
        final int was = seq;
        stop();
        events.end(was, "");
        ui.postDelayed(() -> { if (seq == was && reel == null) close(); }, 1000);
    }

    private void fail(String why) {
        int was = seq;
        close();
        events.end(was, why);
    }

    private void stop() {
        ui.removeCallbacks(watch);
        ui.removeCallbacks(gone);
        lost = false;
        halt();
    }

    /** 等解码器真的放手了再回：画布接下来可能要没了，也可能要给下一段用 */
    private void halt() {
        Reel r = reel;
        reel = null;
        if (r != null) r.quit(true);
    }

    private void drop() {
        stop();
        if (view instanceof TextureView && surface != null) surface.release();
        view = null;
        surface = null;
        lit = given = false;
        if (layer != null) root.removeView(layer);
        layer = null;
    }

    void close() {
        drop();
        seq = 0;
    }
}
