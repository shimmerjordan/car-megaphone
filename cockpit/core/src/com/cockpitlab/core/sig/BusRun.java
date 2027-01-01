package com.cockpitlab.core.sig;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cap.Fdb;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 连上一次总线：从问地址到断开。有两条路，同一时刻只走一条，换路的时候数接着算。
 *
 * 信号服务：要哪个订哪个，一接上就说现在是多少，以后变了才说，一秒几条。先走它。
 * 原始报文：变了的全来，一秒两百条，以前就是那样的不说。信号服务用不上、车上限了它一秒只给一次（指针没法看）、采集要整条的时候走它。
 */
final class BusRun implements BusLink.Ear {
    /** 两条路在下面几个数组里的位置：false 是 0，true 是 1 */
    private static final String[] SERVICE = {"fdbus_can_service", "fdbus_mcu_ipc"};
    static final String[] CALL = {"信号服务", "原始报文"};
    /** 名字服务不肯说在哪个端口，就用这台车两次开机都一样的：比名字服务的大几 */
    private static final int[] STEP = {5, 11};
    /** 来了东西歇一下再收，省得一条一条地忙；隔多久看一次该不该换路、断开 */
    private static final long PACE = 30, LOOK = 250;
    /** 连了多久没事才算这条路没事；原始报文多久认不出来、信号服务多久没有回答就算白连；走了多久以后断的不怪这条路 */
    private static final long CALM = 20000, DULL = 8000, MUTE = 2500, SOON = 8000;
    /** 转速没变也要隔这么久说一次：画面两秒没听到就当断了 */
    private static final long AGAIN = 800;
    /** 别的数没变就一秒说一次，变得再快也隔这么久才说 */
    private static final long SAME = 1000, OFTEN = 100;
    /** 标志说无效、写着“没有”，站住多久才当真；认不得的数、只差一格的温度要站住多久 */
    private static final long STAND = 300, STOOD = 2000;
    /** 传感器会在相邻的两格之间来回跳的那些 */
    private static final List<String> STEADY = Arrays.asList("°C", "kPa", "%");
    private static final List<What> WHEELS = Arrays.asList(What.w0, What.w1, What.w2, What.w3);
    static final String ZERO = BusFeed.SRC + "，发动机停着", NOTHING = "连上了，但没有数据";

    /** 一条规则最后来的原始数，和交出去的 */
    private static final class News {
        final Rule r;
        long raw = -1, bits = -1, since;
        /** -1 是没有交过，-2 是说过“没有” */
        long told = -1, toldAt, odd = -1;
        /** 从什么时候起和轮子对不上，0 是对得上 */
        long apart;
        boolean fresh;

        News(Rule r) { this.r = r; }
    }

    private final BusFeed feed;
    private final Cockpit c;
    private final Hub hub;
    private final List<Rule> rules;
    private final Valid valid;
    private final Map<Rule, News> news = new LinkedHashMap<Rule, News>();
    private final List<String> hosts = new ArrayList<String>();
    private final int[] port = new int[2];
    /** 这次走不通的；头一回是什么时候走的；好好走满了一阵 */
    private final boolean[] bad = new boolean[2], calm = new boolean[2];
    private final long[] since = new long[2];
    private final List<String> past = new ArrayList<String>();
    private volatile BusLink link;
    private volatile String why = "没有地址";
    private long looked, second;
    private boolean answered, alone;
    /** 已经从信号服务听过一遍现在是多少 */
    private boolean heard;
    /** 上次看的时候在给谁录 */
    private BusTape taped;

    BusRun(BusFeed feed, Cockpit c, Hub hub) {
        this.feed = feed;
        this.c = c;
        this.hub = hub;
        rules = hub.car().bus;
        valid = new Valid(rules);
        for (Rule r : rules) news.put(r, new News(r));
    }

    /** 一直到用不着了才返回；读不到就抛异常。数由叫它的那边收回 */
    void run() throws IOException {
        Boolean first = way();
        if (first == null) return;
        // 问地址也是连，先记上
        feed.mark(CALL[first ? 1 : 0], first);
        find();
        if (!feed.begin()) return;
        while (feed.mine() && feed.hold() == null) {
            Boolean raw = way();
            if (raw == null) throw new IOException(why);
            walk(raw);
        }
    }

