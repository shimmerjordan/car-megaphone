package com.cockpitlab.core.gfx;

import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.sig.SignalStore;
import com.cockpitlab.core.theme.Theme;
import com.cockpitlab.core.theme.Widget;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 把一张布局画出来。每块屏各用一个实例，指针的平滑过渡记在实例里。 */
public final class Painter {
    public static final class Env {
        public boolean demo;
        public boolean transparent;
        public String clock = "--:--";
        public String date = "";
        /** 实际能用的区域，占整块屏的比例：左、上、右、下。在“安全区”里校准 */
        public float[] safe = {0, 0, 1, 1};
        /** 主题设计时假定的区域。两者不同就把内容整体缩放过去 */
        public float[] base = {0, 0, 1, 1};
        public boolean showSafe;
        /** 画在别的界面里面（预览、编辑），只能涂自己那一块 */
        public boolean nested;
        /** 编辑时没有数据也要能看见控件 */
        public boolean editing;
    }

    private static final int TRACK = 0x2EFFFFFF;
    private static final int LOW = 0xFFFF5D52;
    private static final String NONE = "--";

    private final Map<Widget, double[]> anim = new IdentityHashMap<Widget, double[]>();
    private boolean moving;

    /** 上一帧画完后指针还在动，就需要尽快画下一帧 */
    public boolean moving() { return moving; }

    public void forget() { anim.clear(); }

    public void draw(Gfx g, Theme.Layout l, SignalStore s, long now, Env e) {
        moving = false;
        float sx = e.safe[0] * l.w, sy = e.safe[1] * l.h;
        float sw = (e.safe[2] - e.safe[0]) * l.w, sh = (e.safe[3] - e.safe[1]) * l.h;
        // 安全区以外一律透明：底色要是铺满整屏，会把原车指示灯整个盖住
        if (e.nested) g.rect(0, 0, l.w, l.h, 0, 0xFF000000);
        else g.clear(0);
        if (e.nested || !e.transparent) g.rect(sx, sy, sw, sh, 0, l.bg | 0xFF000000);
        float bw = (e.base[2] - e.base[0]) * l.w, bh = (e.base[3] - e.base[1]) * l.h;
        g.save();
        // 主题画到安全区外面的部分直接裁掉，保证原车指示灯那几块永远露着
        g.clip(sx, sy, sw, sh);
        g.save();
        float k = Math.min(sw / bw, sh / bh);
        g.translate(sx + (sw - bw * k) / 2, sy + (sh - bh * k) / 2);
        g.scale(k);
        g.translate(-e.base[0] * l.w, -e.base[1] * l.h);
        for (int i = 0; i < l.items.size(); i++) {
            g.save();
            try { item(g, l.items.get(i), s, now, e); } finally { g.restore(); }
        }
        g.restore();
        if (e.demo) demoTag(g, l, sx, sy);
        g.restore();
        if (e.showSafe) g.frame(sx, sy, sw, sh, 0, Math.max(2, l.h / 240f), 0xFFFF8B2B);
    }

    /** 放左上角：内置主题的这个角都是空的，不会压住内容 */
    private static void demoTag(Gfx g, Theme.Layout l, float sx, float sy) {
        float k = l.h / 720f < 0.5f ? 0.62f : Math.min(1.2f, l.h / 720f);
        float tw = g.textW("演示数据", 26 * k, Gfx.BOLD) + 28 * k;
        float x = sx + 4 * k;
        g.rect(x, sy + 2, tw, 40 * k, 6 * k, 0xFFFF8B2B);
        g.text("演示数据", x + tw / 2, sy + 2 + 29 * k, 26 * k, Gfx.BOLD, Gfx.CENTER, 0xFF1A1206);
    }

    private double smooth(Widget w, double target, long now) {
        if (Double.isNaN(target)) { anim.remove(w); return Double.NaN; }
        double[] a = anim.get(w);
        if (a == null) { anim.put(w, new double[]{target, now}); return target; }
        double dt = Math.max(0, Math.min(250, now - a[1]));
        a[1] = now;
        a[0] += (target - a[0]) * (1 - Math.exp(-dt / 130.0));
        if (Math.abs(target - a[0]) < Math.max(0.02, (w.max - w.min) * 0.0008)) a[0] = target;
        else moving = true;
        return a[0];
    }

