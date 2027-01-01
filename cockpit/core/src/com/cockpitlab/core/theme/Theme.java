package com.cockpitlab.core.theme;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一套主题：仪表、HUD、中控三块屏各一张布局。 */
public final class Theme {
    public static final String CLUSTER = "cluster";
    public static final String HUD = "hud";
    public static final String CENTER = "center";
    public static final String[] SCREENS = {CLUSTER, HUD, CENTER};
    public static final int MAX_WIDGETS = 60;
    public static final int MAX_BYTES = 256 * 1024;

    public static final class Layout {
        public final int w, h;
        public int bg = 0xFF000000;
        public final List<Widget> items = new ArrayList<Widget>();

        public Layout(int w, int h) { this.w = w; this.h = h; }

        public Layout add(Widget k) { items.add(k); return this; }
        public Layout bg(int c) { bg = c; return this; }
    }

    public String id;
    public String name;
    public boolean builtin;
    public final Map<String, Layout> layouts = new LinkedHashMap<String, Layout>();

    public Theme(String id, String name) { this.id = id; this.name = name; }

    public Layout get(String screen) {
        Layout l = layouts.get(screen);
        if (l == null) {
            l = blank(screen);
            layouts.put(screen, l);
        }
        return l;
    }

    public static Layout blank(String screen) {
        if (HUD.equals(screen)) return new Layout(480, 240);
        if (CENTER.equals(screen)) return new Layout(2736, 980).bg(0xFF0E1012);
        return new Layout(1920, 720);
    }

    /** 设计时假定的安全区：左、上、右、下的比例。仪表四周留给原车指示灯 */
    public static float[] base(String screen) {
        return CLUSTER.equals(screen) ? new float[]{0.06f, 0.14f, 0.94f, 0.80f} : new float[]{0, 0, 1, 1};
    }

    public static String screenName(String s) {
        return CLUSTER.equals(s) ? "仪表" : HUD.equals(s) ? "HUD" : "中控";
    }

    /** 拼两段话。汉字挨着字母数字时空一格：“投到仪表”，“投到 HUD” */
    public static String join(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return a + b;
        char x = a.charAt(a.length() - 1), y = b.charAt(0);
        return (x < 128) != (y < 128) && Character.isLetterOrDigit(x) && Character.isLetterOrDigit(y) ? a + " " + b : a + b;
    }

    public String toJson() {
        Map<String, Object> m = Json.map("format", 1, "name", name);
        for (String s : SCREENS) {
            Layout l = layouts.get(s);
            if (l == null) continue;
            List<Object> a = new ArrayList<Object>();
            for (Widget k : l.items) a.add(k.toMap());
            m.put(s, Json.map("w", l.w, "h", l.h, "bg", Widget.hex(l.bg), "items", a));
        }
        return Json.pretty(m);
    }

    /** 读主题。写错的地方尽量修正，实在不行才抛 ParseError，绝不会让坏主题把仪表画崩。 */
    public static Theme fromJson(String id, String json) {
        if (json.length() > MAX_BYTES) throw new Json.ParseError("主题文件太大");
        Map<String, Object> m = Json.parseObj(json);
        String n = Json.str(m, "name", id);
        Theme t = new Theme(id, n.length() > 24 ? n.substring(0, 24) : n);
        boolean any = false;
        for (String s : SCREENS) {
            if (!(m.get(s) instanceof Map)) continue;
            Map<String, Object> lm = Json.obj(m.get(s));
            Layout def = blank(s);
            int w = (int) Json.num(lm, "w", def.w), h = (int) Json.num(lm, "h", def.h);
            if (w < 100 || w > 4096 || h < 100 || h > 4096) { w = def.w; h = def.h; }
            Layout l = new Layout(w, h);
            l.bg = Widget.color(Json.str(lm, "bg", null), def.bg);
            for (Object o : Json.arr(lm.get("items"))) {
                if (l.items.size() >= MAX_WIDGETS) break;
                Widget k = Widget.from(Json.obj(o), w, h);
                if (k != null) l.items.add(k);
            }
            t.layouts.put(s, l);
            any = true;
        }
        if (!any) throw new Json.ParseError("主题里没有 cluster、hud、center 任何一块屏");
        return t;
    }

    public Theme copy(String newId, String newName) {
        Theme t = new Theme(newId, newName);
        for (Map.Entry<String, Layout> e : layouts.entrySet()) {
            Layout l = new Layout(e.getValue().w, e.getValue().h).bg(e.getValue().bg);
            for (Widget k : e.getValue().items) l.items.add(k.copy());
            t.layouts.put(e.getKey(), l);
        }
        return t;
    }
}
