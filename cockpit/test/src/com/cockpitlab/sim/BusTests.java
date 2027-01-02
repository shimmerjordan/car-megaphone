package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.CarShelf;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.Track;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.BusFeed;
import com.cockpitlab.core.sig.BusHost;
import com.cockpitlab.core.sig.BusNotes;
import com.cockpitlab.core.sig.Hub;
import com.cockpitlab.core.sig.KeyFeed;
import com.cockpitlab.core.sig.Live;
import com.cockpitlab.core.sig.Motion;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.sig.SignalStore;
import com.cockpitlab.core.sig.Valid;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.cockpitlab.sim.T.*;

/** 从车内总线读转速、油门、水温这些：只订阅，读得对，没有的时候说得出为什么 */
final class BusTests {
    private static final String CAR = "tank400-hi4t-2024", ASK = "信号服务", RAW = "原始报文", OFF = "总线，" + Valid.OFF;
    /** 信号服务里的编号，都是在车上订过的 */
    private static final String RPM = "17915648", PEDAL = "6317952", THROTTLE = "40970112", TORQUE = "9313216", COOLANT = "57745280", OIL = "37115776", ENG = "18286576", SOC = "42278784";

    /** 一台接着假总线的车。日志那一边由 tick 顶替 */
    private static final class Rig implements AutoCloseable {
        final FakeBus b = new FakeBus();
        final Map<String, Double> car = new ConcurrentHashMap<>(Map.of("rpm", 812.5, "pedal", 12.6, "throttle", 7.1, "torque", 23.0, "steer", -37.4, "dH", 0.0));
        final Sim s;
        volatile boolean log = true, open = true;
        volatile String gear = "P";
        /** 日志里说的。eng 是 NaN 就是没说过 */
        volatile double speed, ign = 4, eng = Double.NaN;
        /** 卫星说的车速，NaN 是没有 */
        volatile double gps = Double.NaN;
        private Hub hub;
        private boolean on;
        private double said;
        private long beat;
        /** 这台电脑自己上次卡住是什么时候 */
        private volatile long stuck = System.nanoTime() - 60_000_000_000L;

        Rig(Consumer<Rig> first) throws Exception {
            b.car = k -> car.getOrDefault(k, Double.NaN);
            b.every = 0;
            s = new Sim(tmp(), UiTests.SCREENS);
            s.machine.bus = List.of(b.address());
            first.accept(this);
            s.start();
            Thread t = new Thread(() -> {
                for (long was = System.nanoTime(), now; open; was = now) {
                    tick();
                    try { Thread.sleep(50); } catch (InterruptedException e) { return; }
                    now = System.nanoTime();
                    if (now - was > 400_000_000L) stuck = now;
                }
            }, "rig");
            t.setDaemon(true);
            t.start();
        }

        Cockpit c() { return s.app(); }

        /** 拨时钟、等的时候测试自己也来写：光靠那条线程，这台电脑一忙它轮不上，挡位就过期了 */
        private synchronized void tick() {
            Cockpit c = c();
            if (c == null) return;
            if (c.hub() != hub || on != log) {
                hub = c.hub();
                on = log;
                said = Double.NaN;
                if (on) hub.on(Rule.Kind.LOG); else hub.off(Rule.Kind.LOG);
            }
            if (gps == gps) c.feed(Sig.SPEED, gps, "定位", 5);
            if (!on) return;
            long now = c.pf.up();
            c.live.alive(now);
            c.feed(Sig.SPEED, speed, "t", 99);
            c.feedText(Sig.GEAR, gear, "t", 99);
            c.feed(Sig.IGNITION, ign, "t", 99);
            if (now - beat >= 1000) hub.alive(Rule.Kind.LOG, beat = now);
            // 日志里变了才写一行
            if (eng == eng && eng != said) new QnxParser(hub).feed("Dec 29 18:31:07.260                    PRO.1654907                  PRO      0  broadcast 4915229,0 " + (int) (said = eng) + " ;  ", now, false);
        }

        /** 时间过去这么久，日志和总线一直在走 */
        void pass(long ms) throws Exception { pass(ms, 900); }
        /** step 是一下走多少。没连着总线的时候可以走得快些 */
        void pass(long ms, long step) throws Exception { for (; ms > 0; ms -= step) { s.machine.advance(Math.min(ms, step)); tick(); Thread.sleep(80); } }

        /** 时间一直走到这件事成了。机器卡一下就会断开重连，从头数起，所以不能定死走多久 */
        void until(String what, Callable<Boolean> x) throws Exception {
            for (int i = 0; i < 90 && !x.call(); i++) pass(900);
            await(what, 3000, x);
        }

        /** 等到成立，没等到就说说现在是什么样 */
        void await(String what, long ms, Callable<Boolean> x) throws Exception {
            try { T.await(what, ms, () -> { tick(); return x.call(); }); }
            catch (AssertionError e) {
                // 等的时候这台电脑卡住了，时间到了其实没看过几眼：再看一次
                Thread.sleep(300);
                if (x.call()) return;
                throw new AssertionError(e.getMessage() + "，现在是“" + state() + "” 转速 " + rpm() + " " + c().live.get("why") + " " + Json.write(c().bus.facts()));
            }
        }

        /** ms 毫秒里一直成立。这台电脑自己卡住的时候总线也跟着停，收回是对的，那就重新看 */
        void stays(String what, long ms, BooleanSupplier x) throws Exception {
            for (int i = 0; ; i++) {
                long end = System.nanoTime() + ms * 1000000;
                while (System.nanoTime() < end && x.getAsBoolean()) Thread.sleep(20);
                if (System.nanoTime() >= end) return;
                String now = "现在是“" + state() + "” 转速 " + rpm() + " " + c().live.get("why");
                Thread.sleep(100);
                if (i > 3 || System.nanoTime() - stuck > 3_000_000_000L) throw new AssertionError(what + " 没有一直成立，" + now);
                await(what, 5000, x::getAsBoolean);
            }
        }

        /** 适配服务也接着，一直有回答 */
        void keys() {
            FakeKeys k = new FakeKeys();
            k.car = x -> x.equals(KeyFeed.HELLO) ? "2" : x.equals("car.basic.window_status") ? "{1,9,1,1}" : "<null>";
            s.keys(k);
        }
        String keysSay() { Cockpit.Src x = c().sources().get(KeyFeed.LABEL); return x == null ? "" : x.state; }
        /** 开到这么快，四个轮子一起 */
        void go(double v) { for (String k : new String[]{"speed", "w0", "w1", "w2", "w3"}) car.put(k, v); }
        /** 车速还没核对过，车主在“数据”页上点了“对”才用 */
        void sure() {
            Rule x = c().car().bus.stream().filter(y -> y.what == What.speed).findFirst().orElseThrow();
            eq(null, Json.parseObj(new PageApi(c()).call(Json.write(Json.map("act", "spec", "do", "say", "id", x.mark(), "on", true)))).get("error"));
        }
        double speed() { return c().truth.num(Sig.SPEED, c().pf.up()); }
        String gear() { return c().truth.text(Sig.GEAR, c().pf.up()); }
        double rpm() { return c().truth.num(Sig.RPM, c().pf.up()); }
        /** 转速写着是从哪来的 */
        String src() { SignalStore.Val v = c().truth.last(Sig.RPM); return v == null ? null : v.src; }
        double live(String k) { return c().live.get(k) instanceof Number n ? n.doubleValue() : Double.NaN; }
        boolean has(String k, double want, double by) { return Math.abs(live(k) - want) <= by; }
        /** 四项都有，也都对 */
        boolean four() { return Math.abs(rpm() - car.get("rpm")) < 2 && has("pedal", car.get("pedal"), 0.7) && has("throttle", car.get("throttle"), 0.7) && has("torque", car.get("torque"), 0.5); }
        void reads() throws Exception { await("读到转速", 9000, () -> Math.abs(rpm() - car.get("rpm")) < 2); }
        /** 页面上写的原因，有数时是 null */
        Object why(String k) { return Json.obj(c().live.get("why")).get(k); }
        String state() { Cockpit.Src x = c().sources().get(BusFeed.LABEL); return x == null ? "" : x.state; }
        void says(String what) throws Exception { await(what, 9000, () -> state().contains(what)); }
        String way() { Map<String, Object> f = c().bus.facts(); return f == null ? null : Json.str(f, "way", null); }
        /** 走着这条路，也真的连着 */
        boolean goes(String way) { return way.equals(way()) && b.links() == 1; }
        /** 在哪个服务订了哪些编号 */
        List<String> subs(int k) { return b.asked.stream().filter(x -> x.startsWith(k + " ")).map(x -> x.split(" ")[1]).toList(); }
        /** 最近一次连上以后，在信号服务订了哪些 */
        List<String> last() { List<String> l = subs(2); return l.subList(Math.max(0, l.lastIndexOf(ENG)), l.size()); }

