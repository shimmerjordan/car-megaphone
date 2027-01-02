package com.cockpitlab.car;

import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;
import android.view.Surface;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.core.cam.Tapes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** 车机上的小窗，和别处要看的摄像头画面。四路环视压好的画面由核心送来，这里解开、画上去。 */
final class CarEyes implements Eyes {
    /** 隔多久看一次画面那边好不好；丢下一套以后隔多久才开新的，让显卡缓一缓 */
    private static final long TICK = 500, CALM = 3000;

    private final App app;
    private final AndroidPlatform pf;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, CamPane> panes = new HashMap<String, CamPane>();
    /** 副屏的网页画面给的画布，见 place */
    private final Map<String, CamPane.Place> places = new HashMap<String, CamPane.Place>();
    private Back back;
    /** 换了一套 Optics，哪种解码器不好用还记得 */
    private final Tapes tapes = new Tapes();
    private Optics optics;
    private Handler work;
    /** 不能用了丢下的几套。卡着的醒了会自己收好，收好的划掉 */
    private final List<Optics> dropped = new ArrayList<Optics>();
    private long droppedAt;
    private boolean guarding;

    CarEyes(App app, AndroidPlatform pf) {
        this.app = app;
        this.pf = pf;
    }

    @Override public void back(Back b) { back = b; }

    /** 第一次真要用时才起线程。刚卡过的先不给：再开也是卡住，只会越积越多 */
    private synchronized Optics optics() {
        if (optics == null) {
            for (Iterator<Optics> i = dropped.iterator(); i.hasNext(); ) if (!i.next().alive()) i.remove();
            if (dropped.size() > 1 || droppedAt != 0 && SystemClock.uptimeMillis() - droppedAt < CALM) throw new IllegalStateException(JAM);
            HandlerThread t = new HandlerThread("cam-out");
            t.start();
            work = new Handler(t.getLooper());
            optics = new Optics(back, tapes);
        }
        if (!guarding) { guarding = true; ui.postDelayed(guard, TICK); }
        return optics;
    }

    private static final String JAM = "画面卡住了，过几秒自己再来";

    /** 有画面在放的时候看着它。只看不等：它卡住了，界面线程不能跟着卡 */
    private final Runnable guard = new Runnable() {
        @Override public void run() {
            boolean any = false;
            for (CamPane p : panes.values()) if (p.p.what.equals(CAM)) { any = true; p.check(SystemClock.uptimeMillis()); }
            Optics o;
            synchronized (CarEyes.this) {
                o = optics;
                if (o == null || !any && !o.busy()) { guarding = false; return; }
            }
            ui.postDelayed(this, TICK);
            String why = o.trouble();
            if (why != null) drop(o, why);
        }
    };

    /** 这一套不能用了：整个丢下，不等它。在看的小窗都收掉，由 Cams 隔一阵重新开；手机那边会自己再连 */
    private void drop(Optics o, String why) {
        app.cockpit().box.warn("摄像头", why + "，丢下重新来");
        synchronized (this) {
            dropped.add(o);
            droppedAt = SystemClock.uptimeMillis();
        }
        // 先说再收：收的时候去处就都划掉了
        o.lost(JAM);
        end();
        for (CamPane p : new ArrayList<CamPane>(panes.values())) if (p.p.what.equals(CAM)) back.failed(p.p.where, JAM);
    }

    private void end() {
        Optics o;
        final Handler w;
        synchronized (this) { o = optics; w = work; optics = null; }
        if (o == null) return;
        o.quit();
        w.postDelayed(() -> w.getLooper().quitSafely(), 500);
    }

    void quit() {
        leave("");
        for (String k : new ArrayList<String>(panes.keySet())) shut(k);
        end();
    }

    // ------------------------------------------------------------ 看

