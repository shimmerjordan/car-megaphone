package com.cockpitlab.sim;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.panel.PanelBox;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.cockpitlab.sim.T.*;

/** 中控面板的排法怎么存。网页那头的算法在 test/panel.test.js 里测。 */
final class PanelTests {
    private static final String GOOD = "{\"v\":1,\"style\":\"sand\",\"tone\":\"auto\",\"state\":\"road\",\"auto\":false,\"at\":\"city\",\"last\":\"my1\",\"scenes\":["
            + "{\"id\":\"city\",\"name\":\"上班\",\"art\":\"city\",\"when\":\"\",\"items\":[{\"k\":\"nav\",\"x\":0,\"y\":0,\"w\":9,\"h\":5,\"p\":{}},{\"k\":\"cam\",\"x\":9,\"y\":0,\"w\":4,\"h\":4,\"p\":{\"see\":\"four\"}}]},"
            + "{\"id\":\"my1\",\"name\":\"周末\",\"art\":\"trail\",\"when\":\"trail\",\"items\":[{\"k\":\"apps\",\"x\":0,\"y\":0,\"w\":4,\"h\":2,\"p\":{\"ids\":[\"a.b.c\",\"d.e.f\"]}},{\"k\":\"photo\",\"x\":4,\"y\":0,\"w\":5,\"h\":4,\"p\":{\"every\":60}}]}]}";

    private static Map<String, Object> set(Object v) { return Json.map("act", "panel", "do", "set", "v", v); }
    private static Object kept(PanelBox b) throws Exception { return Json.obj(b.act(Json.map("do", "get"))).get("v"); }

    static void add() {
        SUITES.put("中控面板", g -> {
            g.test("存了再开，一个字不差", () -> {
                File dir = new File(tmp(), "还没有的文件夹");
                PanelBox b = new PanelBox(dir);
                eq(null, kept(b));
                eq(true, Json.obj(b.act(set(Json.parse(GOOD)))).get("ok"));
                eq(GOOD, Json.write(kept(b)));
                eq(GOOD, Json.write(kept(new PanelBox(dir))));
            });
            g.test("不认识的字段、坏的页和模块去掉，位置收进格子里", () -> {
                Map<String, Object> v = PanelBox.clean(Json.parse("{\"style\":\"<b>\",\"tone\":5,\"more\":1,\"scenes\":[null,7,{\"id\":\"A B\"},{\"id\":\"a\",\"name\":\" 一二三\\n四五六七八九 \",\"art\":[],\"js\":\"x\",\"items\":["
                        + "{\"k\":\"nav\",\"x\":15,\"y\":-3,\"w\":99,\"h\":0},{\"k\":\"nav\",\"x\":\"1\",\"y\":0,\"w\":4,\"h\":2},{\"k\":\"../x\",\"x\":0,\"y\":0,\"w\":1,\"h\":1},{\"k\":\"song\",\"x\":12.4,\"y\":7.6,\"w\":3,\"h\":2,\"p\":{\"a b\":1,\"deep\":{\"x\":1},\"see\":\"rear\\u0000\"}}]},{\"id\":\"a\"}]}"));
                eq("{\"v\":1,\"style\":\"\",\"tone\":\"\",\"state\":\"\",\"auto\":true,\"at\":\"\",\"last\":\"\",\"scenes\":[{\"id\":\"a\",\"name\":\"一二三 四五六七\",\"art\":\"\",\"when\":\"\",\"items\":["
                        + "{\"k\":\"nav\",\"x\":0,\"y\":0,\"w\":16,\"h\":1,\"p\":{}},{\"k\":\"song\",\"x\":12,\"y\":6,\"w\":3,\"h\":2,\"p\":{\"see\":\"rear\"}}]}]}", Json.write(v));
            });
            g.test("页、模块、应用都有上限", () -> {
                List<Object> scenes = new ArrayList<>(), items = new ArrayList<>(), ids = new ArrayList<>();
                for (int i = 0; i < 60; i++) ids.add("com.example.app" + i);
                for (int i = 0; i < 40; i++) items.add(Json.map("k", "apps", "x", 0, "y", 0, "w", 2, "h", 1, "p", Json.map("ids", ids)));
                for (int i = 0; i < 30; i++) scenes.add(Json.map("id", "s" + i, "name", "页", "items", items));
                List<Object> got = Json.arr(PanelBox.clean(Json.map("scenes", scenes)).get("scenes"));
                eq(PanelBox.PAGES, got.size());
                List<Object> l = Json.arr(Json.obj(got.get(0)).get("items"));
                eq(PanelBox.ITEMS, l.size());
                eq(24, Json.arr(Json.obj(Json.obj(l.get(0)).get("p")).get("ids")).size());
                // 再大就不收，原来存的还在
                PanelBox b = new PanelBox(tmp());
                b.act(set(Json.parse(GOOD)));
                eq(413, fails(HttpServer.Halt.class, () -> b.act(set(Json.map("scenes", scenes)))).code);
                eq(GOOD, Json.write(kept(b)));
            });
            g.test("格式不对的不收，原来存的还在", () -> {
                PanelBox b = new PanelBox(tmp());
                b.act(set(Json.parse(GOOD)));
                for (Object v : new Object[]{null, "x", 3, Json.map(), Json.map("scenes", "x"), Json.map("scenes", new ArrayList<>())}) eq(400, fails(HttpServer.Halt.class, () -> b.act(set(v))).code);
                eq(400, fails(HttpServer.Halt.class, () -> b.act(Json.map("do", "drop"))).code);
                eq(GOOD, Json.write(kept(b)));
            });
            g.test("文件坏了当没存过，还能再存", () -> {
                File dir = tmp();
                PanelBox b = new PanelBox(dir);
                for (String s : new String[]{"", "{\"v\":1,\"scen", "[]", "{}", "x".repeat(PanelBox.BYTES + 1)}) {
                    Files.write(new File(dir, "panel.json").toPath(), s.getBytes(StandardCharsets.UTF_8));
                    eq(null, kept(b));
                }
                b.act(set(Json.parse(GOOD)));
                eq(GOOD, Json.write(kept(b)));
            });
            g.test("几页、几块、几格，和网页里写的一样", () -> {
                String js = Files.readString(new File("web/js/panel/grid.js").toPath());
                yes(js.contains("COLS = " + PanelBox.COLS + ", ROWS = " + PanelBox.ROWS), "格子数不一样");
                yes(js.contains("MOST: " + PanelBox.ITEMS + ", SCENES: " + PanelBox.PAGES), "上限不一样");
            });
        });
    }

    /** 只跑这一组 */
    public static void main(String[] a) {
        add();
        Group g = new Group("中控面板").run();
        for (String s : g.bad) System.out.println("  ✗ " + s);
        System.out.println(g.ok.size() + " 通过，" + g.bad.size() + " 失败");
        System.exit(g.bad.isEmpty() && !g.ok.isEmpty() ? 0 : 1);
    }
}
