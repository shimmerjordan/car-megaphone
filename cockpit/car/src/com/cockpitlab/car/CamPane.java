package com.cockpitlab.car;

import android.annotation.SuppressLint;
import android.app.Presentation;
import android.content.Context;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Size;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cam.Eyes;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** 屏上的一个小窗。都是单独的窗口，本应用不在前面时照样在。 */
abstract class CamPane {
    Eyes.Pane p;
    final Handler ui = new Handler(Looper.getMainLooper());

    CamPane(Eyes.Pane p) { this.p = p; }

    abstract void move(Eyes.Pane to);
    abstract void close();
    /** 环视的这一路为什么没有画面，好了是空的 */
    void told(String text) { }

    /** 摄像头画面往一个窗口里送 */
    static class Shown extends Optics.Out {
        private final Eyes.Back back;
        private String where;
        Shown(Eyes.Pane p, Surface s, float round, float line, Eyes.Back back) { super(p.look, p.w, p.h); surface = s; this.round = round; this.line = line; where = p.where; this.back = back; }
        @Override boolean drawn(long ns) { if (where != null) back.shown(where); where = null; return true; }
        @Override boolean failed(String why) { return true; }
    }

    // ------------------------------------------------------------ 网页画面里的一块

    /** text 是空的就是有画面 */
    interface Say { void say(String text); }

    /** 画面进程给的一块画布，和要告诉它的话。只在主线程上用 */
    static final class Place {
        final Surface s;
        private final Say to;
        private String why = "", said;
        /** 现在有画面；这一次开起来以后有过画面 */
        private boolean on, was;
        /** 不要了，别再说话：同一个名字可能已经给了新的一块 */
        boolean over;

        Place(Surface s, Say to) { this.s = s; this.to = to; }

        void why(String t) { why = t; say(); }
        void on(boolean v) { on = v; was |= v; say(); }
        /** 从头开一次 */
        void open() { was = false; on(false); }

        private void say() {
            String t = on ? "" : !why.isEmpty() ? why : s == null ? "" : was ? "画面停了" : "正在打开";
            if (over || t.equals(said)) return;
            said = t;
            to.say(t);
        }
    }

    /** 没有画面、画面停了，就变回全透明：停住的画面会骗人 */
    static final class Slot extends CamPane {
        private final Optics optics;
        private final Optics.Out out;

        Slot(Eyes.Pane p, final Place at, final Optics optics, Size size, float wider, Eyes.Back back) {
            super(p);
            this.optics = optics;
            at.open();
            out = new Shown(p, at.s, 0, 0, back) {
                private boolean lit;
                private void lit(boolean v) { if (v != lit) { lit = v; ui.post(() -> at.on(v)); } }
                @Override boolean drawn(long ns) { lit(true); return super.drawn(ns); }
                @Override void quiet(boolean on) { if (!on) { optics.blank(this); lit(false); } }
                @Override boolean failed(String why) { optics.blank(this); lit(false); return true; }
                @Override void gone() { lit(false); }
            };
            out.wider = wider;
            optics.add(p.cam, size, out);
        }

        @Override void move(Eyes.Pane to) { p = to; }
        @Override void close() { optics.wipe(out, 2, () -> { }); }
    }

    // ------------------------------------------------------------ 仪表上的

    /**
     * 有画面才亮，断了就变回全透明，露出底下的仪表：停住的画面会骗人。
     * 不用系统的硬件加速画：副屏一旦不取画面，整个应用共用的那条渲染线程会跟着卡死。
     */
    static final class Dash extends CamPane implements SurfaceHolder.Callback2 {
        private static final int FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        private final Optics optics;
        private final Size size;
        private final Eyes.Back back;
        private final Presentation pres;
        private Optics.Out out;
        private boolean closed;

