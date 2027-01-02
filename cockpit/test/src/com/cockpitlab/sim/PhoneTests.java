package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.net.PhoneSide;
import com.cockpitlab.core.sig.Sig;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.cockpitlab.sim.T.*;

/** 手机能让座舱做什么：只有写明的几样，别的不放行。看摄像头在 ShowTests */
final class PhoneTests {
    /** 一台车，和手机说话的那一头 */
    private static final class Ride {
        final Sim s = UiTests.sim();
        final Cockpit c = s.app();
        final PhoneSide phone = new PhoneSide(c);
        final PageApi car = new PageApi(c);

        Ride() throws Exception { }
        Map<String, Object> ask(Object... kv) { return Json.parseObj(phone.call(Json.write(Json.map(kv)))); }
        Map<String, Object> find(String root, String path, long size) { return Json.parseObj(phone.find(root, path, size)); }
        /** 拒绝的话 */
        String no(Object... kv) { return Json.str(ask(kv), "error", ""); }
        Map<String, Object> out(int i) { return Json.obj(Json.arr(ask("act", "state").get("outs")).get(i)); }
        void carDoes(Object... kv) { eq(null, Json.parseObj(car.call(Json.write(Json.map(kv)))).get("error")); }
    }

    /** 运行日志里的每一句 */
    static String log(Cockpit c) { StringBuilder b = new StringBuilder(); for (var l : c.box.after(0, 1000)) b.append(l.tag).append(' ').append(l.msg).append('\n'); return b.toString(); }

