package com.cockpitlab.core.sig;

import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.Track;
import com.cockpitlab.core.car.What;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 车外日志、车内总线、适配服务，三处读来的原始数都交到这里。先记一笔（{@link Track}），再定听谁的，再拼成画面要的样子。
 *
 * 听谁的：
 * 1. 没核对过的规则只记，不给画面。
 * 2. 主要的排在后备的前面；同是主要的，日志在前，然后是总线、适配服务；同一处的照配置里的先后。排在前面的说了就听。
 * 3. 一直在变的（车速、转速）：前面的停了一小会儿，就听后面的。
 * 4. 变得慢的：日志里变了才写一行，不写就是没变，所以前面的还在就不听后面的。
 *    只有后面那条（日志里的，或者总线上的）变成了别的、前面的过了一会儿还没跟上，才是前面的漏了，改听后面的。
 * 5. 车上说“没有这个数”，就收回，不留旧的。
 *
 * 几个线程都会来，所以都上锁。
 */
public final class Hub {
    /** 交给画面。at 是这个数说的是哪一刻 */
    public interface Out {
        void num(Sig s, double v, String src, long at);
        void text(Sig s, String v, String src, long at);
        /** 只给网页画面用的值。own 是它自己有没有效由这里管，不看日志还在不在走 */
        void live(String k, Object v, long at, boolean own);
        /** 来源断了，收回。油量、里程这些停车也要看的，画面上会留着旧的 */
        void drop(String k);
        /** 车上说没有这个数。旧的也不留 */
        void none(String k, long at);
    }

    /** 三处来源的名字，顺序和 {@link Rule.Kind} 一样 */
    static final String LOG = "QNX", BUS = "总线", KEY = "适配服务";
    private static final String[] SRC = {LOG, BUS, KEY};
    /* 下面几个数照坦克 400 的 16 份录像定，2026 年 11、12 月录的 */
    /**
     * 一直在变的，主要的停了多久就换；换成后备的要多等一会儿。走着的时候 PRO 的车速一般隔 0.05 秒写一次，95% 不到 0.2 秒，最长 0.85 秒；
     * 仪表那几个程序慢几倍，最长 1 秒。
     */
    private static final long QUIET = 400, SPARE = 1200;
    /**
     * 同一件事几个程序都写，前后差不到 CLOSE：挡杆差 0.13 秒，模式 0.03 秒，电源 0.4 秒，最多的是 EV 灯，0.7 秒。
     * 后备的有的先写，等车真的变了主要的才写，最多早 EARLY：M 挡选中的挡早 1.3 到 2 秒。
     */
    private static final long CLOSE = 1500, EARLY = 2500;
    /** 转向灯灭了这么久还没再亮，才算关了。实车一亮一灭共 0.71 秒 */
    private static final long TURN_HOLD = 900;
    /** 两边的灯先后差不到这么久，就是一起亮的 */
    private static final long TOGETHER = 100;
    /** 电流这么久没有新的，乘出来的功率就不算数了。走着最长隔 2 秒；停着能 32 秒不变，PRO 这时还在写别的 */
    private static final long POWER_OLD = 60000;
    /** 动力表的指针停在一个不是零的数上，超过这么久就不信了。走着最长隔 7.9 秒，停着总是零 */
    private static final long OUTPUT_OLD = 10000;
    /** 车自己记的用电，千瓦时，开了电源从零记，每 0.01 写一次 */
    private static final List<What> USED = Arrays.asList(What.acKwh, What.lowKwh, What.outKwh);

    /** 车一停就不再写的：仪表车速和四个轮子 */
    private static final List<What> TURNS = Arrays.asList(What.shown, What.w0, What.w1, What.w2, What.w3);

    /** 一条规则最近说的 */
    private static final class Word {
        final Rule by;
        double v = Double.NaN;
        String w;
        /** none 是说“没有”；bare 是那一行里没有数，对上了就是它 */
        boolean none, bare;
        /** 不是量出来的，是照别的定下来的：给人看的来源写它。量出来的是 null */
        String how;
        /** 什么时候说的；从什么时候起说的就是这个。看旧日志的时候先记写下的时刻，不知道是 -1 */
        long at = -1, since = -1;

