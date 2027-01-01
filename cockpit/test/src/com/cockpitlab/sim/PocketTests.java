package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.net.Garage;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.Pocket;
import com.cockpitlab.core.sig.Sig;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static com.cockpitlab.sim.T.*;

/** 手机上的那一页：没连车机时先改在手机里，连上再送过去；连着时直接改车上的。 */
final class PocketTests {
    static final class Phone implements Pocket.Host {
        volatile CarClient car;
        final Sim s;
        final Pocket p;

        Phone() throws Exception {
            s = new Sim(tmp(), new ArrayList<>());
            p = new Pocket(s.start(), this);
        }

        @Override public CarClient car() { return car; }
        @Override public Map<String, Object> link() { return Json.map("name", "我的车", "text", "说一句"); }
        @Override public Object act(String act, Map<String, Object> m) { return act.equals("open") ? Json.map("page", m.get("page")) : null; }
        @Override public Map<String, Object> facts() { return Json.map("version", "手机的版本"); }

        Map<String, Object> ask(String act, Object... kv) throws Exception {
            Map<String, Object> m = Json.map(kv);
            m.put("act", act);
            return Json.parseObj(p.call(Json.write(m)));
        }

        Map<String, Object> set(Object... kv) throws Exception { return ask("web", "set", Json.map(kv)); }
        Cockpit home() { return p.home; }
        void quit() { p.rest(); s.quit(); }
    }

    private static final String JPG = "/9j/4AAQSkZJRgABAQ==";

    private static Map<String, Object> layout() {
        return Json.map("name", "", "bg", "none", "items", List.of(Json.map("k", "speed", "x", 30, "y", 40, "w", 160, "h", 90, "a", 80, "f", 0)));
    }

