package com.cockpitlab.car;

import android.app.Presentation;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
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
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;

import com.cockpitlab.core.json.Json;


/**
 * 一块副屏的画面，单独一个进程。窗口里从下往上：短视频、摄像头（都可有可无）、网页。网页要给它们让位时会在自己身上开个透明的洞。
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
    private VideoSlot video;
    private CamSlots cams;
    private boolean leaving, dark;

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
            pres = Glass.on(this, d);
            Window w = pres.getWindow();
            w.addFlags(FLAGS);
            if (overlay) w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.setTitle("座舱工坊 " + out);
            root = new FrameLayout(pres.getContext());
            pres.setContentView(root, new FrameLayout.LayoutParams(-1, -1));
            page(soft);
            pres.setOnDismissListener(x -> { if (!leaving) Wire.tell(hub, Wire.GONE, p -> p.writeString("系统关掉了窗口")); });
            Glass.show(pres);
            ((DisplayManager) getSystemService(Context.DISPLAY_SERVICE)).registerDisplayListener(lamp, ui);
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
        video = new VideoSlot(root, out.equals("hud") ? 480 : 1920, new VideoSlot.Events() {
            @Override public void on(int seq) { if (!leaving) web.evaluateJavascript("window.mediaOn && window.mediaOn(" + seq + ")", null); }
            @Override public void end(int seq, String why) {
                if (leaving) return;
                if (!why.isEmpty()) log(why);
                web.evaluateJavascript("window.mediaEnded && window.mediaEnded(" + seq + "," + Json.write(why) + ")", null);
            }
            @Override public void log(String t) { Wire.tell(hub, Wire.LOG, p -> p.writeString(cut(t))); }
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

    // ------------------------------------------------------------ 屏灭了

    private final DisplayManager.DisplayListener lamp = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) { dim(false); }
    };
    private final Runnable look = () -> dim(false);

    /** 这块屏灭着，就让网页歇着：不取数、不画，视频和摄像头也收掉。灭着时每秒再看一眼，通知漏了也能醒过来 */
    private void dim(boolean fresh) {
        ui.removeCallbacks(look);
        if (leaving || pres == null || web == null) return;
        boolean off = pres.getDisplay().getState() == Display.STATE_OFF;
        if (off) ui.postDelayed(look, 1000);
        if (off == dark && !fresh) return;
        dark = off;
        web.evaluateJavascript("window.rest && window.rest(" + off + ")", null);
    }

    private static String cut(String s) { return cut(s, 400); }
    private static String cut(String s, int n) { return s == null ? "" : s.length() > n ? s.substring(0, n) : s; }

    /** 页面里叫 Bridge 的那个东西。每个方法都在网页内核自己的线程上 */
    private final class Bridge {
        @JavascriptInterface public String pull(double after) {
            String s = Wire.call(hub, Wire.PULL, p -> p.writeLong((long) after), Parcel::readString);
            return s == null ? "" : s;
        }
        @JavascriptInterface public void ready() {
            Wire.tell(hub, Wire.READY, null);
            ui.post(() -> dim(true));
        }
        // 这一条要整个解析，不能断在半截
        @JavascriptInterface public void stat(String s) { Wire.tell(hub, Wire.STAT, p -> p.writeString(cut(s, 2000))); }
        @JavascriptInterface public void log(String s) { Wire.tell(hub, Wire.LOG, p -> p.writeString(cut(s))); }
        @JavascriptInterface public void video(String json) {
            if (json != null && json.length() <= 2048) ui.post(() -> {
                if (!leaving && video != null) video.show(json);
            });
        }
        /** 视频放得跟不跟得上，空的是没在放 */
        @JavascriptInterface public String film() { VideoSlot v = video; return v == null ? "" : v.stat(); }
        @JavascriptInterface public void cam(String json) {
            if (json == null || json.length() <= 2048) ui.post(() -> { if (!leaving && cams != null) cams.show(json); });
        }
        @JavascriptInterface public void probe() {
            ui.post(() -> { if (!leaving) Probe.run(pres.getWindow(), web, (two, three, seen) -> { if (!leaving) web.evaluateJavascript("probed(" + two + "," + three + ",'" + seen + "')", null); }); });
        }
    }

    // ------------------------------------------------------------ 截图，给手机调试看

    private byte[] shot() {
        final Presentation p = pres;
        final VideoSlot v = video;
        byte[] b = p == null || leaving ? null : Shots.of(p.getWindow(), 0, v == null ? null : v.under());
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