        Word(Rule by) { this.by = by; }

        void say(double raw, double v, String w, long t) {
            if (none || (w != null ? !w.equals(this.w) : v != this.v)) since = t;
            bare = raw != raw;
            none = v == Rule.NONE;
            this.v = v;
            this.w = w;
            how = null;
            at = t;
        }
    }

    /** 和 {@link Sig} 同名的那些，走带保质期的那张表 */
    private static final Map<What, Sig> SIGS = new EnumMap<What, Sig>(What.class);
    static { for (What w : What.values()) { Sig s = Sig.of(w.name()); if (s != null) SIGS.put(w, s); } }

    private final Track track;
    private final Out out;
    /** 每样东西有哪几条规则，排在前面的在前。没核对过的不在里面 */
    private final Map<What, List<Rule>> rules = new EnumMap<What, List<Rule>>(What.class);
    /** 每条规则最近说的，按 {@link Rule#no} 放；past 是正在看的旧日志里的，看完再一起定 */
    private final Word[] said, past;
    /** 每样东西现在听的是哪一句 */
    private final Map<What, Word> ones = new EnumMap<What, Word>(What.class);
    /** 日志重新接上、还没看完旧的：这几样画面上还是断开以前的 */
    private final Set<What> left = EnumSet.noneOf(What.class);
    private final List<double[]> used = new ArrayList<double[]>();
    /** 三处各接着没有；正跟着读的是哪几个程序，null 是全部 */
    private final boolean[] on = new boolean[SRC.length];
    private Set<String> progs;
    /** 平时一直跟着的那几个程序 */
    private final Set<String> steady;

    private int turn, lamps;
    /** read 是这次接上以后，旧日志看完了 */
    private boolean hasTurn, drove, settled, read;
    private long lampL, lampR, leverAt;

    public Hub(Track track, Out out) {
        this.track = track;
        this.out = out;
        steady = new HashSet<String>(track.car().follow);
        List<Rule> all = track.car().all();
        said = new Word[all.size()];
        past = new Word[all.size()];
        for (What w : What.values()) rules.put(w, new ArrayList<Rule>());
        for (int k = 0; k < SRC.length * 2; k++) for (Rule r : all) if (!r.guess && rank(r) == k) rules.get(r.what).add(r);
        quiet();
    }

    public CarFile car() { return track.car(); }

    private void quiet() {
        turn = lamps = 0;
        hasTurn = settled = false;
        lampL = lampR = leverAt = -100000;
    }

    // ------------------------------------------------------------ 来源接上、断开

    /** 这一处接上了。以前听到的不能再拿来比 */
    public synchronized void on(Rule.Kind k) {
        on[k.ordinal()] = true;
        if (k == Rule.Kind.LOG) read = false;
        track.forget(k);
    }

    /** 这一处断了，多半马上接回来：说过的先留着，别处再说就听别处的 */
    public synchronized void away(Rule.Kind k) {
        on[k.ordinal()] = false;
        track.forget(k);
    }

    /** 这一处断了，它说过的都收回 */
    public synchronized void off(Rule.Kind k) {
        away(k);
        for (Rule r : car().all()) if (r.kind == k) said[r.no] = null;
        for (What w : What.values()) if (by(w) == k) pass(w, true);
        if (k != Rule.Kind.LOG) return;
        hide();
        clear();
    }

    /** 现在跟着读哪几个程序的日志，null 是全部。不再跟的那几个说过的，要是还有别的程序会说就留着，没有人会说了就收回 */
    public synchronized void hears(Collection<String> names) {
        progs = names == null ? null : new HashSet<String>(names);
        if (progs == null) return;
        for (What w : What.values()) {
            if (by(w) != Rule.Kind.LOG || there(ones.get(w).by)) continue;
            pass(w, !covered(w));
        }
    }

