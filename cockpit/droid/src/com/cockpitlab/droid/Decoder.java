package com.cockpitlab.droid;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Handler;
import android.view.Surface;

import com.cockpitlab.core.cam.CamWire;
import com.cockpitlab.core.cam.Eyes;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * 把一路 H.264 解到一块画布上，车机和手机共用。
 *
 * 只求快：来一张喂一张，解出来已经晚了的不显示，积多了就从最近一张完整的接着解。
 * frame() 任何线程都能叫，不等解码器；别的都在 h 那个线程上。
 */
public final class Decoder implements Eyes.Sink {
    /** 都在 h 上 */
    public interface Host {
        /** 放上去一张 */
        void shown();
        /** 解不下去了，已经收掉 */
        void bad(String why);
    }

    private static final String AVC = "video/avc";
    /** 还没喂进去的最多积这么多。来了完整的一张，前面还积着 LATE 张以上，就直接从它解起 */
    private static final int MOST = 130, LATE = 8;
    /** 微秒。晚了这么久的不显示；可是隔了 STEP 还一张没显示过，晚的也显示；喂了这么久一张不出来，算解码器坏了 */
    private static final long OLD = 120000, STEP = 100000, STUCK = 3000000;

    private final Surface to;
    private final int w, h;
    private final boolean soft;
    private final Handler on;
    private final Host host;
    private final ArrayDeque<CamWire.Frame> q = new ArrayDeque<>();
    private final ArrayDeque<Integer> free = new ArrayDeque<>();
    private MediaCodec mc;
    private byte[] head;
    /** 要等下一张完整的才能接着解；只解完整的，别的不要 */
    private boolean broken = true, keys;
    private volatile boolean over;
    /** 喂进去的最新一张的时刻；最近显示的时间；画面的时刻和这边的钟差多少，取最快到的那张来算 */
    private long fed, shownAt, base = Long.MAX_VALUE, baseAt;
    /** 上一张出来以后又喂了几张，从什么时候起 */
    private int owed;
    private long owedAt;
    private final Runnable pump = this::pump;

    /** w、h 是画面多大，不对也能解，只是起步慢一点。soft 是不用显卡里的解码器 */
    public Decoder(Surface to, int w, int h, boolean soft, Handler on, Host host) {
        this.to = to;
        this.w = w;
        this.h = h;
        this.soft = soft;
        this.on = on;
        this.host = host;
    }

    @Override public void frame(char kind, byte[] data, long us) {
        synchronized (q) {
            if (over || kind == 'P' && (broken || keys)) return;
            if (kind == 'K') { if (q.size() > LATE) skip(); broken = false; }
            else if (q.size() >= MOST) { skip(); broken = true; return; }
            q.add(new CamWire.Frame(kind, us, data));
        }
        on.removeCallbacks(pump);
        on.post(pump);
    }

    @Override public void end(final String why) { on.post(() -> fail(why)); }

    /** 只解完整的：半秒一张，给设置页的小图用，省电。改回来以后要等下一张完整的 */
    public void keys(boolean only) { synchronized (q) { if (keys && !only) broken = true; keys = only; } }

    /** 积着的都不要了，解码用的参数留下 */
    private void skip() {
        CamWire.Frame c = null;
        for (CamWire.Frame f : q) if (f.kind == 'C') c = f;
        q.clear();
        if (c != null) q.add(c);
    }

    /** 收掉。解码器放开画布以后才做 then */
    public void close(final Runnable then) {
        synchronized (q) { over = true; q.clear(); }
        on.post(() -> { shut(); if (then != null) then.run(); });
    }

    // ------------------------------------------------------------ 下面都在 on 上

    private void pump() {
        while (!over) {
            CamWire.Frame f;
            synchronized (q) {
                f = q.peek();
                if (f == null || f.kind != 'C' && mc != null && free.isEmpty()) return;
                q.poll();
            }
            try {
                if (f.kind == 'C') open(f.data);
                else if (mc != null) put(f);
            } catch (IOException | RuntimeException e) { fail("解码器开不起来"); }
        }
    }

    private void open(byte[] c) throws IOException {
        if (mc != null && Arrays.equals(c, head)) return;
        shut();
        MediaCodec x = soft ? software() : MediaCodec.createDecoderByType(AVC);
        try {
            MediaFormat f = MediaFormat.createVideoFormat(AVC, w, h);
            f.setByteBuffer("csd-0", ByteBuffer.wrap(c));
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 << 20);
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
            // 解好一张就给一张，不攒着。前一个是安卓 11 起的写法，后两个是高通自己的，坦克 400 就是高通
            f.setInteger("low-latency", 1);
            if (x.getName().contains("qcom") || x.getName().contains("qti")) {
                f.setInteger("vendor.qti-ext-dec-low-latency.enable", 1);
                f.setInteger("vendor.qti-ext-dec-picture-order.enable", 1);
            }
            x.setCallback(new Calls(), on);
            x.configure(f, to, null, 0);
            x.start();
        } catch (RuntimeException e) { x.release(); throw e; }
        head = c;
        mc = x;
        shownAt = now();
    }

    private static MediaCodec software() throws IOException {
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
            if (!i.isEncoder() && (i.getName().startsWith("OMX.google.") || i.getName().startsWith("c2.android."))) for (String t : i.getSupportedTypes())
                if (t.equalsIgnoreCase(AVC)) return MediaCodec.createByCodecName(i.getName());
        return MediaCodec.createDecoderByType(AVC);
    }

    private void shut() {
        MediaCodec x = mc;
        mc = null;
        free.clear();
        owed = 0;
        if (x == null) return;
        try { x.stop(); } catch (IllegalStateException e) { /* 已经坏了 */ }
        x.release();
    }

    private void fail(String why) {
        if (over) return;
        synchronized (q) { over = true; q.clear(); }
        shut();
        host.bad(why);
    }

    private static long now() { return System.nanoTime() / 1000; }

    private void put(CamWire.Frame f) {
        long t = now();
        // 两边的钟快慢差一点点，所以让它每秒往上爬一毫秒
        base = base == Long.MAX_VALUE ? t - f.us : Math.min(base + (t - baseAt) / 1000, t - f.us);
        baseAt = t;
        int i = free.peek();
        ByteBuffer b = mc.getInputBuffer(i);
        if (b == null || b.capacity() < f.data.length) { synchronized (q) { broken = true; } return; }
        free.poll();
        b.clear();
        b.put(f.data);
        fed = f.us;
        mc.queueInputBuffer(i, 0, f.data.length, f.us, 0);
        if (owed++ == 0) owedAt = t;
        else if (owed > 60 && t - owedAt > STUCK) fail("解码器没有反应");
    }

    private final class Calls extends MediaCodec.Callback {
        @Override public void onInputBufferAvailable(MediaCodec c, int i) { if (c == mc) { free.add(i); pump(); } }

        @Override public void onOutputBufferAvailable(MediaCodec c, int i, MediaCodec.BufferInfo b) {
            if (c != mc) return;
            long t = now();
            owed = 0;
            boolean show = b.presentationTimeUs >= fed || t - b.presentationTimeUs - base < OLD || t - shownAt > STEP;
            try { c.releaseOutputBuffer(i, show); } catch (IllegalStateException e) { return; }
            if (!show) return;
            shownAt = t;
            host.shown();
        }

        @Override public void onError(MediaCodec c, MediaCodec.CodecException e) { if (c == mc) fail("解码出错了"); }
        @Override public void onOutputFormatChanged(MediaCodec c, MediaFormat f) { }
    }
}
