package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.CarShelf;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.Hub;
import com.cockpitlab.core.sig.KeyFeed;
import com.cockpitlab.core.sig.KeyGuard;
import com.cockpitlab.core.sig.KeyPlan;
import com.cockpitlab.core.sig.Live;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.sig.Sig;

import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.cockpitlab.core.sig.KeyPlan.ALL;
import static com.cockpitlab.core.sig.KeyPlan.CHECK;
import static com.cockpitlab.core.sig.KeyPlan.SHOWN;
import static com.cockpitlab.sim.T.*;

/** 向车机的适配服务问车窗、天窗：只问不改，慢慢问，出过事就先停下 */
final class KeyTests {
    private static final String WIN = "car.basic.window_status", ROOF = "car.basic.sunroof_status", DOOR = "car.basic.door_status", MODE = "car.drive_setting.drive_mode",
            TEMP = "car.basic.outside_temp", GEAR = "car.basic.gear_status", WISH = "car.off_road_info.driving_mode.state";
    private static final CarFile CAR = Logs.car(CarShelf.FIRST);

    /** 一台有假适配服务的车。日志那一边由 tick 顶替 */
    private static final class Rig implements AutoCloseable {
        final FakeKeys k = new FakeKeys();
        final Map<String, String> car = new ConcurrentHashMap<>(Map.of(KeyFeed.HELLO, "2", WIN, "{1,9,1,26}", ROOF, "0", DOOR, "{0,0,0,0,-1,-1}", MODE, "28", TEMP, "21.5", GEAR, "3", WISH, "10"));
        /** 这次启动问过的键；头一回问它的时候，那一笔却不在 */
        final Set<String> met = ConcurrentHashMap.newKeySet(), bare = ConcurrentHashMap.newKeySet();
        final Sim s = new Sim(tmp(), UiTests.SCREENS);
        volatile boolean log = true, open = true;
        volatile String gear = "P";
        volatile double speed, gps = Double.NaN;

        Rig(Consumer<Rig> first) throws Exception {
            k.car = x -> car.getOrDefault(x, "<null>");
            k.before = x -> { if (met.add(x) && !marked()) bare.add("“" + x + "”"); };
            s.keys(k);
            first.accept(this);
            s.start();
            Thread t = new Thread(() -> { while (open) { tick(); try { Thread.sleep(50); } catch (InterruptedException e) { return; } } }, "rig");
            t.setDaemon(true);
            t.start();
        }

        Cockpit c() { return s.app(); }

        private void tick() {
            Cockpit c = c();
            if (c != null && gps == gps) c.feed(Sig.SPEED, gps, "定位", 5);
            if (c == null || !log) return;
            c.live.alive(c.pf.up());
            c.feed(Sig.SPEED, speed, "t", 99);
            c.feedText(Sig.GEAR, gear, "t", 99);
            c.feed(Sig.IGNITION, 4, "t", 99);
        }

        /** 硬盘上那一笔在不在。正写到一半也算在 */
        boolean marked() {
            try { return Json.bool(Json.parseObj(Files.readString(s.machine.dir.toPath().resolve("app/keys.mark"))), "asking", false); }
            catch (IOException e) { return false; }
            catch (Json.ParseError e) { return true; }
        }

        void ui(Body x) throws Exception { c().onUi(() -> { x.run(); return null; }); }
        void start() { met.clear(); s.start(); }
        /** 应用突然没了，又被拉起来。不让它进安全模式 */
        void dies() { c().guard.quit(); s.crash("测试"); start(); }
        void again() throws Exception { ui(() -> c().sources().get(KeyFeed.LABEL).go.run()); }

        void pass(long ms) throws Exception { pass(ms, 1500); }
        void pass(long ms, long step) throws Exception { for (; ms > 0; ms -= step) { s.machine.advance(Math.min(ms, step)); Thread.sleep(90); } }
        void until(String what, Callable<Boolean> x) throws Exception {
            for (int i = 0; i < 60 && !x.call(); i++) pass(1500);
            try { await(what, 3000, x); } catch (AssertionError e) { throw new AssertionError(e.getMessage() + "，现在是“" + state() + "”"); }
        }

        String state() { Cockpit.Src x = c().sources().get(KeyFeed.LABEL); return x == null ? "" : x.state; }
        String action() { return c().sources().get(KeyFeed.LABEL).action; }
        void says(String what) throws Exception {
            try { await(what, 9000, () -> state().startsWith(what)); } catch (AssertionError e) { throw new AssertionError(e.getMessage() + "，现在是“" + state() + "”"); }
        }
        void reads(String key, Object v) throws Exception {
            try { await(key + " 是 " + v, 6000, () -> v instanceof Number n ? c().live.get(key) instanceof Number x && x.doubleValue() == n.doubleValue() : java.util.Objects.equals(v, c().live.get(key))); }
            catch (AssertionError e) { throw new AssertionError(e.getMessage() + "，现在是 " + c().live.get(key) + "，“" + state() + "”"); }
        }
        /** ms 毫秒里一句也没问 */
        void quiet(long ms) throws Exception {
            int n = k.asked.size(), o = k.opens;
            Thread.sleep(ms);
            eq(List.of(), k.asked.subList(n, k.asked.size()));
            eq(o, k.opens);
        }
        /** 问了一阵没出事，那一笔划掉了 */
        void proven() throws Exception { until("划掉那一笔", () -> !marked() && c().prefs.num("keysGood", 0) == 1); }
        /** 仪表投上了，人去看别的应用了。画面只说要这几样 */
        void cast(String need) throws Exception {
            ui(() -> { c().foregroundOnly(false); c().project("cluster", c().target("cluster").id, true); c().confirm("cluster"); c().onBackground(); });
            c().stat("cluster", Json.map("fps", 60, "need", need));
        }
        int times(String key) { return Collections.frequency(k.asked, key); }

