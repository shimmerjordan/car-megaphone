package com.cockpitlab.sim;

import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.Track;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.BusFeed;
import com.cockpitlab.core.sig.Hub;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;

import static com.cockpitlab.sim.T.*;

/** 总台：同一样东西几处都说，听谁的；断开、接上、没有数的时候各怎么办。用一份自己写的小配置，不受真车那份改动的影响。 */
final class HubTests {
    /** 一台试车：PRO、CLST 平时跟着，avasSvr 是后备的；油量总线上也有 */
    private static CarFile car() throws IOException {
        List<Object> l = new ArrayList<>();
        for (String[] s : new String[][]{
                {"speed", "PRO", "broadcast 1,# {v}"}, {"speed", "CLST", "speed = {v}"}, {"speed", "avasSvr", "VehSpd value:{v}", "spare"},
                {"lever", "PRO", "broadcast 2,# {v}"}, {"lever", "avasSvr", "every 30 s gear:{v}", "spare"},
                {"ignition", "PRO", "broadcast 3,# {v}"},
                {"epb", "PRO", "broadcast 4,# {v}"}, {"epb", "CLST", "EPB = {v}"}, {"epb", "avasSvr", "EPB value:{v}", "spare"},
                {"high", "PRO", "broadcast 5,# {v}"}, {"low", "avasSvr", "Beam value:{v}"},
                {"volt", "PRO", "broadcast 6,# {v}"}, {"amp", "PRO", "broadcast 7,# {v}"}, {"output", "CLST", "pointer = {v}"},
                {"w0", "PRO", "broadcast 8,# {v}"}, {"shown", "CLST", "shown = {v}"}, {"odo", "PRO", "broadcast 9,# {v}"}, {"odo", "CLST", "ODO = {v}", "spare"},
                {"lampL", "CLST", "lamp left:{v}"}, {"lampR", "CLST", "lamp right:{v}"}}) {
            Map<String, Object> m = Json.map("what", s[0], "prog", s[1], "line", s[2]);
            if (s.length > 3) m.put("spare", true);
            if (s[0].startsWith("lamp")) { m.put("on", "1+"); m.put("off", "0"); }
            if (s[0].equals("lever")) m.put("map", Json.map("0", "P", "5", "D", "6", "N", "7", "R"));
            l.add(m);
        }
        l.add(Json.map("what", "fuel", "prog", "CLST", "line", "Fuel = {v}", "scale", 0.1, "bad", "65535"));
        l.add(Json.map("what", "fuel", "prog", "avasSvr", "line", "Fuel value:{v}", "spare", true));
        return CarFile.read(Json.write(Json.map("format", 1, "id", "test-car", "name", "试车", "link", Json.map("follow", List.of("PRO", "CLST"), "first", List.of("avasSvr")),
                "lines", l, "bus", List.of(Json.map("what", "fuel", "at", "0x100", "bit", 7, "len", 8, "spare", true)))));
    }

    /** 日志里写着的时刻：从中午十二点起的毫秒数 */
    private static String time(long ms) { return String.format(Locale.US, "Dec 29 %02d:%02d:%02d.%03d", 12 + ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000); }

    private static String line(String time, String prog, String text) { return time + "                    " + prog + ".1654907                  " + prog + "      0  " + text; }

    /** 一整套，和它交出来的：现在的样子、谁说的、说的是哪一刻 */
    private static final class Rig implements Hub.Out {
        final Map<String, Object> v = new TreeMap<>();
        final Map<String, String> by = new TreeMap<>();
        final Map<String, Long> at = new TreeMap<>();
        final List<String> none = new ArrayList<>();
        final CarFile f = car();
        final Hub hub = new Hub(new Track(f), this);
        final QnxParser p = new QnxParser(hub);
        private long newest = -1;

        Rig() throws IOException { hub.on(Rule.Kind.LOG); }

        private void put(String k, Object x, String src, long t) { v.put(k, x); by.put(k, src); at.put(k, t); }
        @Override public void num(Sig s, double x, String src, long t) { put(s.key, x, src, t); }
        @Override public void text(Sig s, String x, String src, long t) { put(s.key, x, src, t); }
        @Override public void live(String k, Object x, long t, boolean own) { put(k, x, own ? "别处" : QnxParser.SRC, t); }
        @Override public void drop(String k) { v.remove(k); }
        @Override public void none(String k, long t) { v.remove(k); none.add(k); }

