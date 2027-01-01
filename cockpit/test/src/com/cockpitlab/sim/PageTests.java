package com.cockpitlab.sim;

import static com.cockpitlab.sim.LiveTests.ask;
import static com.cockpitlab.sim.T.*;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.Garage;
import com.cockpitlab.core.net.PageApi;

import javax.imageio.ImageIO;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 座舱里仪表、HUD、影像、设置那四页要的答复。
 * 网页测试（car/test/deck.js）不开仿真器，拿 test/sample.json 里存下的一份当车机。这里问一遍真的应用，看那一份还像不像：
 * 少了一项、多了一项、类型变了都不过。接口是有意改的，就重写一份：SAMPLE=write python cockpit/tools/build.py test 中控页面
 */
final class PageTests {
    private static final File SAMPLE = new File("test/sample.json");
    /** 里面有哪几项不一定的：每个数一项，有毛病的那几块屏一项 */
    private static final String LOOSE = "live\\.v|.*\\.cams\\.bad";

    private PageTests() { }

    static void add() {
        SUITES.put("中控页面", g -> {
            FakeQnx q = new FakeQnx(0, false);
            Sim s = new Sim(tmp(), UiTests.SCREENS);
            s.qnx(q);
            s.bus(new FakeBus());
            s.keys(new FakeKeys());
            WebSim w = new WebSim(s, q, new File("web"), null);
            s.onStart = c -> { c.foregroundOnly(false); c.bus.notes.set("busGood", 3, "busGoodAsk", 3); c.prefs.set("keysGood", 1); c.qnxLink(true); };
            Cockpit c = s.start();
            String at = "http://127.0.0.1:" + w.start(0);
            File down = c.pf.shared();

            g.test("网页测试里存的那一份答复，和应用真的给的一个样", () -> {
                put(down);
                post(at + "/sim/do", "{\"do\":\"scene\",\"id\":\"park\"}");
                T.await("停好了", 15000, () -> Boolean.TRUE.equals(c.truth.parked(c.pf.up())));
                // 有一份自己拼的、一个轮着放的、一个导入的车模，文件也搬过一次
                call(at, "{\"act\":\"layoutSave\",\"screen\":\"cluster\",\"name\":\"周末用的\",\"layout\":{\"name\":\"\",\"base\":\"\",\"bg\":\"black\",\"skin\":\"clean\",\"c\":\"\",\"items\":[{\"k\":\"speed\",\"x\":700,\"y\":200,\"w\":520,\"h\":300,\"a\":100,\"f\":0}]}}");
                call(at, Json.write(Json.map("act", "takeMedia", "path", new File(down, "海边.jpg").getPath())));
                call(at, Json.write(Json.map("act", "takeCar", "path", new File(down, "朋友的车.car").getPath())));
                call(at, "{\"act\":\"files\",\"do\":\"copy\",\"root\":\"shared\",\"paths\":[\"海边.jpg\"],\"toRoot\":\"inbox\",\"toPath\":\"\"}");
                call(at, "{\"act\":\"camSet\",\"set\":{\"ring\":true}}");
                T.await("摄像头开了，文件搬完了，各处的数都来了", 40000, () -> {
                    Map<String, Object> m = call(at, "{\"act\":\"state\"}");
                    Map<String, Object> ring = Json.obj(Json.obj(m.get("cams")).get("ring"));
                    return Boolean.TRUE.equals(ring.get("on")) && Json.obj(m.get("job")).get("over") == Boolean.TRUE && c.live.get("coolant") != null && c.live.get("wFL") != null && c.live.get("odo") != null;
                });
                Map<String, Object> real = new LinkedHashMap<>();
                for (String act : new String[]{"state", "looks", "cars", "carFiles"}) real.put(act, call(at, "{\"act\":\"" + act + "\"}"));
                real.put("pickable", call(at, "{\"act\":\"pickable\",\"video\":true}"));
                real.put("files", call(at, "{\"act\":\"files\",\"do\":\"list\",\"root\":\"shared\",\"path\":\"\"}"));
                real.put("count", call(at, "{\"act\":\"files\",\"do\":\"count\",\"root\":\"shared\",\"paths\":[\"海边.jpg\",\"音乐\"]}"));
                for (String act : new String[]{"list", "values", "find"}) real.put("spec-" + act, call(at, "{\"act\":\"spec\",\"do\":\"" + act + "\"}"));
                real.put("camSure", call(at, "{\"act\":\"camSure\"}"));
                real.put("live", Json.parseObj(c.live.diff(0, c.pf.up(), 0)));
                Object clean = clean(real, s.machine.dir.getPath());
                if ("write".equals(System.getenv("SAMPLE"))) {
                    Files.writeString(SAMPLE.toPath(), lines(Json.obj(clean)));
                    System.out.println("  重写了 " + SAMPLE);
                }
                List<String> bad = new ArrayList<>();
                like("", Json.parse(Files.readString(SAMPLE.toPath())), clean, bad);
                yes(bad.isEmpty(), "不一样了：" + bad + "。是有意改的，就重写一份，写法在这个文件开头");
            });

            g.test("挑图片：给得出小图；没列出来的、不是图片的都不给", () -> {
                Map<String, Object> pic = null;
                int films = 0;
                for (Object o : Json.arr(call(at, "{\"act\":\"pickable\",\"video\":true}").get("files"))) {
                    Map<String, Object> f = Json.obj(o);
                    if ("海边.jpg".equals(f.get("name"))) pic = f;
                    if (Boolean.FALSE.equals(f.get("pic"))) films++;
                }
                yes(pic != null && films == 1, "应当有那张图片和一个视频");
                eq(0, Json.arr(call(at, "{\"act\":\"pickable\"}").get("files")).stream().filter(o -> Boolean.FALSE.equals(Json.obj(o).get("pic"))).count());
                Map<String, Object> peek = call(at, Json.write(Json.map("act", "peek", "path", pic.get("path"), "w", 480)));
                String data = Json.str(peek, "data", "");
                yes(data.startsWith("data:image/jpeg;base64,"), "小图不对 " + peek);
                BufferedImage b = ImageIO.read(new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(data.substring(23))));
                eq(480, b.getWidth());
                yes(call(at, "{\"act\":\"peek\",\"root\":\"shared\",\"path\":\"海边.jpg\",\"w\":1600}").get("data") != null, "文件页里点开的图片看不到");
                for (Map<String, Object> m : List.of(Json.map("path", new File(down, "说明.txt").getPath()), Json.map("path", new File(s.machine.dir, "app/prefs.json").getPath()), Json.map("path", ""),
                        Json.map("root", "shared", "path", "说明.txt"), Json.map("root", "shared", "path", "../app/prefs.json"), Json.map("root", "没有", "path", "海边.jpg"))) {
                    m.put("act", "peek");
                    yes(call(at, Json.write(m)).get("error") instanceof String, "不该给：" + m);
                }
            });

            g.test("压好的视频顶替原来的，还排在原来的位置", () -> {
                for (String n : new String[]{"一.mov", "二.mp4"}) Files.write(new File(c.media.dir(), n).toPath(), new byte[]{1});
                c.media.syncOrder();
                while (c.media.move("一.mov", -1)) { }
                Files.write(new File(c.media.dir(), "一.mp4").toPath(), new byte[]{1, 2});
                c.media.swap("一.mov", "一.mp4");
                List<Object> l = new ArrayList<>();
                for (Object o : c.media.list()) l.add(Json.str(Json.obj(o), "name", ""));
                eq("一.mp4", l.get(0));
                yes(!l.contains("一.mov") && l.contains("二.mp4") && !new File(c.media.dir(), "一.mov").exists(), "原来的还在，或者别的没了：" + l);
                c.media.swap("没有的.mov", "一.mp4");
                yes(new File(c.media.dir(), "一.mp4").exists(), "原来的早没了，压好的也删了");
            });

            g.test("安卓那边不会缩小图时，peek 说没有这个动作，不会崩", () -> {
                PageApi api = new PageApi(c);
                Garage plain = new Garage(c);
                api.extra((a, m) -> a.equals("facts") ? Json.map() : plain.act(a, m));
                yes(ask(api, "peek", "path", "x").get("error") instanceof String, "应当报错");
            });
            s.quit();
        });

