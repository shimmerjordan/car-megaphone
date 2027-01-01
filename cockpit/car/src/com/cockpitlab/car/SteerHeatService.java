package com.cockpitlab.car;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import com.cockpitlab.core.Cockpit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 替人按原厂空调里的“方向盘加热”。这是安卓的无障碍服务，要车主自己在系统设置里打开。
 *
 * 原厂空调没有自己的页面，是系统左侧栏拉起来的一块悬浮窗，所以要跨窗口找。按钮的名字来自 2026-12-31 实车导出的空调画面。
 * 只在人点了“打开”“关掉”以后才看屏幕，平时什么都不收。
 */
public final class SteerHeatService extends AccessibilityService {
    private static final String AIR = "com.gwm.app.hvac", BAR = "com.android.systemui";
    /** 左侧栏上的空调；空调里的方向盘加热；前排、后排之间切换 */
    private static final String DOOR = "gwm_fan_speed", HEAT = "steel_heatView", ROWS = "ic_front_rear_controller";

    private static volatile SteerHeatService live;
    /** 空调画面是这里打开的，用完要收起来 */
    private volatile boolean opened;

    static boolean ready() { return live != null; }

    @Override public void onCreate() { super.onCreate(); App.spare(); }
    @Override protected void onServiceConnected() {
        live = this;
        Cockpit c = cockpit();
        if (c != null) c.box.step("方向盘加热", "无障碍打开了");
    }

    @Override public boolean onUnbind(Intent i) { gone(); return super.onUnbind(i); }
    @Override public void onDestroy() { gone(); super.onDestroy(); }
    private void gone() { if (live == this) live = null; }