    /** 跟着读的程序里有会写它的：没写就是没变，所以不再跟的那几个说过的还算数 */
    private boolean covered(What w) {
        for (Rule r : rules.get(w)) if (r.kind == Rule.Kind.LOG && (progs == null || progs.contains(r.prog))) return true;
        return false;
    }

    /** 说它的那一处不在了。别处说的也是这个，就改听别处的，画面不用动；没有的话，gone 就收回 */
    private void pass(What w, boolean gone) {
        Word o = ones.get(w), x = other(w, o);
        if (x != null && agree(x, o)) ones.put(w, x);
        else if (gone && x != null) listen(x, o.w, x.at);
        else if (gone) drop(w);
    }

    /** 不听 o 了，还有谁能说。总线上的变了就来，最后说的就是现在的样子；适配服务隔很久才问一次，日志里不再跟的那几个，说的和 o 一样才算 */
    private Word other(What w, Word o) {
        Word bus = null, log = null;
        for (Rule r : rules.get(w)) {
            Word x = said[r.no];
            if (x == null || x == o) continue;
            boolean same = o != null && agree(x, o);
            if (!there(r)) { if (log == null && same && o.by.kind != Rule.Kind.LOG && r.kind == Rule.Kind.LOG && on[0] && covered(w)) log = x; continue; }
            if (same) return x;
            if (bus == null && r.kind == Rule.Kind.BUS && !w.fast) bus = x;
        }
        return log != null ? log : bus;
    }

    private Rule.Kind by(What w) { Word o = ones.get(w); return o == null ? null : o.by.kind; }

    /** 日志接着，旧的也看完了，却没说过它：胎压这些很久才写一次，车上留着的日志里多半没有。总线上有的就去问现在是多少 */
    synchronized boolean lacks(What w) { return on[0] && read && !w.fast && (by(w) == null || by(w) == Rule.Kind.BUS); }

    private void drop(What w) {
        ones.remove(w);
        left.remove(w);
        shown(w, false, 0);
    }

    /** 它还在说话没有：那一处断了，或者那个程序已经不跟着读了，就不在 */
    private boolean there(Rule r) { return on[r.kind.ordinal()] && (r.kind != Rule.Kind.LOG || progs == null || progs.contains(r.prog)); }

    // ------------------------------------------------------------ 收

    /**
     * 日志里的一行对上了 r。x 是 {@link com.cockpitlab.core.car.Line#read} 交出来的四个数，stamp 是这一行自己写着的时刻。
     * old 是从旧日志里看来的：先攒着，等 {@link #caughtUp}。返回 true 是认得，不一定用上了
     */
    public synchronized boolean log(Rule r, double[] x, long stamp, long now, boolean old) {
        if (!on[0] || !r.fits(x)) return false;
        return r.what.words != null ? word(r, x[0], r.word(x), stamp, now, old) : num(r, x[0], r.num(x), stamp, now, old);
    }

    /** 总线上的一个原始数。算不算数（旁边的标志、要不要等一会儿）由来源先判断好 */
    public synchronized boolean bus(Rule r, long raw, long now) { return on[1] && (r.what.words != null ? word(r, raw, r.word(raw), -1, now, false) : num(r, raw, r.num(raw), -1, now, false)); }

    /** 总线上没有新的一条，可这个数还算数：没变，或者是照发动机状态定下来的（how 写明怎么来的）。不算又听到一次 */
    public synchronized void still(Rule r, double v, String how, long now) {
        if (!on[1]) return;
        Word x = said[r.no];
        if (x == null) said[r.no] = x = new Word(r);
        x.say(v, v, null, now);
        x.how = how;
        if (heed(x, ones.get(r.what), now)) listen(x, null, now);
    }

    /** 总线上的这个数不再给了：停发了，或者没有人要。不是车上说没有 */
    public synchronized void lost(Rule r) {
        said[r.no] = null;
        if (by(r.what) == r.kind && ones.get(r.what).by == r) pass(r.what, true);
    }

