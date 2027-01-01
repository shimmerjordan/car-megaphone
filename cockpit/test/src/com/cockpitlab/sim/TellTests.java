package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.net.Reports;
import com.cockpitlab.core.net.Tell;
import com.cockpitlab.core.sig.Sig;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static com.cockpitlab.sim.T.*;

/** 上报日志、使用声明。收件的是本机上假的一个，不碰网络。 */
final class TellTests {
    /** tools/tell.py 的 seal 算出来的：密钥 cert-of-test，盐是 00 到 0f */
    private static final String BOX = "000102030405060708090a0b0c0d0e0fe457cd2cd4b0b752c64f6e23e3eff5c6587ff22ee93ae25cbb563e7e361479ce25c8bb6cfff47f74db9c2fa6c1c9b752";

    /** 假的收件箱：answer 按收到的字段决定回什么 */
    static final class Post implements AutoCloseable {
        final List<Map<String, byte[]>> got = new ArrayList<>();
        final HttpServer s;
        final String at;

        Post(Function<Map<String, byte[]>, Object[]> answer) throws IOException {
            s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
            s.createContext("/", x -> {
                Map<String, byte[]> m = parts(x.getRequestHeaders().getFirst("Content-Type"), x.getRequestBody().readAllBytes());
                synchronized (got) { got.add(m); }
                Object[] a = answer.apply(m);
                byte[] b = String.valueOf(a[1]).getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders((Integer) a[0], b.length);
                x.getResponseBody().write(b);
                x.close();
            });
            s.start();
            at = "http://127.0.0.1:" + s.getAddress().getPort() + "/box";
        }

        @Override public void close() { s.stop(0); }
    }

    /** multipart 的每一格 */
    private static Map<String, byte[]> parts(String type, byte[] body) {
        String cut = "--" + type.substring(type.indexOf("boundary=") + 9), all = new String(body, StandardCharsets.ISO_8859_1);
        Map<String, byte[]> m = new LinkedHashMap<>();
        for (String p : all.split(java.util.regex.Pattern.quote(cut))) {
            int i = p.indexOf("\r\n\r\n");
            if (i < 0) continue;
            String h = p.substring(0, i), n = h.substring(h.indexOf("name=\"") + 6);
            m.put(n.substring(0, n.indexOf('"')), p.substring(i + 4, p.length() - 2).getBytes(StandardCharsets.ISO_8859_1));
        }
        return m;
    }