    @Override public void onInterrupt() { }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }

    private Cockpit cockpit() {
        App a = App.of(this);
        return a != null && a.running() ? a.cockpit() : null;
    }

    // ------------------------------------------------------------ 给 SteerHeat 用的，都在后台线程上

    static String press(boolean finger) {
        SteerHeatService s = live;
        return s == null ? "无障碍断开了。到系统设置里关掉再打开一次" : s.go(finger);
    }

    static String finish() {
        SteerHeatService s = live;
        return s == null ? null : s.close();
    }

    static String dump(Cockpit c) {
        SteerHeatService s = live;
        return s == null ? "先在系统设置里打开“鸣野”的无障碍" : s.write(c);
    }

    private String go(boolean finger) {
        boolean dark = wake();
        if (!open()) {
            AccessibilityNodeInfo d = find(null, DOOR);
            // 刚点亮屏时，系统要过一会儿才说得出屏上有什么
            for (long to = now() + (dark ? 4000 : 800); d == null && now() < to; d = find(null, DOOR)) rest(100);
            if (d == null) return "没找到打开空调的按钮。先在车上打开空调画面，再点一次";
            opened = true;
            click(d, false);
            if (!appear(1500)) { d = find(null, DOOR); if (d != null) click(d, true); }
            if (!appear(1500)) { opened = false; return "空调画面打不开。先在车上打开它，再点一次"; }
        }
        AccessibilityNodeInfo n = find(AIR, HEAT);
        if (n == null) n = guess();
        if (n == null) {
            // 可能停在后排空调那一页
            AccessibilityNodeInfo r = find(AIR, ROWS);
            if (r != null) click(r, false);
            for (long to = now() + 1500; n == null && r != null && now() < to; n = find(AIR, HEAT)) rest(100);
        }
        Cockpit c = cockpit();
        if (n == null) {
            if (c != null) write(c);
            return "空调里没找到“方向盘加热”，没有按";
        }
        if (!n.isEnabled()) return "“方向盘加热”现在按不了。启动车辆后再试";
        if (c == null || !c.heatingParked() || c.cap.busy()) return "车动了，没有按";
        return click(n, finger) ? null : "按不动“方向盘加热”";
    }

    /** 屏幕黑着就点亮它，不然按不到。返回刚才是不是黑着 */
    @SuppressWarnings("deprecation")
    private boolean wake() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm == null || pm.isInteractive()) return false;
        try { pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "cockpitlab:heat").acquire(15000); }
        catch (SecurityException e) { return true; }
        for (long to = now() + 3000; !pm.isInteractive() && now() < to; ) rest(100);
        rest(500);
        return true;
    }

    /** 收起空调画面。先按返回键，不行就再按一下左侧栏上的空调 */
    private String close() {
        if (!opened) return null;
        opened = false;
        if (!open()) return null;
        AccessibilityNodeInfo top = getRootInActiveWindow();
        // 返回键现在归别的应用时不能按，会把人家关掉
        if (top != null && AIR.contentEquals(String.valueOf(top.getPackageName()))) performGlobalAction(GLOBAL_ACTION_BACK);
        if (vanish()) return null;
        AccessibilityNodeInfo d = find(null, DOOR);
        if (d != null) click(d, false);
        return vanish() ? null : "空调画面没有收起来，在车上关一下";
    }

    // ------------------------------------------------------------ 看屏幕，按屏幕

    private static long now() { return SystemClock.uptimeMillis(); }
    private static void rest(long ms) { SystemClock.sleep(ms); }

    /** 现在屏上的窗口。pkg 为空就是全部 */
    private List<AccessibilityNodeInfo> roots(String pkg) {
        List<AccessibilityNodeInfo> l = new ArrayList<AccessibilityNodeInfo>();
        List<AccessibilityWindowInfo> ws = getWindows();
        if (ws != null) for (AccessibilityWindowInfo w : ws) {
            AccessibilityNodeInfo r = w.getRoot();
            if (r != null && (pkg == null || pkg.contentEquals(String.valueOf(r.getPackageName())))) l.add(r);
        }
        return l;
    }

    private boolean open() { return !roots(AIR).isEmpty(); }

    /** 等空调画面出来，出来了再等它停稳 */
    private boolean appear(long ms) {
        for (long to = now() + ms; now() < to; rest(80)) if (open()) { rest(400); return true; }
        return false;
    }

    private boolean vanish() {
        for (long to = now() + 1200; now() < to; rest(80)) if (!open()) return true;
        return false;
    }

    /** 叫这个名字、看得见、按得了的那一个。有两个就分不清，不按 */
    private AccessibilityNodeInfo find(String pkg, String id) {
        AccessibilityNodeInfo hit = null;
        for (AccessibilityNodeInfo r : roots(pkg)) {
            for (AccessibilityNodeInfo n : r.findAccessibilityNodeInfosByViewId(r.getPackageName() + ":id/" + id)) {
                if (!n.isVisibleToUser() || !n.isClickable()) continue;
                if (hit != null) return null;
                hit = n;
            }
        }
        return hit;
    }

    /** 别的版本里按钮可能换了名字：写着“方向盘加热”的，或者名字里同时有方向盘和加热的，正好一个才算 */
    private AccessibilityNodeInfo guess() {
        List<AccessibilityNodeInfo> l = new ArrayList<AccessibilityNodeInfo>();
        for (AccessibilityNodeInfo r : roots(AIR)) collect(r, l);
        return l.size() == 1 ? l.get(0) : null;
    }

    private static void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out) {
        String id = name(n).toLowerCase(Locale.US);
        if (n.isClickable() && n.isVisibleToUser() && (text(n).contains("方向盘加热") || id.contains("heat") && (id.contains("steer") || id.contains("steel") || id.contains("wheel")))) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo k = n.getChild(i);
            if (k != null) collect(k, out);
        }
    }

    private boolean click(AccessibilityNodeInfo n, boolean finger) {
        if (!finger) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        if (b.isEmpty()) return false;
        Path p = new Path();
        p.moveTo(b.exactCenterX(), b.exactCenterY());
        return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null);
    }

    // ------------------------------------------------------------ 记下空调画面

    private static String name(AccessibilityNodeInfo n) { return n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName(); }

    private static String text(AccessibilityNodeInfo n) {
        return ((n.getText() == null ? "" : n.getText()) + " " + (n.getContentDescription() == null ? "" : n.getContentDescription())).trim();
    }

    /** 只记系统左侧栏和空调的，别的应用的画面不看 */
    private String write(Cockpit c) {
        List<String> l = new ArrayList<String>();
        for (String p : new String[]{BAR, AIR}) for (AccessibilityNodeInfo r : roots(p)) list(r, p, l, 0);
        if (l.isEmpty()) return "现在看不到空调画面，先打开它";
        StringBuilder b = new StringBuilder("共 " + l.size() + " 项：");
        for (String s : l) b.append('\n').append(s);
        c.box.info("空调画面", b.toString());
        return "记下了 " + l.size() + " 项";
    }

    private static void list(AccessibilityNodeInfo n, String pkg, List<String> out, int depth) {
        if (depth > 12 || out.size() >= 120) return;
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        if (!b.isEmpty() && (n.isClickable() || !name(n).isEmpty() || !text(n).isEmpty()))
            out.add(pkg + " | " + (n.isClickable() ? "C " : "  ") + "id=" + name(n) + " txt=" + text(n) + (n.isEnabled() ? "" : " 灰的") + " (" + b.left + "," + b.top + "," + b.right + "," + b.bottom + ")");
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo k = n.getChild(i);
            if (k != null) list(k, pkg, out, depth + 1);
        }
    }
}