    /** 适配服务的一个回答 */
    public synchronized boolean key(Rule r, String answer, long now) {
        if (!on[2]) return false;
        double raw = r.raw(answer), x = raw == Rule.NONE ? Double.NaN : raw;
        if (r.what.words == null) return num(r, x, r.num(answer), -1, now, false);
        String w = r.word(answer);
        if (w == null) { none(r, now); return false; }
        return word(r, x, w, -1, now, false);
    }

    private boolean num(Rule r, double raw, double v, long stamp, long now, boolean old) {
        if (v != v) return odd(r, raw, stamp, now, old);
        if (v == Rule.NONE) { none(r, raw, stamp, now, old); return true; }
        track.hit(r, raw, v, now, old);
        if (r.guess) return true;
        if (r.what == What.speed && v > 1 && r.kind == Rule.Kind.LOG && steady.contains(r.prog)) drove = true;
        if (old) keep(r, raw, v, null, stamp); else take(r, raw, v, null, now);
        return true;
    }

    private boolean word(Rule r, double raw, String w, long stamp, long now, boolean old) {
        if (w == null) return odd(r, raw, stamp, now, old);
        track.word(r, raw, w, now, old);
        if (r.guess) return true;
        if (old) keep(r, raw, Double.NaN, w, stamp); else take(r, raw, Double.NaN, w, now);
        return true;
    }

    /** 不认识的数。变得慢的，车上写了一行就是变了，原来的不能再留；一直在变的，就当没有这一行 */
    private boolean odd(Rule r, double raw, long stamp, long now, boolean old) {
        track.bad(r, raw);
        if (!r.what.fast) none(r, raw, stamp, now, old);
        return false;
    }

    private void none(Rule r, double raw, long stamp, long now, boolean old) {
        if (!old) { none(r, now); return; }
        track.none(r, now);
        keep(r, raw, Rule.NONE, null, stamp);
    }

    /**
     * 车上说没有这个数，或者来源判断它不算数。正听着它，或者听着同一个程序的另一条，就收回。
     * 还没有人说过也要说一声，免得上次存下的一直摆着。
     */
    public synchronized void none(Rule r, long now) {
        track.none(r, now);
        if (r.guess) return;
        Word o = ones.get(r.what);
        boolean log = r.kind == Rule.Kind.LOG;
        said[r.no] = null;
        if (log) for (Rule q : rules.get(r.what)) if (r.prog.equals(q.prog)) said[q.no] = null;
        if (o == null ? log && !r.spare : o.by == r || log && r.prog.equals(o.by.prog)) none(r.what, now);
    }

    private void none(What w, long now) {
        ones.remove(w);
        left.remove(w);
        Word x = other(w, null);
        if (x != null) listen(x, null, now); else shown(w, true, now);
    }

    private static int rank(Rule r) { return (r.spare ? SRC.length : 0) + r.kind.ordinal(); }

    /** a 排在 b 后面。同一个程序里没有数的那几条（360 看哪边）不分先后，谁后说听谁的 */
    private static boolean behind(Word a, Word b) {
        if (a.bare && b.bare && a.by.kind == Rule.Kind.LOG && a.by.prog.equals(b.by.prog)) return false;
        int i = rank(a.by), k = rank(b.by);
        return i > k || i == k && a.by.no > b.by.no;
    }

    /** 说的是一回事：一样，或者只是有一边去掉了小数 */
    private static boolean agree(Word a, Word b) { return a.w != null || b.w != null ? a.w != null && a.w.equals(b.w) : a.v == b.v || rough(a.v, b.v) || rough(b.v, a.v); }

    private static boolean rough(double a, double b) { return a == Math.rint(a) && (a == Math.floor(b) || a == Math.rint(b)); }

    /** 现在听着 o，x 刚说了一句，要不要改听 x */
    private boolean heed(Word x, Word o, long now) {
        if (o == null || o == x || !there(o.by) || !behind(x, o)) return true;
        return x.by.what.fast ? now - o.at > (x.by.spare ? SPARE : QUIET) : ahead(x, o, now);
    }

