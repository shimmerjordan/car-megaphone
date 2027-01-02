package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.Garage;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.theme.Themes;

import java.io.File;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.cockpitlab.sim.T.*;

/** 管文件、投屏、换画面、方向盘加热：照中控页那样说一句、听一句。还有仿真器用的本机服务，和“座舱在车机上不开端口” */
final class NetTests {
    /** 一台车，和中控页说话的那一头 */
    private static final class Ride {
        final Sim s = UiTests.sim();
        final Cockpit c = s.app();
        private final PageApi page = new PageApi(c);

        Ride() throws Exception { page.extra(new Garage(c)::act); }

        Map<String, Object> ask(String act, Object... kv) {
            Map<String, Object> m = Json.map(kv);
            m.put("act", act);
            return Json.parseObj(page.call(Json.write(m)));
        }

        /** 应当办得成 */
        Map<String, Object> go(String act, Object... kv) {
            Map<String, Object> r = ask(act, kv);
            eq(null, r.get("error"));
            return r;
        }

        /** 应当办不成，返回为什么 */
        String no(String act, Object... kv) {
            Map<String, Object> r = ask(act, kv);
            yes(!Json.str(r, "error", "").isEmpty(), act + " 居然办成了：" + r);
            return Json.str(r, "why", "");
        }

        Map<String, Object> out(int i) { return Json.obj(Json.arr(go("state").get("outs")).get(i)); }
        Map<String, Object> set() { return Json.obj(go("state").get("set")); }

        /** 网页一次送完的一个小文件 */
        Map<String, Object> send(String kind, String name, byte[] b) { return ask("save", "kind", kind, "name", name, "at", 0, "total", b.length, "last", true, "data", Base64.getEncoder().encodeToString(b)); }

        void stop() { s.quit(); }
    }

    /** 管文件的那几样。直接问，看得到是哪一种不行 */
    private record Desk(Cockpit c) {
        Map<String, Object> go(String what, String root, Object... kv) throws Exception {
            Map<String, Object> m = Json.map(kv);
            m.put("do", what);
            m.put("root", root);
            return c.desk.act(Json.parseObj(Json.write(m)), "中控");
        }
    }

    static byte[] rnd(int n) { byte[] b = new byte[n]; new Random(n).nextBytes(b); return b; }

    private static int code(T.Body b) { return fails(HttpServer.Halt.class, b).code; }

    private static String raw(int port, String req) throws Exception {
        try (Socket k = new Socket("127.0.0.1", port)) {
            k.setSoTimeout(4000);
            k.getOutputStream().write(req.getBytes(StandardCharsets.ISO_8859_1));
            k.getOutputStream().flush();
            return new String(k.getInputStream().readNBytes(12), StandardCharsets.ISO_8859_1);
        }
    }

    /** 连得上就是有人在听 */
    private static boolean heard(InetAddress at, int port) {
        try (Socket k = new Socket()) { k.connect(new InetSocketAddress(at, port), 400); return true; } catch (IOException e) { return false; }
    }