    private static String s(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    static Map<String, String> unzip(byte[] b) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b))) { for (ZipEntry e; (e = z.getNextEntry()) != null; ) m.put(e.getName(), s(z.readAllBytes())); }
        return m;
    }

    private static Map<String, Object> page(PageApi p, Object... kv) { return Json.parseObj(p.call(Json.write(Json.map(kv)))); }
    private static Map<String, Object> tell(PageApi p) { return Json.obj(page(p, "act", "state").get("tell")); }
    static Object[] taken(Map<String, byte[]> m) { return new Object[]{200, "{\"hash\":\"x\",\"key\":\"" + s(m.get("key")) + "\"}"}; }

    static void add() {
        SUITES.put("上报", g -> {
            g.test("安装包里的收件地址，只有自己的签名打得开", () -> {
                byte[] box = HexFormat.of().parseHex(BOX), mine = "cert-of-test".getBytes();
                yes(Tell.open(box, List.of("别的".getBytes(), mine)) != null, "自己的签名打不开");
                eq(null, Tell.open(box, List.of("别的".getBytes())));
                eq(null, Tell.open(box, List.of()));
                eq(null, Tell.open(new byte[0], List.of(mine)));
                box[40] ^= 1;
                eq(null, Tell.open(box, List.of(mine)));
            });
            g.test("发出去的内容对，编号撞上了就换一个", () -> {
                int[] n = {0};
                try (Post p = new Post(m -> n[0]++ == 0 ? new Object[]{614, "{\"error\":\"file exists\"}"} : taken(m))) {
                    byte[] zip = new byte[300000];
                    new java.util.Random(4).nextBytes(zip);
                    String id = new Tell(p.at, "口令abc").send(zip);
                    yes(id.matches("R[01]\\d[0-3]\\d-[A-HJ-KMNP-Z2-9]{4}"), id);
                    eq(2, p.got.size());
                    String key = s(p.got.get(1).get("key"));
                    yes(key.matches("r/20\\d{6}/" + id + "\\.zip") && key.substring(6, 10).equals(id.substring(1, 5)), key);
                    yes(!key.equals(s(p.got.get(0).get("key"))), "撞上了没有换编号");
                    eq("口令abc", s(p.got.get(1).get("token")));
                    yes(java.util.Arrays.equals(zip, p.got.get(1).get("file")), "内容不一样");
                }
            });
            g.test("没传上去说得出原因，话里不带收件地址", () -> {
                Object[][] a = {{200, "<html>请先登录 Wi-Fi</html>", "登录"}, {200, "{\"key\":\"r/别人的\"}", "登录"}, {401, "{\"error\":\"expired\"}", "过期"}, {413, "", "太大"}, {500, "x", "500"}, {302, "", "302"}, {614, "", "没有收下"}};
                for (Object[] x : a) try (Post p = new Post(m -> x)) {
                    String e = fails(IOException.class, () -> new Tell(p.at, "口令abc").send(new byte[100])).getMessage();
                    yes(e.contains((String) x[2]) && !e.contains("127.0.0.1") && !e.contains("口令"), x[0] + " → " + e);
                }
                String e = fails(IOException.class, () -> new Tell("http://127.0.0.1:1/box", "口令abc").send(new byte[100])).getMessage();
                eq("没有传上去，换个网络再试", e);
                yes(fails(IOException.class, () -> new Tell("http://127.0.0.1:1/", "x").send(new byte[Tell.MOST + 1])).getMessage().contains("太大"), "太大的也发了");
            });
            g.test("车机上点“发给作者”：打包、发送、给编号", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                PageApi p = new PageApi(c);
                eq(false, tell(p).get("on"));
                eq("这个安装包不能直接上报", page(p, "act", "tell", "do", "send", "what", "投屏", "text", "x").get("error"));
                try (Post q = new Post(TellTests::taken)) {
                    s.machine.tell = new Tell(q.at, "k");
                    eq(true, tell(p).get("on"));
                    c.box.info("测试", "黑匣子里的一句");
                    eq(true, page(p, "act", "tell", "do", "send", "what", "投屏", "text", " 仪表是黑的 ").get("ok"));
                    await("发完", 8000, () -> !Json.bool(tell(p), "busy", false));
                    Map<String, Object> t = tell(p);
                    eq("", t.get("why"));
                    yes(s(q.got.get(0).get("key")).contains(Json.str(t, "id", "没有编号")), "编号不对 " + t);
                    Map<String, String> z = unzip(q.got.get(0).get("file"));
                    eq("【座舱工坊】投屏：仪表是黑的\n", z.get(Reports.SAY));
                    yes(z.get(Reports.CAR).startsWith("座舱工坊 " + c.pf.version()), z.get(Reports.CAR));
                    yes(Json.parseObj(z.get("report.json")).containsKey("environment"), "没有报告");
                    yes(z.entrySet().stream().anyMatch(e -> e.getKey().startsWith("logs/") && e.getValue().contains("黑匣子里的一句")), "没有日志 " + z.keySet());
                }
                // 收件的那头关了
                page(p, "act", "tell", "do", "send", "what", "", "text", "");
                await("失败", 8000, () -> !Json.bool(tell(p), "busy", false));
                eq("没有传上去，换个网络再试", tell(p).get("why"));
                eq("", tell(p).get("id"));
                s.crash("测试完");
            });
            g.test("车机上也能存成文件，同名的不盖掉", () -> {
                Sim s = UiTests.sim();
                PageApi p = new PageApi(s.app());
                File d = s.app().pf.shared();
                for (int i = 0; i < 2; i++) yes(Json.str(page(p, "act", "tell", "do", "save", "what", "", "text", ""), "msg", "").contains("座舱诊断_"), "没有说存在哪里");
                File[] l = d.listFiles((x, n) -> n.startsWith("座舱诊断_") && n.endsWith(".zip"));
                eq(2, l.length);
                eq("【座舱工坊】没选\n", unzip(Files.readAllBytes(l[0].toPath())).get(Reports.SAY));
                s.crash("测试完");
            });
            g.test("日志包里没有位置、路名、里程、局域网地址和自己的文件名", () -> {
                NetTests.Rig r = new NetTests.Rig().pair();
                Cockpit c = r.c;
                c.onUi(() -> {
                    long up = c.pf.up();
                    c.sig.put(Sig.ODO, 45678.0, "测试", 1, up);
                    c.sig.put(Sig.HEADING, 123.4, "测试", 1, up);
                    c.sig.put(Sig.ALTITUDE, 987.6, "测试", 1, up);
                    return null;
                });
                r.cli.upload("inbox", "我家门口.jpg", NetTests.src(new byte[9]), true, null);
                r.cli.delete("/api/file?root=inbox&path=" + com.cockpitlab.core.net.CarClient.enc("我家门口.jpg"));
                r.cli.upload("media", "我家门口.png", NetTests.src(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0, 0, 0, 0, 0}), true, null);
                c.box.info("测试", "192.168.31.7：连上了，仪表在 193.18.1.200");
                // 0.4.0 及以前留下的日志，文件名没有包起来
                c.box.info("文件", "小米 14 传来 我家门口.jpg，9 B");
                c.box.info("文件", "小米 14 删除了 旅行/\"夏天\" 我家门口.jpg");
                c.box.info("安装", "小米 14 请求安装 我家门口.apk：已打开安装界面");
                c.box.warn("画面", "读不出 /storage/emulated/0/Download/看 我家门口.jpg: open failed\n  at a.b(C.java:1)");
                Map<String, String> z = unzip(c.reports.zip(null));
                yes(z.values().stream().anyMatch(v -> v.contains("局域网地址：连上了，仪表在 193.18.1.200")) && z.values().stream().anyMatch(v -> v.contains("传来『…』")), "日志不对");
                for (String keep : new String[]{"小米 14 传来『…』", "小米 14 删除了『…』", "小米 14 请求安装『…』", "读不出 /storage/…: open failed\\n  at a.b(C.java:1)"})
                    yes(z.values().stream().anyMatch(v -> v.contains(keep)), "日志里少了“" + keep + "”");
                for (Map.Entry<String, String> e : z.entrySet()) for (String bad : new String[]{"45678", "123.4", "987.6", "192.168.31.7", "我家门口"})
                    yes(!e.getValue().contains(bad), e.getKey() + " 里有“" + bad + "”：" + e.getValue().substring(Math.max(0, e.getValue().indexOf(bad) - 80), Math.min(e.getValue().length(), e.getValue().indexOf(bad) + 40)));
                r.stop();
            });
        });
        SUITES.put("转交旧版日志", g -> g.test("车机还是 0.4.0，手机转交它的诊断包时去掉文件名和地址", () -> {
            ByteArrayOutputStream a = new ByteArrayOutputStream(), b = new ByteArrayOutputStream();
            try (ZipOutputStream z = new ZipOutputStream(a)) {
                Reports.entry(z, "report.json", Json.write(Json.map("version", "0.4.0", "media", List.of(Json.map("name", "我家门口.mp4")),
                        "web", Json.map("meter", "output", "mediaList", List.of("我家门口.mp4")))).getBytes("UTF-8"));
                Reports.entry(z, "logs/box-00000001.jsonl", "{\"msg\":\"小米 14 已配对（192.168.31.7）\"}\n{\"msg\":\"小米 14 传来 我家门口.jpg，9 B\"}\n".getBytes("UTF-8"));
            }
            try (ZipOutputStream z = new ZipOutputStream(b)) { Reports.pass(a.toByteArray(), z); }
            Map<String, String> m = unzip(b.toByteArray());
            eq("{\"msg\":\"小米 14 已配对（局域网地址）\"}\n{\"msg\":\"小米 14 传来『…』\"}\n", m.get("logs/box-00000001.jsonl"));
            Map<String, Object> r = Json.parseObj(m.get("report.json"));
            eq("0.4.0", r.get("version"));
            eq(1.0, Json.num(r, "media", 0));
            eq("output", Json.obj(r.get("web")).get("meter"));
            yes(!m.get("report.json").contains("我家门口"), m.get("report.json"));
        }));
        SUITES.put("使用声明", g -> {
            g.test("第一次打开和更新以后问一次，看过就不再问", () -> {
                Sim s = UiTests.sim();
                PageApi p = new PageApi(s.app());
                eq(true, page(p, "act", "state").get("notice"));
                eq(true, page(p, "act", "noticed").get("ok"));
                eq(false, page(p, "act", "state").get("notice"));
                s.reboot("测试");
                p = new PageApi(s.start());
                eq(false, page(p, "act", "state").get("notice"));
                s.app().prefs.set("noticed", "0.0.1");
                eq(true, page(p, "act", "state").get("notice"));
                s.crash("测试完");
            });
            g.test("使用帮助里带引号的按钮和页名，界面上真的有", () -> {
                StringBuilder all = new StringBuilder();
                for (String d : new String[]{"web/js", "core/src", "car/src", "car/res/values", "phone/src"})
                    try (java.util.stream.Stream<java.nio.file.Path> w = java.nio.file.Files.walk(java.nio.file.Path.of(d))) {
                        for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) w.filter(java.nio.file.Files::isRegularFile)::iterator) all.append(java.nio.file.Files.readString(p));
                    }
                java.util.regex.Matcher q = java.util.regex.Pattern.compile("“([^”]+)”").matcher(java.nio.file.Files.readString(java.nio.file.Path.of("web/about/about.json")));
                int n = 0;
                for (; q.find(); n++) for (String s : q.group(1).split(" → ")) yes(all.indexOf(s) >= 0, "帮助里说的“" + s + "”，界面上没有");
                yes(n > 40, "只认出 " + n + " 个");
            });
            g.test("使用引导只自己出来一次，更新以后也不再出来", () -> {
                Sim s = UiTests.sim();
                PageApi p = new PageApi(s.app());
                eq(false, page(p, "act", "state").get("guided"));
                eq(true, page(p, "act", "guided").get("ok"));
                eq(true, page(p, "act", "state").get("guided"));
                s.reboot("测试");
                p = new PageApi(s.start());
                s.app().prefs.set("noticed", "0.0.1");
                eq(true, page(p, "act", "state").get("notice"));
                eq(true, page(p, "act", "state").get("guided"));
                s.crash("测试完");
            });
        });
    }
}
