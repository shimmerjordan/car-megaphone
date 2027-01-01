package com.cockpitlab.car;

import android.graphics.Canvas;
import android.graphics.Picture;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.media.Image;
import android.media.ImageReader;
import android.view.Surface;

/** 在模拟器里检查送图线程，用真的 Surface，不经过界面。cockpit/tools/smoke.py 的 feeder 就是它 */
public final class FeederCheck {
    private static int bad;

    private static void ok(String what, boolean good) {
        System.out.println((good ? "通过 " : "失败 ") + what);
        if (!good) bad++;
    }

    private interface Job { void run() throws Exception; }

    /** 界面线程要做的事，一件都不能超过 50 毫秒 */
    private static void quick(String what, Job j) throws Exception {
        long t = System.nanoTime();
        j.run();
        long ms = (System.nanoTime() - t) / 1000000;
        ok(what + "，用了 " + ms + " 毫秒", ms < 50);
    }

    private static void frame(Feeder f, int color) {
        Picture p = f.blank();
        Canvas c = p.beginRecording(480, 240);
        c.drawColor(color);
        p.endRecording();
        f.show(p, null);
    }

    private static boolean idle(Feeder f, int ms) throws Exception {
        for (int i = 0; i < ms / 5; i++) { if (f.idle()) return true; Thread.sleep(5); }
        return false;
    }

    private static int pixel(ImageReader r) {
        Image i = r.acquireLatestImage();
        if (i == null) return 0;
        try {
            java.nio.ByteBuffer b = i.getPlanes()[0].getBuffer();
            return (b.get(0) & 255) << 16 | (b.get(1) & 255) << 8 | b.get(2) & 255;
        } finally { i.close(); }
    }

    private static ImageReader reader(int n) { return ImageReader.newInstance(480, 240, PixelFormat.RGBA_8888, n); }

    public static void main(String[] a) throws Exception {
        ImageReader r = reader(2);
        Feeder f = new Feeder("t");
        f.start();
        f.surface(r.getSurface());
        frame(f, 0xFFFF0000);
        ok("正常送一帧", idle(f, 1000) && pixel(r) == 0xFF0000);
        // 系统每次改窗口尺寸都会把同一块画布再给一遍
        f.surface(r.getSurface());
        frame(f, 0xFF00FF00);
        ok("同一块画布再给一次，照样能送", idle(f, 1000) && pixel(r) == 0x00FF00);
        ImageReader r2 = reader(2);
        f.surface(r2.getSurface());
        frame(f, 0xFF0000FF);
        ok("换到新画布", idle(f, 1000) && pixel(r2) == 0x0000FF);
        f.surface(null);
        frame(f, 0xFFFFFFFF);
        Thread.sleep(100);
        ok("没有画布时等着，不算卡住", !f.idle() && f.waiting() == 0);
        f.quit();
        f.join(1000);
        ok("退出", !f.isAlive());

        // 清空并退出：把缓冲刷成全透明再回调
        ImageReader rc = reader(2);
        Feeder fc = new Feeder("clear");
        fc.start();
        fc.surface(rc.getSurface());
        frame(fc, 0xFFFF0000);
        ok("清空前画面为不透明红", idle(fc, 1000) && pixel(rc) == 0xFF0000);
        final boolean[] done = {false};
        fc.clearAndQuit(3, new Runnable() { @Override public void run() { done[0] = true; } });
        fc.join(2000);
        ok("清空并退出：线程结束且回调执行、缓冲归零透明", !fc.isAlive() && done[0] && pixel(rc) == 0);

        // 一块从不取画面的屏。不能用 ImageReader：应用自己收图时系统会丢帧，不会让发送的一方等
        final SurfaceTexture dead = new SurfaceTexture(0, true);
        dead.setDefaultBufferSize(480, 240);
        final Surface window = new Surface(dead);
        final Feeder g = new Feeder("dead");
        g.start();
        g.surface(window);
        int sent = 0;
        while (sent < 10) { frame(g, 0xFF000000 | sent); if (!idle(g, 400)) break; sent++; }
        ok("送了 " + sent + " 帧后堵住", sent < 10);
        Thread.sleep(1200);
        ok("堵了 " + g.waiting() + " 毫秒，数得出来", g.waiting() >= 1200);
        quick("堵住时：问状态", new Job() { @Override public void run() { g.idle(); g.stats(); g.cost(); } });
        quick("堵住时：系统释放窗口的画布", new Job() { @Override public void run() { window.release(); } });
        quick("堵住时：告诉它画布没了", new Job() { @Override public void run() { g.surface(null); } });
        quick("堵住时：关掉", new Job() { @Override public void run() { g.quit(); } });
        dead.release();
        g.join(3000);
        ok("屏幕收走后，堵住的线程自己结束", !g.isAlive());
        System.out.println(bad == 0 ? "全部通过" : bad + " 项失败");
        System.exit(bad == 0 ? 0 : 1);
    }
}
