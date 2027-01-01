package com.cockpitlab.car;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Size;
import android.view.Display;
import android.view.Surface;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cam.Cams;
import com.cockpitlab.core.cam.Eyes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** 车机上的摄像头和小窗。平常只问安卓标准的摄像头接口，它列出几路就是几路；环视的几路由核心把压好的画面送来。 */
final class CarEyes implements Eyes {
    /** 权限弹窗的编号 */
    static final int ASK = 7;
    private static final long LOOK_AGAIN = 15000;
    /** 隔多久看一次画面那边好不好；丢下一套以后隔多久才开新的，让显卡缓一缓 */
    private static final long TICK = 500, CALM = 3000;

    private final App app;
    private final AndroidPlatform pf;
    private final CameraManager cm;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, CamPane> panes = new HashMap<String, CamPane>();
    /** 副屏的网页画面给的画布，见 place */
    private final Map<String, CamPane.Place> places = new HashMap<String, CamPane.Place>();
    private Back back;
    private Optics optics;
    private Handler work;
    /** 不能用了丢下的几套。卡着的醒了会自己收好，收好的划掉 */
    private final List<Optics> dropped = new ArrayList<Optics>();
    private long droppedAt;
    private boolean guarding;
    private volatile List<Cam> cams;
    private volatile long lookedAt;
    private final Map<String, Size> sizes = new java.util.concurrent.ConcurrentHashMap<String, Size>();

    CarEyes(App app, AndroidPlatform pf) {
        this.app = app;
        this.pf = pf;
        cm = (CameraManager) app.getSystemService(Context.CAMERA_SERVICE);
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
            optics = new Optics(cm, back);
        }
        if (!guarding) { guarding = true; ui.postDelayed(guard, TICK); }
        return optics;
    }

    private static final String JAM = "显卡卡住了，缓一缓自己再试";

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

    // ------------------------------------------------------------ 有哪几路

    @Override public List<Cam> list() {
        List<Cam> l = cams;
        // 刚开机时摄像头服务可能还没起来，空的过一会儿再问
        if (l != null && (!l.isEmpty() || SystemClock.uptimeMillis() - lookedAt < LOOK_AGAIN)) return l;
        lookedAt = SystemClock.uptimeMillis();
        l = new ArrayList<Cam>();
        try {
            for (String id : cm.getCameraIdList()) {
                Cam c = cam(id);
                if (c != null) l.add(c);
            }
        } catch (CameraAccessException | RuntimeException e) { /* 没有摄像头服务，当没有 */ }
        return cams = l;
    }

    private Cam cam(String id) {
        try {
            CameraCharacteristics c = cm.getCameraCharacteristics(id);
            Size z = pick(c);
            Integer face = c.get(CameraCharacteristics.LENS_FACING), turn = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sizes.put(id, z);
            // 系统会按装的方向把画面转正，横着装的转正以后宽高对调
            boolean side = turn != null && turn % 180 == 90;
            int w = side ? z.getHeight() : z.getWidth(), h = side ? z.getWidth() : z.getHeight();
            String what = face == null ? "" : face == CameraCharacteristics.LENS_FACING_FRONT ? "前置，" : face == CameraCharacteristics.LENS_FACING_BACK ? "后置，" : "外接，";
            return new Cam(id, what + w + "×" + h, w, h);
        } catch (CameraAccessException | RuntimeException e) { return null; }
    }

    /** 不超过 1280×960 里最大的。再大手机上也看不出，编码却慢得多 */
    private static Size pick(CameraCharacteristics c) {
        StreamConfigurationMap m = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] all = m == null ? null : m.getOutputSizes(SurfaceTexture.class);
        Size best = null, least = null;
        if (all != null) for (Size s : all) {
            long a = (long) s.getWidth() * s.getHeight();
            if (least == null || a < (long) least.getWidth() * least.getHeight()) least = s;
            if (a <= 1280 * 960 && (best == null || a > (long) best.getWidth() * best.getHeight())) best = s;
        }
        return best != null ? best : least != null ? least : new Size(1280, 720);
    }

    @Override public String trouble() {
        return list().isEmpty() ? "这台车机没有把摄像头开放给应用" : pf.granted(Manifest.permission.CAMERA) ? null : "还没有允许使用摄像头";
    }

    @Override public String ask() {
        if (pf.granted(Manifest.permission.CAMERA)) return null;
        Activity a = pf.activity;
        if (a == null) return "先在车机上打开座舱工坊，再点一次";
        if (pf.silent(Manifest.permission.CAMERA)) return pf.open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.getPackageName())))
                ? "在打开的页面里点“权限”，允许摄像头" : "系统不再询问了，要到系统设置里允许摄像头";
        a.requestPermissions(new String[]{Manifest.permission.CAMERA}, ASK);
        return null;
    }

    // ------------------------------------------------------------ 看

    /** 环视四路都是这么大 */
    private static final Cam AROUND = new Cam("", "", 1280, 960);

    private Size size(String cam) {
        Size s = Cams.ring(cam) ? new Size(AROUND.w, AROUND.h) : sizes.get(cam);
        return s == null ? new Size(1280, 720) : s;
    }

    private Cam find(String id) throws IOException {
        if (Cams.ring(id)) return AROUND;
        for (Cam c : list()) if (c.id.equals(id)) return c;
        throw new IOException("没有这一路摄像头");
    }

    /** 摆好以后的宽高。编码器喜欢 16 的倍数 */
    private static int[] shape(Cam c, Look look, int w) {
        int cw = look.lies() ? c.h : c.w, ch = look.lies() ? c.w : c.h;
        float k = Math.min(1, Math.max(cw, ch) <= 0 ? 1 : w / (float) Math.max(cw, ch));
        return new int[]{Math.max(64, Math.round(cw * k / 16) * 16), Math.max(64, Math.round(ch * k / 16) * 16)};
    }

    @Override public Watch watch(String cam, Look look, int w, boolean plain, Sink to) throws IOException {
        int[] z = shape(find(cam), look, w);
        final Optics o;
        try { o = optics(); } catch (IllegalStateException e) { throw new IOException(e.getMessage()); }
        Coder c = new Coder(look, z[0], z[1], to, work, o, plain);
        o.add(cam, size(cam), c);
        return c;
    }

    @Override public void soon(String cam) {
        try { optics().soon(cam, size(cam)); } catch (IllegalStateException e) { /* 刚卡过。真开小窗时会说 */ }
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
        if (at != null) panes.put(p.where, new CamPane.Slot(p, at, optics(), size(p.cam), wider(p), back));
        else panes.put(p.where, p.where.equals(CLUSTER) ? new CamPane.Dash(app, p, optics(), size(p.cam), back) : new CamPane.Float(app, c, p, p.what.equals(CAM) ? optics() : null, size(p.cam), back));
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
    private float wider(Pane p) {
        try {
            Cam c = find(p.cam);
            return p.w / (float) p.h * (p.look.lies() ? c.w / (float) c.h : c.h / (float) c.w);
        } catch (IOException e) { return 1; }
    }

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