    /** 问名字服务两个服务各在哪个端口，头一个答应的算。别的地址留着，连不上时再试 */
    private void find() throws IOException {
        for (String at : c.busAt()) {
            int k = at.lastIndexOf(':'), base = Integer.parseInt(at.substring(k + 1));
            String host = at.substring(0, k);
            if (!hosts.contains(host)) hosts.add(host);
            if (port[0] > 0) continue;
            try {
                Map<String, Integer> m = Fdb.where(host, base, 1500, SERVICE[1], SERVICE[0]);
                for (int i = 0; i < 2; i++) port[i] = m.containsKey(SERVICE[i]) ? m.get(SERVICE[i]) : base + STEP[i];
                hosts.remove(host);
                hosts.add(0, host);
                c.box.info(BusFeed.LABEL, host + " 上：" + CALL[0] + "端口 " + port[0] + "，" + CALL[1] + "端口 " + port[1] + (m.size() < 2 ? "，没全登记，用的是平时的" : ""));
            } catch (IOException e) {
                why = "连不上";
                c.box.info(BusFeed.LABEL, at + " 连不上：" + e.getMessage());
            }
        }
        if (port[0] == 0) throw new IOException(why);
    }

    /** 这会儿该走哪条：true 是原始报文。都走不了是 null */
    private Boolean way() {
        BusTape t = feed.tape();
        if (t != taped) { taped = t; if (t != null) bad[1] = false; }
        boolean ask = !bad[0] && feed.may(false), raw = !bad[1] && feed.may(true);
        if (!ask || !raw) return ask ? Boolean.FALSE : raw ? Boolean.TRUE : null;
        return heard && (t != null || feed.slow() && c.needed(Needs.BUS));
    }

    /** 走一条路，到该换路、该断开为止。走不通就记下，这次换另一条 */
    private void walk(boolean raw) throws IOException {
        int w = raw ? 1 : 0;
        String end = null;
        link = null;
        looked = c.pf.up() - LOOK;
        feed.mark(CALL[w], raw);
        try {
            BusLink l = link = open(raw);
            valid.link();
            if (since[w] == 0) since[w] = l.from;
            while (feed.mine() && tend(l)) {
                long had = l.n;
                boolean came = l.read();
                feed.heard(l.n - had);
                show(l, c.pf.up());
                if (came) BusFeed.nap(PACE);
            }
        } catch (IOException e) {
            end = QnxFeed.own(e);
            if (end == null) { end = "断开了"; c.box.info(BusFeed.LABEL, "断开：" + e); }
            // 好好走了一阵才断，不是这条路的毛病，从头再来
            if (link != null && link.good() && c.pf.up() - link.from > SOON) throw new IOException(end);
            bad[w] = true;
            why = end;
            if (!raw) feed.missed();
        } finally {
            BusLink l = link;
            if (l != null) {
                l.close();
                synchronized (past) { if (past.size() < 8) past.add(CALL[w] + " " + (c.pf.up() - l.from) / 1000 + " 秒 " + l.n + " 条" + (end == null ? "" : "，" + end)); }
                c.box.step(BusFeed.LABEL, CALL[w] + "断开" + (end == null ? "" : "，" + end) + "。" + Json.write(facts()));
            }
        }
    }

    private BusLink open(boolean raw) throws IOException {
        int p = port[raw ? 1 : 0];
        for (String host : hosts) {
            try { return new BusLink(c, host, p, raw, rules, this); }
            catch (IOException e) { c.box.info(BusFeed.LABEL, host + ":" + p + " 连不上：" + e.getMessage()); }
        }
        throw new IOException("端口 " + p + " 连不上");
    }

    // ------------------------------------------------------------ 收

    @Override public void got(Rule r, long raw, long bits, long now) {
        if (r.what == What.eng && !r.guess && r.good(bits)) valid.engine(r.num(raw), now);
        if (valid.got(r, raw, bits, now)) return;
        News o = news.get(r);
        if (raw != o.raw || bits != o.bits) o.since = now;
        o.raw = raw;
        o.bits = bits;
        o.fresh = true;
    }

    @Override public void frame(int id, byte[] b, int off, int n, long now) {
        BusTape t = feed.tape();
        if (t != null) t.frame(id, b, off, n, now);
    }

    // ------------------------------------------------------------ 每隔一小会儿看看

