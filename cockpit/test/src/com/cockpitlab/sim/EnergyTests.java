package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cap.Qnx;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.Energy;
import com.cockpitlab.core.sig.Live;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.cockpitlab.sim.T.*;

/** 电耗：现在多少，这次停车、行驶、充电一共多少。数都是编的，写法和快慢照实车。 */
final class EnergyTests {
    private static final String[] USED = {"acKwh", "lowKwh", "outKwh"};

    /** 一台车：半秒一行电流，挡位、车速、电源每秒报一遍，车自己记的三样满 0.01 千瓦时写一次 */
    private static final class Rig {
        final Live l = new Live("x");
        Energy e = new Energy();
        long now = 100000;
        String gear = "P";
        double kw = .5, v, ign = 4, eng, soc = 90, odo = 1000, ac, low = .36, out, gun = Double.NaN, state = Double.NaN;
        final double[] used = new double[3], told = new double[3];
        /** same 电流没变，所以不写；mute 连别的也不写了；gone 日志断了 */
        boolean same, mute, gone;
        Map<String, Object> u;

        Rig go(double sec) {
            for (long to = now + Math.round(sec * 1000); now < to; ) {
                now += 500;
                double[] use = {ac, low, out};
                for (int i = 0; i < 3; i++) used[i] += use[i] / 7200;
                odo += v / 7200;
                if (gone) { u = null; continue; }
                if (!mute) write();
                if (now % 1000 == 0) tick();
            }
            return this;
        }

        private void write() {
            l.put("accel", now % 1000 / 1000.0, now);
            for (int i = 0; i < 3; i++) {
                double x = Math.round(used[i] * 100) / 100.0;
                if (x != told[i]) l.put(USED[i], told[i] = x, now);
            }
            if (same) return;
            l.put("amp", kw * 2.73, now);
            e.power(kw, now);
        }

        private void tick() {
            if (gear != null) l.text("gear", gear, now);
            l.put("speed", v, now);
            l.put("ignition", ign, now);
            if (eng >= 0) l.put("eng", eng, now);
            if (gun >= 0) l.put("plug", gun, now);
            if (state >= 0) l.put("chgState", state, now); else l.drop("chgState");
            l.put("soc", soc, now);
            l.put("odo", Math.floor(odo * 10) / 10, now);
            u = e.tick(l, now);
        }

        /** 熄火再上电 */
        void restart(double off) {
            ign = 2;
            go(2);
            gone = true;
            go(off);
            gone = false;
            ign = 4;
            for (int i = 0; i < 3; i++) used[i] = told[i] = 0;
        }

        Rig drive(double kmh, double sec) { gear = "D1"; v = kmh; return go(sec); }
        Rig park(double sec) { gear = "P"; v = 0; return go(sec); }
        Rig use(double kw) { this.kw = kw; return this; }

        double n(String k) { return Json.num(u, k, Double.NaN); }
        void no(String... ks) { for (String k : ks) yes(!u.containsKey(k), "不该有 " + k + "：" + u); }
        void is(String k) { eq(k, u == null ? null : u.get("k")); }
    }