        SUITES.put("中控页面 安全模式", g -> g.test("页面上看得出来，点一下就解除，车上的数据照原来的开关接着连", () -> {
            FakeQnx q = new FakeQnx(0, false);
            Sim s = new Sim(tmp(), UiTests.SCREENS);
            s.qnx(q);
            s.onStart = c -> { if (!c.qnxOn()) c.qnxLink(true); };
            s.start();
            s.quit();
            s.onStart = null;
            // 连着三次，起来就没了
            for (int i = 0; i < 3; i++) { s.start(); s.crash("试"); }
            Cockpit c = s.start();
            PageApi api = new PageApi(c);
            Map<String, Object> m = ask(api, "state");
            eq(true, m.get("safe"));
            yes(Json.str(ask(api, "project", "out", "cluster", "display", 2, "parked", true), "error", "").contains("先解除安全模式"), "安全模式下还投得上去");
            Thread.sleep(300);
            eq(0, q.logins());
            m = ask(api, "safeOff");
            eq(false, m.get("safe"));
            T.await("数据连上", 15000, () -> q.logins() == 1);
            eq(null, ask(api, "project", "out", "cluster", "display", 2, "parked", true).get("error"));
            eq(false, ask(api, "safeOff").get("safe"));
            s.quit();
        }));
    }

    /** 车主放在 Download 里的东西 */
    private static void put(File down) throws IOException {
        yes(down.isDirectory() || down.mkdirs(), "建不了 " + down);
        BufferedImage b = new BufferedImage(1600, 900, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = b.createGraphics();
        g.setPaint(new java.awt.GradientPaint(0, 0, new Color(0x2a5b8c), 0, 900, new Color(0xf0c27a)));
        g.fillRect(0, 0, 1600, 900);
        g.dispose();
        ImageIO.write(b, "jpg", new File(down, "海边.jpg"));
        Files.write(new File(down, "山路.mp4").toPath(), new byte[9000]);
        Files.write(new File(down, "朋友的车.car").toPath(), LiveTests.car("朋友的车", "friend", 3000));
        Files.writeString(new File(down, "说明.txt").toPath(), "几个字");
        Files.createDirectories(new File(down, "音乐").toPath());
        Files.writeString(new File(down, "音乐/一首歌.mp3").toPath(), "几个字");
        Map<String, Object> car = Json.parseObj(Files.readString(new File("cars/tank400-hi4t-2024.json").toPath()));
        car.put("id", "other-car-2025");
        car.put("name", "别的车（2025 款）");
        Files.writeString(new File(down, "别的车.json").toPath(), Json.write(car));
    }

    private static Map<String, Object> call(String at, String body) throws IOException { return Json.parseObj(post(at + "/call", body)); }

    private static String post(String url, String body) throws IOException {
        HttpURLConnection h = (HttpURLConnection) URI.create(url).toURL().openConnection(java.net.Proxy.NO_PROXY);
        h.setReadTimeout(20000);
        h.setDoOutput(true);
        h.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        return new String(h.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    /** 存进仓库以前，把这台电脑上的文件夹换成车机上的写法 */
    private static Object clean(Object o, String home) {
        if (o instanceof Map<?, ?>) {
            Map<String, Object> r = new LinkedHashMap<>();
            Json.obj(o).forEach((k, v) -> r.put(k, clean(v, home)));
            return r;
        }
        if (o instanceof List<?> l) { List<Object> r = new ArrayList<>(); for (Object x : l) r.add(clean(x, home)); return r; }
        return o instanceof String t && t.contains(home) ? t.replace(home, "/storage/emulated/0").replace('\\', '/') : o;
    }

    /** 一种答复一行，改了哪一种看得出来 */
    private static String lines(Map<String, Object> m) {
        StringBuilder b = new StringBuilder("{\n");
        m.forEach((k, v) -> b.append(b.length() > 2 ? ",\n" : "").append(Json.write(k)).append(": ").append(Json.write(v)));
        return b.append("\n}\n").toString();
    }

    /** 两份的结构一样不一样：有哪几项、各是什么类型。null 和什么都算一样；一串东西合在一起比 */
    private static void like(String at, Object kept, Object real, List<String> bad) {
        if (kept == null || real == null || at.matches(LOOSE)) return;
        if (kept instanceof Map<?, ?> && real instanceof Map<?, ?>) {
            Map<String, Object> a = Json.obj(kept), b = Json.obj(real);
            for (String k : a.keySet()) if (!b.containsKey(k)) bad.add("应用不给 " + at + "." + k + " 了");
            for (String k : b.keySet()) if (!a.containsKey(k)) bad.add("应用多给了 " + at + "." + k); else like(at.isEmpty() ? k : at + "." + k, a.get(k), b.get(k), bad);
        } else if (kept instanceof List<?> a && real instanceof List<?> b) {
            if (!a.isEmpty() && !b.isEmpty()) like(at + "[]", one(a), one(b), bad);
        } else if (kind(kept) != kind(real)) bad.add(at + " 原来是 " + kept + "，现在是 " + real);
    }

    /** 一串里的几个合成一个：每一项取第一个不是 null 的 */
    private static Object one(List<?> l) {
        if (!(l.get(0) instanceof Map<?, ?>)) return l.get(0);
        Map<String, Object> r = new LinkedHashMap<>();
        for (Object o : l) Json.obj(o).forEach((k, v) -> { if (r.get(k) == null) r.put(k, v); });
        return r;
    }

    private static int kind(Object o) { return o instanceof Number ? 1 : o instanceof Boolean ? 2 : o instanceof String ? 3 : o instanceof List<?> ? 4 : 5; }
}
