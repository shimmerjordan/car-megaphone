package com.cockpitlab.core.sig;

import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 总线上的转速、油门、节气门、扭矩现在算不算数；不算数，是为什么。
 *
 * 1. 旁边的标志说无效、写着“没有”、超出范围的，站住一小会儿才当真：偶尔坏一条，画面不闪。
 * 2. 发动机转着，转速、节气门、扭矩的报文一直在来；一秒半没有新的就是停发了，收回。实车上最久 0.6 秒没有。
 * 3. 发动机停了，那边不再发，最后那个数会留着。所以一说停了转速就是 0，这是照发动机状态说的，不是量出来的；节气门和扭矩没有。
 * 4. 油门踏板踩着不动，几分钟没有下一条也对，只要总线还在走。
 * 5. 转速要和发动机状态对得上，三秒还对不上就不显示：多半是配置里位置写错了。这次连上以后总线自己说的状态不会漏，听它的；
 *    日志里的可能漏了一行，转速是后来才变的，就听转速的。
 */
public final class Valid {
    public static final String NONE = "车上还没发", STILL = "发动机转起来才有", OFF = "发动机停着", BAD = "车上说这个数无效", CLASH = "和发动机状态对不上", STALE = "车上停发了", DEAD = "总线没有动静";
    /** 要把关的四项，页面上也是这几个名字 */
    static final List<What> KEYS = Arrays.asList(What.rpm, What.pedal, What.throttle, What.torque);

    /** 转着的时候多久没有新的就不算。信号服务一秒最多给一次，要等得久些 */
    private static final long SPIN = 1500, SLOW = 2500;
    /** 坏的站住多久才当真；怪数后面多久没有下文就当真；和发动机对不上多久才藏 */
    private static final long STAND = 300, ALONE = 400, PROOF = 3000;

    /** 一条规则最后的样子 */
    static final class One {
        final Rule r;
        /** {@link Needs} 里的哪一位 */
        final int need;
        /** 最后一个算数的：原始的、换算好的、什么时候来的、是第几个 */
        long raw, at, n;
        double v;
        /** 还没当真的怪数，连着来了几个；从什么时候起一直是坏的 */
        private double odd;
        private long oddRaw, oddAt, gone;
        private int odds;
        /** 转速高低换过来是什么时候，一接上就是这样的是 0；从什么时候起和发动机对不上；停下来以前最后那个是第几个 */
        private long since, clashAt, over;
        private Boolean high;
        private boolean clashed;
        /** 判断的结果：没有就是 NaN，why 说为什么。made 是照发动机状态说的，不是收来的 */
        double out = Double.NaN;
        boolean made;
        String why = NONE;
        /** 交给画面的是第几个，上次交是什么时候。由 {@link BusRun} 记 */
        long told = -1, toldAt;

        One(Rule r) { this.r = r; need = Needs.of(r.what.name()) & Needs.BUS; }
    }

    final List<One> ones = new ArrayList<One>();
    /** 别的规则里有的，只是还没核对过 */
    private final List<What> tries = new ArrayList<What>();
    /** 总线上自己说的发动机状态，什么时候说的，是不是这次连上以后说的 */
    private double eng = Double.NaN;
    private long engAt = -1;
    private boolean own;
    /** 现在当它是什么状态 */
    private double state = Double.NaN;
    private int skipped;
    private boolean turned = true;

    public Valid(List<Rule> rules) {
        for (Rule r : rules) if (KEYS.contains(r.what)) if (r.guess) tries.add(r.what); else ones.add(new One(r));
    }

    // ------------------------------------------------------------ 收

    /** 新连上一次：中间漏没漏过不知道 */
    public synchronized void link() { own = false; }

    /** 这条规则归这里管的话，收下一个原始数。bits 是旁边的标志，-1 是没有写 */
    public synchronized boolean got(Rule r, long raw, long bits, long now) {
        for (One o : ones) if (o.r == r) { got(o, raw, bits, now); return true; }
        return false;
    }

    private void got(One o, long raw, long bits, long now) {
        double x = o.r.good(bits) ? o.r.num(raw) : Rule.NONE;
        if (x != x || x == Rule.NONE) { if (o.gone == 0) o.gone = now; return; }
        if (o.r.what == What.rpm && o.n > 0 && far(x, o.v, now - o.at)) {
            // 转速一步跳不了这么多。只有一条的不理，连着几条才是真的
            o.odds = o.odds > 0 && !far(x, o.odd, now - o.oddAt) ? o.odds + 1 : 1;
            o.odd = x;
            o.oddRaw = raw;
            o.oddAt = now;
            if (o.odds == 1) skipped++;
            if (o.odds < 3) return;
        }
        take(o, raw, x, now);
    }

    /** 发动机一毫秒最多变 10 转，再留 500 转的余地 */
    private static boolean far(double a, double b, long ms) { return Math.abs(a - b) > 500 + 10.0 * ms; }

