package com.cockpitlab.core.sig;

import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.What;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 适配服务的哪个键该问了。只排时间，不碰车机。
 *
 * 1. 同一个键有几条规则，合起来只问一次。
 * 2. 一个一个匀开问，加起来一秒最多十次。排不下的时候，只有这里才有的照原来的快慢，别的放慢。
 * 3. 日志里也有的（spare）慢慢问，只拿来比；日志断了才照原来的快慢。
 * 4. 没核对过的（try）要有人看才问。
 * 5. 车主照着提示核对数据时，开关、门窗、挡位这些一样快，不到两秒一轮，赶在他做下一步之前；慢慢变的往后放。
 */
public final class KeyPlan {
    /** 给谁看：只有投着的画面；样样都有人看；车主正照着提示，把每样东西开一次关一次 */
    public static final int SHOWN = 0, ALL = 1, CHECK = 2;
    /** 两次之间最少隔多久 */
    private static final long GAP = 100;
    /** 日志里也有的，隔这么久问一次；日志里刚变过，马上问，接着这么长时间里照原来的快慢问，差不多同时的两个数才好比 */
    private static final long SPARE = 20000, LIVELY = 10000;
    /** 核对数据时：会动的多久一轮；慢慢变的、提示里没有的（IDLE），隔这么久 */
    private static final long ROUND = 1500, LATER = 20000;
    private static final Set<What> IDLE = EnumSet.of(What.ignition, What.ready, What.gearNo);
    /** 还没问过的，当成晚了这么多：排在到点的前面，只让着到点的要紧的 */
    private static final double NEW = 2.9;
    /** 三轮没有回答就收回，最少等这么久 */
    private static final long OLD = 6000;
    /** 问这个键车机报错，隔这么久再试 */
    private static final long ODD = 60000;
    private static final long NEVER = Long.MIN_VALUE / 2;

    /** 一个键，和要从它的回答里取数的几条规则 */
    public static final class Ask {
        public final String key;
        final List<Rule> rules = new ArrayList<Rule>();
        /** 上次问、上次有回答是什么时候。pace 是现在几毫秒问一次，was 是上次有回答那时候的 */
        private long at = NEVER, heard = NEVER, pace, was, lively = NEVER;
        private final Map<Rule, Object> seen = new LinkedHashMap<Rule, Object>();
        private String last;
        private int n, bad;
        /** 有只有这里才有、核对过的；有核对数据时会动的 */
        private boolean main, moves;

        Ask(String key) { this.key = key; }

        /** 排不下的时候，要不要紧 */
        private boolean first(int who) { return who == CHECK ? moves : main; }
    }

    private final List<Ask> asks = new ArrayList<Ask>();
    private final Ask hello;
    /** 日志里有的、核对过的 */
    private final Set<What> told = new HashSet<What>();
    private long asked = NEVER;

    /** first 是头一句要问的，规则里没有它也问 */
    public KeyPlan(CarFile car, String first) {
        for (Rule r : car.lines) if (!r.guess) told.add(r.what);
        Map<String, Ask> m = new LinkedHashMap<String, Ask>();
        m.put(first, hello = new Ask(first));
        // 刚接上时都没问过，先问只有这里才有的
        for (int k = 0; k < 3; k++)
            for (Rule r : car.keys) {
                if (k != (r.guess ? 2 : r.spare ? 1 : 0)) continue;
                if (!m.containsKey(r.key)) m.put(r.key, new Ask(r.key));
                m.get(r.key).rules.add(r);
                if (k == 0) m.get(r.key).main = true;
                if (moves(r)) m.get(r.key).moves = true;
            }
        asks.addAll(m.values());
    }

    Ask hello() { return hello; }

    /** 日志也会说，这里只是后备。日志里那条还没核对过的，不算会说 */
    private boolean spare(Rule r) { return r.spare && !r.guess && told.contains(r.what); }

    /** 核对数据时，照着提示做会让它变 */
    private static boolean moves(Rule r) { return r.what.near == 0 && !IDLE.contains(r.what); }

    /** 现在几毫秒问一次，0 是用不着问。几条规则照要得最勤的那条 */
    private long pace(Ask a, long now, boolean log, int who) {
        long ms = 0;
        for (Rule r : a.rules) {
            if (r.guess && who == SHOWN) continue;
            long x = who == CHECK ? moves(r) ? ROUND : Math.max(LATER, r.every)
                    : log && spare(r) && now - a.lively > LIVELY ? Math.max(SPARE, r.every) : r.every;
            if (ms == 0 || x < ms) ms = x;
        }
        return ms > 0 && a.bad > 0 ? Math.max(ODD, ms) : ms;
    }

