package com.cockpitlab.sim;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.demo.Demo;
import com.cockpitlab.core.gfx.Gfx;
import com.cockpitlab.core.gfx.Painter;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.sig.SignalStore;
import com.cockpitlab.core.theme.Editor;
import com.cockpitlab.core.theme.Theme;
import com.cockpitlab.core.theme.ThemeStore;
import com.cockpitlab.core.theme.Themes;
import com.cockpitlab.core.theme.Widget;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static com.cockpitlab.sim.T.*;

final class CoreTests {
    static final class Clk implements Guard.Clock {
        long wall = 1_790_000_000_000L, up = 100000;
        String boot = "a", app = "1";
        void go(long ms) { wall += ms; up += ms; }
        void reboot() { boot += "x"; up = 20000; wall += 40000; }
        @Override public long wall() { return wall; }
        @Override public long up() { return up; }
        @Override public String bootId() { return boot; }
        @Override public String installId() { return app; }
    }

    static Guard guard(File d, Clk c) { return new Guard(new Prefs(new File(d, "s.json")), c, "cluster", "hud"); }

    static List<String> run(Guard g, Clk c, int sec) {
        List<String> all = new java.util.ArrayList<>();
        for (int i = 0; i < sec; i++) { c.go(1000); all.addAll(g.tick()); g.beat(); }
        return all;
    }