        /** 点“再试” */
        void again() throws Exception { c().onUi(() -> { c().sources().get(BusFeed.LABEL).go.run(); return null; }); }
        /** 关掉再打开 */
        /** 座舱先不读，把总线让出来。开关还开着 */
        void rest() throws Exception { c().onUi(() -> { c().bus.stop(); return null; }); }
        void anew() throws Exception { c().onUi(() -> { c().bus(false); c().bus(true); return null; }); }
        /** 断开，等那边知道了：数收回了，或者已经又连上来了 */
        void drop() throws Exception { int n = b.came.get(); b.dropAll(); await("收回", 2000, () -> Double.isNaN(rpm()) || b.came.get() > n); }
        /** 应用没了，再起来 */
        void crash(boolean reboot) throws Exception {
            if (reboot) s.reboot("测试"); else s.crash("测试");
            T.await("断开", 2000, () -> b.links() == 0);
            s.start();
        }
        /** 仪表投上了，人去看别的应用了。画面只说要这几样；原来全要的那半分钟过去 */
        void cast(String need) throws Exception {
            c().onUi(() -> { c().foregroundOnly(false); c().project("cluster", c().target("cluster").id, true); c().confirm("cluster"); c().onBackground(); return null; });
            need(need);
            until("只剩画面要的", () -> !c().needed(Needs.TRY));
        }
        void need(String need) { c().stat("cluster", Json.map("fps", 60, "need", need)); }

        @Override public void close() {
            open = false;
            s.quit();
            b.close();
            eq(List.of(), b.strange);
            yes(b.most <= 1, "同时连着 " + b.most + " 条");
        }
    }

    /** 鸣野主进程里的那一份，声浪用的：没有座舱，只要那几样；和座舱是同一个目录、同一条总线 */
    private static final class Other implements BusHost, AutoCloseable {
        private final Platform pf;
        private final Rig r;
        private final BusNotes notes;
        final Motion m = new Motion();
        private final Hub hub = new Hub(new Track(Motion.rules(Logs.car(CAR))), m);
        final BusFeed feed;
        volatile boolean parked = true;
        volatile String state = "";
        volatile Runnable again;

        Other(Rig r) {
            this.r = r;
            pf = r.c().pf;
            notes = new BusNotes(pf.dir(), "Howl");
            feed = new BusFeed(this);
            feed.start();
        }
        double num(What w) { return m.num(w, up()); }
        String way() { Map<String, Object> f = feed.facts(); return f == null ? null : Json.str(f, "way", null); }
        void reads() throws Exception { await("读到转速", () -> Math.abs(num(What.rpm) - r.car.get("rpm")) < 2); }
        void await(String what, Callable<Boolean> x) throws Exception {
            try { T.await("另一边" + what, 9000, x); } catch (AssertionError e) { throw new AssertionError(e.getMessage() + "，现在是“" + state + "” " + Json.write(feed.facts())); }
        }

        @Override public long up() { return pf.up(); }
        @Override public String boot() { return pf.bootId(); }
        @Override public String build() { return pf.build(); }
        @Override public List<String> at() { return pf.bus(); }
        @Override public Hub hub() { return hub; }
        @Override public BusNotes notes() { return notes; }
        @Override public boolean needed(int what) { return (what & Needs.BUS) != 0; }
        @Override public long often() { return 20; }
        @Override public boolean safe() { return false; }
        @Override public boolean busy() { return false; }
        @Override public long link() { return up(); }
        @Override public boolean parked() { return parked; }
        @Override public boolean moving(boolean own) { return !parked; }
        @Override public String gear() { return parked ? "P" : "D"; }
        @Override public double ignition() { return 4; }
        @Override public double[] engine() { return null; }
        @Override public void beat(long now) { }
        @Override public void why(Map<String, Object> m) { }
        @Override public void state(String text, String action, Runnable go) { state = text; again = go; }
        @Override public void info(String s) { }
        @Override public void warn(String s) { }
        @Override public void step(String s) { }
        @Override public void crash(Throwable e) { e.printStackTrace(); }

        @Override public void close() { feed.stop(); }
    }

    private static CarShelf.Box box(String model) {
        return new CarShelf.Box() {
            @Override public byte[] open(String n) { try { return Files.readAllBytes(Path.of(n)); } catch (IOException e) { return null; } }
            @Override public String model() { return model; }
        };
    }

    /** 只测判断，不连总线，时刻自己走 */
    private static final class Judge {
        private static final List<Rule> RULES = Logs.car(CAR).bus;
        final Valid v = new Valid(RULES);
        long now = 100000;
        private long logAt;
        private double log = Double.NaN;
        /** 总线有没有动静；走的是不是信号服务 */
        boolean alive = true, slow;

        private Judge say(What w, double raw, long flag) {
            for (Rule r : RULES) if (r.what == w) v.got(r, Math.round(raw), flag, now);
            return this;
        }
        Judge rpm(double x) { return say(What.rpm, x * 8, 1); }
        Judge pedal(double x) { return say(What.pedal, x * 2.54, 1); }
        Judge throttle(double x) { return say(What.throttle, x * 2.54, -1); }
        Judge torque(double x) { return say(What.torque, (x + 224) * 4, -1); }
        /** 发动机状态：总线自己说的，日志里写的 */
        Judge eng(double x) { v.engine(x, now); return this; }
        Judge log(double x) { log = x; logAt = now; return this; }
        /** 每 40 毫秒判断一次 */
        Judge pass(long ms) {
            for (long to = now + ms; now < to; ) { now = Math.min(to, now + 40); v.look(now, alive, slow, log, logAt); }
            return this;
        }
        double num(What w) { return v.num(w); }
        boolean no(What w) { return Double.isNaN(v.num(w)); }
        String why(What w) { return (String) v.why().get(w.name()); }
    }

