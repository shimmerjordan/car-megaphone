package com.cockpitlab.core.car;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 每条规则听到过什么：几次、最后是多少、多久没有新的，和说同一样东西的另一条对不对得上。给“数据”页和报告用。
 * 几个线程都会来记，所以都上锁；记一次只是几个加法。
 */
public final class Track {
    /** 一直在变的，两边的数最多隔这么久才能比；不常变的，两边都稳住这么久才比 */
    private static final long CLOSE = 400, STEADY = 1500;

    private static final class One {
        long n, turns, bad, none, first, last, turned, gap;
        double v = Double.NaN, raw = Double.NaN, lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        String word;
        /** 是从旧日志里看来的；这次接上以后听到过 */
        boolean old, here;
        int same, off;
        /** 差得最远的那一次：自己的、另一处的 */
        double mine, other, worst;
    }

    private final CarFile car;
    private final List<Rule> rules;
    private final One[] ones;
    private final Map<What, List<Rule>> by = new EnumMap<What, List<Rule>>(What.class);
    private long compared;

    public Track(CarFile car) {
        this.car = car;
        rules = car.all();
        ones = new One[rules.size()];
        for (int i = 0; i < ones.length; i++) ones[i] = new One();
        for (Rule r : rules) {
            if (!by.containsKey(r.what)) by.put(r.what, new ArrayList<Rule>());
            by.get(r.what).add(r);
        }
    }

    public CarFile car() { return car; }

    /** 说了一个数。t 是写下的时刻；old 是从旧日志里看来的 */
    public synchronized void hit(Rule r, double raw, double v, long t, boolean old) { note(r, raw, v, null, t, old); }

    public synchronized void word(Rule r, double raw, String w, long t, boolean old) { note(r, raw, Double.NaN, w, t, old); }

    private void note(Rule r, double raw, double v, String w, long t, boolean old) {
        One o = ones[r.no];
        if (o.n++ == 0) o.first = t;
        else if (!old && !o.old && o.here) o.gap = Math.max(o.gap, t - o.last);
        boolean same = w != null ? w.equals(o.word) : v == o.v;
        if (!same) { o.turned = t; if (o.here) o.turns++; }
        o.v = v;
        o.word = w;
        o.raw = raw;
        o.last = t;
        o.old = old;
        o.here = true;
        if (w == null) { o.lo = Math.min(o.lo, v); o.hi = Math.max(o.hi, v); }
    }

    /** 换算出来不合常理，没有用 */
    public synchronized void bad(Rule r, double raw) { ones[r.no].bad++; if (ones[r.no].n == 0) ones[r.no].raw = raw; }

    /** 车上说没有这个数 */
    public synchronized void none(Rule r, long t) {
        One o = ones[r.no];
        o.none++;
        o.v = Double.NaN;
        o.word = null;
        o.last = o.turned = t;
    }

    /** 断开了，或者重新接上：以前听到的不能再拿来比 */
    public synchronized void forget(Rule.Kind kind) { for (Rule r : rules) if (r.kind == kind) ones[r.no].here = false; }

    /** 每秒一次：同一样东西，几处说的一不一样 */
    public synchronized void compare(long now) {
        if (now - compared < 1000) return;
        compared = now;
        for (List<Rule> l : by.values()) {
            if (l.size() < 2) continue;
            for (int i = 1; i < l.size(); i++) {
                Rule a = null, b = l.get(i);
                for (int k = 0; k < i && a == null; k++) if (ready(l.get(k), now)) a = l.get(k);
                if (a != null && ready(b, now)) compare(a, b, now);
            }
        }
    }

    private boolean ready(Rule r, long now) {
        One o = ones[r.no];
        return o.here && !o.old && (o.word != null || !Double.isNaN(o.v)) && (r.what.fast ? now - o.last < CLOSE : now - o.turned > STEADY);
    }

    private void compare(Rule a, Rule b, long now) {
        One x = ones[a.no], y = ones[b.no];
        if (a.what.fast && Math.abs(x.last - y.last) > CLOSE) return;
        // 后备的有的隔很久才写一次。别处变了以后它还没说过话，不能拿旧话来比
        if (!a.what.fast && (b.spare && y.last < x.turned || a.spare && x.last < y.turned)) return;
        // “有这一行就是它”的几条轮着来，本来就不一样
        if (a.fixed() || b.fixed()) return;
        boolean same = a.what.words != null ? x.word != null && x.word.equals(y.word) : a.what.same(x.v, y.v);
        if (same) y.same++; else y.off++;
        double d = Math.abs(x.v - y.v);
        if (!same && (y.off == 1 || d > y.worst)) { y.worst = d; y.mine = y.v; y.other = x.v; }
    }

