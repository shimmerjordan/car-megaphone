package com.cockpitlab.car;

import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;

import com.cockpitlab.core.theme.Film;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 把太大的视频压小：最多 1600×900 那么多点，一秒 30 帧，H.264，声音不要。在后台慢慢压，不和画面抢显卡。
 * 先写在 .part 里，成了才改成 to；to 可以就是 from，那就是成了才换掉。不成的时候原片一个字节都没动。
 *
 * 一帧帧地走：取出来，解到一张贴图上，缩小了画到编码器的画布上，写进文件。内存里一直只有几帧。
 */
final class Shrink extends Thread {
    /** 在压的那个线程上叫 */
    interface Watch {
        /** 压到百分之几，变了才说 */
        void at(int percent);
        /** 完了：空的是压好了，不空是为什么没压成。叫停的也会说 */
        void done(String why);
    }

    private static final String AVC = "video/avc";
    /** 一帧至少用这么久：比照常放快一点就够 */
    private static final long PACE_MS = 25, STALL_MS = 10000, SPARE = 200L << 20;
    private final File from, to;
    private final Watch watch;
    private volatile boolean quit;

    Shrink(File from, File to, Watch watch) {
        super("shrink");
        setDaemon(true);
        this.from = from;
        this.to = to;
        this.watch = watch;
    }

