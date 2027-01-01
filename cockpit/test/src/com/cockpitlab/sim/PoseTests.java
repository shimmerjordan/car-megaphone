package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.Level;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.sig.Nose;
import com.cockpitlab.core.sig.Pose;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.sig.Tilt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.cockpitlab.sim.T.*;

/** 车头朝哪、车身斜多少：方向推算、坡度去掉加减速、自己找水平。行车都是编的，见 {@link Drive} */
final class PoseTests {
    /** 慢慢挪的车，20 毫秒一步：车速和方向盘 60 毫秒报一次，定位 0.5 秒一次、慢 0.9 秒 */
    private static final class Park {
        final Nose n = new Nose();
        final List<double[]> past = new ArrayList<>();
        double head = 90, ratio = 17.3, zero;
        String gear = "D";
        boolean gps = true, wheel = true;
        long now = 10000;

        /** 开 sec 秒，时速 kmh，方向盘 turn 度（往左为正） */
        Park go(double sec, double kmh, double turn) {
            double v = kmh / 3.6, k = Math.tan(Math.toRadians(turn / ratio)) / 2.85 / (1 + 0.002 * v * v);
            for (long to = now + Math.round(sec * 1000); now < to; ) {
                now += 20;
                head = (head - Math.toDegrees(k * v * 0.02) * (gear.equals("R") ? -1 : 1) + 720) % 360;
                past.add(new double[]{head, kmh});
                if (now % 60 == 0) n.move(kmh, wheel ? turn + zero : Double.NaN, gear, now);
                double[] q = past.get(Math.max(0, past.size() - 46));
                // 很慢的时候定位的方向是乱的
                if (gps && now % 500 == 0) n.fix(q[1], q[1] < 2 ? now / 7 % 360 : (q[0] + (gear.equals("R") ? 180 : 0)) % 360, gear, now);
            }
            return this;
        }

        double off() { double d = ((n.now() - head) % 360 + 540) % 360 - 180; return Double.isNaN(n.now()) ? 999 : Math.abs(d); }
        void near(double most, String what) { yes(off() < most, what + "：偏了 " + off() + " 度"); }
    }

    /** 拿一段假行车喂它，直到走了 m 米，或者 stop 说够了 */
    private static void ride(Drive d, Level l, double m, boolean high, java.util.function.BooleanSupplier stop) {
        Nose n = new Nose();
        double kmh = 0;
        for (long i = Math.round(d.t * 50) + 1; d.way < m && !stop.getAsBoolean(); i++) {
            d.step();
            long now = 100000 + i * 20;
            if (i % 3 == 0) { kmh = Math.round(d.v * 3.6 / 0.05625) * 0.05625; n.move(kmh, d.steer + 1.5, "D", now); }
            if (i % 3 == 1) l.feed(d.sensor(), kmh / 3.6, n.side(now), now);
            if (high && i % 50 == 0) l.high(d.high(), kmh / 3.6, now);
        }
    }

    /** 停着，车头抬 p 度、右边低 q 度，显示的是多少 */
    private static double[] shown(Drive d, Level l, double p, double q) {
        Tilt t = new Tilt();
        yes(l.up() != null && t.level(l.up(), l.ahead()), "还没找到水平");
        t.feed(d.read(p, q, 0, 0, 0), 0, 0, true, 0);
        return new double[]{t.pitch(), t.roll()};
    }

    private static double[] shown(Tilt t, double[] g) {
        t.rest();
        t.feed(g, 0, 0, true, 0);
        return new double[]{t.pitch(), t.roll()};
    }

    /** 已经找得很准的水平，屏幕后仰 25 度 */
    static Map<String, Object> found() {
        return Json.map("w", 12000, "high", 12000, "q", 0, "qq", 0.002, "mm", 1.002, "m", List.of(0, 0.90631, 0.42262), "qm", List.of(0, 0.00084524, -0.00181262));
    }

