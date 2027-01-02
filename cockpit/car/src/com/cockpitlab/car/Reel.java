package com.cockpitlab.car;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Process;
import android.view.Surface;

import com.cockpitlab.core.theme.Film;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * 放一段本地视频，没有声音。自己一个线程，界面线程不用管。
 *
 * 循环时放到头不收尾：把开头接着喂给解码器，时间往后顺延，接缝处一帧都不断。每一帧照片子里的时刻、对准屏幕刷新的那一下送上屏；
 * 晚了的丢掉，高过 30 帧的隔着放。
 */
final class Reel extends Thread {
    interface Events {
        /** 画面多大，转过的已经换过来。要等 surface() 给了画布才开始放 */
        void size(int w, int h);
        /** 前两帧送上屏了 */
        void first();
        /** 停了：空的是放完了，不空是为什么放不了。叫停的不说 */
        void end(String why);
    }

    /** 片子在哪。在自己的线程里才去问，可以先从安装包里取出来 */
    interface Source { String path() throws IOException; }

    private static final long LATE_NS = 45000000L;
    private final Context ctx;
    private final Source from;
    private final boolean loop;
    /** 画布自己认得“该在哪一刻上屏”，可以早点送；不认得的要等到点再送 */
    private final boolean timed;
    /** 显卡里的解码器用不了时，肯不肯用软件解。自带的背景不值得费这个处理器，停在静图上就行 */
    private final boolean spare;
    private final Film.Beat beat;
    private final Events on;
    private Surface surface;
    private volatile boolean quit;
    /** 送上屏几帧，丢了几帧；seen 是系统说真的显示了几帧，只数开头的。at 是放到片子里的哪一刻，微秒 */
    volatile int sent, late, seen;
    volatile long at;
    /** 片子只有一帧：放上去就不动了，不是停住了。calm 是还不能开解码器，正等着，见 Lull */
    volatile boolean only, calm;
    /** 解码器的名字，软件解的前面写明；说明用 */
    volatile String how = "";
    /** 一秒该放几帧 */
    volatile double want;
    private double fps;
    /** 连着丢了几帧 */
    private int miss;
    /** 片子一遍有多长，微秒。第一遍喂完才知道 */
    private long span;

    Reel(Context ctx, Source from, boolean loop, boolean timed, boolean spare, Film.Beat beat, Events on) {
        super("reel");
        setDaemon(true);
        this.ctx = ctx;
        this.from = from;
        this.loop = loop;
        this.timed = timed;
        this.spare = spare;
        this.beat = beat;
        this.on = on;
    }

    synchronized void surface(Surface s) { surface = s; notifyAll(); }

