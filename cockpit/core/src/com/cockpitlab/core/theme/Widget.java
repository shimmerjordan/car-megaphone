package com.cockpitlab.core.theme;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.Sig;

import java.util.Map;

/** 主题里的一个控件。坐标都是该屏幕的设计坐标。 */
public final class Widget {
    public static final String[] TYPES = {
            "speed", "gauge", "value", "bar", "gear", "nav", "limit", "media",
            "clock", "tilt", "compass", "text", "panel", "line", "image"};
    public static final String[] NAMES = {
            "车速", "圆表", "数值", "条形", "挡位", "导航", "限速", "音乐",
            "时钟", "姿态", "罗盘", "文字", "底板", "线条", "图片"};

    public String type;
    public float x, y, w, h;
    public Sig sig;
    public int color = 0xFFF2EFE8;
    public int accent = 0xFFFF8B2B;
    public String text = "";
    public double min, max = 100;
    /** 圆表的大刻度间隔 */
    public double step = 20;
    public int align = 0;
    /** 是否显示单位或说明文字 */
    public boolean unit = true;

    public Widget(String type, float x, float y, float w, float h) {
        this.type = type;
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
    }

    public Widget sig(Sig s) { sig = s; return this; }
    public Widget color(int c) { color = c; return this; }
    public Widget accent(int c) { accent = c; return this; }
    public Widget text(String t) { text = t; return this; }
    public Widget range(double lo, double hi, double st) { min = lo; max = hi; step = st; return this; }
    public Widget align(int a) { align = a; return this; }
    public Widget unit(boolean on) { unit = on; return this; }

    public static String nameOf(String type) {
        for (int i = 0; i < TYPES.length; i++) if (TYPES[i].equals(type)) return NAMES[i];
        return type;
    }

    static boolean known(String type) {
        for (String t : TYPES) if (t.equals(type)) return true;
        return false;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = Json.map("type", type, "x", x, "y", y, "w", w, "h", h);
        if (sig != null) m.put("sig", sig.key);
        m.put("color", hex(color));
        m.put("accent", hex(accent));
        if (!text.isEmpty()) m.put("text", text);
        if (type.equals("gauge") || type.equals("bar")) {
            m.put("min", min);
            m.put("max", max);
            m.put("step", step);
        }
        if (align != 0) m.put("align", align == 1 ? "center" : "right");
        if (!unit) m.put("unit", false);
        return m;
    }

    static Widget from(Map<String, Object> m, int layoutW, int layoutH) {
        String t = Json.str(m, "type", "");
        if (!known(t)) return null;
        Widget k = new Widget(t,
                lim(Json.num(m, "x", 0), -layoutW, layoutW * 2), lim(Json.num(m, "y", 0), -layoutH, layoutH * 2),
                lim(Json.num(m, "w", 200), 2, layoutW * 2), lim(Json.num(m, "h", 100), 2, layoutH * 2));
        k.sig = Sig.of(Json.str(m, "sig", null));
        k.color = color(Json.str(m, "color", null), k.color);
        k.accent = color(Json.str(m, "accent", null), k.accent);
        String s = Json.str(m, "text", "");
        k.text = s.length() > 80 ? s.substring(0, 80) : s;
        k.min = Json.num(m, "min", 0);
        k.max = Json.num(m, "max", 100);
        if (!(k.max > k.min)) { k.min = 0; k.max = 100; }
        k.step = Json.num(m, "step", 20);
        // 刻度太密会把一帧拖得很慢，这里直接限制
        if (!(k.step > 0) || (k.max - k.min) / k.step > 40) k.step = (k.max - k.min) / 10;
        String a = Json.str(m, "align", "left");
        k.align = "center".equals(a) ? 1 : "right".equals(a) ? 2 : 0;
        k.unit = Json.bool(m, "unit", true);
        return k;
    }

    Widget copy() {
        Widget k = new Widget(type, x, y, w, h);
        k.sig = sig;
        k.color = color;
        k.accent = accent;
        k.text = text;
        k.min = min;
        k.max = max;
        k.step = step;
        k.align = align;
        k.unit = unit;
        return k;
    }

    private static float lim(double v, double lo, double hi) {
        if (Double.isNaN(v)) return (float) lo;
        return (float) Math.max(lo, Math.min(hi, v));
    }

    public static String hex(int c) {
        return (c >>> 24) == 0xFF ? String.format("#%06X", c & 0xFFFFFF) : String.format("#%08X", c);
    }

    public static int color(String s, int def) {
        if (s == null || !s.startsWith("#")) return def;
        try {
            long v = Long.parseLong(s.substring(1), 16);
            if (s.length() == 7) return (int) (v | 0xFF000000L);
            if (s.length() == 9) return (int) v;
        } catch (NumberFormatException e) { return def; }
        return def;
    }
}