    private void item(Gfx g, Widget w, SignalStore s, long now, Env e) {
        String t = w.type;
        if (t.equals("speed")) speed(g, w, s, now);
        else if (t.equals("gauge")) gauge(g, w, s, now);
        else if (t.equals("value")) value(g, w, s, now);
        else if (t.equals("bar")) bar(g, w, s, now);
        else if (t.equals("gear")) gear(g, w, s, now);
        else if (t.equals("nav")) nav(g, w, s, now, e);
        else if (t.equals("limit")) limit(g, w, s, now, e);
        else if (t.equals("media")) media(g, w, s, now, e);
        else if (t.equals("clock")) clock(g, w, e);
        else if (t.equals("tilt")) tilt(g, w, s, now);
        else if (t.equals("compass")) compass(g, w, s, now);
        else if (t.equals("text")) label(g, w, w.text.isEmpty() ? "文字" : w.text);
        else if (t.equals("panel")) g.rect(w.x, w.y, w.w, w.h, Math.min(w.w, w.h) * 0.08f, w.color);
        else if (t.equals("line")) g.rect(w.x, w.y, w.w, w.h, 0, w.color);
        else if (t.equals("image")) image(g, w, e);
    }

    // ------------------------------------------------------------ 工具

    public static int alpha(int c, float a) {
        return (Math.round((c >>> 24) * a) << 24) | (c & 0xFFFFFF);
    }

    private static float ax(Widget w) { return w.align == 1 ? w.x + w.w / 2 : w.align == 2 ? w.x + w.w : w.x; }

    static String fmt(Sig s, double v) {
        if (Double.isNaN(v)) return NONE;
        if (s != null && s.decimals > 0) return String.format("%." + s.decimals + "f", v);
        return String.valueOf(Math.round(v));
    }

    /** 让文字不超过给定宽度，放不下就加省略号 */
    public static String fit(Gfx g, String s, float size, int face, float max) {
        if (s == null) return "";
        if (g.textW(s, size, face) <= max) return s;
        int n = s.length();
        while (n > 1 && g.textW(s.substring(0, n) + "…", size, face) > max) n--;
        return s.substring(0, n) + "…";
    }

    /** 折行：不切断英文单词和数字，标点不放在行首 */
    public static List<String> wrap(Gfx g, String s, float size, float max) {
        List<String> a = new ArrayList<String>();
        for (String line : s.split("\n", -1)) {
            int n = line.length(), b = 0;
            if (n == 0) a.add("");
            while (b < n) {
                int e = b + 1;
                while (e < n && g.textW(line.substring(b, e + 1), size, Gfx.REGULAR) <= max) e++;
                int k = e;
                while (k < n && k > b && !cut(line, k)) k--;
                // 一整行都没有能断开的地方，只好硬切
                if (k > b) e = k;
                a.add(line.substring(b, e).trim());
                b = e;
                while (b < n && line.charAt(b) == ' ') b++;
            }
        }
        return a;
    }

    /** 第 i 个字前面能不能断开 */
    private static boolean cut(String s, int i) {
        if (i < 1) return false;
        char p = s.charAt(i - 1), n = s.charAt(i);
        if ("，。、；：！？）”》…".indexOf(n) >= 0 || "（“《".indexOf(p) >= 0) return false;
        return !(p > ' ' && p < 0x2000 && n > ' ' && n < 0x2000);
    }

    /** 给定宽高，求能放下 sample 的最大字号 */
    private static float sizeFor(Gfx g, String sample, int face, float w, float h) {
        float unitW = g.textW(sample, 100, face) / 100f;
        return Math.min(h, unitW <= 0 ? h : w / unitW);
    }

    private static void label(Gfx g, Widget w, String s) {
        float size = w.h * 0.72f;
        g.text(fit(g, s, size, Gfx.BOLD, w.w), ax(w), w.y + w.h * 0.76f, size, Gfx.BOLD, w.align, w.color);
    }

    // ------------------------------------------------------------ 控件