    /** 停下来。画布马上要被收走时用 wait：等它真的不用了再回，最多半秒 */
    void quit(boolean wait) {
        quit = true;
        interrupt();
        if (wait && Thread.currentThread() != this) try { join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @Override public void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
        String why = "";
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(from.path());
            MediaFormat f = track(ex);
            if (f == null) throw new IOException("里面没有画面");
            fps = rate(ex, f);
            int w = num(f, MediaFormat.KEY_WIDTH), h = num(f, MediaFormat.KEY_HEIGHT), turn = num(f, MediaFormat.KEY_ROTATION) % 180;
            want = fps / Film.every(fps);
            how = w + "×" + h + "，" + Math.round(fps) + " 帧";
            on.size(turn == 0 ? w : h, turn == 0 ? h : w);
            synchronized (this) { while (surface == null && !quit) wait(); }
            calm();
            if (!quit) try { play(ex, f, null); } catch (IOException | RuntimeException e) {
                // 显卡里的解码器被别人占满了，或者不认这种片子：不大的用软件解
                String soft = quit || !spare || sent > 0 || w * (long) h > 1920 * 1088 || fps > 31 ? null : soft(f);
                if (soft == null) throw e;
                ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                play(ex, f, soft);
            }
        } catch (InterruptedException e) { quit = true; }
        catch (IOException | RuntimeException e) { why = "视频放不了：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); }
        finally { ex.release(); }
        if (!quit) on.end(why);
    }

    private void calm() throws InterruptedException {
        long ms = 0;
        for (long n; !quit && (n = Lull.left(ctx, false)) > 0; ms += n) { calm = true; sleep(n = Math.min(n, 500)); }
        if (ms > 0) how += "，录像程序刚停，等了 " + (ms + 500) / 1000 + " 秒才放";
        calm = false;
    }

    static MediaFormat track(MediaExtractor ex) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            if (f.getString(MediaFormat.KEY_MIME).startsWith("video/")) { ex.selectTrack(i); return f; }
        }
        return null;
    }

    static int num(MediaFormat f, String k) { return f.containsKey(k) ? f.getInteger(k) : 0; }

    /** 一秒几帧。文件头里没写的，数开头几十帧 */
    static double rate(MediaExtractor ex, MediaFormat f) {
        try { if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) return f.getInteger(MediaFormat.KEY_FRAME_RATE); } catch (ClassCastException e) { return f.getFloat(MediaFormat.KEY_FRAME_RATE); }
        long a = Long.MAX_VALUE, b = 0;
        int n = 0;
        for (; n < 60 && ex.getSampleTime() >= 0; n++) {
            a = Math.min(a, ex.getSampleTime());
            b = Math.max(b, ex.getSampleTime());
            if (!ex.advance()) { n++; break; }
        }
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        return n > 1 && b > a ? (n - 1) * 1e6 / (b - a) : 30;
    }

    private static String soft(MediaFormat f) {
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos())
            if (!i.isEncoder() && i.getName().startsWith("OMX.google.")) for (String t : i.getSupportedTypes()) if (t.equalsIgnoreCase(f.getString(MediaFormat.KEY_MIME))) return i.getName();
        return null;
    }

    private void play(MediaExtractor ex, MediaFormat f, String soft) throws IOException, InterruptedException {
        MediaCodec c = soft == null ? MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)) : MediaCodec.createByCodecName(soft);
        try {
            how += "，" + (soft == null ? "" : "软件解 ") + c.getName();
            f.setFloat(MediaFormat.KEY_OPERATING_RATE, (float) Math.max(15, Math.min(120, fps)));
            c.configure(f, surface, null, 0);
            if (timed) count(c);
            c.start();
            turn(ex, c);
        } finally {
            try { c.stop(); } catch (IllegalStateException e) { /* 已经坏了 */ }
            c.release();
        }
    }

    private void turn(MediaExtractor ex, MediaCodec c) throws IOException, InterruptedException {
        MediaCodec.BufferInfo b = new MediaCodec.BufferInfo();
        // 这一遍喂了几帧，最早和最晚的时刻；shift 是这一遍往后挪多少
        long from = Long.MAX_VALUE, to = 0, shift = 0;
        int fed = 0, got = 0, every = Film.every(fps);
        boolean over = false;
        while (!quit) {
            for (int i; !over && (i = c.dequeueInputBuffer(0)) >= 0; ) {
                ByteBuffer in = c.getInputBuffer(i);
                int n = ex.readSampleData(in, 0);
                if (n < 0 && loop && fed > 1) {
                    if (span == 0) span = to - from + (to - from) / (fed - 1);
                    shift += span;
                    ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    n = ex.readSampleData(in, 0);
                }
                // 只有一帧的，循环也没有用：放上去停着
                if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); over = true; break; }
                long t = ex.getSampleTime();
                if (span == 0) { from = Math.min(from, t); to = Math.max(to, t); fed++; }
                c.queueInputBuffer(i, 0, n, t + shift, 0);
                ex.advance();
            }
            int o = c.dequeueOutputBuffer(b, 10000);
            if (o < 0) continue;
            boolean last = (b.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            if (b.size > 0 && got++ % every == 0) show(c, o, b.presentationTimeUs); else c.releaseOutputBuffer(o, false);
            if (!last) continue;
            if (sent == 1) { only = true; on.first(); }
            if (loop) synchronized (this) { while (!quit) wait(); }
            return;
        }
    }

    private void show(MediaCodec c, int o, long us) throws InterruptedException {
        long now = System.nanoTime(), due = beat.due(us, now);
        // 晚了的不上屏，赶紧放下一帧；但是最多连着丢五帧，再慢也看得到在动
        if (now - due > LATE_NS && sent > 0 && miss < 5) { miss++; late++; c.releaseOutputBuffer(o, false); return; }
        miss = 0;
        long rest = (due - now) / 1000000 - (timed ? 30 : 8);
        if (rest > 0) sleep(rest);
        at = span > 0 ? us % span : us;
        // 比那次刷新早大半拍，正好那一次被取走
        if (timed) c.releaseOutputBuffer(o, due - 13000000L); else c.releaseOutputBuffer(o, true);
        if (++sent == 2) on.first();
    }

    /** 系统说第几帧真的显示了。只数开头的，在主线程上说 */
    private void count(MediaCodec c) {
        c.setOnFrameRenderedListener((m, t, n) -> {
            if (++seen == 20) try { m.setOnFrameRenderedListener(null, null); } catch (IllegalStateException e) { /* 已经停了 */ }
        }, null);
    }
}
