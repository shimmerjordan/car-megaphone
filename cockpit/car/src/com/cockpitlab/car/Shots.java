package com.cockpitlab.car;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** 把窗口真正送去显示的画面取成一张图，手机调试时看的就是它。 */
final class Shots {
    static byte[] of(Window w, int width) { return of(w, width, null); }

    /** JPEG，最宽 width，不大于 0 就按原来的大小。under 是窗口底下单独一层的视频，没有就给 null。取不到返回 null。不能在主线程上调用，要等一两帧 */
    static byte[] of(Window w, int width, SurfaceView under) {
        View v = w.getDecorView();
        int vw = v.getWidth(), vh = v.getHeight();
        if (vw < 1 || vh < 1) return null;
        int bw = width > 0 ? Math.min(width, vw) : vw, bh = Math.max(1, Math.round(bw * vh / (float) vw));
        HandlerThread t = new HandlerThread("shot");
        t.start();
        try {
            final Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            final Handler h = new Handler(t.getLooper());
            if (!wait(k -> PixelCopy.request(w, b, k, h))) return null;
            // 透明的地方垫黑，和真屏上看到的一样
            Bitmap o = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(o);
            c.drawColor(Color.BLACK);
            if (under != null) film(c, under, bw / (float) vw, h);
            c.drawBitmap(b, 0, 0, null);
            ByteArrayOutputStream z = new ByteArrayOutputStream(200000);
            o.compress(Bitmap.CompressFormat.JPEG, 85, z);
            return z.toByteArray();
        } catch (InterruptedException | RuntimeException e) { return null; }
        finally { t.quitSafely(); }
    }

    private interface Ask { void go(PixelCopy.OnPixelCopyFinishedListener k); }

    private static boolean wait(Ask a) throws InterruptedException {
        final CountDownLatch l = new CountDownLatch(1);
        final int[] ok = {-1};
        a.go(k -> { ok[0] = k; l.countDown(); });
        return l.await(2, TimeUnit.SECONDS) && ok[0] == PixelCopy.SUCCESS;
    }

    /** 窗口里取不到那一层，那块是透明的：另外取来垫在底下 */
    private static void film(Canvas c, SurfaceView v, float k, Handler h) throws InterruptedException {
        int[] at = new int[2];
        v.getLocationInWindow(at);
        Bitmap f = Bitmap.createBitmap(Math.max(1, Math.round(v.getWidth() * k)), Math.max(1, Math.round(v.getHeight() * k)), Bitmap.Config.ARGB_8888);
        if (wait(l -> PixelCopy.request(v, f, l, h))) c.drawBitmap(f, at[0] * k, at[1] * k, null);
    }

    private Shots() { }
}