    /** 让一个对象写不了盘：另一个线程一直攥着它的磁盘锁，直到 close */
    static final class Stuck implements AutoCloseable {
        private final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1), in = new java.util.concurrent.CountDownLatch(1);
        Stuck(Object o) throws Exception {
            java.lang.reflect.Field f = o.getClass().getDeclaredField("disk");
            f.setAccessible(true);
            Object lock = f.get(o);
            Thread t = new Thread(() -> {
                synchronized (lock) { in.countDown(); try { go.await(); } catch (InterruptedException e) { /* 结束 */ } }
            });
            t.setDaemon(true);
            t.start();
            in.await();
        }
        @Override public void close() { go.countDown(); }
    }

    static void quick(String what, Body b) throws Exception {
        long t = System.nanoTime();
        b.run();
        long ms = (System.nanoTime() - t) / 1000000;
        // 真卡住的话要等到放开为止，不会只差这一点
        yes(ms < 1500 * SLOW, what + " 等了 " + ms + " 毫秒");
    }

    static final String S2 = "2|HDMI|1920x720";

    /** 确认过并稳定运行过 n 次的屏 */
    static void trust(File d, Clk c, int n) throws Exception {
        for (int i = 0; i < n; i++) {
            Guard g = guard(d, c);
            String st = g.begin("cluster", 2, S2, true, false);
            if (st.equals(Guard.TRIAL)) g.confirm("cluster");
            run(g, c, 125);
            c.reboot();
        }
    }

    static void add() {
        SUITES.put("JSON", g -> {
            g.test("来回转换", () -> {
                Map<String, Object> m = Json.map("a", 1, "b", "中文\"\\\n\t\u0001", "c", Arrays.asList(true, null, 2.5, -3e9), "d", Json.map());
                eq(Json.write(m), Json.write(Json.parse(Json.write(m))));
                eq(Json.write(m), Json.write(Json.parse(Json.pretty(m))));
            });
            g.test("坏内容要报错而不是崩", () -> {
                for (String s : new String[]{"", "{", "[1,", "{\"a\"}", "tru", "\"abc", "{\"a\":1}x", "[1 2]", "-", "\"\\u12\"", "nan"})
                    fails(Json.ParseError.class, () -> Json.parse(s));
                fails(Json.ParseError.class, () -> Json.parseObj("[1]"));
                fails(Json.ParseError.class, () -> Json.parse("[".repeat(20000)));
            });
            g.test("随机破坏不会抛别的异常", () -> {
                Random r = new Random(7);
                String base = Themes.builtin().get(0).toJson();
                for (int i = 0; i < 3000; i++) {
                    StringBuilder b = new StringBuilder(base);
                    for (int k = 0; k < 1 + r.nextInt(4); k++) b.setCharAt(r.nextInt(b.length()), (char) (32 + r.nextInt(95)));
                    try { Theme.fromJson("x", b.toString()); } catch (Json.ParseError e) { /* 预期 */ }
                }
            });
        });

        SUITES.put("信号", g -> {
            g.test("过期就当没有", () -> {
                SignalStore s = new SignalStore();
                s.put(Sig.SPEED, 60, "车", 10, 1000);
                near(60, s.num(Sig.SPEED, 2900), 0);
                yes(Double.isNaN(s.num(Sig.SPEED, 3100)), "2 秒后还在显示旧车速");
                eq(60.0, s.last(Sig.SPEED).num);
            });
            g.test("演示和实车不混", () -> {
                SignalStore s = new SignalStore();
                s.put(Sig.SPEED, 60, "车", 10, 0);
                yes(!s.put(Sig.SPEED, 99, SignalStore.DEMO, 99, 1), "实车模式收了演示数据");
                s.setDemo(true);
                yes(s.last(Sig.SPEED) == null, "切换时没有清空");
                yes(!s.put(Sig.SPEED, 60, "车", 10, 2), "演示模式收了实车数据");
                yes(s.put(Sig.SPEED, 99, SignalStore.DEMO, 1, 3), "演示数据进不来");
            });
            g.test("越界和非数字不收", () -> {
                SignalStore s = new SignalStore();
                for (double v : new double[]{-1, 401, Double.NaN, Double.POSITIVE_INFINITY}) yes(!s.put(Sig.SPEED, v, "车", 1, 0), "收了 " + v);
            });
            g.test("可靠来源优先，断了才换", () -> {
                SignalStore s = new SignalStore();
                s.put(Sig.SPEED, 60, "车", 10, 0);
                yes(!s.put(Sig.SPEED, 58, "GPS", 5, 500), "GPS 盖掉了车速");
                yes(s.put(Sig.SPEED, 58, "GPS", 5, 2500), "车速断了 GPS 没接上");
            });
            g.test("停车判断", () -> {
                SignalStore s = new SignalStore();
                eq(null, s.parked(0));
                s.putText(Sig.GEAR, "P", "车", 1, 0);
                eq(true, s.parked(0));
                s.put(Sig.SPEED, 8, "车", 1, 0);
                eq(false, s.parked(0));
                s.put(Sig.SPEED, 0, "车", 1, 0);
                s.putText(Sig.GEAR, "D", "车", 1, 0);
                eq(false, s.parked(0));
                eq(null, s.parked(60000));
            });
            g.test("谁要用什么：名字认得出，各记各的时限，刚投上的先只读日志，一直不报的全要", () -> {
                eq(Needs.ALL, Needs.of((Object) null));
                eq(Needs.ALL, Needs.of(5));
                eq(Needs.LOG, Needs.of(""));
                eq(Needs.LOG | Needs.RPM | Needs.GPS, Needs.of(" rpm  gps 没听过"));
                Needs n = new Needs();
                yes(!n.any(Needs.ALL, 0), "没人说过就有人要");
                n.ask(Needs.LOG | Needs.TILT, 1000, 30000);
                // 后说的短，不能把先说的长的顶掉
                n.ask(Needs.LOG, 2000, 100);
                yes(n.any(Needs.LOG, 30999) && n.any(Needs.TILT | Needs.GPS, 30999), "早早就不要了");
                yes(!n.any(Needs.BUS | Needs.GPS | Needs.STEER, 1000), "多要了");
                yes(!n.any(Needs.ALL, 31000), "过了点还要");
                eq(Needs.LOG, n.of("hud", 50000));
                eq(Needs.LOG, n.of("hud", 64999));
                eq(Needs.ALL, n.of("hud", 65000));
                n.told("hud", Needs.of("tilt"), 66000);
                eq(Needs.LOG | Needs.TILT, n.of("hud", 900000));
                // 收回再投，又从头等它报
                n.gone("hud");
                eq(Needs.LOG, n.of("hud", 900001));
            });
            g.test("切到手动后，没改过的值定在原处，不会过期", () -> {
                SignalStore s = new SignalStore();
                s.setDemo(true);
                Demo d = new Demo(s);
                d.scene("highway", 1000);
                d.step(5000);
                double p = s.num(Sig.POWER, 5000);
                d.manual(Sig.SPEED, 88, 5000);
                eq("manual", d.scene());
                d.step(90000);
                eq(88.0, s.num(Sig.SPEED, 90000));
                eq(p, s.num(Sig.POWER, 90000));
                eq("D", s.text(Sig.GEAR, 90000));
            });
            g.test("演示场景全部能跑，数值都合法", () -> {
                for (String id : Demo.IDS) {
                    SignalStore s = new SignalStore();
                    s.setDemo(true);
                    Demo d = new Demo(s);
                    d.scene(id, 1);
                    if (id.equals("manual")) d.manual(Sig.SPEED, 88, 1);
                    for (long t = 1; t < 3_600_000; t += 700) d.step(t);
                    eq(0, s.rejected());
                    yes(s.last(Sig.SPEED) != null, id + " 没有车速");
                }
            });
            g.test("原厂动力表的指针：出力、回收、无效、没动时保持", () -> {
                Map<Sig, Double> got = new java.util.EnumMap<>(Sig.class);
                Logs p = new Logs();
                Logs.Sink sink = new Logs.Sink() {
                    @Override public void num(Sig sig, double v) { got.put(sig, v); }
                    @Override public void text(Sig sig, String v) { }
                };
                String a = "Dec 29 18:32:27.612 GAUGE.684106 GAUGE 0 ProcessNewEnergy energyPre.PowerPointer ", b = " energyPre.AvailPower 0 energyPre.PowerBattery_Status 1 energyPre.PowerBattery_Percent 94 energyPre.DriveHabit 100";
                // 缓冲里的旧值先记着，连上以后再报
                p.feed(a + 105 + b, 1000, true, sink);
                yes(got.isEmpty(), "还没看完就报了");
                p.caughtUp(1000, sink);
                eq(94.0, got.get(Sig.SOC));
                eq(5.0, got.get(Sig.OUTPUT));
                for (int[] q : new int[][]{{111, 11}, {28, -72}, {100, 0}, {200, 100}, {0, -100}}) {
                    p.feed(a + q[0] + b, 1000, false, sink);
                    eq((double) q[1], got.get(Sig.OUTPUT));
                }
                // 充电时写 61438，是无效
                got.clear();
                p.feed(a + 61438 + b, 1000, false, sink);
                p.keepAlive(1000, sink);
                yes(!got.containsKey(Sig.OUTPUT), "无效的也报了");
                eq(94.0, got.get(Sig.SOC));
                p.feed(a + 103 + b, 1000, false, sink);
                p.reset(sink);
                got.clear();
                p.keepAlive(1000, sink);
                yes(got.isEmpty(), "重连后还留着旧值");
            });
            g.test("QNX 实车日志解析：油量、电量、车速、功率、9AT挡位、续航、里程", () -> {
                SignalStore s = new SignalStore();
                Logs p = new Logs();
                Logs.Sink sink = new Logs.Sink() {
                    @Override public void num(Sig sig, double v) { s.put(sig, v, QnxParser.SRC, QnxParser.PRIO, 5000); }
                    @Override public void text(Sig sig, String v) { s.putText(sig, v, QnxParser.SRC, QnxParser.PRIO, 5000); }
                };
                // 启动历史缓冲：读油量/电量/续航/里程，不把历史非零车速当当前车速
                p.feed("Dec 29 18:31:10.069 avasSvr.1757312 slog 0 [signalAdapter][82]ESP_FD2_VehSpd value:22.5", 5000, true, sink);
                yes(s.last(Sig.SPEED) == null, "历史缓冲里的非零车速不该直接当当前车速");
                p.feed("Dec 29 18:32:11.855 CLST.471108 CLST 0 [dealSingleTankFuelData][850]single tank Fuel data : 733, 0, 0, 124, 174", 5000, true, sink);
                p.feed("Dec 29 18:31:11.537 GAUGE.684106 GAUGE 0 ProcessNewEnergy energyPre.PowerPointer 100 energyPre.AvailPower 0 energyPre.PowerBattery_Status 1 energyPre.PowerBattery_Percent 94", 5000, true, sink);
                p.feed("Dec 29 18:30:43.255 HMI.471110 HMI 0 [AlwaysOnCtrl.cpp][1216] TC dte 533", 5000, true, sink);
                p.feed("Dec 29 18:31:29.267 PRO.1654907 PRO 0 broadcast 7012373,0 12680.700000 ;", 5000, true, sink);
                p.caughtUp(5000, sink);
                yes(s.last(Sig.SPEED) == null, "看完了也不能算");
                near(73.3, s.num(Sig.FUEL, 5000), 0.01);
                near(94.0, s.num(Sig.SOC, 5000), 0.01);
                near(533.0, s.num(Sig.RANGE, 5000), 0.01);
                near(12680.7, s.num(Sig.ODO, 5000), 0.01);

                // 实时流：车速、高压电压+电流→功率、9AT挡位、转向灯
                p.feed("Dec 29 18:31:48.992 PRO.1654907 PRO 0 broadcast 3342356,0 20.30625 ;", 5000, false, sink);
                p.feed("Dec 29 18:31:48.992 PRO.1654907 PRO 0 broadcast 7340033,0 363.75 ;", 5000, false, sink);
                p.feed("Dec 29 18:31:48.992 PRO.1654907 PRO 0 broadcast 3997716,0 48.8 ;", 5000, false, sink);
                p.feed("Dec 29 18:31:07.207 PRO.1654907 PRO 0 broadcast 4259857,0 5 ;", 5000, false, sink);
                p.feed("Dec 29 18:31:07.807 PRO.1654907 PRO 0 broadcast 4259841,0 3 ;", 5000, false, sink);
                p.feed("Dec 29 18:31:07.900 CLST.471108 CLST 0 [onTurnLampBroadcast][196]TurnLamp left:1, right:0", 5000, false, sink);
                near(20.30625, s.num(Sig.SPEED, 5000), 0.001);
                near(363.75 * 48.8 / 1000.0, s.num(Sig.POWER, 5000), 0.05);
                eq("D3", s.text(Sig.GEAR, 5000));
                near(2.0, s.num(Sig.TURN, 5000), 0.01);

                // 手动模式 M2 与动能回收负功率
                p.feed("Dec 29 18:32:05.673 PRO.1654907 PRO 0 broadcast 4259857,0 8 ;", 5000, false, sink);
                p.feed("Dec 29 18:32:05.700 PRO.1654907 PRO 0 broadcast 4259841,0 2 ;", 5000, false, sink);
                p.feed("Dec 29 18:32:05.800 PRO.1654907 PRO 0 broadcast 3997716,0 -4.8 ;", 5000, false, sink);
                eq("M2", s.text(Sig.GEAR, 5000));
                near(363.75 * -4.8 / 1000.0, s.num(Sig.POWER, 5000), 0.05);

                // 安全红线：keepAlive 绝不给行驶中的非零车速续命
                Logs.Sink late = new Logs.Sink() {
                    @Override public void num(Sig sig, double v) { s.put(sig, v, QnxParser.SRC, QnxParser.PRIO, 9000); }
                    @Override public void text(Sig sig, String v) { s.putText(sig, v, QnxParser.SRC, QnxParser.PRIO, 9000); }
                };
                p.keepAlive(1000, late);
                yes(Double.isNaN(s.num(Sig.SPEED, 9000)), "行驶中非零车速不该被 keepAlive 续命");
                near(73.3, s.num(Sig.FUEL, 9000), 0.01);
                near(94.0, s.num(Sig.SOC, 9000), 0.01);
            });
        });

        SUITES.put("存储卡住", g -> {
            g.test("读设置、记日志不等磁盘", () -> {
                File d = tmp();
                Prefs p = new Prefs(new File(d, "s.json"));
                p.set("a", 1);
                BlackBox b = new BlackBox(new File(d, "logs"), System::currentTimeMillis);
                long[] v = {0};
                try (Stuck x = new Stuck(p); Stuck y = new Stuck(b)) {
                    quick("读写内存", () -> {
                        eq(1, p.num("a", 0));
                        v[0] = p.put("a", 2);
                        eq(2, p.num("a", 0));
                        b.info("t", "一");
                        b.warn("t", "二");
                        eq(2, b.after(0, 10).size());
                    });
                    eq(1, new Prefs(new File(d, "s.json")).num("a", 0));
                }
                yes(p.flush(v[0]), "松开后存不进去");
                eq(2, new Prefs(new File(d, "s.json")).num("a", 0));
                b.close();
                eq(2, new BlackBox(new File(d, "logs"), System::currentTimeMillis).after(0, 10).size());
            });
            g.test("一边存一边读，读到的总是完整的", () -> {
                File f = new File(tmp(), "s.json");
                Prefs p = new Prefs(f);
                p.set("a", 1);
                Thread t = new Thread(() -> { for (int i = 2; i < 200; i++) p.set("a", i); });
                t.start();
                int bad = 0;
                while (t.isAlive()) if (new Prefs(f).num("a", 0) < 1) bad++;
                eq(0, bad);
            });
            g.test("应用退出以后，还没写完的旧内容不再写", () -> {
                File f = new File(tmp(), "s.json");
                Prefs p = new Prefs(f);
                p.set("a", 1);
                Thread t = new Thread(() -> p.set("a", 2));
                try (Stuck x = new Stuck(p)) { t.start(); Thread.sleep(80); p.close(); }
                t.join(3000);
                eq(1, new Prefs(f).num("a", 0));
            });
            g.test("后台写标记时，界面照样能问状态", () -> {
                Clk c = new Clk();
                Prefs p = new Prefs(new File(tmp(), "s.json"));
                Guard u = new Guard(p, c, "cluster", "hud");
                u.begin("cluster", 2, S2, true, false);
                c.go(1000);
                Thread t = new Thread(u::beat);
                try (Stuck x = new Stuck(p)) {
                    t.start();
                    Thread.sleep(150);
                    yes(t.isAlive(), "后台线程没有在等磁盘，这个测试没测到东西");
                    quick("问状态", () -> { eq(Guard.TRIAL, u.out("cluster").state); eq(14, u.trialLeft("cluster")); u.tick(); u.all(); });
                }
                t.join(3000);
            });
            g.test("收回之后，迟到的后台写入不会把标记带回来", () -> {
                File d = tmp();
                Clk c = new Clk();
                Prefs p = new Prefs(new File(d, "s.json"));
                Guard u = new Guard(p, c, "cluster", "hud");
                u.begin("cluster", 2, S2, true, false);
                c.go(1000);
                Thread beat = new Thread(u::beat), end = new Thread(() -> u.end("cluster"));
                try (Stuck x = new Stuck(p)) { beat.start(); Thread.sleep(80); end.start(); Thread.sleep(80); }
                beat.join(3000);
                end.join(3000);
                eq(Guard.OFF, guard(d, c).out("cluster").state);
            });
            g.test("稳定前的写盘次数有限，稳定后不再写", () -> {
                File f = new File(tmp(), "s.json");
                Clk c = new Clk();
                Guard u = new Guard(new Prefs(f), c, "cluster", "hud");
                u.begin("cluster", 2, S2, true, false);
                u.confirm("cluster");
                int n = 0;
                String last = Prefs.read(f);
                for (int i = 0; i < 119; i++) { run(u, c, 1); String s = Prefs.read(f); if (!s.equals(last)) n++; last = s; }
                yes(n >= 8 && n <= 25, "两分钟写了 " + n + " 次");
                run(u, c, 3);
                last = Prefs.read(f);
                yes(last.contains("\"stable\": true"), "没有标成稳定");
                run(u, c, 600);
                eq(last, Prefs.read(f));
            });
        });

        SUITES.put("投屏保护", g -> {
            g.test("屏不取画面：没用熟的直接锁，用熟的第二次才锁", () -> {
                File d = tmp();
                Clk c = new Clk();
                Guard a = guard(d, c);
                a.begin("cluster", 2, S2, true, false);
                yes(a.broke("cluster", "不取画面"), "试投时应该锁住");
                eq("不取画面", a.out("cluster").lockReason);
                a.unlock("cluster");
                trust(d, c, 2);
                Guard b = guard(d, c);
                eq(Guard.ON, b.begin("cluster", 2, S2, true, false));
                yes(!b.broke("cluster", "不取画面"), "用熟的屏第一次不该锁");
                eq(Guard.OFF, b.out("cluster").state);
                eq(Guard.ON, b.begin("cluster", 2, S2, true, false));
                yes(b.broke("cluster", "不取画面"), "连着第二次应该锁住");
                c.reboot();
                eq(Guard.LOCKED, guard(d, c).out("cluster").state);
            });
            g.test("试投 15 秒没人确认就收回", () -> {
                Clk c = new Clk();
                Guard u = guard(tmp(), c);
                eq(Guard.TRIAL, u.begin("cluster", 2, S2, true, false));
                eq(15, u.trialLeft("cluster"));
                eq(List.of(), run(u, c, 14));
                eq(List.of("cluster"), run(u, c, 1));
                u.end("cluster");
                eq(Guard.OFF, u.out("cluster").state);
                yes(!u.trusted("cluster", S2), "没确认就被信任了");
            });
            g.test("画面出来以前不算试投的时间，一直不出来就收回", () -> {
                Clk c = new Clk();
                Guard u = guard(tmp(), c);
                u.begin("cluster", 2, S2, true, false);
                u.waiting("cluster", true);
                eq(List.of(), run(u, c, 20));
                u.waiting("cluster", false);
                eq(15, u.trialLeft("cluster"));
                eq(List.of(), run(u, c, 14));
                eq(List.of("cluster"), run(u, c, 1));
                u.end("cluster");
                u.begin("cluster", 2, S2, true, false);
                eq(15, u.trialLeft("cluster"));
                u.waiting("cluster", true);
                eq(List.of(), run(u, c, 24));
                eq(List.of("cluster"), run(u, c, 1));
            });
            g.test("行驶中不能试投，读不到车况要先问", () -> {
                Clk c = new Clk();
                Guard u = guard(tmp(), c);
                eq("moving", fails(Guard.Refused.class, () -> u.begin("cluster", 2, S2, false, true)).code);
                eq("ask", fails(Guard.Refused.class, () -> u.begin("cluster", 2, S2, null, false)).code);
                eq(Guard.TRIAL, u.begin("cluster", 2, S2, null, true));
            });
            g.test("试投时车机重启，下次开机锁住", () -> {
                File d = tmp();
                Clk c = new Clk();
                Guard u = guard(d, c);
                u.begin("cluster", 2, S2, true, false);
                run(u, c, 3);
                c.reboot();
                Guard v = guard(d, c);
                eq(Guard.LOCKED, v.out("cluster").state);
                yes(v.out("cluster").lockReason.contains("大约 3 秒后车机就重启了"), v.out("cluster").lockReason);
                eq("locked", fails(Guard.Refused.class, () -> v.begin("cluster", 2, S2, true, false)).code);
                eq(Guard.LOCKED, guard(d, c).out("cluster").state);
                v.unlock("cluster");
                eq(Guard.TRIAL, v.begin("cluster", 2, S2, true, false));
            });
            g.test("锁住时停掉的开机自动投，再确认一次画面正常就开回来；本来就关着的不动", () -> {
                for (boolean on : new boolean[]{true, false}) {
                    File d = tmp();
                    Clk c = new Clk();
                    if (!on) new Prefs(new File(d, "s.json")).set("auto", false);
                    Guard u = guard(d, c);
                    u.begin("cluster", 2, S2, true, false);
                    u.begin("hud", 3, "3|H|480x240", true, false);
                    run(u, c, 3);
                    c.reboot();
                    Guard v = guard(d, c);
                    eq(Guard.LOCKED, v.out("cluster").state);
                    eq(Guard.LOCKED, v.out("hud").state);
                    yes(!new Prefs(new File(d, "s.json")).bool("auto", true), "出过事还自动投");
                    v.unlock("cluster");
                    v.begin("cluster", 2, S2, true, false);
                    yes(!new Prefs(new File(d, "s.json")).bool("auto", true), "还没确认就开回来了");
                    v.confirm("cluster");
                    eq(on, new Prefs(new File(d, "s.json")).bool("auto", true));
                }
            });
            g.test("刚开窗就重启也认得出", () -> {
                File d = tmp();
                Clk c = new Clk();
                guard(d, c).begin("hud", 3, "3|H|480x240", true, false);
                c.reboot();
                yes(guard(d, c).out("hud").lockReason.contains("刚打开窗口车机就重启了"), "没说清楚");
            });
            g.test("应用崩溃和车机重启分得清", () -> {
                File d = tmp();
                Clk c = new Clk();
                Guard u = guard(d, c);
                u.begin("cluster", 2, S2, true, false);
                run(u, c, 5);
                yes(guard(d, c).out("cluster").lockReason.contains("应用就退出了"), "没分清");
            });
            g.test("投上不久就换版本：不算出事，不锁，还认得那块屏；换版本前后车机重启过，照旧锁", () -> {
                File d = tmp();
                Clk c = new Clk();
                Guard u = guard(d, c);
                u.beginLink();
                u.begin("cluster", 2, S2, true, false);
                u.confirm("cluster");
                run(u, c, 14);
                c.app = "2";
                Guard v = guard(d, c);
                eq(Guard.OFF, v.out("cluster").state);
                yes(v.trusted("cluster", S2), "信任丢了");
                yes(new Prefs(new File(d, "s.json")).bool("auto", true), "开机自动投被关掉了");
                eq(List.of(), v.findings());
                yes(v.notes().contains("仪表：上次用着的时候换了版本") && v.notes().contains("车辆接口：上次用着的时候换了版本"), "" + v.notes());
                eq(Guard.ON, v.begin("cluster", 2, S2, true, false));
                run(v, c, 14);
                c.app = "3";
                c.reboot();
                eq(Guard.LOCKED, guard(d, c).out("cluster").state);
            });
            g.test("卡住退出以后再换版本，照旧锁", () -> {
                File d = tmp();
                Clk c = new Clk();
                Guard u = guard(d, c);
                u.begin("cluster", 2, S2, true, false);
                u.confirm("cluster");
                run(u, c, 14);
                u.leaving("界面 9 秒没有响应");
                c.app = "2";
                eq(Guard.LOCKED, guard(d, c).out("cluster").state);
            });
            g.test("稳定两分钟后熄火不算事故", () -> {
                File d = tmp();
                Clk c = new Clk();
                trust(d, c, 1);
                Guard v = guard(d, c);
                eq(Guard.OFF, v.out("cluster").state);
                yes(v.trusted("cluster", S2), "信任丢了");
                eq(Guard.ON, v.begin("cluster", 2, S2, null, false));
            });
            g.test("用熟的屏容忍一次短途，连续两次才锁", () -> {
                File d = tmp();
                Clk c = new Clk();
                trust(d, c, 2);
                for (int i = 0; i < 2; i++) {
                    Guard u = guard(d, c);
                    eq(Guard.ON, u.begin("cluster", 2, S2, true, false));
                    run(u, c, 20);
                    c.reboot();
                }
                eq(Guard.LOCKED, guard(d, c).out("cluster").state);
            });
            g.test("新屏第一次就重启，不享受容忍", () -> {
                File d = tmp();
                Clk c = new Clk();
                Guard u = guard(d, c);
                u.begin("cluster", 2, S2, true, false);
                u.confirm("cluster");
                run(u, c, 20);
                c.reboot();
                eq(Guard.LOCKED, guard(d, c).out("cluster").state);
            });
            g.test("屏幕编号或尺寸变了要重新试投", () -> {
                File d = tmp();
                Clk c = new Clk();
                trust(d, c, 1);
                eq(Guard.TRIAL, guard(d, c).begin("cluster", 3, "3|HDMI|1920x720", true, false));
            });
            g.test("两路不能抢同一块屏", () -> {
                Clk c = new Clk();
                Guard u = guard(tmp(), c);
                u.begin("cluster", 2, S2, true, false);
                eq("busy", fails(Guard.Refused.class, () -> u.begin("hud", 2, S2, true, false)).code);
                eq("busy", fails(Guard.Refused.class, () -> u.begin("cluster", 3, "3", true, false)).code);
            });
            g.test("连续三次撑不过一分钟进安全模式", () -> {
                File d = tmp();
                Clk c = new Clk();
                for (int i = 0; i < 2; i++) { yes(!guard(d, c).safeMode(), "第 " + (i + 1) + " 次就进了"); c.go(20000); }
                Guard u = guard(d, c);
                yes(u.safeMode(), "第三次没有进安全模式");
                eq("safe", fails(Guard.Refused.class, () -> u.begin("cluster", 2, S2, true, false)).code);
                yes(guard(d, c).safeMode(), "重开后安全模式丢了");
                u.leaveSafeMode();
                yes(!guard(d, c).safeMode(), "解除后还在安全模式");
            });
            g.test("自己退出、重装应用都不算起不来", () -> {
                File d = tmp();
                Clk c = new Clk();
                for (int i = 0; i < 6; i++) { Guard u = guard(d, c); yes(!u.safeMode(), "主动退出也算上了"); c.go(5000); u.quit(); }
                for (int i = 0; i < 6; i++) { yes(!guard(d, c).safeMode(), "重装也算上了"); c.go(5000); c.app += "x"; }
                for (int i = 0; i < 2; i++) { yes(!guard(d, c).safeMode(), "第 " + (i + 1) + " 次就进了"); c.go(5000); }
                yes(guard(d, c).safeMode(), "真的连续崩溃时没有进安全模式");
                c.app += "x";
                Guard u = guard(d, c);
                yes(u.safeMode(), "安全模式要由人解除，换了版本也一样");
                yes(u.findings().get(0).contains("还在安全模式"), "说明不对：" + u.findings());
            });
            g.test("正常用过一分钟就不累计", () -> {
                File d = tmp();
                Clk c = new Clk();
                for (int i = 0; i < 6; i++) { Guard u = guard(d, c); yes(!u.safeMode(), "误进安全模式"); run(u, c, 61); }
            });
            g.test("标记存不进去就不投", () -> {
                File d = tmp();
                Clk c = new Clk();
                Guard u = guard(d, c);
                // 用同名文件夹占住临时文件，模拟存储写不进去
                yes(new File(d, "s.json.tmp").mkdir(), "准备失败");
                eq("disk", fails(Guard.Refused.class, () -> u.begin("cluster", 2, S2, true, false)).code);
                eq(Guard.OFF, u.out("cluster").state);
            });
            g.test("设置文件坏了按全新处理", () -> {
                File d = tmp();
                Clk c = new Clk();
                trust(d, c, 1);
                Files.writeString(new File(d, "s.json").toPath(), "{\"trust.clus");
                Guard u = guard(d, c);
                eq(Guard.TRIAL, u.begin("cluster", 2, S2, true, false));
            });
        });

        SUITES.put("日志", g -> {
            g.test("超过上限会轮换，最新的还在", () -> {
                File d = tmp();
                long[] w = {1};
                BlackBox b = new BlackBox(d, () -> w[0]++);
                String big = "x".repeat(7000);
                for (int i = 0; i < 2000; i++) b.info("t", i + big);
                yes(b.files().length <= 8, "文件数 " + b.files().length);
                List<BlackBox.Line> a = b.after(0, 5000);
                eq(1500, a.size());
                yes(a.get(1499).msg.startsWith("1999"), "最后一条不对");
                eq(3, b.after(1997, 100).size());
                b.close();
            });
            g.test("重启后读回结尾，残缺的行跳过，时间倒流也不乱", () -> {
                File d = tmp();
                long[] w = {5_000_000};
                BlackBox b = new BlackBox(d, () -> w[0]++);
                for (int i = 0; i < 900; i++) b.info("t", "旧" + i);
                b.close();
                File f = b.files()[b.files().length - 1];
                try (RandomAccessFile r = new RandomAccessFile(f, "rw")) { r.seek(r.length()); r.write("{\"seq\":901,\"t\":5".getBytes(StandardCharsets.UTF_8)); }
                w[0] = 10;
                BlackBox c = new BlackBox(d, () -> w[0]++);
                List<BlackBox.Line> a = c.after(0, 5000);
                eq(300, a.size());
                eq("旧899", a.get(299).msg);
                c.bad("t", "新");
                BlackBox e = new BlackBox(d, () -> w[0]++);
                eq("新", e.after(0, 1).get(0).msg);
            });
            g.test("拖滑条停下几秒才记一行，只有最后的值；换了人说话先把前面的写下", () -> {
                BlackBox b = new BlackBox(tmp(), System::currentTimeMillis);
                com.cockpitlab.core.log.Changes c = new com.cockpitlab.core.log.Changes(b);
                long up = 0;
                for (int i = 0; i < 100; i++) { up += 80; c.add("中控", List.of("hudX"), Json.map("hudX", i), Json.map("hudX", i + 1), up); c.tick(up); }
                c.tick(up + 2900);
                eq(0, b.after(0, 10).size());
                c.tick(up + 3000);
                c.tick(up + 9000);
                eq("中控：改画面设置：hudX=100", b.after(0, 10).get(0).msg);
                c.add("中控", List.of("hudY"), Json.map("hudY", 0), Json.map("hudY", -0.5), up);
                c.add("手机", List.of("theme", "hud"), Json.map("theme", "cat", "hud", "x".repeat(90)), Json.map("theme", "cat", "hud", "y".repeat(90)), up);
                eq(List.of("中控：改画面设置：hudY=-0.5", "手机：改画面设置：hud=" + "y".repeat(40) + "…"), b.after(1, 10).stream().map(l -> l.msg).toList());
                c.flush();
                eq(3, b.after(0, 10).size());
            });
            g.test("存储坏了不影响使用", () -> {
                File d = new File(tmp(), "f");
                Files.writeString(d.toPath(), "不是文件夹");
                BlackBox b = new BlackBox(d, System::currentTimeMillis);
                b.bad("t", "照样能记在内存里");
                eq(1, b.after(0, 10).size());
                yes(b.writeError() != null, "没有说明写不进去");
            });
        });

        SUITES.put("主题", g -> {
            g.test("折行不切断单词和数字，标点不在行首，不超宽", () -> {
                Probe p = new Probe();
                String s = "连不上时检查 Windows 防火墙有没有放行 47401 端口，或者直接用 192.168.1.20 这个地址（1920×720）。";
                for (float w = 90; w < 700; w += 7) {
                    List<String> l = Painter.wrap(p, s, 15, w);
                    eq(s.replace(" ", ""), String.join("", l).replace(" ", ""));
                    for (String x : l) {
                        yes(p.textW(x, 15, Gfx.REGULAR) <= w, w + " 宽放不下 " + x);
                        // 太窄时整段都断不开，只能硬切
                        if (w > 140) yes("，。）".indexOf(x.charAt(0)) < 0, "标点在行首：" + l);
                    }
                    for (String t : new String[]{"Windows", "47401", "192.168.1.20", "1920×720"})
                        if (w > 110) yes(l.stream().anyMatch(x -> x.contains(t)), w + " 宽时切断了 " + t + "：" + l);
                }
                eq(List.of("一", "", "二"), Painter.wrap(p, "一\n\n二", 15, 100));
                eq(3, Painter.wrap(p, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", 15, 11 * p.textW("a", 15, Gfx.REGULAR)).size());
            });
            g.test("内置主题的内容都在安全区里", () -> {
                for (Theme t : Themes.builtin()) for (String s : Theme.SCREENS) {
                    Theme.Layout l = t.get(s);
                    float[] b = Theme.base(s);
                    yes(!l.items.isEmpty(), t.id + " " + s + " 是空的");
                    for (Widget w : l.items)
                        yes(w.x >= b[0] * l.w - 1 && w.y >= b[1] * l.h - 1 && w.x + w.w <= b[2] * l.w + 1 && w.y + w.h <= b[3] * l.h + 1,
                                t.id + "/" + s + "/" + w.type + " 出了安全区 " + w.x + "," + w.y + " " + w.w + "×" + w.h);
                }
            });
            g.test("存了再读完全一样", () -> {
                for (Theme t : Themes.builtin()) eq(t.toJson(), Theme.fromJson(t.id, t.toJson()).toJson());
            });
            g.test("写错的值会修正", () -> {
                Theme t = Theme.fromJson("x", "{\"cluster\":{\"w\":9,\"h\":-1,\"items\":[{\"type\":\"gauge\",\"w\":1e9,\"min\":5,\"max\":5,\"step\":0},{\"type\":\"不存在\"},7,null,{\"type\":\"bar\",\"step\":0.0001}]}}");
                eq(1920, t.get("cluster").w);
                eq(2, t.get("cluster").items.size());
                yes(t.get("cluster").items.get(1).step >= 2, "刻度会密到卡死");
                fails(Json.ParseError.class, () -> Theme.fromJson("x", "{\"name\":\"空\"}"));
                fails(Json.ParseError.class, () -> Theme.fromJson("x", " ".repeat(Theme.MAX_BYTES + 1)));
            });
            g.test("坏文件跳过，其余照常", () -> {
                File d = tmp();
                Files.writeString(new File(d, "bad.json").toPath(), "{oops");
                Files.writeString(new File(d, "good.json").toPath(), Themes.builtin().get(0).toJson());
                ThemeStore s = new ThemeStore(d);
                eq(1, s.broken().size());
                yes(s.find("good") != null && s.find("bad") == null, "读错了");
                yes(!s.find("good").builtin, "外来文件不能冒充内置");
            });
            g.test("内置不能覆盖也不能删", () -> {
                ThemeStore s = new ThemeStore(tmp());
                Theme t = s.find("rings").copy("rings", "假");
                fails(java.io.IOException.class, () -> s.save(t));
                yes(!s.delete("rings"), "删掉了内置主题");
                Theme f = s.fork(s.find("rings"), 1000);
                s.save(f);
                Theme f2 = s.fork(s.find("rings"), 1000);
                yes(!f2.id.equals(f.id) && !f2.name.equals(f.name), "重名");
                yes(s.delete(f.id) && s.find(f.id) == null, "删不掉自己的");
            });
            g.test("图片名不许带路径", () -> {
                for (String s : new String[]{"../a.png", "a/b.png", "a\\b.png", ".png", ".a.png", "a.exe", "", null}) yes(!ThemeStore.okImage(s), "放行了 " + s);
                yes(ThemeStore.okImage("车标 1.PNG") && ThemeStore.okImage("a.jpeg"), "误拒");
            });
        });

        SUITES.put("编辑器", g -> {
            g.test("拖动、缩放、撤销、重做", () -> {
                Editor e = new Editor(Themes.builtin().get(0).copy("m", "m"));
                String before = e.theme().toJson();
                e.down(376, 338, 20);
                eq("gauge", e.current().type);
                e.drag(476, 388);
                e.drag(576, 438);
                e.up();
                eq(350f, e.current().x);
                eq(210f, e.current().y);
                float r = e.current().x + e.current().w, b = e.current().y + e.current().h;
                e.down(r, b, 20);
                e.drag(r - 100, b - 60);
                e.up();
                eq(350f, e.current().w);
                String after = e.theme().toJson();
                e.undo();
                e.undo();
                eq(before, e.theme().toJson());
                yes(!e.canUndo(), "一次拖动应只算一步");
                e.redo();
                e.redo();
                eq(after, e.theme().toJson());
            });
            g.test("最多 60 个控件", () -> {
                Editor e = new Editor(new Theme("m", "m"));
                for (int i = 0; i < 60; i++) yes(e.add("text"), "第 " + i + " 个加不进去");
                yes(!e.add("text"), "超过上限");
                e.duplicate();
                eq(60, e.layout().items.size());
            });
            g.test("乱点一万次不出错，控件不会丢出屏幕", () -> {
                Random r = new Random(42);
                Editor e = new Editor(Themes.builtin().get(2).copy("m", "m"));
                for (int i = 0; i < 10000; i++) {
                    switch (r.nextInt(17)) {
                        case 0 -> e.add(Widget.TYPES[r.nextInt(Widget.TYPES.length)]);
                        case 1 -> e.delete();
                        case 2 -> e.duplicate();
                        case 3 -> e.toFront(r.nextBoolean());
                        case 4 -> e.undo();
                        case 5 -> e.redo();
                        case 6 -> e.screen(Theme.SCREENS[r.nextInt(3)]);
                        case 7 -> e.nextSig(r.nextBoolean() ? 1 : -1);
                        case 8 -> { if (e.current() != null) e.max(e.current().max + r.nextInt(400) - 200); }
                        case 9 -> e.nudge(r.nextInt(3) * 10 - 10, 10, 0, 0);
                        case 10 -> e.nudge(0, 0, r.nextInt(3) * 10 - 10, -10);
                        case 11 -> e.align(r.nextInt(3));
                        case 12 -> e.text("改" + i);
                        default -> {
                            float w = e.layout().w, h = e.layout().h;
                            e.down(r.nextFloat() * w, r.nextFloat() * h, 40);
                            for (int k = 0; k < 3; k++) e.drag(r.nextFloat() * w * 2 - w / 2, r.nextFloat() * h * 2 - h / 2);
                            e.up();
                        }
                    }
                    for (Widget w : e.layout().items) {
                        yes(w.x + w.w >= 30 && w.y + w.h >= 10 && w.x <= e.layout().w - 30 && w.y <= e.layout().h - 10, w.type + " 丢到屏幕外");
                        yes(w.w >= 2 && w.h >= 2 && w.max > w.min && w.step > 0, w.type + " 参数坏了");
                    }
                    if (i % 500 == 0) eq(e.theme().toJson(), Theme.fromJson("m", e.theme().toJson()).toJson());
                }
            });
        });
    }
}