    /** 变得慢的，排在后面的 x 已经变了，o 还没跟上：o 变的那一行没听到。后备的有的写得早，要多等一会儿 */
    private static boolean ahead(Word x, Word o, long now) {
        // 总线上变了就来，不会漏，后备的也算；但要站住一会儿，差得也够多
        if (x.by.kind == Rule.Kind.BUS && o.by.kind == Rule.Kind.LOG) return x.since > o.at && now - x.since > CLOSE && !agree(x, o) && (x.w != null || !x.by.what.same(x.v, o.v));
        return x.by.kind == o.by.kind && x.since > o.at && now - o.at > CLOSE && !agree(x, o) && (o.by.spare || !x.by.spare || now - x.since > EARLY);
    }

    private void take(Rule r, double raw, double v, String w, long now) {
        Word o = ones.get(r.what), x = said[r.no];
        String was = o == null ? null : o.w;
        if (x == null) said[r.no] = x = new Word(r);
        x.say(raw, v, w, now);
        if (heed(x, o, now)) listen(x, was, now);
    }

    /** 听 x 的。was 是原来那句，不是文字的没有 */
    private void listen(Word x, String was, long now) {
        What w = x.by.what;
        ones.put(w, x);
        left.remove(w);
        if (w == What.lever && !x.w.equals(was)) {
            leverAt = now;
            // 换了挡杆，过半秒才写第几挡。上次前进时的不能带过来
            if (was != null && (!forward(was) || !forward(x.w))) forget(What.gearNo);
        }
        show(w, now);
        if (!settled && known(What.lever) && known(What.ignition) && known(What.speed)) settled = true;
    }

    private static boolean forward(String g) { return "D".equals(g) || "M".equals(g); }

    private void forget(What w) {
        ones.remove(w);
        for (Rule r : rules.get(w)) said[r.no] = null;
    }

    // ------------------------------------------------------------ 旧日志

    /** 先后看写下的时刻，不看来的先后。只认新写下的那些（灯、轮速）不攒 */
    private void keep(Rule r, double raw, double v, String w, long stamp) {
        if (r.guess) return;
        if (USED.contains(r.what)) { if (v != Rule.NONE) step(USED.indexOf(r.what), v, stamp); return; }
        if (renews(r.what)) return;
        Word x = past[r.no];
        if (x == null) past[r.no] = x = new Word(r);
        if (x.at < 0 || stamp >= 0 && !LogClock.after(x.at, stamp)) x.say(raw, v, w, stamp);
    }

    /** 只认新写下的。动力表的指针例外：停着时一直是 0，不会再写 */
    private static boolean renews(What w) { return w.fresh && w != What.output; }

    /** 同一份日志可能看两遍，看过的不再记 */
    private void step(int i, double v, long stamp) {
        for (int k = used.size() - 1; k >= 0; k--) {
            double[] a = used.get(k);
            if (a[0] != i) continue;
            if (stamp >= 0 && a[2] >= 0 && !LogClock.after(stamp, (long) a[2])) return;
            break;
        }
        used.add(new double[]{i, v, stamp});
    }

    /**
     * 旧日志看完了。newest 是见过的最新一行写下的时刻，whole 是断开这一阵一行都没漏的那几个程序。
     * 每条规则最后说的就是现在的样子，时刻照写下的算。旧日志里没说的，它那个程序一行都没漏，就还是断开以前那样；漏了就不知道了，收回。
     * 车速不一样：最后报的是 0，那就是停着，后来动过的话后面还会有别的；不是 0 的不算数，等新的。
     */
    public synchronized void caughtUp(long newest, long now, Collection<String> whole) {
        read = true;
        Word go = null;
        for (Rule r : car().lines) {
            Word x = past[r.no];
            past[r.no] = null;
            if (x != null) { x.at = ago(x.at, newest, now); x.since = ago(x.since, newest, now); }
            else if (whole.contains(r.prog) && !renews(r.what)) x = said[r.no];
            said[r.no] = x;
            if (r.what == What.speed && x != null && (go == null || x.at >= go.at)) go = x;
        }
        List<What> got = new ArrayList<What>();
        for (What w : What.values()) if (w != What.speed && settle(w, now)) got.add(w);
        Word g = ones.get(What.lever);
        if (g != null && g.by.kind == Rule.Kind.LOG) leverAt = g.since;
        if (go != null && go.v < 0.2 && g != null && heed(go, ones.get(What.speed), now)) { ones.put(What.speed, go); got.add(What.speed); }
        left.removeAll(got);
        hide();
        for (What w : got) if (known(w)) show(w, now);
        settled = g != null && known(What.ignition) && go != null;
    }