    /** 现在该问的那个，没有就是 null。log 是日志还在走，who 是给谁看。拖得久的先问，要紧的再往前排 */
    public synchronized Ask next(long now, boolean log, int who) {
        // 要紧的、别的，各占掉一秒十次里的几成
        double first = 0, rest = 0;
        for (Ask a : asks) {
            a.pace = pace(a, now, log, who);
            if (a.pace > 0) if (a.first(who)) first += (double) GAP / a.pace; else rest += (double) GAP / a.pace;
        }
        // 要紧的自己就占掉八成，那就一起放慢
        boolean even = first > 0.8;
        double load = first + rest, slow = Math.max(1, even ? load : rest / (1 - first)), most = 0;
        Ask best = null;
        for (Ask a : asks) {
            if (a.pace == 0) continue;
            boolean f = a.first(who);
            if (even || !f) a.pace = (long) (a.pace * slow);
            double late = a.at == NEVER ? NEW : (now - a.at) / (double) a.pace;
            if (late < 1) continue;
            if (f) late *= 3;
            if (late > most) { best = a; most = late; }
        }
        if (best == null || now - asked < (best.at == NEVER ? GAP : Math.max(GAP, (long) (GAP * 0.7 / load)))) return null;
        asking(best, now);
        return best;
    }

    synchronized void asking(Ask a, long now) { asked = a.at = now; }

    /** 有回答了。odd 是车机说问得不对，头一次这样返回 true */
    public synchronized boolean heard(Ask a, String s, boolean odd, long now) {
        a.last = s;
        a.n++;
        a.bad = odd ? a.bad + 1 : 0;
        a.heard = now;
        a.was = a.pace;
        return a.bad == 1;
    }

    /** 太久没有回答的，它说过的不算数了。每个只说一次 */
    public synchronized List<Rule> stale(long now) {
        List<Rule> l = new ArrayList<Rule>();
        for (Ask a : asks) {
            if (a.heard == NEVER || now - a.heard <= Math.max(OLD, 3 * Math.max(a.pace, a.was))) continue;
            a.heard = NEVER;
            l.addAll(a.rules);
        }
        return l;
    }

    /** 歇过了：说过的都收回了，再开始时都算没问过 */
    synchronized void fresh() { for (Ask a : asks) a.at = a.heard = NEVER; }

    /** 看看日志里变了什么。开关、挡位这些一变就去问，不然两边差着几秒，会被当成说得不一样。一点点变的（里程、油量）不用 */
    public synchronized void look(Live live, long now) {
        for (Ask a : asks) for (Rule r : a.rules) {
            if (!told.contains(r.what) || r.what.near > 0 || r.what.fast) continue;
            Object v = live.get(r.what == What.lever || r.what == What.gearNo ? "gear" : r.what.name()), old = a.seen.get(r);
            if (v == null || v.equals(old)) continue;
            a.seen.put(r, v);
            if (old == null) continue;
            a.lively = now;
            a.at = NEVER;
        }
    }

    /** 读得到、也用得上的有哪几样。日志还在走的时候，后备的不算 */
    public synchronized List<String> names(boolean log) {
        Set<String> l = new LinkedHashSet<String>();
        for (Ask a : asks) for (Rule r : a.rules)
            if (a.heard != NEVER && !r.guess && !(log && spare(r)) && (r.what.words != null ? r.word(a.last) != null : r.num(a.last) != Rule.NONE)) l.add(call(r.what.name));
        return new ArrayList<String>(l);
    }

    /** 左前窗、右后窗都叫车窗 */
    private static String call(String s) { return s.length() != 3 ? s : s.endsWith("窗") ? "车窗" : s.endsWith("门") ? "车门" : s; }

    private static final List<String> PLAIN = Arrays.asList("true", "false", "null", "<null>");

    /** 给报告：每个键答过几次、最后一次原样是什么。不像数的只留开头，长串的字母数字可能是车架号，涂掉；总里程不写 */
    public synchronized Map<String, Object> facts() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (Ask a : asks) {
            String s = a.key.contains("total_odometer") && a.last != null ? "已隐藏" : a.last;
            if (s != null && !PLAIN.contains(s) && !s.matches("[-{}\\d., ]{1,80}")) s = (s.length() > 40 ? s.substring(0, 40) + "…" : s).replaceAll("[A-Z0-9]{6,}", "**");
            m.put(a.key, a.n == 0 ? null : a.n + "：" + s + (a.bad > 0 ? "，报错 " + a.bad + " 次" : ""));
        }
        return m;
    }
}