    private void speed(Gfx g, Widget w, SignalStore s, long now) {
        double v = s.num(Sig.SPEED, now);
        String t = Double.isNaN(v) ? NONE : String.valueOf(Math.round(v));
        float unitH = w.unit ? w.h * 0.17f : 0;
        boolean below = w.align == 1;
        float room = below || !w.unit ? w.w : w.w - g.textW("km/h", unitH, Gfx.REGULAR) - unitH * 0.5f;
        float size = sizeFor(g, "188", Gfx.DIGIT, room, (below ? w.h - unitH * 1.3f : w.h) * 1.32f);
        float base = w.y + size * 0.74f;
        g.text(t, ax(w), base, size, Gfx.DIGIT, w.align, w.color);
        if (!w.unit) return;
        int dim = alpha(w.color, 0.62f);
        String u = Double.isNaN(v) ? "无车速" : "km/h";
        if (below) g.text(u, ax(w), base + unitH * 1.3f, unitH, Gfx.REGULAR, 1, dim);
        else if (w.align == 0) g.text(u, w.x + g.textW(t, size, Gfx.DIGIT) + unitH * 0.5f, base, unitH, Gfx.REGULAR, 0, dim);
        else g.text(u, w.x, base, unitH, Gfx.REGULAR, 0, dim);
    }

    private void gauge(Gfx g, Widget w, SignalStore s, long now) {
        Sig sig = w.sig == null ? Sig.SPEED : w.sig;
        double v = s.num(sig, now);
        double shown = smooth(w, v, now);
        float r = Math.min(w.w, w.h) / 2, cx = w.x + w.w / 2, cy = w.y + w.h / 2;
        float start = 135, sweep = 270;
        double span = w.max - w.min;

        g.arc(cx, cy, r * 0.955f, start, sweep, r * 0.028f, TRACK, false);
        int majors = (int) Math.floor(span / w.step + 1e-6);
        for (int i = 0; i <= majors * 5; i++) {
            boolean big = i % 5 == 0;
            double a = Math.toRadians(start + sweep * (i * w.step / 5) / span);
            float c = (float) Math.cos(a), n = (float) Math.sin(a);
            float in = big ? 0.83f : 0.885f;
            g.line(cx + c * r * in, cy + n * r * in, cx + c * r * 0.925f, cy + n * r * 0.925f,
                    r * (big ? 0.016f : 0.008f), alpha(w.color, big ? 0.9f : 0.42f), false);
            if (big && (majors <= 12 || i % 10 == 0)) {
                float ts = r * 0.088f;
                g.text(String.valueOf(Math.round(w.min + i / 5 * w.step)), cx + c * r * 0.725f,
                        cy + n * r * 0.725f + ts * 0.36f, ts, Gfx.DIGIT, 1, alpha(w.color, 0.72f));
            }
        }
        if (!Double.isNaN(shown)) {
            double f = Math.max(0, Math.min(1, (shown - w.min) / span));
            double z = w.min < 0 ? Math.max(0, Math.min(1, -w.min / span)) : 0;
            float from = (float) (start + sweep * Math.min(f, z)), len = (float) (sweep * Math.abs(f - z));
            if (len > 0.2f) g.arc(cx, cy, r * 0.955f, from, len, r * 0.055f, w.accent, false);
            double a = Math.toRadians(start + sweep * f);
            float c = (float) Math.cos(a), n = (float) Math.sin(a);
            g.line(cx + c * r * 0.80f, cy + n * r * 0.80f, cx + c * r * 0.985f, cy + n * r * 0.985f,
                    r * 0.026f, w.accent, true);
        }
        float ds = r * 0.50f;
        g.text(fmt(sig, v), cx, cy + ds * 0.33f, ds, Gfx.DIGIT, 1, w.color);
        g.text(sig.unit, cx, cy + r * 0.36f, r * 0.115f, Gfx.REGULAR, 1, alpha(w.color, 0.62f));
        g.text(w.text.isEmpty() ? sig.label : w.text, cx, cy + r * 0.80f, r * 0.115f, Gfx.BOLD, 1, alpha(w.color, 0.85f));
    }