        @Override public void close() {
            open = false;
            s.quit();
            eq(Set.of(), bare);
            for (String t : k.threads) eq("keys-ask", t);
        }
    }

    /** 只排时间，时刻自己走，每句马上就有回答 */
    private static final class Minutes {
        final KeyPlan p;
        long now = 1000000, last = -1, least = Long.MAX_VALUE;
        int most;
        /** 每个键上次是什么时候问的、最长隔了多久 */
        final Map<String, Long> at = new HashMap<>(), gap = new HashMap<>();

        Minutes(CarFile f) { p = new KeyPlan(f, KeyFeed.HELLO); }

        /** 走这么久，返回每个键问了几次 */
        Map<String, Integer> run(long ms, boolean log, int who) {
            Map<String, Integer> n = new TreeMap<>();
            Deque<Long> sec = new ArrayDeque<>();
            gap.clear();
            least = Long.MAX_VALUE;
            most = 0;
            for (long to = now + ms; now < to; now += 10) {
                KeyPlan.Ask a = p.next(now, log, who);
                if (a == null) continue;
                if (last >= 0) least = Math.min(least, now - last);
                last = now;
                n.merge(a.key, 1, Integer::sum);
                Long was = at.put(a.key, now);
                if (was != null) gap.merge(a.key, now - was, Math::max);
                p.heard(a, "1", false, now);
                sec.addLast(now);
                while (sec.getFirst() <= now - 1000) sec.removeFirst();
                most = Math.max(most, sec.size());
            }
            return n;
        }
    }

    /** 像仿真页面上的按钮那样 */
    private static void act(int port, Object... kv) throws IOException {
        HttpURLConnection h = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/sim/do").toURL().openConnection(Proxy.NO_PROXY);
        h.setDoOutput(true);
        h.getOutputStream().write(Json.write(Json.map(kv)).getBytes(StandardCharsets.UTF_8));
        eq(200, h.getResponseCode());
    }

    private static int sum(Map<String, Integer> n) { return n.values().stream().mapToInt(x -> x).sum(); }

    private static CarFile file(Object... keys) throws IOException { return CarFile.read(Json.write(Json.map("format", 1, "id", "my-car", "name", "我的车", "keys", List.of(keys)))); }

    private static final class Clock implements Guard.Clock {
        long up = 200000;
        String boot = "1", app = "a";
        @Override public long wall() { return 1767225600000L + up; }
        @Override public long up() { return up; }
        @Override public String bootId() { return boot; }
        @Override public String installId() { return app; }
    }

