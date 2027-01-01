package com.cockpitlab.car;

import android.app.Presentation;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.PorterDuff;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.view.Display;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;

import com.cockpitlab.core.json.Json;

import java.util.List;

/**
 * 一块副屏的画面，单独一个进程。窗口里从下往上：短视频、地图、摄像头（都可有可无）、网页。网页要给它们让位时会在自己身上开个透明的洞。
 *
 * 退出时先连着送几帧全透明的再走：坦克400 上窗口直接消失的话，最后一帧会一直留在屏上。
 */
public abstract class OutService extends Service {
    public static final class Cluster extends OutService { }
    public static final class Hud extends OutService { }

    private static final int FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private IBinder hub;
    private String out = "";
    private Presentation pres;
    private FrameLayout root;
    private WebView web;
    private TextureView map;
    private ZoneLayer mapLayer;
    private String mapKey = "";
    private VideoSlot video;
    private CamSlots cams;
    private boolean leaving;

    // ------------------------------------------------------------ 主进程说的话

    private final Binder door = new Binder() {
        @Override protected boolean onTransact(int code, Parcel d, Parcel r, int flags) throws RemoteException {
            if (code < Wire.OPEN || code > Wire.CAMSAY) return super.onTransact(code, d, r, flags);
            d.enforceInterface(Wire.TAG);
            if (getCallingUid() != Process.myUid()) throw new SecurityException("只认自己");
            if (code == Wire.OPEN) {
                final IBinder h = d.readStrongBinder();
                final int display = d.readInt();
                final boolean overlay = d.readInt() != 0, soft = d.readInt() != 0;
                final String name = d.readString();
                h.linkToDeath(() -> leave("主进程没了"), 0);
                ui.post(() -> open(h, name, display, overlay, soft));
                r.writeNoException();
                r.writeInt(Process.myPid());
            } else if (code == Wire.CLOSE) leave("");
            else if (code == Wire.CAMSAY) {
                final String slot = d.readString(), text = d.readString();
                ui.post(() -> { if (!leaving && cams != null) cams.said(slot, text); });
            } else {
                byte[] b = shot();
                r.writeNoException();
                r.writeByteArray(b);
            }
            return true;
        }
    };

    @Override public IBinder onBind(Intent i) { return door; }

    // ------------------------------------------------------------ 开窗

    private void open(IBinder h, String name, int display, boolean overlay, boolean soft) {
        if (pres != null) return;
        hub = h;
        out = name;
        Display d = ((DisplayManager) getSystemService(Context.DISPLAY_SERVICE)).getDisplay(display);
        try {
            if (d == null) throw new IllegalStateException("显示屏 " + display + " 不在了");
            pres = new Presentation(this, d, R.style.OutTheme);
            Window w = pres.getWindow();
            w.requestFeature(Window.FEATURE_NO_TITLE);
            w.setFormat(PixelFormat.TRANSLUCENT);
            w.setBackgroundDrawable(null);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.addFlags(FLAGS);
            if (overlay) w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.setTitle("座舱工坊 " + out);
            pres.setCancelable(false);
            root = new FrameLayout(pres.getContext());
            pres.setContentView(root, new FrameLayout.LayoutParams(-1, -1));
            page(soft);
            pres.setOnDismissListener(x -> { if (!leaving) Wire.tell(hub, Wire.GONE, p -> p.writeString("系统关掉了窗口")); });
            pres.show();
        } catch (RuntimeException e) {
            // 主进程收到后锁住这一路，它自己会再把我们收掉
            Wire.tell(hub, Wire.GONE, p -> p.writeString("窗口打不开：" + e.getMessage()));
        }
    }

