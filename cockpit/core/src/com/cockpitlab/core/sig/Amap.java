package com.cockpitlab.core.sig;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 高德车机版往外发的导航广播：转向、车道、红绿灯读秒、路况、电子眼、服务区。
 * 任何应用都能冒充它发，所以每个数都查范围，看不懂的丢掉。位置、路名、目的地不写进日志。
 * 车上自带的那个高德不发，只知道它在不在导航、几点到，见 {@link #own}。
 */
public final class Amap {
    public static final String SRC = "高德", ACTION = "AUTONAVI_STANDARD_BROADCAST_SEND", APP = "com.autonavi.amapauto";
    /** 它只在有变化时才发，等红灯时可以很久不响；一分钟还有一次心跳。这么久什么都没有才算没了 */
    static final long QUIET = 150000;
    /** 自带的在导航时，几点到隔一秒写一次，见过隔半分钟的 */
    private static final long GONE = 90000;
    private static final int NONE = Integer.MIN_VALUE;

    public interface Out {
        void num(Sig s, double v);
        void text(Sig s, String v);
        void json(String key, Object v);
        void drop(String key);
        void state(String text);
    }

    private final Out out;
    /** 现在显示着的，心跳来了照原样再报一遍 */
    private final Map<Object, Object> shown = new LinkedHashMap<Object, Object>();
    private long heard, lights;
    /** 公版装了没有；它最近说的，没说过是 null；自带的说几点到，没在导航是 null */
    private boolean has = true;
    private String word, eta, said = "";

    public Amap(Out out) { this.out = out; }

    // ------------------------------------------------------------ 取数

    private static int i(Map<String, Object> b, String k) {
        Object o = b.get(k);
        if (o instanceof Boolean) return (Boolean) o ? 1 : 0;
        double v = Double.NaN;
        if (o instanceof Number) v = ((Number) o).doubleValue();
        else if (o instanceof String) try { v = Double.parseDouble(((String) o).trim()); } catch (NumberFormatException e) { return NONE; }
        return v > -1e9 && v < 1e9 ? (int) Math.round(v) : NONE;
    }

    private static boolean yes(Object o) { return Boolean.TRUE.equals(o) || "true".equals(o) || o instanceof Number && ((Number) o).intValue() == 1; }

    private static String s(Map<String, Object> b, String k, int max) {
        Object o = b.get(k);
        String t = o instanceof String ? ((String) o).trim() : "";
        return t.length() > max ? t.substring(0, max) : t;
    }

    /** 里面装着 JSON 的那一项。有的版本直接给清单，有的又包成一段文字 */
    private static Object in(Object o) {
        if (!(o instanceof String)) return o;
        String t = (String) o;
        if (t.length() > 60000) return null;
        try { return Json.parse(t); } catch (Json.ParseError e) { return null; }
    }

    private void num(Sig s, int v, int max) {
        if (v < 0 || v > max) { drop(s); return; }
        shown.put(s, v);
        out.num(s, v);
    }

    private void text(Sig s, String v) {
        if (v.isEmpty()) { drop(s); return; }
        shown.put(s, v);
        out.text(s, v);
    }

    private void json(String k, Object v) {
        if (v == null) { drop(k); return; }
        shown.put(k, v);
        out.json(k, v);
    }

    private void drop(Object... keys) {
        for (Object k : keys) if (shown.remove(k) != null) out.drop(k instanceof Sig ? ((Sig) k).key : (String) k);
    }

    private void say(String t) {
        word = t;
        tell();
    }

    /** 自带的在导航就写它，这时公版一定没在导航。不然写公版最近说的，没说过就写装没装 */
    private void tell() {
        String t = eta != null ? "自带的高德在导航，只有几点到；转向要用高德地图车机版" : word != null ? word : has ? "等高德地图车机版开始导航" : "没装高德地图车机版，装上才有转向";
        if (t.equals(said)) return;
        said = t;
        out.state(t);
    }

    // ------------------------------------------------------------ 入口

    /** 收到一条广播 */
    public synchronized void got(Map<String, Object> b, long now) {
        int type = i(b, "KEY_TYPE");
        if (type == 10001) guide(b);
        else if (type == 10019) state(i(b, "EXTRA_STATE"));
        else if (type == 13012) lanes(in(b.get("EXTRA_DRIVE_WAY")));
        else if (type == 13011) traffic(in(b.get("EXTRA_TMC_SEGMENT")));
        else if (type == 60073) lamps(b, now);
        else if (type == 12110) section(b);
        else if (type == 60021) text(Sig.NAV_CUR, s(b, "curRoadName", 40));
        else return;
        heard = now;
    }

    /** 每秒来一次：太久没有声音就收掉 */
    public synchronized void tick(long now) {
        if (heard > 0 && now - heard > QUIET && !shown.isEmpty()) { clear(); say(null); }
        if (lights > 0 && now > lights) { lights = 0; drop("light", "lights"); }
    }

    /** 公版装了没有。开头说一次，装上、卸掉再说 */
    public synchronized void installed(boolean yes) {
        has = yes;
        if (!yes) { clear(); word = null; }
        tell();
    }

    /**
     * 车上自带的高德：转向它只给仪表和 HUD，别的应用拿不到，仪表的日志里只有在不在导航、几点到。每秒看一次，公版在导航时不用它。
     */
    public synchronized void own(Live l, long now) {
        Object on = l.get("mapOn"), at = l.get("mapEta");
        boolean yes = on instanceof Long && (Long) on == 1 && at instanceof Long && now - l.at("mapEta") < GONE && !shown.containsKey(Sig.NAV_ICON);
        String t = yes ? String.format(Locale.US, "%02d:%02d", (Long) at / 60, (Long) at % 60) : null;
        if (t == null ? eta == null : t.equals(eta)) return;
        eta = t;
        if (t == null) out.drop("navEta"); else out.json("navEta", t);
        tell();
    }

    private void clear() { drop(shown.keySet().toArray()); }

    private void state(int st) {
        // 2 退出，9 结束导航，12 结束模拟导航，25 结束巡航，45 完全结束
        if (st == 2 || st == 9 || st == 12 || st == 25 || st == 45) { clear(); say("导航结束"); }
        else if (st == 8 || st == 10) { drop("lanes", "tmc", "section"); say("正在导航"); }
        else if (st == 39) say("已到达");
        else if (st == 40) for (Map.Entry<Object, Object> e : new ArrayList<Map.Entry<Object, Object>>(shown.entrySet())) {
            if (e.getKey() instanceof String) { if (!((String) e.getKey()).startsWith("light")) out.json((String) e.getKey(), e.getValue()); }
            else if (e.getValue() instanceof String) out.text((Sig) e.getKey(), (String) e.getValue());
            else out.num((Sig) e.getKey(), (Integer) e.getValue());
        }
    }

    // ------------------------------------------------------------ 转向和路线

    private static final Sig[] ROUTE = {Sig.NAV_ICON, Sig.NAV_DIST, Sig.NAV_ROAD, Sig.NAV_LEFT_M, Sig.NAV_LEFT_S};

    /** 画得出来的转向编号：1 到 28，65、66 是靠左靠右 */
    private static boolean known(int k) { return k > 0 && k <= 28 || k == 65 || k == 66; }

    private void guide(Map<String, Object> b) {
        int icon = i(b, "NEW_ICON");
        if (!known(icon) && i(b, "ICON") > 0) icon = i(b, "ICON");
        boolean cruise = i(b, "TYPE") == 2;
        if (cruise || icon <= 0) {
            drop((Object[]) ROUTE);
            drop("navNext", "navAll", "navExit", "navRound", "navLamps", "lanes", "tmc");
            say(cruise ? "正在巡航" : "没有在导航");
        } else {
            say("正在导航");
            num(Sig.NAV_ICON, icon, 999);
            num(Sig.NAV_DIST, i(b, "SEG_REMAIN_DIS"), 5000000);
            num(Sig.NAV_LEFT_M, i(b, "ROUTE_REMAIN_DIS"), 20000000);
            num(Sig.NAV_LEFT_S, i(b, "ROUTE_REMAIN_TIME"), 1000000);
            text(Sig.NAV_ROAD, s(b, "NEXT_ROAD_NAME", 40));
            int all = i(b, "ROUTE_ALL_DIS"), then = i(b, "NEXT_NEXT_TURN_ICON"), far = i(b, "NEXT_SEG_REMAIN_DIS"), exit = i(b, "ROUNG_ABOUT_NUM"), lamps = i(b, "routeRemainTrafficLightNum");
            json("navAll", all > 0 && all < 20000000 ? all : null);
            json("navNext", known(then) && far >= 0 && far < 5000000 ? Json.map("i", then, "d", far, "r", s(b, "NEXT_NEXT_ROAD_NAME", 40)) : null);
            json("navRound", exit > 0 && exit < 20 && (icon == 11 || icon == 12 || icon == 17 || icon == 18 || icon >= 21 && icon <= 28) ? exit : null);
            json("navLamps", lamps >= 0 && lamps < 1000 ? lamps : null);
            String name = s(b, "EXIT_NAME_INFO", 20), to = s(b, "EXIT_DIRECTION_INFO", 40);
            json("navExit", name.isEmpty() && to.isEmpty() ? null : Json.map("n", name, "to", to));
        }
        text(Sig.NAV_CUR, s(b, "CUR_ROAD_NAME", 40));
        int limit = i(b, "LIMITED_SPEED"), cam = i(b, "CAMERA_DIST"), kind = i(b, "CAMERA_TYPE"), max = i(b, "CAMERA_SPEED"), rest = i(b, "SAPA_DIST");
        num(Sig.LIMIT, limit > 0 ? limit : -1, 200);
        // -1 是前面没有了，要清掉，不能留着上一个
        num(Sig.CAM_DIST, cam, 100000);
        json("cam", cam >= 0 && cam <= 100000 ? Json.map("d", cam, "k", kind == NONE ? -1 : kind, "v", max > 0 && max <= 200 ? max : 0) : null);
        json("sapa", rest > 0 && rest < 1000000 ? Json.map("d", rest, "k", Math.max(-1, i(b, "SAPA_TYPE")), "n", s(b, "SAPA_NAME", 20)) : null);
    }

    /** 区间测速 */
    private void section(Map<String, Object> b) {
        int left = i(b, "END_DISTANCE"), avg = i(b, "AVERAGE_SPEED"), max = i(b, "LIMITED_SPEED");
        json("section", left > 0 && left < 200000 && avg >= 0 && avg < 300 ? Json.map("d", left, "a", avg, "v", max > 0 && max <= 200 ? max : 0) : null);
    }

    // ------------------------------------------------------------ 车道

    /** s 直行，l 左，r 右，u 左掉头，v 右掉头 */
    private static final String[] LANE = {"s", "l", "sl", "r", "sr", "u", "lr", "slr", "v", "su", "sv", "lu", "rv", "s", "lu"};
    /** 30 起：一条车道好几个箭头，只有一个是要走的 */
    private static final String[] PART = {"sl:s", "sl:l", "sr:s", "sr:r", "lr:l", "lr:r", "slr:s", "slr:l", "slr:r", "su:s", "su:u", "sv:s", "sv:v", "lu:l", "lu:u", "rv:r", "rv:v", "lu:l", "lu:u"};

    private void lanes(Object o) {
        Map<String, Object> m = Json.obj(o);
        List<Object> l = Json.arr(in(m.get("drive_way_info"))), r = new ArrayList<Object>();
        if (!yes(m.get("drive_way_enabled")) || l.isEmpty() || l.size() > 12) { drop("lanes"); return; }
        for (Object x : l) {
            Map<String, Object> q = Json.obj(x);
            int k = i(q, "drive_way_lane_Back_icon");
            boolean mine = yes(q.get("trafficLaneAdvised"));
            if (k >= 0 && k < 15) r.add(Json.map("d", LANE[k], "ok", false));
            else if (k >= 15 && k < 30) r.add(Json.map("d", LANE[k - 15], "ok", true));
            else if (k >= 30 && k < 49) { String[] p = PART[k - 30].split(":"); r.add(Json.map("d", p[0], "ok", true, "h", p[1])); }
            else r.add(Json.map("d", "", "ok", mine));
        }
        json("lanes", r);
    }

    // ------------------------------------------------------------ 路况

    private void traffic(Object o) {
        Map<String, Object> m = Json.obj(o);
        List<Object> l = Json.arr(in(m.get("tmc_info"))), r = new ArrayList<Object>();
        if (!yes(m.get("tmc_segment_enabled")) || l.isEmpty() || l.size() > 2000) { drop("tmc"); return; }
        int last = NONE, sum = 0;
        for (Object x : l) {
            Map<String, Object> q = Json.obj(x);
            int k = i(q, "tmc_status"), d = i(q, "tmc_segment_distance");
            if (d <= 0) continue;
            if (k < 0 || k > 5 && k != 10) k = 0;
            if (k == last) sum += d; else { sum = d; last = k; r.add(null); }
            r.set(r.size() - 1, Arrays.<Object>asList(k, sum));
            if (r.size() > 80) break;
        }
        json("tmc", r.isEmpty() ? null : r);
    }

    // ------------------------------------------------------------ 红绿灯

    /** 同一个编号有两套写法：路线上的灯 1 红 4 绿；巡航时 0 红 1 绿，还带着一张清单。认错了红绿会反 */
    private void lamps(Map<String, Object> b, long now) {
        if (b.containsKey("lightsData") || b.containsKey("clearLights")) {
            List<Object> l = yes(b.get("clearLights")) || yes(b.get("EXTRA_CLEAR_LIGHTS")) ? new ArrayList<Object>() : Json.arr(in(b.get("lightsData"))), r = new ArrayList<Object>();
            Object main = null;
            int longest = 0;
            for (Object x : l) {
                Map<String, Object> q = Json.obj(x);
                int c = i(q, "status"), sec = i(q, "countdown"), d = i(q, "dir");
                if (c < 0 || r.size() > 5) continue;
                boolean hide = i(q, "showType") == 0;
                Object one = lamp(c == 0 ? 1 : c == 1 || c == 2 || c == 4 ? 2 : 3, hide ? 0 : sec, d == 0 ? 8 : d == 1 ? 2 : d == 2 ? 9 : d == 3 ? 3 : 0, i(q, "waitNum"));
                longest = Math.max(longest, sec);
                r.add(one);
                if (main == null || d == 2) main = one;
            }
            json("light", main);
            json("lights", r.size() > 1 ? r : null);
            lights = main == null ? 0 : now + hold(longest);
            return;
        }
        int c = i(b, "trafficLightStatus"), sec = i(b, "redLightCountDownSeconds"), green = i(b, "greenLightLastSecond"), d = i(b, "dir");
        if (c < 0) { drop("light", "lights"); return; }
        if (c == 4 && green > 0) sec = green;
        drop("lights");
        json("light", lamp(c == 1 ? 1 : c == 4 ? 2 : 3, sec, d == 0 ? 8 : d == 1 ? 2 : d == 2 || d == 3 ? 3 : d == 4 ? 9 : 0, i(b, "waitRound")));
        lights = now + hold(sec);
    }

    /** 没有“灯没了”这种消息：数到 0 再过几秒没有新的，就收掉 */
    private static long hold(int sec) { return (sec > 0 && sec < 600 ? sec : 5) * 1000L + 3000; }

    /** c 1 红 2 绿 3 黄，s 还剩几秒，d 方向（和转向编号一样），w 还要等几轮 */
    private static Object lamp(int c, int sec, int d, int wait) {
        Map<String, Object> m = Json.map("c", c);
        if (sec > 0 && sec < 600) m.put("s", sec);
        if (d > 0) m.put("d", d);
        if (wait > 0 && wait < 20) m.put("w", wait);
        return m;
    }
}
