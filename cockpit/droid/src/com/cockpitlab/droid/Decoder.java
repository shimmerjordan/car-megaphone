package com.cockpitlab.droid;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.view.Surface;

import com.cockpitlab.core.cam.CamWire;
import com.cockpitlab.core.cam.Eyes;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * 把一路 H.264 解到一块画布上。
 *
 * 只求快：来一张喂一张，解出来已经晚了的不显示，积多了就从最近一张完整的接着解。
 * frame() 任何线程都能叫，不等解码器；别的都在 on 那个线程上。
 *
 * 显卡里的解码器和显卡、仪表系统的编码器合用一套硬件，硬件卡住时那个线程会一直等在里面。卡没卡住由用它的人来问 late()，
 * 要换就换，谁也不用去等它；它哪天醒了，会自己把东西收好。
 */
public final class Decoder implements Eyes.Sink {
    public interface Host {
        /** 放上去一张。在 on 上 */
        void shown();
        /** 解不下去了，只说一次。在 on 上 */
        void bad(String why);
        /** 送画面的那一头说不会再有了，不怪解码器。在 on 上 */
        void ended(String why);
    }

    private static final String AVC = "video/avc";
    /** 还没喂进去的最多积这么多。来了完整的一张，前面还积着 LATE 张以上，就直接从它解起 */
    private static final int MOST = 130, LATE = 8;
    /** 微秒。晚了这么久的不显示；可是隔了 STEP 还一张没显示过，晚的也显示；来的画面断过 GAP 以上，欠着的重新算；一直晚 SLOW 以上、晚了 LONG 这么久，就是跟不上 */
    private static final long OLD = 120000, STEP = 100000, GAP = 1000000, SLOW = 150000, LONG = 2000000;
    /** 欠着几张以上才算没解出来。只解完整的时候来得慢，少等几张 */
    private static final int FEW = 6, FEWER = 2;
    /** 喂进去的记多少张，要是二的几次方 */
    private static final int KEPT = 64;

    private final Surface to;
    private final int w, h;
    private final boolean soft;
    private final Handler on;
    /** 自己起的线程。用的是别人的就是空的 */
    private final HandlerThread own;
    private final Host host;
    private final ArrayDeque<CamWire.Frame> q = new ArrayDeque<>();
    private final ArrayDeque<Integer> free = new ArrayDeque<>();
    private MediaCodec mc;
    private byte[] head;
    /** 要等下一张完整的才能接着解；只解完整的，别的不要 */
    private boolean broken = true, keys;
    private volatile boolean over, born;
    /** 喂进去的最新一张的时刻；最近显示的时间；画面的时刻和这边的钟差多少，取最快到的那张来算 */
    private long fed, shownAt, base = Long.MAX_VALUE, baseAt;
    /** 最近来的一张；上一张解出来以后，又来的头一张，都是时间，0 是没有；从那时起来了几张。q 锁着用 */
    private long came, owed;
    private int owes;
    /** 从什么时候起一直解得晚，0 是没有；最近一次解出来 */
    private volatile long slowAt, outAt, putAt;
    /** 喂进去还没出来的：哪一张、什么时候喂的 */
    private final long[] inUs = new long[KEPT], inAt = new long[KEPT];
    private int inHead, inTail;
    /** 上次 tally 以后：解出来几张、显示几张、一共花了多久、最久的一张、因为积多了跳过几次。q 锁着用 */
    private int out, show, skips;
    private long took, worst;
    private final Runnable pump = this::pump;

    /** w、h 是画面多大，不对也能解，只是起步慢一点。soft 是不用显卡里的解码器。on 是空的就自己起一个线程，收的时候一起收 */
    public Decoder(Surface to, int w, int h, boolean soft, Handler on, Host host) {
        this.to = to;
        this.w = w;
        this.h = h;
        this.soft = soft;
        own = on == null ? new HandlerThread("cam-dec", Process.THREAD_PRIORITY_DISPLAY) : null;
        if (own != null) own.start();
        this.on = own == null ? on : new Handler(own.getLooper());
        this.host = host;
    }

    @Override public void frame(char kind, byte[] data, long us) {
        synchronized (q) {
            if (over || kind == 'P' && (broken || keys)) return;
            if (kind != 'C') {
                long t = now();
                if (owed == 0 || t - came > GAP) { owed = t; owes = 0; }
                came = t;
                owes++;
            }
            if (kind == 'K') { if (q.size() > LATE) skip(); broken = false; }
            else if (q.size() >= MOST) { skip(); broken = true; return; }
            q.add(new CamWire.Frame(kind, us, data));
        }
        on.removeCallbacks(pump);
        on.post(pump);
    }

