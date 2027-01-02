package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cam.CamWire;
import com.cockpitlab.core.cam.Cams;
import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.core.cam.TurnCam;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.sig.Sig;

import java.util.Map;

import static com.cockpitlab.sim.T.*;

/** 摄像头的小窗：打转向弹出那一侧、悬浮窗，该开哪些、开在哪。这里没有仪表系统，也就没有画面；要画面的都在 AroundLive。 */
final class CamTests {
    private static Map<String, Object> page(PageApi p, Object... kv) { return Json.parseObj(p.call(Json.write(Json.map(kv)))); }

    /** 环视打开了、位置也看过了、以前顺利开成过的一台车 */
    private static PageApi ready(Sim s) {
        s.app().prefs.set("cams", Json.map("ring", true), "ringSure", true, "ringGood", 3);
        return new PageApi(s.app());
    }

    private static Map<String, Eyes.Pane> panes(Sim s) { return s.platform().eyes.panes(); }

    private static void turn(Sim s, int v) { s.set(Sig.TURN, (double) v); s.feedOnce(); }

    private static Map<String, Object> cams(PageApi p) { return Json.obj(page(p, "act", "state").get("cams")); }

    static void add() {
        T.SUITES.put("摄像头", g -> {
            g.test("转向：该看哪边、灭灯后留多久、双闪不看", () -> {
                TurnCam t = new TurnCam();
                eq(0, t.at(1000, 0));
                t.feed(2, 1000);
                eq(0, t.at(1030, 0));
                eq(2, t.at(1040, 0));
                eq(2, t.at(60000, 0));
                t.feed(0, 60000);
                eq(2, t.at(61000, 2000));
                eq(0, t.at(62001, 2000));
                eq(0, t.at(62002, 9000));
                t.feed(1, 70000);
                eq(1, t.at(70200, 0));
                t.feed(3, 70300);
                eq(0, t.at(70301, 5000));
                t.feed(0, 71000);
                eq(0, t.at(71001, 5000));
            });

            g.test("转向：刚按下双闪时先报上来的一边不算", () -> {
                TurnCam t = new TurnCam();
                t.feed(2, 1000);
                eq(0, t.at(1020, 0));
                t.feed(3, 1023);
                eq(0, t.at(1300, 0));
            });

            g.test("转向：点掉以后这一次不再弹，下一次照常，换边也照常", () -> {
                TurnCam t = new TurnCam();
                t.feed(2, 1000);
                eq(2, t.at(2000, 0));
                t.dismiss();
                eq(0, t.at(2100, 0));
                t.feed(0, 3000);
                eq(0, t.at(3100, 5000));
                t.feed(1, 3200);
                eq(1, t.at(3400, 5000));
                t.dismiss();
                t.feed(0, 4000);
                eq(0, t.at(9500, 5000));
                t.feed(1, 10000);
                eq(1, t.at(10200, 0));
            });

            g.test("画面摆放：转、翻、放大时四个角取原图哪里", () -> {
                float[] a = Eyes.Look.PLAIN.corners();
                same(new double[]{0, 0, 1, 0, 0, 1, 1, 1}, a);
                // 顺时针转 90 度：画面左上角是原图左下角
                same(new double[]{0, 1, 0, 0, 1, 1, 1, 0}, new Eyes.Look(90, false, 1, 0, 0).corners());
                same(new double[]{1, 1, 0, 1, 1, 0, 0, 0}, new Eyes.Look(180, false, 1, 0, 0).corners());
                same(new double[]{1, 0, 1, 1, 0, 0, 0, 1}, new Eyes.Look(270, false, 1, 0, 0).corners());
                same(new double[]{1, 0, 0, 0, 1, 1, 0, 1}, new Eyes.Look(0, true, 1, 0, 0).corners());
                // 放大两倍、挪到最右边：取原图右半边、上下居中
                same(new double[]{.5, .25, 1, .25, .5, .75, 1, .75}, new Eyes.Look(0, false, 2, 1, 0).corners());
                eq(270, new Eyes.Look(-90, false, 9, 3, 0).turn);
                eq(4, new Eyes.Look(0, false, 9, 0, 0).zoom);
                eq(1, new Eyes.Look(0, false, Float.NaN, 0, 0).zoom);
            });

            g.test("还没打开环视：一路也不列，要看、要弹都说先打开，屏上那一块也说", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                PageApi p = new PageApi(c);
                eq(0, Json.arr(cams(p).get("list")).size());
                eq(null, cams(p).get("trouble"));
                String off = "先在“影像”里打开“环视摄像头”";
                eq(off, cams(p).get("hold"));
                for (Object[] x : new Object[][]{{"act", "camSet", "set", Json.map("turn", true)}, {"act", "camSet", "set", Json.map("floatWhat", "left")}, {"act", "camTry", "side", "left"}, {"act", "camSure"}})
                    eq(off, page(p, x).get("error"));
                yes(page(p, "act", "camSeat", "id", "q4", "seat", "left").get("error") != null, "没打开也认了");
                c.onUi(() -> { c.cams.spot("slot:cluster/a", 2, "front", "", 400, 300); return null; });
                await("那一块说了", 2000, () -> off.equals(s.platform().eyes.said.get("slot:cluster/a")));
                // 小仪表不用摄像头，照样能开
                eq(null, page(p, "act", "camSet", "set", Json.map("float", true)).get("error"));
                await("只有它", 2000, () -> panes(s).keySet().equals(java.util.Set.of("float")));
                s.quit();
            });

            g.test("打左转弹左边、打右转弹右边，关灯就收，默认在中控", () -> {
                Sim s = UiTests.sim();
                PageApi p = ready(s);
                turn(s, 2);
                Thread.sleep(400);
                eq(0, panes(s).size());
                eq(null, page(p, "act", "camSet", "set", Json.map("turn", true)).get("error"));
                await("左边弹出来", 2000, () -> panes(s).containsKey("center"));
                Eyes.Pane l = panes(s).get("center");
                eq("q7", l.cam);
                eq("左", l.title);
                yes(l.x < 200, "左转应该在左边：" + l.x);
                turn(s, 1);
                await("换到右边", 2000, () -> panes(s).containsKey("center") && panes(s).get("center").cam.equals("q5"));
                Eyes.Pane r = panes(s).get("center");
                yes(r.x + r.w > 2500 && r.x + r.w <= 2736, "右转应该在右边：" + r.x);
                turn(s, 3);
                await("双闪收掉", 2000, () -> panes(s).isEmpty());
                // 中控正开着“影像”页，这一侧已经有差不多大的一块：不再弹一个盖上去。另一侧、只有一小块的，照弹
                Cockpit k = s.app();
                k.onUi(() -> { k.cams.spot("eye-left", 0, "left", "", 900, 450); k.cams.spot("eye-right", 0, "right", "", 300, 200); return null; });
                turn(s, 2);
                Thread.sleep(400);
                yes(!panes(s).containsKey("center"), "又弹了一个盖住");
                turn(s, 1);
                await("小的照弹", 2000, () -> panes(s).containsKey("center"));
                turn(s, 0);
                await("收掉", 2000, () -> !panes(s).containsKey("center"));
                page(p, "act", "camTry", "side", "left");
                await("点了试一下照弹", 2000, () -> panes(s).containsKey("center"));
                page(p, "act", "camTry", "side", "");
                k.onUi(() -> { k.cams.unspot("eye-left"); k.cams.unspot("eye-right"); return null; });
                await("都收掉", 2000, () -> panes(s).isEmpty());
                turn(s, 1);
                await("再弹", 2000, () -> !panes(s).isEmpty());
                turn(s, 0);
                await("关灯收掉", 2000, () -> panes(s).isEmpty());
                s.quit();
            });

            g.test("离开应用也弹；倒车和原厂环视开着时不盖中控", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                PageApi p = ready(s);
                page(p, "act", "camSet", "set", Json.map("turn", true, "float", true));
                c.onUi(() -> { c.onBackground(); return null; });
                yes(c.cams.busy(), "后台服务会退掉");
                turn(s, 2);
                await("在后台也弹", 2000, () -> panes(s).containsKey("center"));
                yes(panes(s).containsKey("float"), "悬浮窗没开");
                s.set(Sig.GEAR, "R");
                s.feedOnce();
                await("挂倒挡都收掉，悬浮窗也不留", 2000, () -> panes(s).isEmpty());
                s.set(Sig.GEAR, "D");
                s.feedOnce();
                await("出了倒挡再弹", 2000, () -> !panes(s).isEmpty());
                c.live.alive(c.pf.up());
                c.live.put("avmOn", 1, c.pf.up());
                await("原厂环视开着收掉", 2000, () -> panes(s).isEmpty());
                s.quit();
            });

            g.test("原厂的全景只说了开、没说关：车跑起来了、日志断了、过了五分钟，就不再信它，小窗照样弹", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                PageApi p = ready(s);
                page(p, "act", "camSet", "set", Json.map("turn", true));
                s.set(Sig.GEAR, "D");
                s.set(Sig.SPEED, 8.0);
                turn(s, 2);
                for (int how = 0; how < 3; how++) {
                    await("弹出来", 2000, () -> panes(s).containsKey("center"));
                    c.live.alive(c.pf.up());
                    c.live.put("avmOn", 1, c.pf.up());
                    await("让开", 2000, () -> panes(s).isEmpty());
                    if (how == 0) s.set(Sig.SPEED, 60.0);
                    for (int i = 0; i < (how == 2 ? 302 : 12); i++) {
                        // 五分钟以内一直信
                        if (how == 2 && i == 280) { Thread.sleep(300); eq(0, panes(s).size()); }
                        s.machine.advance(1000);
                        s.feedOnce();
                        if (how != 1) c.live.alive(c.pf.up());
                        Thread.sleep(how == 2 ? 5 : 30);
                    }
                    await("又弹出来", 2000, () -> panes(s).containsKey("center"));
                    s.set(Sig.SPEED, 8.0);
                    s.feedOnce();
                }
                s.quit();
            });