    /** 这条规则说的，比了几次一样、几次不一样 */
    public synchronized int same(Rule r) { return ones[r.no].same; }
    public synchronized int off(Rule r) { return ones[r.no].off; }

    /**
     * 给“数据”页：一样东西一项，里面一个来源一行。used 是现在正听着的那几条。
     * [{k, name, unit, yes: 只有是和不是, from: [{at: 来源, id: 规则的记号, v: 现在的数或词, t: 什么时候, n: 几次, use: 正听着, try: 没核对过, spare: 后备, same, off, mine, other, old}]}]
     */
    public synchronized List<Object> rows(Collection<Rule> used) {
        List<Object> all = new ArrayList<Object>();
        for (Map.Entry<What, List<Rule>> e : by.entrySet()) {
            List<Object> from = new ArrayList<Object>();
            for (Rule r : e.getValue()) {
                One o = ones[r.no];
                Map<String, Object> m = Json.map("at", r.from(), "id", r.mark(), "n", o.n);
                if (o.n > 0) { m.put("v", o.word != null ? o.word : Double.isNaN(o.v) ? null : (Object) round(o.v)); m.put("t", o.last); }
                if (used.contains(r)) m.put("use", true);
                if (r.guess) m.put("try", true);
                if (r.spare) m.put("spare", true);
                if (o.old) m.put("old", true);
                if (o.same + o.off > 0) { m.put("same", o.same); m.put("off", o.off); }
                if (o.off > 0 && e.getKey().words == null) { m.put("mine", round(o.mine)); m.put("other", round(o.other)); }
                from.add(m);
            }
            Map<String, Object> q = Json.map("k", e.getKey().name(), "name", e.getKey().name, "unit", e.getKey().unit, "from", from);
            if (e.getKey().yes()) q.put("yes", true);
            all.add(q);
        }
        return all;
    }

    /** 给报告，一条规则一行，没听到过的只列名字：次数/变了几次/最后的原始数/换算的/最小/最大/最长隔几秒/多少秒以前/不合理/说没有/一样/不一样。总里程只写两个来源差多少 */
    public synchronized Map<String, Object> facts(long now) {
        Map<String, Object> heard = new LinkedHashMap<String, Object>();
        List<Object> never = new ArrayList<Object>();
        for (Rule r : rules) {
            One o = ones[r.no];
            String k = r.what.name() + " " + r.from().substring(3) + (r.guess ? " ?" : "");
            if (o.n + o.bad + o.none == 0) { never.add(k); continue; }
            StringBuilder s = new StringBuilder();
            boolean odo = r.what == What.odo;
            s.append(o.n).append('/').append(o.turns).append('/');
            if (odo) s.append("已隐藏///");
            else s.append(say(o.raw)).append('/').append(o.word != null ? o.word : say(o.v)).append('/').append(say(o.lo)).append('/').append(say(o.hi));
            s.append('/').append(o.gap / 1000).append('/').append(o.n == 0 ? "" : "" + (now - o.last) / 1000).append('/').append(o.bad).append('/').append(o.none).append('/').append(o.same).append('/').append(o.off);
            if (o.off > 0 && odo) s.append("，差 ").append(say(round(o.mine - o.other)));
            else if (o.off > 0 && r.what.words == null) s.append("，").append(say(o.mine)).append(" 和 ").append(say(o.other));
            heard.put(heard.containsKey(k) ? k + " #" + r.no : k, s.toString());
        }
        return Json.map("car", car.id, "rev", car.rev, "how", "次数/变几次/原始/换算/最小/最大/最长隔秒/多少秒前/不合理/说没有/和前面的一样/不一样", "heard", heard, "never", never);
    }

    private static double round(double v) { return Math.round(v * 1000) / 1000.0; }

    private static String say(double v) { return Double.isNaN(v) || Double.isInfinite(v) ? "" : v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v) : Double.toString(round(v)); }
}