    // ------------------------------------------------------------ 它还好吗，任何线程都能问，不等

    /** 画面一直在来，有多久一张都没解出来了，毫秒。没有画面来、刚来几张，都是 0 */
    public long late() { synchronized (q) { return owed == 0 || owes <= (keys ? FEWER : FEW) ? 0 : (came - owed) / 1000; } }

    /** 解出来过 */
    public boolean born() { return born; }

    /** 刚刚还在往画布上放 */
    public boolean going() { long a = putAt; return a != 0 && now() - a < GAP; }

    /** 解得出来，可是一直晚，越看越不是现在的 */
    public boolean slow() { long a = slowAt, t = now(); return a != 0 && t - a > LONG && t - outAt < GAP; }

    /** 上次问了以后怎么样：解出来几张、显示几张、平均花几毫秒、最久几毫秒、跳过几次 */
    public int[] tally() {
        synchronized (q) {
            int[] r = {out, show, out == 0 ? 0 : (int) (took / out / 1000), (int) (worst / 1000), skips};
            out = show = skips = 0;
            took = worst = 0;
            return r;
        }
    }

    @Override public void end(final String why) { on.post(() -> { if (stop()) host.ended(why); }); }

    /** 只解完整的：半秒一张，给设置页的小图用，省电。改回来以后要等下一张完整的 */
    public void keys(boolean only) { synchronized (q) { if (keys && !only) broken = true; keys = only; } }

    /** 积着的都不要了，解码用的参数留下 */
    private void skip() {
        skips++;
        CamWire.Frame c = null;
        for (CamWire.Frame f : q) if (f.kind == 'C') c = f;
        q.clear();
        if (c != null) q.add(c);
    }

    /** 收掉，不等。解码器放开画布以后才做 then */
    public void close(final Runnable then) {
        synchronized (q) { over = true; q.clear(); }
        on.post(() -> { shut(); if (then != null) then.run(); });
        if (own != null) own.quitSafely();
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
            // 卡在上面那一步的时候，可能已经不要了
            if (over) { x.release(); return; }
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
        inHead = inTail = 0;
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
        if (x == null) return;
        try { x.stop(); } catch (IllegalStateException e) { /* 已经坏了 */ }
        x.release();
    }

    private void fail(String why) { if (stop()) host.bad(why); }

    /** 返回 false 是早就停了 */
    private boolean stop() {
        synchronized (q) { if (over) return false; over = true; q.clear(); }
        shut();
        return true;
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
        if (inTail - inHead == KEPT) inHead++;
        inUs[inTail & KEPT - 1] = f.us;
        inAt[inTail++ & KEPT - 1] = t;
        mc.queueInputBuffer(i, 0, f.data.length, f.us, 0);
    }

    /** 这一张从喂进去到出来花了多久，微秒。对不上号的算 0 */
    private long spent(long us, long t) {
        while (inHead != inTail && inUs[inHead & KEPT - 1] <= us) { int i = inHead++ & KEPT - 1; if (inUs[i] == us) return t - inAt[i]; }
        return 0;
    }

    private final class Calls extends MediaCodec.Callback {
        @Override public void onInputBufferAvailable(MediaCodec c, int i) { if (c == mc) { free.add(i); pump(); } }

        @Override public void onOutputBufferAvailable(MediaCodec c, int i, MediaCodec.BufferInfo b) {
            if (c != mc) return;
            long t = now(), past = t - b.presentationTimeUs - base, d = spent(b.presentationTimeUs, t);
            boolean see = b.presentationTimeUs >= fed || past < OLD || t - shownAt > STEP;
            synchronized (q) { owed = 0; out++; if (see) show++; took += d; worst = Math.max(worst, d); }
            born = true;
            outAt = t;
            if (past < SLOW) slowAt = 0; else if (slowAt == 0) slowAt = t;
            try { c.releaseOutputBuffer(i, see); } catch (IllegalStateException e) { return; }
            if (!see) return;
            shownAt = putAt = t;
            host.shown();
        }

        @Override public void onError(MediaCodec c, MediaCodec.CodecException e) { if (c == mc) fail("解码出错了"); }
        @Override public void onOutputFormatChanged(MediaCodec c, MediaFormat f) { }
    }
}
