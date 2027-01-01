package com.cockpitlab.car;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Point;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Display;
import android.webkit.WebView;
import android.widget.EditText;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.cap.Tape;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.theme.Theme;
import com.cockpitlab.core.net.Tell;
import com.cockpitlab.core.up.Fetch;
import com.cockpitlab.core.up.Updater;
import com.cockpitlab.droid.Pack;
import com.cockpitlab.droid.Mail;
import com.cockpitlab.droid.Self;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 核心在真车机上的落脚点。 */
final class AndroidPlatform implements Platform {
    private final App app;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final DisplayManager dm;
    private final Map<String, Shown> windows = new HashMap<String, Shown>();
    private final Map<String, Shown> closing = new HashMap<String, Shown>();
    /** 网页画面，手机要截图时在别的线程上找它 */
    private final Map<String, WebOut> pages = new java.util.concurrent.ConcurrentHashMap<String, WebOut>();
    MapCast cast;
    private final CarEyes eyes;
    private final String boot;
    private final String installed;
    private volatile List<Screen> screens;
    private Cockpit cockpit;
    private Renew renew;
    private Updater updates;
    private CarLink link;
    private boolean asked;
    /** 正在显示的中控界面，用来弹输入框 */
    volatile Activity activity;

    private final DisplayManager.DisplayListener listener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { note("接入", id); if (cockpit != null) cockpit.screenBack(); }
        @Override public void onDisplayRemoved(int id) { note("断开", id); }
        @Override public void onDisplayChanged(int id) { screens = null; }