    /** 还接着走这条路吗。不好用就抛异常 */
    private boolean tend(BusLink l) throws IOException {
        long now = c.pf.up();
        if (now - looked < LOOK) return true;
        looked = now;
        if (l.why != null) throw new IOException(l.why);
        for (int w = 0; w < 2; w++) if (since[w] > 0 && !calm[w] && now - since[w] > CALM) {
            calm[w] = true;
            feed.calm(w == 1, since[1 - w] == 0 || calm[1 - w]);
        }
        if (feed.hold() != null || !feed.may(l.raw)) return false;
        // 日志断了、又来了：记着的都再说一遍，由总台重新定听谁的
        if (alone != feed.alone()) {
            alone = !alone;
            // 后备的这才要用，现在是多少得从信号服务听一遍
            if (alone) heard = false;
            for (News o : news.values()) o.fresh = true;
        }
        if (l.raw) { if (!l.good() && now - l.from > DULL) throw new IOException(l.n == 0 ? NOTHING : "报文的格式不认识"); }
        else ask(l, now);
        if (l.dead(now)) throw new IOException(Valid.DEAD);
        Boolean raw = way();
        if (raw != null && raw != l.raw) return false;
        if (now - second >= 1000) {
            second = now;
            if (l.alive(now) && hub.alive(Rule.Kind.BUS, now)) c.live.beat(now);
        }
        feed.say(state(l), false);
        return true;
    }

    /** 信号服务：把要的都订上，看它回不回答、隔多久才说一次 */
    private void ask(BusLink l, long now) throws IOException {
        List<Rule> want = new ArrayList<Rule>();
        boolean tries = c.needed(Needs.TRY);
        for (Rule r : rules) if (wants(r, tries)) want.add(r);
        l.ask(want);
        if (!l.good() && now - l.from > MUTE) throw new IOException(NOTHING);
        if (l.good() && !answered) { answered = true; feed.answered(); }
        if (l.good() && l.settled(now)) heard = true;
        if (l.lazy()) feed.slowed();
        l.poke(now);
    }

    /** 信号服务上订不订它。发动机状态和一直在变的加速度总要订：一个用来把关，一个用来看总线还在不在 */
    private boolean wants(Rule r, boolean tries) {
        // 没核对过的编号，那边认不认得还不知道，停稳了才问
        if (r.guess) return tries && c.heatingParked();
        if (r.what == What.eng || r.what == What.accel) return true;
        if (Valid.KEYS.contains(r.what)) return c.needed(r.what == What.rpm ? Needs.BUS : need(r.what));
        return !r.spare || alone || tries;
    }

    private static int need(What w) { return Needs.of(w.name()) & Needs.BUS; }

    private String state(BusLink l) {
        if (l.n == 0) return "连上了，还没有数据";
        List<String> names = new ArrayList<String>();
        for (Valid.One o : valid.ones) {
            if (Valid.CLASH.equals(o.why)) return "读到的转速和发动机状态对不上，没有显示";
            if (o.out == o.out && !o.made) add(names, o.r.what == What.pedal ? "油门" : o.r.what == What.torque ? "扭矩" : o.r.what.name);
        }
        for (News o : news.values()) if (o.told >= 0 && !o.r.guess) add(names, o.r.what.name);
        StringBuilder s = new StringBuilder("正常");
        for (int i = 0; i < names.size() && i < 4; i++) s.append(i == 0 ? "：" : "、").append(names.get(i));
        if (names.size() > 4) s.append("等 ").append(names.size()).append(" 项");
        Object no = c.needed(Needs.RPM) ? valid.why().get(What.rpm.name()) : null;
        return no == null ? s.toString() : s + "。转速：" + no;
    }

    private static void add(List<String> l, String s) { if (!l.contains(s)) l.add(s); }

    // ------------------------------------------------------------ 交给画面

    private void show(BusLink l, long now) {
        boolean alive = l.alive(now), tries = c.needed(Needs.TRY);
        Rule e = hub.holds(What.eng);
        Object x = e != null && e.kind == Rule.Kind.LOG ? c.live.get(What.eng.name()) : null;
        valid.look(now, alive, !l.raw, x instanceof Number ? ((Number) x).doubleValue() : Double.NaN, c.live.at(What.eng.name()));
        // 先写原因再收回：反过来的话，有一小会儿既没有数，也不知道为什么
        if (valid.turned()) {
            feed.why(valid.why());
            for (Valid.One o : valid.ones) if (Valid.CLASH.equals(o.why)) feed.once("转速 " + Math.round(o.v) + " 和发动机状态 " + Math.round(valid.state()) + " 对不上，不显示");
        }
        for (Valid.One o : valid.ones) key(o, now);
        for (News o : news.values()) if (o.raw >= 0) pass(o, now, alive, tries);
        BusTape t = feed.tape();
        if (t != null) t.flush(now);
    }

