package com.cockpitlab.car;

import android.annotation.SuppressLint;
import android.app.Presentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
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

/** 屏上的一个小窗。都是单独的窗口，本应用不在前面时照样在。 */
abstract class CamPane {
    /** 说给画面进程听的：这块画布画不上去了，换一块新的来，见 CamSlots。别处就当一句话显示出来 */
    static final String ANEW = Gate.ANEW;
    /** 这么久没有新画面，画的那个线程又没说话，界面线程自己先把它遮起来 */
    private static final long STALE = 1500;
    static final Handler UI = new Handler(Looper.getMainLooper());

    Eyes.Pane p;

    CamPane(Eyes.Pane p) { this.p = p; }

    abstract void move(Eyes.Pane to);
    abstract void close();
    /** 这一路为什么没有画面，好了是空的 */
    void told(String text) { }
    /** 开着的时候半秒来一次：画面停没停 */
    void check(long now) { }

    /** 摄像头画面往一个窗口里送 */
    static class Shown extends Optics.Out {
        private final Eyes.Back back;
        private final String where;
        private boolean told;
        /** 最近一次画上去的时间 */
        private volatile long at;
        Shown(Eyes.Pane p, Surface s, float round, float line, Eyes.Back back) { super(p.look, p.w, p.h); surface = s; this.round = round; this.line = line; where = p.where; this.back = back; }
        @Override boolean drawn(long ns) { at = SystemClock.uptimeMillis(); if (!told) { told = true; back.shown(where); } return true; }
        @Override boolean failed(String why) { return true; }
        /** 由 Cams 收掉，隔一阵重新开 */
        @Override void broke(final String why) { UI.post(() -> { if (!left) back.failed(where, why); }); }
        boolean stale(long now) { return at != 0 && now - at > STALE; }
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
        /** 请那边换一块画布 */
        void anew() { if (!over) to.say(said = ANEW); }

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
        private final Shown out;
        private final Place at;
        /** 说过没有画面了，下一张画好了再说有 */
        private volatile boolean hid = true;

        Slot(Eyes.Pane p, final Place at, final Optics optics, float wider, Eyes.Back back) {
            super(p);
            this.optics = optics;
            this.at = at;
            at.open();
            out = new Shown(p, at.s, 0, 0, back) {
                private void on(final boolean v) { if (hid == v) { hid = !v; UI.post(() -> { if (!left) at.on(v); }); } }
                @Override boolean drawn(long ns) { on(true); return super.drawn(ns); }
                @Override void quiet() { optics.blank(this); on(false); }
                @Override boolean failed(String why) { quiet(); return true; }
                @Override void broke(String why) { UI.post(at::anew); super.broke(why); }
            };
            out.wider = wider;
            optics.add(p.cam, out);
        }

        @Override void move(Eyes.Pane to) { p = to; }
        @Override void check(long now) { if (!hid && out.stale(now)) { hid = true; at.on(false); } }
        @Override void close() { optics.wipe(out, 2, null); at.on(false); }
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
        private final Eyes.Back back;
        private final Presentation pres;
        private Shown out;
        private boolean closed;
        /** 整个窗口先藏着，见 check */
        private volatile boolean hid;
        private Runnable late = () -> { };