            g.test("日志断了：转向灯没人报了，小窗自己收；退出以后不再开", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                PageApi p = ready(s);
                page(p, "act", "camSet", "set", Json.map("turn", true));
                turn(s, 2);
                await("弹出来", 2000, () -> panes(s).containsKey("center"));
                await("没人报了就收", 7000, () -> panes(s).isEmpty());
                turn(s, 1);
                await("再打再弹", 2000, () -> panes(s).containsKey("center"));
                c.onUi(() -> { c.cams.stop(); c.cams.refresh(); return null; });
                yes(panes(s).isEmpty(), "退出以后又开了");
                s.quit();
            });

            g.test("弹到仪表：只用确认过的屏，躲开原厂的灯", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                PageApi p = ready(s);
                yes(String.valueOf(page(p, "act", "camSet", "set", Json.map("turnAt", "cluster", "turn", true)).get("error")).contains("仪表"), "没确认过的屏也弹了");
                page(p, "act", "camSet", "set", Json.map("turnAt", "cluster"));
                yes(page(p, "act", "camSet", "set", Json.map("turn", true)).get("error") != null, "没拦住");
                c.onUi(() -> { c.project("cluster", c.target("cluster").id, true); c.confirm("cluster"); c.stopOut("cluster", "测试"); return null; });
                eq(null, page(p, "act", "camSet", "set", Json.map("turn", true)).get("error"));
                for (int side : new int[]{2, 1}) for (int z = 0; z < 3; z++) {
                    page(p, "act", "camSet", "set", Json.map("turnSize", z));
                    turn(s, side);
                    int want = side;
                    await("弹到仪表", 2000, () -> panes(s).containsKey("cluster") && panes(s).get("cluster").cam.equals(want == 2 ? "q7" : "q5"));
                    Eyes.Pane q = panes(s).get("cluster");
                    yes(!panes(s).containsKey("center"), "只选了仪表，中控也弹了");
                    eq(c.target("cluster").id, q.display);
                    // 那一页要知道压在哪里，好把车速补在上沿
                    eq(q.x + "," + q.y + "," + q.w + "," + q.h, c.live.get("turnWin"));
                    // 中间那一块（自带模板的画面都在那里）不伸进去，选了“大”也只伸一点；也不跑到玻璃看不见的地方
                    int in = side == 2 ? q.x + q.w - 612 : 1302 - q.x;
                    yes(z < 2 ? in <= 0 : in > 0 && in < 80, z + " 号伸进中间 " + in);
                    yes(q.x >= 143 && q.x + q.w <= 1760 && q.w >= 370, "出了玻璃 " + q.x + "，" + q.w);
                    // 原厂一直在最上面的灯：READY、P、挡位那一排、左下的 EV。右边那几盏小的会压在画面上，照样看得见
                    for (int[] k : new int[][]{{449, 148}, {597, 105}, {957, 97}, {1348, 149}, {234, 568}})
                        yes(k[0] < q.x || k[0] > q.x + q.w || k[1] < q.y || k[1] > q.y + q.h, "挡住了 " + k[0] + "," + k[1] + "：" + q.x + "," + q.y + " " + q.w + "×" + q.h);
                }
                // 仪表的画面里放着摄像头：选了“大”也不盖它
                turn(s, 0);
                await("收掉", 2000, () -> panes(s).isEmpty());
                eq("", c.live.get("turnWin"));
                c.onUi(() -> { c.cams.spot("slot:cluster/a", c.target("cluster").id, "left", "", 340, 226); return null; });
                for (int side : new int[]{2, 1}) {
                    turn(s, side);
                    await("弹到仪表", 2000, () -> panes(s).containsKey("cluster") && panes(s).get("cluster").cam.equals(side == 2 ? "q7" : "q5"));
                    Eyes.Pane q = panes(s).get("cluster");
                    yes(side == 2 ? q.x + q.w <= 612 : q.x >= 1302, "盖住了中间的摄像头 " + q.x + "，" + q.w);
                }
                s.quit();
            });

            g.test("试一下：没打转向也能看，八秒自己收；点掉就不再弹", () -> {
                Sim s = UiTests.sim();
                PageApi p = ready(s);
                page(p, "act", "camTry", "side", "right");
                await("试出来", 2000, () -> panes(s).containsKey("center"));
                s.machine.advance(9000);
                await("自己收", 2000, () -> panes(s).isEmpty());
                page(p, "act", "camSet", "set", Json.map("turn", true));
                turn(s, 1);
                await("弹出来", 2000, () -> !panes(s).isEmpty());
                s.platform().eyes.closed("center");
                await("点掉", 2000, () -> panes(s).isEmpty());
                Thread.sleep(400);
                eq(0, panes(s).size());
                turn(s, 0);
                Thread.sleep(300);
                turn(s, 1);
                await("下一次照常", 2000, () -> !panes(s).isEmpty());
                s.quit();
            });

            g.test("悬浮窗：离开应用还在，拖到哪记到哪，重启还在，点掉就关", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                PageApi p = ready(s);
                eq(null, page(p, "act", "camSet", "set", Json.map("float", true)).get("error"));
                await("开出来", 2000, () -> panes(s).containsKey("float"));
                eq("gauge", panes(s).get("float").what);
                c.onUi(() -> { c.onBackground(); return null; });
                Thread.sleep(300);
                yes(panes(s).containsKey("float"), "离开应用就没了");
                // 小仪表上有转速，只有总线上有；换成摄像头就不用了
                for (int i = 0; i < 24; i++) { s.machine.advance(1500); Thread.sleep(60); }
                yes(c.needed(Needs.RPM) && !c.needed(Needs.PEDAL), "小仪表没要转速");
                s.platform().eyes.moved("float", 100, 200);
                await("记下位置", 2000, () -> Json.num(Json.obj(cams(p).get("set")), "floatX", 1) < .1);
                eq(100, panes(s).get("float").x);
                page(p, "act", "camSet", "set", Json.map("floatWhat", "rear"));
                await("换成后视", 2000, () -> panes(s).get("float").cam.equals("q4"));
                for (int i = 0; i < 44; i++) { s.machine.advance(1500); Thread.sleep(60); }
                yes(!c.needed(Needs.RPM), "看摄像头还要转速");
                s.quit();
                s.start();
                await("重启还在", 3000, () -> panes(s).containsKey("float"));
                near(100, panes(s).get("float").x, 4);
                s.platform().eyes.closed("float");
                PageApi q = new PageApi(s.app());
                await("关掉", 2000, () -> !Json.bool(Json.obj(cams(q).get("set")), "float", true));
                eq(0, panes(s).size());
                yes(!s.app().cams.busy(), "关了还占着后台");
                s.quit();
            });

            g.test("没有悬浮窗权限：说清楚，不开；小窗开不出来也不影响别的", () -> {
                Sim s = UiTests.sim();
                PageApi p = ready(s);
                s.machine.windowAllowed = false;
                yes(String.valueOf(page(p, "act", "camSet", "set", Json.map("float", true)).get("error")).contains("上层"), "没说缺什么");
                yes(!Json.bool(Json.obj(cams(p).get("set")), "float", true), "没有权限也记成开了");
                s.machine.windowAllowed = true;
                s.machine.failPane = true;
                page(p, "act", "camSet", "set", Json.map("float", true));
                await("记下原因", 2000, () -> !Json.obj(cams(p).get("bad")).isEmpty());
                s.machine.failPane = false;
                page(p, "act", "camSet", "set", Json.map("floatSize", 2));
                await("改了设置再试就好了", 2000, () -> panes(s).containsKey("float"));
                s.quit();
            });

            g.test("小窗没开出来：不改设置，隔一阵也自己再试，网页画面里的一块也一样", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                PageApi p = ready(s);
                s.machine.failPane = true;
                page(p, "act", "camSet", "set", Json.map("float", true));
                c.onUi(() -> { c.cams.spot("slot:cluster/a", 2, "front", "", 400, 300); return null; });
                await("记下原因", 2000, () -> Json.obj(cams(p).get("bad")).size() == 2);
                s.machine.advance(3000);
                Thread.sleep(1500);
                eq(2, Json.obj(cams(p).get("bad")).size());
                s.machine.failPane = false;
                // 第二次隔得久一倍
                s.machine.advance(2000);
                Thread.sleep(1500);
                eq(0, panes(s).size());
                s.machine.advance(3000);
                await("自己开出来", 3000, () -> panes(s).containsKey("float") && panes(s).containsKey("slot:cluster/a"));
                eq("{}", String.valueOf(cams(p).get("bad")));
                s.quit();
            });

            g.test("收得慢的手机：丢旧的、从完整的一张接着来，不越积越多", () -> {
                var line = new CamsLine();
                byte[] b = new byte[1000];
                line.put('C', b);
                line.put('P', b);
                eq(1, line.asked());
                line.put('K', b);
                for (int i = 0; i < 200; i++) line.put('P', b);
                StringBuilder k = new StringBuilder();
                for (CamWire.Frame f; (f = line.take()) != null; ) k.append(f.kind);
                yes(k.length() < 60, "积了 " + k.length() + " 段");
                yes(k.toString().matches("(CK?P*)?"), k.toString());
                line.put('P', b);
                eq(null, line.take());
                line.put('K', b);
                line.put('P', b);
                eq('K', line.take().kind);
                eq('P', line.take().kind);
            });

            g.test("设置只收认识的；开机要不要起来看小窗开没开", () -> {
                Sim s = UiTests.sim();
                PageApi p = ready(s);
                page(p, "act", "camSet", "set", Json.map("turnAt", "nowhere", "turnSize", "big", "hack", 1, "turnPos", "mid"));
                Map<String, Object> m = Json.obj(cams(p).get("set"));
                eq("center", m.get("turnAt"));
                eq(1, m.get("turnSize"));
                eq("mid", m.get("turnPos"));
                yes(!m.containsKey("hack"), "收了不认识的");
                yes(!Cams.wanted(s.app().prefs), "没开小窗也要开机启动");
                page(p, "act", "camSet", "set", Json.map("turn", true));
                yes(Cams.wanted(s.app().prefs), "开了转向小窗，开机却不起来");
                // 左边那一路不认了，转向小窗跟着关
                page(p, "act", "camSeat", "id", "q7", "seat", "");
                eq(false, Json.obj(cams(p).get("set")).get("turn"));
                page(p, "act", "camLook", "id", "q5", "look", Json.map("turn", 90, "zoom", 1.5));
                page(p, "act", "camLook", "id", "q5", "look", Json.map("flip", true));
                Map<String, Object> k = Json.obj(Json.obj(Json.arr(cams(p).get("list")).get(1)).get("look"));
                eq(90, k.get("turn"));
                eq(1.5, k.get("zoom"));
                eq(true, k.get("flip"));
                s.quit();
            });
        });
    }

    private static void same(double[] want, float[] got) { for (int i = 0; i < 8; i++) near(want[i], got[i], 1e-5); }

    /** 核心里那条等着送的队 */
    private static final class CamsLine {
        private final Object line;
        private final java.lang.reflect.Method put, take;
        private int asked;

        CamsLine() throws Exception {
            Class<?> k = Class.forName("com.cockpitlab.core.cam.Cams$Line");
            var make = k.getDeclaredConstructor(Object.class);
            make.setAccessible(true);
            line = make.newInstance(new Object());
            put = k.getDeclaredMethod("frame", char.class, byte[].class, long.class);
            take = k.getDeclaredMethod("poll");
            put.setAccessible(true);
            take.setAccessible(true);
            var from = k.getDeclaredField("from");
            from.setAccessible(true);
            from.set(line, new Eyes.Watch() {
                @Override public void fresh() { asked++; }
                @Override public void close() { }
            });
        }

        void put(char kind, byte[] b) throws Exception { put.invoke(line, kind, b, 0L); }
        CamWire.Frame take() throws Exception { return (CamWire.Frame) take.invoke(line); }
        int asked() { return asked; }
    }
}