    /** 要把关的四项里的一条 */
    private void key(Valid.One o, long now) {
        if (o.out != o.out || !c.needed(o.need)) {
            if (o.told >= 0) if (Valid.BAD.equals(o.why)) hub.none(o.r, now); else hub.lost(o.r);
            o.told = -1;
            return;
        }
        // 转速在画面上两秒就过期，没变也要再说；别的不用。照发动机状态说的 0 记成第 0 个
        boolean again = o.r.what == What.rpm && now - o.toldAt >= AGAIN;
        long n = o.made ? 0 : o.n;
        if (n == o.told && !again) return;
        if (o.made) hub.still(o.r, 0, ZERO, now); else if (n != o.told) hub.bus(o.r, o.raw, now); else hub.still(o.r, o.v, null, now);
        o.told = n;
        o.toldAt = now;
    }

    /** 别的规则：标志、没有、认不得都照规则写的；温度只差一格的要站住才换 */
    private void pass(News o, long now, boolean alive, boolean tries) {
        Rule r = o.r;
        if (r.guess ? !tries : r.what.fast && !alive) { drop(o); return; }
        if (r.what == What.speed && !r.guess && !rolls(o, now, tries)) return;
        long stood = now - o.since;
        if (!r.good(o.bits)) {
            if (stood >= STAND && o.told != -2) { hub.none(r, now); o.told = -2; }
            return;
        }
        boolean words = r.what.words != null;
        double v = words ? 0 : r.num(o.raw);
        if (v != v || words && r.word(o.raw) == null) {
            // 交过去只是记一笔，看报告时知道车上说了什么
            if (o.raw != o.odd) { o.odd = o.raw; hub.bus(r, o.raw, now); }
            if (stood >= STOOD) drop(o);
            return;
        }
        long wait = v == Rule.NONE ? STAND : o.told >= 0 && Math.abs(o.raw - o.told) == 1 && STEADY.contains(r.what.unit) ? STOOD : 0;
        if (o.raw == o.told ? !o.fresh || now - o.toldAt < SAME : stood < wait || now - o.toldAt < OFTEN) return;
        hub.bus(r, o.raw, now);
        o.told = o.raw;
        o.toldAt = now;
        o.fresh = false;
    }

    /**
     * 车速：日志好好的就不交，除非有人在看“数据”页。信号服务的在车上核对过；原始报文里的位置是照编号算的，没有录到过，
     * 和轮子说的差不多才算，一秒还对不上就收回。打滑时轮子有快有慢，车速在它们中间。
     */
    private boolean rolls(News o, long now, boolean tries) {
        if (!alone && !tries) { drop(o); return false; }
        if (!link.raw) return true;
        double lo = 1e9, hi = -1, v = o.r.num(o.raw);
        boolean any = false;
        for (News w : news.values()) if (WHEELS.contains(w.r.what) && !w.r.guess) {
            any = true;
            double x = w.raw < 0 ? Double.NaN : w.r.num(w.raw);
            if (x == x) { lo = Math.min(lo, x); hi = Math.max(hi, x); }
        }
        if (!any || v != v || v >= lo * 0.9 - 3 && v <= hi * 1.1 + 3) { o.apart = 0; return true; }
        if (o.apart == 0) o.apart = now;
        if (now - o.apart > 1000) {
            if (hi >= 0) feed.once("原始报文里的车速 " + Math.round(v) + " 和轮子说的 " + Math.round(lo) + " 到 " + Math.round(hi) + " 对不上，不显示");
            drop(o);
        }
        return false;
    }

    private void drop(News o) {
        if (o.told >= 0) hub.lost(o.r);
        o.told = -1;
    }

    // ------------------------------------------------------------ 给报告

    Map<String, Object> facts() {
        BusLink l = link;
        Map<String, Object> m = l == null ? Json.map("why", why) : l.facts();
        m.putAll(valid.facts());
        synchronized (past) { if (!past.isEmpty()) m.put("past", new ArrayList<String>(past)); }
        return m;
    }
}