        Dash(App app, Eyes.Pane p, Optics optics, final Eyes.Back back) {
            super(p);
            this.optics = optics;
            this.back = back;
            Display d = ((DisplayManager) app.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(p.display);
            if (d == null) throw new IllegalStateException("仪表那块屏不在了");
            pres = Glass.on(app, d);
            Window w = pres.getWindow();
            w.takeSurface(this);
            w.addFlags(FLAGS);
            if (app.cockpit().prefs.bool("overlay", false)) w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            place();
            pres.setOnDismissListener(x -> { if (!closed) back.failed(this.p.where, "系统关掉了仪表上的小窗"); });
            Glass.show(pres);
            // 显示以后系统会把大小改回铺满
            place();
        }

        private void place() {
            WindowManager.LayoutParams l = pres.getWindow().getAttributes();
            l.setTitle("鸣野 转向");
            l.gravity = Gravity.TOP | Gravity.START;
            l.x = p.x;
            l.y = p.y;
            l.width = p.w;
            l.height = p.h;
            l.alpha = hid ? 0 : 1;
            pres.getWindow().setAttributes(l);
        }

        private void again() { if (!closed) place(); }

        @Override void move(Eyes.Pane to) { p = to; again(); }

        /** 平常画面停了，画的那个线程会擦掉。它自己卡住了就擦不了，这里让整个窗口看不见 */
        @Override void check(long now) { if (!hid && out != null && out.stale(now)) { hid = true; again(); } }

        @Override void close() {
            if (closed) return;
            closed = true;
            UI.removeCallbacks(late);
            final Runnable end = new Runnable() {
                private boolean done;
                @Override public void run() {
                    if (done) return;
                    done = true;
                    try { pres.dismiss(); } catch (RuntimeException e) { /* 那块屏已经没了 */ }
                }
            };
            if (out == null) { end.run(); return; }
            optics.wipe(out, 4, () -> UI.post(end));
            UI.postDelayed(end, 3000);
        }

        @Override public void surfaceCreated(SurfaceHolder s) { }

        /** 刚显示的时候系统会先铺满一下，随后才是要的大小。一直不对就先收掉，过一阵重新开 */
        @Override public void surfaceChanged(SurfaceHolder s, int format, final int w, final int h) {
            if (closed) return;
            UI.removeCallbacks(late);
            if (w != p.w || h != p.h) {
                UI.postDelayed(late = () -> back.failed(p.where, "仪表上的小窗大小不对，给的是 " + w + "×" + h), 1500);
                return;
            }
            stop();
            out = new Shown(p, s.getSurface(), 14, 2, back) {
                @Override boolean drawn(long ns) { if (hid) { hid = false; UI.post(Dash.this::again); } return super.drawn(ns); }
                @Override void quiet() { optics.blank(this); }
                @Override boolean failed(String why) { quiet(); return true; }
            };
            optics.add(p.cam, out);
        }

        private void stop() {
            if (out != null) optics.remove(out);
            out = null;
        }

        /** 系统随后就把画布收走。那边可能正画着，画不成就算了，不等它：它要是卡住了，界面线程也得跟着卡 */
        @Override public void surfaceDestroyed(SurfaceHolder s) {
            UI.removeCallbacks(late);
            stop();
        }

        @Override public void surfaceRedrawNeeded(SurfaceHolder s) { }
    }

    // ------------------------------------------------------------ 中控上的

    /** 系统按应用的设置决定一个窗口用不用显卡画，所以给它看一份改过的设置 */
    private static Context plain(Context c) {
        final ApplicationInfo a = new ApplicationInfo(c.getApplicationInfo());
        a.flags &= ~ApplicationInfo.FLAG_HARDWARE_ACCELERATED;
        return new ContextWrapper(c) { @Override public ApplicationInfo getApplicationInfo() { return a; } };
    }

    private static GradientDrawable box(int color, float round) {
        GradientDrawable b = new GradientDrawable();
        b.setColor(color);
        b.setCornerRadius(round);
        return b;
    }

    /**
     * 打转向弹出来的、一直开着的悬浮窗、和“谁正在看”的那一条。
     * 摄像头和那一条不用系统的硬件加速画：那样每一张都要界面线程等显卡，显卡一卡，整个应用跟着卡死。摄像头直接画到自己的一层上，
     * 圆角也是那边画的；窗口本身是透明的，只有字，字变了才重画。小仪表是网页，离不开硬件加速。
     */
    @SuppressLint({"ViewConstructor", "ClickableViewAccessibility"})
    static final class Float extends CamPane {
        private final WindowManager wm;
        private final WindowManager.LayoutParams l;
        private final FrameLayout root;
        private final Eyes.Back back;
        private final Optics optics;
        private final int[] room;
        private Shown out;
        /** 现在盖着字，下一张画好了才揭开 */
        private volatile boolean hid = true;
        private TextView note, cross;
        private WebView web;
        private boolean closed;
        private int remade;
        private long remadeAt;