    private void value(Gfx g, Widget w, SignalStore s, long now) {
        Sig sig = w.sig == null ? Sig.SPEED : w.sig;
        float ls = w.h * 0.21f, vs = w.h * 0.62f;
        String name = w.text.isEmpty() ? sig.label : w.text;
        g.text(name, ax(w), w.y + ls, ls, Gfx.REGULAR, w.align, w.accent);
        String v = sig.textual() ? s.text(sig, now) : fmt(sig, s.num(sig, now));
        if (v == null) v = NONE;
        int face = sig.textual() ? Gfx.BOLD : Gfx.DIGIT;
        String u = w.unit && !v.equals(NONE) ? sig.unit : "";
        float us = w.h * 0.22f, uw = u.isEmpty() ? 0 : g.textW(u, us, Gfx.REGULAR) + us * 0.35f;
        v = fit(g, v, vs, face, w.w - uw);
        float vw = g.textW(v, vs, face), left = w.align == 0 ? w.x : w.align == 1 ? w.x + (w.w - vw - uw) / 2 : w.x + w.w - vw - uw;
        float base = w.y + w.h * 0.90f;
        g.text(v, left, base, vs, face, 0, w.color);
        if (!u.isEmpty()) g.text(u, left + vw + us * 0.35f, base, us, Gfx.REGULAR, 0, alpha(w.color, 0.62f));
    }

    private void bar(Gfx g, Widget w, SignalStore s, long now) {
        Sig sig = w.sig == null ? Sig.SOC : w.sig;
        double v = s.num(sig, now);
        double shown = smooth(w, v, now);
        float bh = w.unit ? w.h * 0.30f : w.h * 0.5f, by = w.y + w.h - bh;
        double f = Double.isNaN(shown) ? 0 : Math.max(0, Math.min(1, (shown - w.min) / (w.max - w.min)));
        boolean low = (sig == Sig.SOC || sig == Sig.FUEL) && !Double.isNaN(v) && v < 12;
        int n = Math.max(8, Math.min(48, Math.round(w.w / (bh * 0.72f + 4))));
        float gap = Math.max(2, w.w / n * 0.16f), cw = (w.w - gap * (n - 1)) / n;
        double lit = f * n;
        for (int i = 0; i < n; i++) {
            float bx = w.x + i * (cw + gap);
            g.rect(bx, by, cw, bh, 0, TRACK);
            double part = Math.max(0, Math.min(1, lit - i));
            if (part > 0) g.rect(bx, by, (float) (cw * part), bh, 0, low ? LOW : w.accent);
        }
        if (!w.unit) return;
        float ts = w.h * 0.46f, base = w.y + w.h * 0.50f;
        String num = fmt(sig, v);
        float us = ts * 0.62f, uw = g.textW(sig.unit, us, Gfx.REGULAR);
        g.text(w.text.isEmpty() ? sig.label : w.text, w.x, base, ts * 0.72f, Gfx.REGULAR, 0, alpha(w.color, 0.68f));
        g.text(sig.unit, w.x + w.w, base, us, Gfx.REGULAR, 2, alpha(w.color, 0.62f));
        g.text(num, w.x + w.w - uw - us * 0.35f, base, ts, Gfx.DIGIT, 2, low ? LOW : w.color);
    }

    private void gear(Gfx g, Widget w, SignalStore s, long now) {
        String cur = s.text(Sig.GEAR, now);
        String[] all = {"P", "R", "N", "D"};
        float cell = w.w / 4;
        for (int i = 0; i < 4; i++) {
            boolean on = cur != null && (cur.startsWith(all[i]) || (i == 3 && cur.startsWith("M")));
            float cx = w.x + cell * (i + 0.5f), size = w.h * (on ? 0.92f : 0.62f);
            g.text(on ? cur : all[i], cx, w.y + w.h * 0.5f + size * 0.36f, size, Gfx.DIGIT, 1,
                    on ? w.accent : alpha(w.color, 0.30f));
        }
    }

