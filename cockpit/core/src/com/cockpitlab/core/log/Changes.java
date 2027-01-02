package com.cockpitlab.core.log;

import com.cockpitlab.core.json.Json;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 改了哪几项画面设置，写成一行日志。选一样的马上写；拖滑条、拼排法一秒来好几次，停下几秒才写，只写最后的样子。
 * 排法里有车主起的名字，只写有几块；自己放进来的车型，名字包上。都在界面线程上叫。
 */
public final class Changes {
    private static final long QUIET = 3000;
    private static final int LONG = 40;

    private final BlackBox box;
    /** 还没写的：哪一项 → 现在的值 */
    private final Map<String, String> held = new LinkedHashMap<String, String>();
    private String who = "";
    private long at;

    public Changes(BlackBox box) { this.box = box; }

    /** keys 是要改的几项，was 和 now 是改之前、改之后的全部设置。没收下的、和原来一样的不写 */
    public void add(String who, Iterable<String> keys, Map<String, Object> was, Map<String, Object> now, long up) {
        if (!who.equals(this.who)) flush();
        this.who = who;
        at = up;
        boolean chosen = false;
        for (String k : keys) {
            Object v = now.get(k);
            if (Json.write(v).equals(Json.write(was.get(k)))) continue;
            held.put(k, text(v));
            // 只有滑条是数，排法是一整张表，别的都是点一下选中的
            chosen |= v instanceof String || v instanceof Boolean;
        }
        if (chosen) flush();
    }

    /** 每秒看一次 */
    public void tick(long up) { if (up - at >= QUIET) flush(); }

    /** 要写别的事了，或者要退出了：先把攒着的写下来，先后不乱 */
    public void flush() {
        if (held.isEmpty()) return;
        StringBuilder b = new StringBuilder(who + "：改画面设置");
        for (Map.Entry<String, String> e : held.entrySet()) b.append(b.indexOf("=") < 0 ? "：" : "，").append(e.getKey()).append('=').append(e.getValue());
        held.clear();
        box.info("遥控", b.toString());
    }

    private static String text(Object v) {
        if (v == null) return "没有";
        if (v instanceof Map) return Json.arr(Json.obj(v).get("items")).size() + " 块";
        String s = v instanceof String ? (String) v : Json.write(v);
        if (s.isEmpty()) return "空";
        if (s.length() > LONG) s = s.substring(0, LONG) + "…";
        return s.startsWith("my.") ? BlackBox.name(s) : s;
    }
}
