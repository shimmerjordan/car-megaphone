package com.cockpitlab.core.log;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 测画面快慢。停着车、仪表投着的时候由人点开：每个主题放几秒演示的行驶画面，把画面自己报上来的帧数记成一张表。
 * 人的设置一样不动，测完接着放原来的。
 */
public final class Bench {
    /** 刚换上的这一会儿在装图，不算 */
    private static final long WARM = 3000;
    /** 一个主题要几份，画面两秒报一份。等这么久还不够就测下一个 */
    private static final int ENOUGH = 3;
    private static final long GIVE_UP = 20000;

    private List<Object> list = new ArrayList<Object>();
    private final List<Object> rows = new ArrayList<Object>();
    private Smooth.Page page = new Smooth.Page(), hud = new Smooth.Page();
    private int at = -1;
    /** 什么时候换上的，什么时候头一次报上来，还没有就是 0 */
    private long from, seen;
    private String when = "";

    /** 从头测。themes 是 [{id, name}, …] */
    public synchronized void start(List<Object> themes, long wall) {
        list = new ArrayList<Object>(themes);
        rows.clear();
        hud = new Smooth.Page();
        when = LastRun.time(wall);
        next(0);
    }

    private void next(int i) {
        at = i < list.size() ? i : -1;
        page = new Smooth.Page();
        from = seen = 0;
    }

    /** 不测了，测完的几个留着 */
    public synchronized void stop() { at = -1; }

    /** 正在测哪个主题，没在测就是空的 */
    public synchronized String now() { return at < 0 ? "" : Json.str(Json.obj(list.get(at)), "id", ""); }

    /** 画面报的情况。任何线程 */
    public synchronized void stat(String out, Map<String, Object> m, long up) {
        if (at < 0 || !m.containsKey("fps")) return;
        if (out.equals("hud")) { hud.add(m); return; }
        // 报的还是上一个主题，说明还没换过来
        if (!now().equals(m.get("theme"))) return;
        if (seen == 0) seen = up;
        if (up - seen >= WARM) page.add(m);
    }

    /** 每秒看一次。这个主题测够了就换下一个，返回 true；全测完了 now 是空的 */
    public synchronized boolean step(long up) {
        if (at < 0) return false;
        if (from == 0) from = up;
        if (page.n < ENOUGH && up - from < GIVE_UP) return false;
        Map<String, Object> r = Json.map("id", now(), "name", Json.str(Json.obj(list.get(at)), "name", ""));
        if (page.n > 0) r.putAll(page.map());
        rows.add(r);
        next(at + 1);
        return true;
    }

    /** 给页面和报告。没测过是 null */
    public synchronized Map<String, Object> facts() {
        if (when.isEmpty()) return null;
        Map<String, Object> m = Json.map("on", at >= 0, "when", when, "done", rows.size(), "of", list.size(), "name", at < 0 ? "" : Json.str(Json.obj(list.get(at)), "name", ""), "rows", new ArrayList<Object>(rows));
        if (hud.n > 0) m.put("hud", hud.map());
        return m;
    }

    /** 记进日志的那一行 */
    public synchronized String say() {
        StringBuilder b = new StringBuilder("测了 " + rows.size() + " 个主题。");
        for (Object o : rows) {
            Map<String, Object> r = Json.obj(o);
            b.append(b.charAt(b.length() - 1) == '。' ? "" : "，").append(r.get("name")).append(' ');
            if (r.containsKey("fps")) b.append(Math.round(Json.num(r, "fps", 0))).append(" 帧 ").append(r.get("ms")).append(" 毫秒");
            else b.append("没有报数");
        }
        return b.toString();
    }
}
