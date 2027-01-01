package com.cockpitlab.core.theme;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自绘画面的排法：一张清单，写着放哪些组件、各在哪里、谁盖着谁，后面的盖住前面的。
 * 这里只管格式合不合规矩。组件叫什么、长什么样由网页决定，网页不认识的组件不画。
 *
 * {name 名字, base 从哪个模板来, bg 底下是什么, skin 样式, c 主色, items: [{k 组件, x, y, w, h, a 不透明度 0–100, f 边缘淡化 0–50,
 *  fs 淡化哪几边, hide 不显示, lock 锁住位置, p: {组件自己的选项}}]}
 */
public final class Layout {
    public static final int MAX = 24, SAVED = 24;
    /** 底下是什么：none 透明，露出原厂画面；theme 整套主题；scene 只要主题的背景；black 黑底 */
    private static final String[] BG = {"none", "theme", "scene", "black"};
    /** 淡化哪几边：四边、左右、上下 */
    private static final String[] SIDES = {"", "lr", "tb"};

    private Layout() { }

    public static int width(boolean hud) { return hud ? 480 : 1920; }
    public static int height(boolean hud) { return hud ? 240 : 720; }

    /** 整理成规矩的一份：位置收进屏幕里，不认识的字段丢掉。格式不对返回 null */
    public static Map<String, Object> clean(boolean hud, Object raw) {
        if (!(raw instanceof Map)) return null;
        Map<String, Object> m = Json.obj(raw), r = new LinkedHashMap<String, Object>();
        if (!(m.get("items") instanceof List)) return null;
        List<Object> items = new ArrayList<Object>();
        for (Object o : Json.arr(m.get("items"))) {
            if (items.size() >= MAX) break;
            Map<String, Object> q = item(hud, o);
            if (q == null) return null;
            items.add(q);
        }
        r.put("name", line(m.get("name"), 24));
        r.put("base", word(m.get("base"), 24));
        r.put("bg", one(BG, m.get("bg"), hud));
        r.put("skin", word(m.get("skin"), 12));
        r.put("c", color(m.get("c")));
        r.put("items", items);
        return r;
    }

    private static Map<String, Object> item(boolean hud, Object raw) {
        if (!(raw instanceof Map)) return null;
        Map<String, Object> m = Json.obj(raw), r = new LinkedHashMap<String, Object>();
        String k = word(m.get("k"), 16);
        if (k.isEmpty()) return null;
        for (String f : new String[]{"x", "y", "w", "h"}) if (!real(m.get(f))) return null;
        int sw = width(hud), sh = height(hud);
        int w = clamp(m.get("w"), hud ? 16 : 40, sw), h = clamp(m.get("h"), hud ? 10 : 24, sh);
        r.put("k", k);
        r.put("x", clamp(m.get("x"), 0, sw - w));
        r.put("y", clamp(m.get("y"), 0, sh - h));
        r.put("w", w);
        r.put("h", h);
        r.put("a", real(m.get("a")) ? clamp(m.get("a"), 0, 100) : 100);
        r.put("f", real(m.get("f")) ? clamp(m.get("f"), 0, 50) : 0);
        String fs = one(SIDES, m.get("fs"), true);
        if (!fs.isEmpty()) r.put("fs", fs);
        if (Boolean.TRUE.equals(m.get("hide"))) r.put("hide", true);
        if (Boolean.TRUE.equals(m.get("lock"))) r.put("lock", true);
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        for (Map.Entry<String, Object> e : Json.obj(m.get("p")).entrySet()) {
            Object v = e.getValue();
            if (p.size() >= 12 || word(e.getKey(), 12).isEmpty()) continue;
            if (v instanceof Boolean) p.put(e.getKey(), v);
            else if (real(v)) p.put(e.getKey(), v);
            else if (v instanceof String) p.put(e.getKey(), line(v, 60));
            else if (v instanceof List) {
                List<Object> l = new ArrayList<Object>();
                for (Object x : (List<?>) v) if (l.size() < 12 && !word(x, 16).isEmpty()) l.add(x);
                p.put(e.getKey(), l);
            }
        }
        if (!p.isEmpty()) r.put("p", p);
        return r;
    }

    /** 排法里有没有这个组件，藏起来的不算 */
    public static boolean has(Object layout, String kind) {
        for (Object o : Json.arr(Json.obj(layout).get("items"))) {
            Map<String, Object> q = Json.obj(o);
            if (kind.equals(q.get("k")) && !Boolean.TRUE.equals(q.get("hide"))) return true;
        }
        return false;
    }

    /** 0.5 及以前存的区域，写法是 what:x,y,w,h[,不透明度,淡化]，用分号隔开。认不出来、只有地图的返回 null */
    public static Map<String, Object> old(boolean hud, String zones, boolean frame, String skin) {
        List<Object> items = new ArrayList<Object>();
        for (String s : zones.split(";")) {
            int i = s.indexOf(':');
            if (i <= 0) continue;
            String what = s.substring(0, i).trim();
            // 原厂的转向灯一直看得见，不再重复画；地图画面这台车取不到，没有了
            if (what.equals("turn") || what.equals("map")) continue;
            String[] n = s.substring(i + 1).split(",");
            if (n.length != 4 && n.length != 6) return null;
            Map<String, Object> q = new LinkedHashMap<String, Object>(), p = new LinkedHashMap<String, Object>();
            try {
                String[] f = {"x", "y", "w", "h", "a", "f"};
                for (int j = 0; j < n.length; j++) q.put(f[j], Double.parseDouble(n[j].trim()));
            } catch (NumberFormatException e) { return null; }
            if (what.equals("info")) {
                what = "data";
                List<Object> d = new ArrayList<Object>();
                for (String x : new String[]{"dir", "alt", "air", "clock"}) d.add(x);
                p.put("d", d);
            }
            if (frame) p.put("b", hud ? "line" : "glass");
            q.put("k", what);
            if (!p.isEmpty()) q.put("p", p);
            items.add(q);
        }
        if (items.isEmpty() && zones.contains("map:")) return null;
        return clean(hud, Json.map("name", "", "base", "", "bg", "none", "skin", skin, "items", items));
    }

    private static boolean real(Object o) {
        return o instanceof Number && !Double.isNaN(((Number) o).doubleValue()) && !Double.isInfinite(((Number) o).doubleValue());
    }

    private static int clamp(Object o, int lo, int hi) {
        return (int) Math.max(lo, Math.min(hi, Math.round(((Number) o).doubleValue())));
    }

    private static String word(Object o, int max) {
        return o instanceof String && ((String) o).length() <= max && ((String) o).matches("[A-Za-z][\\w-]*") ? (String) o : "";
    }

    private static String color(Object o) { return o instanceof String && ((String) o).matches("#[0-9a-fA-F]{6}") ? (String) o : ""; }

    /** 一行字：去掉换行和控制符，太长就截断 */
    private static String line(Object o, int max) {
        String s = o instanceof String ? ((String) o).replaceAll("[\\p{Cntrl}]+", " ").trim() : "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String one(String[] all, Object o, boolean first) {
        for (String s : all) if (s.equals(o)) return s;
        return first ? all[0] : "none";
    }
}