    private void nav(Gfx g, Widget w, SignalStore s, long now, Env e) {
        double icon = s.num(Sig.NAV_ICON, now), dist = s.num(Sig.NAV_DIST, now);
        String road = s.text(Sig.NAV_ROAD, now);
        if (Double.isNaN(icon) || icon == 0) {
            if (e.editing) ghost(g, w, "导航（没有路线时不显示）");
            return;
        }
        boolean narrow = w.w < w.h * 1.7f;
        float a = narrow ? w.h * 0.56f : w.h * 0.86f;
        Arrow.draw(g, (int) icon, w.x + a / 2, w.y + a / 2 + (narrow ? 0 : w.h * 0.07f), a, w.accent);
        String[] d = distance(dist);
        if (narrow) {
            float ts = w.h * 0.30f, us = ts * 0.55f;
            float dw = g.textW(d[0], ts, Gfx.DIGIT);
            g.text(d[0], w.x, w.y + w.h * 0.93f, ts, Gfx.DIGIT, 0, w.color);
            g.text(d[1], w.x + dw + us * 0.3f, w.y + w.h * 0.93f, us, Gfx.REGULAR, 0, alpha(w.color, 0.7f));
            return;
        }
        float tx = w.x + a + w.h * 0.16f, tw = w.w - a - w.h * 0.16f, ts = w.h * 0.46f, us = ts * 0.5f;
        float dw = g.textW(d[0], ts, Gfx.DIGIT);
        g.text(d[0], tx, w.y + w.h * 0.46f, ts, Gfx.DIGIT, 0, w.color);
        g.text(d[1], tx + dw + us * 0.3f, w.y + w.h * 0.46f, us, Gfx.REGULAR, 0, alpha(w.color, 0.7f));
        float rs = w.h * 0.235f;
        g.text(fit(g, road == null ? "" : road, rs, Gfx.BOLD, tw), tx, w.y + w.h * 0.86f, rs, Gfx.BOLD, 0, w.color);
    }

    public static String[] distance(double m) {
        if (Double.isNaN(m)) return new String[]{NONE, ""};
        if (m < 1000) return new String[]{String.valueOf(Math.round(m)), "米"};
        return new String[]{m < 100000 ? String.format("%.1f", m / 1000) : String.valueOf(Math.round(m / 1000)), "公里"};
    }

    private void limit(Gfx g, Widget w, SignalStore s, long now, Env e) {
        double v = s.num(Sig.LIMIT, now);
        if (Double.isNaN(v) || v <= 0) {
            if (e.editing) ghost(g, w, "限速");
            return;
        }
        float r = Math.min(w.w, w.h) / 2, cx = w.x + w.w / 2, cy = w.y + w.h / 2;
        double sp = s.num(Sig.SPEED, now);
        boolean over = !Double.isNaN(sp) && sp > v + 3;
        g.circle(cx, cy, r, over ? 0xFFE5322B : 0xFFF4F1EA);
        g.arc(cx, cy, r * 0.88f, 0, 360, r * 0.22f, 0xFFE5322B, false);
        String t = String.valueOf(Math.round(v));
        float ts = r * (t.length() > 2 ? 0.74f : 0.94f);
        g.text(t, cx, cy + ts * 0.36f, ts, Gfx.DIGIT, 1, over ? 0xFFFFFFFF : 0xFF14110D);
    }

    private void media(Gfx g, Widget w, SignalStore s, long now, Env e) {
        String t = s.text(Sig.TITLE, now), a = s.text(Sig.ARTIST, now);
        if (t == null || t.isEmpty()) {
            if (e.editing) ghost(g, w, "音乐（没有播放时不显示）");
            return;
        }
        float bw = Math.max(3, w.h * 0.045f);
        g.rect(w.x, w.y + w.h * 0.12f, bw, w.h * 0.76f, 0, w.accent);
        float x = w.x + bw + w.h * 0.18f, room = w.w - (x - w.x);
        float ts = w.h * 0.34f, as = w.h * 0.25f;
        g.text(fit(g, t, ts, Gfx.BOLD, room), x, w.y + w.h * 0.45f, ts, Gfx.BOLD, 0, w.color);
        g.text(fit(g, a == null ? "" : a, as, Gfx.REGULAR, room), x, w.y + w.h * 0.82f, as, Gfx.REGULAR, 0, alpha(w.color, 0.65f));
    }

