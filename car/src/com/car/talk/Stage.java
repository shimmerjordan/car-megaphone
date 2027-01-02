package com.car.talk;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

import com.car.talk.link.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;

/**
 * MV 的画面，铺在网页下面；网页打开「大屏」时让出一块透明的地方。
 * 声音归 {@link MusicEngine}，这里只管画面：看声音放到哪了，来早的等一等，来晚的不画，所以音画总是对得上，
 * 换到车外放、升降调也一样。开着车不显示画面，声音照放。
 */
final class Stage implements TextureView.SurfaceTextureListener {
    private static final String TAG = "Stage";
    private static final Stage I = new Stage();
    static Stage get() { return I; }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Context app;
    private TalkHost host;
    private FrameLayout box;
    private TextureView screen;
    private Surface surface;
    /** 网页让出的地方，占整个窗口的几分之几 */
    private float x, y, w, h;
    private boolean seen;
    private volatile boolean asked, driving;
    private volatile String path, note = "";
    /** 画面多大，0 = 还不知道 */
    private int vw, vh;
    /** 换一次加一，旧的那条线程自己收尾 */
    private volatile int turn;

    private Stage() { }

    // ---------------------------------------------------------------- 只在界面线程用

    View view(Context activity, TalkHost t) {
        app = activity.getApplicationContext();
        host = t;
        asked = false;
        clear();
        box = new FrameLayout(activity);
        box.setBackgroundColor(0xFF000000);
        box.setVisibility(View.GONE);
        box.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) { if (r - l != or - ol || b - t != ob - ot) place(); }
        });
        return box;
    }
    void drop(View v) { if (box != v) return; asked = false; look(); clear(); box = null; }
    void seen(boolean yes) { seen = yes; look(); }

    /** 每半秒看一眼：该不该有画面 */
    private final Runnable look = new Runnable() { @Override public void run() { look(); } };
    private void look() {
        main.removeCallbacks(look);
        if (box == null) return;
        boolean on = asked && seen;
        driving = on && host.driving();
        if (on != (box.getVisibility() == View.VISIBLE)) { box.setVisibility(on ? View.VISIBLE : View.GONE); host.staged(on); }
        if (on && path != null && !driving) {
            if (screen == null) {
                screen = new TextureView(box.getContext());
                screen.setSurfaceTextureListener(this);
                box.addView(screen, new FrameLayout.LayoutParams(1, 1));
                place();
            }
        } else clear();
        if (on) main.postDelayed(look, 500);
    }

    private void clear() {
        turn++;
        if (screen != null && box != null) box.removeView(screen);
        screen = null;
    }

    /** 画面按原来的比例放进那块地方，放正中间 */
    private void place() {
        if (screen == null || box == null || box.getWidth() == 0) return;
        float W = box.getWidth() * w, H = box.getHeight() * h, k = vw == 0 ? 0 : Math.min(W / vw, H / vh);
        int a = Math.max(1, Math.round(vw * k)), b = Math.max(1, Math.round(vh * k));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(a, b);
        p.leftMargin = Math.round(box.getWidth() * x + (W - a) / 2);
        p.topMargin = Math.round(box.getHeight() * y + (H - b) / 2);
        screen.setLayoutParams(p);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int a, int b) {
        final String from = path;
        final int me = ++turn;
        final Surface s = surface = new Surface(t);
        if (from != null) new Thread(new Runnable() { @Override public void run() { try { film(from, s, me); } finally { s.release(); } } }, "film").start();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int a, int b) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { turn++; surface = null; return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }

    // ---------------------------------------------------------------- 别的线程叫

    /** 网页说画面放哪；w = 0 收起来 */
    void show(final double x, final double y, final double w, final double h) {
        main.post(new Runnable() {
            @Override public void run() {
                Stage.this.x = part(x); Stage.this.y = part(y); Stage.this.w = part(w); Stage.this.h = part(h);
                asked = w > 0 && h > 0;
                look();
                place();
            }
        });
    }
    private static float part(double v) { return (float) (v >= 0 && v <= 1 ? v : 0); }

    /** 换歌了。空 = 没在放，或者没有画面 */
    void song(final String p) {
        note = "";
        main.post(new Runnable() { @Override public void run() { if (p == null ? path == null : p.equals(path)) return; path = p; vw = vh = 0; clear(); look(); } });
    }

    /** 大屏开着没有；开着车，画面收起来了；画面放不了，为什么 */
    JSONObject json() throws JSONException { return new JSONObject().put("on", asked).put("drive", driving).put("note", note); }

    // ---------------------------------------------------------------- 画面

    private void size(final int a, final int b, final int me) {
        main.post(new Runnable() { @Override public void run() { if (me == turn && a > 0 && b > 0) { vw = a; vh = b; place(); } } });
    }

    private void film(String from, Surface to, int me) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec c = null;
        int drawn = 0, late = 0;
        try {
            ex.setDataSource(from);
            MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount() && f == null; i++) {
                MediaFormat t = ex.getTrackFormat(i);
                if (!String.valueOf(t.getString(MediaFormat.KEY_MIME)).startsWith("video/")) continue;
                ex.selectTrack(i);
                f = t;
            }
            if (f == null) return;
            shape(f, f, me);
            for (long ms; me == turn && (ms = CockpitLink.get(app).calm()) > 0; ) nap((int) Math.min(ms, 300));
            if (me != turn) return;
            c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            c.configure(f, to, null, 0);
            c.start();
            Log.i(TAG, "画面 " + f.getString(MediaFormat.KEY_MIME) + " " + vw + "x" + vh + " " + c.getName());
            MusicEngine m = MusicEngine.peek();
            MediaCodec.BufferInfo k = new MediaCodec.BufferInfo();
            int held = -1;                                  // 手里有一帧，等到点再画
            boolean end = false;
            long was = -1, at = 0, moved = System.nanoTime(), shown = 0, sought = 0;
            while (me == turn) {
                long now = m.clock(), t = System.nanoTime();
                if (now < 0) { nap(30); continue; }
                /* 拖了进度、换到另一边放：从那里重新解 */
                boolean jump = was < 0 || now < was - 200000 || now > was + (t - at) / 1000 + 400000;
                if (held >= 0 && k.presentationTimeUs < now - 1500000 && t - sought > 3000000000L) jump = true;        // 解得太慢，跳过去
                was = now;
                at = t;
                if (jump) {
                    held = -1;
                    end = false;
                    c.flush();
                    ex.seekTo(now, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    sought = moved = t;
                }
                for (int i; !end && (i = c.dequeueInputBuffer(0)) >= 0; ) {
                    ByteBuffer b = c.getInputBuffer(i);
                    int n = b == null ? -1 : ex.readSampleData(b, 0);
                    end = n < 0;
                    c.queueInputBuffer(i, 0, Math.max(0, n), end ? 0 : ex.getSampleTime(), end ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (!end) ex.advance();
                }
                if (held < 0) {
                    int o = c.dequeueOutputBuffer(k, 8000);
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { shape(c.getOutputFormat(), f, me); continue; }
                    if (o < 0) {
                        if (!end && t - moved > 8000000000L) throw new IllegalStateException("解码器不动了");
                        continue;
                    }
                    moved = t;
                    if (k.size == 0 && (k.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { c.releaseOutputBuffer(o, false); nap(50); continue; }
                    held = o;
                }
                long early = k.presentationTimeUs - now;
                if (early > 25000) { moved = t; nap((int) Math.min(20, early / 1000 - 15)); continue; }
                /* 晚太多的不画；一直赶不上的话，半秒也画一帧，别定住 */
                boolean draw = early > -80000 || t - shown > 500000000L;
                if (draw) { c.releaseOutputBuffer(held, t + Math.max(0, early) * 1000); shown = t; drawn++; }
                else { c.releaseOutputBuffer(held, false); late++; }
                held = -1;
            }
        } catch (Exception e) {
            Log.w(TAG, "画面放不了 " + from + ": " + e);
            if (me == turn) note = "这个视频的画面车机解不开，只有声音";
        } finally {
            if (c != null) { try { c.stop(); } catch (RuntimeException ignore) { } c.release(); }
            ex.release();
            if (drawn + late > 0) Log.i(TAG, "画面停了：画了 " + drawn + " 帧，来不及 " + late + " 帧");
        }
    }

    /** 裁掉边上的、像素不是正方形的，都算进去 */
    private void shape(MediaFormat f, MediaFormat in, int me) {
        int a = f.getInteger(MediaFormat.KEY_WIDTH), b = f.getInteger(MediaFormat.KEY_HEIGHT);
        if (f.containsKey("crop-right") && f.containsKey("crop-left")) a = f.getInteger("crop-right") - f.getInteger("crop-left") + 1;
        if (f.containsKey("crop-bottom") && f.containsKey("crop-top")) b = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1;
        if (in.containsKey("sar-width") && in.containsKey("sar-height") && in.getInteger("sar-height") > 0) a = Math.round(a * (float) in.getInteger("sar-width") / in.getInteger("sar-height"));
        int r = in.containsKey(MediaFormat.KEY_ROTATION) ? in.getInteger(MediaFormat.KEY_ROTATION) : 0;
        size(r % 180 == 0 ? a : b, r % 180 == 0 ? b : a, me);
    }

    private static void nap(int ms) { try { Thread.sleep(Math.max(1, ms)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
}
