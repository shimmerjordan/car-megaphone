package com.cockpitlab.car;

import android.app.Activity;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.view.Surface;

import com.cockpitlab.core.Cockpit;

import java.util.HashMap;
import java.util.Map;

/**
 * 把中控屏上的画面送到仪表和 HUD 上的“地图窗口”里，用的是安卓自带的录屏，所以什么导航软件都行。
 * 要车主在系统弹窗里点允许。勾过“不再显示”的，以后不用再点。画面只送到自己的副屏，不存也不传。
 */
final class MapCast {
    static final int ASK = 4;
    /** 我们自己建的虚拟屏叫这个名字，列屏幕时要跳过 */
    static final String NAME = "cockpit-map-";
    /** 系统把授权放在这个字段里 */
    private static final String TOKEN = "android.media.projection.extra.EXTRA_MEDIA_PROJECTION";
    /** 人不可能这么快就点完 */
    private static final long TOO_FAST = 900;
    private static final String HOW = "在弹窗里先勾“不再显示”，再点右下角“立即开始”";

    private static final class Show {
        Surface s;
        int w, h;
        VirtualDisplay d;
    }

    private final App app;
    private final Cockpit c;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Show> shows = new HashMap<String, Show>();
    private MediaProjection p;
    /** 系统里没有截屏确认框。坦克400 的车机就没有 */
    final boolean none;

    MapCast(App app, Cockpit c) {
        this.app = app;
        this.c = c;
        none = page(manager().createScreenCaptureIntent()) == null;
    }

    private ResolveInfo page(Intent i) { return app.getPackageManager().resolveActivity(i, 0); }

    private MediaProjectionManager manager() { return (MediaProjectionManager) app.getSystemService(Context.MEDIA_PROJECTION_SERVICE); }

    void ask(Activity a) {
        if (p != null) return;
        c.mapMessage(HOW);
        a.startActivity(new Intent(a, MapConsentActivity.class));
    }

    /** 以前勾过“不再显示”、或者用电脑授过权的，系统不会再弹窗，直接要来就是 */
    private boolean kept() {
        try { return ((AppOpsManager) app.getSystemService(Context.APP_OPS_SERVICE)).checkOpNoThrow("android:project_media", Process.myUid(), app.getPackageName()) == AppOpsManager.MODE_ALLOWED; }
        catch (RuntimeException e) { return false; }
    }

    /** 画面里有地图、授权还留着：不打扰人，自己接上 */
    void quiet() {
        if (p != null || none || !kept()) return;
        app.startActivity(new Intent(app, MapConsentActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    Intent consent() {
        Intent i = manager().createScreenCaptureIntent();
        ResolveInfo r = page(i);
        c.box.step("导航", "要截屏授权：" + (r == null ? "系统没有这一页" : r.activityInfo.packageName + "/" + r.activityInfo.name + "，打开方式 " + r.activityInfo.launchMode) + (kept() ? "，以前允许过" : ""));
        return i;
    }

    void failed(String why, RuntimeException error) {
        c.mapMessage(why);
        if (error != null) c.box.warn("导航", error.getClass().getSimpleName());
        c.ui.toast(why);
    }

    /** 系统回话了，用了 ms 毫秒。返回 false：框还没人点，系统就先回了“取消”，等框关了再要一次 */
    boolean answer(int result, Intent data, long ms, int tries) {
        boolean token = data != null && data.hasExtra(TOKEN);
        c.box.step("导航", "截屏授权返回 " + result + (token ? "，带着授权" : "，没带授权") + "，用了 " + ms + " 毫秒，第 " + tries + " 次");
        if (!token) {
            if (ms < TOO_FAST && tries < 2) return false;
            failed(ms < TOO_FAST ? "点了允许，但这台车机没把授权交给应用" : "没有允许截屏。再试一次，" + HOW, null);
            return true;
        }
        take(data);
        return true;
    }

    private void take(Intent data) {
        if (p != null) return;
        try {
            // 只要授权在，返回码写的是什么都不管
            final MediaProjection next = manager().getMediaProjection(Activity.RESULT_OK, data);
            if (next == null) { failed("系统没有给出截屏的画面", null); return; }
            next.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { if (p == next) off(); }
            }, ui);
            p = next;
        } catch (RuntimeException e) { failed("系统不让截屏", e); return; }
        c.mapReady(true);
        for (String k : shows.keySet()) attach(k);
        c.ui.toast("地图画面接上了");
    }

    void stop() {
        MediaProjection x = p;
        off();
        if (x != null) x.stop();
    }

    private void off() {
        if (p == null) return;
        p = null;
        for (Show s : shows.values()) { if (s.d != null) s.d.release(); s.d = null; }
        c.mapReady(false);
    }

    /** 某块屏要一块地图，s 是它那边的画布；不要了就传 null */
    void surface(String out, Surface s, int w, int h) {
        Show old = shows.remove(out);
        if (old != null) {
            if (old.d != null) old.d.release();
            old.s.release();
        }
        if (s == null) return;
        Show n = new Show();
        n.s = s;
        n.w = w;
        n.h = h;
        shows.put(out, n);
        attach(out);
    }

    private void attach(String out) {
        Show s = shows.get(out);
        if (p == null || s == null || s.d != null) return;
        try {
            s.d = p.createVirtualDisplay(NAME + out, s.w, s.h, 160, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, s.s, null, ui);
            if (s.d == null) c.mapMessage("允许了，但系统没有给出地图画面");
            else c.box.step("导航", "地图画面送到" + Cockpit.label(out) + " " + s.w + "×" + s.h);
        } catch (RuntimeException e) { c.mapMessage("允许了，但地图画面接不上"); c.box.crash("地图画面", e); }
    }
}