    static void add() {
        SUITES.put("手机页面", g -> {
            g.test("没连车机：能换主题、改画面、存模板、放图片，记得改了哪几样", () -> {
                Phone f = new Phone();
                Map<String, Object> s = f.ask("state");
                eq(false, Json.obj(s.get("link")).get("on"));
                eq("我的车", Json.obj(s.get("link")).get("name"));
                eq("手机的版本", s.get("version"));
                eq("drive", Json.obj(s.get("set")).get("demo"));
                yes(!s.containsKey("unsent"), "还没改就说有没送的");
                eq("files", f.ask("open", "page", "files").get("page"));
                yes(Json.arr(f.ask("looks").get("theme")).size() > 5, "没有主题表");
                eq("cat", f.set("theme", "cat", "hudZoom", 1.1).get("theme"));
                f.ask("save", "kind", "photo", "at", 0, "last", true, "data", JPG);
                f.set("photo", "123");
                eq(true, f.ask("layoutSave", "screen", "hud", "name", "家里做的", "layout", layout()).get("ok"));
                f.ask("save", "kind", "media", "name", "a.jpg", "at", 0, "total", 13, "last", true, "data", JPG);
                s = f.ask("state");
                eq(List.of("仪表", "HUD", "自选背景", "1 个模板", "1 个图片或视频"), s.get("unsent"));
                // 办不成的不算改过
                yes(f.ask("save", "kind", "media", "name", "a.exe", "at", 0, "last", true, "data", JPG).containsKey("error"), "收了 exe");
                eq(5, Json.arr(f.ask("state").get("unsent")).size());
                f.ask("mediaDrop", "name", "a.jpg");
                f.ask("layoutDrop", "id", Json.obj(f.home().layouts().get(0)).get("id"));
                eq(List.of("仪表", "HUD", "自选背景"), f.ask("state").get("unsent"));
                yes(f.ask("unsent", "do", "send").containsKey("error"), "没连车机也说送了");
                f.ask("unsent", "do", "drop");
                yes(!f.ask("state").containsKey("unsent"), "说了不要还留着");
                f.quit();
            });
            g.test("连上以后问一声，点了才送：设置、模板、背景、车衣、图片都到车上", () -> {
                NetTests.Rig r = new NetTests.Rig().pair();
                Phone f = new Phone();
                f.set("theme", "cat", "hud", "own", "hudLayout", layout());
                f.ask("save", "kind", "photo", "at", 0, "last", true, "data", JPG);
                f.set("photo", "123");
                byte[] big = NetTests.rnd(600_000);
                big[0] = 'R'; big[1] = 'I'; big[8] = 'W'; big[9] = 'E';
                String b64 = Base64.getEncoder().encodeToString(big);
                f.ask("save", "kind", "wrap", "at", 0, "last", true, "data", b64);
                f.set("wrap", "456", "wrapSkin", "");
                f.ask("save", "kind", "media", "name", "路.mp4", "at", 0, "total", big.length, "last", true, "data", b64);
                f.ask("layoutSave", "screen", "hud", "name", "家里做的", "layout", layout());
                f.car = r.cli;
                Map<String, Object> s = f.ask("state");
                eq(true, Json.obj(s.get("link")).get("on"));
                eq("手机的版本", s.get("version"));
                eq("offroad", Json.obj(s.get("set")).get("theme"));
                yes(Json.arr(s.get("unsent")).size() >= 4, "没说有没送的：" + s.get("unsent"));
                // 没点之前车上的不动，手机里的也不能被车上的盖掉
                eq("offroad", r.c.web().get("theme"));
                eq("cat", f.home().web().get("theme"));
                f.ask("unsent", "do", "send");
                await("送完", 8000, () -> { Map<String, Object> q = f.ask("state"); return !q.containsKey("unsent") && !q.containsKey("sending"); });
                Map<String, Object> w = r.c.web();
                eq("cat", w.get("theme"));
                eq("own", w.get("hud"));
                eq(1, Json.arr(Json.obj(w.get("hudLayout")).get("items")).size());
                eq("123", w.get("photo"));
                eq("家里做的", Json.obj(r.c.layouts().get(0)).get("name"));
                eq(-1L, Files.mismatch(new File(Garage.dir(f.home()), "wrap").toPath(), new File(Garage.dir(r.c), "wrap").toPath()));
                eq(-1L, Files.mismatch(new File(Garage.dir(f.home()), "photo").toPath(), new File(Garage.dir(r.c), "photo").toPath()));
                eq(big.length, (int) new File(r.c.media.dir(), "路.mp4").length());
                f.quit();
                r.stop();
            });
            g.test("连着时改的直接到车上；断开以后手机里是车上最后的样子", () -> {
                NetTests.Rig r = new NetTests.Rig().pair();
                Phone f = new Phone();
                f.car = r.cli;
                eq("jade", f.set("theme", "jade").get("theme"));
                eq("jade", r.c.web().get("theme"));
                f.ask("save", "kind", "photo", "at", 0, "last", true, "data", JPG);
                f.set("photo", "77");
                r.c.saveLayout("hud", "车上的", layout());
                f.ask("state");
                eq("jade", f.home().web().get("theme"));
                eq("77", f.home().web().get("photo"));
                yes(new File(Garage.dir(f.home()), "photo").length() > 5, "背景没抄下来");
                eq("车上的", Json.obj(f.home().layouts().get(0)).get("name"));
                f.ask("save", "kind", "media", "name", "b.jpg", "at", 0, "total", 4, "last", true, "data", Base64.getEncoder().encodeToString(new byte[]{(byte) 0xff, (byte) 0xd8, 1, 2}));
                eq(1, r.c.media.list().size());
                eq(0, f.home().media.list().size());
                Pocket.Got x = f.p.file("/media/b.jpg", 2);
                eq("image/jpeg", x.type);
                eq(2L, x.from);
                eq(4L, x.total);
                eq(1, x.in.read());
                x.in.close();
                eq(null, f.p.file("/media/没有.jpg", 0));
                eq(null, f.p.file("/../settings.json", 0));
                Pocket.Got[] cam = {null};
                await("摄像头的小图", 4000, () -> (cam[0] = f.p.file("/cam/1", 0)) != null);
                eq("image/jpeg", cam[0].type);
                eq(0xff, cam[0].in.read());
                cam[0].in.close();
                eq(null, f.p.file("/cam/9", 0));
                f.car = null;
                Map<String, Object> s = f.ask("state");
                eq(false, Json.obj(s.get("link")).get("on"));
                eq("jade", Json.obj(s.get("set")).get("theme"));
                yes(!s.containsKey("unsent"), "车上的样子被当成手机上改的");
                eq(null, f.p.file("/media/b.jpg", 0));
                yes(f.p.file("/photo", 0) != null, "断开以后背景没了");
                // 车机重启的那几秒：连接还没发觉断了，也不能写着“已连接”
                r.stop();
                f.car = r.cli;
                Map<String, Object> l = Json.obj(f.ask("state").get("link"));
                eq(false, l.get("on"));
                eq("正在重连", l.get("text"));
                f.quit();
            });
            g.test("能做的只有页面上那些：配对码要在车里看，乱写的动作说不认识", () -> {
                NetTests.Rig r = new NetTests.Rig().pair();
                Phone f = new Phone();
                f.car = r.cli;
                eq("要在车机上操作", f.ask("pair", "do", "open").get("error"));
                yes(f.ask("没有").containsKey("error"), "不认识的动作没说");
                CarClient no = new CarClient("127.0.0.1", r.port, "0".repeat(48), null);
                eq(401, NetTests.code(() -> no.text("/api/page", "{\"act\":\"state\"}", 5000)));
                eq(401, NetTests.code(() -> no.open("/api/live?after=0", 3000)));
                eq(401, NetTests.code(() -> no.part("/api/res?at=/photo", 0)));
                f.quit();
                r.stop();
            });
            g.test("使用声明、使用引导看没看过，手机和车机各记各的", () -> {
                NetTests.Rig r = new NetTests.Rig().pair();
                r.c.prefs.set("noticed", r.c.pf.version());
                r.c.prefs.set("guided", true);
                Phone f = new Phone();
                f.car = r.cli;
                Map<String, Object> s = f.ask("state");
                eq(true, s.get("notice"));
                eq(false, s.get("guided"));
                f.ask("noticed");
                f.ask("guided");
                s = f.ask("state");
                eq(false, s.get("notice"));
                eq(true, s.get("guided"));
                r.c.prefs.set("guided", false);
                f.car = null;
                s = f.ask("state");
                eq(false, s.get("notice"));
                eq(true, s.get("guided"));
                eq(false, r.c.prefs.bool("guided", false));
                f.quit();
                r.stop();
            });
            g.test("车机的应用太旧：说要更新，手机上照样能改", () -> {
                HttpServer old = new HttpServer((q, x) -> { if (q.path.equals("/api/hello")) x.json(Json.map("app", "cockpitlab")); });
                int port = old.start(0);
                Phone f = new Phone();
                f.car = new CarClient("127.0.0.1", port, "x", null);
                Map<String, Object> l = Json.obj(f.ask("state").get("link"));
                eq(false, l.get("on"));
                eq(true, l.get("old"));
                eq("cat", f.set("theme", "cat").get("theme"));
                eq(List.of("仪表"), f.ask("state").get("unsent"));
                old.stop();
                f.quit();
            });
            g.test("实时数据一份不少地到手机；换页面、断线以后从头要全的；移除的手机收不到", () -> {
                NetTests.Rig r = new NetTests.Rig().pair();
                Phone f = new Phone();
                Map<String, Object> m = Json.parseObj(f.p.pull(0));
                eq("drive", Json.obj(m.get("set")).get("demo"));
                f.car = r.cli;
                String run = String.valueOf(m.get("run"));
                Map<String, Object> first = next(f, 0);
                yes(!run.equals(first.get("run")) && first.containsKey("clear") && first.containsKey("set"), "换到车上以后没有给全的");
                long seq = (long) Json.num(first, "seq", 0);
                double last = -1;
                for (int i = 1; i <= 40; i++) { r.c.feed(Sig.SPEED, i, "测试", 99); Thread.sleep(5); }
                long end = System.nanoTime() + 4_000_000_000L;
                while (last < 40 && System.nanoTime() < end) {
                    m = next(f, seq);
                    seq = (long) Json.num(m, "seq", 0);
                    List<Object> v = Json.arr(Json.obj(m.get("v")).get("speed"));
                    if (!v.isEmpty()) { double d = ((Number) v.get(0)).doubleValue(); yes(d > last, "倒着来了 " + last + " → " + d); last = d; }
                }
                near(40, last, 0);
                // 页面重新打开：又从 0 要，得给全的
                yes(next(f, 0).containsKey("clear"), "页面重开后没有给全的");
                r.c.pairing.remove(0);
                r.s.machine.advance(4000);
                await("停", 5000, () -> { r.c.feed(Sig.SPEED, 50 + System.nanoTime() % 30, "测试", 99); f.p.pull(seqOf(r)); return r.c.live.seq() > 0 && quiet(f, r); });
                f.quit();
                r.stop();
            });
        });
    }

    private static long seqOf(NetTests.Rig r) { return r.c.live.seq(); }

    /** 一秒里什么都没收到 */
    private static boolean quiet(Phone f, NetTests.Rig r) throws Exception {
        long end = System.nanoTime() + 1_000_000_000L;
        while (System.nanoTime() < end) { if (!f.p.pull(r.c.live.seq()).isEmpty()) return false; Thread.sleep(10); }
        return true;
    }

    private static Map<String, Object> next(Phone f, long after) throws Exception {
        long end = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < end) { String s = f.p.pull(after); if (!s.isEmpty()) return Json.parseObj(s); Thread.sleep(5); }
        throw new AssertionError("五秒没有数据");
    }
}