    /** 这个视频为什么要压，空的是不用。只读文件头，也要几十毫秒，别在主线程上问 */
    static String heavy(File f) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(f.getPath());
            MediaFormat t = Reel.track(ex);
            if (t == null) return "";
            long us = length(t);
            return Film.heavy(Reel.num(t, MediaFormat.KEY_WIDTH), Reel.num(t, MediaFormat.KEY_HEIGHT), Reel.rate(ex, t), us > 0 ? f.length() * 8000000 / us : 0);
        } catch (IOException | RuntimeException e) { return ""; }
        finally { ex.release(); }
    }

    void cancel() { quit = true; interrupt(); }

    private static long length(MediaFormat t) { return t.containsKey(MediaFormat.KEY_DURATION) ? t.getLong(MediaFormat.KEY_DURATION) : 0; }

    @Override public void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        File part = new File(to.getPath() + ".part");
        String why = "";
        try {
            work(part);
            if (!part.renameTo(to)) why = "压好了，可是存不进去";
        } catch (InterruptedException e) { why = "停下了"; }
        catch (IOException | RuntimeException e) { why = quit ? "停下了" : "压不了：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); }
        if (!why.isEmpty()) part.delete();
        watch.done(why);
    }

    private void work(File part) throws IOException, InterruptedException {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec in = null, out = null;
        MediaMuxer mux = null;
        Easel easel = null;
        try {
            ex.setDataSource(from.getPath());
            MediaFormat f = Reel.track(ex);
            if (f == null) throw new IOException("里面没有画面");
            int every = Film.every(Reel.rate(ex, f)), w = Reel.num(f, MediaFormat.KEY_WIDTH), h = Reel.num(f, MediaFormat.KEY_HEIGHT);
            // 手机竖着拍的，存的是横的，另外记着要转。画出来的已经转好了
            boolean turned = Reel.num(f, MediaFormat.KEY_ROTATION) % 180 != 0;
            if (turned) { int t = w; w = h; h = t; }
            int[] size = Film.fit(w, h);
            int bits = Film.bits(size[0], size[1]);
            if (part.getParentFile().getUsableSpace() < length(f) / 8 * bits / 1000000 + SPARE) throw new IOException("存储空间不够");
            MediaFormat g = MediaFormat.createVideoFormat(AVC, size[0], size[1]);
            g.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            g.setInteger(MediaFormat.KEY_BIT_RATE, bits);
            g.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            g.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            g.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
            g.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
            g.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
            // 不急着要的：车机自己要用解码器、编码器时，让着它
            g.setInteger(MediaFormat.KEY_PRIORITY, 1);
            f.setInteger(MediaFormat.KEY_PRIORITY, 1);
            out = MediaCodec.createEncoderByType(AVC);
            out.configure(g, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            easel = new Easel(out.createInputSurface(), size[0], size[1], w / (double) h);
            out.start();
            in = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            in.configure(f, easel.surface, null, 0);
            in.start();
            mux = new MediaMuxer(part.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            pass(ex, in, out, mux, easel, every, length(f));
        } finally {
            ex.release();
            free(in);
            free(out);
            if (easel != null) easel.close();
            if (mux != null) try { mux.release(); } catch (IllegalStateException e) { /* 一帧都没写进去 */ }
        }
    }

    private static void free(MediaCodec c) {
        if (c == null) return;
        try { c.stop(); } catch (IllegalStateException e) { /* 没开成，或者已经坏了 */ }
        c.release();
    }

    private void pass(MediaExtractor ex, MediaCodec in, MediaCodec out, MediaMuxer mux, Easel easel, int every, long whole) throws IOException, InterruptedException {
        MediaCodec.BufferInfo b = new MediaCodec.BufferInfo();
        boolean fed = false, last = false;
        int got = 0, track = -1, said = -1;
        long first = -1, alive = SystemClock.uptimeMillis();
        while (true) {
            if (quit) throw new InterruptedException();
            for (int i; !fed && (i = in.dequeueInputBuffer(0)) >= 0; ) {
                int n = ex.readSampleData(in.getInputBuffer(i), 0);
                fed = n < 0;
                in.queueInputBuffer(i, 0, Math.max(0, n), fed ? 0 : ex.getSampleTime(), fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                if (!fed) ex.advance();
            }
            int o = last ? -1 : in.dequeueOutputBuffer(b, 10000);
            if (o >= 0) {
                alive = SystemClock.uptimeMillis();
                last = (b.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                boolean keep = b.size > 0 && got++ % every == 0;
                long us = b.presentationTimeUs;
                in.releaseOutputBuffer(o, keep);
                if (keep) {
                    if (first < 0) first = us;
                    easel.paint((us - first) * 1000);
                    int p = whole > 0 ? (int) Math.max(0, Math.min(99, (us - first) * 100 / whole)) : 0;
                    if (p != said) watch.at(said = p);
                }
                if (last) out.signalEndOfInputStream();
                long rest = PACE_MS - (SystemClock.uptimeMillis() - alive);
                if (keep && rest > 0) sleep(rest);
            }
            for (int e; (e = out.dequeueOutputBuffer(b, last ? 10000 : 0)) != MediaCodec.INFO_TRY_AGAIN_LATER; ) {
                alive = SystemClock.uptimeMillis();
                if (e == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(out.getOutputFormat()); mux.start(); }
                if (e < 0) continue;
                // 编码器的说明已经跟着格式写进去了
                if (b.size > 0 && (b.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) mux.writeSampleData(track, out.getOutputBuffer(e), b);
                boolean done = (b.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                out.releaseOutputBuffer(e, false);
                if (done) { mux.stop(); return; }
            }
            if (SystemClock.uptimeMillis() - alive > STALL_MS) throw new IOException("到 " + Math.max(0, said) + "% 就不动了");
        }
    }

    /** 解出来的一帧是一张贴图，缩小了画到编码器的画布上 */
    private static final class Easel implements SurfaceTexture.OnFrameAvailableListener {
        private static final int RECORDABLE = 0x3142;
        private static final String VS = "attribute vec2 p; uniform mat4 m; uniform vec4 k; varying vec2 t, a, b; void main() { gl_Position = vec4(p, 0., 1.);"
                + " t = (m * vec4(p * k.xy * .5 + .5, 0., 1.)).xy; a = (m * vec4(k.z, k.w, 0., 0.)).xy; b = (m * vec4(k.z, -k.w, 0., 0.)).xy; }";
        // 缩得多的时候，一个点取四处平均，细线不闪
        private static final String FS = "#extension GL_OES_EGL_image_external : require\nprecision highp float; uniform samplerExternalOES s; varying vec2 t, a, b;"
                + " void main() { gl_FragColor = (texture2D(s, t + a) + texture2D(s, t - a) + texture2D(s, t + b) + texture2D(s, t - b)) * .25; }";
        private final EGLDisplay dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        private final EGLContext ctx;
        private final EGLSurface win;
        private final Surface goal;
        private final SurfaceTexture tex;
        private final HandlerThread bell = new HandlerThread("shrink-bell");
        private final float[] m = new float[16];
        private final int mat;
        /** 解码器往这上面画 */
        final Surface surface;
        private boolean fresh;

        /** to 是编码器的画布，w、h 是它的大小，shape 是片子的宽比高。宽高凑成了 16 的倍数，比例差一点点，多的切掉，不拉变形 */
        Easel(Surface to, int w, int h, double shape) throws IOException {
            goal = to;
            int[] v = new int[2];
            EGLConfig[] c = new EGLConfig[1];
            if (!EGL14.eglInitialize(dpy, v, 0, v, 1) || !EGL14.eglChooseConfig(dpy, new int[]{EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    RECORDABLE, 1, EGL14.EGL_NONE}, 0, c, 0, 1, v, 0) || v[0] < 1) throw new IOException("显卡打不开");
            ctx = EGL14.eglCreateContext(dpy, c[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            win = EGL14.eglCreateWindowSurface(dpy, c[0], to, new int[]{EGL14.EGL_NONE}, 0);
            if (!EGL14.eglMakeCurrent(dpy, win, win, ctx)) throw new IOException("显卡打不开");
            int p = GLES20.glCreateProgram();
            GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, VS));
            GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, FS));
            GLES20.glLinkProgram(p);
            GLES20.glUseProgram(p);
            mat = GLES20.glGetUniformLocation(p, "m");
            double own = w / (double) h;
            GLES20.glUniform4f(GLES20.glGetUniformLocation(p, "k"), (float) Math.min(1, own / shape), (float) Math.min(1, shape / own), .25f / w, .25f / h);
            ByteBuffer q = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder());
            q.put(new byte[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
            int at = GLES20.glGetAttribLocation(p, "p");
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_BYTE, false, 0, q);
            GLES20.glEnableVertexAttribArray(at);
            GLES20.glViewport(0, 0, w, h);
            GLES20.glGenTextures(1, v, 0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, v[0]);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            tex = new SurfaceTexture(v[0]);
            bell.start();
            tex.setOnFrameAvailableListener(this, new Handler(bell.getLooper()));
            surface = new Surface(tex);
        }

        private static int shader(int kind, String text) throws IOException {
            int s = GLES20.glCreateShader(kind), ok[] = new int[1];
            GLES20.glShaderSource(s, text);
            GLES20.glCompileShader(s);
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new IOException("显卡不认：" + GLES20.glGetShaderInfoLog(s));
            return s;
        }

        @Override public synchronized void onFrameAvailable(SurfaceTexture t) { fresh = true; notifyAll(); }

        /** 刚放出来的那一帧画上去，它在片子里的时刻是 ns */
        void paint(long ns) throws IOException, InterruptedException {
            synchronized (this) {
                for (long end = SystemClock.uptimeMillis() + 3000, rest; !fresh; wait(rest)) if ((rest = end - SystemClock.uptimeMillis()) <= 0) throw new IOException("解出来的画面没送到");
                fresh = false;
            }
            tex.updateTexImage();
            tex.getTransformMatrix(m);
            GLES20.glUniformMatrix4fv(mat, 1, false, m, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            EGLExt.eglPresentationTimeANDROID(dpy, win, ns);
            if (!EGL14.eglSwapBuffers(dpy, win)) throw new IOException("画不进编码器");
        }

        void close() {
            bell.quit();
            surface.release();
            tex.release();
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(dpy, win);
            EGL14.eglDestroyContext(dpy, ctx);
            EGL14.eglReleaseThread();
            goal.release();
        }
    }
}
