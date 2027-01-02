package com.car.talk.phone;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Handler;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * 把一路 H.264 解到一块画布上。和座舱里的 Decoder 是同一套办法，手机包里不带座舱的代码，所以这里有自己的一份。
 *
 * 只求快：来一张喂一张，晚了的不显示，积多了就从最近一张完整的接着解。
 * frame() 任何线程都能叫，不等解码器；别的都在 on 那个线程上。几路合用一个 on，前一个放开画布，后一个才接得上。
 */
final class EyeTape {
    interface Host {
        /** 放上去一张。在 on 上 */
        void shown(EyeTape t);
        /** 解不下去了，只说一次。任何线程 */
        void bad(EyeTape t, String why);
    }

    private static final class Frame {
        final char kind;
        final long us;
        final byte[] data;
        Frame(char kind, long us, byte[] data) { this.kind = kind; this.us = us; this.data = data; }
    }

    private static final String AVC = "video/avc";
    /** 还没喂进去的最多积这么多。来了完整的一张，前面还积着 LATE 张以上，就直接从它解起 */
    private static final int MOST = 130, LATE = 8, FEW = 6;
    /** 微秒。晚了 OLD 就不显示，可是隔了 STEP 还一张没显示过的，晚的也显示；画面一直在来，过了 STUCK、多过 FEW 张，却一张没解出来，就是卡住了；断过 GAP 以上的重新算 */
    private static final long OLD = 120000, STEP = 100000, STUCK = 3000000, GAP = 1000000;

    private final Surface to;
    private final boolean soft;
    private final Handler on;
    private final Host host;
    private final ArrayDeque<Frame> q = new ArrayDeque<Frame>();
    private final ArrayDeque<Integer> free = new ArrayDeque<Integer>();
    private MediaCodec mc;
    private byte[] head;
    /** 要等下一张完整的才能接着解 */
    private boolean broken = true;
    private volatile boolean over;
    /** 喂进去的最新一张的时刻；最近显示的时间；画面的时刻和手机的钟差多少，取最快到的那张来算 */
    private long fed, shownAt, base = Long.MAX_VALUE, baseAt;
    /** 最近来的一张；上一张解出来以后，又来的头一张，都是时间，0 是没有；从那时起来了几张。拿着 q 用 */
    private long came, owed;
    private int owes;
    /** pump 已经排上了，还没轮到。拿着 q 用 */
    private boolean due;
    private final Runnable pump = new Runnable() { @Override public void run() { synchronized (q) { due = false; } pump(); } };

    /** soft 是不用芯片里的解码器，用系统带的软件解 */
    EyeTape(Surface to, boolean soft, Handler on, Host host) {
        this.to = to;
        this.soft = soft;
        this.on = on;
        this.host = host;
    }

    void frame(char kind, byte[] data, long us) {
        boolean jam = false;
        synchronized (q) {
            if (over || kind == 'P' && broken) return;
            if (kind != 'C') {
                long t = now();
                if (owed == 0 || t - came > GAP) { owed = t; owes = 0; }
                came = t;
                jam = ++owes > FEW && t - owed > STUCK;
            }
            if (jam) { over = true; q.clear(); }
            else {
                if (kind == 'K') { if (q.size() > LATE) skip(); broken = false; }
                else if (q.size() >= MOST) { skip(); broken = true; return; }
                q.add(new Frame(kind, us, data));
                /* 几路合用一个线程，排上了就别再动：每来一张都重新排到最后，别的几路一忙，它就一直轮不到 */
                if (due) return;
                due = true;
            }
        }
        if (jam) host.bad(this, "解码器没有反应"); else on.post(pump);
    }

    /** 积着的都不要了，解码用的参数留下 */
    private void skip() {
        Frame c = null;
        for (Frame f : q) if (f.kind == 'C') c = f;
        q.clear();
        if (c != null) q.add(c);
    }

    /** 收掉，不等 */
    void close() {
        synchronized (q) { over = true; q.clear(); }
        on.post(new Runnable() { @Override public void run() { shut(); } });
    }

    // ------------------------------------------------------------ 下面都在 on 上

    private void pump() {
        while (!over) {
            Frame f;
            synchronized (q) {
                f = q.peek();
                if (f == null || f.kind != 'C' && mc != null && free.isEmpty()) return;
                q.poll();
            }
            try {
                if (f.kind == 'C') open(f.data);
                else if (mc != null) put(f);
            } catch (IOException | RuntimeException e) { fail("解码器打不开"); }
        }
    }

    private void open(byte[] c) throws IOException {
        if (mc != null && Arrays.equals(c, head)) return;
        shut();
        MediaCodec x = soft ? software() : MediaCodec.createDecoderByType(AVC);
        try {
            if (over) { x.release(); return; }
            /* 真正多大写在画面的参数里，这里只是给解码器估个数 */
            MediaFormat f = MediaFormat.createVideoFormat(AVC, 1280, 960);
            f.setByteBuffer("csd-0", ByteBuffer.wrap(c));
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 << 20);
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
            /* 解好一张就给一张，不攒着。前一个是安卓 11 起的写法，后两个是高通自己的 */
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
        synchronized (q) { owed = 0; }       // 前面在等别的几路打开，不能算它没反应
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
        if (x == null) return;
        try { x.stop(); } catch (IllegalStateException e) { /* 已经坏了 */ }
        x.release();
    }

    private void fail(String why) {
        synchronized (q) { if (over) return; over = true; q.clear(); }
        shut();
        host.bad(this, why);
    }

    private static long now() { return System.nanoTime() / 1000; }

    private void put(Frame f) {
        long t = now();
        /* 两边的钟快慢差一点点，所以让它每秒往上爬一毫秒 */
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
    }

    private final class Calls extends MediaCodec.Callback {
        @Override public void onInputBufferAvailable(MediaCodec c, int i) { if (c == mc) { free.add(i); pump(); } }

        @Override public void onOutputBufferAvailable(MediaCodec c, int i, MediaCodec.BufferInfo b) {
            if (c != mc) return;
            long t = now();
            synchronized (q) { owed = 0; }
            boolean show = b.presentationTimeUs >= fed || t - b.presentationTimeUs - base < OLD || t - shownAt > STEP;
            if (show) { shownAt = t; host.shown(EyeTape.this); }
            try { c.releaseOutputBuffer(i, show); } catch (IllegalStateException e) { /* 刚好收掉了 */ }
        }

        @Override public void onError(MediaCodec c, MediaCodec.CodecException e) { if (c == mc) fail("解码出错"); }
        @Override public void onOutputFormatChanged(MediaCodec c, MediaFormat f) { }
    }
}
