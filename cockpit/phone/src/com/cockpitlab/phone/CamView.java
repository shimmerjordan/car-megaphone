package com.cockpitlab.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.cockpitlab.core.cam.CamWire;
import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.droid.Decoder;

import java.io.IOException;
import java.util.Map;

/**
 * 一路摄像头的画面：自己连车机、解码、断了重连。停住的画面会骗人，所以一断就盖上，写明原因。
 *
 * 环视的几路，车机把原样的画面转过来，怎么转、怎么翻、放大哪里由这里照着摆，改了不用重连。
 */
final class CamView extends FrameLayout implements TextureView.SurfaceTextureListener {
    /** 多久没有新画面就算停了 */
    private static final long STILL = 2500;
    /** 没成的隔多久再连，一次比一次久；顺利播了这么久，前面没成的就不算了 */
    private static final int AGAIN = 1500, LONGEST = 30000, STEADY = 10000;
    /** 几路的解码都在这一个线程上。前一个放开画布，后一个才接得上，所以不能各用各的 */
    private static Handler dec;

    private final Link link;
    private final TextureView video;
    private final ImageView stills;
    private final TextView note, name;
    private final int wide;
    private String cam = "", seat = "";
    private Eyes.Look look = Eyes.Look.PLAIN;
    private float aspect = 4 / 3f;
    private int cw = 1280, ch = 960;
    private volatile Surface surface;
    private volatile long seen;
    private Pull pull;
    private boolean on;

    /** wide 是要多宽的画面。环视的不管这个，总是原样的 */
    CamView(Context c, Link link, int wide) {
        super(c);
        this.link = link;
        this.wide = wide;
        setBackgroundColor(0xFF000000);
        video = new TextureView(c);
        video.setSurfaceTextureListener(this);
        stills = new ImageView(c);
        stills.setScaleType(ImageView.ScaleType.FIT_CENTER);
        note = Kit.text(c, "正在打开…", 14, Kit.SUB, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(Kit.dp(12), 0, Kit.dp(12), 0);
        note.setBackgroundColor(0xFF000000);
        name = Kit.text(c, "", 14, Kit.INK, true);
        name.setBackground(Kit.box(0x99000000, 4));
        name.setPadding(Kit.dp(8), Kit.dp(2), Kit.dp(8), Kit.dp(3));
        LayoutParams p = new LayoutParams(Kit.WRAP, Kit.WRAP, Gravity.TOP | Gravity.START);
        p.setMargins(Kit.dp(6), Kit.dp(6), 0, 0);
        addView(video, new LayoutParams(Kit.FULL, Kit.FULL, Gravity.CENTER));
        addView(stills, new LayoutParams(Kit.FULL, Kit.FULL, Gravity.CENTER));
        addView(note, new LayoutParams(Kit.FULL, Kit.FULL));
        addView(name, p);
    }

    private static synchronized Handler dec() {
        if (dec == null) {
            HandlerThread t = new HandlerThread("cam-dec", Process.THREAD_PRIORITY_DISPLAY);
            t.start();
            dec = new Handler(t.getLooper());
        }
        return dec;
    }

    String cam() { return cam; }

    /** 看哪一路。m 是车机报来的那一条 */
    void of(Map<String, Object> m) {
        cw = (int) Json.num(m, "w", 1280);
        ch = (int) Json.num(m, "h", 960);
        Kit.set(name, Json.str(m, "name", ""));
        setContentDescription("摄像头 " + Json.str(m, "name", ""));
        Eyes.Look k = Eyes.Look.of(Json.obj(m.get("look")));
        String id = Json.str(m, "id", ""), side = Json.str(m, "seat", "");
        // 车机怎么拉直，看它在哪一边，换了边也要重新开始
        boolean mine = pull != null && pull.mine, same = id.equals(cam) && (mine ? k.view.equals(look.view) : k.equals(look) && (side.equals(seat) || k.view.equals(Eyes.Look.RAW)));
        seat = side;
        if (same && k.equals(look)) return;
        cam = id;
        look = k;
        float a = cw > 0 && ch > 0 ? k.lies() ? ch / (float) cw : cw / (float) ch : 4 / 3f;
        if (a != aspect) { aspect = a; requestLayout(); }
        // 换了一路，或者画面要车机重新摆：重新开始收
        if (same) place(); else if (on) { stop(); start(); }
    }

    /** 画面按原来的比例放在中间，四周留黑 */
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int w = r - l, h = b - t, vw = Math.min(w, Math.round(h * aspect)), vh = Math.min(h, Math.round(w / aspect));
        video.layout((w - vw) / 2, (h - vh) / 2, (w + vw) / 2, (h + vh) / 2);
        place();
    }

    /** 收到的是原样的就自己转、翻、放大：原图上那四个角，摆到画面的四个角 */
    private void place() {
        Matrix m = new Matrix();
        int w = video.getWidth(), h = video.getHeight();
        if (pull != null && pull.mine && w > 0 && h > 0) {
            float[] c = look.corners(), from = new float[6];
            for (int i = 0; i < 6; i++) from[i] = c[i] * (i % 2 == 0 ? w : h);
            m.setPolyToPoly(from, 0, new float[]{0, 0, w, 0, 0, h}, 0, 3);
        }
        video.setTransform(m);
        video.invalidate();
    }