        /** 刚写下的一行 */
        Rig say(long now, String prog, String text) { p.feed(line(time(now), prog, text), now, false); return this; }

        /** 旧日志里的一行，at 是写下的时刻 */
        Rig was(long at, String prog, String text) {
            String s = line(time(at), prog, text);
            newest = Math.max(newest, Hub.stamp(s));
            p.feed(s, 1, true);
            return this;
        }

        void caughtUp(long now) { p.caughtUp(newest, now); newest = -1; }
        void fuel(int raw, long now) { hub.bus(f.bus.get(0), raw, now); }
        void is(String k, Object want) { eq(k + "=" + want, k + "=" + v.get(k)); }
    }

    static void add() {
        SUITES.put("听谁的", g -> {
            g.test("一直在变的：前面的停了 0.4 秒换后面的，后备的要等 1.2 秒，前面的一说就换回来", () -> {
                Rig r = new Rig();
                r.say(1000, "PRO", "broadcast 1,0 50").is("speed", 50.0);
                r.say(1100, "CLST", "speed = 51").is("speed", 50.0);
                r.say(1450, "CLST", "speed = 52").is("speed", 52.0);
                r.say(1700, "avasSvr", "VehSpd value:53").is("speed", 52.0);
                r.say(2700, "avasSvr", "VehSpd value:54").is("speed", 54.0);
                r.say(2710, "PRO", "broadcast 1,0 55").is("speed", 55.0);
                // 不认识的、离谱的，就当没有这一行
                r.say(2720, "PRO", "broadcast 1,0 9999").is("speed", 55.0);
            });
            g.test("转向灯：灭了 0.9 秒才算关；双闪关的时候两边一起算，不会漏出一边；漏了一行也认得出换了边", () -> {
                Rig r = new Rig();
                r.say(1000, "CLST", "lamp left:1").is("turn", 2.0);
                r.say(1340, "CLST", "lamp left:0").say(1899, "PRO", "别的").is("turn", 2.0);
                r.say(1900, "PRO", "别的").is("turn", 0.0);
                // 两边先后差一毫秒
                r.say(5000, "CLST", "lamp left:1").say(5001, "CLST", "lamp right:1").is("turn", 3.0);
                r.say(5340, "CLST", "lamp left:0").say(5340, "CLST", "lamp right:0");
                for (int t = 5350; t < 5901; t++) r.say(t, "PRO", "别的").is("turn", 3.0);
                r.say(5901, "PRO", "别的").is("turn", 0.0);
                // 打着左转改打右转，左边灭的那一行没听到
                r.say(9000, "CLST", "lamp left:1").say(9710, "CLST", "lamp right:1").say(9900, "PRO", "别的").is("turn", 1.0);
                r.say(10050, "CLST", "lamp right:0").say(10420, "CLST", "lamp right:1").is("turn", 1.0);
            });
            g.test("变得慢的：前面的没跟上才改听后面的；后备的可能写得早，多等一会儿", () -> {
                Rig r = new Rig();
                r.say(1000, "PRO", "broadcast 4,0 1").is("epb", 1.0);
                // 差一点点：PRO 先变，CLST 还是原来那句
                r.say(1100, "CLST", "EPB = 0").is("epb", 1.0);
                r.say(1200, "CLST", "EPB = 1").is("epb", 1.0);
                // 过了很久 CLST 变了，PRO 没说：PRO 漏了一行
                r.say(60000, "CLST", "EPB = 0").is("epb", 0.0);
                r.say(70000, "PRO", "broadcast 4,0 1").is("epb", 1.0);
                // 变的时候离得太近，当时没换；过了一会儿 PRO 还是没跟上
                r.say(70300, "CLST", "EPB = 1").say(70600, "CLST", "EPB = 0").is("epb", 1.0);
                r.hub.alive(Rule.Kind.LOG, 71000);
                r.is("epb", 1.0);
                r.hub.alive(Rule.Kind.LOG, 72000);
                r.is("epb", 0.0);
                // 挡杆：后备的先说 P，两秒后 PRO 也说了，中间不乱跳
                r.say(80000, "PRO", "broadcast 2,0 5").say(90000, "avasSvr", "every 30 s gear:0").is("gear", "D");
                r.hub.alive(Rule.Kind.LOG, 92000);
                r.is("gear", "D");
                r.say(92100, "PRO", "broadcast 2,0 0").is("gear", "P");
                // 后备的说了 R，过了两秒半 PRO 还没跟上，就是换挡的那一行没听到
                r.say(120000, "avasSvr", "every 30 s gear:7").is("gear", "P");
                r.hub.alive(Rule.Kind.LOG, 122600);
                r.is("gear", "R");
            });
            g.test("换成只跟几个程序：别人也会说的留着，没人会说的收回", () -> {
                Rig r = new Rig();
                r.say(1000, "avasSvr", "EPB value:1").say(1000, "avasSvr", "Beam value:1").say(1000, "PRO", "broadcast 5,0 1");
                eq("{epb=1.0, high=1.0, low=1.0}", r.v.toString());
                r.hub.hears(r.f.follow);
                eq("{epb=1.0, high=1.0}", r.v.toString());
                // 不再跟的那个说过的，别人一开口就让
                r.say(1100, "CLST", "EPB = 0").is("epb", 0.0);
                r.hub.hears(null);
                r.say(1200, "avasSvr", "Beam value:1").is("low", 1.0);
            });
            g.test("日志断一下：说过的留着，总线说了就听总线的，接回来再听日志的；断开不接了就收回", () -> {
                Rig r = new Rig();
                r.hub.on(Rule.Kind.BUS);
                r.say(1000, "CLST", "Fuel = 600").say(1000, "PRO", "broadcast 4,0 1").is("fuel", 60.0);
                r.fuel(61, 1100);
                r.is("fuel", 60.0);
                r.hub.away(Rule.Kind.LOG);
                eq("{epb=1.0, fuel=60.0}", r.v.toString());
                r.say(1500, "CLST", "Fuel = 590").is("fuel", 60.0);
                r.fuel(62, 2000);
                eq("62.0 " + BusFeed.SRC, r.v.get("fuel") + " " + r.by.get("fuel"));
                // 断着的时候不替它续
                r.at.clear();
                r.hub.alive(Rule.Kind.LOG, 3000);
                eq("{}", r.at.toString());
                r.hub.on(Rule.Kind.LOG);
                r.say(4000, "CLST", "Fuel = 610").is("fuel", 61.0);
                eq(QnxParser.SRC, r.by.get("fuel"));
                r.hub.off(Rule.Kind.LOG);
                eq("{fuel=62.0}", r.v.toString());
                r.hub.off(Rule.Kind.BUS);
                eq("{}", r.v.toString());
                eq("[]", r.none.toString());
            });
            g.test("说没有这个数：总线知道就马上用它的；日志里后备的要再说一遍才用", () -> {
                Rig r = new Rig();
                r.say(1000, "avasSvr", "Fuel value:58").say(1000, "CLST", "Fuel = 600").is("fuel", 60.0);
                r.say(2000, "CLST", "Fuel = 65535").is("fuel", null);
                eq("[fuel]", r.none.toString());
                r.hub.alive(Rule.Kind.LOG, 3000);
                r.is("fuel", null);
                r.say(4000, "avasSvr", "Fuel value:57").is("fuel", 57.0);
                r.hub.on(Rule.Kind.BUS);
                r.fuel(59, 4100);
                r.is("fuel", 57.0);
                r.say(5000, "CLST", "Fuel = 600").say(6000, "CLST", "Fuel = 65535").is("fuel", 59.0);
                // 全是 1 是总线上的“没有”
                r.fuel(255, 7000);
                r.is("fuel", null);
            });
            g.test("没见过的数：原来那个不能再留；挡杆不认识就不显示挡位", () -> {
                Rig r = new Rig();
                r.say(1000, "PRO", "broadcast 2,0 5").is("gear", "D");
                yes(!r.p.feed(line(time(2000), "PRO", "broadcast 2,0 14"), 2000, false), "没见过的也算认得");
                r.is("gear", null);
                r.hub.alive(Rule.Kind.LOG, 3000);
                r.is("gear", null);
                // 旧日志里也一样：最后写的是没见过的，就是不知道
                for (int last : new int[]{14, 7}) {
                    r.p.fresh();
                    r.was(3000, "PRO", "broadcast 2,0 5").was(4000, "PRO", "broadcast 2,0 " + last).caughtUp(5000);
                    r.is("gear", last == 7 ? "R" : null);
                }
            });
            g.test("旧日志：看完才报，几个程序照写下的时刻排先后；开机时钟没对好的最早；跨年不乱", () -> {
                Rig r = new Rig();
                r.p.fresh();
                r.was(9000, "CLST", "EPB = 0").was(5000, "PRO", "broadcast 4,0 1").was(7000, "PRO", "broadcast 5,0 1").was(6000, "PRO", "broadcast 5,0 0");
                r.p.feed(line("Jan 01 08:00:02.367", "PRO", "broadcast 5,0 0"), 1, true);
                r.p.feed(line("Jan 01 08:00:02.367", "PRO", "broadcast 9,0 12680.7"), 1, true);
                r.was(8000, "PRO", "broadcast 1,0 33");
                eq("{}", r.v.toString());
                r.caughtUp(100000);
                // 手刹是 CLST 后来改的；33 的车速不是现在的
                eq("{epb=0.0, high=1.0, odo=12680.7}", r.v.toString());
                r = new Rig();
                r.p.fresh();
                for (String s : new String[]{"Jan 01 00:00:03.000 1", "Dec 31 23:59:50.000 0"}) r.p.feed(line(s.substring(0, 19), "PRO", "broadcast 4,0 " + s.substring(20)), 1, true);
                r.p.caughtUp(Hub.stamp("Jan 01 00:00:03.000"), 5000);
                r.is("epb", 1.0);
            });
            g.test("断了又接：旧日志里找得到断开前的最后一行，没提到的就是没变；找不到就收回", () -> {
                for (boolean whole : new boolean[]{true, false}) {
                    Rig r = new Rig();
                    r.say(1000, "PRO", "broadcast 5,0 1").say(1500, "CLST", "EPB = 1").say(2000, "PRO", "broadcast 1,0 50");
                    r.hub.away(Rule.Kind.LOG);
                    r.p.fresh();
                    r.hub.on(Rule.Kind.LOG);
                    // 看旧日志的时候，画面上还是断开前的，只是不再续
                    eq("{epb=1.0, high=1.0, speed=50.0}", r.v.toString());
                    if (whole) r.was(2000, "PRO", "broadcast 1,0 50");
                    r.was(3000, "PRO", "broadcast 1,0 51").was(1500, "CLST", "EPB = 1").was(4000, "CLST", "EPB = 0").caughtUp(5000);
                    eq(whole ? "{epb=0.0, high=1.0, speed=50.0}" : "{epb=0.0, speed=50.0}", r.v.toString());
                }
            });
            g.test("总里程：带小数的在，就不听只有整数的", () -> {
                Rig r = new Rig();
                r.say(1000, "CLST", "ODO = 12680").is("odo", 12680.0);
                r.say(2000, "PRO", "broadcast 9,0 12680.9").is("odo", 12680.9);
                r.say(6000, "CLST", "ODO = 12681").say(9000, "CLST", "ODO = 12681").is("odo", 12680.9);
                r.say(9500, "PRO", "broadcast 9,0 12681.0").say(9900, "CLST", "ODO = 12681").is("odo", 12681.0);
            });
            g.test("功率：电压多旧都行，电流一分钟没有新的就不算；说电压的那一处没了也不算", () -> {
                Rig r = new Rig();
                r.say(1000, "PRO", "broadcast 7,0 10").is("power", null);
                r.say(1100, "PRO", "broadcast 6,0 366").is("power", 3.66);
                r.say(300000, "PRO", "broadcast 7,0 20").is("power", 7.32);
                for (long t = 301000; t < 400000; t += 1000) r.hub.alive(Rule.Kind.LOG, t);
                yes(r.at.get("power") >= 359000 && r.at.get("power") <= 360000, "续到了 " + r.at.get("power"));
                r.say(400000, "PRO", "broadcast 7,0 30").is("power", 10.98);
            });
            g.test("动力表的指针：不是零的续十秒，停在零上一直续", () -> {
                Rig r = new Rig();
                r.say(1000, "CLST", "pointer = 11");
                for (long t = 2000; t < 60000; t += 1000) r.hub.alive(Rule.Kind.LOG, t);
                eq(11000L, r.at.get("output"));
                r.say(60000, "CLST", "pointer = 0");
                for (long t = 61000; t < 200000; t += 1000) r.hub.alive(Rule.Kind.LOG, t);
                eq(199000L, r.at.get("output"));
            });
            g.test("停下来最后写一个 0，以后不写了：车速、轮速替它续；不是 0 的绝不续", () -> {
                Rig r = new Rig();
                r.say(900, "PRO", "broadcast 2,0 5").say(1000, "PRO", "broadcast 1,0 20").say(1000, "PRO", "broadcast 8,0 20").say(1000, "CLST", "shown = 21");
                for (long t = 2000; t < 9000; t += 1000) r.hub.alive(Rule.Kind.LOG, t);
                eq("1000 1000 1000", r.at.get("speed") + " " + r.at.get("w0") + " " + r.at.get("shown"));
                // 停着的时候轮速传感器也会有零点零几
                r.say(9000, "PRO", "broadcast 1,0 0.05").say(9000, "PRO", "broadcast 8,0 0.05").say(9000, "CLST", "shown = 0");
                r.hub.alive(Rule.Kind.LOG, 10000);
                eq("10000 10000 10000", r.at.get("speed") + " " + r.at.get("w0") + " " + r.at.get("shown"));
                eq("0.0 0.0 0.0", r.v.get("speed") + " " + r.v.get("w0") + " " + r.v.get("shown"));
            });
            g.test("几个线程一起来：不乱、不卡，最后说的就是现在的样子", () -> {
                Rig r = new Rig();
                r.hub.on(Rule.Kind.BUS);
                AtomicReference<Throwable> bad = new AtomicReference<>();
                Runnable[] jobs = {
                        () -> { for (int i = 0; i < 60000; i++) r.say(i, i % 3 == 0 ? "CLST" : "PRO", i % 3 == 0 ? "EPB = " + i / 50 % 2 : "broadcast " + (1 + i % 9) + ",0 " + i % 8); },
                        () -> { for (int i = 0; i < 60000; i++) r.fuel(i % 101, i); },
                        () -> {
                            Random x = new Random(3);
                            for (int i = 0; i < 20000; i++) switch (x.nextInt(8)) {
                                case 0 -> r.hub.away(Rule.Kind.LOG);
                                case 1 -> { r.p.fresh(); r.p.caughtUp(-1, i); }
                                case 2 -> r.hub.hears(r.f.follow);
                                case 3 -> r.hub.hears(null);
                                case 4 -> { for (What w : What.values()) r.hub.holds(w); }
                                case 5 -> r.hub.off(Rule.Kind.LOG);
                                case 6 -> r.hub.alive(Rule.Kind.BUS, i);
                                default -> { r.hub.on(Rule.Kind.LOG); r.hub.alive(Rule.Kind.LOG, i); }
                            }
                        }};
                List<Thread> all = new ArrayList<>();
                for (Runnable j : jobs) {
                    Thread t = new Thread(() -> { try { j.run(); } catch (Throwable e) { bad.compareAndSet(null, e); } });
                    t.setDaemon(true);
                    all.add(t);
                }
                for (Thread t : all) t.start();
                for (Thread t : all) { t.join(20000 * SLOW); yes(!t.isAlive(), "卡住了"); }
                if (bad.get() != null) throw new AssertionError(bad.get());
                r.hub.on(Rule.Kind.LOG);
                r.hub.hears(null);
                r.say(99000, "PRO", "broadcast 2,0 7").say(99000, "PRO", "broadcast 4,0 1").say(99000, "CLST", "Fuel = 420").say(99000, "PRO", "broadcast 1,0 12");
                eq("R 1.0 42.0 12.0", r.v.get("gear") + " " + r.v.get("epb") + " " + r.v.get("fuel") + " " + r.v.get("speed"));
            });
        });
    }
}