    private void clock(Gfx g, Widget w, Env e) {
        float size = sizeFor(g, "88:88", Gfx.DIGIT, w.w, w.h * 1.15f);
        g.text(e.clock, ax(w), w.y + w.h * 0.5f + size * 0.36f, size, Gfx.DIGIT, w.align, w.color);
    }

    private void image(Gfx g, Widget w, Env e) {
        if (w.text.isEmpty() || !g.image(w.text, w.x, w.y, w.w, w.h, 1f)) {
            if (e.editing) ghost(g, w, w.text.isEmpty() ? "还没选图片" : "找不到 " + w.text);
        }
    }

    private static void ghost(Gfx g, Widget w, String t) {
        g.frame(w.x, w.y, w.w, w.h, 0, 2, 0x60FFFFFF);
        float size = Math.min(w.h * 0.3f, Math.max(14, w.w * 0.07f));
        g.text(fit(g, t, size, Gfx.REGULAR, w.w - 12), w.x + w.w / 2, w.y + w.h / 2 + size * 0.36f, size, Gfx.REGULAR, 1, 0x90FFFFFF);
    }

    // ------------------------------------------------------------ 越野

    /** 方正硬派车的侧影和尾影，坐标以车身中心为原点、车长或车宽为 1 */
    private static final float[] SIDE = {-.50f, .13f, -.50f, -.02f, -.47f, -.06f, -.29f, -.08f, -.20f, -.25f, .40f, -.25f,
            .46f, -.05f, .47f, .13f};
    private static final float[] REAR = {-.50f, .20f, -.50f, -.08f, -.45f, -.12f, -.38f, -.42f, .38f, -.42f, .45f, -.12f,
            .50f, -.08f, .50f, .20f};

    private void tilt(Gfx g, Widget w, SignalStore s, long now) {
        boolean onlyP = w.text.equals("pitch"), onlyR = w.text.equals("roll");
        double p = s.num(Sig.PITCH, now), r = s.num(Sig.ROLL, now);
        if (onlyP || onlyR) { dial(g, w, w.x, w.w, onlyP, onlyP ? p : r); return; }
        dial(g, w, w.x, w.w / 2, true, p);
        dial(g, w, w.x + w.w / 2, w.w / 2, false, r);
    }