        Dash(App app, Eyes.Pane p, Optics optics, Size size, final Eyes.Back back) {
            super(p);
            this.optics = optics;
            this.size = size;
            this.back = back;
            Display d = ((DisplayManager) app.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(p.display);
            if (d == null) throw new IllegalStateException("仪表那块屏不在了");
            pres = new Presentation(app, d, R.style.OutTheme);
            Window w = pres.getWindow();
            w.requestFeature(Window.FEATURE_NO_TITLE);
            w.takeSurface(this);
            w.setFormat(PixelFormat.TRANSLUCENT);
            w.setBackgroundDrawable(null);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.addFlags(FLAGS);
            if (app.cockpit().prefs.bool("overlay", false)) w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            place();
            pres.setCancelable(false);
            pres.setOnDismissListener(x -> { if (!closed) back.failed(this.p.where, "系统关掉了仪表上的小窗"); });
            pres.show();
            // 显示以后系统会把大小改回铺满
            place();
        }

        private void place() {
            WindowManager.LayoutParams l = pres.getWindow().getAttributes();
            l.setTitle("座舱工坊 转向");
            l.gravity = Gravity.TOP | Gravity.START;
            l.x = p.x;
            l.y = p.y;
            l.width = p.w;
            l.height = p.h;
            pres.getWindow().setAttributes(l);
        }

        @Override void move(Eyes.Pane to) { p = to; if (!closed) place(); }

        @Override void close() {
            if (closed) return;
            closed = true;
            final Runnable end = new Runnable() {
                private boolean done;
                @Override public void run() {
                    if (done) return;
                    done = true;
                    try { pres.dismiss(); } catch (RuntimeException e) { /* 那块屏已经没了 */ }
                }
            };
            if (out == null) { end.run(); return; }
            optics.wipe(out, 4, () -> ui.post(end));
            ui.postDelayed(end, 3000);
        }

        @Override public void surfaceCreated(SurfaceHolder s) { }

        @Override public void surfaceChanged(SurfaceHolder s, int format, int w, int h) {
            if (closed || w != p.w || h != p.h) return;
            if (out != null) optics.remove(out, null);
            out = new Shown(p, s.getSurface(), 14, 2, back) {
                @Override void quiet(boolean on) { if (!on) optics.blank(this); }
                @Override boolean failed(String why) { optics.blank(this); return true; }
            };
            optics.add(p.cam, size, out);
        }

        /** 返回以后系统就把画布收走，所以要等那边停手 */
        @Override public void surfaceDestroyed(SurfaceHolder s) {
            if (out == null) return;
            final CountDownLatch l = new CountDownLatch(1);
            optics.remove(out, l::countDown);
            out = null;
            try { l.await(400, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }

        @Override public void surfaceRedrawNeeded(SurfaceHolder s) { }
    }

    // ------------------------------------------------------------ 中控上的

    /** 打转向弹出来的、一直开着的悬浮窗、和“谁正在看”的那一条 */
    @SuppressLint({"ViewConstructor", "ClickableViewAccessibility"})
    static final class Float extends CamPane {
        private final WindowManager wm;
        private final WindowManager.LayoutParams l;
        private final FrameLayout root;
        private final Eyes.Back back;
        private final Optics optics;
        private final Size size;
        private final int[] room;
        private Optics.Out out;
        private TextView note, cross;
        private WebView web;
        private boolean closed;
        private int remade;
        private long remadeAt;

        Float(App app, Cockpit c, Eyes.Pane p, Optics optics, Size size, Eyes.Back back) {
            super(p);
            this.optics = optics;
            this.size = size;
            this.back = back;
            room = app.platform().eyes().room();
            wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            l = new WindowManager.LayoutParams(p.w, p.h, p.x, p.y, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED | (p.what.equals(Eyes.TEXT) ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0), PixelFormat.TRANSLUCENT);
            l.gravity = Gravity.TOP | Gravity.START;
            l.setTitle("座舱工坊 小窗");
            root = new FrameLayout(app);
            final float round = p.what.equals(Eyes.TEXT) ? p.h / 2f : p.h * .05f;
            GradientDrawable b = new GradientDrawable();
            b.setColor(p.what.equals(Eyes.TEXT) ? 0xE6B3261E : 0xF20C0F12);
            b.setCornerRadius(round);
            root.setBackground(b);
            root.setClipToOutline(true);
            root.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), round); }
            });
            if (p.what.equals(Eyes.TEXT)) root.addView(text(p.title, p.h * .46f, 0xFFFFFFFF), new FrameLayout.LayoutParams(-1, -1));
            else {
                if (p.what.equals(Eyes.CAM)) camera(); else gauge(app, c);
                buttons();
            }
            wm.addView(root, l);
        }

        private TextView text(String s, float px, int color) {
            TextView t = new TextView(root.getContext());
            t.setText(s);
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px);
            t.setTextColor(color);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            t.setPadding(Math.round(px * .7f), 0, Math.round(px * .7f), 0);
            return t;
        }

        private void camera() {
            final TextureView v = new TextureView(root.getContext());
            v.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(final SurfaceTexture x, int w, int h) {
                    x.setDefaultBufferSize(p.w, p.h);
                    out = new Shown(p, new Surface(x), 0, 0, back) {
                        private boolean first = true;
                        @Override boolean drawn(long ns) { if (first) { first = false; tell(""); } return super.drawn(ns); }
                        @Override void quiet(boolean on) { tell(on ? "" : "画面停了"); }
                        @Override boolean failed(String why) { first = true; tell(why); return true; }
                        @Override void gone() { surface.release(); x.release(); }
                    };
                    optics.add(p.cam, size, out);
                }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture x, int w, int h) { }
                // 画布由那个线程用完了再放
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture x) { if (out != null) optics.remove(out, null); return out == null; }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture x) { }
            });
            root.addView(v, new FrameLayout.LayoutParams(-1, -1));
            note = text("正在打开…", p.h * .06f, 0xFFE9EEF2);
            note.setSingleLine(false);
            note.setBackgroundColor(0xFF0C0F12);
            root.addView(note, new FrameLayout.LayoutParams(-1, -1));
            TextView name = text(p.title, p.h * .062f, 0xFFFFFFFF);
            GradientDrawable b = new GradientDrawable();
            b.setColor(0x99000000);
            b.setCornerRadius(p.h * .02f);
            name.setBackground(b);
            FrameLayout.LayoutParams q = new FrameLayout.LayoutParams(-2, Math.round(p.h * .1f), Gravity.TOP | Gravity.START);
            q.leftMargin = q.topMargin = Math.round(p.h * .03f);
            root.addView(name, q);
        }

        /** 停住的画面会骗人，盖成黑的再写原因。任何线程 */
        private void tell(final String s) {
            ui.post(() -> {
                if (note == null) return;
                note.setText(s);
                note.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
            });
        }

        @Override void told(String text) { if (!text.isEmpty()) tell(text); }

        // -------------------------------------------------------- 小仪表

        private void gauge(final App app, final Cockpit c) {
            web = Pages.make(app, new Object() {
                private long told;
                @JavascriptInterface public String pull(double after) {
                    long at = c.live.pulse();
                    String s = c.live.diff((long) after, SystemClock.elapsedRealtime(), told);
                    if (!s.isEmpty()) told = at;
                    return s;
                }
                @JavascriptInterface public void log(String s) { c.box.warn("画面", "悬浮窗：" + s); }
            }, new Pages.Host() {
                @Override public void log(String t) { c.box.warn("画面", "悬浮窗：" + t); }
                @Override public void gone(boolean crashed) {
                    c.box.warn("画面", "悬浮窗的网页内核" + (crashed ? "崩了" : "被系统收走了"));
                    if (closed || web == null) return;
                    root.removeView(web);
                    web.destroy();
                    web = null;
                    long now = SystemClock.uptimeMillis();
                    if (now - remadeAt > 300000) remade = 0;
                    remadeAt = now;
                    if (++remade > 2) back.failed(p.where, "悬浮窗的画面反复出错，已收掉"); else { gauge(app, c); }
                }
            });
            root.addView(web, 0, new FrameLayout.LayoutParams(-1, -1));
            web.loadUrl(Pages.AT + "web/float.html");
        }

        // -------------------------------------------------------- 拖动和关掉

        private final Runnable hide = () -> { if (cross != null) cross.setVisibility(View.GONE); };

        private void buttons() {
            // 悬浮窗点一下露出关闭按钮，拖着走；转向小窗点一下就收
            final boolean stays = p.where.equals(Eyes.FLOAT);
            if (stays) {
                int s = Math.round(Math.max(56, p.h * .17f));
                cross = text("×", s * .62f, 0xFFFFFFFF);
                cross.setPadding(0, 0, 0, Math.round(s * .06f));
                cross.setContentDescription("关掉悬浮窗");
                GradientDrawable b = new GradientDrawable();
                b.setColor(0xCC000000);
                b.setCornerRadius(s / 2f);
                cross.setBackground(b);
                cross.setVisibility(View.GONE);
                FrameLayout.LayoutParams q = new FrameLayout.LayoutParams(s, s, Gravity.TOP | Gravity.END);
                q.topMargin = q.rightMargin = Math.round(s * .15f);
                root.addView(cross, q);
                cross.setOnClickListener(v -> back.closed(p.where));
            }
            View top = new View(root.getContext());
            top.setContentDescription(stays ? "悬浮窗" : "转向小窗");
            top.setOnTouchListener(new View.OnTouchListener() {
                private float x0, y0;
                private int lx, ly;
                private boolean drag;
                @Override public boolean onTouch(View v, MotionEvent e) {
                    float x = e.getRawX(), y = e.getRawY();
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN: x0 = x; y0 = y; lx = l.x; ly = l.y; drag = false; return true;
                        case MotionEvent.ACTION_MOVE:
                            if (!stays) return true;
                            if (!drag && Math.hypot(x - x0, y - y0) < 24) return true;
                            drag = true;
                            l.x = Math.max(0, Math.min(room[0] - p.w, Math.round(lx + x - x0)));
                            l.y = Math.max(0, Math.min(room[1] - p.h, Math.round(ly + y - y0)));
                            if (!closed) wm.updateViewLayout(root, l);
                            return true;
                        case MotionEvent.ACTION_UP:
                            if (drag) back.moved(p.where, l.x, l.y);
                            else if (!stays) back.closed(p.where);
                            else {
                                cross.setVisibility(cross.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                                ui.removeCallbacks(hide);
                                ui.postDelayed(hide, 4000);
                            }
                            return true;
                        default: return true;
                    }
                }
            });
            // 盖在画面上、关闭按钮下面
            root.addView(top, cross == null ? root.getChildCount() : root.getChildCount() - 1, new FrameLayout.LayoutParams(-1, -1));
        }

        @Override void move(Eyes.Pane to) {
            p = to;
            if (closed) return;
            l.x = to.x;
            l.y = to.y;
            wm.updateViewLayout(root, l);
        }

        @Override void close() {
            if (closed) return;
            closed = true;
            ui.removeCallbacks(hide);
            try { wm.removeView(root); } catch (IllegalArgumentException e) { /* 系统已经收掉 */ }
            if (web != null) { root.removeAllViews(); web.destroy(); web = null; }
        }
    }
}