    private static void take(One o, long raw, double x, long now) {
        o.raw = raw;
        o.v = x;
        o.at = now;
        o.n++;
        o.gone = 0;
        o.odds = 0;
        // 三百到四百之间不算换，免得来回跳
        Boolean h = x > 400 ? Boolean.TRUE : x < 300 ? Boolean.FALSE : o.high;
        if (o.high != null && h != o.high) o.since = now;
        o.high = h;
    }

    /** 总线上说的发动机状态：0 停着，1 正在起，2 转着，8 正在停 */
    public synchronized void engine(double x, long now) {
        if (x != x || x == Rule.NONE) return;
        eng = x;
        engAt = now;
        own = true;
    }

    // ------------------------------------------------------------ 判断

    /**
     * 每隔几十毫秒判断一次。alive 是总线还有没有动静，slow 是走的信号服务；后面两个是日志里最后说的发动机状态、哪一刻写的，没有是 NaN。
     * 总线上自己说的更直接，日志里的要新得多才听。
     */
    public synchronized void look(long now, boolean alive, boolean slow, double log, long logAt) {
        long at = engAt;
        boolean sure = own;
        state = alive ? eng : Double.NaN;
        if (log == log && (state != state || logAt > at + 1000)) { state = log; at = logAt; sure = false; }
        for (One o : ones) if (o.r.what == What.rpm) rpm(o, now, alive, slow, at, sure);
        for (One o : ones) if (o.r.what != What.rpm) plain(o, now, alive, slow);
    }

    private void set(One o, double x, boolean made, String why) {
        turned |= why != o.why;
        o.out = x;
        o.made = made;
        o.why = why;
    }

    private void set(One o, String no) { set(o, no == null ? o.v : Double.NaN, false, no); }

    /** 只看这个数自己：能用返回 null */
    private static String bad(One o, long now, boolean alive) {
        if (!alive) return o.n == 0 ? NONE : DEAD;
        return o.gone > 0 && now - o.gone > STAND ? BAD : o.n == 0 ? NONE : null;
    }

    private void rpm(One o, long now, boolean alive, boolean slow, long at, boolean sure) {
        // 变了才有下一条：怪数后面没有下文，它就是现在的数
        if (o.odds > 0 && now - o.oddAt > ALONE) take(o, o.oddRaw, o.odd, o.oddAt);
        String s = bad(o, now, alive);
        boolean fresh = now - o.at <= (slow ? SLOW : SPIN), up = o.high == Boolean.TRUE;
        // 有了这个数以后才说停的，它就过去了：再转起来也不能拿出来用
        if (state == 0 && at >= o.at) o.over = o.n;
        if (s == null && (o.n == o.over || state == 0 && !up)) s = STALE;
        boolean apart = s == null && o.high != null && state == (up ? 0 : 2);
        // 转速是后来才换过来的，那句发动机状态就过时了
        if (apart && !sure && o.since > at && (fresh || !up)) { state = up ? 2 : 0; apart = false; }
        if (s == null && !fresh && (o.v > 0 || state == 2 || state == 0)) { s = STALE; apart = false; }
        if (!apart) o.clashAt = 0; else if (o.clashAt == 0) o.clashAt = now;
        // 认定对不上以后，再来的也不给看，直到有一条对得上
        if (s == null && !apart) o.clashed = false;
        if (apart && (o.clashed || now - o.clashAt >= PROOF)) { s = CLASH; o.clashed = true; }
        if (s != null && s != CLASH && state == 0) set(o, 0, true, OFF);
        else set(o, s == NONE && !(state > 0) ? STILL : s);
    }

    private void plain(One o, long now, boolean alive, boolean slow) {
        String s = bad(o, now, alive);
        if (o.r.what != What.pedal && s != DEAD) {
            if (state == 0) s = OFF;
            else if (s == null && !slow && now - o.at > SPIN) s = STALE;
            else if (s == NONE && !(state > 0)) s = STILL;
        }
        set(o, s);
    }

    // ------------------------------------------------------------ 说

    /** 原因和上次问的时候不一样了 */
    synchronized boolean turned() {
        boolean t = turned;
        turned = false;
        return t;
    }

    /** 没有数的那几项，各是为什么；转速的 0 不是量出来的，也在这里说一声 */
    public synchronized Map<String, Object> why() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (What w : KEYS) {
            One b = null;
            for (One o : ones) if (o.r.what == w && (b == null || b.out != b.out && o.out == o.out)) b = o;
            String s = b != null ? b.why : tries.contains(w) ? "还没核对过" : "这款车的配置里没有";
            if (s != null) m.put(w.name(), s);
        }
        return m;
    }

    synchronized double state() { return state; }

    /** 现在算数的是多少，没有是 NaN。给测试看 */
    public synchronized double num(What w) {
        for (One o : ones) if (o.r.what == w && o.out == o.out) return o.out;
        return Double.NaN;
    }

    /** 给报告：为什么没有、不理了几条怪数、当发动机是什么状态 */
    synchronized Map<String, Object> facts() { return Json.map("no", why(), "skip", skipped, "eng", state == state ? (Object) state : null); }
}