    /** 从各条规则最后说的里面挑一句，要改听它的返回 true */
    private boolean settle(What w, long now) {
        boolean no = false;
        Word b = null, o = ones.get(w);
        for (Rule r : rules.get(w)) {
            Word n = said[r.no];
            if (n == null || !n.none) continue;
            no |= !r.spare;
            // 说过“没有”，同一个程序早先说的就不算了
            for (Rule q : rules.get(w)) if (said[q.no] != null && r.prog.equals(q.prog) && said[q.no].at <= n.at) said[q.no] = null;
        }
        for (Rule r : rules.get(w)) {
            Word x = said[r.no];
            if (x != null && r.kind == Rule.Kind.LOG && (b == null || (behind(x, b) ? ahead(x, b, now) : x.at >= b.at))) b = x;
        }
        if (b == null && o == null) {
            b = other(w, null);
            if (b == null && no) none(w, now);
        }
        if (b == null || !heed(b, o, now)) return false;
        ones.put(w, b);
        return true;
    }

    private static long ago(long stamp, long newest, long now) { return stamp < 0 ? 1 : newest < 0 || !LogClock.after(newest, stamp) ? now : Math.max(1, now - (newest - stamp)); }

    /** 旧日志里用电的每一跳各在多少秒以前：{acKwh: [[千瓦时, 秒], …]}。给 {@link Energy} 用 */
    private void steps(long t, long now) {
        Map<String, List<Object>> m = new LinkedHashMap<String, List<Object>>();
        double[] last = {Double.NaN, Double.NaN, Double.NaN};
        for (double[] a : used) {
            int i = (int) a[0];
            last[i] = a[1];
            if (a[2] < 0 || a[2] > t) continue;
            String k = USED.get(i).name();
            if (!m.containsKey(k)) m.put(k, new ArrayList<Object>());
            m.get(k).add(Arrays.<Object>asList(a[1], (t - a[2]) / 1000));
        }
        used.clear();
        out.live("steps", m, now, false);
        for (int i = 0; i < last.length; i++) if (last[i] == last[i]) out.live(USED.get(i).name(), last[i], now, false);
    }

    // ------------------------------------------------------------ 拼成画面要的样子

    private boolean known(What w) { return ones.get(w) != null; }

    private double num(What w) { Word o = ones.get(w); return o == null ? Double.NaN : o.v; }

    private String src(What w) { Word o = ones.get(w); return o == null ? SRC[0] : o.how != null ? o.how : SRC[o.by.kind.ordinal()]; }

    /** 停着的时候，轮速传感器也会有零点几 */
    private static double still(double v) { return v < 0.2 ? 0 : v; }

    /** 这样东西有了新的数 */
    private void show(What w, long now) {
        Word o = ones.get(w);
        switch (w) {
            case speed: speed(now); return;
            case lever:
                gear(now);
                // 停着的 0 要等知道了挡位才说，现在可以了
                if (still(num(What.speed)) == 0) speed(now);
                return;
            case gearNo: gear(now); return;
            case volt:
            case amp:
                live(w, o.v, o.at);
                power(now);
                return;
            case steerAbs:
            case steerSide: steer(now); return;
            case lampL:
            case lampR: lamp(w == What.lampL, o.v > 0, now); return;
            case w0: case w1: case w2: case w3: live(w, still(o.v), o.at); return;
            case output: if (stuck(o, now)) return; break;
            default:
        }
        Sig s = SIGS.get(w);
        if (s != null) out.num(s, o.v, src(w), now); else live(w, o.w != null ? (Object) o.w : (Object) o.v, o.at);
    }

