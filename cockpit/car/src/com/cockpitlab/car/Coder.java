package com.cockpitlab.car;

import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Surface;

import com.cockpitlab.core.cam.Eyes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;

/** 给手机看的一路：压成 H.264 送出去。车机的编码器开不起来、半路坏了，就退成一张张的 JPEG，慢一些但能看。 */
final class Coder extends Optics.Out implements Eyes.Watch {
    /** 送进去这么多张还一点东西不出来，算坏了 */
    private static final int STUCK = 75;

    private final Eyes.Sink to;
    private final Handler work;
    private final Optics optics;
    private volatile MediaCodec mc;
    /** 读图用的 */
    private ByteBuffer pix;
    /** 上一次出东西以后又送进去几张 */
    private final AtomicInteger owed = new AtomicInteger();
    private long asked;
    private volatile boolean over;
    private final AtomicInteger waiting = new AtomicInteger();

    /** work 是压 JPEG、收编码结果的线程 */
    Coder(Eyes.Look look, int w, int h, Eyes.Sink to, Handler work, Optics optics, boolean plain) {
        super(look, w, h);
        this.to = to;
        this.work = work;
        this.optics = optics;
        slow = plain;
        if (!plain) try { make(); } catch (IOException | RuntimeException e) { free(); }
        gap = mc == null ? 125 : w > 800 ? 40 : 55;
    }

    private void make() throws IOException {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, (int) (w * h * (w > 800 ? 2.2 : 2.6)));
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 25);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        f.setInteger(MediaFormat.KEY_PRIORITY, 0);
        mc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        mc.setCallback(new MediaCodec.Callback() {
            @Override public void onInputBufferAvailable(MediaCodec c, int i) { }
            @Override public void onOutputBufferAvailable(MediaCodec c, int i, MediaCodec.BufferInfo b) {
                if (over) return;
                owed.set(0);
                try {
                    // 解码参数在 onOutputFormatChanged 里已经送过
                    if (b.size > 0 && (b.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ByteBuffer d = c.getOutputBuffer(i);
                        byte[] a = new byte[b.size];
                        d.position(b.offset);
                        d.get(a);
                        to.frame((b.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 ? 'K' : 'P', a, b.presentationTimeUs);
                    }
                    c.releaseOutputBuffer(i, false);
                } catch (IllegalStateException e) { /* 正在收 */ }
            }
            @Override public void onError(MediaCodec c, MediaCodec.CodecException e) { fall(); }
            @Override public void onOutputFormatChanged(MediaCodec c, MediaFormat m) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                for (String k : new String[]{"csd-0", "csd-1"}) {
                    ByteBuffer b = m.getByteBuffer(k);
                    if (b == null) continue;
                    byte[] a = new byte[b.remaining()];
                    b.duplicate().get(a);
                    o.write(a, 0, a.length);
                }
                to.frame('C', o.toByteArray(), 0);
            }
        }, work);
        mc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        surface = mc.createInputSurface();
        mc.start();
    }

    /** 编码器半路坏了：换成一张张的 JPEG，手机那头不用重连 */
    private void fall() { if (!over) optics.swap(this, () -> { if (mc != null) { free(); gap = 125; } }); }

    /** 停编码器要等它，它和显卡合用硬件，卡住了会一直等下去。另找一个线程去等，别连累画面 */
    private void free() {
        final MediaCodec c = mc;
        final Surface s = surface;
        mc = null;
        surface = null;
        if (c == null) return;
        Thread t = new Thread(() -> {
            try { c.stop(); } catch (RuntimeException e) { /* 还没起来 */ }
            c.release();
            if (s != null) s.release();
        }, "cam-enc-end");
        t.setDaemon(true);
        t.start();
    }

    @Override boolean drawn(final long ns) {
        if (over) return false;
        if (mc != null) { if (owed.incrementAndGet() == STUCK) fall(); return true; }
        if (waiting.get() > 1) return true;
        if (pix == null) pix = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        final Bitmap b = Optics.read(w, h, pix);
        waiting.incrementAndGet();
        work.post(() -> {
            ByteArrayOutputStream o = new ByteArrayOutputStream(w * h / 8);
            b.compress(Bitmap.CompressFormat.JPEG, 62, o);
            b.recycle();
            waiting.decrementAndGet();
            if (!over) to.frame('J', o.toByteArray(), ns / 1000);
        });
        return true;
    }

    @Override boolean failed(String why) { broke(why); return false; }

    /** 手机、设置页那一头会自己再连 */
    @Override void broke(String why) { over = true; to.end(why); }

    @Override void gone() { over = true; free(); }

    @Override public void fresh() {
        long now = SystemClock.uptimeMillis();
        MediaCodec c = mc;
        if (c == null || over || now - asked < 400) return;
        asked = now;
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        try { c.setParameters(b); } catch (IllegalStateException e) { /* 正在收 */ }
    }

    @Override public void close() { if (over && dead) return; over = true; optics.remove(this); }
}
