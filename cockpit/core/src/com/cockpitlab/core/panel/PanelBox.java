package com.cockpitlab.core.panel;

import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 中控面板的排法：有哪几页，每页放了什么、各占哪几格，用哪套风格。存在座舱自己的文件夹里，一份 panel.json。
 * 这里只管大小和格式。有没有这种模块、叠没叠在一起由网页管（web/js/panel/grid.js 的 clean）。坏了就当没存过，网页用自带的。
 */
public final class PanelBox {
    /** 整份最多多少字节。十二页都放满模块约 12 KB，剩下的留给每页各自挑的应用 */
    public static final int BYTES = 64 << 10;
    /** 最多几页、一页几块、横竖几格，和网页里的一样 */
    public static final int PAGES = 12, ITEMS = 16, COLS = 16, ROWS = 8;

    private final File f;

    public PanelBox(File dir) { f = new File(dir, "panel.json"); }

    /** 网页来要、来存。do 是 get 或 set，set 带着 v */
    public Object act(Map<String, Object> m) throws IOException, HttpServer.Halt {
        String what = Json.str(m, "do", "get");
        if (what.equals("get")) return Json.map("v", get());
        if (!what.equals("set")) throw new HttpServer.Halt(400, "没有这个动作：" + what);
        set(m.get("v"));
        return Json.map("ok", true);
    }

    /** 没存过、文件坏了返回 null */
    public synchronized Map<String, Object> get() {
        if (!f.isFile() || f.length() > BYTES) return null;
        try { return clean(Json.parse(Prefs.read(f))); }
        catch (IOException | RuntimeException e) { return null; }
    }

    public synchronized void set(Object raw) throws IOException, HttpServer.Halt {
        Map<String, Object> v = clean(raw);
        if (v == null) throw new HttpServer.Halt(400, "面板的格式不对");
        byte[] b = Json.write(v).getBytes("UTF-8");
        if (b.length > BYTES) throw new HttpServer.Halt(413, "面板放的东西太多，存不下");
        if (!f.getParentFile().isDirectory() && !f.getParentFile().mkdirs()) throw new IOException("建不了文件夹");
        Prefs.writeAtomic(f, b);
    }

    /** 整理成规矩的一份：不认识的字段、坏的页和模块去掉，位置收进格子里。一页好的都没有返回 null */
    public static Map<String, Object> clean(Object raw) {
        if (!(raw instanceof Map)) return null;
        Map<String, Object> m = Json.obj(raw), r = new LinkedHashMap<String, Object>();
        List<Object> pages = new ArrayList<Object>();
        Set<Object> ids = new HashSet<Object>();
        for (Object o : Json.arr(m.get("scenes"))) {
            Map<String, Object> s = pages.size() < PAGES ? page(o) : null;
            if (s != null && ids.add(s.get("id"))) pages.add(s);
        }
        if (pages.isEmpty()) return null;
        r.put("v", 1);
        for (String k : new String[]{"style", "tone", "state"}) r.put(k, word(m.get(k)));
        r.put("auto", !Boolean.FALSE.equals(m.get("auto")));
        for (String k : new String[]{"at", "last"}) r.put(k, word(m.get(k)));
        r.put("scenes", pages);
        return r;
    }

    private static Map<String, Object> page(Object raw) {
        if (!(raw instanceof Map)) return null;
        Map<String, Object> m = Json.obj(raw), r = new LinkedHashMap<String, Object>();
        String id = word(m.get("id"));
        if (id.isEmpty()) return null;
        List<Object> items = new ArrayList<Object>();
        for (Object o : Json.arr(m.get("items"))) {
            Map<String, Object> q = items.size() < ITEMS ? item(o) : null;
            if (q != null) items.add(q);
        }
        r.put("id", id);
        r.put("name", line(m.get("name"), 8));
        r.put("art", word(m.get("art")));
        r.put("when", word(m.get("when")));
        r.put("items", items);
        return r;
    }

    private static Map<String, Object> item(Object raw) {
        if (!(raw instanceof Map)) return null;
        Map<String, Object> m = Json.obj(raw), r = new LinkedHashMap<String, Object>();
        String k = word(m.get("k"));
        if (k.isEmpty()) return null;
        for (String n : new String[]{"x", "y", "w", "h"}) if (!real(m.get(n))) return null;
        int w = clamp(m.get("w"), 1, COLS), h = clamp(m.get("h"), 1, ROWS);
        r.put("k", k);
        r.put("x", clamp(m.get("x"), 0, COLS - w));
        r.put("y", clamp(m.get("y"), 0, ROWS - h));
        r.put("w", w);
        r.put("h", h);
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        for (Map.Entry<String, Object> e : Json.obj(m.get("p")).entrySet()) {
            Object v = e.getValue();
            if (p.size() >= 8 || word(e.getKey()).isEmpty()) continue;
            if (v instanceof Boolean || real(v)) p.put(e.getKey(), v);
            else if (v instanceof String) p.put(e.getKey(), line(v, 120));
            else if (v instanceof List) {
                List<Object> l = new ArrayList<Object>();
                for (Object x : (List<?>) v) if (l.size() < 24 && !line(x, 120).isEmpty()) l.add(line(x, 120));
                p.put(e.getKey(), l);
            }
        }
        r.put("p", p);
        return r;
    }

    private static boolean real(Object o) {
        return o instanceof Number && !Double.isNaN(((Number) o).doubleValue()) && !Double.isInfinite(((Number) o).doubleValue());
    }

    private static int clamp(Object o, int lo, int hi) { return (int) Math.max(lo, Math.min(hi, Math.round(((Number) o).doubleValue()))); }

    /** 编号、种类这些：小写字母和数字，最多 16 个 */
    private static String word(Object o) { return o instanceof String && ((String) o).matches("[a-z0-9]{1,16}") ? (String) o : ""; }

    /** 一行字：去掉换行和控制符，太长就截断。不从一个字的中间截 */
    private static String line(Object o, int max) {
        String s = o instanceof String ? ((String) o).replaceAll("\\p{Cntrl}+", " ").trim() : "";
        if (s.length() <= max) return s;
        return s.substring(0, Character.isHighSurrogate(s.charAt(max - 1)) ? max - 1 : max);
    }
}
