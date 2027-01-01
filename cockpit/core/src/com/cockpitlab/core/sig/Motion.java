package com.cockpitlab.core.sig;

import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 声浪跟着真车走要的那几个数：车速、转速、油门踏板、节气门、扭矩、刹车、挡位、发动机转着没有。记着各是多少、什么时候说的，不算也不猜。
 *
 * 来处有两个，同一时刻只用一个，换的时候先 {@link #clear}：
 * 座舱开着，拿它读好的：隔几十毫秒取一次 {@link #after} 以后变了的（{@link Live#diff} 那种 JSON），交给 {@link #take}；
 * 座舱没开，自己起一份 {@link BusFeed}，配置用 {@link #rules}，只订这几样。
 */
public final class Motion implements Hub.Out {
    private static final Set<What> WANT = EnumSet.of(What.speed, What.rpm, What.pedal, What.throttle, What.torque, What.brake, What.lever, What.gearNo, What.eng);
    /** 帮着核对的：总线有没有动静看加速度，它一直在抖；原始报文里的车速要和四个轮子对得上 */
    private static final Set<What> HELP = EnumSet.of(What.accel, What.w0, What.w1, What.w2, What.w3);
    /** 要座舱替这边读的，{@link Needs#of} 认得的写法。车速和挡位它本来就读 */
    public static final String NEED = "rpm pedal throttle torque";
    /** 车速、转速这么久没有新的就是断了。走着的时候一秒来几十次，没变也隔 0.8 秒说一次 */
    public static final long OLD = 2000;
    /** 座舱这么久没有回话，就当它卡住了；它说日志断了这么久，从日志来的就不算 */
    private static final long STUCK = 1500, LINK = 6000;

    private static final class One {
        Object v;
        long at;
        /** 算不算数由给数的那边管，不看日志 */
        boolean own;
    }

    private final Map<String, One> ones = new HashMap<String, One>();
    /** 座舱那一份：到第几号了、是它哪一次启动的、上次回话是什么时候、它那边日志最近一次有动静 */
    private long seq, got, link;
    private String run = "";
    private boolean theirs;

    /** 自己读总线时用的配置。这款车没有总线规则的返回 null */
    public static CarFile rules(CarFile f) {
        CarFile r = f.only(WANT, HELP);
        return r.bus.isEmpty() || r.servers.isEmpty() ? null : r;
    }

    public synchronized void clear() {
        ones.clear();
        seq = got = link = 0;
        run = "";
        theirs = false;
    }

    // ------------------------------------------------------------ 自己读的

    private synchronized void put(String k, Object v, long at, boolean own) {
        One o = ones.get(k);
        if (o == null) ones.put(k, o = new One());
        o.v = v;
        o.at = at;
        o.own = own;
    }

    @Override public void num(Sig s, double v, String src, long at) { put(s.key, v, at, true); }
    @Override public void text(Sig s, String v, String src, long at) { put(s.key, v, at, true); }
    @Override public void live(String k, Object v, long at, boolean own) { put(k, v, at, true); }
    @Override public synchronized void drop(String k) { ones.remove(k); }
    @Override public void none(String k, long at) { drop(k); }

    // ------------------------------------------------------------ 座舱给的

    /** 该向座舱要第几号以后的。0 是全都要 */
    public synchronized long after() { return seq; }

    /** 座舱的回话。空的是没有新的，也说明它还在。先拆开再上锁：放声音的线程也在看，不能让它等 */
    public void take(String json, long now) {
        Map<String, Object> m = null;
        try { if (!json.isEmpty()) m = Json.parseObj(json); } catch (Json.ParseError e) { /* 这一次当没有新的 */ }
        take(m, now);
    }

    private synchronized void take(Map<String, Object> m, long now) {
        theirs = true;
        got = now;
        if (m == null) return;
        String r = Json.str(m, "run", "");
        boolean all = Boolean.TRUE.equals(m.get("clear"));
        // 它重新启动过：号码是从头数的，这一份不全，下次全都要
        if (!all && !r.equals(run)) { seq = 0; return; }
        if (all) ones.clear();
        run = r;
        seq = (long) Json.num(m, "seq", 0);
        link = (long) Json.num(m, "link", 0);
        for (Map.Entry<String, Object> e : Json.obj(m.get("v")).entrySet()) {
            List<Object> x = Json.arr(e.getValue());
            if (x.size() < 2 || !(x.get(1) instanceof Number)) continue;
            if (x.get(0) == null) ones.remove(e.getKey()); else put(e.getKey(), x.get(0), ((Number) x.get(1)).longValue(), x.size() > 2);
        }
    }

    // ------------------------------------------------------------ 看

    private One one(String k, long now) {
        One o = ones.get(k);
        return o == null || theirs && (now - got > STUCK || !o.own && now - link > LINK) ? null : o;
    }

    /** 现在是多少，没有是 NaN */
    public synchronized double num(What w, long now) {
        One o = one(w.name(), now);
        return o == null || !(o.v instanceof Number) || (w == What.speed || w == What.rpm) && now - o.at > OLD ? Double.NaN : ((Number) o.v).doubleValue();
    }

    /** 多久以前说的，没有就是很久 */
    public synchronized long age(What w, long now) { One o = one(w.name(), now); return o == null ? Long.MAX_VALUE : Math.max(0, now - o.at); }

    /** 挡位：P、R、N、D、M，前进挡后面跟着第几挡，像 D3。不知道是空的 */
    public synchronized String gear(long now) { One o = one(Sig.GEAR.key, now); return o == null ? "" : String.valueOf(o.v); }

    /** 座舱说的，这一样为什么没有；说不出是空的 */
    public synchronized String why(What w) { One o = ones.get("why"); return o == null ? "" : Json.str(Json.obj(o.v), w.name(), ""); }
}
