package com.cockpitlab.car;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.View;
import android.view.Window;

/**
 * 网页画布在这台机器上到底显示不显示。页面打开时在左上角画两小块颜色（web/js/soft.js），
 * 这里从窗口真正送去显示的画面里把那两块取回来比。都对就按原样画，不对就让页面换成兼容画法。
 */
final class Probe {
    private static final int TWO = 0xFF285A82, THREE = 0xFF82321E, GAP_MS = 60;
    /** 看到过几次画面、过了多久还不对，才算显示不了。刚打开时前几帧可能还是空的 */
    private static final int LOOKS = 4;
    private static final long ENOUGH_MS = 900, GIVE_UP_MS = 6000;

    /** seen 是最后一次看到的两块颜色，记日志用 */
    interface Back { void on(boolean two, boolean three, String seen); }

    /** 主线程上调用 */
    static void run(final Window w, final View page, final Back back) {
        final Handler ui = new Handler(Looper.getMainLooper());
        final Bitmap b = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888);
        final int[] at = new int[2];
        new Runnable() {
            private final long t0 = SystemClock.uptimeMillis();
            private int seen;
            @Override public void run() {
                page.getLocationInWindow(at);
                try {
                    PixelCopy.request(w, new Rect(at[0], at[1], at[0] + 16, at[1] + 8), b, r -> {
                        boolean ok = r == PixelCopy.SUCCESS, two = ok && near(b.getPixel(4, 4), TWO), three = ok && near(b.getPixel(12, 4), THREE);
                        if (ok) seen++;
                        long t = SystemClock.uptimeMillis() - t0;
                        if (two && three) back.on(true, true, "");
                        else if (seen >= LOOKS && t > ENOUGH_MS) back.on(two, three, hex(b.getPixel(4, 4)) + " " + hex(b.getPixel(12, 4)));
                        else again(t);
                    }, ui);
                } catch (IllegalArgumentException e) {
                    // 窗口还没有画面
                    again(SystemClock.uptimeMillis() - t0);
                }
            }
            /** 一直取不到画面，说明不了什么，按正常的来 */
            private void again(long t) { if (t < GIVE_UP_MS) ui.postDelayed(this, GAP_MS); else back.on(true, true, "取不到画面"); }
        }.run();
    }

    private static String hex(int c) { return String.format("#%06x", c & 0xFFFFFF); }

    private static boolean near(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b)) < 40 && Math.abs(Color.green(a) - Color.green(b)) < 40 && Math.abs(Color.blue(a) - Color.blue(b)) < 40;
    }

    private Probe() { }
}