    private void dial(Gfx g, Widget w, float x, float dw, boolean side, double deg) {
        float r = Math.min(dw * 0.46f, w.h * 0.62f), cx = x + dw / 2, cy = w.y + r + w.h * 0.02f;
        boolean ok = !Double.isNaN(deg);
        boolean warn = ok && Math.abs(deg) >= (side ? 30 : 25);
        int hot = warn ? LOW : w.accent;
        // 左右两段弧刻度，每 5 度一格，中间是水平线
        for (int k = -9; k <= 9; k++) {
            boolean big = k % 3 == 0;
            for (int m = 0; m < 2; m++) {
                double a = Math.toRadians((m == 0 ? 180 : 0) + (m == 0 ? k * 5 : k * 5));
                float c = (float) Math.cos(a), n = (float) Math.sin(a);
                g.line(cx + c * r * (big ? 0.88f : 0.93f), cy + n * r * (big ? 0.88f : 0.93f), cx + c * r, cy + n * r,
                        r * (k == 0 ? 0.022f : 0.012f), alpha(w.color, big ? 0.85f : 0.4f), false);
            }
        }
        float ang = ok ? (float) Math.max(-60, Math.min(60, deg)) : 0;
        g.save();
        // 侧影车头朝左：抬头（正）时整体顺时针转
        g.rotate(ang, cx, cy);
        g.line(cx - r * 0.99f, cy, cx - r * 0.80f, cy, r * 0.03f, hot, false);
        g.line(cx + r * 0.80f, cy, cx + r * 0.99f, cy, r * 0.03f, hot, false);
        float k = side ? r * 1.36f : r * 0.86f;
        int body = ok ? w.color : alpha(w.color, 0.35f);
        float[] src = side ? SIDE : REAR, q = new float[src.length];
        for (int i = 0; i < q.length; i += 2) { q[i] = cx + src[i] * k; q[i + 1] = cy + src[i + 1] * k; }
        g.poly(q, body);
        if (side) {
            for (int i = 0; i < 2; i++) {
                float wx = cx + (i == 0 ? -.31f : .30f) * k, wy = cy + .13f * k;
                g.circle(wx, wy, k * .115f, 0xFF0B0D0F);
                g.circle(wx, wy, k * .092f, body);
                g.circle(wx, wy, k * .042f, 0xFF0B0D0F);
            }
            g.poly(new float[]{cx - .17f * k, cy - .21f * k, cx + .07f * k, cy - .21f * k, cx + .07f * k, cy - .09f * k,
                    cx - .235f * k, cy - .09f * k}, 0xFF0B0D0F);
            g.rect(cx + .10f * k, cy - .21f * k, .27f * k, .12f * k, 0, 0xFF0B0D0F);
        } else {
            g.rect(cx - .43f * k, cy + .17f * k, .17f * k, .24f * k, .02f * k, body);
            g.rect(cx + .26f * k, cy + .17f * k, .17f * k, .24f * k, .02f * k, body);
            g.poly(new float[]{cx - .32f * k, cy - .36f * k, cx + .32f * k, cy - .36f * k, cx + .37f * k, cy - .13f * k,
                    cx - .37f * k, cy - .13f * k}, 0xFF0B0D0F);
            g.circle(cx, cy + .06f * k, .13f * k, 0xFF0B0D0F);
            g.circle(cx, cy + .06f * k, .10f * k, body);
        }
        g.restore();
        float ts = w.h * 0.17f, base = w.y + w.h * 0.97f;
        String t = ok ? Math.round(Math.abs(deg)) + "°" : NONE;
        String name = side ? (ok && deg > 0.5 ? "抬头" : ok && deg < -0.5 ? "低头" : "俯仰")
                : (ok && deg > 0.5 ? "右倾" : ok && deg < -0.5 ? "左倾" : "侧倾");
        g.text(name, cx - ts * 0.35f, base, ts * 0.52f, Gfx.REGULAR, 2, alpha(w.color, 0.68f));
        g.text(t, cx, base, ts, Gfx.DIGIT, 0, warn ? LOW : w.color);
    }

    private void compass(Gfx g, Widget w, SignalStore s, long now) {
        double hd = s.num(Sig.HEADING, now);
        float cx = w.x + w.w / 2;
        String[] names = {"北", "东北", "东", "东南", "南", "西南", "西", "西北"};
        if (Double.isNaN(hd)) {
            g.text("没有航向", cx, w.y + w.h * 0.6f, w.h * 0.24f, Gfx.REGULAR, 1, alpha(w.color, 0.5f));
            return;
        }
        g.save();
        g.clip(w.x, w.y, w.w, w.h);
        float ppd = w.w / 120f;
        int first = (int) Math.ceil((hd - 62) / 5) * 5;
        for (int d = first; d <= hd + 62; d += 5) {
            float x = (float) (cx + (d - hd) * ppd);
            int n = ((d % 360) + 360) % 360;
            boolean card = n % 45 == 0, big = n % 15 == 0;
            float edge = Math.max(0, 1 - Math.abs(x - cx) / (w.w / 2)), fade = Math.min(1, edge * 2.6f);
            g.line(x, w.y + w.h * 0.62f, x, w.y + w.h * (card ? 0.92f : big ? 0.84f : 0.76f), card ? 4 : 2,
                    alpha(w.color, (big ? 0.9f : 0.4f) * fade), false);
            if (card) {
                boolean main = n % 90 == 0;
                g.text(names[n / 45], x, w.y + w.h * 0.52f, w.h * (main ? 0.30f : 0.20f), Gfx.BOLD, 1,
                        alpha(n == 0 ? w.accent : w.color, fade * (main ? 1 : 0.7f)));
            }
        }
        g.restore();
        float k = w.h * 0.10f;
        g.poly(new float[]{cx - k, w.y + w.h, cx + k, w.y + w.h, cx, w.y + w.h - k * 1.5f}, w.accent);
        float ts = w.h * 0.20f;
        g.text(Math.round(hd) % 360 + "°", cx, w.y + ts * 0.80f, ts, Gfx.DIGIT, 1, w.color);
    }
}