    static void add() {
        SUITES.put("方向", g -> {
            g.test("停着、挪车、倒车：方向接着给，倒车不反", () -> {
                Park p = new Park().go(10, 40, 0);
                p.near(0.5, "直着开");
                yes(!p.n.held(p.now), "开着就说是停车前的");
                p.go(4, 1.5, 0).go(20, 0, 0).near(1, "停着");
                yes(p.n.held(p.now), "停着还说是定位刚说的");
                p.ratio = 17.7;
                p.gear = "R";
                p.go(9, 3.5, 470).near(3, "倒着出车位");
                p.gear = "D";
                p.go(8, 3.5, -470).near(5, "往前揉一把");
                p.gear = "R";
                p.go(12, 9, 20).near(4, "倒得快，定位说的正好相反");
                p.gear = "D";
                p.go(1, 0, 0).go(8, 35, 0).near(1, "又开起来");
                yes(!p.n.held(p.now), "开起来了还说是停车前的");
            });
            g.test("弯里定位慢一拍，照样跟得上；方向盘零点不正，开一段就校过来", () -> {
                Park p = new Park().go(10, 40, 0);
                for (int i = 0; i < 6; i++) {
                    for (int k = 0; k < 20; k++) p.go(0.2, 28, i % 2 == 0 ? 190 : -190).near(4, "弯里");
                    p.go(6, 45, 0).near(1, "出弯");
                }
                Park q = new Park();
                q.zero = 3;
                q.go(150, 90, 0);
                q.gps = false;
                q.go(10, 90, 0).near(3, "没有定位的 250 米");
            });
            g.test("推算有个头：三百米没有准的定位就不知道；没有方向盘，挪八米就不知道；不知道车速也一样", () -> {
                Park p = new Park().go(10, 40, 0);
                p.gps = false;
                p.go(24, 40, 0).near(1, "隧道里 270 米");
                p.go(5, 40, 0);
                yes(Double.isNaN(p.n.now()), "三百多米了还在推");
                p.gps = true;
                p.go(3, 40, 0).near(1, "又有定位");
                p.go(5, 1, 0);
                p.wheel = false;
                p.go(6, 3, 0).near(1, "没有方向盘，挪了 5 米");
                p.go(5, 3, 0);
                yes(Double.isNaN(p.n.now()), "没有方向盘，挪了 9 米还敢说");
                p.wheel = true;
                p.go(4, 30, 0);
                for (int i = 0; i < 6; i++) p.n.move(Double.NaN, 0, "D", p.now += 1000);
                yes(Double.isNaN(p.n.now()), "不知道车速，六秒了还敢说");
            });
            g.test("定位乱跳一下不当真，连着说才信；不知道挡位时慢的不信", () -> {
                Park p = new Park().go(10, 40, 0);
                p.gps = false;
                p.go(1, 20, 0);
                for (int i = 0; i < 3; i++) p.n.fix(20, 275, "D", p.now += 500);
                p.near(1, "跳了三次");
                p.n.fix(20, 275, "D", p.now += 500);
                near(275, p.n.now(), 1);
                Nose n = new Nose();
                n.fix(12, 30, null, 1000);
                yes(Double.isNaN(n.now()), "可能是在倒车");
                n.fix(30, 30, null, 1500);
                near(30, n.now(), 0.1);
                n.fix(30, Double.NaN, "D", 2000);
                near(30, n.now(), 0.1);
            });
            g.test("转弯的加速度：往右为正，越快同样的角度转得越少；没有方向盘就看定位", () -> {
                Nose n = new Nose();
                n.move(36, -100, "D", 1000);
                near(100 * Math.tan(Math.toRadians(100 / 17.3)) / 2.85 / 1.2, n.side(1000), 0.01);
                n.move(36, 100, "R", 1100);
                yes(n.side(1100) < -2.9, "往左打应该往左拉 " + n.side(1100));
                n.move(36, Double.NaN, "D", 1200);
                yes(Double.isNaN(n.side(1200)), "不知道也给数");
                n.fix(36, 10, "D", 2000);
                n.fix(36, 15, "D", 2500);
                near(10 * Math.toRadians(10), n.side(2500), 0.01);
            });
        });

        SUITES.put("姿态", g -> {
            // 屏幕后仰 a 度安装；车头抬 p 度、右倾 r 度时传感器读到的重力方向
            g.test("任意安装角度下俯仰和侧倾都对", () -> {
                for (double mount : new double[]{0, 12, 25, -10}) for (double p : new double[]{0, 10, -20, 30}) for (double r : new double[]{0, 8, -25}) {
                    Tilt t = new Tilt();
                    yes(t.level(sensor(mount, 0, 0), null), "平放记不下来");
                    double[] q = shown(t, sensor(mount, p, 0)), w = shown(t, sensor(mount, 0, r));
                    near(p, q[0], 0.01);
                    near(0, q[1], 0.01);
                    near(r, w[1], 0.01);
                    near(0, w[0], 0.01);
                }
            });
            g.test("读数不正常时不记；屏幕平躺着，知道车头在哪边才给数", () -> {
                Tilt t = new Tilt();
                yes(!t.level(new double[]{0, 0, 0}, null), "收了零向量");
                yes(!t.level(new double[]{Double.NaN, 9, 0}, null), "收了非数字");
                yes(!t.ready(), "失败后不该可用");
                yes(t.level(new double[]{0, 0, 9.8}, null) && !t.ready(), "分不出前后也给数");
                yes(t.level(new double[]{0, 0, 9.8}, new double[]{0, 1, 0}) && t.ready(), "知道车头了还不给数");
                near(10, shown(t, new double[]{0, 9.8 * Math.sin(Math.toRadians(10)), 9.8 * Math.cos(Math.toRadians(10))})[0], 0.01);
            });
            g.test("滤波：0.9 秒走六成多", () -> {
                Tilt t = new Tilt();
                t.feed(new double[]{0, 9.8, 0}, 0, 0, true, 0);
                for (int i = 1; i <= 15; i++) t.feed(new double[]{3, 9.3, 0}, 0, 0, true, i * 60);
                near(3 * 0.632, t.current()[0], 0.02);
            });
            g.test("开着车：加减速、转弯那一份减掉了；太急的时候说信不过；车速只有定位给的也说", () -> {
                Drive d = new Drive(5, 25, 0, 0);
                Tilt t = new Tilt(), raw = new Tilt();
                t.level(new double[]{d.up[0] * 9.8, d.up[1] * 9.8, d.up[2] * 9.8}, d.ahead);
                raw.level(new double[]{d.up[0] * 9.8, d.up[1] * 9.8, d.up[2] * 9.8}, d.ahead);
                Nose n = new Nose();
                List<Double> p = new ArrayList<>(), r = new ArrayList<>(), without = new ArrayList<>();
                double kmh = 0;
                int wild = 0, all = 0;
                for (int i = 1; i < 60000; i++) {
                    d.step();
                    long now = i * 20;
                    if (i % 3 == 0) { kmh = Math.round(d.v * 3.6 / 0.05625) * 0.05625; n.move(kmh, d.steer, "D", now); }
                    if (i % 3 != 1) continue;
                    double[] q = d.sensor();
                    t.feed(q, kmh / 3.6, n.side(now), true, now);
                    raw.feed(q, Double.NaN, Double.NaN, true, now);
                    all++;
                    if (t.wild()) { wild++; continue; }
                    p.add(Math.abs(t.pitch() - d.slope));
                    r.add(Math.abs(t.roll() - d.lean));
                    without.add(Math.abs(raw.pitch() - d.slope));
                }
                for (List<Double> l : List.of(p, r, without)) Collections.sort(l);
                double a = p.get(p.size() * 95 / 100), b = r.get(r.size() * 95 / 100), c = without.get(p.size() * 95 / 100);
                yes(a < 1.3 && b < 1.5 && c > 4, "九成五以内：坡度差 " + a + "，侧倾差 " + b + "，不减的话坡度差 " + c);
                yes(wild < all / 20, "老说信不过 " + wild + "/" + all);
                // 急刹
                t.feed(d.read(0, 0, 0, 0, 0), 20, 0, true, 2000000);
                for (int i = 1; i < 20; i++) t.feed(d.read(0, 0, -7, 0, 0), 20 - 7 * i * .06, 0, true, 2000000 + i * 60);
                yes(t.wild(), "急刹还信");
                Tilt s = new Tilt();
                s.level(new double[]{0, 9.8, 0}, null);
                for (int i = 1; i < 60; i++) s.feed(new double[]{0, 9.8, 0}, i * .12, 0, false, i * 60);
                yes(s.wild(), "定位的车速慢一拍，2 米每二次方秒也减不准");
            });
        });

        SUITES.put("自己找水平", g -> {
            g.test("上下坡、走走停停、转弯，怎么装都找得准：三公里左右给数，坡度差不到半度", () -> {
                for (int k = 0; k < 8; k++) {
                    Drive d = new Drive(40 + k, 20 + k * 2, k < 3 ? 0 : k * 40, k < 3 ? 0 : k * 75);
                    Level l = new Level();
                    yes(l.up() == null && l.percent() == 0, "没开就有了");
                    ride(d, l, 1500, true, () -> false);
                    yes(l.up() == null && l.percent() > 10, "一公里半：" + l.percent());
                    ride(d, l, 9000, true, () -> l.up() != null);
                    double at = d.way;
                    double[] a = shown(d, l, 6, 0), b = shown(d, l, 0, 0);
                    yes(Math.abs(a[0] - 6) < 0.5 && Math.abs(b[0]) < 0.5, "第 " + k + " 段，开了 " + Math.round(at) + " 米，坡度差 " + (a[0] - 6) + " " + b[0]);
                    ride(d, l, 20000, true, () -> false);
                    yes(l.done() && l.percent() == 100, "二十公里还没找准");
                    double[] c = shown(d, l, -8, 0), e = shown(d, l, 0, 10);
                    yes(Math.abs(c[0] + 8) < 0.3 && Math.abs(e[1] - 10) < 1 && Math.abs(c[1]) < 1 && Math.abs(e[0]) < 1, "第 " + k + " 段，二十公里：" + java.util.Arrays.toString(c) + " " + java.util.Arrays.toString(e));
                }
            });
            g.test("没有海拔：当路是平的，要开得久一些", () -> {
                for (int k = 0; k < 3; k++) {
                    Drive d = new Drive(60 + k, 30, 0, 0);
                    d.hills = 2;
                    Level l = new Level();
                    ride(d, l, 6000, false, () -> false);
                    yes(l.up() == null, "六公里就敢给数");
                    ride(d, l, 30000, false, () -> l.up() != null);
                    near(6, shown(d, l, 6, 0)[0], 0.5);
                }
            });
            g.test("停在坡上、传感器不动、读数不对，都不当真；开得慢也不算", () -> {
                Drive d = new Drive(7, 25, 0, 0);
                Level l = new Level();
                for (int i = 1; i < 9000; i++) { l.feed(d.read(12, 5, 0, 0, 0), 0, 0, i * 66); if (i % 8 == 0) l.high(100, 0, i * 66); }
                eq(0, l.percent());
                for (int i = 9000; i < 18000; i++) { l.feed(d.read(12, 5, 0, 0, 0), 4, 0, i * 66); if (i % 8 == 0) l.high(100 + i * .05, 4, i * 66); }
                eq(0, l.percent());
                // 一直是同一个读数，车却在加速、上坡
                Level stuck = new Level(), zero = new Level();
                Drive e = new Drive(8, 25, 0, 0);
                for (int i = 1; i < 90000; i++) {
                    e.step();
                    stuck.feed(new double[]{0, 9.1, 3.6}, e.v, 0, i * 20);
                    zero.feed(new double[]{0, 0, 0}, e.v, 0, i * 20);
                    if (i % 50 == 0) { stuck.high(e.high(), e.v, i * 20); zero.high(e.high(), e.v, i * 20); }
                }
                yes(e.way > 10000 && stuck.up() == null && zero.up() == null, "坏的传感器也找到了 " + stuck.facts() + zero.facts());
                // 找到以后停在坡上，再开，还是原来的
                Level k = new Level();
                Drive f = new Drive(9, 25, 0, 0);
                ride(f, k, 12000, true, () -> false);
                double was = shown(f, k, 0, 0)[0];
                long at = 100000 + Math.round(f.t * 1000);
                for (int i = 1; i < 9000; i++) { k.feed(f.read(12, 5, 0, 0, 0), 0, 0, at + i * 66); if (i % 8 == 0) k.high(100, 0, at + i * 66); }
                near(was, shown(f, k, 0, 0)[0], 0.001);
            });
            g.test("存下来再读回，接着用；一分钟最多存一次；旧的慢慢不算数", () -> {
                Drive d = new Drive(11, 28, 0, 0);
                Level l = new Level();
                yes(l.save(true, 1) == null, "没找过也存");
                ride(d, l, 12000, true, () -> false);
                Map<String, Object> m = l.save(false, 600000);
                yes(m != null && l.save(false, 700000) == null, "没变过又存");
                Level q = new Level();
                q.load(Json.parseObj(Json.write(m)));
                for (int i = 0; i < 3; i++) { near(l.up()[i], q.up()[i], 0.001); near(l.ahead()[i], q.ahead()[i], 0.001); }
                yes(q.percent() == 100 && q.save(true, 1) == null, "刚读回来就又要存");
                ride(d, l, 12400, true, () -> false);
                yes(l.save(false, 630000) == null && l.save(false, 661000) != null, "一分钟不止存一次，或者变了不存");
                // 坏的存档当没有
                for (String s : new String[]{"{}", "{\"w\":5000}", "{\"w\":5000,\"m\":[9,9,9],\"qm\":[0,0,0]}", "{\"w\":-1,\"m\":[0,1,0],\"qm\":[0,0,0]}", "{\"w\":5000,\"m\":[0,\"x\",0],\"qm\":[0,0,0]}"}) {
                    Level b = new Level();
                    b.load(Json.parseObj(s));
                    yes(b.up() == null && b.percent() == 0, "坏的也收了 " + s);
                }
                // 座椅、行李压得车身变了一度半，开远了跟得上
                Drive far = new Drive(12, 29.5, 0, 0);
                ride(far, q, 120000, true, () -> false);
                near(0, shown(far, q, 0, 0)[0], 0.7);
            });
        });

        SUITES.put("姿态接进应用", g -> {
            g.test("开一段自己校好，存下，下次开机就有；记过的先用记的；日志包里有原始读数；停着方向和海拔接着给", () -> {
                java.io.File dir = tmp();
                Sim s = new Sim(dir, UiTests.SCREENS);
                Cockpit c = s.start();
                Drive d = new Drive(21, 25, 0, 0);
                double kmh = 0;
                String half = "";
                for (int i = 1; i < 60000 && !says(c).equals("正常，水平是自动校的"); i++) {
                    d.step();
                    s.machine.advance(20);
                    long now = c.pf.up();
                    if (i % 3 == 0) {
                        kmh = d.v * 3.6;
                        c.live.alive(now);
                        c.live.put("steer", d.steer, now);
                        c.feedText(Sig.GEAR, "D", QnxParser.SRC, QnxParser.PRIO);
                        c.feed(Sig.SPEED, kmh, QnxParser.SRC, QnxParser.PRIO);
                    }
                    if (i % 3 == 1) { double[] q = d.sensor(); c.pose.gravity(q[0], q[1], q[2], "加速度传感器"); }
                    if (i % 50 == 0) c.pose.fix(kmh, d.heading, d.high());
                    if (i == 100) eq("开两三公里就能自己校好，也可以停在平地点“记一次水平”", says(c));
                    if (d.way > 1200 && half.isEmpty()) { half = says(c); eq(null, c.live.get("pitch")); }
                }
                yes(half.matches("边开边校，到 \\d+% 了，也可以停在平地点“记一次水平”"), half);
                eq("正常，水平是自动校的", says(c));
                eq("记一次水平", c.sources().get("姿态").action);
                // 停下来
                double[] q = d.read(5, 0, 0, 0, 0);
                for (int i = 0; i < 25; i++) { stand(s, c, q, 14); Thread.sleep(60); }
                near(5, c.truth.num(Sig.PITCH, c.pf.up()), 0.6);
                near(0, c.truth.num(Sig.ROLL, c.pf.up()), 1.2);
                eq(Pose.STILL, c.truth.get(Sig.HEADING, c.pf.up()).src);
                eq(Pose.STILL, c.truth.get(Sig.ALTITUDE, c.pf.up()).src);
                near(0, ((c.truth.num(Sig.HEADING, c.pf.up()) - d.heading) % 360 + 540) % 360 - 180, 6);
                Map<String, Object> r = Json.obj(c.report().get("pose"));
                eq("auto", r.get("use"));
                yes(Json.arr(r.get("raw")).size() == 3 && Json.num(Json.obj(r.get("auto")), "km", 0) >= 2, "日志包里没有 " + r);
                yes(!Json.write(r).matches(".*(heading|altitude|height).*"), "方向、海拔进了日志包 " + r);
                s.quit();

                s = new Sim(dir, UiTests.SCREENS);
                Cockpit e = s.start();
                // 还不知道车停没停，先不给；知道停着，头一下就给
                e.pose.gravity(q[0], q[1], q[2], "加速度传感器");
                eq(null, e.live.get("pitch"));
                stand(s, e, q, 1);
                near(5, e.truth.num(Sig.PITCH, e.pf.up()), 0.6);
                // 停在平地记一次：先用记的
                stand(s, e, d.read(0, 0, 0, 0, 0), 200);
                eq("已记下，现在算水平", e.pose.levelNow());
                stand(s, e, q, 200);
                eq("正常，按你记的水平", says(e));
                eq("重新记水平", e.sources().get("姿态").action);
                near(5, e.truth.num(Sig.PITCH, e.pf.up()), 0.11);
                eq("hand", Json.obj(e.report().get("pose")).get("use"));
                e.feed(Sig.SPEED, 30, QnxParser.SRC, QnxParser.PRIO);
                eq("先停在平地、挂 P 挡再点", e.pose.levelNow());
                s.quit();
            });
            g.test("屏幕平躺、还没开过：记下水平，等分清车头再给数", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                Cockpit c = s.start();
                stand(s, c, new double[]{0.2, 0.1, 9.78}, 50);
                eq("记下了。再开一两公里，分清哪边是车头，坡度就出来", c.pose.levelNow());
                stand(s, c, new double[]{0.2, 0.1, 9.78}, 50);
                eq("记下水平了。再开一两公里，分清哪边是车头，就有数了", says(c));
                eq(null, c.live.get("pitch"));
                s.quit();
            });
            g.test("开着车传感器刚醒：头两秒分不清是坡还是油门，先不给数；停着马上就给", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                Cockpit c = s.start();
                Drive d = new Drive(3, 25, 0, 0);
                stand(s, c, d.read(0, 0, 0, 0, 0), 50);
                c.pose.levelNow();
                stand(s, c, d.read(0, 0, 0, 0, 0), 3);
                near(0, c.truth.num(Sig.PITCH, c.pf.up()), .2);
                // 平路上踩着油门醒过来：不减掉的话，会当成十几度的坡
                c.pose.rest();
                s.machine.advance(8000);
                yes(Double.isNaN(c.truth.num(Sig.PITCH, c.pf.up())), "歇着还有数");
                double v = 5;
                int said = 0;
                for (int i = 0; i < 60; i++) {
                    v += 2.2 * .066;
                    s.machine.advance(66);
                    c.feedText(Sig.GEAR, "D", QnxParser.SRC, QnxParser.PRIO);
                    c.feed(Sig.SPEED, v * 3.6, QnxParser.SRC, QnxParser.PRIO);
                    double[] q = d.read(0, 0, 2.2, 0, 0);
                    c.pose.gravity(q[0], q[1], q[2], "加速度传感器");
                    double p = c.truth.num(Sig.PITCH, c.pf.up());
                    if (i < 28) yes(Double.isNaN(p), "第 " + i + " 下就给了 " + p); else if (!Double.isNaN(p)) { said++; near(0, p, 1.6); }
                }
                yes(said > 20, "一直不给 " + said);
                c.pose.rest();
                s.machine.advance(8000);
                stand(s, c, d.read(0, 0, 0, 0, 0), 3);
                near(0, c.truth.num(Sig.PITCH, c.pf.up()), .2);
                s.quit();
            });
            g.test("急刹的时候坡度先不动，数也不断", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                Cockpit c = s.start();
                Drive d = new Drive(3, 25, 0, 0);
                stand(s, c, d.read(0, 0, 0, 0, 0), 50);
                c.pose.levelNow();
                double v = 25;
                for (int i = 0; i < 200; i++) {
                    boolean hard = i > 150;
                    if (hard) v = Math.max(0, v - 8 * .06);
                    s.machine.advance(60);
                    c.feedText(Sig.GEAR, "D", QnxParser.SRC, QnxParser.PRIO);
                    c.feed(Sig.SPEED, v * 3.6, QnxParser.SRC, QnxParser.PRIO);
                    double[] q = d.read(2, 0, hard ? -8 : 0, 0, 0);
                    c.pose.gravity(q[0], q[1], q[2], "加速度传感器");
                    // 过了 2.5 才不换数，之前已经减掉了；车头真的低了一点
                    if (i > 140) near(2, c.truth.num(Sig.PITCH, c.pf.up()), 1.4);
                }
                s.quit();
            });
        });
    }

    private static String says(Cockpit c) { Cockpit.Src s = c.sources().get("姿态"); return s == null ? "" : s.state; }

    /** 停着不动，挂 P 挡 */
    private static void stand(Sim s, Cockpit c, double[] q, int n) {
        for (int i = 0; i < n; i++) {
            s.machine.advance(66);
            if (i % 10 == 0) { c.feed(Sig.SPEED, 0, QnxParser.SRC, QnxParser.PRIO); c.feedText(Sig.GEAR, "P", QnxParser.SRC, QnxParser.PRIO); }
            c.pose.gravity(q[0], q[1], q[2], "加速度传感器");
        }
    }

    /** 坐标：车右 X、车头 Y、天 Z。屏幕朝车尾，上边向车头方向后仰 mount 度 */
    private static double[] sensor(double mount, double pitch, double roll) {
        double m = Math.toRadians(mount), p = Math.toRadians(pitch), r = Math.toRadians(roll);
        // 天空方向在车身坐标里：抬头时偏向车头，右倾时偏向车左
        double ux = -Math.sin(r), uy = Math.sin(p), uz = Math.cos(p) * Math.cos(r);
        if (pitch != 0) { ux = 0; uz = Math.cos(p); }
        // 面对屏幕的人看车头方向，屏幕的右就是车的右
        double x = ux, y = uy * Math.sin(m) + uz * Math.cos(m), z = -uy * Math.cos(m) + uz * Math.sin(m);
        return new double[]{x * 9.81, y * 9.81, z * 9.81};
    }
}