    static void add() {
        SUITES.put("总线", g -> {
            g.test("停着车先走信号服务：一个编号订一次，一接上就知道现在是多少，变了跟着变", () -> {
                // 头一个地址连不上，就用下一个
                try (Rig r = new Rig(x -> x.s.machine.bus = List.of("127.0.0.1:1", x.b.address()))) {
                    eq(true, r.c().busOn());
                    r.await("都读到", 9000, () -> r.four() && r.live("coolant") == 82.5 && r.live("gearOil") == 31 && r.live("dH") == 0);
                    r.says("正常：转速、油门、节气门、扭矩等 ");
                    eq(List.of("0 7 fdbus_mcu_ipc", "0 7 fdbus_can_service"), r.b.asked.subList(0, 2));
                    List<String> l = r.subs(2);
                    yes(l.containsAll(List.of(RPM, PEDAL, THROTTLE, TORQUE, COOLANT, OIL, ENG)), "少订了 " + l);
                    eq(l.size(), new HashSet<>(l).size());
                    eq(List.of(), r.subs(1));
                    yes(r.goes(ASK), "走的不是信号服务");
                    eq("总线", r.src());
                    r.car.putAll(Map.of("rpm", 2340.0, "pedal", 0.0, "coolant", 90.0, "dH", 1.0));
                    r.await("跟着变", 2000, () -> r.four() && r.live("coolant") == 90 && r.live("dH") == 1);
                    yes(Json.obj(r.c().bus.facts().get("ids")).containsKey("rpm"), "诊断不对 " + r.c().bus.facts());
                }
            });
            g.test("断电了马上断开；没有画面要用，过半分钟断开；要用了马上接上", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads();
                    r.ign = 2;
                    r.says("没上电");
                    r.await("写出原因", 1000, () -> "没上电".equals(r.why("rpm")) && "没上电".equals(r.why("pedal")));
                    r.await("断开", 1000, () -> r.b.links() == 0);
                    r.ign = 4;
                    r.reads();
                    r.c().onUi(() -> { r.c().onBackground(); return null; });
                    r.pass(21000);
                    yes(!r.state().contains("没有画面要用"), "走开一会儿就歇了");
                    r.until("歇着", () -> r.state().equals("没有画面要用，先歇着"));
                    r.await("断开", 1000, () -> r.b.links() == 0);
                    eq("没有画面要用，先歇着", r.why("rpm"));
                    yes(Double.isNaN(r.rpm()) && Double.isNaN(r.live("coolant")), "数还在");
                    r.c().onUi(() -> { r.c().onForeground(); return null; });
                    r.reads();
                }
            });
            g.test("画面要什么才订什么：只看水温就不订转速；再要转速，在原来的连接上加；转速不要了就收回", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.cast("steer gps");
                    r.until("断开", () -> r.b.links() == 0);
                    int n = r.b.asked.size();
                    r.pass(6000);
                    eq(n, r.b.asked.size());
                    r.need("slow");
                    r.await("水温", 5000, () -> r.live("coolant") == 82.5);
                    List<String> l = r.last();
                    yes(l.contains(OIL) && !l.contains(RPM) && !l.contains(PEDAL) && !l.contains(SOC), "订的不对 " + l);
                    r.stays("没有转速", 600, () -> Double.isNaN(r.rpm()) && Double.isNaN(r.live("pedal")));
                    n = r.b.asked.size();
                    r.need("rpm slow");
                    r.reads();
                    eq(List.of("2 " + RPM + " "), r.b.asked.subList(n, r.b.asked.size()));
                    r.need("pedal");
                    r.await("油门", 2000, () -> r.has("pedal", 12.6, 0.7));
                    r.until("转速收回", () -> Double.isNaN(r.rpm()) && r.c().live.get("rpm") == null);
                    yes(r.has("pedal", 12.6, 0.7), "油门也没了");
                    eq(1, r.b.links());
                }
            });
            g.test("日志断了：没走过的断开等它；走过的接着读，电量、挡位也改从这里来", () -> {
                try (Rig r = new Rig(x -> x.car.putAll(Map.of("soc", 71.0, "lever", 0.0)))) {
                    r.reads();
                    r.log = false;
                    r.s.machine.advance(7000);
                    r.says("等实车数据");
                    r.await("断开", 1000, () -> r.b.links() == 0);
                    yes(Double.isNaN(r.rpm()), "转速还在");
                    r.log = true;
                    r.reads();
                    r.until("走过一次没事", () -> r.c().bus.notes.num("busGoodAsk", 0) == 1);
                    r.cast("rpm slow");
                    r.drop();
                    r.pass(900);
                    r.reads();
                    yes(r.subs(2).lastIndexOf(SOC) < r.subs(2).lastIndexOf(ENG), "日志好好的，不用订电量");
                    r.car.put("lever", 3.0);
                    r.log = false;
                    r.until("改从总线来", () -> r.c().truth.num(Sig.SOC, r.c().pf.up()) == 71 && "D".equals(r.c().truth.text(Sig.GEAR, r.c().pf.up())));
                    r.pass(9000);
                    r.reads();
                    yes(r.goes(ASK), "断开过");
                    eq(71, r.c().truth.num(Sig.SOC, r.c().pf.up()));
                }
            });
            g.test("日志接着，可留着的那些里没有胎压：从总线上问一次就有，一样订一次；日志写了就听日志的；一直在变的不问", () -> {
                try (Rig r = new Rig(x -> x.car.put("soc", 71.0))) {
                    r.reads();
                    r.cast("slow");
                    long n = r.subs(2).stream().filter(ENG::equals).count();
                    r.drop();
                    r.await("重新订了", 9000, () -> r.subs(2).stream().filter(ENG::equals).count() > n && r.last().contains(OIL));
                    r.car.putAll(Map.of("tp0", 155 * 1.3725, "tp1", 154 * 1.3725, "tp2", 157 * 1.3725, "tp3", 255 * 1.3725, "tt0", 9.0));
                    Hub h = r.c().hub();
                    String tyre = "" + h.car().bus.stream().filter(x -> x.what == What.tp0).findFirst().orElseThrow().sid();
                    r.stays("旧日志没看完，先不问", 600, () -> !r.last().contains(tyre));
                    // 旧日志看完了，里面只有电量
                    Rule soc = h.car().lines.stream().filter(x -> x.what == What.soc).findFirst().orElseThrow();
                    h.caughtUp(-1, r.c().pf.up(), List.of());
                    h.log(soc, new double[]{64, Double.NaN, Double.NaN, Double.NaN}, -1, r.c().pf.up(), false);
                    r.await("四个轮子", 3000, () -> r.has("tp0", 212.7, .1) && r.has("tp1", 211.4, .1) && r.has("tp2", 215.5, .1) && r.live("tt0") == 9);
                    yes(Double.isNaN(r.live("tp3")), "255 是没有数 " + r.live("tp3"));
                    List<String> l = r.last();
                    eq(l.size(), new HashSet<>(l).size());
                    yes(!l.contains(SOC), "电量日志里有，不用问 " + l);
                    for (Rule x : h.car().bus) if (x.what.fast && x.spare && x.what != What.accel) yes(!l.contains("" + x.sid()), x.what.name() + " 一直在变，不该问");
                    // 日志写了，听日志的；总线上还是原来那个数，不抢回去
                    Rule tp = h.car().lines.stream().filter(x -> x.what == What.tp0).findFirst().orElseThrow();
                    h.log(tp, new double[]{240, Double.NaN, Double.NaN, Double.NaN}, -1, r.c().pf.up(), false);
                    r.await("听日志的", 1000, () -> r.live("tp0") == 240);
                    r.pass(2700);
                    eq(240.0, r.live("tp0"));
                    // 后来真的变了，日志没跟上，才听总线的
                    r.car.put("tp0", 180 * 1.3725);
                    r.until("跟着变", () -> r.has("tp0", 247.1, .1) || r.live("tp0") == 240);
                    eq(1, r.b.links());
                }
            });
            g.test("变速箱油温在两格之间来回跳：不跟着跳；真的变了，过两秒就换；差得多马上换", () -> {
                try (Rig r = new Rig(x -> x.b.flicker = true)) {
                    r.await("油温", 9000, () -> r.live("gearOil") > 0);
                    double was = r.live("gearOil");
                    r.stays("不跳", 2500, () -> r.live("gearOil") == was);
                    r.b.flicker = false;
                    r.car.put("gearOil", was + 1);
                    long from = System.nanoTime();
                    r.await("换了", 5000, () -> r.live("gearOil") == was + 1);
                    yes(System.nanoTime() - from > 1_800_000_000L, "没站住就换了");
                    r.car.put("gearOil", was + 5);
                    r.await("马上换", 800, () -> r.live("gearOil") == was + 5);
                }
            });
        });

        SUITES.put("总线换路", g -> {
            g.test("信号服务一秒才给一次转速：指针要用就改听原始报文，水温接着算；这台车是这样的，记住", () -> {
                try (Rig r = new Rig(x -> x.b.every = 1000)) {
                    r.reads();
                    r.await("改听原始报文", 9000, () -> r.goes(RAW));
                    // 刚连上时原始报文不说现在是多少，水温还是信号服务说的那个
                    r.stays("都还在", 1200, () -> r.live("coolant") == 82.5 && Math.abs(r.rpm() - 812.5) < 2 && r.why("rpm") == null);
                    r.car.put("rpm", 1900.0);
                    r.await("马上跟上", 700, () -> Math.abs(r.rpm() - 1900) < 2);
                    r.car.put("coolant", 84.0);
                    r.await("水温变了也知道", 2000, () -> r.live("coolant") == 84);
                    // 只看水温，用不着一秒两百条
                    r.cast("slow");
                    r.until("换回信号服务", () -> r.goes(ASK));
                    r.need("rpm slow");
                    r.await("又换过去", 3000, () -> r.goes(RAW) && Math.abs(r.rpm() - 1900) < 2);
                    r.s.quit();
                    r.s.start();
                    r.await("起来就换", 4000, () -> r.goes(RAW));
                    r.reads();
                    eq(84, r.live("coolant"));
                }
            });
            g.test("信号服务连不上、说不行、发坏消息、换了格式、没有声音：这次改听原始报文，一次开机里三次都这样就不再试", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads();
                    for (String bad : new String[]{"shut", "refuse", "junk", "other", "none"}) {
                        r.b.signals = bad;
                        r.c().bus.notes.set("busMiss", null);
                        r.anew();
                        r.until(bad, () -> r.goes(RAW) && r.four());
                        yes(Json.write(r.c().bus.facts().get("past")).contains(ASK), "没说信号服务怎么了 " + r.c().bus.facts());
                    }
                    for (int i = 0; i < 2; i++) { r.drop(); r.until("又改听", () -> r.goes(RAW) && r.four()); }
                    int n = r.subs(2).size();
                    r.b.signals = "";
                    r.drop();
                    r.until("直接听原始报文", () -> r.goes(RAW) && r.four());
                    eq(n, r.subs(2).size());
                    // 车机重启过，再试一遍。头几次连着的时候重启会锁住，这里早就过了头几次
                    r.c().bus.notes.set("busGood", 3, "busMark", null);
                    r.crash(true);
                    r.await("又试信号服务", 9000, () -> r.goes(ASK) && r.four());
                }
            });
            g.test("两边都读不到：说得出原因，过一会儿再来；点“再试”马上来；中途断了自己接上", () -> {
                try (Rig r = new Rig(x -> { x.b.signals = "refuse"; x.b.frames = "none"; })) {
                    r.until("没有数据", () -> r.state().equals("没读到：连上了，但没有数据"));
                    eq(r.state(), r.why("rpm"));
                    r.b.frames = "other";
                    r.again();
                    r.until("换了格式", () -> r.state().equals("没读到：报文的格式不认识"));
                    yes(Json.write(r.c().bus.facts()).contains("256:"), "没留下消息的样子");
                    r.b.frames = "";
                    r.again();
                    r.reads();
                    r.drop();
                    r.pass(900);
                    r.reads();
                    r.b.frames = "cut";
                    r.drop();
                    r.pass(900);
                    r.await("发一会儿就断", 5000, () -> r.state().startsWith("没读到："));
                    eq(null, r.c().live.get("rpm"));
                }
            });
            g.test("名字服务不回答：用车上固定的那两个端口", () -> {
                for (String way : new String[]{"", "shut"}) try (Rig r = new Rig(x -> { x.b.mute = true; x.b.signals = way; })) { r.reads(); }
            });
            g.test("原始报文：别的通道的、短的、长得不像的都不碍事；标志说无效、写着“没有”就收回；一条怪数不理", () -> {
                try (Rig r = new Rig(x -> x.b.signals = "shut")) {
                    r.await("四项", 9000, r::four);
                    yes(r.goes(RAW), "走的不是原始报文");
                    r.b.jump = 6500;
                    r.stays("转速没有乱跳", 800, () -> Math.abs(r.rpm() - 812.5) < 3);
                    eq(0, r.b.jump);
                    Map<String, Object> f = r.c().bus.facts();
                    yes(Json.obj(f.get("others")).keySet().containsAll(List.of("通道 1", "0x109:1")) && Json.obj(f.get("ids")).keySet().containsAll(List.of("0x111", "0x245", "0x109")) && Json.num(f, "skip", 0) == 1, "诊断不对 " + f);
                    r.b.flags.put("rpm", 0);
                    r.b.none.add("pedal");
                    r.await("收回", 2000, () -> Double.isNaN(r.rpm()) && Double.isNaN(r.live("pedal")) && Valid.BAD.equals(r.why("rpm")) && Valid.BAD.equals(r.why("pedal")));
                    r.b.flags.clear();
                    r.b.none.clear();
                    r.await("又有了", 2000, r::four);
                }
            });
            g.test("采集要整条的报文：这时走原始报文，数照样有；一样的不给，一秒最多五条，最后那条一定给；停了就换回去", () -> {
                try (Rig r = new Rig(x -> x.car.putAll(Map.of("dT", 0.0, "dFL", 0.0)))) {
                    r.reads();
                    yes(r.goes(ASK), "走的不是信号服务");
                    Map<Integer, List<byte[]>> got = new ConcurrentHashMap<>();
                    BusFeed.Tap tap = (up, id, b, n) -> got.computeIfAbsent(id, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(Arrays.copyOf(b, n));
                    long from = System.nanoTime();
                    r.c().bus.tape(tap, true);
                    r.await("换成原始报文", 3000, () -> r.goes(RAW) && got.containsKey(0x111));
                    r.stays("数照样有", 800, r::four);
                    // 挨着变两下：后一下压一会儿，也要给
                    r.car.put("dT", 1.0);
                    r.await("尾门开了", 2000, () -> got.containsKey(0x319));
                    r.car.put("dFL", 1.0);
                    r.await("门也开了", 2000, () -> (last(got.get(0x319))[2] & 0xc0) == 0xc0);
                    r.car.putAll(Map.of("dT", 0.0, "dFL", 0.0));
                    r.await("都关上了", 2000, () -> (last(got.get(0x319))[2] & 0xc0) == 0);
                    yes(got.containsKey(0x109), "不认识的也要");
                    r.await("像车架号的", 3000, () -> got.containsKey(0x3f1));
                    eq("********", new String(last(got.get(0x3f1))));
                    r.c().bus.tape(null, false);
                    double sec = (System.nanoTime() - from) / 1e9;
                    Map<Integer, Integer> n = new HashMap<>();
                    got.forEach((id, l) -> {
                        n.put(id, l.size());
                        yes(l.size() <= sec * 5 + 2, "0x" + Integer.toHexString(id) + " " + sec + " 秒给了 " + l.size() + " 条");
                        for (int i = 1; i < l.size() && id != 0x3f1; i++) yes(!Arrays.equals(l.get(i - 1), l.get(i)), "给了一样的");
                    });
                    r.await("换回信号服务", 3000, () -> r.goes(ASK));
                    got.forEach((id, l) -> eq(n.get(id), l.size()));
                    // 只要配置里写着的
                    got.clear();
                    r.c().bus.tape(tap, false);
                    r.await("又有了", 3000, () -> got.containsKey(0x111) && got.containsKey(0x245));
                    yes(!got.containsKey(0x109) && !got.containsKey(0x3f1), "多给了 " + got.keySet());
                }
            });
        });

        SUITES.put("总线保险", g -> {
            g.test("头一次要停稳，两条路各算各的；走过一次没事，开着车也能连", () -> {
                try (Rig r = new Rig(x -> { x.gear = "D"; x.speed = 30; })) {
                    r.says("头一次要停好车");
                    eq(List.of(), r.b.asked);
                    r.gear = "P";
                    r.speed = 0;
                    r.reads();
                    r.gear = "D";
                    r.says("头一次要停好车");
                    r.await("断开", 1000, () -> r.b.links() == 0);
                    r.gear = "P";
                    r.reads();
                    r.pass(9000);
                    eq(0, (int) r.c().bus.notes.num("busGoodAsk", 0));
                    eq(ASK, Json.obj(r.c().bus.notes.raw("busMark")).get("way"));
                    r.until("记下这次没事", () -> r.c().bus.notes.num("busGoodAsk", 0) == 1 && r.c().bus.notes.raw("busMark") == null);
                    // 信号服务没事了，原始报文还没走过：开着车，慢就慢着
                    r.b.every = 1000;
                    r.gear = "D";
                    r.speed = 40;
                    r.drop();
                    r.reads();
                    r.stays("不换", 3500, () -> ASK.equals(r.way()) && !Double.isNaN(r.rpm()));
                    eq(List.of(), r.subs(1));
                    r.gear = "P";
                    r.speed = 0;
                    r.await("停好才换", 3000, () -> r.goes(RAW));
                }
            });
            g.test("一行日志都没有的车：等一分钟，没有谁说车在走就连，转速、车速、挡位、电量都从总线来；开起来也不断", () -> {
                for (boolean raw : new boolean[]{false, true}) try (Rig r = new Rig(x -> {
                    x.log = false;
                    x.keys();
                    x.go(0);
                    x.car.putAll(Map.of("lever", 0.0, "soc", 71.0));
                    if (raw) x.b.every = 1000;
                })) {
                    r.sure();
                    r.pass(45000, 3000);
                    eq("等实车数据", r.state());
                    eq(List.of(), r.b.asked);
                    r.pass(15000, 3000);
                    r.until("读到转速", () -> Math.abs(r.rpm() - 812.5) < 2);
                    eq(ASK, Json.obj(r.c().bus.notes.raw("busMark")).get("way"));
                    r.await("停着", 3000, () -> r.speed() == 0 && "P".equals(r.gear()) && r.c().truth.num(Sig.SOC, r.c().pf.up()) == 71);
                    // 页面没有日志的心跳可看，电量这样不常变的也要算数
                    yes(r.c().live.link() == 0 && r.c().live.holds("soc", r.c().pf.up(), 6000), "页面上没有电量");
                    r.says("正常：");
                    if (raw) r.await("指针要用，改听原始报文", 9000, () -> r.goes(RAW));
                    // 适配服务也要停着走过一次没事，开起来才接着问
                    r.until("适配服务", () -> r.c().prefs.num("keysGood", 0) == 1 && r.keysSay().startsWith("正常"));
                    int n = r.b.came.get();
                    r.go(36);
                    r.car.put("lever", 3.0);
                    r.await("开起来", 3000, () -> Math.abs(r.speed() - 36) < 0.1 && "D".equals(r.gear()));
                    r.until("记下没事", () -> r.c().bus.notes.num(raw ? "busGood" : "busGoodAsk", 0) == 1 && r.c().bus.notes.raw("busMark") == null);
                    r.go(50);
                    r.await("跟着变", 3000, () -> Math.abs(r.speed() - 50) < 0.1);
                    eq(n, r.b.came.get());
                    yes(r.keysSay().startsWith("正常"), "适配服务 " + r.keysSay());
                }
            });
            g.test("一行日志都没有，卫星说车在走：不连，停下来才连；没人要用的时候不算在等", () -> {
                try (Rig r = new Rig(x -> { x.log = false; x.gps = 30; x.keys(); })) {
                    r.pass(63000, 3000);
                    r.until("等它停", () -> r.state().equals("头一次要停好车"));
                    r.pass(9000);
                    eq(List.of(), r.b.asked);
                    r.gps = 1;
                    r.reads();
                }
                try (Rig r = new Rig(x -> x.log = false)) {
                    r.c().onUi(() -> { r.c().onBackground(); return null; });
                    r.until("歇着", () -> r.state().equals("没有画面要用，先歇着"));
                    r.pass(90000, 3000);
                    r.c().onUi(() -> { r.c().onForeground(); return null; });
                    r.says("等实车数据");
                    r.pass(30000, 3000);
                    eq("等实车数据", r.state());
                    eq(List.of(), r.b.asked);
                }
            });
            g.test("日志后来断了，适配服务还好好的：几秒就改从总线拿电量、挡位、车速", () -> {
                try (Rig r = new Rig(x -> { x.keys(); x.go(50); x.car.putAll(Map.of("soc", 71.0, "lever", 3.0)); })) {
                    r.sure();
                    r.reads();
                    r.until("走过一次没事", () -> r.c().bus.notes.num("busGoodAsk", 0) == 1);
                    // 适配服务也要走过一次没事，开起来才接着问
                    r.until("适配服务", () -> r.c().prefs.num("keysGood", 0) == 1 && r.keysSay().startsWith("正常"));
                    r.gear = "D";
                    r.speed = 50;
                    r.pass(1800);
                    r.log = false;
                    long from = r.c().pf.up();
                    r.until("改从总线来", () -> r.c().truth.num(Sig.SOC, r.c().pf.up()) == 71 && "D".equals(r.gear()) && Math.abs(r.speed() - 50) < 0.1);
                    yes(r.c().pf.up() - from < 15000, "太久了 " + (r.c().pf.up() - from));
                    yes(r.keysSay().startsWith("正常"), "适配服务 " + r.keysSay());
                }
            });
            g.test("原始报文里的车速和轮子对不上：不给人看，停着的 0 也收回", () -> {
                try (Rig r = new Rig(x -> { x.b.signals = "shut"; x.b.lost = true; x.go(0); x.car.put("lever", 0.0); })) {
                    r.sure();
                    r.reads();
                    r.until("走过一次没事", () -> r.c().bus.notes.num("busGood", 0) == 1);
                    r.go(2);
                    r.log = false;
                    r.until("日志断了", () -> "P".equals(r.gear()) && r.live("w0") > 1);
                    r.car.put("lever", 3.0);
                    r.go(40);
                    r.await("挡位跟着变", 3000, () -> "D".equals(r.gear()));
                    r.await("没有车速", 4000, () -> Double.isNaN(r.speed()));
                    r.stays("一直没有", 1500, () -> Double.isNaN(r.speed()) && !Double.isNaN(r.rpm()));
                    r.b.lost = false;
                    r.await("对上了", 3000, () -> Math.abs(r.speed() - 40) < 0.1);
                }
            });
            g.test("关掉就断开，页面上没有转速；下次启动还是关着；再打开又有", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads();
                    eq(false, LiveTests.ask(new PageApi(r.c()), "bus", "on", false).get("bus"));
                    r.await("断开", 1000, () -> r.b.links() == 0);
                    r.await("都没了", 1000, () -> r.c().live.get("rpm") == null && r.c().live.get("pedal") == null && r.c().live.get("coolant") == null);
                    eq("已关掉", r.state());
                    eq("车内总线关着", r.why("rpm"));
                    eq("车内总线关着", r.why("torque"));
                    r.s.quit();
                    r.s.start();
                    Thread.sleep(800);
                    eq(0, r.b.links());
                    eq(false, r.c().busOn());
                    eq("车内总线关着", r.why("pedal"));
                    r.c().onUi(() -> { r.c().bus(true); return null; });
                    r.reads();
                    // 声浪那边拨的也算，两边说的是同一个开关
                    BusNotes o = new BusNotes(r.c().pf.dir(), "Howl");
                    o.on(false);
                    r.await("跟着断开", 1500, () -> r.b.links() == 0 && "车内总线关着".equals(r.state()) && !r.c().busOn());
                    o.on(true);
                    r.reads();
                }
            });
            g.test("头几次连着的时候车机重启：锁住，点“再试”才连", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads();
                    r.crash(true);
                    r.says("车机重启了");
                    eq("上次读的时候，车机重启了", r.why("rpm"));
                    int n = r.b.asked.size();
                    Thread.sleep(700);
                    eq(n, r.b.asked.size());
                    r.again();
                    r.reads();
                    // 正常退出不算
                    r.s.quit();
                    r.s.start();
                    r.reads();
                }
            });
            g.test("应用自己没了不锁，接着读；一再这样就等一会儿", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads();
                    r.crash(false);
                    r.reads();
                    // 撑过一分钟再退，不然先进安全模式
                    r.ign = 2;
                    r.says("没上电");
                    r.pass(65000, 3000);
                    r.ign = 4;
                    r.reads();
                    r.crash(false);
                    r.says("应用连着退出了几次");
                    eq("应用连着退出了几次，过一会儿再读", r.why("rpm"));
                    int n = r.b.asked.size();
                    Thread.sleep(500);
                    eq(n, r.b.asked.size());
                    r.pass(31000);
                    r.reads();
                    r.until("没事了就不再记着", () -> r.c().bus.notes.raw("busExit") == null);
                }
            });
            g.test("座舱和鸣野各读各的：同一时刻只连一条，走过没事的、锁住的两边都认，另一边连着不算自己没退干净", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads();
                    r.until("走过一次没事", () -> r.c().bus.notes.num("busGoodAsk", 0) == 1);
                    r.b.most = 0;
                    try (Other o = new Other(r)) {
                        o.await("等着", () -> o.state.equals("等另一边断开"));
                        r.stays("座舱接着读", 600, () -> !Double.isNaN(r.rpm()) && Double.isNaN(o.num(What.rpm)));
                        // 座舱不读了，这边马上接上。开着车也行：座舱走过一次没事了
                        o.parked = false;
                        r.rest();
                        o.reads();
                        eq(ASK, Json.obj(o.notes.raw("busMarkHowl")).get("way"));
                        // 座舱这时起来：那一笔是这边正连着，不算它自己上次突然退出
                        r.s.quit();
                        r.s.start();
                        eq(null, r.c().bus.notes.raw("busExit"));
                        eq("", r.c().bus.notes.str("busLock", ""));
                        yes(o.notes.raw("busMarkHowl") != null, "把另一边正连着的那一笔划掉了");
                        r.says("等另一边断开");
                        o.reads();
                        // 正连着的时候车机重启了：两边都锁住，在哪边点“再试”都行
                        o.feed.kill();
                        r.crash(true);
                    }
                    r.says("车机重启了");
                    try (Other o = new Other(r)) {
                        o.await("也锁住", () -> o.state.contains("车机重启了"));
                        o.again.run();
                        r.await("两边里有一边接上", 9000, () -> !Double.isNaN(r.rpm()) || !Double.isNaN(o.num(What.rpm)));
                        eq("", r.c().bus.notes.str("busLock", ""));
                    }
                    r.reads();
                }
            });
        });

        SUITES.put("声浪的数据", g -> {
            g.test("自己读总线：只订要用的那几样，车速、挡位、踏板都对；不要了马上断开，数一个不留", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads();
                    r.until("走过一次没事", () -> r.c().bus.notes.num("busGoodAsk", 0) == 1);
                    r.rest();
                    T.await("断开", 2000, () -> r.b.links() == 0);
                    r.b.asked.clear();
                    r.go(47.25);
                    r.car.putAll(Map.of("lever", 3.0, "gearNo", 4.0, "brake", 0.0, "eng", 2.0));
                    Other o = new Other(r);
                    o.parked = false;
                    o.reads();
                    o.await("都对", () -> Math.abs(o.num(What.speed) - 47.25) < 0.1 && o.m.gear(o.up()).equals("D4") && Math.abs(o.num(What.pedal) - 12.6) < 0.7
                            && Math.abs(o.num(What.throttle) - 7.1) < 0.7 && Math.abs(o.num(What.torque) - 23) < 0.5 && o.num(What.brake) == 0 && o.num(What.eng) == 2);
                    eq(10, r.subs(2).size());
                    eq(List.of(), r.subs(1));
                    r.car.putAll(Map.of("brake", 1.0, "pedal", 0.0));
                    r.go(46);
                    o.await("跟着变", () -> o.num(What.brake) == 1 && o.num(What.pedal) == 0 && Math.abs(o.num(What.speed) - 46) < 0.1 && o.m.age(What.speed, o.up()) < 500);
                    // 发动机停了，纯电接着跑：转速是 0，车速、踏板照样有
                    r.car.putAll(Map.of("rpm", 0.0, "eng", 0.0));
                    o.await("发动机停着", () -> o.num(What.rpm) == 0 && Math.abs(o.num(What.speed) - 46) < 0.1 && Double.isNaN(o.num(What.torque)));
                    o.close();
                    T.await("断开", 1000, () -> r.b.links() == 0);
                    for (What w : new What[]{What.speed, What.rpm, What.pedal, What.brake}) yes(Double.isNaN(o.num(w)), w + " 还在");
                    eq("", o.m.gear(o.up()));
                }
            });
            g.test("信号服务一秒才给一次：改听原始报文，车速和轮子对得上，一秒变很多次", () -> {
                try (Rig r = new Rig(x -> x.b.every = 1000)) {
                    r.await("指针要用，改听原始报文", 9000, () -> r.goes(RAW));
                    r.until("走过一次没事", () -> r.c().bus.notes.num("busGood", 0) == 1);
                    r.rest();
                    r.go(50);
                    r.car.put("lever", 3.0);
                    try (Other o = new Other(r)) {
                        o.parked = false;
                        o.await("走原始报文", () -> RAW.equals(o.way()) && Math.abs(o.num(What.speed) - 50) < 0.1);
                        Set<Double> seen = new HashSet<>();
                        for (int i = 0; i < 40; i++) { r.go(50 + i * 0.25); Thread.sleep(50); seen.add(o.num(What.speed)); }
                        yes(seen.size() > 15, "两秒里只变了 " + seen.size() + " 次");
                    }
                }
            });
            g.test("座舱给的：只拿变了的，收回的马上没有；它卡住、重启、日志断了，旧的都不算数", () -> {
                Motion m = new Motion();
                Live l = new Live("一");
                long t = 50000;
                l.alive(t);
                l.put("speed", 40, t);
                l.text("gear", "D3", t);
                l.give("pedal", 20.0, t, true);
                l.json("why", Json.map("rpm", "发动机停着"), t);
                m.take(l.diff(m.after(), t, 0), t);
                eq(40.0, m.num(What.speed, t));
                eq(20.0, m.num(What.pedal, t));
                eq("D3", m.gear(t));
                eq("发动机停着", m.why(What.rpm));
                // 踏板踩着不动，一直算数；车速两秒没有新的就不算
                for (int i = 0; i < 30; i++) { t += 100; l.alive(t); m.take(l.diff(m.after(), t, t), t); }
                eq(20.0, m.num(What.pedal, t));
                yes(Double.isNaN(m.num(What.speed, t)), "旧的车速还在");
                l.put("speed", 41, t);
                l.drop("pedal");
                m.take(l.diff(m.after(), t, t), t);
                eq(41.0, m.num(What.speed, t));
                yes(Double.isNaN(m.num(What.pedal, t)), "收回的踏板还在");
                // 座舱卡住了
                l.give("pedal", 30.0, t, true);
                m.take(l.diff(m.after(), t, t), t);
                yes(!Double.isNaN(m.num(What.pedal, t + 1000)) && Double.isNaN(m.num(What.pedal, t + 1600)), "卡住了还算数");
                // 它那边日志断了：从日志来的不算，总线来的还算
                t += 7000;
                m.take("", t);
                eq("", m.gear(t));
                eq(30.0, m.num(What.pedal, t));
                // 它重新启动过，号码从头数
                Live n = new Live("二");
                n.alive(t);
                n.text("gear", "P", t);
                for (int i = 0; i < 40; i++) n.put("fuel", i, t);
                m.take(n.diff(m.after(), t, t), t);
                m.take(n.diff(m.after(), t, t), t);
                eq("P", m.gear(t));
                yes(Double.isNaN(m.num(What.pedal, t)), "上一次的还在");
            });
            g.test("用哪份配置：和座舱挑得一样；车主选过的听车主的；别的车没有", () -> {
                File home = new File(tmp(), "app");
                String model = Logs.car(CAR).models.get(0);
                CarShelf a = new CarShelf(home, box(model));
                eq(CAR, a.now().id);
                yes(a.now().fits(model) && !a.picked(), "挑错了");
                CarFile f = Motion.rules(a.now());
                eq(0, f.lines.size() + f.keys.size());
                for (Rule x : f.bus) eq(x.what.name().matches("w\\d|accel"), x.spare);
                yes(f.bus.stream().noneMatch(x -> x.guess || x.what == What.volt12), "多要了别的");
                CarShelf b = new CarShelf(home, box("别的车机"));
                yes(!b.now().fits("别的车机") && !b.picked(), "别的车也用了");
                new Prefs(new File(home, "settings.json")).set("spec", "other");
                CarShelf c = new CarShelf(home, box(model));
                eq("other", c.now().id);
                eq(null, Motion.rules(c.now()));
            });
        });

        SUITES.put("总线判断", g -> {
            g.test("踩着不动的油门一直算数，总线没动静了才不算", () -> {
                Judge j = new Judge().eng(2).pedal(20).pass(170000);
                near(20, j.num(What.pedal), 0.3);
                j.alive = false;
                yes(j.pass(40).no(What.pedal), "总线断了还有数");
                eq(Valid.DEAD, j.why(What.pedal));
                j.alive = true;
                near(20, j.pass(40).num(What.pedal), 0.3);
            });
            g.test("转着的时候，转速、节气门、扭矩一秒半没有新的就不算；信号服务的等两秒半，节气门不变也算", () -> {
                Judge j = new Judge().eng(2).rpm(800).throttle(7).torque(20).pass(1480);
                yes(j.num(What.rpm) == 800 && !j.no(What.throttle) && j.num(What.torque) == 20, "早早就没了");
                j.pass(80);
                for (What w : new What[]{What.rpm, What.throttle, What.torque}) { yes(j.no(w), w + " 还有数"); eq(Valid.STALE, j.why(w)); }
                j.slow = true;
                eq(800, j.rpm(800).torque(20).throttle(7).pass(2400).num(What.rpm));
                yes(j.pass(200).no(What.rpm) && j.num(What.torque) == 20 && !j.no(What.throttle), "信号服务不变就不说");
                eq(Valid.STALE, j.why(What.rpm));
            });
            g.test("发动机停着：转速是 0，节气门和扭矩没有，写明原因；谁都没说过，就不编", () -> {
                Judge j = new Judge().pass(5000);
                yes(j.no(What.rpm), "编了一个数");
                eq(Valid.STILL, j.why(What.rpm));
                eq(Valid.NONE, j.eng(2).pass(40).why(What.rpm));
                eq(0, j.eng(0).pass(40).num(What.rpm));
                eq(Valid.OFF, j.why(What.rpm));
                // 停下来以后扭矩的报文还在来，不能当真
                j.eng(2).rpm(900).throttle(7).torque(20).pass(40);
                eq(null, j.why(What.rpm));
                eq(20, j.num(What.torque));
                j.eng(8).rpm(120).pass(40);
                eq(120, j.num(What.rpm));
                eq(null, j.why(What.rpm));
                // 最后那个 0 没听到，也马上是 0
                j.eng(0).torque(-3).pass(40);
                eq(0, j.num(What.rpm));
                eq(Valid.OFF, j.why(What.rpm));
                yes(j.no(What.throttle) && j.no(What.torque), "停了还有");
                eq(Valid.OFF, j.why(What.torque));
                eq(0, j.eng(2).rpm(900).pass(40).eng(0).pass(40).num(What.rpm));
                eq(Valid.OFF, j.why(What.rpm));
                // 又要转起来，新的还没来：停下来以前的那个不能再拿出来
                yes(j.eng(1).pass(40).no(What.rpm), "旧的又出来了");
                eq(260, j.rpm(260).pass(40).num(What.rpm));
            });
            g.test("和总线自己说的发动机状态对不上，三秒后不给看；对上了马上又有", () -> {
                Judge j = new Judge().eng(0);
                for (int i = 0; i < 28; i++) j.rpm(5461 + i % 3).pass(100);
                near(5461, j.num(What.rpm), 3);
                for (int i = 0; i < 5; i++) j.rpm(5461 + i % 3).pass(100);
                yes(j.no(What.rpm), "还有数");
                eq(Valid.CLASH, j.why(What.rpm));
                // 断一会儿再来，还是对不上：不用再等三秒
                eq(0, j.pass(2000).num(What.rpm));
                yes(j.rpm(5461).pass(40).no(What.rpm), "又给看了");
                near(5461, j.eng(2).rpm(5461).pass(40).num(What.rpm), 3);
                for (int i = 0; i < 40; i++) j.rpm(0).pass(100);
                eq(Valid.CLASH, j.why(What.rpm));
            });
            g.test("日志漏了“转起来”那一行：转速是后来才变的，听转速的；一接上就对不上的，还是不给看", () -> {
                Judge j = new Judge().log(0).rpm(0).pass(2000);
                for (int i = 0; i < 50; i++) j.rpm(150 + i * 20).torque(20).pass(100);
                near(1130, j.num(What.rpm), 1);
                eq(20, j.num(What.torque));
                // 停下来那一行也漏了
                j.log(2).rpm(1000).pass(100).rpm(0).pass(5000);
                eq(0, j.num(What.rpm));
                yes(j.no(What.torque), "停了还有扭矩");
                j = new Judge().log(0);
                for (int i = 0; i < 40; i++) j.rpm(900 + i).pass(100);
                eq(Valid.CLASH, j.why(What.rpm));
            });
            g.test("一条怪数不理；连着三条，或者后面没有下文，才当真", () -> {
                Judge j = new Judge().eng(2).rpm(800).pass(40).rpm(6500).pass(40);
                eq(800, j.num(What.rpm));
                eq(805, j.rpm(805).pass(40).num(What.rpm));
                for (int i = 0; i < 2; i++) j.rpm(3000 + i).pass(10);
                eq(805, j.num(What.rpm));
                eq(3002, j.rpm(3002).pass(40).num(What.rpm));
                j.rpm(450).pass(360);
                eq(3002, j.num(What.rpm));
                eq(450, j.pass(120).num(What.rpm));
                // 正常踩下去，一秒涨几千转，不算怪
                for (int i = 0; i < 20; i++) eq(450 + i * 250, j.rpm(450 + i * 250).pass(40).num(What.rpm));
            });
            g.test("写着“没有”的、大得不对的、标志说无效的：站住了才算没有", () -> {
                Judge j = new Judge().eng(2).pedal(20).rpm(900).pass(40);
                j.say(What.pedal, 255, 1).say(What.rpm, 64008, 1).pass(200);
                near(20, j.num(What.pedal), 0.3);
                eq(900, j.num(What.rpm));
                j.pass(160);
                eq(Valid.BAD, j.why(What.pedal));
                eq(Valid.BAD, j.why(What.rpm));
                near(25, j.pedal(25).pass(40).num(What.pedal), 0.3);
                j.say(What.pedal, 50, 0).pass(400);
                eq(Valid.BAD, j.why(What.pedal));
            });
            g.test("说挡位的那个程序不再跟着读，改听总线的；总线断开，日志说过一样的就还在，不一样的才收回", () -> {
                Logs l = new Logs();
                LiveTests.Got o = new LiveTests.Got();
                Rule lever = l.hub.car().bus.stream().filter(r -> r.what == What.lever).findFirst().get();
                l.feed("Dec 29 18:31:07.260                avasSvr.1753217                 slog      0  [writeData][358][AVAS-OTHER]receive mode:2, gear:0, speed:0.000, speedValid:1, engineRuning:1, power mode:2, powermodValid:1", 1000, false, o);
                eq("P", o.v.get("gear"));
                l.hub.hears(List.of("PRO", "CLST"));
                for (int i = 0; i < 3; i++) {
                    l.hub.on(Rule.Kind.BUS);
                    l.hub.bus(lever, i < 2 ? 0 : 3, 2000 + i * 100);
                    eq(i < 2 ? "P" : "D", o.v.get("gear"));
                    l.hub.off(Rule.Kind.BUS);
                    eq(i < 2 ? "P" : null, o.v.get("gear"));
                }
            });
            g.test("踩住不动，四项一直有；转速停发了很快收回，说得出原因，别的还在", () -> {
                for (String way : new String[]{"shut", ""}) try (Rig r = new Rig(x -> x.b.signals = way)) {
                    r.await("四项", 9000, r::four);
                    r.b.still = way.equals("shut");
                    r.stays("四项", way.isEmpty() ? 500 : 1900, r::four);
                    r.b.gone.add("rpm");
                    r.await("转速收回", 3500, () -> r.c().live.get("rpm") == null);
                    eq(Valid.STALE, r.why("rpm"));
                    yes(Double.isNaN(r.rpm()), "转速还在");
                    r.stays("别的还在", 500, () -> r.has("pedal", 12.6, 0.7) && r.has("throttle", 7.1, 0.7) && r.has("torque", 23, 0.5));
                    r.b.gone.clear();
                    r.await("又有了", 2000, r::four);
                }
            });
            g.test("发动机停着：转速写 0，写明不是量出来的；转起来就有；停下来节气门、扭矩马上收回", () -> {
                for (String way : new String[]{"", "shut"}) try (Rig r = new Rig(x -> { x.b.signals = way; x.eng = 0; x.car.putAll(Map.of("rpm", 0.0, "pedal", 0.0, "eng", 0.0)); })) {
                    r.await("停着是 0", 9000, () -> r.rpm() == 0 && OFF.equals(r.src()));
                    r.says("。转速：发动机停着");
                    eq(Valid.OFF, r.why("rpm"));
                    eq(Valid.OFF, r.why("torque"));
                    r.stays("还是 0", 2200, () -> r.rpm() == 0 && Double.isNaN(r.live("throttle")) && Double.isNaN(r.live("torque")));
                    r.car.putAll(Map.of("rpm", 260.0, "eng", 1.0));
                    Thread.sleep(200);
                    r.car.putAll(Map.of("rpm", 1180.0, "eng", 2.0, "pedal", 9.0));
                    r.eng = 2;
                    r.await("转起来", 3000, r::four);
                    eq("总线", r.src());
                    eq(null, r.why("rpm"));
                    r.car.putAll(Map.of("rpm", 0.0, "eng", 0.0));
                    r.eng = 0;
                    r.await("停下来", 2000, () -> r.rpm() == 0 && r.c().live.get("throttle") == null && r.c().live.get("torque") == null);
                    r.await("又写明", 1000, () -> OFF.equals(r.src()));
                    r.stays("还是 0", 300, () -> r.rpm() == 0);
                }
            });
            g.test("转速放错了地方，和发动机状态对不上：不给人看，油门照样有", () -> {
                try (Rig r = new Rig(x -> { x.eng = 0; x.b.signals = "shut"; x.b.wrong = true; x.car.putAll(Map.of("rpm", 0.0, "eng", 0.0)); })) {
                    r.await("油门", 9000, () -> r.has("pedal", 12.6, 0.7));
                    r.until("对不上", () -> r.state().contains("对不上，没有显示"));
                    eq(Valid.CLASH, r.why("rpm"));
                    r.stays("不显示", 600, () -> Double.isNaN(r.rpm()) && r.has("pedal", 12.6, 0.7));
                    r.b.wrong = false;
                    r.car.putAll(Map.of("rpm", 900.0, "eng", 2.0));
                    r.reads();
                }
            });
            g.test("日志里漏了“发动机转起来”那一行：总线说转着就是转着，页面上的发动机状态也跟着改", () -> {
                for (String way : new String[]{"", "shut"}) try (Rig r = new Rig(x -> { x.b.signals = way; x.eng = 0; x.car.putAll(Map.of("rpm", 0.0, "eng", 0.0)); })) {
                    r.await("停着", 9000, () -> r.rpm() == 0 && r.live("eng") == 0);
                    r.car.putAll(Map.of("rpm", 900.0, "eng", 2.0));
                    r.await("转速", 2000, r::four);
                    r.await("发动机状态", 5000, () -> r.live("eng") == 2);
                }
            });
        });
    }

    private static byte[] last(List<byte[]> l) { return l.get(l.size() - 1); }
}