    static void add() {
        T.SUITES.put("手机能让座舱做的", g -> {
            g.test("白名单：中控页会做的事，没写明的手机一样也做不了；乱写的话不出异常", () -> {
                Ride r = new Ride();
                TreeSet<String> all = new TreeSet<>(List.of("pair", "camSet", "camLook", "camSeat", "camSee", "camHold", "takeCar", "save", "unknown", "", "State", "state "));
                for (String f : new String[]{"PageApi", "DebugApi"})
                    for (Matcher m = Pattern.compile("(?:act\\.equals\\(|case )\"(\\w+)\"").matcher(Files.readString(Path.of("core/src/com/cockpitlab/core/net/" + f + ".java"))); m.find(); ) all.add(m.group(1));
                yes(all.size() > 40, "没有找全：" + all);
                all.removeAll(List.of("state", "looks", "job", "project", "stop", "web", "steerHeat", "steerHeatDump", "files"));
                String was = Files.readString(new File(r.c.pf.dir(), "settings.json").toPath());
                for (String a : all) eq("手机上不能做这个", r.no("act", a, "on", true, "id", "0", "set", Json.map("remote", false), "do", "open"));
                eq(was, Files.readString(new File(r.c.pf.dir(), "settings.json").toPath()));
                for (String q : new String[]{"", "{", "[]", "null", "{}", "{\"act\":5}", "{\"act\":null}", "{\"act\":\"web\"}", "{\"act\":\"web\",\"set\":[]}", "{\"act\":\"web\",\"set\":{\"speedMax\":1}}", "{\"act\":\"project\"}", "{\"act\":\"stop\",\"out\":\"link\"}", "{\"act\":\"files\"}", "{\"act\":\"files\",\"do\":\"delete\",\"paths\":5}"})
                    yes(!Json.str(Json.parseObj(r.phone.call(q)), "error", "").isEmpty(), q + " 没有回原因");
                r.s.quit();
            });

            g.test("状况只给手机用得着的几项，手机不看就不为它取数据", () -> {
                Ride r = new Ride();
                Map<String, Object> m = r.ask("act", "state");
                eq(List.of("outs", "set", "parked", "safe", "heat", "job", "cams"), List.copyOf(m.keySet()));
                eq(List.of("id", "name", "state", "left", "wait", "lock", "has", "sure"), List.copyOf(r.out(0).keySet()));
                eq("cluster 仪表 off -1 false true false", r.out(0).get("id") + " " + r.out(0).get("name") + " " + r.out(0).get("state") + " " + (int) Json.num(r.out(0), "left", -1) + " " + r.out(0).get("wait") + " " + r.out(0).get("has") + " " + r.out(0).get("sure"));
                eq("hud HUD", r.out(1).get("id") + " " + r.out(1).get("name"));
                eq(List.of("list", "hold", "remote"), List.copyOf(Json.obj(m.get("cams")).keySet()));
                // 环视没打开时一路也没有，说要去哪里打开；打开了是四路
                eq("[] 先在“影像”里打开“环视摄像头” true", Json.obj(m.get("cams")).get("list") + " " + Json.obj(m.get("cams")).get("hold") + " " + Json.obj(m.get("cams")).get("remote"));
                r.c.prefs.set("cams", Json.map("ring", true, "remote", false));
                m = Json.obj(r.ask("act", "state").get("cams"));
                eq(4, Json.arr(m.get("list")).size());
                eq(List.of("id", "name", "seat", "bad"), List.copyOf(Json.obj(Json.arr(m.get("list")).get(0)).keySet()));
                eq("q4 后 rear false", Json.obj(Json.arr(m.get("list")).get(0)).get("id") + " " + Json.obj(Json.arr(m.get("list")).get(0)).get("name") + " " + Json.obj(Json.arr(m.get("list")).get(0)).get("seat") + " " + m.get("remote"));
                yes(r.ask("act", "state").toString().length() < 1500, "太长了");
                r.s.quit();
            });

            g.test("投屏：没在车上确认过的不投，说要在车机上投；确认过的能投能收；锁住的说原因", () -> {
                Ride r = new Ride();
                r.c.onUi(() -> { r.c.foregroundOnly(false); return null; });
                Map<String, Object> m = r.ask("act", "project", "out", "cluster");
                eq("first", m.get("why"));
                yes(Json.str(m, "error", "").contains("在车机上投"), m.toString());
                // 手机自己说停好了、带上屏号，也不行
                eq("first", r.ask("act", "project", "out", "cluster", "display", 2, "parked", true).get("why"));
                eq("手机上不能做这个", r.no("act", "confirm", "out", "cluster"));
                eq("off", r.out(0).get("state"));
                r.c.onUi(() -> { r.c.project("cluster", r.c.target("cluster").id, true); return null; });
                r.c.guard.waiting("cluster", true);
                eq("trial true", r.out(0).get("state") + " " + r.out(0).get("wait"));
                r.c.guard.waiting("cluster", false);
                eq("trial false true", r.out(0).get("state") + " " + r.out(0).get("wait") + " " + (Json.num(r.out(0), "left", 0) > 10));
                r.c.onUi(() -> { r.c.confirm("cluster"); return null; });
                eq("on true", r.out(0).get("state") + " " + r.out(0).get("sure"));
                eq("busy", r.ask("act", "project", "out", "cluster").get("why"));
                eq(null, r.ask("act", "stop", "out", "cluster").get("error"));
                eq("off true", r.out(0).get("state") + " " + r.out(0).get("sure"));
                eq(null, r.ask("act", "project", "out", "cluster").get("error"));
                eq("on", r.out(0).get("state"));
                // 确认的是那一块屏，HUD 还是要在车上来
                eq("first", r.ask("act", "project", "out", "hud").get("why"));
                eq("没有这块屏", r.no("act", "project", "out", "link"));
                r.ask("act", "stop", "out", "cluster");
                r.c.onUi(() -> { r.c.guard.failed("cluster", "测试"); return null; });
                eq("locked", r.out(0).get("state"));
                yes(Json.str(r.out(0), "lock", "").contains("测试"), r.out(0).toString());
                yes(!r.no("act", "project", "out", "cluster").isEmpty() && r.out(0).get("state").equals("locked"), "锁住的还能投");
                r.s.quit();
            });

            g.test("换主题和模板：只收车机上有的，别的设置动不了；自己拼的那份要真的有", () -> {
                Ride r = new Ride();
                Map<String, Object> l = r.ask("act", "looks");
                eq(List.of("theme", "cluster", "hud"), List.copyOf(l.keySet()));
                // 样样都换得上
                for (String k : l.keySet()) for (Object o : Json.arr(l.get(k))) {
                    Object id = Json.obj(o).get("id");
                    if (id.equals("own")) continue;
                    eq(id, Json.obj(r.ask("act", "web", "set", Json.map(k, id)).get("set")).get(k));
                    eq(id, r.c.web().get(k));
                }
                eq(null, r.ask("act", "web", "set", Json.map("theme", "jade", "cluster", "")).get("error"));
                yes(log(r.c).contains("：改画面设置：theme=jade"), "日志里没写换成了哪个主题");
                eq("jade ", r.c.web().get("theme") + " " + r.c.web().get("cluster"));
                for (Object v : new Object[]{"没有的", "stock", 5, null, List.of("jade"), "JADE"}) eq("车机上没有这一种", r.no("act", "web", "set", Json.map("theme", v)));
                eq("手机上只能换主题和模板", r.no("act", "web", "set", Json.map("paint", "#17191b")));
                // 夹带的那一项不算数
                Object paint = r.c.web().get("paint");
                eq(null, r.ask("act", "web", "set", Json.map("theme", "cat", "paint", "#17191b")).get("error"));
                eq(paint, r.c.web().get("paint"));
                eq("{cluster=false, hud=false}", String.valueOf(Json.obj(r.ask("act", "state").get("set")).get("own")));
                for (String k : new String[]{"cluster", "hud"}) yes(r.no("act", "web", "set", Json.map(k, "own")).contains("还没有自己拼过"), k);
                r.s.quit();
            });

            g.test("方向盘加热：没给权限只说要去车机上给，不替人打开设置页；给了就和中控一样", () -> {
                Ride r = new Ride();
                r.c.live.alive(r.c.pf.up());
                r.c.feed(Sig.SPEED, 0, "QNX", 12);
                r.c.feedText(Sig.GEAR, "P", "QNX", 12);
                // 打得开设置页时，中控上点会说“已打开系统设置”，手机不能走到那一步
                for (String a : new String[]{"steerHeat", "steerHeatDump"}) {
                    Map<String, Object> m = r.ask("act", a, "on", true);
                    eq("a11y 要先在车机上打开“无障碍”", m.get("why") + " " + m.get("error"));
                }
                Map<String, Object> h = Json.obj(r.ask("act", "state").get("heat"));
                eq("null false", h.get("on") + " " + h.get("service"));
                r.s.machine.a11yReady = true;
                r.s.machine.onSteerHeat = finger -> { r.c.live.put("steerHeat", 1, r.c.pf.up()); return null; };
                eq(null, r.ask("act", "steerHeat", "on", true).get("error"));
                await("按完了", 5000, () -> { r.c.live.alive(r.c.pf.up()); r.s.machine.advance(60); return !Json.bool(Json.obj(r.ask("act", "state").get("heat")), "busy", true); });
                h = Json.obj(r.ask("act", "state").get("heat"));
                eq("true true 已打开", h.get("on") + " " + h.get("ok") + " " + h.get("msg"));
                r.c.feed(Sig.SPEED, 36, "QNX", 12);
                eq("moving", r.ask("act", "steerHeat", "on", false).get("why"));
                r.s.quit();
            });

            g.test("文件：只管车机存储和 U 盘，别的文件夹看不到也动不了", () -> {
                Ride r = new Ride();
                File sd = r.c.pf.disks().get(0).dir, usb = new File(r.s.machine.dir, "usb");
                yes(usb.mkdirs(), "建不了测试的 U 盘");
                Files.write(new File(usb, "歌.mp3").toPath(), NetTests.rnd(5000));
                r.s.machine.advance(5000);
                Map<String, Object> m = r.ask("act", "files", "do", "list", "root", "disk", "path", "");
                eq("[disk, usb-1234-ABCD]", Json.arr(m.get("roots")).stream().map(o -> Json.str(Json.obj(o), "id", "")).toList().toString());
                eq(null, r.ask("act", "files", "do", "mkdir", "root", "disk", "path", "旅行").get("error"));
                Files.write(new File(sd, "旅行/a.jpg").toPath(), NetTests.rnd(1000));
                eq("a.jpg", Json.obj(Json.arr(r.ask("act", "files", "do", "list", "root", "disk", "path", "旅行").get("items")).get(0)).get("name"));
                eq(1000, (int) Json.num(r.ask("act", "files", "do", "count", "root", "disk", "paths", List.of("旅行")), "bytes", 0));
                for (String bad : new String[]{"inbox", "shared", "media", "themes", "images", "captures", "logs", "app", "../disk"}) {
                    eq("手机上不能动这里", r.no("act", "files", "do", "list", "root", bad, "path", ""));
                    eq("手机上不能动这里", r.no("act", "files", "do", "delete", "root", bad, "paths", List.of("a")));
                    eq("手机上不能动这里", r.no("act", "files", "do", "copy", "root", "disk", "paths", List.of("旅行/a.jpg"), "toRoot", bad, "toPath", ""));
                    eq("手机上不能动这里", r.find(bad, "a", -1).get("error"));
                }
                for (String p : new String[]{"../x", "旅行/../../x", "..", "a\\..\\b", "a\u0000b"}) yes(!r.no("act", "files", "do", "list", "root", "disk", "path", p).isEmpty(), p);
                eq("复制了 1 个文件", Json.obj(r.ask("act", "files", "do", "copy", "root", "usb-1234-ABCD", "paths", List.of("歌.mp3"), "toRoot", "disk", "toPath", "旅行").get("job")).get("msg"));
                eq("删除了 2 个文件", Json.obj(r.ask("act", "files", "do", "delete", "root", "disk", "paths", List.of("旅行")).get("job")).get("msg"));
                eq("删除了 2 个文件", Json.obj(r.ask("act", "job").get("job")).get("msg"));
                // 文件叫什么，日志里都套着『』，上报的时候会抹掉
                String log = log(r.c), bare = log.replaceAll("『[^』]*』", "");
                yes(log.contains("手机 新建文件夹『旅行』") && !bare.contains("旅行") && !bare.contains("歌"), "文件名没有套起来：" + log);
                r.s.quit();
            });

            g.test("系统还没让看存储：说清楚要在车机上给权限，不是一句“没有这个文件夹：disk”", () -> {
                Ride r = new Ride();
                eq(null, r.ask("act", "files", "do", "list", "root", "disk", "path", "").get("error"));
                // 权限没给，平台一块存储也不报
                r.c.files.look = null;
                r.c.files.disks(List.of());
                String why = "车机端没有存储权限，请在车机上打开「鸣野」并允许";
                eq(why, r.no("act", "files", "do", "list", "root", "disk", "path", ""));
                eq(why, r.no("act", "files", "do", "count", "root", "disk", "paths", List.of("Download")));
                eq(why, r.find("disk", "a.jpg", -1).get("error"));
                eq(why, r.find("disk", "a.jpg", 5).get("error"));
                r.s.quit();
            });

            g.test("手机来取、来存：在哪、叫什么由核心定，出不了那个文件夹，不盖掉原来的", () -> {
                Ride r = new Ride();
                File sd = r.c.pf.disks().get(0).dir;
                yes(new File(sd, "旅行").mkdirs(), "建不了");
                Files.write(new File(sd, "旅行/a.jpg").toPath(), NetTests.rnd(1000));
                Map<String, Object> m = r.find("disk", "旅行/a.jpg", -1);
                eq(new File(sd, "旅行/a.jpg").getCanonicalPath() + " a.jpg 1000", new File(Json.str(m, "path", "")).getCanonicalPath() + " " + m.get("name") + " " + (int) Json.num(m, "size", 0));
                yes(Json.str(r.find("disk", "旅行", -1), "error", "").contains("文件夹"), "文件夹也给取");
                eq("没有这个文件了", r.find("disk", "旅行/b.jpg", -1).get("error"));
                for (String p : new String[]{"../settings.json", "旅行/../../x", "", "..", "a\u0000b"}) for (long n : new long[]{-1, 5}) yes(r.find("disk", p, n).get("path") == null, p + " " + n);
                m = r.find("disk", "旅行/b.jpg", 10);
                eq("b.jpg b.jpg.part", m.get("name") + " " + new File(Json.str(m, "part", "")).getName());
                yes(new File(Json.str(m, "part", "")).getParentFile().getCanonicalPath().equals(new File(sd, "旅行").getCanonicalPath()), m.toString());
                m = r.find("disk", "旅行/a.jpg", 10);
                eq("a (2).jpg", m.get("name"));
                eq("这个文件夹不在了", r.find("disk", "没有/b.jpg", 10).get("error"));
                eq("车机存储不够", r.find("disk", "旅行/b.jpg", Long.MAX_VALUE / 4).get("error"));
                new File(sd, "Android/data").mkdirs();
                yes(r.find("disk", "Android/data/y", 5).get("path") == null, "系统的文件夹也给写");
                eq(0, java.util.Objects.requireNonNull(new File(sd, "旅行").list((d, n) -> n.endsWith(".part"))).length);
                r.s.quit();
            });
        });
    }
}