    /** 摆好以后的宽高。编码器喜欢 16 的倍数 */
    private static int[] shape(Look look, int w) {
        int cw = look.lies() ? Optics.H : Optics.W, ch = look.lies() ? Optics.W : Optics.H;
        float k = Math.min(1, w / (float) Math.max(cw, ch));
        return new int[]{Math.max(64, Math.round(cw * k / 16) * 16), Math.max(64, Math.round(ch * k / 16) * 16)};
    }

    @Override public Watch watch(String cam, Look look, int w, boolean plain, Sink to) throws IOException {
        int[] z = shape(look, w);
        final Optics o;
        try { o = optics(); } catch (IllegalStateException e) { throw new IOException(e.getMessage()); }
        Coder c = new Coder(look, z[0], z[1], to, work, o, plain);
        o.add(cam, c);
        return c;
    }

    @Override public void soon(String cam) {
        try { optics().soon(cam); } catch (IllegalStateException e) { /* 刚卡过。真开小窗时会说 */ }
    }

    // ------------------------------------------------------------ 小窗

    @Override public int[] room() {
        Display d = ((DisplayManager) app.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY);
        if (d == null) return null;
        Point p = new Point();
        d.getSize(p);
        // 上面那一条状态栏不归小窗用，下面和旁边的按钮条系统已经扣掉了
        int id = app.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return new int[]{p.x, p.y - (id == 0 ? 0 : app.getResources().getDimensionPixelSize(id))};
    }

    @Override public String missing(boolean open) {
        if (Settings.canDrawOverlays(app)) return null;
        String s = "没有悬浮窗权限";
        if (!open) return s;
        return pf.open(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + app.getPackageName())))
                ? "先在打开的页面里允许“显示在其他应用上层”，再回来打开" : s + "，车机上也打不开那个设置页";
    }

    @Override public void pane(Pane p) {
        CamPane old = panes.get(p.where);
        if (old != null && p.same(old.p)) { old.move(p); return; }
        if (old != null) { panes.remove(p.where); old.close(); }
        Cockpit c = app.cockpit();
        CamPane.Place at = places.get(p.where);
        if (at != null) panes.put(p.where, new CamPane.Slot(p, at, optics(), wider(p), back));
        else panes.put(p.where, p.where.equals(CLUSTER) ? new CamPane.Dash(app, p, optics(), back) : new CamPane.Float(app, c, p, p.what.equals(CAM) ? optics() : null, back));
    }

    @Override public void shut(String where) {
        CamPane w = panes.remove(where);
        if (w != null) w.close();
    }

    @Override public void told(String where, String text) {
        CamPane w = panes.get(where);
        CamPane.Place at = places.get(where);
        if (at != null) at.why(text); else if (w != null) w.told(text);
    }

    /** 框比摆好的画面宽多少倍 */
    private static float wider(Pane p) { return p.w / (float) p.h * (p.look.lies() ? Optics.W / (float) Optics.H : Optics.H / (float) Optics.W); }

    // ------------------------------------------------------------ 网页画面里的一块，都在主线程上

    /**
     * 副屏的网页画面要在 where 这一块放 seat 那一边的摄像头。s 是它给的画布，w×h 大；s 是 null 就只先热着。
     * 有没有画面、为什么没有，从 say 说回去。
     */
    void place(String where, int display, String seat, String view, Surface s, int w, int h, CamPane.Say say) {
        lose(where);
        places.put(where, new CamPane.Place(s, say));
        app.cockpit().cams.spot(where, display, seat, view, s == null ? 0 : w, s == null ? 0 : h);
    }

    /** 这一块不要了 */
    void lose(String where) {
        CamPane.Place p = places.remove(where);
        if (p == null) return;
        p.over = true;
        app.cockpit().cams.unspot(where);
        if (p.s == null) return;
        Optics o;
        synchronized (this) { o = optics; }
        // 画布等那边用完了再放
        if (o == null || !o.h.post(p.s::release)) p.s.release();
    }

    /** 一块屏关掉了，名字这样开头的都不要了 */
    void leave(String screen) { for (String k : new ArrayList<String>(places.keySet())) if (k.startsWith(screen)) lose(k); }
}