    private void live(What w, Object v, long at) { out.live(w.name(), v, at, by(w) != Rule.Kind.LOG); }

    /** 这样东西没有了。said 是车上说没有，不然是来源断了 */
    private void shown(What w, boolean said, long now) {
        String k = w.name();
        switch (w) {
            case lever: k = "gear"; break;
            case gearNo: if (known(What.lever)) gear(now > 0 ? now : ones.get(What.lever).at); return;
            case volt:
            case amp: out.drop("power"); break;
            case steerAbs:
            case steerSide: k = "steer"; break;
            case lampL:
            case lampR:
                lamps = turn = 0;
                hasTurn = false;
                out.drop("blink");
                k = "turn";
                break;
            default:
        }
        if (said) out.none(k, now); else out.drop(k);
    }

    private void speed(long now) {
        Word o = ones.get(What.speed), g = ones.get(What.lever);
        // 挂着 P 不会跑：换挡的那一行没听到，等它再说一遍
        if (o.v > 3 && g != null && "P".equals(g.w) && now - g.at > CLOSE) {
            forget(What.lever);
            settled = false;
            out.drop("gear");
        }
        if (sure()) out.num(Sig.SPEED, still(o.v), src(What.speed), now);
    }

    /** 刚接上、还不知道挡位时，不报 0：没有挡位的 0 会被当成停好了，可等红灯也是 0 */
    private boolean sure() { return settled || known(What.lever) || num(What.speed) >= 1; }

    /** 前进挡后面跟着第几挡 */
    private void gear(long now) {
        Word o = ones.get(What.lever);
        if (o == null) return;
        double n = num(What.gearNo);
        out.text(Sig.GEAR, forward(o.w) && n >= 1 && n <= 9 ? o.w + (int) n : o.w, src(What.lever), now);
    }

    /** 页面里往左为正。还不知道往哪边就不报，免得画反；差不多摆正的时候不分左右 */
    private void steer(long now) {
        double a = num(What.steerAbs), side = num(What.steerSide);
        boolean own = by(What.steerAbs) != Rule.Kind.LOG;
        if (a < 0.5) out.live("steer", 0.0, now, own); else if (a == a && side != 0 && side == side) out.live("steer", side * a, now, own);
    }

    /** 电流一变就写。电压停着时几分钟才变一次，所以多旧都行，只要说它的那一处还在：电流变 100 安，电压才差 9 伏，旧的最多差百分之三 */
    private void power(long now) {
        Word u = ones.get(What.volt), i = ones.get(What.amp);
        if (u == null || i == null || now - i.at > POWER_OLD || !there(u.by) && now - u.at > POWER_OLD) return;
        double kw = u.v * i.v / 1000;
        if (kw >= Sig.POWER.min && kw <= Sig.POWER.max) out.num(Sig.POWER, kw, src(What.amp), now);
    }

    private static boolean stuck(Word pointer, long now) { return pointer.v != 0 && now - pointer.at > OUTPUT_OLD; }

    // ------------------------------------------------------------ 转向灯：日志里是灯泡的一亮一灭，这里还原成“开着没有”

    private void lamp(boolean left, boolean lit, long now) {
        hasTurn = true;
        int bit = left ? 2 : 1;
        lamps = lit ? lamps | bit : lamps & ~bit;
        if (lit) { if (left) lampL = now; else lampR = now; }
        // 双闪两边记成同一刻。不然关的时候一边先到时间，另一边会被当成打了一下转向
        if (lit && Math.abs(lampL - lampR) < TOGETHER) lampL = lampR = now;
        out.live("blink", lamps > 0 ? 1.0 : 0.0, now, false);
        turned(now);
    }

