package com.cockpitlab.car;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Picture;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.SurfaceHolder;
import android.view.Window;
import android.view.WindowManager;

import com.cockpitlab.core.Cockpit;

import java.util.Map;

/**
 * 副屏上的窗口，旧的画法：网页画面在这台车机上出不来时用它。两种方式：安卓给副屏准备的 Presentation（不用任何权限），或同一个窗口换成悬浮窗类型。
 * 都不抢焦点、不接触摸，安全区以外全透明。
 *
 * 界面线程只把一帧录成绘图指令，由 {@link Feeder} 在自己的线程上送过去。用系统的硬件加速画的话，
 * 整个应用共用一条渲染线程，任何一块屏不取画面，中控界面都会跟着卡死。
 */
final class OutWindow implements Shown, SurfaceHolder.Callback2 {
    private static final int FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
    /** 指针在动时 30 帧，不动时每秒看 10 次有没有变化 */
    private static final int FAST = 33, SLOW = 100, STUCK_MS = 6000, EMPTY_MS = 10000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AGfx g = new AGfx();
    private final int display;
    private final String out;
    private final Cockpit c;
    private final Presentation pres;
    private final Feeder feeder;
    private final long opened = SystemClock.uptimeMillis();
    private Runnable shown;
    private int w, h, same;
    private long last;
    private boolean closed, dismissed;
    private final Runnable dismissTask = this::finishDismiss;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (closed) return;
            boolean moving = false;
            if (w > 0 && feeder.idle()) {
                try { moving = record(); }
                catch (RuntimeException e) {
                    // 画错了就收回窗口，不能让整个应用跟着崩
                    c.box.crash("绘制 " + out, e);
                    c.stopOut(out, "绘制出错");
                    return;
                }
            }
            // 送一帧花多久，就至少再歇多久，最多占半个核
            ui.postDelayed(this, moving || !feeder.idle() ? Math.max(FAST, feeder.cost() * 2) : SLOW);
        }
    };

    OutWindow(Context ctx, Display d, String out, Cockpit c, boolean overlay, final Gone gone) {
        this.out = out;
        this.c = c;
        display = d.getDisplayId();
        pres = new Presentation(ctx, d, R.style.OutTheme);
        Window win = pres.getWindow();
        win.requestFeature(Window.FEATURE_NO_TITLE);
        win.takeSurface(this);
        win.setFormat(PixelFormat.TRANSLUCENT);
        win.setBackgroundDrawable(null);
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        win.addFlags(FLAGS);
        if (overlay) win.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        win.setTitle("座舱工坊 " + out);
        pres.setCancelable(false);
        // 屏幕参数一变，系统会自己把窗口收掉，要告诉核心，免得界面还显示“正在投”
        pres.setOnDismissListener(x -> { if (!closed) gone.gone(); });
        feeder = new Feeder(out);
        try { pres.show(); }
        catch (RuntimeException e) { closed = true; feeder.quit(); throw e; }
        feeder.start();
        ui.post(tick);
    }

    /**
     * 专用于“恢复原厂屏幕”：临时打开一个只刷全透明（RGBA=0）的窗口，把该副屏多级缓冲里的残影彻底冲刷掉后立刻销毁。
     */
    static void clearOnce(Context ctx, Display d, String out, boolean overlay) {
        final Presentation p = new Presentation(ctx, d, R.style.OutTheme);
        Window win = p.getWindow();
        win.requestFeature(Window.FEATURE_NO_TITLE);
        win.setFormat(PixelFormat.TRANSLUCENT);
        win.setBackgroundDrawable(null);
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        win.addFlags(FLAGS);
        if (overlay) win.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        win.setTitle("座舱工坊 清屏 " + out);
        p.setCancelable(false);
        final Handler h = new Handler(Looper.getMainLooper());
        final Feeder f = new Feeder(out + "-clear");
        final boolean[] done = {false};
        final Runnable dismiss = new Runnable() {
            @Override public void run() {
                if (done[0]) return;
                done[0] = true;
                h.removeCallbacks(this);
                f.quit();
                try {
                    Window w = p.getWindow();
                    if (w != null) {
                        WindowManager.LayoutParams lp = w.getAttributes();
                        lp.alpha = 0f;
                        w.setAttributes(lp);
                    }
                } catch (RuntimeException ignore) { }
                try { p.dismiss(); } catch (RuntimeException ignore) { }
            }
        };
        win.takeSurface(new SurfaceHolder.Callback2() {
            private boolean flushed;
            @Override public void surfaceCreated(SurfaceHolder sh) { }
            @Override public void surfaceChanged(SurfaceHolder sh, int fmt, int width, int height) {
                if (flushed || done[0]) return;
                flushed = true;
                f.surface(sh.getSurface());
                f.clearAndQuit(4, () -> h.post(dismiss));
            }
            @Override public void surfaceDestroyed(SurfaceHolder sh) { f.surface(null); }
            @Override public void surfaceRedrawNeededAsync(SurfaceHolder sh, Runnable r) { r.run(); }
            @Override public void surfaceRedrawNeeded(SurfaceHolder sh) { }
        });
        try { p.show(); }
        catch (RuntimeException e) { f.quit(); throw e; }
        f.start();
        h.postDelayed(dismiss, 900);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        ui.removeCallbacks(tick);
        if (w > 0 && feeder.frames() > 0) {
            // 先把交换链里的全部缓冲刷成全透明再 dismiss，避免坦克400 SA8155 虚拟副屏定格残影；700ms 兜底防卡死
            feeder.clearAndQuit(4, () -> ui.post(dismissTask));
            ui.postDelayed(dismissTask, 700);
        } else {
            feeder.quit();
            finishDismiss();
        }
    }

    /** 立刻收回（用于立刻重开或退出时兜底，不等待异步刷屏） */
    @Override public void closeImmediate() {
        closed = true;
        ui.removeCallbacks(tick);
        ui.removeCallbacks(dismissTask);
        feeder.quit();
        finishDismiss();
    }

    private void finishDismiss() {
        if (dismissed) return;
        dismissed = true;
        ui.removeCallbacks(dismissTask);
        try {
            Window win = pres.getWindow();
            if (win != null) {
                WindowManager.LayoutParams lp = win.getAttributes();
                lp.alpha = 0f;
                win.setAttributes(lp);
            }
        } catch (RuntimeException ignore) { }
        try { pres.dismiss(); } catch (RuntimeException ignore) { }
    }

    @Override public boolean over() { return dismissed; }

    /** 画面送不出去时返回原因 */
    @Override public String trouble() {
        long ms = feeder.waiting();
        if (ms >= STUCK_MS) return "显示屏 " + display + " 有 " + ms / 1000 + " 秒没有取新画面，窗口已收回。";
        if (feeder.frames() == 0 && SystemClock.uptimeMillis() - opened >= EMPTY_MS)
            return "窗口开了，但系统一直不给它画布，显示屏 " + display + " 上什么也没有。换一种投屏方式再试。";
        return null;
    }

    @Override public Map<String, Object> stats() {
        Map<String, Object> m = feeder.stats();
        m.put("out", out);
        m.put("display", display);
        m.put("size", w + "x" + h);
        m.put("unchanged", same);
        return m;
    }

    /** 录一帧。和上一帧完全一样就不送，停着车时几乎不占资源。返回指针是否还在动 */
    private boolean record() {
        Picture p = feeder.blank();
        boolean moving;
        try { moving = c.drawOut(out, g.on(p.beginRecording(w, h)), w, h); }
        finally { p.endRecording(); }
        if (g.hash() == last && shown == null) { same++; feeder.back(p); return moving; }
        last = g.hash();
        feeder.show(p, shown);
        shown = null;
        return moving;
    }

    // ------------------------------------------------------------ 系统给画布、收画布，都在界面线程

    @Override public void surfaceCreated(SurfaceHolder s) { }

    @Override public void surfaceChanged(SurfaceHolder s, int format, int width, int height) {
        w = width;
        h = height;
        last = 0;
        feeder.surface(s.getSurface());
    }

    @Override public void surfaceDestroyed(SurfaceHolder s) {
        w = 0;
        feeder.surface(null);
        if (shown != null) { shown.run(); shown = null; }
    }

    /** 系统等第一帧画好才把窗口亮出来 */
    @Override public void surfaceRedrawNeededAsync(SurfaceHolder s, Runnable done) {
        if (shown != null) shown.run();
        shown = done;
        ui.removeCallbacks(tick);
        if (!closed) ui.post(tick);
    }

    @Override public void surfaceRedrawNeeded(SurfaceHolder s) { }
}
