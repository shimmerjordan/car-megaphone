package com.cockpitlab.car;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.PixelCopy;
import android.view.View;
import android.view.Window;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** 把窗口真正送去显示的画面取成一张图，手机调试时看的就是它。 */
final class Shots {
    /** JPEG，最宽 width，不大于 0 就按原来的大小。取不到返回 null。不能在主线程上调用，要等一两帧 */
    static byte[] of(Window w, int width) {
        View v = w.getDecorView();
        int vw = v.getWidth(), vh = v.getHeight();
        if (vw < 1 || vh < 1) return null;
        int bw = width > 0 ? Math.min(width, vw) : vw, bh = Math.max(1, Math.round(bw * vh / (float) vw));
        HandlerThread t = new HandlerThread("shot");
        t.start();
        try {
            final Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            final CountDownLatch l = new CountDownLatch(1);
            final int[] ok = {-1};
            PixelCopy.request(w, b, k -> { ok[0] = k; l.countDown(); }, new Handler(t.getLooper()));
            if (!l.await(2, TimeUnit.SECONDS) || ok[0] != PixelCopy.SUCCESS) return null;
            // 透明的地方垫黑，和真屏上看到的一样
            Bitmap o = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(o);
            c.drawColor(Color.BLACK);
            c.drawBitmap(b, 0, 0, null);
            ByteArrayOutputStream z = new ByteArrayOutputStream(200000);
            o.compress(Bitmap.CompressFormat.JPEG, 85, z);
            return z.toByteArray();
        } catch (InterruptedException | RuntimeException e) { return null; }
        finally { t.quitSafely(); }
    }

    private Shots() { }
}