        private void note(String what, int id) {
            screens = null;
            Display d = dm.getDisplay(id);
            if (d != null && d.getName().startsWith(MapCast.NAME)) return;
            if (cockpit != null) cockpit.box.info("显示屏", "屏 " + id + " " + what);
        }
    };

    AndroidPlatform(App app) {
        this.app = app;
        dm = (DisplayManager) app.getSystemService(Context.DISPLAY_SERVICE);
        dm.registerDisplayListener(listener, ui);
        eyes = new CarEyes(app, this);
        int n = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        // 个别系统不提供开机次数，退而用开机时刻，取整到 10 分钟
        boot = n >= 0 ? "n" + n : "t" + (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 600000;
        long at = 0;
        try { at = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).lastUpdateTime; }
        catch (PackageManager.NameNotFoundException e) { /* 自己总是装着的 */ }
        // 自己换上新版时，系统记的安装时间不变
        installed = Long.toString(at, 36) + "-" + Self.code();
    }

    void attach(Cockpit c) {
        cockpit = c;
        cast = new MapCast(app, c);
        if (cast.none) c.box.info("导航", Cockpit.NO_MAP);
        updates = new Updater(renew = new Renew(app, this, c), Self.net());
    }

    /** 画法：空的是自动，soft 是网页的兼容画法，old 是不用网页的旧版。对下一次投屏生效 */
    void draw(String v) {
        cockpit.prefs.set("draw", v);
        cockpit.box.step("投屏", "画法换成" + (v.equals("old") ? "旧版" : v.equals("soft") ? "兼容" : "自动"));
    }

    String draw() { return cockpit.prefs.str("draw", ""); }

    @Override public Object page(String act, final Map<String, Object> m) throws Exception {
        if (act.equals("facts")) return Json.map("draw", draw());
        if (act.equals("draw")) {
            final String v = Json.str(m, "v", "");
            if (!v.matches("|soft|old")) throw new HttpServer.Halt(400, "没有这种画法");
            return cockpit.onUi(() -> { draw(v); return Json.map("ok", true); });
        }
        if (act.equals("mapStop")) return cockpit.onUi(() -> { cast.stop(); return Json.map("ok", true); });
        return null;
    }

    @Override public boolean mapNone() { return cast != null && cast.none; }

    @Override public List<String> lines(String... cmd) {
        try { return Collect.exec(cmd); } catch (java.io.IOException e) { return new ArrayList<String>(); }
    }

    private boolean web() { return !draw().equals("old") && WebView.getCurrentWebViewPackage() != null; }

    void release() {
        cast.stop();
        eyes.quit();
        dm.unregisterDisplayListener(listener);
        if (link != null) link.stop();
        link = null;
    }

    boolean granted(String p) { return app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    /** 点过“不再询问”的权限，再要系统也不会弹窗 */
    private final Set<String> silent = new HashSet<String>();

    boolean silent(String p) { return silent.contains(p); }

    /** 用户刚回答完弹窗时调用。只有这时候才分得清“没问过”和“不再询问” */
    void answered(String p) {
        if (activity != null && !granted(p) && !activity.shouldShowRequestPermissionRationale(p)) silent.add(p);
        else silent.remove(p);
    }

    @Override public File dir() { return new File(app.getFilesDir(), "cockpit"); }

    @Override public File inbox() {
        File f = app.getExternalFilesDir("inbox");
        return f != null ? f : new File(app.getFilesDir(), "inbox");
    }

    @Override public File shared() {
        return granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                ? Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) : null;
    }

    @Override public List<Disk> disks() {
        List<Disk> l = new ArrayList<Disk>();
        if (!granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)) return l;
        l.add(new Disk("disk", "车机存储", Environment.getExternalStorageDirectory(), true));
        for (StorageVolume v : app.getSystemService(StorageManager.class).getStorageVolumes()) {
            String id = v.getUuid();
            if (v.isPrimary() || id == null || !v.getState().startsWith(Environment.MEDIA_MOUNTED)) continue;
            File d = new File("/storage", id);
            // 安卓不让普通应用往 U 盘里写，多半只能看和拷出来
            if (d.canRead()) l.add(new Disk("usb-" + id, "U 盘 " + v.getDescription(app), d, d.canWrite()));
        }
        return l;
    }

    @Override public List<Screen> screens() {
        List<Screen> s = screens;
        if (s != null) return s;
        s = new ArrayList<Screen>();
        for (Display d : dm.getDisplays()) {
            if (d.getName().startsWith(MapCast.NAME)) continue;
            Point p = new Point();
            d.getRealSize(p);
            DisplayMetrics m = new DisplayMetrics();
            d.getRealMetrics(m);
            s.add(new Screen(d.getDisplayId(), d.getName(), p.x, p.y, m.densityDpi, d.getDisplayId() == Display.DEFAULT_DISPLAY,
                    (d.getFlags() & Display.FLAG_PRESENTATION) != 0));
        }
        return screens = s;
    }

    @Override public String missing(Screen s, boolean overlay) {
        if (!overlay || Settings.canDrawOverlays(app)) return null;
        boolean ok = go(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + app.getPackageName())));
        return ok ? "先在打开的页面里允许“显示在其他应用上层”，再回来投" : "没有悬浮窗权限，车机上也打不开设置页。用普通方式，或用 ADB 授权";
    }

    @Override public void open(final String out, final Screen s, boolean overlay) {
        Display d = dm.getDisplay(s.id);
        if (d == null) throw new IllegalStateException("显示屏 " + s.id + " 已经不在了");
        Shown old = windows.remove(out);
        if (old != null) old.closeImmediate();
        Shown pend = closing.remove(out);
        if (pend != null) pend.closeImmediate();
        final long at = up();
        Shown.Gone gone = new Shown.Gone() {
            @Override public void gone() {
                Shown w = windows.get(out);
                String why = w == null ? null : w.trouble();
                if (dm.getDisplay(s.id) == null) { cockpit.lostScreen(out); return; }
                cockpit.stopOut(out, why != null ? why : "系统关掉了窗口");
                cockpit.ui.toast(why != null ? why : up() - at < 2000 ? "窗口刚打开就被系统关掉，换“悬浮窗方式”再试" : "系统关掉了窗口");
            }
        };
        if (Cockpit.usesMap(cockpit.web())) cast.quiet();
        if (!web()) { windows.put(out, new OutWindow(app, d, out, cockpit, overlay, gone)); return; }
        WebOut w = new WebOut(app, cockpit, cast, eyes, d, out, overlay, draw().equals("soft"), gone), last = pages.put(out, w);
        windows.put(out, w);
        // 同一块屏用的是同一个进程名，上一个走干净了才能开新的
        if (last != null && !last.ended()) last.then(w::start); else w.start();
    }

    @Override public void close(String out) {
        Shown w = windows.remove(out);
        if (w != null) {
            Shown prev = closing.put(out, w);
            if (prev != null && prev != w) prev.closeImmediate();
            w.close();
        }
    }

    /** 收回的画面都已经走干净。在主线程上调用 */
    boolean quiet() {
        for (Shown w : closing.values()) if (!w.over()) return false;
        return windows.isEmpty();
    }

    @Override public byte[] grab(String screen, int width) {
        if (screen.equals(Theme.CENTER)) {
            MainActivity a = page();
            return a == null ? null : Shots.of(a.getWindow(), width);
        }
        WebOut w = pages.get(screen);
        return w == null || w.ended() ? null : w.shot();
    }

    @Override public byte[] asset(String path) {
        try (java.io.InputStream in = Pack.open(app, path)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        } catch (java.io.IOException e) { return null; }
    }

    /** 正显示着网页中控页的界面 */
    private MainActivity page() {
        Activity a = activity;
        return a instanceof MainActivity && ((MainActivity) a).onPage() ? (MainActivity) a : null;
    }

    @Override public boolean tap(float fx, float fy) {
        MainActivity a = page();
        if (a != null) a.tap(fx, fy);
        return a != null;
    }

    @Override public boolean tools(boolean on) {
        Activity a = activity;
        if (!(a instanceof MainActivity)) return false;
        ((MainActivity) a).tools(on);
        return true;
    }

    @Override public void clearDisplay(Screen s, boolean overlay) {
        Display d = dm.getDisplay(s.id);
        if (d == null) return;
        try { OutWindow.clearOnce(app, d, "clear-" + s.id, overlay); }
        catch (RuntimeException e) {
            if (overlay) {
                try { OutWindow.clearOnce(app, d, "clear-" + s.id, false); } catch (RuntimeException ignore) { }
            }
        }
    }

    @Override public String trouble(String out) {
        Shown w = windows.get(out);
        return w == null ? null : w.trouble();
    }

    @Override public void runUi(Runnable r) { ui.post(r); }

    @Override public byte[] render(int w, int h, boolean jpeg, Draw d) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            if (jpeg) b.eraseColor(0xFF000000);
            Canvas c = new Canvas(b);
            d.draw(new AGfx().on(c), w, h);
            ByteArrayOutputStream o = new ByteArrayOutputStream(w * h / 6);
            b.compress(jpeg ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, 82, o);
            return o.toByteArray();
        } finally { b.recycle(); }
    }

    @Override public Map<String, Object> facts() {
        Map<String, Object> m = Json.map("platform", "Android", "maker", Build.MANUFACTURER, "model", Build.MODEL, "device", Build.DEVICE,
                "board", Build.BOARD, "hardware", Build.HARDWARE, "android", Build.VERSION.RELEASE, "sdk", Build.VERSION.SDK_INT,
                "patch", Build.VERSION.SECURITY_PATCH, "build", Build.DISPLAY, "type", Build.TYPE,
                "automotive", app.getPackageManager().hasSystemFeature("android.hardware.type.automotive"),
                "overlay", Settings.canDrawOverlays(app), "uptimeSec", SystemClock.elapsedRealtime() / 1000);
        // 没进工程模式的普通车机读不读得到数，看这几样
        m.put("developer", Settings.Global.getInt(app.getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, -1));
        m.put("usbDebug", Settings.Global.getInt(app.getContentResolver(), Settings.Global.ADB_ENABLED, -1));
        m.put("usb", prop("sys.usb.state"));
        m.put("factory", prop("persist.gwm.factory_mode"));
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        ((ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
        m.put("memoryMB", mi.totalMem / 1048576);
        m.put("freeMemoryMB", mi.availMem / 1048576);
        List<Object> ds = new ArrayList<Object>();
        for (Display d : dm.getDisplays()) {
            DisplayMetrics x = new DisplayMetrics();
            d.getRealMetrics(x);
            ds.add(Json.map("id", d.getDisplayId(), "name", d.getName(), "w", x.widthPixels, "h", x.heightPixels, "dpi", x.densityDpi,
                    "flags", d.getFlags(), "state", d.getState(), "fps", d.getRefreshRate()));
        }
        m.put("displays", ds);
        List<Object> se = new ArrayList<Object>();
        for (Sensor s : ((SensorManager) app.getSystemService(Context.SENSOR_SERVICE)).getSensorList(Sensor.TYPE_ALL))
            se.add(s.getStringType() + " | " + s.getName());
        m.put("sensors", se);
        Map<String, Object> pm = Json.map();
        pm.put(Manifest.permission.ACCESS_FINE_LOCATION, granted(Manifest.permission.ACCESS_FINE_LOCATION));
        pm.put(Manifest.permission.WRITE_EXTERNAL_STORAGE, granted(Manifest.permission.WRITE_EXTERNAL_STORAGE));
        pm.put(Manifest.permission.CAMERA, granted(Manifest.permission.CAMERA));
        for (String p : CAR) pm.put(p, granted(p));
        m.put("permissions", pm);
        if (link != null) m.put("carProperties", link.report());
        List<Object> ws = new ArrayList<Object>();
        for (Shown w : windows.values()) ws.add(w.stats());
        m.put("windows", ws);
        PackageInfo wv = WebView.getCurrentWebViewPackage();
        m.put("webview", wv == null ? "没有" : wv.packageName + " " + wv.versionName);
        m.put("running", Self.story(app));
        return m;
    }

    /** 系统属性，只读。不让看的是空的，没有这个办法是 null */
    private static String prop(String key) {
        try { return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, key); }
        catch (Exception e) { return null; }
    }

    private boolean go(Intent i) {
        try { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; }
        catch (RuntimeException e) {
            // 车机常把系统设置页删掉，这里会是 ActivityNotFoundException 或 SecurityException
            cockpit.box.warn("系统页面", i.getAction() + " 打不开：" + e.getMessage());
            return false;
        }
    }

    boolean open(Intent i) { return go(i); }

    @Override public CarEyes eyes() { return eyes; }

    @Override public Tell tell() { return Mail.of(app); }

    @Override public Updater updates() { return updates; }

    @Override public String install(File apk) throws Exception {
        String v = renew.fits(apk), wait = cockpit.holdUpdate();
        if (v == null) return installer(apk);
        if (!updates.take(apk, v)) throw new IllegalStateException("正在更新，等一下再试");
        return "车机收到了 " + v + "，" + (wait == null ? "正在换上，几秒后自己重新打开" : wait);
    }

    /** 打开系统的安装界面 */
    String installer(File apk) {
        if (!app.getPackageManager().canRequestPackageInstalls()
                && go(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.getPackageName()))))
            return "先在车机屏幕上允许“安装未知应用”，再试一次";
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(ApkProvider.uri(apk), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!go(i)) throw new IllegalStateException("这台车机没有开放系统安装界面，只能用 ADB 安装");
        return "已在车机屏幕上打开安装界面，请到车上点确认";
    }

    @Override public void askText(String title, String initial, final TextBack back) {
        Activity a = activity;
        if (a == null) return;
        final EditText e = new EditText(a);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setText(initial);
        e.setSelectAllOnFocus(true);
        new AlertDialog.Builder(a).setTitle(title).setView(e)
                .setPositiveButton("确定", (d, w) -> back.text(e.getText().toString()))
                .setNegativeButton("取消", null).show();
    }

    private static final String[] CAR = {"android.car.permission.CAR_SPEED", "android.car.permission.CAR_ENERGY", "android.car.permission.CAR_POWERTRAIN",
            "android.car.permission.CAR_INFO", "android.car.permission.CAR_EXTERIOR_LIGHTS", "android.car.permission.CAR_ENGINE_DETAILED",
            "android.car.permission.CAR_MILEAGE", "android.car.permission.CAR_EXTERIOR_ENVIRONMENT"};

    @Override public void sense(boolean gps, boolean tilt) {
        Sources s = app.sources();
        if (s != null) s.sense(gps, tilt);
    }

    @Override public void carLink(boolean on) {
        if (link != null) link.stop();
        link = null;
        if (!on) { asked = false; return; }
        link = new CarLink(app, cockpit, silent(CAR[0]));
        link.start();
        // 车速和电量要用户在弹窗里点允许。系统不肯给的不会弹窗，直接当拒绝
        List<String> need = new ArrayList<String>();
        for (String p : CAR) if (!granted(p)) need.add(p);
        if (asked || activity == null || need.isEmpty()) return;
        asked = true;
        activity.requestPermissions(need.toArray(new String[0]), Sources.ASK_CAR);
    }

    // ------------------------------------------------------------ 方向盘加热

    @Override public boolean steerHeatReady() { return SteerHeatService.ready(); }

    @Override public boolean steerHeatOpenSettings() {
        return go(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    @Override public String steerHeatPress(boolean finger) { return SteerHeatService.press(finger); }

    @Override public String steerHeatFinish() { return SteerHeatService.finish(); }

    @Override public String steerHeatDump() { return SteerHeatService.dump(cockpit); }

    // ------------------------------------------------------------ 采集

    /** 在安卓模拟器里跑时，车外的 QNX 由电脑上的假 QNX 顶替 */
    private static final boolean EMULATOR = Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish");

    @Override public String qnx() { return EMULATOR ? "10.0.2.2:18323" : null; }
    @Override public List<String> bus() { return EMULATOR ? Arrays.asList("10.0.2.2:18401") : null; }
    @Override public String model() { return Build.MODEL; }
    @Override public String build() { return Build.DISPLAY; }
    @Override public Fetch net() { return Self.net(); }
    @Override public Keys keys() { return new CarKeys(app.getPackageName()); }
    @Override public int adbPort() { return 5555; }
    @Override public void collect(Capture.Shelf s) { new Collect(app, this).all(s); }
    @Override public Closeable watch(Tape t) { return new Watch(app, t); }
    @Override public boolean extra(String line, Capture.Sheet s) throws Exception { return new Collect(app, this).extra(line, s); }

    /** 模拟器没有显卡时，每种画法头一次用都要现编译，界面会停十几秒 */
    @Override public int patience() { return EMULATOR ? 60 : 12; }

    /** 直接结束进程：系统会立刻收走全部窗口，原车画面就回来了 */
    @Override public void panic(String why) {
        Self.stuck(app, why);
        Process.killProcess(Process.myPid());
    }

    @Override public String version() { return Self.name(); }
    @Override public long wall() { return System.currentTimeMillis(); }
    @Override public long up() { return SystemClock.elapsedRealtime(); }
    @Override public String bootId() { return boot; }
    @Override public String installId() { return installed; }
}