        Float(App app, Cockpit c, Eyes.Pane p, Optics optics, Eyes.Back back) {
            super(p);
            this.optics = optics;
            this.back = back;
            room = app.platform().eyes().room();
            wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            final boolean words = p.what.equals(Eyes.TEXT), page = p.what.equals(Eyes.GAUGE);
            final float round = words ? p.h / 2f : p.h * .05f;
            l = new WindowManager.LayoutParams(p.w, p.h, p.x, p.y, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | (page ? WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED : 0) | (words ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0), PixelFormat.TRANSLUCENT);
            l.gravity = Gravity.TOP | Gravity.START;
            l.setTitle("鸣野 小窗");
            root = new FrameLayout(page ? app : plain(app));
            if (words) {
                root.setBackground(box(0xE6B3261E, round));
                root.addView(text(p.title, p.h * .46f, 0xFFFFFFFF), new FrameLayout.LayoutParams(-1, -1));
            } else {
                if (page) {
                    root.setBackground(box(0xF20C0F12, round));
                    root.setClipToOutline(true);
                    root.setOutlineProvider(new ViewOutlineProvider() {
                        @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), round); }
                    });
                    gauge(app, c);
                } else camera(round);
                buttons();
            }
            try { wm.addView(root, l); } catch (RuntimeException e) {
                // 悬浮窗的权限刚被收走之类：窗口没开成，网页不能留着
                closed = true;
                if (web != null) web.destroy();
                throw e;
            }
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

        private void camera(final float round) {
            SurfaceView v = new SurfaceView(root.getContext());
            v.getHolder().setFormat(PixelFormat.TRANSLUCENT);
            v.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override public void surfaceCreated(SurfaceHolder s) { }
                @Override public void surfaceChanged(SurfaceHolder s, int format, int w, int h) {
                    stop();
                    if (closed) return;
                    // 画布换过，上面又是空的了
                    if (!hid) cover("正在打开…");
                    out = new Shown(p, s.getSurface(), round, 0, back) {
                        @Override boolean drawn(long ns) { if (hid) { hid = false; tell(""); } return super.drawn(ns); }
                        @Override void quiet() { cover("画面停了"); }
                        @Override boolean failed(String why) { cover(why); return true; }
                    };
                    optics.add(p.cam, out);
                }
                @Override public void surfaceDestroyed(SurfaceHolder s) { stop(); }
            });
            root.addView(v, new FrameLayout.LayoutParams(-1, -1));
            note = text("正在打开…", p.h * .06f, 0xFFE9EEF2);
            note.setSingleLine(false);
            note.setBackground(box(0xFF0C0F12, round));
            root.addView(note, new FrameLayout.LayoutParams(-1, -1));
            TextView name = text(p.title, p.h * .062f, 0xFFFFFFFF);
            name.setBackground(box(0x99000000, p.h * .02f));
            FrameLayout.LayoutParams q = new FrameLayout.LayoutParams(-2, Math.round(p.h * .1f), Gravity.TOP | Gravity.START);
            q.leftMargin = q.topMargin = Math.round(p.h * .03f);
            root.addView(name, q);
        }

        private void stop() {
            if (out != null) optics.remove(out);
            out = null;
        }

        /** 停住的画面会骗人，盖成黑的再写原因。先排上字再记下盖着了：反过来的话，正好画好一张就会揭早了，字一直盖着。任何线程 */
        private void cover(String s) {
            tell(s);
            hid = true;
        }

        private void tell(final String s) {
            UI.post(() -> {
                if (note == null) return;
                note.setText(s);
                note.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
            });
        }

        @Override void told(String text) { if (!text.isEmpty()) cover(text); }

        @Override void check(long now) { if (!hid && out != null && out.stale(now)) cover("画面停了"); }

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
                cross.setBackground(box(0xCC000000, s / 2f));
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
                            put();
                            return true;
                        case MotionEvent.ACTION_UP:
                            if (drag) back.moved(p.where, l.x, l.y);
                            else if (!stays) back.closed(p.where);
                            else {
                                cross.setVisibility(cross.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                                UI.removeCallbacks(hide);
                                UI.postDelayed(hide, 4000);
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
            l.x = to.x;
            l.y = to.y;
            put();
        }

        /** 系统可能刚把窗口收掉（收回了悬浮窗权限），那就不用挪了 */
        private void put() {
            try { if (!closed) wm.updateViewLayout(root, l); } catch (IllegalArgumentException e) { /* 窗口没了 */ }
        }

        @Override void close() {
            if (closed) return;
            closed = true;
            UI.removeCallbacks(hide);
            stop();
            try { wm.removeView(root); } catch (IllegalArgumentException e) { /* 系统已经收掉 */ }
            if (web != null) { root.removeAllViews(); web.destroy(); web = null; }
        }
    }
}