    private void turned(long now) {
        int t = (now - lampL < TURN_HOLD ? 2 : 0) | (now - lampR < TURN_HOLD ? 1 : 0);
        if (t == turn) return;
        turn = t;
        out.num(Sig.TURN, t, src(What.lampL), now);
    }

    /** 又来了一行新的日志。灯灭够久了没有、旧日志里的那几跳各是多久以前，都靠它看 */
    public synchronized void beat(String s, long now) {
        if (turn != 0) turned(now);
        long t = used.isEmpty() ? -1 : stamp(s);
        if (t >= 0) steps(t, now);
    }

    public static long stamp(String s) { return LogClock.stamp(s); }

    // ------------------------------------------------------------ 每秒一次

    /**
     * 变得慢的那些，变了才写一行。只要那一处还接着，就替它们再说一遍，免得被当成断了。
     * 走着的车速绝不续：两秒没有新的就该变成“--”。这一处没接着就返回 false。
     */
    public synchronized boolean alive(Rule.Kind k, long now) {
        if (!on[k.ordinal()]) return false;
        for (What w : What.values()) {
            Word o = ones.get(w);
            if (o == null || o.by.kind != k || w.fast) continue;
            Word x = passed(o, now);
            if (x != null) { listen(x, o.w, now); continue; }
            Sig s = SIGS.get(w);
            if (s != null && (w != What.output || !stuck(o, now))) out.num(s, o.v, src(w), now);
        }
        if (by(What.lever) == k) gear(now);
        if (by(What.amp) == k) power(now);
        if (k == Rule.Kind.LOG && hasTurn) { turned(now); out.num(Sig.TURN, turn, src(What.lampL), now); }
        // 仅在确定停稳时续 0，免得等红灯时一闪一闪。停下来最后写一个 0，以后就不写了
        if (by(What.speed) == k && still(num(What.speed)) == 0 && sure()) out.num(Sig.SPEED, 0, src(What.speed), now);
        for (What w : TURNS) if (by(w) == k && still(num(w)) == 0) live(w, 0.0, now);
        return true;
    }

    /** 排在后面的变过了，那时离 o 说话太近，没有换。到现在 o 也没跟上，就换成它 */
    private Word passed(Word o, long now) {
        for (Rule r : rules.get(o.by.what)) {
            Word x = said[r.no];
            if (x != null && x != o && there(r) && behind(x, o) && ahead(x, o, now)) return x;
        }
        return null;
    }

    // ------------------------------------------------------------ 给读日志的那边看

    /** 这个数现在听的是哪一条，没有就是 null */
    public synchronized Rule holds(What w) { Word o = ones.get(w); return o == null ? null : o.by; }

    /** 挡位、车速、电源是不是都有了准信 */
    public synchronized boolean settled() { return settled; }

    /** true 是不再等了，有什么算什么；false 是断过一小会儿，要再听它说一遍 */
    public synchronized void settled(boolean yes) { settled = yes; }

    /** 平时跟着读的那几个程序里，见过谁写跑起来的车速 */
    public synchronized boolean drove() { return drove; }

    /** 这会儿断开一下不要紧：没打灯，也不是刚换过挡 */
    public synchronized boolean calm(long now) { return turn == 0 && lamps == 0 && now - leverAt > 3000; }

    /** 日志重新接：断开的时候什么都可能变过，先不再替它说，等看完旧日志（{@link #caughtUp}）再定。车速自己会过期，这时候多半是定位顶着，不去动它 */
    public synchronized void fresh() {
        for (What w : What.values()) if (by(w) == Rule.Kind.LOG) { ones.remove(w); if (w != What.speed) left.add(w); }
        clear();
    }

    /** 断开很久了：画面上还留着的先收掉 */
    public synchronized void hide() {
        for (What w : left) shown(w, false, 0);
        left.clear();
    }

    private void clear() {
        Arrays.fill(past, null);
        used.clear();
        quiet();
    }
}