    static void add() {
        SUITES.put("用电", g -> {
            g.test("一段一段加：给出去的、充回来的分开，平均是净的", () -> {
                Rig r = new Rig().use(1.5).go(605);
                r.is("park");
                near(.25, r.n("kwh"), .005);
                eq(0, r.u.get("back"));
                eq(10, r.u.get("min"));
                near(1.5, r.n("avg"), .005);
                near(1.5, r.n("kw"), .005);
                eq(90, r.u.get("soc"));
                // 发动机转着往回充：还是停车，充回来的另记
                r.eng = 2;
                r.use(-3).go(300);
                r.is("park");
                near(.25, r.n("kwh"), .005);
                near(.25, r.n("back"), .005);
                near(-3, r.n("kw"), .005);
                near(0, r.n("avg"), .01);
                r.no("left", "km", "per", "out");
            });
            g.test("现在用电是三秒平均，一分钟以内不说平均", () -> {
                Rig r = new Rig().go(20);
                for (int i = 0; i < 20; i++) r.use(i % 2 * 4).go(.5);
                near(2, r.n("kw"), .35);
                r.no("avg", "left");
                r.use(6).go(4);
                near(6, r.n("kw"), .01);
            });
            g.test("电流没变车不写一行：别的还在写就照算，最多一分钟", () -> {
                Rig r = new Rig().use(3.6).go(10);
                r.same = true;
                r.go(50);
                near(.06, r.n("kwh"), .002);
                near(3.6, r.n("kw"), .001);
                r.go(300);
                near(.07, r.n("kwh"), .002);
                r.no("kw");
                r.same = false;
                r.go(10);
                near(.08, r.n("kwh"), .002);
                near(3.6, r.n("kw"), .001);
            });
            g.test("超过十秒什么都没听到：那一段不算，也不算进分钟数", () -> {
                Rig r = new Rig().use(3.6).go(61);
                r.mute = true;
                r.go(8);
                r.mute = false;
                r.go(1);
                near(.069, r.n("kwh"), .002);
                r.mute = true;
                r.go(900);
                r.no("kw");
                r.mute = false;
                r.go(11);
                near(.08, r.n("kwh"), .002);
                eq(1, r.u.get("min"));
                near(3.6, r.n("avg"), .01);
            });
            g.test("没人看就不读：歇着的不算，回来接着算；半小时以上重新算", () -> {
                Rig r = new Rig().use(3.6).go(101);
                r.gone = true;
                r.go(1500);
                r.gone = false;
                r.go(100);
                near(.2, r.n("kwh"), .01);
                eq(3, r.u.get("min"));
                r.gone = true;
                r.go(1900);
                r.gone = false;
                r.go(100);
                near(.1, r.n("kwh"), .01);
                eq(1, r.u.get("min"));
            });
            g.test("停车：挂进 P 开始，只换挡、慢慢挪不算走，开走才结束", () -> {
                Rig r = new Rig().use(3.6).go(101);
                for (String k : new String[]{"R", "N", "D1", "P", "D1"}) { r.gear = k; r.go(20); r.is("park"); }
                r.v = 2.5;
                r.go(20);
                r.v = 8;
                r.go(2);
                r.v = 0;
                r.go(5);
                r.is("park");
                near(.23, r.n("kwh"), .01);
                r.drive(20, 6);
                r.is("drive");
                eq(0, r.u.get("min"));
                // 等红灯还算开着
                r.drive(0, 300);
                r.is("drive");
                r.park(2);
                r.is("park");
                near(0, r.n("kwh"), .005);
            });
            g.test("行驶：停一会儿接着算，停着时用的也在里面；停过半小时重新算", () -> {
                Rig r = new Rig().use(18).drive(60, 606);
                near(3, r.n("kwh"), .05);
                near(10, r.n("km"), .15);
                near(30, r.n("per"), .6);
                r.use(3.6).park(1000).is("park");
                r.use(18).drive(60, 306).is("drive");
                near(3 + 1 + 1.5, r.n("kwh"), .1);
                near(15, r.n("km"), .3);
                r.use(.5).park(1900).use(18).drive(60, 66).is("drive");
                near(.3, r.n("kwh"), .03);
                near(1, r.n("km"), .11);
                // 熄火二十分钟还是同一次，四十分钟就不是了
                r.use(0).park(5);
                r.restart(1200);
                r.go(20).use(18).drive(60, 66);
                near(.64, r.n("kwh"), .03);
                r.use(0).park(5);
                r.restart(2400);
                r.go(20).use(18).drive(60, 30);
                near(.13, r.n("kwh"), .03);
                r.no("km", "per");
            });
            g.test("一上来就在 D 挡等红灯，算行驶；一直不知道挡位，没动就当停着", () -> {
                Rig r = new Rig();
                r.gear = "D1";
                r.go(5).is("drive");
                r = new Rig();
                r.gear = null;
                r.go(30);
                eq(null, r.u);
                r.go(20).is("park");
                r.v = 30;
                r.go(5).is("drive");
            });
            g.test("在 P 挡重新上电，是新的一次停车", () -> {
                Rig r = new Rig().use(3.6).go(605);
                r.restart(300);
                r.go(10).is("park");
                near(.01, r.n("kwh"), .005);
                eq(0, r.u.get("min"));
            });
            g.test("插着充电：停着、发动机没转、连着进电十秒才算，充的另算，不说还能用多久", () -> {
                Rig r = new Rig().use(1).go(361);
                r.use(-7).go(8).is("park");
                r.use(1).go(5).use(-7).go(15).is("charge");
                near(.027, r.n("kwh"), .01);
                r.go(1790);
                near(3.51, r.n("kwh"), .02);
                near(7, r.n("avg"), .05);
                near(-7, r.n("kw"), .01);
                eq(30, r.u.get("min"));
                r.no("left", "back");
                // 拔了一分钟以后，说回这次停车的：充进去的不在里面，那 8 秒没认成充电的还在
                r.use(1).go(70).is("park");
                near(.1, r.n("kwh"), .02);
                near(.016, r.n("back"), .005);
                r.use(-7).go(330).is("charge");
                near(3.51 + .64, r.n("kwh"), .03);
                // 发动机转起来往回充的不算
                r.eng = 2;
                r.go(5).is("park");
                // 行驶里没有充的电
                r.eng = 0;
                r.use(18).drive(60, 120).is("drive");
                near(.05, r.n("back"), .06);
            });
            g.test("宁可不认：在 D 挡、开着、发动机转着、不知道发动机转没转、断断续续进电，都不算充电", () -> {
                Rig r = new Rig().use(-7);
                r.gear = "D1";
                r.go(120).is("drive");
                r = new Rig().use(-20).drive(60, 120);
                r.is("drive");
                r = new Rig().use(-7);
                r.eng = 2;
                r.go(120).is("park");
                // 发动机报的是停着，转速却有数
                r = new Rig().use(-7);
                for (int i = 0; i < 60; i++) { r.l.put("rpm", 1150, r.now); r.go(1).is("park"); }
                r = new Rig().use(-7);
                r.eng = -1;
                r.go(120).is("park");
                r = new Rig();
                for (int i = 0; i < 20; i++) r.use(-7).go(6).use(1).go(5).is("park");
                // 正充着，挂上挡走了：马上不算
                r = new Rig().use(-7).go(30);
                r.is("charge");
                r.use(18).drive(20, 4).is("drive");
            });
            g.test("车报了插着枪：三秒就认，没开始充、充满了也算插着；拔了马上结束；对外放电不算", () -> {
                Rig r = new Rig().use(.1);
                r.gun = 0;
                r.go(61).is("park");
                r.gun = 1;
                r.go(2).is("park");
                r.go(4).is("charge");
                eq(1, r.u.get("gun"));
                r.go(300).is("charge");
                // 插着没充的时间不算
                eq(0, r.u.get("min"));
                r.no("full");
                r.use(-7).go(125).is("charge");
                eq(2, r.u.get("min"));
                r.gun = 0;
                r.go(1).is("park");
                // 不知道发动机转没转，车说插着枪，也认
                r = new Rig().use(-7);
                r.eng = -1;
                r.gun = 1;
                r.go(6).is("charge");
                // 对外放电也要插枪：往外给的多、或者对外放电的数在动，都不算
                r = new Rig().use(1.8);
                r.gun = 1;
                r.go(120).is("park");
                r = new Rig().use(.3).go(60);
                r.out = 1.8;
                r.go(60);
                r.gun = 1;
                r.go(30).is("park");
                // 没报过插枪的，一直是零也不妨碍按电流认
                r = new Rig().use(-7);
                r.gun = 0;
                r.go(15).is("charge");
                r.no("gun");
            });
            g.test("快充：枪那个数一直是 0，看充电状态。电真在进才认，三秒；充完还插着也算；状态没了就是拔了", () -> {
                Rig r = new Rig().use(.3);
                r.gun = 0;
                r.state = 1;
                r.go(30).is("park");
                r.use(-58).go(3).is("park");
                r.go(4).is("charge");
                eq(1, r.u.get("gun"));
                r.state = 3;
                r.use(.2).go(300).is("charge");
                eq(1, r.u.get("gun"));
                r.state = -1;
                r.go(1).is("park");
                r.go(60).is("park");
                // 不知道发动机转没转：说在充、电也在进，认
                r = new Rig().use(-58);
                r.eng = -1;
                r.state = 1;
                r.go(8).is("charge");
                // 只说充完了、没充过的，不算插着
                r = new Rig().use(.3);
                r.gun = 0;
                r.state = 3;
                r.go(120).is("park");
                // 发动机转着、不在 P 挡，说什么都不算
                r = new Rig().use(-58);
                r.state = 1;
                r.eng = 2;
                r.go(60).is("park");
                r = new Rig().use(-58);
                r.state = 1;
                r.gear = "D1";
                r.go(60).is("drive");
                // 慢充拔了枪，状态晚一步才变：不再认回去
                r = new Rig().use(-6);
                r.gun = r.state = 1;
                r.go(20).is("charge");
                r.gun = 0;
                r.use(.3).go(1).is("park");
                for (int i = 0; i < 20; i++) r.go(1).is("park");
                r.state = 3;
                r.go(60).is("park");
            });
            g.test("还要多久：车报的先用，会自己往下减；没报就按功率算，写明是算的；快充八成以前只说到八成", () -> {
                Rig r = new Rig().use(-6);
                r.soc = 50;
                r.go(20).is("charge");
                r.no("full");
                // 一格 0.37 千瓦时，差 50 格，6 千瓦
                r.l.put("kwh", 18.5, r.now);
                r.go(2);
                near(185, r.n("full"), 2);
                eq(1, r.u.get("about"));
                r.no("to");
                r.use(-60).go(600);
                near(30 * .37 / 60 * 60, r.n("full"), 1.5);
                eq(80, r.u.get("to"));
                r.soc = 85;
                r.go(2).no("to");
                near(15 * .37 / 60 * 60, r.n("full"), 1.5);
                r.l.put("chgHour", 1, r.now);
                r.l.put("chgMin", 20, r.now);
                eq(80, r.go(1).u.get("full"));
                r.no("about", "to");
                near(70, r.go(600).n("full"), 1);
                // 充完了：不再说还要多久
                r.l.drop("chgHour");
                r.use(0).go(30).is("charge");
                r.no("full");
                // 一格多少没报过，涨了两格以后自己算得出
                r = new Rig().use(-7.4);
                r.soc = 40;
                r.go(360).no("full");
                r.soc = 42;
                near(58 * .37 / 7.4 * 60, r.go(1).n("full"), 12);
            });
            g.test("正充着电，日志断了很久：回来不出错，当成新的一次停车，再充再认", () -> {
                Rig r = new Rig().use(1).go(361).use(-7).go(60);
                r.is("charge");
                r.gone = true;
                r.go(2400);
                r.gone = false;
                r.go(3).is("park");
                near(0, r.n("kwh"), .01);
                r.go(30).is("charge");
                near(.06, r.n("kwh"), .02);
            });
            g.test("空调和低压电器：看多久跳一下，两下才算得出；关了马上是 0", () -> {
                Rig r = new Rig();
                r.l.put("acOn", 0, r.now);
                r.go(95);
                eq(0, r.u.get("ac"));
                r.no("low", "out");
                r.go(60);
                near(.36, r.n("low"), .01);
                r.ac = 2.4;
                r.l.put("acOn", 1, r.now);
                r.go(8);
                r.no("ac");
                r.go(25);
                near(2.4, r.n("ac"), .12);
                // 很费电时几秒跳一下，多看几跳，不会忽高忽低
                r.ac = 6;
                r.go(30);
                for (int i = 0; i < 20; i++) near(6, r.go(1).n("ac"), .5);
                // 用得少了：该跳没跳，就往下走
                r.ac = .5;
                double was = 9;
                for (int i = 0; i < 50; i++) { double x = r.go(1).n("ac"); yes(x <= was + .01, "又高了 " + x); was = x; }
                near(.72, was, .1);
                r.go(100);
                near(.5, r.n("ac"), .04);
                r.ac = 0;
                r.l.put("acOn", 0, r.now);
                eq(0, r.go(1).u.get("ac"));
                near(.36, r.n("low"), .01);
            });
            g.test("不知道空调开没开：别的在跳，它十几分钟不跳，就是没用；什么都不跳就不说", () -> {
                Rig r = new Rig().go(600);
                r.no("ac");
                eq(0, r.go(200).u.get("ac"));
                r = new Rig();
                r.low = 0;
                r.go(1500).no("ac", "low");
            });
            g.test("对外放电：它的数动了才有，停了就没有", () -> {
                Rig r = new Rig().go(60);
                r.out = 1.8;
                r.go(50);
                near(1.8, r.n("out"), .1);
                r.out = 0;
                r.go(900).no("out");
            });
            g.test("车自己记的数变小了：没听着的时候熄过火，从重新听到时算起，只算一次", () -> {
                Rig r = new Rig().use(3.6).go(601);
                near(.6, r.n("kwh"), .01);
                r.gone = true;
                r.go(300);
                for (int i = 0; i < 3; i++) r.used[i] = r.told[i] = 0;
                r.gone = false;
                // 还没跳以前看不出来
                r.go(40).is("park");
                near(.64, r.n("kwh"), .01);
                r.go(20);
                near(.06, r.n("kwh"), .01);
                eq(90, r.u.get("soc"));
                // 空调过一会儿才第一次跳，也是从零开始的，不再重算
                r.l.put("acKwh", .8, r.now);
                r.go(300);
                r.l.put("acKwh", .01, r.now);
                r.go(5);
                near(.365, r.n("kwh"), .01);
            });
            g.test("没听着的时候挪过车，是另一次停车", () -> {
                Rig r = new Rig().use(3.6).go(601);
                r.gone = true;
                r.go(300);
                r.odo += 2;
                r.gone = false;
                r.go(20);
                near(.02, r.n("kwh"), .005);
            });
            g.test("还能用多久：车报过剩多少千瓦时才有，按电量折算，下次开机还记得", () -> {
                Rig r = new Rig().use(1.44);
                r.soc = 92;
                r.go(61).no("left");
                r.l.put("kwh", 29, r.now);
                r.go(2);
                near(29 / 1.44, r.n("left"), .06);
                r.soc = 46;
                near(14.5 / 1.44, r.go(1).n("left"), .06);
                r.eng = 2;
                r.go(1).no("left");
                r.eng = 0;
                r.use(.01).go(7200).no("left");
                File f = new File(tmp(), "energy.json");
                r.e.save(f, r.now, 1_000_000);
                Rig n = new Rig().use(1.44);
                n.soc = 46;
                n.e.load(f, n.now, 1_000_000 + 9 * 86400_000L);
                n.go(62);
                near(14.5 / 1.44, n.n("left"), .06);
                eq(1, n.u.get("min"));
            });
            g.test("应用重启接着算：半小时以内、还在 P；熄过火、隔久了、钟拨回去都重新算", () -> {
                File f = new File(tmp(), "energy.json");
                Rig r = new Rig().use(3.6).go(605);
                r.e.save(f, r.now, 5_000_000);
                long size = f.length();
                yes(size > 50 && size < 1000, "存了 " + size + " 字节");
                // 没有变化不写
                yes(f.delete(), "");
                r.e.save(f, r.now, 5_000_000);
                yes(!f.exists(), "没变也写了");
                r.go(1);
                r.e.save(f, r.now, 5_001_000);
                for (long[] x : new long[][]{{60, 1}, {1700, 1}, {1900, 0}, {-300, 0}}) {
                    Rig n = again(f, r, x[0]);
                    n.go(30).is("park");
                    near(x[1] * .605 + .03, n.n("kwh"), .006);
                    eq(x[1] * 10, n.u.get("min"));
                }
                // 熄过火：低压电器的数比上次小
                Rig n = again(f, r, 60);
                n.used[1] = n.told[1] = 0;
                n.go(70);
                near(.07, n.n("kwh"), .006);
                // 挪走了：不再是那次停车
                n = again(f, r, 60);
                n.drive(30, 10).is("drive");
                near(.006, n.n("kwh"), .005);
                // 坏的、没有的当没有
                Files.writeString(f.toPath(), "{坏的");
                n = again(f, r, 60);
                n.go(30);
                near(.03, n.n("kwh"), .006);
                n = again(new File(f.getParentFile(), "没有"), r, 60);
                n.go(30).is("park");
            });
            g.test("应用重启，行驶接着算", () -> {
                File f = new File(tmp(), "energy.json");
                Rig r = new Rig().use(18).drive(60, 606);
                r.e.save(f, r.now, 5_000_000);
                Rig n = again(f, r, 120);
                n.odo = r.odo + 2;
                n.use(18).drive(60, 300);
                // 没听着的两公里不算，电也没算，百公里电耗不会变
                near(15, n.n("km"), .3);
                near(30, n.n("per"), 1);
            });
            g.test("不知道的不写：没有电压就没有用量，挡位和电源断了留着原来的", () -> {
                Rig r = new Rig();
                r.same = true;
                r.go(30).is("park");
                r.no("kw", "kwh", "back", "avg", "left", "ac", "low", "out", "km", "per");
                eq(0, r.u.get("min"));
                r.same = false;
                r.go(30);
                // 上次关机前记下的电量不算
                Live l = r.l;
                l.drop("gear");
                r.gear = null;
                r.go(60).is("park");
            });
            g.test("旧日志里的几跳带着时刻：一接上就算得出，不当成刚跳的", () -> {
                Logs p = new Logs();
                LiveTests.Got o = new LiveTests.Got();
                p.again();
                // 空调 14.4 秒跳一下是 2.5 千瓦；低压电器只有一跳
                for (String s : new String[]{"18:30:10.000 9306201 0.210000", "18:30:20.000 9306202 0.350000", "18:30:24.400 9306201 0.220000", "18:30:38.800 9306201 0.230000"}) {
                    String[] x = s.split(" ");
                    yes(p.feed(line(x[0], x[1] + ",0 " + x[2]), 5000, true, o), "没认出来 " + s);
                }
                eq("{}", o.v.toString());
                p.feed(line("18:30:45.800", "3276821,133 0.010000"), 50000, false, o);
                eq("{\"acKwh\":[[0.21,35.8],[0.22,21.4],[0.23,7]],\"lowKwh\":[[0.35,25.8]]}", Json.write(o.v.get("steps")));
                eq(0.23, o.v.get("acKwh"));
                eq(0.35, o.v.get("lowKwh"));
                yes(!o.v.containsKey("outKwh"), "没有的也报了");
                // 只报一次
                o.v.clear();
                p.feed(line("18:30:46.800", "3276821,133 0.020000"), 51000, false, o);
                p.feed(line("18:30:47.000", "9306202,0 0.360000"), 51200, false, o);
                eq("{accel=0.02, lowKwh=0.36}", o.v.toString());

                Rig r = new Rig();
                r.gone = true;
                r.go(20);
                r.gone = false;
                r.l.json("steps", Json.parse("{\"acKwh\":[[0.21,35.8],[0.22,21.4],[0.23,7]],\"lowKwh\":[[0.35,25.8]]}"), r.now);
                r.l.put("acKwh", .23, r.now);
                r.l.put("lowKwh", .35, r.now);
                r.told[1] = r.used[1] = .35;
                r.low = .4;
                r.go(1);
                near(2.5, r.n("ac"), .01);
                r.no("low");
                // 下一跳来了，两跳隔 25.8 + 45 秒多一点
                r.go(46);
                near(.5, r.n("low"), .02);
                // 又接了一次，旧日志还是那几跳：已经知道的不重复算
                r.l.json("steps", Json.parse("{\"lowKwh\":[[0.35,73],[0.36,1]]}"), r.now);
                r.go(2);
                near(.5, r.n("low"), .02);
            });
            g.test("旧日志里的数比记得的小：熄过火", () -> {
                File f = new File(tmp(), "energy.json");
                Rig r = new Rig().use(3.6).go(605);
                r.e.save(f, r.now, 5_000_000);
                Rig n = again(f, r, 300);
                n.l.json("steps", Json.parse("{\"lowKwh\":[[0.05,90],[0.06,3],[0.01,1]]}"), n.now + 500);
                n.l.put("lowKwh", .01, n.now + 500);
                n.told[1] = n.used[1] = .01;
                n.go(20);
                near(.02, n.n("kwh"), .005);
                // 旧日志里的和记得的一样，就是没熄过
                n = again(f, r, 60);
                n.l.json("steps", Json.parse("{\"lowKwh\":[[0.05,70],[0.06,3]]}"), n.now + 500);
                n.l.put("lowKwh", .06, n.now + 500);
                n.go(5);
                near(.605, n.n("kwh"), .006);
            });
            g.test("日志解析：车自己记的三样用电，眼下油耗的第二个来源", () -> {
                Logs p = new Logs();
                LiveTests.Got o = new LiveTests.Got();
                p.feed(line("18:30:00.000", "9306201,0 0.010000"), 1000, false, o);
                p.feed(line("18:30:00.000", "9306202,0 0.350000"), 1000, false, o);
                p.feed(line("18:30:00.000", "9306203,0 1.200000"), 1000, false, o);
                // 对外放电那一条还没在车上见过，不给画面
                eq("{acKwh=0.01, lowKwh=0.35}", o.v.toString());
                // 不可能的数：原来那个也不能再信
                p.feed(line("18:30:00.000", "9306202,0 -1.000000"), 1000, false, o);
                eq("{acKwh=0.01}", o.v.toString());
                o.v.clear();
                p.feed(line("18:30:00.000", "7012366,0 2.600000"), 1000, true, o);
                eq("{}", o.v.toString());
                p.feed(line("18:30:00.000", "7012367,0 1"), 1000, false, o);
                p.feed(line("18:30:00.000", "7012366,0 2.600000"), 1000, false, o);
                eq("{fuelIdle=1.0, fuelNow=2.6}", o.v.toString());
                // 行车电脑在说就听它的：总线上的晚一点
                p.feed("Dec 29 18:30:43.246                    CLST.471108                 CLST      0  [BroadcastTripComputer][769]TC data: 0, 77056, 65535, 58, 31, 1, 65535, 44, 533, 1, 1, 74, 8, 103, 65535, 65535", 2000, false, o);
                p.feed(line("18:30:00.000", "7012366,0 2.600000"), 2300, false, o);
                eq(3.1, o.v.get("fuelNow"));
                p.feed(line("18:30:00.000", "7012366,0 2.900000"), 3600, false, o);
                eq(2.9, o.v.get("fuelNow"));
            });
            g.test("虚拟车：空调开着费电，三样照车上的写法写，重新上电从零记", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    VirtualCar v = new VirtualCar(f);
                    v.scene("park");
                    for (int i = 0; i < 50; i++) v.step(.1);
                    double idle = num(v, "kw");
                    v.set("acOn", 1);
                    for (int i = 0; i < 300; i++) v.step(.1);
                    yes(num(v, "kw") > idle + 2, "空调开了电流没上去 " + num(v, "kw"));
                    for (int i = 0; i < 5700; i++) v.step(.1);
                    near(idle + .9, num(v, "kw"), .15);
                    // 十分钟：0.35 千瓦是 0.06，空调先多后少是 0.25
                    eq("0.060000", last(f, 9306202));
                    near(.25, Double.parseDouble(last(f, 9306201)), .011);
                    eq(null, last(f, 9306203));
                    v.set("v2l", 1.8);
                    for (int i = 0; i < 600; i++) v.step(.1);
                    eq("0.030000", last(f, 9306203));
                    f.wipe();
                    v.ignition(false);
                    v.ignition(true);
                    v.scene("park");
                    v.set("v2l", 0);
                    v.set("plug", 7);
                    for (int i = 0; i < 1100; i++) v.step(.1);
                    eq("0.010000", last(f, 9306202));
                    eq(null, last(f, 9306203));
                    yes(num(v, "kw") < -3, "插着充电电流没反过来");
                }
            });
            g.test("接到应用里：每秒算一次，日志断了收回，日志包里带着，退出时存下", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.driven = true;
                    for (String s : new String[]{"4259857,0 0", "7340033,0 366.000000", "3997716,0 4.000000", "9306202,0 0.350000", "9306201,0 0.120000"}) pro(f, s);
                    Sim s = new Sim(tmp(), UiTests.SCREENS);
                    s.qnx(f);
                    s.onStart = c -> c.qnxLink(true);
                    Cockpit c = s.start();
                    int[] n = {0};
                    await("算出来了", 8000, () -> {
                        pro(f, "3276821,133 " + (n[0]++ % 2));
                        pro(f, "3997716,0 " + (n[0] % 2 == 0 ? "5.000000" : "5.200000"));
                        return use(c).get("kwh") != null && Json.num(use(c), "kw", 0) > 1.8;
                    });
                    eq("park", use(c).get("k"));
                    near(1.87, Json.num(use(c), "kw", 0), .06);
                    eq(0.35, c.live.get("lowKwh"));
                    eq(0.12, c.live.get("acKwh"));
                    Map<String, Object> e = Json.obj(Json.parseObj(Json.write(c.report())).get("energy"));
                    eq("park", Json.obj(e.get("use")).get("k"));
                    eq("0.35 0.12", e.get("lowKwh") + " " + e.get("acKwh"));
                    yes(Json.write(e.get("lowKwhSteps")).startsWith("[[0.35,"), "" + e);
                    c.onUi(() -> { c.qnxLink(false); return null; });
                    s.machine.advance(7000);
                    await("收回", 4000, () -> c.live.get("use") == null);
                    File file = new File(c.pf.dir(), "energy.json");
                    s.quit();
                    eq(1, Json.parseObj(Files.readString(file.toPath())).get("k"));
                }
            });
        });
    }

    /** 隔了 sec 秒，新起来的应用接着上次的 */
    private static Rig again(File f, Rig was, long sec) {
        Rig r = new Rig().use(was.kw);
        r.odo = was.odo;
        r.soc = was.soc;
        System.arraycopy(was.used, 0, r.used, 0, 3);
        System.arraycopy(was.told, 0, r.told, 0, 3);
        r.e.load(f, r.now, 5_001_000 + sec * 1000);
        return r;
    }

    private static String line(String time, String s) { return "Dec 29 " + time + "                    PRO.1654907                  PRO      0  broadcast " + s + " ;  "; }

    private static void pro(FakeQnx f, String s) { f.log("PRO.1654907", "PRO", "broadcast " + s + " ;  "); }

    private static Map<String, Object> use(Cockpit c) { return Json.obj(c.live.get("use")); }

    private static double num(VirtualCar v, String k) { return ((Number) v.truth().get(k)).doubleValue(); }

    /** 假的日志里这个编号最后一次写的数，没写过是 null */
    private static String last(FakeQnx f, int id) throws Exception {
        List<String> l = new ArrayList<>();
        Qnx q = Qnx.open("127.0.0.1", f.port(), () -> true);
        q.run("slog2info -b PRO", 8000, 12 << 20, s -> { if (s.contains("broadcast " + id + ",0 ")) l.add(s); return true; }, () -> true);
        q.close();
        return l.isEmpty() ? null : l.get(l.size() - 1).replaceAll(".*,0 | ;.*", "").trim();
    }
}