    static void add() {
        SUITES.put("管文件", g -> {
            g.test("出不了允许的文件夹", () -> {
                Ride r = new Ride();
                Desk d = new Desk(r.c);
                for (String p : new String[]{"../settings.json", "a/../../settings.json", "..", "./a", "a\\..\\b", "a\u0000b", "/../app/settings.json"}) for (boolean write : new boolean[]{false, true}) {
                    int k = code(() -> r.c.files.resolve("inbox", p, write));
                    yes(k == 400 || k == 403, (write ? "写 " : "读 ") + p + " 返回 " + k);
                }
                eq(404, code(() -> d.go("list", "app")));
                eq(403, code(() -> r.c.files.resolve("logs", "a", true)));
                eq(403, code(() -> d.go("delete", "logs", "paths", List.of("a"))));
                eq(400, code(() -> d.go("delete", "inbox", "paths", List.of(""))));
                // 里面有个链接指到外面去。Windows 上不一定让建，建了 Java 17 也不认它指到哪，这两种都不试
                Path link = new File(r.c.pf.inbox(), "外面").toPath();
                try { Files.createSymbolicLink(link, r.c.pf.dir().getCanonicalFile().toPath()); } catch (IOException e) { /* 没有权限 */ }
                if (Files.isSymbolicLink(link) && !link.toFile().getCanonicalFile().getName().equals("外面")) eq(403, code(() -> r.c.files.resolve("inbox", "外面/settings.json", false)));
                r.stop();
            });
            g.test("建文件夹、改名、复制、移动、成批删除", () -> {
                Ride r = new Ride();
                File sd = r.c.pf.disks().get(0).dir;
                Desk d = new Desk(r.c);
                eq(true, d.go("mkdir", "disk", "path", "旅行/第一天").get("ok"));
                yes(new File(sd, "旅行/第一天").isDirectory(), "没有建出来");
                Files.write(new File(sd, "旅行/a.jpg").toPath(), rnd(1000));
                Files.write(new File(sd, "旅行/第一天/b.jpg").toPath(), rnd(2000));
                eq(409, code(() -> d.go("mkdir", "disk", "path", "旅行")));
                Map<String, Object> n = d.go("count", "disk", "paths", List.of("旅行"));
                eq("2 2 3000", (int) Json.num(n, "files", 0) + " " + (int) Json.num(n, "dirs", 0) + " " + (int) Json.num(n, "bytes", 0));
                d.go("rename", "disk", "path", "旅行/a.jpg", "name", "日出.jpg");
                yes(new File(sd, "旅行/日出.jpg").isFile() && !new File(sd, "旅行/a.jpg").exists(), "没有改名");
                for (String bad : new String[]{"", "  ", "a/b", "..", "b\\c"}) yes(code(() -> d.go("rename", "disk", "path", "旅行/日出.jpg", "name", bad)) == 400, "名字“" + bad + "”没有拦住");
                // 复制到同一个地方，不盖掉原来的
                Map<String, Object> j = d.go("copy", "disk", "paths", List.of("旅行/日出.jpg"), "toRoot", "disk", "toPath", "旅行");
                eq("复制了 1 个文件", Json.obj(j.get("job")).get("msg"));
                eq(1000L, new File(sd, "旅行/日出 (2).jpg").length());
                d.go("copy", "disk", "paths", List.of("旅行"), "toRoot", "shared", "toPath", "");
                yes(Arrays.equals(Files.readAllBytes(new File(sd, "旅行/第一天/b.jpg").toPath()), Files.readAllBytes(new File(r.c.pf.shared(), "旅行/第一天/b.jpg").toPath())), "整个文件夹没有复制对");
                eq("移动了 3 个文件", Json.obj(d.go("move", "shared", "paths", List.of("旅行"), "toRoot", "disk", "toPath", "Music").get("job")).get("msg"));
                yes(!new File(r.c.pf.shared(), "旅行").exists() && new File(sd, "Music/旅行/第一天/b.jpg").isFile(), "没有搬过去");
                eq(409, code(() -> d.go("move", "disk", "paths", List.of("旅行"), "toRoot", "disk", "toPath", "旅行/第一天")));
                eq(409, code(() -> d.go("move", "disk", "paths", List.of("Music/旅行"), "toRoot", "disk", "toPath", "Music")));
                eq("删除了 6 个文件", Json.obj(d.go("delete", "disk", "paths", List.of("旅行", "Music/旅行")).get("job")).get("msg"));
                yes(!new File(sd, "旅行").exists() && new File(sd, "Music").isDirectory() && new File(sd, "Music").list().length == 0, "没有删干净");
                eq(404, code(() -> d.go("delete", "disk", "paths", List.of("旅行"))));
                eq(400, code(() -> d.go("delete", "disk", "paths", List.of())));
                r.stop();
            });
            g.test("系统的文件夹不能删，U 盘只能看和拷出来", () -> {
                Ride r = new Ride();
                File usb = new File(r.s.machine.dir, "usb");
                usb.mkdirs();
                Files.write(new File(usb, "歌.mp3").toPath(), rnd(5000));
                Desk d = new Desk(r.c);
                File sd = r.c.pf.disks().get(0).dir;
                new File(sd, "Android/data/别的应用").mkdirs();
                Files.write(new File(sd, "Android/data/别的应用/x").toPath(), rnd(5));
                for (String p : new String[]{"Android", "Download", "Music", "/Music", "Music/", "Android/data/别的应用/x", "android/data"}) {
                    eq(403, code(() -> d.go("delete", "disk", "paths", List.of(p))));
                    eq(403, code(() -> d.go("rename", "disk", "path", p, "name", "x")));
                    eq(403, code(() -> d.go("move", "disk", "paths", List.of(p), "toRoot", "shared", "toPath", "")));
                }
                eq(400, code(() -> d.go("delete", "disk", "paths", List.of(""))));
                eq(403, code(() -> r.c.files.resolve("disk", "Android/data/y", true)));
                Files.write(new File(r.c.pf.shared(), "x").toPath(), rnd(5));
                eq(403, code(() -> d.go("copy", "shared", "paths", List.of("x"), "toRoot", "logs", "toPath", "")));
                // 刚插上的 U 盘，过几秒就认出来
                r.s.machine.advance(5000);
                List<Object> roots = Json.arr(d.go("list", "disk", "path", "").get("roots"));
                eq("shared disk usb-1234-ABCD media captures logs", roots.stream().map(o -> Json.str(Json.obj(o), "id", "")).collect(Collectors.joining(" ")));
                // 以前留下的几个，里面有东西才列出来
                Files.write(new File(r.c.pf.inbox(), "以前收到的.txt").toPath(), rnd(5));
                eq("inbox", Json.str(Json.obj(Json.arr(d.go("list", "disk", "path", "").get("roots")).get(0)), "id", ""));
                eq(403, code(() -> d.go("delete", "usb-1234-ABCD", "paths", List.of("歌.mp3"))));
                eq(403, code(() -> d.go("copy", "disk", "paths", List.of("Music"), "toRoot", "usb-1234-ABCD", "toPath", "")));
                d.go("copy", "usb-1234-ABCD", "paths", List.of("歌.mp3"), "toRoot", "disk", "toPath", "Music");
                eq(5000L, new File(sd, "Music/歌.mp3").length());
                // 拔掉
                yes(new File(usb, "歌.mp3").delete() && usb.delete(), "删不掉测试文件夹");
                r.s.machine.advance(5000);
                eq("U 盘已经拔掉了", fails(HttpServer.Halt.class, () -> d.go("list", "usb-1234-ABCD", "path", "")).getMessage());
                r.stop();
            });
            g.test("大文件复制看得到进度，能停下，不留半截", () -> {
                Ride r = new Ride();
                Desk d = new Desk(r.c);
                File sd = r.c.pf.disks().get(0).dir, big = new File(sd, "电影.mkv");
                try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(big, "rw")) { f.setLength(400L << 20); }
                r.c.desk.waitMs = 0;
                Map<String, Object> j = Json.obj(d.go("copy", "disk", "paths", List.of("电影.mkv"), "toRoot", "disk", "toPath", "Music").get("job"));
                eq(false, j.get("over"));
                eq(409, code(() -> d.go("delete", "disk", "paths", List.of("电影.mkv"))));
                await("开始复制", 5000, () -> { Map<String, Object> s = r.c.desk.state(); return s != null && (Json.num(s, "done", 0) > 0 || Json.bool(s, "over", false)); });
                d.go("stop", "disk");
                await("停下", 5000, () -> Json.bool(r.c.desk.state(), "over", false));
                eq("已停下", Json.obj(r.go("state").get("job")).get("bad"));
                eq(0, new File(sd, "Music").list().length);
                yes(big.isFile(), "原来的文件不见了");
                r.s.machine.advance(10000);
                eq(null, r.go("state").get("job"));
                yes(big.delete(), "测试文件删不掉");
                r.stop();
            });
            g.test("复制到一半：换新版等它做完；要退出就停下，不留半截", () -> {
                Ride r = new Ride();
                Desk d = new Desk(r.c);
                File sd = r.c.pf.disks().get(0).dir, big = new File(sd, "电影.mkv");
                try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(big, "rw")) { f.setLength(400L << 20); }
                eq("", r.c.holdUpdate());
                r.c.desk.waitMs = 0;
                d.go("copy", "disk", "paths", List.of("电影.mkv"), "toRoot", "disk", "toPath", "Music");
                await("开始复制", 5000, () -> Json.num(r.c.desk.state(), "done", 0) > 0);
                eq("复制文件完成后", r.c.holdUpdate());
                r.c.onUi(() -> { r.c.stop(); return null; });
                eq(0, new File(sd, "Music").list().length);
                yes(big.delete(), "测试文件删不掉");
                r.stop();
            });
            g.test("主题和轮播的文件夹有规矩，删掉正在用的主题会换回来", () -> {
                Ride r = new Ride();
                Desk d = new Desk(r.c);
                r.c.onUi(() -> { r.c.themes.save(Themes.builtin().get(1).copy("night", "夜路")); r.c.useTheme("night"); return null; });
                eq("夜路", r.c.theme().name);
                eq(409, code(() -> d.go("rename", "themes", "path", "night.json", "name", "x.txt")));
                eq(409, code(() -> d.go("mkdir", "media", "path", "x")));
                Files.writeString(new File(r.c.pf.inbox(), "x.json").toPath(), "{}");
                eq(409, code(() -> d.go("copy", "inbox", "paths", List.of("x.json"), "toRoot", "themes", "toPath", "")));
                d.go("delete", "themes", "paths", List.of("night.json"));
                await("换回自带的主题", 3000, () -> r.c.theme().id.equals("rings"));
                r.stop();
            });
        });

        SUITES.put("投屏和换画面", g -> {
            g.test("投屏都过同一道保护，没有的动作不认", () -> {
                Ride r = new Ride();
                r.s.feedOnce();
                r.go("project", "out", "cluster", "display", 2);
                eq("trial", r.out(0).get("state"));
                eq("busy", r.no("project", "out", "hud", "display", 2));
                eq("bad", r.no("project", "out", "hud", "display", 0));
                eq("bad", r.no("project", "out", "nope", "display", 3));
                r.go("confirm", "out", "cluster");
                eq("on", r.out(0).get("state"));
                r.go("stop", "out", "cluster");
                eq("off", r.out(0).get("state"));
                for (String a : new String[]{"shell", "", "pair", "install", "tap", "sig"}) yes(Json.str(r.ask(a, "cmd", "reboot", "on", true), "error", "").startsWith("没有这个动作"), a);
                r.stop();
            });
            g.test("选屏，编辑画面时照那块屏的尺寸", () -> {
                Ride r = new Ride();
                for (int[] want : new int[][]{{3, 480, 240}, {2, 1920, 720}}) {
                    r.go("pick", "out", "cluster", "display", want[0]);
                    eq(want[0], r.out(0).get("pick"));
                    eq(want[1] + "×" + want[2], r.c.shape("cluster")[0] + "×" + r.c.shape("cluster")[1]);
                }
                eq("gone", r.no("pick", "out", "cluster", "display", 0));
                eq("gone", r.no("pick", "out", "cluster", "display", 9));
                eq("bad", r.no("pick", "out", "carlink", "display", 2));
                r.s.feedOnce();
                r.go("project", "out", "cluster", "display", 2);
                eq("busy", r.no("pick", "out", "cluster", "display", 3));
                r.stop();
            });
            g.test("没手动选屏时自动选：一样大的两块取编号大的，手动选的优先", () -> {
                Ride r = new Ride();
                // 坦克 400 实车上的样子：屏 1 在原厂仪表下面，屏 2 在上面
                Platform.Screen main = new Platform.Screen(0, "中控", 2736, 980, 160, true, true);
                Platform.Screen under = new Platform.Screen(1, "HDMI 屏幕", 1920, 720, 213, false, true), over = new Platform.Screen(2, "HDMI 屏幕", 1920, 720, 213, false, true);
                Platform.Screen hud = new Platform.Screen(3, "HDMI 屏幕", 480, 240, 71, false, true), dumb = new Platform.Screen(7, "录屏", 1920, 720, 160, false, false);
                r.s.machine.screens(List.of(main, under, over, hud, dumb));
                eq(2, r.c.target("cluster").id);
                eq(3, r.c.target("hud").id);
                eq(2, r.out(0).get("pick"));
                eq(3, r.out(1).get("pick"));
                r.go("pick", "out", "cluster", "display", 1);
                eq(1, r.c.target("cluster").id);
                r.s.machine.screens(List.of(main, dumb));
                eq(7, r.c.target("cluster").id);
                eq(null, r.c.target("hud"));
                r.stop();
            });
            g.test("主题和模板：每样都有文件和样图，设了就存着", () -> {
                Ride r = new Ride();
                Map<String, Object> looks = r.go("looks");
                String out = Files.readString(new File("web/out.html").toPath());
                for (Object o : Json.arr(looks.get("theme"))) {
                    String id = Json.str(Json.obj(o), "id", "");
                    yes(Files.readString(new File("web/themes/" + id + ".js").toPath()).contains("Theme('" + id + "'"), "没有主题 " + id);
                    yes(out.contains("src=themes/" + id + ".js"), "out.html 没有装 " + id);
                }
                for (String[] q : new String[][]{{"theme", ""}, {"hud", "hud-"}, {"cluster", "set-"}}) for (Object o : Json.arr(looks.get(q[0]))) {
                    String id = Json.str(Json.obj(o), "id", "");
                    yes(id.isEmpty() || id.equals("own") || new File("web/art/thumb/" + q[1] + id + ".webp").length() > 1000, "没有样图 " + q[1] + id);
                }
                for (String k : new String[]{"photoSrc", "photoSkin", "paint", "wrapHow", "wrapSkin", "meter", "clusterNav", "hud", "cluster"}) {
                    Object id = Json.obj(Json.arr(looks.get(k)).get(1)).get("id");
                    r.go("web", "set", Json.map(k, id));
                    eq(id, r.set().get(k));
                }
                r.go("web", "set", Json.map("clusterNav", "turn"));
                r.go("web", "set", Json.map("theme", "cat", "hud", "race"));
                Map<String, Object> web = r.set();
                eq("cat race turn", web.get("theme") + " " + web.get("hud") + " " + web.get("clusterNav"));
                Map<String, Object> l = Json.map("bg", "scene", "skin", "tech", "items", List.of(Json.map("k", "gear", "x", 360, "y", 140, "w", 180, "h", 90, "a", 80, "f", 10)));
                r.go("web", "set", Json.map("cluster", "own", "clusterLayout", l, "mediaSec", 15, "mediaFit", "contain"));
                web = r.set();
                eq("own scene 15 contain", web.get("cluster") + " " + Json.obj(web.get("clusterLayout")).get("bg") + " " + (int) Json.num(web, "mediaSec", 0) + " " + web.get("mediaFit"));
                r.go("web", "set", Json.map("clusterLayout", Json.map("bg", "none", "items", List.of())));
                eq("none", Json.obj(r.set().get("clusterLayout")).get("bg"));
                r.stop();
            });
            g.test("车衣：送来的图片存得下，太大的不收、原来的还在，揭掉以后设置是空的", () -> {
                Ride r = new Ride();
                File f = new File(Garage.dir(r.c), "wrap");
                eq("", r.set().get("wrap"));
                byte[] one = Files.readAllBytes(new File("web/art/thumb/cat.webp").toPath());
                eq(true, r.send("wrap", "", one).get("ok"));
                yes(Arrays.equals(one, Files.readAllBytes(f.toPath())), "存的不是送来的那张");
                yes(Json.str(r.ask("save", "kind", "wrap", "at", 12 << 20, "last", true, "data", "AAAA"), "error", "").contains("最多 12 MB"), "太大的也收");
                yes(Arrays.equals(one, Files.readAllBytes(f.toPath())), "没收下的图把原来的弄丢了");
                r.go("web", "set", Json.map("wrap", "1", "wrapHow", "door", "wrapSize", 1.5, "wrapX", -0.25, "wrapFlip", true));
                Map<String, Object> w = r.set();
                eq("1 door 1.5 -0.25 true", w.get("wrap") + " " + w.get("wrapHow") + " " + w.get("wrapSize") + " " + w.get("wrapX") + " " + w.get("wrapFlip"));
                r.go("web", "set", Json.map("wrap", ""));
                eq("", r.set().get("wrap"));
                r.stop();
            });
            g.test("轮播：图片和短视频收得下，别的格式不收，排序和删除马上生效", () -> {
                Ride r = new Ride();
                yes(!Json.str(r.send("media", "bad.txt", "hello".getBytes(StandardCharsets.UTF_8)), "error", "").isEmpty(), "收了 txt");
                byte[] jpg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1};
                byte[] mp4 = {0, 0, 0, 20, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 2, 0, 'm', 'p', '4', '1'};
                eq(true, r.send("media", "photo1.jpg", jpg).get("ok"));
                eq(true, r.send("media", "clip1.mp4", mp4).get("ok"));
                eq(true, r.send("media", "anim.gif", "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000\u0000;".getBytes(StandardCharsets.ISO_8859_1)).get("ok"));
                eq("photo1.jpg img, clip1.mp4 vid, anim.gif img", reel(r));
                String v1 = Json.str(r.set(), "mediaVer", "");
                yes(!v1.isEmpty() && Json.arr(r.set().get("mediaList")).size() == 3, "画面不知道多了几样：" + r.set().get("mediaList"));
                r.go("mediaMove", "name", "clip1.mp4", "dir", -1);
                eq("clip1.mp4 vid, photo1.jpg img, anim.gif img", reel(r));
                yes(!v1.equals(r.set().get("mediaVer")), "换了先后，画面不知道");
                r.go("mediaDrop", "name", "photo1.jpg");
                eq("clip1.mp4 vid, anim.gif img", reel(r));
                eq(2, Json.arr(r.set().get("mediaList")).size());
                r.no("mediaDrop", "name", "photo1.jpg");
                r.stop();
            });
            g.test("方向盘加热：停稳才按，不知道开没开时按两下，车没反应就说没成", () -> {
                Ride r = new Ride();
                // 没按成时是哪一种原因，按下去了就是空的
                java.util.function.Function<Boolean, String> ask = on -> {
                    Map<String, Object> m = r.ask("steerHeat", "on", on);
                    eq(m.containsKey("error"), m.containsKey("why"));
                    return Json.str(m, "why", "");
                };
                Runnable parked = () -> {
                    r.c.live.alive(r.c.pf.up());
                    r.c.feed(Sig.SPEED, 0, "QNX", 12);
                    r.c.feedText(Sig.GEAR, "P", "QNX", 12);
                };
                java.util.function.Supplier<Map<String, Object>> end = () -> {
                    try { T.await("按完了", 5000, () -> { if (r.c.live.link() > 0) parked.run(); r.s.machine.advance(60); return !r.c.steerHeat.state().get("busy").equals(true); }); }
                    catch (Exception e) { throw new RuntimeException(e); }
                    yes(r.s.machine.steerHeatFinished, "没收起空调画面");
                    r.s.machine.steerHeatFinished = false;
                    return r.c.steerHeat.state();
                };
                // 车上的按钮：按一下反过来，只在变了的时候报一次
                boolean[] heat = {true};
                List<Boolean> how = new java.util.concurrent.CopyOnWriteArrayList<>();
                r.s.machine.onSteerHeat = finger -> {
                    how.add(finger);
                    heat[0] = !heat[0];
                    r.c.live.put("steerHeat", heat[0] ? 1 : 0, r.c.pf.up());
                    return null;
                };
                eq("link", ask.apply(true));
                parked.run();
                eq("a11y", ask.apply(true));
                r.s.machine.a11yReady = true;
                r.c.feed(Sig.SPEED, 36, "QNX", 12);
                eq("moving", ask.apply(true));
                eq(0, how.size());

                // 刚上车，日志里还没有它，其实开着：第一下按反了，再按一下
                parked.run();
                eq(null, r.c.steerHeat.now());
                eq("", ask.apply(true));
                Map<String, Object> st = end.get();
                eq(true, st.get("on"));
                eq("已打开", st.get("msg"));
                eq(List.of(false, false), how);
                // 已经知道了：不用按，或者只按一下
                eq("", ask.apply(true));
                eq("本来就开着", r.c.steerHeat.state().get("msg"));
                eq(2, how.size());
                eq("", ask.apply(false));
                eq("已关掉", end.get().get("msg"));
                eq(3, how.size());

                // 按钮只认手指
                how.clear();
                r.s.machine.onSteerHeat = finger -> {
                    how.add(finger);
                    if (finger) r.c.live.put("steerHeat", 1, r.c.pf.up());
                    return null;
                };
                eq("", ask.apply(true));
                eq("已打开", end.get().get("msg"));
                eq(List.of(false, true), how);
                // 怎么按都没反应，不能说成了
                how.clear();
                r.s.machine.onSteerHeat = finger -> { how.add(finger); return null; };
                eq("", ask.apply(false));
                st = end.get();
                eq(false, st.get("ok"));
                eq(true, st.get("on"));
                yes(Json.str(st, "msg", "").contains("没有反应"), st.toString());
                eq(List.of(false, true), how);
                // 空调收到了，加热没有变：不再按第二下
                how.clear();
                r.s.machine.onSteerHeat = finger -> { how.add(finger); r.c.live.put("steerHeatReq", 0, r.c.pf.up()); return null; };
                eq("", ask.apply(false));
                yes(Json.str(end.get(), "msg", "").contains("启动车辆"), "没说要启动");
                eq(1, how.size());
                r.s.machine.onSteerHeat = finger -> "空调里没找到";
                eq("", ask.apply(false));
                eq("空调里没找到", end.get().get("msg"));
                r.stop();
            });
            g.test("界面没在车机屏幕上时，打不开数据、采集那几页，也说得出原因", () -> {
                Ride r = new Ride();
                eq("座舱没有在车机上打开", r.ask("tools", "on", true).get("error"));
                r.stop();
            });
            g.test("界面卡住时 6 秒就有回话，不用界面线程的照样能办", () -> {
                Ride r = new Ride();
                r.s.freezeUi(9000);
                eq("车机界面 6 秒没有响应", r.ask("state").get("error"));
                eq(null, r.ask("files", "do", "list", "root", "disk", "path", "").get("error"));
                r.s.crash("测试完");
            });
        });

        SUITES.put("本机服务", g -> {
            g.test("乱七八糟的请求不会把它打挂", () -> {
                HttpServer h = new HttpServer((q, r) -> r.json(q.method.equals("POST") ? q.json() : Json.map("ok", true)), 24);
                int port = h.start(0);
                String[][] bad = {{"GET\r\n\r\n", "400"}, {"GET /a HTTP/9\r\n\r\n", "400"}, {"GET /%zz HTTP/1.1\r\n\r\n", "400"}, {"POST /a HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n", "411"},
                        {"POST /a HTTP/1.1\r\nContent-Length: -5\r\n\r\n", "400"}, {"POST /a HTTP/1.1\r\nContent-Length: 3\r\n\r\n{x}", "400"}};
                for (String[] b : bad) { String a = raw(port, b[0]); yes(a.contains(b[1]), b[0].trim() + " → " + a); }
                // 二十个连上不说话的连接
                Socket[] idle = new Socket[20];
                for (int i = 0; i < idle.length; i++) idle[i] = new Socket("127.0.0.1", port);
                for (Socket k : idle) k.close();
                yes(raw(port, "GET /a HTTP/1.1\r\n\r\n").contains("200"), "不回应了");
                h.stop();
            });
            g.test("别的连接占着不放，新连接照样马上有回应", () -> {
                HttpServer h = new HttpServer((q, r) -> r.json(Json.map("ok", true)), 16);
                int port = h.start(0);
                // 浏览器用完一个连接会留着，等下次再用。四十个远超过同时能服务的数量
                List<Socket> held = new ArrayList<>();
                long worst = 0;
                for (int i = 0; i < 40; i++) {
                    Socket k = new Socket("127.0.0.1", port);
                    held.add(k);
                    k.setSoTimeout(3000);
                    long t0 = System.nanoTime();
                    k.getOutputStream().write("GET /a HTTP/1.1\r\nHost: x\r\n\r\n".getBytes());
                    int b;
                    try { b = k.getInputStream().read(); } catch (IOException e) { throw new AssertionError("第 " + (i + 1) + " 个连接：" + e.getMessage()); }
                    eq((int) 'H', b);
                    worst = Math.max(worst, (System.nanoTime() - t0) / 1000000);
                }
                yes(worst < 1000 * SLOW, "最慢等了 " + worst + " 毫秒");
                for (Socket k : held) k.close();
                h.stop();
            });
            g.test("只有本机连得上；关掉后端口马上空出来", () -> {
                HttpServer h = new HttpServer((q, r) -> r.json(Json.map("ok", true)), 4);
                int port = h.start(0);
                yes(heard(InetAddress.getByName("127.0.0.1"), port), "本机也连不上");
                int n = 0;
                for (NetworkInterface k : Collections.list(NetworkInterface.getNetworkInterfaces())) for (InetAddress a : Collections.list(k.getInetAddresses()))
                    if (k.isUp() && a instanceof Inet4Address && !a.isLoopbackAddress() && n++ < 3) yes(!heard(a, port), "局域网里也连得上");
                h.stop();
                yes(!heard(InetAddress.getByName("127.0.0.1"), port), "关掉了还连得上");
                eq(port, h.start(port));
                h.stop();
            });
        });

        SUITES.put("座舱不开端口", g -> {
            g.test("车机上的代码里没有人听端口。只有收环视画面的那一个，是车里录像程序往本机发的", () -> {
                Pattern open = Pattern.compile("\\bnew\\s+(HttpServer|ServerSocket|DatagramSocket|MulticastSocket)\\s*\\(|\\b(ServerSocketChannel|DatagramChannel|ServerSocketFactory)\\b");
                List<String> found = new ArrayList<>();
                int n = 0;
                for (String d : new String[]{"core/src", "droid/src", "car/src"}) try (Stream<Path> all = Files.walk(Path.of(d))) {
                    for (Path p : (Iterable<Path>) all.filter(x -> x.toString().endsWith(".java"))::iterator) {
                        n++;
                        for (Matcher m = open.matcher(Files.readString(p)); m.find(); ) found.add(p.getFileName() + " " + m.group().replaceAll("\\s+", " "));
                    }
                }
                yes(n > 60, "没有找全，只看了 " + n + " 个文件");
                Collections.sort(found);
                // HttpServer 是仿真器用的，谁也不去 new 它
                eq("[AroundFeed.java new DatagramSocket(, HttpServer.java new ServerSocket(]", found.toString());
            });
            g.test("以前打开过“手机调试”的，升上来也不会再开", () -> {
                File dir = tmp(), app = new File(dir, "app");
                int port;
                try (ServerSocket k = new ServerSocket(0)) { port = k.getLocalPort(); }
                yes(app.mkdirs(), "建不了文件夹");
                Files.writeString(new File(app, "settings.json").toPath(), Json.write(Json.map("debug", true, "port", port, "theme", "plain")));
                Sim s = new Sim(dir, UiTests.SCREENS);
                Cockpit c = s.start();
                c.onUi(() -> null);
                eq("plain", c.theme().id);
                Thread.sleep(300);
                yes(!heard(InetAddress.getByName("127.0.0.1"), port), "又在听 " + port);
                s.quit();
            });
        });
    }

    /** 轮播里有哪些，照先后 */
    private static String reel(Ride r) { return Json.arr(r.go("state").get("media")).stream().map(o -> Json.str(Json.obj(o), "name", "") + " " + Json.str(Json.obj(o), "kind", "")).collect(Collectors.joining(", ")); }
}