    static void add() {
        SUITES.put("适配服务", g -> {
            g.test("默认就开着，停着车接上，先问电源；车窗、天窗都对，动了跟着变", () -> {
                try (Rig r = new Rig(x -> { })) {
                    eq(true, r.c().keysOn());
                    r.says("正常：车窗、天窗、车外温度");
                    eq(KeyFeed.HELLO, r.k.asked.get(0));
                    eq(1, r.k.opens);
                    for (String k : new String[]{"wFL", "wRL", "roof"}) r.reads(k, 0);
                    for (String k : new String[]{"wFR", "wRR"}) r.reads(k, 1);
                    near(21.5, r.c().truth.num(Sig.OUT_TEMP, r.c().pf.up()), 0);
                    r.car.put(WIN, "{14,1,1,1}");
                    r.car.put(ROOF, "100");
                    for (String k : new String[]{"wFL", "roof"}) r.reads(k, 1);
                    for (String k : new String[]{"wFR", "wRL", "wRR"}) r.reads(k, 0);
                    // 它自己管有没有效，画面不看日志还在不在走
                    eq(3, Json.arr(Json.obj(Json.parseObj(r.c().live.diff(0, r.c().pf.up(), 0)).get("v")).get("roof")).size());
                    // 四扇窗一个键，只问一次
                    int n = r.times(WIN);
                    Thread.sleep(2000);
                    yes(r.times(WIN) - n <= 3, "两秒问了 " + (r.times(WIN) - n) + " 次");
                }
            });
            g.test("回答看不懂、说没有，就收回，不留旧的", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads("wFR", 1);
                    r.reads("roof", 0);
                    r.car.put(WIN, "{-1,77,1}");
                    r.car.put(ROOF, "<null>");
                    for (String k : new String[]{"wFL", "wFR", "wRR", "roof"}) r.reads(k, null);
                    r.reads("wRL", 0);
                    r.says("正常：车窗、车外温度");
                }
            });
        });

        SUITES.put("适配服务头一次", g -> {
            g.test("头一次要停好车；问过没事以后，开着车也问", () -> {
                try (Rig r = new Rig(x -> x.log = false)) {
                    r.says("等实车数据");
                    r.gear = "D";
                    r.speed = 30;
                    r.log = true;
                    r.says("头一次要停好车、挂 P 挡");
                    r.quiet(500);
                    eq(0, r.k.opens);
                    yes(!r.marked(), "没问就记了");
                    r.gear = "P";
                    r.speed = 0;
                    r.reads("wFR", 1);
                    yes(r.marked(), "问着的时候没有那一笔");
                    // 还没看出有没有事就开走了，先停下
                    r.gear = "D";
                    r.says("头一次要停好车、挂 P 挡");
                    r.reads("wFR", null);
                    eq(0, (int) r.c().prefs.num("keysGood", 0));
                    r.gear = "P";
                    r.proven();
                    r.gear = "D";
                    r.speed = 60;
                    Thread.sleep(300);
                    int n = r.times(WIN);
                    await("接着问", 4000, () -> r.times(WIN) > n + 1);
                    r.says("正常：车窗");
                }
            });
            g.test("一行日志都读不到的车：等一分钟，卫星说没在走就开始问，在走就再等", () -> {
                try (Rig r = new Rig(x -> x.log = false)) {
                    r.pass(45000, 9000);
                    eq("等实车数据", r.state());
                    r.gps = 40;
                    r.pass(18000, 9000);
                    r.says("头一次要停好车");
                    eq("头一次要停好车", r.state());
                    eq(0, r.k.opens);
                    r.gps = 1;
                    r.reads("wFR", 1);
                    yes(r.marked(), "没有先记一笔");
                    r.proven();
                    r.gps = 60;
                    Thread.sleep(200);
                    int n = r.times(WIN);
                    await("接着问", 4000, () -> r.times(WIN) > n + 1);
                }
                // 没有卫星也行；日志来过又断了的，不算读不到
                try (Rig r = new Rig(x -> x.log = false)) { r.pass(63000, 9000); r.reads("wFR", 1); }
                try (Rig r = new Rig(x -> x.gear = "D")) {
                    r.says("头一次要停好车、挂 P 挡");
                    r.log = false;
                    r.pass(72000, 9000);
                    r.says("等实车数据");
                    eq(0, r.k.opens);
                }
            });
        });

        SUITES.put("适配服务开关", g -> {
            g.test("关掉就一句也不问，车窗也收回；下次启动还是关着；再打开又有", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads("wFR", 1);
                    eq(false, LiveTests.ask(new PageApi(r.c()), "keys", "on", false).get("keys"));
                    eq("已关掉", r.state());
                    r.reads("wFR", null);
                    yes(!r.marked(), "那一笔还在");
                    Thread.sleep(100);
                    r.quiet(700);
                    r.s.quit();
                    r.start();
                    eq(false, r.c().keysOn());
                    eq("已关掉", r.state());
                    r.quiet(700);
                    eq(true, LiveTests.ask(new PageApi(r.c()), "keys", "on", true).get("keys"));
                    r.reads("wFR", 1);
                }
            });
            g.test("没有画面要用，过半分钟歇着；要用了马上接着问", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads("wFR", 1);
                    r.ui(() -> r.c().onBackground());
                    r.pass(21000);
                    yes(r.state().startsWith("正常"), "走开一会儿就歇了");
                    r.until("歇着", () -> r.state().equals("没有画面要用，先歇着"));
                    eq(null, r.action());
                    r.reads("wFR", null);
                    r.quiet(600);
                    r.ui(() -> r.c().onForeground());
                    r.reads("wFR", 1);
                }
            });
        });

        SUITES.put("适配服务和日志", g -> {
            g.test("没核对过的，开着应用才问，答了也不给画面；只投着仪表就不问", () -> {
                try (Rig r = new Rig(x -> x.car.put(WISH, "12"))) {
                    await("问过", 9000, () -> r.times(WISH) > 0);
                    Thread.sleep(200);
                    eq(null, r.c().live.get("modeAsk"));
                    String rows = Json.write(r.c().heard());
                    yes(rows.contains("适配 " + WISH) && rows.contains("\"v\":\"snow\""), "数据页上没有");
                    r.cast("rpm");
                    r.until("不是样样都要了", () -> !r.c().needed(Needs.PEDAL));
                    Thread.sleep(300);
                    int n = r.k.asked.size();
                    r.pass(6000, 500);
                    Set<String> since = new TreeSet<>(r.k.asked.subList(n, r.k.asked.size()));
                    yes(since.contains(WIN) && !since.contains(WISH), "问了 " + since);
                    r.ui(() -> r.c().onForeground());
                    await("又问了", 9000, () -> r.k.asked.subList(n, r.k.asked.size()).contains(WISH));
                }
            });
            g.test("日志里一直没写油量、总里程：用这里问到的；日志写了再听日志的", () -> {
                String oil = "car.basic.remain_fuel_percentage";
                try (Rig r = new Rig(x -> x.car.putAll(Map.of(oil, "49", "car.basic.total_odometer", "12345", "car.ev_info.cur_battery_power_percentage", "72", "car.basic.avg_fuel_consumption", "7.6")))) {
                    r.reads("fuel", 49);
                    r.reads("odo", 12345);
                    r.reads("soc", 72);
                    r.reads("fuelAvg", 7.6);
                    Hub h = r.c().hub();
                    Rule said = r.c().car().lines.stream().filter(x -> x.what == What.fuel && !x.guess).findFirst().orElseThrow();
                    h.on(Rule.Kind.LOG);
                    h.log(said, new double[]{615, 0, 0, 0}, -1, r.c().pf.up(), false);
                    r.reads("fuel", 61.5);
                    int n = r.times(oil);
                    r.until("又问过油量", () -> r.times(oil) > n);
                    Thread.sleep(200);
                    eq(61.5, ((Number) r.c().live.get("fuel")).doubleValue());
                }
            });
            g.test("日志里也有的听日志的；日志断了由它顶上，回来了再换回去", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.says("正常：车窗、天窗、车外温度");
                    r.proven();
                    Hub h = r.c().hub();
                    Rule mode = r.c().car().lines.stream().filter(x -> x.what == What.mode && !x.guess).findFirst().orElseThrow();
                    h.on(Rule.Kind.LOG);
                    h.log(mode, new double[]{4, 0, 0, 0}, -1, r.c().pf.up(), false);
                    r.reads("mode", "sand");
                    int n = r.times(MODE);
                    await("又问过驾驶模式", 9000, () -> r.times(MODE) > n);
                    eq("sand", r.c().live.get("mode"));
                    r.log = false;
                    h.off(Rule.Kind.LOG);
                    r.s.machine.advance(7000);
                    r.reads("mode", "std");
                    r.says("正常：车窗、天窗、车外温度、车门、驾驶模式");
                    r.log = true;
                    h.on(Rule.Kind.LOG);
                    h.log(mode, new double[]{4, 0, 0, 0}, -1, r.c().pf.up(), false);
                    r.reads("mode", "sand");
                    await("后备的不算了", 3000, () -> r.state().equals("正常：车窗、天窗、车外温度"));
                }
            });
        });

        SUITES.put("适配服务的毛病", g -> {
            g.test("没有这个服务、认不出、不让读、断了、不回答：说得出原因，好了能接上", () -> {
                for (String[] f : new String[][]{{"none", KeyFeed.NONE}, {"other", "这台车机的适配服务不认识，不读"}, {"deny", "没读到：车机不让读"}, {"dead", "没读到：服务断开了"}, {"slow", "没读到：两秒没有回答"}})
                    try (Rig r = new Rig(x -> x.k.fault = f[0])) {
                        boolean none = f[0].equals("none");
                        r.says(f[1]);
                        eq(f[1], r.state());
                        eq(none ? null : "再试", r.action());
                        eq(null, r.c().live.get("wFR"));
                        // 根本没有这个服务，就不算碰过它
                        eq(!none, r.marked());
                        r.k.fault = "";
                        if (none) r.until("自己接上", () -> r.state().startsWith("正常")); else r.again();
                        r.reads("wFR", 1);
                    }
                try (Rig r = new Rig(x -> x.k.fault = "odd")) {
                    r.says("接上了，还没有用得上的");
                    eq(null, r.c().live.get("wFR"));
                }
            });
            g.test("不回答的时候界面照样动，也不会越堵越多", () -> {
                try (Rig r = new Rig(x -> x.k.fault = "slow")) {
                    await("去接了", 6000, () -> r.k.opens == 1);
                    long t = System.nanoTime();
                    for (int i = 0; i < 20; i++) r.ui(() -> { });
                    yes(System.nanoTime() - t < 1_500_000_000L * SLOW, "界面卡住了");
                    r.says("没读到：两秒没有回答");
                    // 那一句还没回来，再试也不去敲第二下
                    r.again();
                    Thread.sleep(150);
                    eq("正在连接", r.state());
                    r.says("没读到：两秒没有回答");
                    eq(1, r.k.opens);
                    yes(r.marked(), "还没回来就划掉了");
                    t = System.nanoTime();
                    r.ui(() -> r.c().keys(false));
                    yes(System.nanoTime() - t < 1_000_000_000L * SLOW, "关的时候卡住了");
                    r.k.fault = "";
                    r.ui(() -> r.c().keys(true));
                    r.until("接上", () -> r.state().startsWith("正常"));
                }
            });
            g.test("接不上就一次比一次等得久：5、10、30、60 秒，再后面五分钟", () -> {
                List<Long> at = new java.util.concurrent.CopyOnWriteArrayList<>();
                try (Rig r = new Rig(x -> { x.k.fault = "dead"; x.k.before = k -> at.add(x.c() == null ? 0 : x.c().pf.up()); })) {
                    r.c().prefs.set("keysGood", 1);
                    r.c().need(Needs.ALL, 3600000);
                    int[] waits = {5, 10, 30, 60, 300, 300};
                    for (int i = 0; i < waits.length; i++) {
                        int n = i + 1;
                        await("第 " + n + " 次", 6000, () -> at.size() >= n);
                        for (int k = 0; k < 40 && at.size() == n; k++) r.pass(waits[i] * 100, waits[i] * 100);
                        double sec = (at.get(n) - at.get(i)) / 1000.0;
                        yes(sec >= waits[i] && sec < waits[i] * 1.6 + 2, "第 " + n + " 次以后等了 " + sec + " 秒 " + at);
                    }
                    eq(Set.of(), Set.copyOf(r.k.asked));
                }
            });
        });

        SUITES.put("适配服务断开", g -> {
            g.test("照着提示核对数据时，日志让给了采集：这边照样问，回答记进采集里", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads("wFR", 1);
                    // 头一次还没满 20 秒，日志就停了
                    eq(null, r.c().onUi(() -> r.c().cap.start(Capture.CHECK, List.of())));
                    r.k.bad.add(ROOF);
                    r.log = false;
                    r.s.machine.advance(9000);
                    Thread.sleep(500);
                    int w = r.times(WIN), d = r.times(DOOR);
                    await("车窗、车门各又问了两次", 5000, () -> r.times(WIN) - w >= 2 && r.times(DOOR) - d >= 2);
                    File[] work = new File(r.s.machine.dir, "app/cap-work").listFiles(File::isDirectory);
                    Callable<String> tape = () -> Files.readString(work[0].toPath().resolve("timeline.txt"));
                    await("都记下了", 4000, () -> tape.call().contains(WIN + " {1,9,1,26}") && tape.call().contains(ROOF + " 报错"));
                    r.car.put(WIN, "{1,9,1,1}");
                    await("关窗记下了", 4000, () -> tape.call().contains(WIN + " {1,9,1,1}"));
                    r.c().cap.act("cancel");
                    await("停下", 15000, () -> !r.c().cap.busy());
                }
            });
            g.test("读着读着断了：先留着，几秒接不回来就收回；好了自己接上", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads("wFR", 1);
                    r.k.fault = "dead";
                    r.says("没读到：服务断开了");
                    eq(1L, r.c().live.get("wFR"));
                    r.until("收回", () -> r.c().live.get("wFR") == null);
                    r.k.fault = "";
                    r.until("自己接上", () -> r.state().startsWith("正常"));
                    r.reads("wFR", 1);
                }
            });
            g.test("只有一个键报错：别的照问，不用断开", () -> {
                try (Rig r = new Rig(x -> x.k.bad.add(ROOF))) {
                    r.says("正常：车窗、车外温度");
                    int n = r.times(WIN);
                    Thread.sleep(2600);
                    yes(r.times(WIN) > n, "别的也不问了");
                    eq(1, r.times(ROOF));
                    eq(null, r.c().live.get("roof"));
                    eq(1, r.k.opens);
                }
            });
        });

        SUITES.put("适配服务重启以后", g -> {
            g.test("问着的时候车机重启了：锁住，一句也不问，点“再试”从头来", () -> {
                try (Rig r = new Rig(x -> { })) {
                    r.reads("wFR", 1);
                    yes(r.marked(), "没有先记一笔");
                    r.s.reboot("测试");
                    r.start();
                    r.says(KeyGuard.BOOT);
                    eq("再试", r.action());
                    r.quiet(600);
                    r.s.quit();
                    r.start();
                    r.says(KeyGuard.BOOT);
                    r.quiet(600);
                    // 再试也要先停好车
                    r.c().prefs.set("keysGood", 1);
                    r.gear = "D";
                    r.again();
                    r.says("头一次要停好车、挂 P 挡");
                    r.gear = "P";
                    r.reads("wFR", 1);
                    // 正常退出以后再断电，不算
                    r.s.quit();
                    r.s.reboot("测试");
                    r.start();
                    r.reads("wFR", 1);
                    // 问了一阵没事，再断电也不算
                    r.proven();
                    r.s.reboot("测试");
                    r.start();
                    r.reads("wFR", 1);
                }
            });
            g.test("问着的时候应用没了：歇一会儿再问，一次比一次久，第三次锁住", () -> {
                try (Rig r = new Rig(x -> { })) {
                    for (int rest : new int[]{30, 120}) {
                        r.reads("wFR", 1);
                        r.dies();
                        r.says("上次读着的时候应用退出了，过一会儿再读");
                        eq("再试", r.action());
                        int n = r.k.asked.size();
                        r.pass((rest - 8) * 1000L, 5000);
                        eq(n, r.k.asked.size());
                        r.until("歇够了", () -> r.state().startsWith("正常"));
                    }
                    r.dies();
                    r.says(KeyGuard.GONE);
                    r.quiet(600);
                    r.again();
                    r.reads("wFR", 1);
                    // 换了新版，原来的那个是被系统收掉的，不算
                    r.s.machine.install++;
                    r.dies();
                    r.reads("wFR", 1);
                }
            });
            g.test("安全模式下不问", () -> {
                try (Rig r = new Rig(x -> x.gear = "D")) {
                    for (int i = 0; i < 2; i++) { r.says("头一次"); r.s.crash("测试"); r.start(); }
                    r.says("安全模式下不读");
                    r.gear = "P";
                    r.quiet(700);
                }
            });
        });

        SUITES.put("适配服务和车型配置", g -> {
            g.test("换成没有这些键的配置：那一行没了，一句也不问；换成别的键就问别的键", () -> {
                try (Rig r = new Rig(x -> x.car.put("car.my.roof", "7"))) {
                    r.reads("wFR", 1);
                    String none = r.c().cars.add(Json.write(Json.map("format", 1, "id", "no-keys", "name", "没有键的车")));
                    String own = r.c().cars.add(Json.write(file(Json.map("what", "roof", "key", "car.my.roof", "every", 0.5, "on", "7", "off", "1")).json()));
                    Consumer<String> use = id -> { try { r.ui(() -> r.c().useCar(id)); } catch (Exception e) { throw new IllegalStateException(e); } };
                    use.accept(none);
                    eq(null, r.c().keysOn());
                    eq("", r.state());
                    eq(null, r.c().live.get("wFR"));
                    Thread.sleep(100);
                    r.quiet(600);
                    // 拨一下开关也不该冒出来
                    r.ui(() -> r.c().keys(true));
                    eq("", r.state());
                    use.accept(own);
                    int n = r.k.asked.size();
                    r.reads("roof", 1);
                    r.says("正常：天窗");
                    eq(Set.of(KeyFeed.HELLO, "car.my.roof"), Set.copyOf(r.k.asked.subList(n, r.k.asked.size())));
                    use.accept(CarShelf.FIRST);
                    r.reads("wFR", 1);
                    r.reads("roof", 0);
                }
            });
            g.test("没有这个接口的地方（手机上）：什么都不出现", () -> {
                try (Rig r = new Rig(x -> x.s.machine.keys = null)) {
                    r.pass(3000);
                    eq(null, r.c().keysOn());
                    eq("", r.state());
                    eq(null, r.c().keys.facts());
                    eq(null, LiveTests.ask(new PageApi(r.c()), "state").get("keys"));
                }
            });
            g.test("报告里有：接上没有、问了几句、最慢一句、每个键最后的回答；像车架号的涂掉", () -> {
                try (Rig r = new Rig(x -> { x.car.put(TEMP, "LTESTF4A57MH12345 warm"); x.k.bad.add(ROOF); })) {
                    r.reads("wFR", 1);
                    await("问过车外温度", 6000, () -> r.times(TEMP) > 0 && r.times(GEAR) > 0);
                    r.k.fault = "dead";
                    r.says("没读到");
                    Map<String, Object> f = Json.obj(Json.parseObj(Json.write(r.c().report())).get("keys")), last = Json.obj(f.get("last"));
                    eq(true, f.get("open"));
                    eq("服务断开了", f.get("why"));
                    yes(Json.num(f, "asked", 0) > 5 && Json.num(f, "errors", 0) >= 2 && f.containsKey("slowest"), "" + f);
                    yes(String.valueOf(last.get(WIN)).endsWith("：{1,9,1,26}"), "" + last.get(WIN));
                    yes(String.valueOf(last.get(ROOF)).contains("报错 1 次"), "" + last.get(ROOF));
                    eq("1：** warm", last.get(TEMP));
                    // 只有车型配置里的键，加上头一句
                    Set<String> all = new TreeSet<>(Set.of(KeyFeed.HELLO));
                    for (Rule k : CAR.keys) all.add(k.key);
                    eq(all, new TreeSet<>(last.keySet()));
                }
            });
            g.test("仿真页面上拨窗户、换一种毛病，应用马上跟着变；两处都有的说得一样", () -> {
                try (FakeQnx q = new FakeQnx(0, false)) {
                    Sim s = new Sim(tmp(), UiTests.SCREENS);
                    s.qnx(q);
                    s.keys(new FakeKeys());
                    int port = new WebSim(s, q, new File("web"), tmp()).start(0);
                    s.onStart = c -> { c.prefs.set("keysGood", 1); c.qnxLink(true); };
                    Cockpit c = s.start();
                    await("每个键都问过了", 9000, () -> Json.obj(c.keys.facts().get("last")).values().stream().noneMatch(java.util.Objects::isNull) && "std".equals(c.live.get("mode")));
                    // 接上以后变了的才好比：接上以前的日志不算现在的
                    act(port, "set", Json.map("wRL", 26, "roof", 100, "mode", 3, "dFL", 1, "dFR", 1, "dRL", 1, "dRR", 1, "low", 0, "high", 1));
                    await("窗户开了", 6000, () -> Long.valueOf(1).equals(c.live.get("wRL")) && Long.valueOf(1).equals(c.live.get("roof")) && Long.valueOf(0).equals(c.live.get("wFL")));
                    Set<What> both = new TreeSet<>(Set.of(What.mode, What.dFL, What.dFR, What.dRL, What.dRR, What.low, What.high, What.soc, What.range));
                    await("日志和它比过", 15000, () -> { for (Rule r : c.car().keys) if (c.track().same(r) > 0) both.remove(r.what); return both.isEmpty(); });
                    for (Rule r : c.car().keys) yes(c.track().off(r) == 0, r.what.name + " 和日志说的不一样：" + Json.write(c.track().facts(c.pf.up())));
                    act(port, "do", "keys", "fault", "deny");
                    await("不让读", 6000, () -> c.sources().get(KeyFeed.LABEL).state.equals("没读到：车机不让读"));
                    act(port, "do", "keys", "fault", "");
                    await("又好了", 6000, () -> c.sources().get(KeyFeed.LABEL).state.startsWith("正常：车窗、天窗"));
                    s.quit();
                }
            });
            g.test("虚拟车的回答，车型配置里的每一条都读得懂", () -> {
                try (FakeQnx q = new FakeQnx(0, false)) {
                    VirtualCar v = new VirtualCar(q);
                    v.set("lever", 0);
                    for (Rule r : CAR.keys) if (r.what != What.mode || !r.guess) yes(r.what.words != null ? r.word(v.key(r.key)) != null : r.num(v.key(r.key)) != Rule.NONE, r.from() + " 回答 " + v.key(r.key));
                    String[] modes = {"std", "4h", "snow", "mud", "sand", "low"};
                    for (int i = 0; i < modes.length; i++) {
                        v.set("mode", i);
                        for (What w : new What[]{What.mode, What.modeAsk}) {
                            String got = null;
                            for (Rule r : CAR.keys) if (r.what == w && got == null) got = r.word(v.key(r.key));
                            eq(modes[i], got);
                        }
                    }
                    v.set("wRL", 26);
                    eq("{1,1,26,1}", v.key(WIN));
                    eq("<null>", v.key("car.basic.nothing"));
                }
            });
        });

        SUITES.put("适配服务的节奏", g -> {
            Set<String> main = new TreeSet<>(), spare = new TreeSet<>(), every = new TreeSet<>();
            for (Rule r : CAR.keys) { every.add(r.key); if (!r.guess) (r.spare ? spare : main).add(r.key); }

            g.test("日志在走、只投着画面：车窗天窗一秒一次，日志里也有的二十秒一次，没核对过的不问", () -> {
                Minutes m = new Minutes(CAR);
                eq(Set.of(WIN, ROOF, TEMP), main);
                m.run(20000, true, SHOWN);
                Map<String, Integer> n = m.run(600000, true, SHOWN);
                Set<String> want = new TreeSet<>(main);
                want.addAll(spare);
                eq(want, n.keySet());
                for (String k : main) near(k.equals(TEMP) ? 60 : 600, n.get(k), 30);
                // 总里程半分钟问一次就够
                for (String k : spare) near(k.equals("car.basic.total_odometer") ? 20 : 30, n.get(k), 2);
                yes(sum(n) < 600 * 3, "十分钟问了 " + sum(n) + " 句");
                yes(m.gap.get(WIN) <= 1300 && m.least >= 100, "车窗最长隔 " + m.gap.get(WIN) + "，两句最短隔 " + m.least);
                yes(m.most <= 4, "一秒里问了 " + m.most + " 句，没有匀开");
            });
            g.test("日志断了：后备的照原来的快慢问", () -> {
                Map<String, Integer> n = new Minutes(CAR).run(600000, false, SHOWN);
                near(600, n.get(MODE), 30);
                near(300, n.get(DOOR), 15);
                near(60, n.get(TEMP), 3);
                yes(sum(n) < 600 * 6, "十分钟问了 " + sum(n) + " 句");
            });
            g.test("开着应用，样样都问：一秒最多十句，车窗还是一两秒一次，每个键都轮得到", () -> {
                Minutes m = new Minutes(CAR);
                m.run(20000, true, ALL);
                Map<String, Integer> n = m.run(600000, true, ALL);
                eq(every, n.keySet());
                yes(m.most <= 10 && m.least >= 100 && sum(n) <= 6000, "一秒 " + m.most + " 句，十分钟 " + sum(n) + " 句");
                yes(m.gap.get(WIN) < 1700 && m.gap.get(ROOF) < 1700, "车窗最长隔 " + m.gap.get(WIN));
            });
            g.test("核对数据时：门窗、灯、挡位、差速锁不到两秒一轮，慢慢变的往后放；一秒还是最多十句", () -> {
                Set<What> idle = Set.of(What.ready, What.ignition, What.gearNo);
                // 一条都没核对过的车型也一样
                Map<String, Object> all = CAR.json();
                for (Object o : Json.arr(all.get("keys"))) Json.obj(o).put("try", true);
                for (CarFile f : List.of(CAR, CarFile.read(Json.write(all)))) {
                    Minutes m = new Minutes(f);
                    m.run(20000, false, CHECK);
                    eq(every, m.run(300000, false, CHECK).keySet());
                    yes(m.most <= 10 && m.least >= 100, "一秒 " + m.most + " 句");
                    for (Rule r : f.keys) {
                        long most = r.what.near == 0 && !idle.contains(r.what) ? 1900 : 50000;
                        yes(m.gap.get(r.key) <= most, r.what.name + " 最长隔了 " + m.gap.get(r.key));
                    }
                }
            });
            g.test("规则再多也是一秒十句，一起放慢，谁也不落下", () -> {
                List<Object> l = new ArrayList<>();
                for (int i = 0; i < 60; i++) l.add(Json.map("what", "roof", "key", "car.my.k" + i, "every", 0.5));
                Minutes m = new Minutes(file(l.toArray()));
                Map<String, Integer> n = m.run(300000, false, SHOWN);
                eq(60, n.size());
                yes(m.most <= 10 && m.least >= 100, "一秒 " + m.most + " 句");
                yes(Collections.max(n.values()) - Collections.min(n.values()) <= 2 && sum(n) > 2500, "" + n);
            });
            g.test("同一个键几条规则，合起来问一次，照最勤的那条；没核对过的不算", () -> {
                CarFile f = file(Json.map("what", "wFL", "key", "car.my.w", "every", 6), Json.map("what", "wFR", "key", "car.my.w", "index", 1, "every", 2), Json.map("what", "wRL", "key", "car.my.w", "index", 2, "every", 0.5, "try", true));
                near(150, new Minutes(f).run(300000, false, SHOWN).get("car.my.w"), 5);
                near(600, new Minutes(f).run(300000, false, ALL).get("car.my.w"), 20);
            });
            g.test("刚接上、别的还没轮完，车窗照样一秒一次", () -> {
                Minutes m = new Minutes(CAR);
                m.run(5000, true, ALL);
                yes(m.gap.get(WIN) <= 1300 && m.gap.get(ROOF) <= 1300, "车窗最长隔 " + m.gap.get(WIN));
                eq(every, m.at.keySet());
            });
            g.test("头一轮先问只有这里才有的，再问后备的，没核对过的在最后", () -> {
                Minutes m = new Minutes(CAR);
                List<String> l = new ArrayList<>();
                for (; l.size() < every.size(); m.now += 10) { KeyPlan.Ask a = m.p.next(m.now, true, ALL); if (a != null && !l.contains(a.key)) l.add(a.key); }
                l.remove(KeyFeed.HELLO);
                eq(main, new TreeSet<>(l.subList(0, main.size())));
                eq(spare, new TreeSet<>(l.subList(main.size(), main.size() + spare.size())));
            });
            g.test("日志里刚变过的，十秒里勤着点问，两边好比；日志里没有的不算后备", () -> {
                Minutes m = new Minutes(CAR);
                Live v = new Live("x");
                v.text("mode", "std", m.now);
                m.p.look(v, m.now);
                m.run(20000, true, SHOWN);
                near(3, m.run(60000, true, SHOWN).get(MODE), 1);
                v.text("mode", "sand", m.now);
                m.p.look(v, m.now);
                yes(m.run(700, true, SHOWN).containsKey(MODE), "没有马上去问");
                near(9, m.run(9300, true, SHOWN).get(MODE), 1);
                m.p.look(v, m.now);
                near(3, m.run(60000, true, SHOWN).get(MODE), 1);
                // 样样都问、排得满满的时候，没核对过的也一样插到前面
                m.run(20000, true, ALL);
                v.text("gear", "P", m.now);
                v.put("odo", 100, m.now);
                m.p.look(v, m.now);
                m.run(3000, true, ALL);
                v.text("gear", "D1", m.now);
                v.put("odo", 101, m.now);
                m.p.look(v, m.now);
                Set<String> soon = m.run(400, true, ALL).keySet();
                yes(soon.contains(GEAR) && !soon.contains("car.basic.total_odometer"), "先问了 " + soon);
                CarFile f = file(Json.map("what", "roof", "key", "car.my.roof", "every", 1, "spare", true));
                near(60, new Minutes(f).run(60000, true, SHOWN).get("car.my.roof"), 3);
            });
            g.test("太久没有回答的收回，只说一次；慢慢问的等得久一些", () -> {
                Minutes m = new Minutes(CAR);
                m.run(60000, true, SHOWN);
                long from = m.now;
                eq(List.of(), m.p.stale(from + 4900));
                List<String> gone = m.p.stale(from + 7200).stream().map(r -> r.what.name()).sorted().toList();
                eq(List.of("roof", "wFL", "wFR", "wRL", "wRR"), gone);
                eq(List.of(), m.p.stale(from + 7300));
                eq(List.of(), m.p.stale(from + 19000));
                yes(m.p.stale(from + 61000).stream().anyMatch(r -> r.what == What.mode), "驾驶模式没有收回");
            });
            g.test("报错的键一分钟才再问，只提一次；答对了照原来的快慢", () -> {
                Minutes m = new Minutes(file(Json.map("what", "roof", "key", "car.my.roof", "every", 1)));
                List<Long> at = new ArrayList<>();
                int told = 0;
                for (long to = m.now + 200000; m.now < to; m.now += 10) {
                    KeyPlan.Ask a = m.p.next(m.now, true, SHOWN);
                    if (a == null) continue;
                    at.add(m.now);
                    if (m.p.heard(a, null, at.size() < 4, m.now)) told++;
                }
                eq(1, told);
                for (int i = 1; i < 4; i++) eq(60000, at.get(i) - at.get(i - 1));
                yes(at.size() > 18, "好了也没有问得勤起来 " + at.size());
            });
        });

        SUITES.put("适配服务的防护", g -> {
            g.test("正常用完、问着没事：下次什么也不说", () -> {
                File d = tmp();
                Clock c = new Clock();
                for (boolean good : new boolean[]{true, false}) {
                    KeyGuard k = new KeyGuard(d, c);
                    yes(k.lock().isEmpty() && k.rest() == 0 && k.note() == null, k.lock() + k.note());
                    eq(true, k.begin());
                    k.end(good);
                    c.boot += "1";
                }
            });
            g.test("问着的时候车机重启：锁住，再开几次都锁着，“再试”才解开", () -> {
                File d = tmp();
                Clock c = new Clock();
                new KeyGuard(d, c).begin();
                c.boot = "2";
                c.up = 90000;
                KeyGuard k = new KeyGuard(d, c);
                eq(KeyGuard.BOOT, k.lock());
                eq(KeyGuard.BOOT, k.note());
                c.boot = "3";
                k = new KeyGuard(d, c);
                eq(KeyGuard.BOOT, k.lock());
                eq(null, k.note());
                k.again();
                eq("", k.lock());
                eq("", new KeyGuard(d, c).lock());
            });
            g.test("只是应用没了：歇 30 秒、两分钟，第三次锁住；中间好过就从头数", () -> {
                File d = tmp();
                Clock c = new Clock();
                new KeyGuard(d, c).begin();
                for (long rest : new long[]{30000, 120000}) {
                    c.up += 40000;
                    KeyGuard k = new KeyGuard(d, c);
                    eq("", k.lock());
                    eq(c.up + rest, k.rest());
                    yes(k.note().contains(rest / 1000 + " 秒后再读"), k.note());
                    // 歇着的时候又没了，不再加
                    eq(c.up + rest, new KeyGuard(d, c).rest());
                    k.begin();
                }
                eq(KeyGuard.GONE, new KeyGuard(d, c).lock());
                d = tmp();
                new KeyGuard(d, c).begin();
                KeyGuard k = new KeyGuard(d, c);
                k.begin();
                k.end(true);
                k.begin();
                eq(c.up + 30000, new KeyGuard(d, c).rest());
            });
            g.test("换了新版、隔了半小时以上的，不算“又”", () -> {
                File d = tmp();
                Clock c = new Clock();
                new KeyGuard(d, c).begin();
                c.app = "b";
                KeyGuard k = new KeyGuard(d, c);
                yes(k.lock().isEmpty() && k.rest() == 0, k.lock() + k.rest());
                k.begin();
                k = new KeyGuard(d, c);
                k.begin();
                c.up += 1900000;
                eq(c.up + 30000, new KeyGuard(d, c).rest());
            });
            g.test("那一笔写到一半断了电：当成没划掉；写不进去就不许问", () -> {
                for (String s : new String[]{"", "{\"asking\":tr", "\u0000\u0000\u0000"}) {
                    File d = tmp();
                    Files.writeString(d.toPath().resolve("keys.mark"), s);
                    eq(KeyGuard.BOOT, new KeyGuard(d, new Clock()).lock());
                }
                eq(false, new KeyGuard(new File(tmp(), "没有这个目录"), new Clock()).begin());
            });
            g.test("代码里只有“问一个键”这一种请求；会让车机重启的那个服务，名字都不许有", () -> {
                // 拆开写，免得这里自己就有
                List<String> never = List.of("com.gwm.android." + "adapter", "gwm_" + "adapter", "IGwm" + "AdapterService");
                Pattern set = Pattern.compile("\\bsetData\\s*\\(");
                int files = 0;
                for (String top : new String[]{"core/src", "car", "droid", "sim/src", "test/src", "web", "cars"})
                    try (Stream<Path> all = Files.walk(Path.of(top))) {
                        for (Path p : all.filter(x -> x.toString().matches(".*\\.(java|js|json|html|xml|css)")).toList()) {
                            String s = Files.readString(p), name = p.getFileName().toString();
                            files++;
                            for (String w : never) yes(!s.contains(w), p + " 里有 " + w);
                            if (name.equals("KeyTests.java")) continue;
                            yes(!set.matcher(s).find(), p + " 里有改车上设置的请求");
                            yes(name.equals("CarKeys.java") || !s.contains("beantechs"), p + " 也在找适配服务");
                        }
                    }
                yes(files > 150, "只看了 " + files + " 个文件");
                String s = Files.readString(Path.of("car/src/com/cockpitlab/car/CarKeys.java"));
                yes(s.contains("private static final int GET = 3;") && s.contains("at.transact(GET, ask, say, 0)"), "问的办法变了");
                for (String w : new String[]{"transact(", "static final int ", "getMethod("}) eq(1, s.split(Pattern.quote(w), -1).length - 1);
                for (String w : new String[]{"Callback", "Listener", "Stub", "Binder(", "writeInt(", "writeStrongBinder", "FLAG_ONEWAY"}) yes(!s.contains(w), "CarKeys 里有 " + w);
            });
        });
    }
}
