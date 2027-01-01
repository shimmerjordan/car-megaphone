package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.Bench;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.cockpitlab.sim.T.*;

/** 测画面快慢：停着车，把主题挨个放一遍，记下帧数。 */
final class BenchTests {
    private static List<Object> two() { return new ArrayList<>(List.of(Json.map("id", "titan", "name", "出击"), Json.map("id", "cat", "name", "萌猫"))); }

    private static Map<String, Object> said(String theme, double fps, double low) { return Json.map("theme", theme, "fps", fps, "low", low, "ms", 2, "draws", 30, "gl", 1, "paint", 9); }

    private static String on(Cockpit c) { return Json.str(c.web(), "bench", "") + "/" + Json.str(c.web(), "demo", "") + "/" + Json.str(c.web(), "theme", ""); }

    static void add() {
        SUITES.put("测画面快慢", g -> {
            g.test("一个主题：还没换过来的不算，刚换上的三秒不算，够三份就换下一个", () -> {
                Bench b = new Bench();
                eq(null, b.facts());
                b.start(two(), 1800000000000L);
                eq("titan", b.now());
                long up = 1000;
                yes(!b.step(up), "不该这样");
                b.stat("cluster", said("cat", 10, 10), up += 500);
                b.stat("cluster", said("titan", 20, 5), up += 500);
                b.stat("cluster", said("titan", 20, 5), up += 2000);
                for (int i = 0; i < 2; i++) { b.stat("cluster", said("titan", 55, 54 - i), up += 2000); yes(!b.step(up), "还不够三份"); }
                b.stat("hud", Json.map("fps", 50, "low", 49), up);
                b.stat("cluster", said("titan", 52, 53), up += 2000);
                yes(b.step(up), "三份够了没有换");
                eq("cat", b.now());
                // 一直没有报数：二十秒后算了
                yes(!b.step(up += 1000), "不该这样");
                yes(!b.step(up += 19000), "不该这样");
                yes(b.step(up += 1000), "没有报数也要往下走");
                eq("", b.now());
                yes(!b.step(up += 1000), "不该这样");
                Map<String, Object> f = b.facts(), r = Json.obj(Json.arr(f.get("rows")).get(0));
                eq(54, Json.num(r, "fps", 0));
                eq(53, Json.num(r, "low", 0));
                eq(50, Json.num(Json.obj(f.get("hud")), "fps", 0));
                eq(false, f.get("on"));
                eq("测了 2 个主题。出击 54 帧 2.0 毫秒，萌猫 没有报数", b.say());
            });
            g.test("点开始：仪表要先投着，行驶中不行；测的时候不动人选的主题，测完回到实车数据", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                Cockpit c = s.start();
                PageApi p = new PageApi(c);
                yes(p.call("{\"act\":\"bench\",\"on\":true}").contains("先把仪表投上"), "没投着也开始了");
                c.onUi(() -> { c.foregroundOnly(false); c.project("cluster", c.target("cluster").id, true); c.confirm("cluster"); return null; });
                yes(p.call("{\"act\":\"bench\",\"on\":true}").contains("还不知道车停好没有"), "不知道停没停也开始了");
                c.feed(Sig.SPEED, 30, QnxParser.SRC, QnxParser.PRIO);
                yes(p.call("{\"act\":\"bench\",\"on\":true}").contains("停好车再测"), "开着车也开始了");
                s.machine.advance(5000);
                c.feed(Sig.SPEED, 0, QnxParser.SRC, QnxParser.PRIO);
                c.feedText(Sig.GEAR, "P", QnxParser.SRC, QnxParser.PRIO);
                eq("//offroad", on(c));
                yes(!p.call("{\"act\":\"bench\",\"on\":true}").contains("error"), "不该这样");
                eq("titan/drive/offroad", on(c));
                long all = Json.arr(c.benchFacts().get("rows")).size();
                eq(0, all);
                for (int i = 0; i < 400 && !Json.str(c.web(), "bench", "").isEmpty(); i++) {
                    c.feed(Sig.SPEED, 0, QnxParser.SRC, QnxParser.PRIO);
                    c.stat("cluster", said(Json.str(c.web(), "bench", ""), 55, 55));
                    s.machine.advance(1000);
                    Thread.sleep(30);
                }
                await("测完了", 3000, () -> on(c).equals("//offroad"));
                eq(c.benchFacts().get("of"), c.benchFacts().get("done"));
                yes(c.box.after(0, 2000).stream().anyMatch(l -> l.tag.equals("流畅") && l.msg.startsWith("测了 ") && l.msg.contains("越野 55 帧")), "日志里没有");
                yes(Json.arr(Json.obj(c.onUi(c::report).get("bench")).get("rows")).size() > 10, "报告里没有");
                // 测到一半：人点停下，或者车动了，都马上停
                yes(!p.call("{\"act\":\"bench\",\"on\":true}").contains("error"), "不该这样");
                yes(!p.call("{\"act\":\"bench\",\"on\":false}").contains("error"), "不该这样");
                eq("//offroad", on(c));
                yes(!p.call("{\"act\":\"bench\",\"on\":true}").contains("error"), "不该这样");
                eq("titan/drive/offroad", on(c));
                c.feed(Sig.SPEED, 6, QnxParser.SRC, QnxParser.PRIO);
                await("车动了就停", 3000, () -> on(c).equals("//offroad"));
                // 仪表收回了也停
                s.machine.advance(5000);
                c.feed(Sig.SPEED, 0, QnxParser.SRC, QnxParser.PRIO);
                yes(!p.call("{\"act\":\"bench\",\"on\":true}").contains("error"), "不该这样");
                c.onUi(() -> { c.stopByHand("cluster", "测试"); return null; });
                await("仪表收回就停", 30000, () -> { s.machine.advance(1000); return on(c).equals("//offroad"); });
                s.quit();
            });
        });
    }
}