    private void page(boolean soft) {
        web = Pages.make(pres.getContext(), new Bridge(), new Pages.Host() {
            @Override public void log(String t) { Wire.tell(hub, Wire.LOG, p -> p.writeString(cut(t))); }
            // 画网页的进程没了，连自己一起退，主进程会重开一次
            @Override public void gone(boolean crashed) { log("网页内核" + (crashed ? "崩了" : "被系统收走了")); leave(""); }
        });
        video = new VideoSlot(root, out.equals("hud") ? 480 : 1920, (seq, why) -> {
            if (leaving || web == null) return;
            if (!why.isEmpty()) Wire.tell(hub, Wire.LOG, p -> p.writeString(why));
            web.evaluateJavascript("window.mediaEnded && window.mediaEnded(" + seq + "," + Json.write(why) + ")", null);
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        cams = new CamSlots(root, out.equals("hud") ? 480 : 1920, new CamSlots.Door() {
            @Override public void put(String slot, String seat, String view, Surface s, int w, int h) {
                Wire.tell(hub, Wire.CAM, p -> {
                    p.writeString(slot);
                    p.writeInt(1);
                    p.writeString(seat);
                    p.writeString(view);
                    p.writeInt(w);
                    p.writeInt(h);
                    if (s != null) s.writeToParcel(p, 0);
                });
            }
            @Override public void drop(String slot) { Wire.tell(hub, Wire.CAM, p -> { p.writeString(slot); p.writeInt(0); }); }
            @Override public void say(String slot, String text) { if (!leaving && web != null) web.evaluateJavascript("window.camState && window.camState(" + Json.write(slot) + "," + Json.write(text) + ")", null); }
        });
        web.loadUrl(Pages.AT + "web/out.html?s=" + out + (soft ? "&soft=23" : ""));
    }

    private static String cut(String s) { return cut(s, 400); }
    private static String cut(String s, int n) { return s == null ? "" : s.length() > n ? s.substring(0, n) : s; }

    /** 页面里叫 Bridge 的那个东西。每个方法都在网页内核自己的线程上 */
    private final class Bridge {
        @JavascriptInterface public String pull(double after) {
            String s = Wire.call(hub, Wire.PULL, p -> p.writeLong((long) after), Parcel::readString);
            return s == null ? "" : s;
        }
        @JavascriptInterface public void ready() { Wire.tell(hub, Wire.READY, null); }
        // 这一条要整个解析，不能断在半截
        @JavascriptInterface public void stat(String s) { Wire.tell(hub, Wire.STAT, p -> p.writeString(cut(s, 2000))); }
        @JavascriptInterface public void log(String s) { Wire.tell(hub, Wire.LOG, p -> p.writeString(cut(s))); }
        @JavascriptInterface public void video(String json) {
            if (json != null && json.length() <= 2048) ui.post(() -> {
                if (!leaving && video != null) video.show(json);
            });
        }
        @JavascriptInterface public void hole(String s) { ui.post(() -> dig(s)); }
        @JavascriptInterface public void cam(String json) {
            if (json == null || json.length() <= 2048) ui.post(() -> { if (!leaving && cams != null) cams.show(json); });
        }
        @JavascriptInterface public void probe() {
            ui.post(() -> { if (!leaving) Probe.run(pres.getWindow(), web, (two, three, seen) -> { if (!leaving) web.evaluateJavascript("probed(" + two + "," + three + ",'" + seen + "')", null); }); });
        }
    }

    // ------------------------------------------------------------ 地图：网页说在哪里，就在那里铺一块，等主进程把中控的画面送进来

    private void dig(String json) {
        if (leaving || root == null) return;
        List<Object> a = json == null || json.isEmpty() ? null : Json.arr(Json.parse(json));
        // 页面的一个点是屏上的几个点
        float k = root.getWidth() / (out.equals("hud") ? 480f : 1920f);
        boolean on = a != null && a.size() > 8;
        final int x = on ? Math.round(num(a.get(0)) * k) : 0, y = on ? Math.round(num(a.get(1)) * k) : 0, w = on ? Math.round(num(a.get(2)) * k) : 0, h = on ? Math.round(num(a.get(3)) * k) : 0;
        String key = w < 16 || h < 16 ? "" : w + "×" + h + " " + a.get(4);
        // 大小没变就只挪位置，画面不断
        if (map != null && !key.equals(mapKey)) { root.removeView(mapLayer); mapLayer = null; map = null; Wire.tell(hub, Wire.SURFACE, p -> p.writeInt(0)); }
        mapKey = key;
        if (key.isEmpty()) return;
        if (map != null) { lay(a, x, y, w, h); return; }
        final Cut c = new Cut(((DisplayManager) getSystemService(Context.DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY), String.valueOf(a.get(4)), w, h);
        final TextureView t = new TextureView(pres.getContext());
        t.setOpaque(false);
        t.setTransform(c.m);
        if (out.equals("hud")) glass(t);
        t.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            private Surface s;
            @Override public void onSurfaceTextureAvailable(SurfaceTexture x, int vw, int vh) {
                x.setDefaultBufferSize(c.w, c.h);
                s = new Surface(x);
                Wire.tell(hub, Wire.SURFACE, p -> { p.writeInt(1); s.writeToParcel(p, 0); p.writeInt(c.w); p.writeInt(c.h); });
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture x, int vw, int vh) { x.setDefaultBufferSize(c.w, c.h); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture x) { if (s != null) s.release(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture x) { }
        });
        mapLayer = new ZoneLayer(pres.getContext());
        mapLayer.addView(map = t, new FrameLayout.LayoutParams(-1, -1));
        lay(a, x, y, w, h);
    }

    /** 页面给的是 [x, y, 宽, 高, 取哪块, 透明度, 淡化, 次序, 哪几边] */
    private void lay(List<Object> a, int x, int y, int w, int h) {
        mapLayer.look(num(a.get(5)), num(a.get(6)), String.valueOf(a.get(8)));
        ZoneLayer.put(root, mapLayer, (int) num(a.get(7)), x, y, w, h);
    }

    /** 风挡上黑色等于透明，白底的地图会是一块刺眼的白。深色地图压暗底色、提亮线条；浅色地图先反色，颜色的种类不变 */
    private void glass(final TextureView t) {
        final Paint dark = new Paint(), light = new Paint();
        dark.setColorFilter(new ColorMatrixColorFilter(new float[]{1.7f, 0, 0, 0, -58, 0, 1.7f, 0, 0, -58, 0, 0, 1.7f, 0, -58, 0, 0, 0, 1, 0}));
        light.setColorFilter(new ColorMatrixColorFilter(new float[]{.976f, -2.431f, -.245f, 0, 375, -.724f, -.731f, -.245f, 0, 375, -.724f, -2.431f, 1.455f, 0, 375, 0, 0, 0, 1, 0}));
        t.setLayerPaint(dark);
        new Runnable() {
            private final Bitmap b = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            private boolean flip;
            @Override public void run() {
                if (map != t || leaving) return;
                if (t.isAvailable()) {
                    t.getBitmap(b);
                    long sum = 0;
                    for (int y = 1; y < 24; y += 2) for (int x = 1; x < 24; x += 2) { int c = b.getPixel(x, y); sum += (c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255); }
                    long avg = sum / 1440;
                    if (flip ? avg < 100 : avg > 145) t.setLayerPaint((flip = !flip) ? light : dark);
                }
                ui.postDelayed(this, 1500);
            }
        }.run();
    }

    private static float num(Object o) { return o instanceof Number ? ((Number) o).floatValue() : 0; }

    /** 从中控屏上取哪一块。取整屏时留边不变形，取一块时正好铺满 */
    static final class Cut {
        final int w, h;
        final Matrix m = new Matrix();

        Cut(Display d, String part, int vw, int vh) {
            Point real = new Point(), app = new Point();
            d.getRealSize(real);
            d.getSize(app);
            // 车机左边有一条常驻的按钮，不算在地图里
            float left = Math.max(0, real.x - app.x), aw = real.x - left, rw, rh, rx, ry;
            boolean all = part.equals("all");
            if (all) { rx = left; ry = 0; rw = aw; rh = real.y; }
            else {
                rh = real.y;
                rw = Math.min(aw, rh * vw / vh);
                rh = rw * vh / vw;
                rx = left + (part.equals("left") ? 0 : part.equals("right") ? aw - rw : (aw - rw) / 2);
                ry = (real.y - rh) / 2;
            }
            float k = Math.min(1, all ? Math.min(vw / rw, vh / rh) : vw / rw);
            w = Math.max(2, Math.round(real.x * k) & ~1);
            h = Math.max(2, Math.round(real.y * k) & ~1);
            float z = all ? Math.min(vw / rw, vh / rh) : vw / rw;
            m.setScale(real.x * z / vw, real.y * z / vh);
            m.postTranslate(-rx * z + (vw - rw * z) / 2, -ry * z + (vh - rh * z) / 2);
        }
    }

    // ------------------------------------------------------------ 截图，给手机调试看

    private byte[] shot() {
        final Presentation p = pres;
        byte[] b = p == null || leaving ? null : Shots.of(p.getWindow(), 0);
        return b == null ? new byte[0] : b;
    }

    // ------------------------------------------------------------ 退出

    /** 任何线程可调用。界面线程卡死了也要能走掉 */
    private void leave(final String why) {
        Thread t = new Thread(() -> {
            try { Thread.sleep(1500); } catch (InterruptedException e) { /* 直接走 */ }
            Process.killProcess(Process.myPid());
        }, "leave");
        t.setDaemon(true);
        t.start();
        ui.post(() -> {
            if (leaving) return;
            leaving = true;
            if (video != null) video.close();
            if (cams != null) cams.close();
            if (root == null || !root.isAttachedToWindow()) { Process.killProcess(Process.myPid()); return; }
            root.removeAllViews();
            final View clean = new View(pres.getContext()) {
                int n;
                @Override protected void onDraw(Canvas c) {
                    c.drawColor(0, PorterDuff.Mode.CLEAR);
                    if (++n < 5) postInvalidateDelayed(35);
                    else ui.postDelayed(() -> {
                        try { pres.dismiss(); } catch (RuntimeException e) { /* 窗口已经没了 */ }
                        ui.post(() -> Process.killProcess(Process.myPid()));
                    }, 40);
                }
            };
            clean.setWillNotDraw(false);
            root.addView(clean, new FrameLayout.LayoutParams(-1, -1));
        });
    }
}