    void start() {
        on = true;
        if (pull != null || cam.isEmpty()) return;
        tell("正在打开…");
        seen = 0;
        pull = new Pull(cam);
        pull.start();
        removeCallbacks(still);
        postDelayed(still, 1000);
    }

    void stop() {
        on = false;
        removeCallbacks(still);
        if (pull != null) pull.end();
        pull = null;
    }

    /** 正等着重连的话马上就连。返回 false 表示用不着 */
    boolean again() { return pull != null && pull.hurry(); }

    private final Runnable still = new Runnable() {
        @Override public void run() {
            if (!on) return;
            if (seen != 0 && now() - seen > STILL) { seen = 0; tell("画面停了，在等…"); }
            postDelayed(this, 500);
        }
    };

    private static long now() { return System.nanoTime() / 1000000; }

    private void tell(final String s) { post(() -> { Kit.set(note, s); Kit.show(note, !s.isEmpty()); }); }

    // ------------------------------------------------------------ 收画面

    /** 一直收一路，断了自己再连，直到不看了 */
    private final class Pull extends Thread implements Decoder.Host {
        private final String id;
        /** 收到的画面是原样的，要自己摆 */
        volatile boolean mine;
        private volatile boolean over, asleep;
        private volatile CarClient.Stream stream;
        private volatile Decoder film;
        private volatile String broken;

        Pull(String id) { super("cam-" + id); this.id = id; setDaemon(true); }

        /** 不看了。断开要和车机说一声，不能在界面线程上 */
        void end() {
            over = true;
            interrupt();
            Decoder d = film;
            if (d != null) d.close(null);
            hang();
        }

        private void hang() {
            final CarClient.Stream s = stream;
            stream = null;
            if (s != null) link.io.execute(s::close);
        }

        boolean hurry() {
            if (!asleep) return false;
            interrupt();
            return true;
        }

        @Override public void run() {
            for (int wait = AGAIN, bads = 0; !over; wait = Math.min(LONGEST, wait * 2)) {
                long from = now();
                broken = null;
                String why = once(bads > 1);
                if (over) return;
                if (broken != null) { why = broken; bads++; }
                if (now() - from > STEADY + 1000 && seen != 0) wait = AGAIN;
                seen = 0;
                tell(wait > 5000 ? why + "\n点一下马上再试" : why);
                // 一直不行就慢慢来，别老去敲车机
                asleep = true;
                try { Thread.sleep(wait); } catch (InterruptedException e) { wait = AGAIN / 2; tell("正在打开…"); }
                asleep = false;
            }
        }

        /** 连一次，收到断为止。返回为什么断了 */
        private String once(boolean soft) {
            try {
                CarClient c = link.client;
                if (c == null) return "没有连上车机";
                CarClient.Stream s = stream = c.open("/api/cam?raw=1&id=" + CarClient.enc(id) + "&w=" + wide, 6000);
                if (over) { hang(); return ""; }
                if (mine) mine(false);
                for (CamWire.Frame f; !over && (f = CamWire.read(s.in)) != null; ) {
                    if (f.kind == 'E') return f.text();
                    if (f.kind == 'N') { if (seen == 0 && f.data.length > 0) tell(f.text()); }
                    else if (f.kind == 'L') mine(true);
                    else if (f.kind == 'J') picture(f.data);
                    else film(soft).frame(f.kind, f.data, f.us);
                }
                return "画面断了，正在重连…";
            } catch (IOException | RuntimeException e) { return Link.say(e); }
            finally {
                Decoder d = film;
                film = null;
                if (d != null) d.close(null);
                hang();
            }
        }

        private void mine(boolean v) { mine = v; post(CamView.this::place); }

        private Decoder film(boolean soft) throws IOException {
            if (film != null) return film;
            for (int i = 0; surface == null && i < 40 && !over; i++) try { Thread.sleep(50); } catch (InterruptedException e) { break; }
            Surface to = surface;
            if (to == null) throw new IOException("画面还没准备好");
            Decoder d = film = new Decoder(to, cw, ch, soft, dec(), this);
            if (over) d.close(null);
            return d;
        }

        private void picture(byte[] b) {
            final Bitmap m = BitmapFactory.decodeByteArray(b, 0, b.length);
            if (m == null || over) return;
            post(() -> stills.setImageBitmap(m));
            fresh();
        }

        private void fresh() {
            boolean first = seen == 0;
            seen = now();
            if (first && !over) tell("");
        }

        @Override public void shown() {
            if (seen == 0) post(() -> stills.setImageDrawable(null));
            fresh();
        }

        @Override public void bad(String why) { broken = "手机" + why; hang(); }
    }

    // ------------------------------------------------------------ 画布

    @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { surface = new Surface(t); place(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }

    /** 解码器放开以后才能收，所以自己收 */
    @Override public boolean onSurfaceTextureDestroyed(final SurfaceTexture t) {
        final Surface s = surface;
        surface = null;
        if (on) { stop(); start(); }
        dec().post(() -> { if (s != null) s.release(); t.release(); });
        return false;
    }

    @Override public void setVisibility(int v) { super.setVisibility(v); if (v != View.VISIBLE) stop(); }
}
