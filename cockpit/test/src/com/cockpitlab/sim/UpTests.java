package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.net.FileBox;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.theme.Theme;
import com.cockpitlab.core.up.Fetch;
import com.cockpitlab.core.up.Release;
import com.cockpitlab.core.up.Slots;
import com.cockpitlab.core.up.Updater;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static com.cockpitlab.sim.T.*;

/** 应用更新：查新版、下载、核对、换上、打不开就退回。网站是本机上假的，安装包是随便一段字节。 */
final class UpTests {
    /** 假的 GitHub 和假的国内镜像：接口、网页、存文件的地方都在这一个端口上 */
    static final class Site implements AutoCloseable {
        final HttpServer http;
        final String at, api, web, cdn;
        final List<String> asked = new CopyOnWriteArrayList<>();
        final Map<String, String> heads = new ConcurrentHashMap<>();
        volatile String version = "0.4.1", notes = "- 第一条\r\n- **第二条**，见[说明](https://x/y)\r\n\r\n**怎么用：** 车机装 `a.apk`";
        volatile byte[] body = NetTests.rnd(300000);
        /** 接口回什么：200 正常，别的是出错 */
        volatile int api403 = 200;
        /** 每次只给这么多字节就断开，0 是不断 */
        volatile int cut;
        /** 每次给一点就停一下，测取消用 */
        volatile int slow;
        volatile boolean noRange, noSha, wrongSha, away, noSide;
        /** 镜像上最新是哪一版，空的是还没有镜像；镜像上的文件，空的就和 GitHub 的一样 */
        volatile String copy = "";
        volatile byte[] other;
        /** GitHub 过这么久才回答 */
        volatile int late;

        Site() throws IOException {
            http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            at = "http://127.0.0.1:" + http.getAddress().getPort();
            api = at + "/repos/o/r";
            web = at + "/o/r";
            cdn = at + "/cdn/o/r/-";
            http.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
            http.createContext("/", this::answer);
            http.start();
        }

        Fetch net() {
            Fetch f = new Fetch(api, web, cdn);
            f.pauseMs = 40;
            f.retryMs = 400;
            f.patienceMs = 500;
            return f;
        }

        private Map<String, Object> asset(String app) throws IOException { return asset(app, version); }

        private Map<String, Object> asset(String app, String version) throws IOException {
            String sha = wrongSha ? "0".repeat(64) : sha(body);
            return Json.map("name", Release.file(app, version), "size", body.length, "url", api + "/releases/assets/" + app, "digest", noSha ? null : "sha256:" + sha, "sha256", sha, "state", "uploaded");
        }

        private void answer(HttpExchange x) throws IOException {
            String p = x.getRequestURI().getPath(), range = x.getRequestHeaders().getFirst("Range");
            asked.add(p + (range == null ? "" : " " + range));
            x.getRequestHeaders().forEach((k, v) -> heads.put(k.toLowerCase(), v.get(0)));
            try {
                // 仓库改过名：旧地址都转到新的，接口那边转到的是编号
                if (p.startsWith("/repos/o/old/")) { move(x, "/repositories/7" + p.substring(12)); return; }
                if (p.startsWith("/o/old/")) { move(x, "/o/r" + p.substring(6)); return; }
                if (p.startsWith("/repositories/7/")) p = "/repos/o/r" + p.substring(15);
                if (p.startsWith("/cdn/")) { mirror(x, p.substring(10), range); return; }
                if (late > 0 && p.contains("latest")) try { Thread.sleep(late); } catch (InterruptedException e) { return; }
                if (p.equals("/repos/o/r/releases/latest")) {
                    if (api403 != 200) { say(x, api403, "{\"message\":\"rate limit\"}"); return; }
                    say(x, 200, Json.write(Json.map("tag_name", "v" + version, "body", notes, "assets", List.of(asset("phone"), asset("car"), Json.map("name", "update.json", "size", 3)))));
                } else if (p.equals("/o/r/releases/latest/download/update.json")) {
                    if (noSide) { say(x, 404, "Not Found"); return; }
                    go(x, "/files/update.json");
                } else if (p.equals("/files/update.json")) say(x, 200, Json.write(Json.map("version", version, "notes", notes, "car", asset("car"), "phone", asset("phone"))));
                else if (p.startsWith("/repos/o/r/releases/assets/") && "application/octet-stream".equals(x.getRequestHeaders().getFirst("Accept"))) {
                    if (away) go(x, "https://example.com/evil.apk"); else go(x, "/files/a.apk");
                } else if (p.startsWith("/o/r/releases/download/v" + version + "/")) go(x, "/files/b.apk");
                else if (p.endsWith(".apk")) file(x, body, range);
                else say(x, 404, "没有");
            } finally { x.close(); }
        }

        /** 镜像上的，p 是 /releases/ 起的那一段。文件也要转一次才拿得到 */
        private void mirror(HttpExchange x, String p, String range) throws IOException {
            if (copy.isEmpty()) say(x, 404, "没有");
            else if (p.equals("/releases/latest/download/update.json")) say(x, 200, Json.write(Json.map("version", copy, "notes", "镜像上的说明", "car", asset("car", copy), "phone", asset("phone", copy))));
            else if (p.startsWith("/releases/download/v" + copy + "/")) go(x, "/cdn/o/r/-/store/" + p.substring(p.lastIndexOf('/') + 1));
            else if (p.startsWith("/store/")) file(x, other == null ? body : other, range);
            else say(x, 404, "没有");
        }

        private static void go(HttpExchange x, String to) throws IOException {
            x.getResponseHeaders().set("Location", to);
            x.sendResponseHeaders(302, -1);
        }

        private static void move(HttpExchange x, String to) throws IOException {
            x.getResponseHeaders().set("Location", to);
            x.sendResponseHeaders(301, -1);
        }

        private static void say(HttpExchange x, int code, String s) throws IOException {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(code, b.length);
            x.getResponseBody().write(b);
        }

        private void file(HttpExchange x, byte[] b, String range) throws IOException {
            int from = range == null || noRange ? 0 : Integer.parseInt(range.replaceAll("\\D+(\\d+)-.*", "$1"));
            if (from > 0) x.getResponseHeaders().set("Content-Range", "bytes " + from + "-" + (b.length - 1) + "/" + b.length);
            x.sendResponseHeaders(from > 0 ? 206 : 200, b.length - from);
            OutputStream o = x.getResponseBody();
            int n = cut > 0 ? Math.min(cut, b.length - from) : b.length - from;
            for (int i = 0; i < n; i += 20000) {
                o.write(b, from + i, Math.min(20000, n - i));
                o.flush();
                if (slow > 0) try { Thread.sleep(slow); } catch (InterruptedException e) { return; }
            }
        }

        long times(String part) { return asked.stream().filter(s -> s.contains(part)).count(); }
        @Override public void close() { http.stop(0); }
    }

    static String sha(byte[] b) throws IOException { return FileBox.sha256(new java.io.ByteArrayInputStream(b)); }

    /** 平台那一半，记下来都叫它做了什么 */
    static class Home implements Updater.Host {
        final Map<String, String> notes = new ConcurrentHashMap<>();
        final List<String> log = new CopyOnWriteArrayList<>(), used = new CopyOnWriteArrayList<>();
        final File dir;
        volatile String version = "0.4.0", bad, wait, answer = "";
        volatile Map<String, Object> story;
        volatile byte[] got;

        Home() throws IOException { dir = new File(tmp(), "update"); }
        @Override public String app() { return "car"; }
        @Override public String version() { return version; }
        @Override public File dir() { return dir; }
        @Override public String recall(String k) { return notes.getOrDefault(k, ""); }
        @Override public void keep(String k, String v) { notes.put(k, v); }
        @Override public String check(File f, Release r) { return bad; }
        @Override public String hold() { return wait; }
        @Override public String use(File f, Release r, CarClient.Progress p) throws Exception { got = Files.readAllBytes(f.toPath()); used.add(r.version); return answer; }
        @Override public Map<String, Object> story() { return story; }
        @Override public void heard() { story = null; }
        @Override public void log(String s, boolean bad) { log.add(s); }
    }

    private static String step(Updater u) { return Json.str(u.state(), "step", "?"); }
    private static void rest(Updater u) throws Exception { await("停下来，现在是 " + u.state(), 8000, () -> !List.of("find", "get").contains(step(u))); }

    private static Updater look(Home h, Site s, boolean byHand) throws Exception {
        Updater u = new Updater(h, s.net());
        u.look(byHand);
        rest(u);
        return u;
    }

    static void add() {
        SUITES.put("更新 查和下载", g -> {
            g.test("版本比大小", () -> {
                yes(Release.newer("0.4.1", "0.4.0"), "0.4.1 > 0.4.0");
                yes(Release.newer("0.10.0", "0.9.9"), "按数字比，不按字比");
                yes(Release.newer("1.0", "0.9.9") && Release.newer("0.4.0.1", "0.4.0"), "长短不一样");
                yes(!Release.newer("0.4.0", "0.4.0") && !Release.newer("0.4", "0.4.0") && !Release.newer("0.3.9", "0.4.0"), "一样的、旧的都不算");
            });
            g.test("查到新版，问一声；说明里没有排版符号", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    Map<String, Object> m = look(h, s, false).state();
                    eq(true, m.get("ask"));
                    eq("0.4.1", m.get("ver"));
                    eq("· 第一条\n· 第二条，见说明", m.get("notes"));
                    await("两边都问了", 3000, () -> new java.util.TreeSet<>(s.asked).size() > 1);
                    eq("[/cdn/o/r/-/releases/latest/download/update.json, /repos/o/r/releases/latest]", new java.util.TreeSet<>(s.asked).toString());
                    eq("app-update", s.heads.get("user-agent"));
                }
            });
            g.test("已经是最新的，自己查的不吭声，用户点的说一声", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    h.version = "0.4.1";
                    Updater u = look(h, s, false);
                    eq(false, u.state().get("ask"));
                    eq("", u.state().get("why"));
                    u.look(true);
                    rest(u);
                    eq("已经是最新版", u.state().get("why"));
                    eq(false, u.state().get("can"));
                }
            });
            g.test("以后再说、忽略此版本", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    Updater u = look(h, s, false);
                    u.act("later");
                    eq(false, u.state().get("ask"));
                    eq(true, u.state().get("can"));
                    // 应用没关，一小时内回来不再问，也不再查
                    u.look(false);
                    rest(u);
                    eq(false, u.state().get("ask"));
                    eq(1, s.times("repos"));
                    u = look(h, s, false);
                    eq(true, u.state().get("ask"));
                    u.act("skip");
                    u = look(h, s, false);
                    eq(false, u.state().get("ask"));
                    s.version = "0.4.2";
                    eq(true, look(h, s, false).state().get("ask"));
                    // 忽略过的，自己点检查还是给看
                    h.notes.put("skip", "0.4.2");
                    eq(true, look(h, s, true).state().get("ask"));
                    yes(!u.act("没有的"), "不认识的动作");
                }
            });
            g.test("界面还要知道：安装包多大、是不是忽略过、多久以前查的", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    Updater u = new Updater(h, s.net());
                    eq(-1, u.state().get("ago"));
                    eq(false, u.state().get("skip"));
                    yes(!u.state().containsKey("size"), "还没查到，不该有大小");
                    u.look(false);
                    rest(u);
                    eq(300000, u.state().get("size"));
                    eq(false, u.state().get("skip"));
                    double a = Json.num(u.state(), "ago", -1);
                    yes(a >= 0 && a < 8000, "刚查过，却说是 " + a + " 毫秒以前");
                    Thread.sleep(60);
                    yes(Json.num(u.state(), "ago", -1) >= a + 40, "时间不走");
                    u.act("skip");
                    eq(true, u.state().get("skip"));
                    eq("0.4.1", u.state().get("ver"));
                    // 关掉再打开，忽略过的还是忽略过的；自己点了检查就不算了
                    u = look(h, s, false);
                    eq(true, u.state().get("skip"));
                    u.act("look");
                    rest(u);
                    eq(false, u.state().get("skip"));
                    // 没查到的那次不算查过
                    s.api403 = 500;
                    s.noSide = true;
                    eq(-1, look(new Home(), s, true).state().get("ago"));
                    // 已经是最新的，没有什么好忽略的
                    s.api403 = 200;
                    h.version = "0.4.1";
                    h.notes.put("skip", "0.4.1");
                    eq(false, look(h, s, false).state().get("skip"));
                }
            });
            g.test("接口查得太勤被拒，改看 update.json", () -> {
                try (Site s = new Site()) {
                    s.api403 = 403;
                    Home h = new Home();
                    Updater u = look(h, s, false);
                    eq("0.4.1", u.state().get("ver"));
                    u.get();
                    await("换上", 8000, () -> h.used.size() == 1);
                    eq(sha(s.body), sha(h.got));
                    eq(0, s.times("assets"));
                    // 两边都不行：说接口那边的原因，它才说得清
                    s.noSide = true;
                    eq("GitHub 说查得太勤，过一小时再试", look(new Home(), s, true).state().get("why"));
                    Map<String, Object> q = look(new Home(), s, false).state();
                    eq("", q.get("why"));
                    eq("", q.get("step"));
                }
            });
            g.test("仓库改了名，记着旧地址的应用照样查得到、下得下来", () -> {
                try (Site s = new Site()) {
                    for (int side = 0; side < 2; side++) {
                        // 两条路都试：接口能查；接口不让查，改看 update.json
                        s.api403 = side == 0 ? 200 : 403;
                        Home h = new Home();
                        Fetch f = new Fetch(s.at + "/repos/o/old", s.at + "/o/old", s.cdn);
                        f.pauseMs = 40;
                        Updater u = new Updater(h, f);
                        u.look(false);
                        rest(u);
                        eq("0.4.1", u.state().get("ver"));
                        u.act("get");
                        await("换上", 8000, () -> h.used.size() == 1);
                        eq(sha(s.body), sha(h.got));
                    }
                }
            });
            g.test("没有网、回答是乱的、最新一版里没有安装包", () -> {
                Home h = new Home();
                Updater u = new Updater(h, new Fetch("http://127.0.0.1:1/x", "http://127.0.0.1:1/y", "http://127.0.0.1:1/z"));
                u.look(true);
                rest(u);
                eq("连不上更新的网站，换个网络再试", u.state().get("why"));
                eq("bad", step(u));
                u.act("ok");
                eq("", step(u));
                try (Site s = new Site()) {
                    s.version = "没有";
                    eq("最新的一版里没有找到安装包", look(h, s, true).state().get("why"));
                    s.version = "0.4.1/../../x";
                    eq("bad", step(look(h, s, true)));
                }
            });
            g.test("刚开机网络没好，过一会儿自己再查一次，只一次", () -> {
                try (Site s = new Site()) {
                    s.api403 = 500;
                    s.noSide = true;
                    Home h = new Home();
                    Updater u = look(h, s, false);
                    await("再查一次", 5000, () -> s.times("repos") == 2);
                    Thread.sleep(300);
                    eq(2, s.times("repos"));
                    s.api403 = 200;
                    u.look(false);
                    rest(u);
                    eq(true, u.state().get("ask"));
                }
            });
            g.test("下载断了接着下，下完核对，再换上", () -> {
                try (Site s = new Site()) {
                    s.cut = 70000;
                    Home h = new Home();
                    Updater u = look(h, s, false);
                    u.act("get");
                    await("换上，现在是 " + u.state(), 8000, () -> h.used.size() == 1);
                    eq(sha(s.body), sha(h.got));
                    yes(s.times("a.apk bytes=70000-") == 1 && s.times("a.apk bytes=280000-") == 1, "没有接着下：" + s.asked);
                    eq("use", step(u));
                }
            });
            g.test("对面不认断点，就从头下", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    h.dir.mkdirs();
                    Files.write(new File(h.dir, "cockpit-car-0.4.1.apk.part").toPath(), NetTests.rnd(1000));
                    Files.write(new File(h.dir, "cockpit-car-0.3.0.apk").toPath(), NetTests.rnd(10));
                    s.noRange = true;
                    Updater u = look(h, s, false);
                    u.act("get");
                    await("换上", 8000, () -> h.used.size() == 1);
                    eq(sha(s.body), sha(h.got));
                    yes(!new File(h.dir, "cockpit-car-0.3.0.apk").exists(), "旧的没删");
                }
            });
            g.test("内容不对的不用，半截文件也不留", () -> {
                try (Site s = new Site()) {
                    s.wrongSha = true;
                    Home h = new Home();
                    Updater u = look(h, s, false);
                    u.act("get");
                    rest(u);
                    eq("下载的文件不对，再试一次", u.state().get("why"));
                    eq(0, h.dir.list().length);
                    eq(0, h.used.size());
                    // 再试一次就好了
                    s.wrongSha = false;
                    u = look(h, s, true);
                    u.act("get");
                    await("换上", 8000, () -> h.used.size() == 1);
                }
            });
            g.test("一直下不动就停，不会没完没了；换着地址试", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    Updater u = look(h, s, false);
                    s.version = "0.4.9";
                    s.body = new byte[0];
                    u.act("get");
                    await("放弃", 8000, () -> step(u).equals("bad"));
                    yes(s.times("assets") == 2 && s.times("/cdn/o/r/-/releases/download/v0.4.1") == 2 && s.times("download/v0.4.1") == 4, "应该三个地址各试两次：" + s.asked);
                }
            });
            g.test("被转到别的网址就停", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    s.away = true;
                    Updater u = look(h, s, false);
                    u.act("get");
                    // 接口那条被拒，网页那条是好的
                    await("换上", 8000, () -> h.used.size() == 1);
                    Updater x = new Updater(h, new Fetch(s.at + "/none", s.web, s.cdn));
                    x.look(true);
                    rest(x);
                    eq("0.4.1", x.state().get("ver"));
                }
                // 只认这几家，名字像的不算；加密的才行
                Fetch f = new Fetch("https://api.github.com/repos/o/r", "https://github.com/o/r", "https://cnb.cool/o/r/-");
                java.lang.reflect.Method m = Fetch.class.getDeclaredMethod("ours", java.net.URL.class);
                m.setAccessible(true);
                for (String a : List.of("https://api.github.com/x", "https://github.com/x", "https://objects.githubusercontent.com/x", "https://cnb.cool/x", "https://asset.cnb.cool/x"))
                    eq(true, m.invoke(f, new java.net.URL(a)));
                for (String a : List.of("http://cnb.cool/x", "http://github.com/x", "https://evilcnb.cool/x", "https://cnb.cool.example.com/x", "https://example.com/cnb.cool", "https://github.com.example.com/x", "https://127.0.0.1/x"))
                    eq(false, m.invoke(f, new java.net.URL(a)));
            });
            g.test("先从国内镜像下载，断了接着下；镜像没有就走 GitHub", () -> {
                try (Site s = new Site()) {
                    s.copy = "0.4.1";
                    s.cut = 100000;
                    Home h = new Home();
                    Updater u = look(h, s, false);
                    eq("· 第一条\n· 第二条，见说明", u.state().get("notes"));
                    u.act("get");
                    await("换上", 8000, () -> h.used.size() == 1);
                    eq(sha(s.body), sha(h.got));
                    yes(s.times("/cdn/o/r/-/store/") == 3 && s.times("store/cockpit-car-0.4.1.apk bytes=200000-") == 1 && s.times("/files/") == 0 && s.times("assets") == 0, "都该从镜像下：" + s.asked);
                    // 镜像还没同步到这一版：版本听 GitHub 的，文件也从那里下
                    s.version = "0.4.2";
                    s.cut = 0;
                    s.asked.clear();
                    Home k = new Home();
                    u = look(k, s, false);
                    eq("0.4.2", u.state().get("ver"));
                    u.act("get");
                    await("换上", 8000, () -> k.used.size() == 1);
                    yes(s.times("/cdn/o/r/-/releases/download/v0.4.2/") == 1 && s.times("/files/a.apk") == 1, "该换到 GitHub：" + s.asked);
                }
            });
            g.test("GitHub 打不开、一直不回答，就看镜像上的", () -> {
                try (Site s = new Site()) {
                    s.copy = "0.4.1";
                    s.api403 = 500;
                    s.noSide = true;
                    Home h = new Home();
                    Updater u = look(h, s, true);
                    eq("0.4.1", u.state().get("ver"));
                    eq("镜像上的说明", u.state().get("notes"));
                    u.act("get");
                    await("换上", 8000, () -> h.used.size() == 1);
                    eq(sha(s.body), sha(h.got));
                    s.api403 = 200;
                    s.version = "0.4.2";
                    s.late = 3000;
                    long t = System.nanoTime();
                    eq("0.4.1", look(new Home(), s, true).state().get("ver"));
                    yes((System.nanoTime() - t) / 1000000 < 2000, "等得太久");
                    // 回答得慢一点的，还是等它
                    s.late = 200;
                    eq("0.4.2", look(new Home(), s, true).state().get("ver"));
                    // 两边都没有：说 GitHub 那边的原因
                    s.late = 0;
                    s.api403 = 429;
                    s.copy = "";
                    eq("GitHub 说查得太勤，过一小时再试", look(new Home(), s, true).state().get("why"));
                }
            });
            g.test("镜像上的文件不对，换一处从头下", () -> {
                try (Site s = new Site()) {
                    s.copy = "0.4.1";
                    for (int i = 0; i < 3; i++) {
                        // 大小一样内容不同；短一截；长一截
                        s.other = NetTests.rnd(300000 + new int[]{0, -5000, 5000}[i]);
                        s.other[1000] ^= 1;
                        s.asked.clear();
                        Home h = new Home();
                        Updater u = look(h, s, false);
                        u.act("get");
                        await("换上，现在是 " + u.state(), 8000, () -> h.used.size() == 1);
                        eq(sha(s.body), sha(h.got));
                        yes(s.times("/store/") == 1 && s.times("/files/a.apk") == 1, "镜像只试一次：" + s.asked);
                    }
                }
            });
            g.test("下载到一半停下，再点从断点接着", () -> {
                try (Site s = new Site()) {
                    s.slow = 60;
                    Home h = new Home();
                    Updater u = look(h, s, false);
                    u.act("get");
                    await("下了一些", 5000, () -> Json.num(u.state(), "done", 0) > 50000);
                    yes(u.busy(), "正在下载");
                    eq(300000, u.state().get("total"));
                    u.act("later");
                    await("停下", 3000, () -> step(u).isEmpty());
                    eq("", u.state().get("why"));
                    eq(false, u.state().get("ask"));
                    s.slow = 0;
                    await("线程结束", 3000, () -> !u.busy());
                    u.act("get");
                    await("换上", 8000, () -> h.used.size() == 1);
                    yes(s.asked.get(s.asked.size() - 1).contains("bytes="), "没有接着下：" + s.asked);
                    eq(sha(s.body), sha(h.got));
                }
            });
            g.test("核对没过的说清楚原因；要等的先等着，点了再换", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    h.bad = "安装包的签名不对";
                    Updater u = look(h, s, false);
                    u.act("get");
                    rest(u);
                    eq("安装包的签名不对", u.state().get("why"));
                    eq(0, h.dir.list().length);
                    h.bad = null;
                    h.wait = "停好车、挂 P 挡以后再换";
                    u.act("get");
                    await("等着", 8000, () -> step(u).equals("hold"));
                    eq("停好车、挂 P 挡以后再换", u.state().get("why"));
                    // 等着的时候不会自己又去查
                    long n = s.asked.size();
                    u.look(false);
                    u.act("go");
                    await("还在等", 3000, () -> step(u).equals("hold"));
                    eq(0, h.used.size());
                    h.wait = null;
                    await("线程结束", 3000, () -> !u.busy());
                    u.act("go");
                    await("换上", 5000, () -> h.used.size() == 1);
                    eq(n, s.asked.size());
                }
            });
            g.test("手机传来的包：抄一份再核对，原来那份还在", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    File f = new File(tmp(), "传来的.apk");
                    Files.write(f.toPath(), s.body);
                    Updater u = new Updater(h, s.net());
                    yes(u.take(f, "0.4.5"), "收下");
                    await("换上", 5000, () -> h.used.size() == 1);
                    eq("0.4.5", h.used.get(0));
                    eq("0.4.5", u.state().get("ver"));
                    yes(f.isFile(), "原来的没了");
                    eq(0, s.asked.size());
                }
            });
            g.test("送去车机的：等它换好，再说已更新", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    h.version = "";
                    Updater u = new Updater(h, s.net());
                    u.look(false);
                    rest(u);
                    eq(false, u.state().get("ask"));
                    h.version = "0.4.0";
                    eq(true, u.state().get("ask"));
                    h.answer = "车机正在换上";
                    u.act("get");
                    await("说了话", 5000, () -> step(u).equals("told"));
                    eq("车机正在换上", u.state().get("why"));
                    h.version = "0.4.1";
                    eq("0.4.1", u.state().get("did"));
                    eq("", step(u));
                    u.act("ok");
                    eq("", u.state().get("did"));
                }
            });
            g.test("换好以后说一声，只说一次", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    eq("", new Updater(h, s.net()).state().get("did"));
                    h.version = "0.4.1";
                    Updater u = new Updater(h, s.net());
                    eq("0.4.1", u.state().get("did"));
                    u.act("ok");
                    eq("", u.state().get("did"));
                    eq("", new Updater(h, s.net()).state().get("did"));
                }
            });
            g.test("打不开退回来的：告诉用户，那一版不再提醒", () -> {
                try (Site s = new Site()) {
                    Home h = new Home();
                    h.notes.put("ver", "0.3.9");
                    h.story = Json.map("back", "0.4.1", "why", "闪退");
                    Updater u = look(h, s, false);
                    eq("0.4.1", u.state().get("back"));
                    eq("", u.state().get("did"));
                    eq(false, u.state().get("ask"));
                    u.act("ok");
                    yes(h.story == null && !u.state().containsKey("back"), "看过了还在");
                    eq(false, look(h, s, false).state().get("ask"));
                    s.version = "0.4.2";
                    eq(true, look(h, s, false).state().get("ask"));
                }
            });
        });

        SUITES.put("更新 换版本和退回", g -> {
            final int[] n = {0};
            interface Put { void put(Slots s, int v, int running) throws IOException; }
            Put put = (s, v, running) -> {
                File f = new File(tmp(), "x.apk");
                Files.write(f.toPath(), NetTests.rnd(1000 + v + n[0]++));
                s.put(v, "0." + v, f, running);
            };
            g.test("没有换过，就跑装着的", () -> {
                File d = new File(tmp(), "run");
                eq(0, new Slots(d).pick(6, "a"));
                eq(0, new Slots(d).peek(6));
                yes(!d.exists(), "没换过就不该留东西");
            });
            g.test("换上新版，站稳，再换下一版", () -> {
                File d = new File(tmp(), "run");
                put.put(new Slots(d), 7, 6);
                eq(7, new Slots(d).pick(6, "a"));
                eq(7, new Slots(d).peek(6));
                yes(!new Slots(d).apk(7).canWrite(), "安卓 14 起，还能改的文件不让当代码跑");
                new Slots(d).opened(7);
                yes(new Slots(d).waiting(7), "在等界面");
                new Slots(d).shown(7);
                yes(!new Slots(d).waiting(7), "界面出来了");
                new Slots(d).steady(7);
                put.put(new Slots(d), 8, 7);
                yes(new Slots(d).apk(7).isFile(), "退路要留着");
                eq(8, new Slots(d).pick(6, "a"));
                new Slots(d).steady(8);
                new Slots(d).tidy();
                yes(!new Slots(d).apk(7).exists() && new Slots(d).apk(8).isFile(), "站稳了就清掉旧的");
                eq(8, new Slots(d).pick(6, "a"));
                eq(null, new Slots(d).story());
            });
            g.test("刚换上就闪退，退回上一份，说明原因", () -> {
                File d = new File(tmp(), "run");
                put.put(new Slots(d), 7, 6);
                new Slots(d).pick(6, "a");
                new Slots(d).steady(7);
                put.put(new Slots(d), 8, 7);
                eq(8, new Slots(d).pick(6, "a"));
                yes(new Slots(d).fell(8, "闪退：空指针", 1200, 1000), "应该退回去");
                eq(7, new Slots(d).pick(6, "a"));
                eq("0.8", new Slots(d).story().get("back"));
                eq("闪退：空指针", new Slots(d).story().get("why"));
                new Slots(d).heard();
                eq(null, new Slots(d).story());
                // 从装着的换上去的，就退回装着的
                d = new File(tmp(), "run");
                put.put(new Slots(d), 7, 6);
                new Slots(d).pick(6, "a");
                new Slots(d).fell(7, "x", 1, 1);
                eq(0, new Slots(d).pick(6, "a"));
                new Slots(d).tidy();
                yes(!new Slots(d).apk(7).exists(), "不用的要清掉");
            });
            g.test("用了一阵子再闪退，不算新版的错；接连三次起不来才退", () -> {
                File d = new File(tmp(), "run");
                put.put(new Slots(d), 7, 6);
                new Slots(d).pick(6, "a");
                yes(!new Slots(d).fell(7, "x", 11 * 60000, 1), "跑了十一分钟才闪退");
                new Slots(d).steady(7);
                yes(!new Slots(d).fell(7, "x", 60000, 1), "站稳以后，跑了一分钟才闪退");
                long t = 100L * 60000;
                yes(!new Slots(d).fell(7, "x", 3000, t), "第一次");
                yes(!new Slots(d).fell(7, "x", 3000, t + 60000), "第二次");
                yes(!new Slots(d).fell(7, "x", 3000, t + 30 * 60000), "隔了半小时，重新数");
                yes(!new Slots(d).fell(7, "x", 3000, t + 31 * 60000), "第二次");
                eq(7, new Slots(d).pick(6, "a"));
                yes(new Slots(d).fell(7, "x", 3000, t + 32 * 60000), "第三次");
                eq(0, new Slots(d).pick(6, "a"));
            });
            g.test("界面一直出不来，开三次就退；画出来过就重新数", () -> {
                File d = new File(tmp(), "run");
                put.put(new Slots(d), 7, 6);
                for (int i = 0; i < 2; i++) { eq(7, new Slots(d).pick(6, "a")); new Slots(d).opened(7); }
                new Slots(d).shown(7);
                for (int i = 0; i < 3; i++) { eq(7, new Slots(d).pick(6, "a")); new Slots(d).alive(7); new Slots(d).opened(7); }
                eq(0, new Slots(d).pick(6, "a"));
                eq("试了几次都没有打开", new Slots(d).story().get("why"));
            });
            g.test("一起来就没了，连闪退都抓不到，六次就退", () -> {
                File d = new File(tmp(), "run");
                put.put(new Slots(d), 7, 6);
                for (int i = 0; i < 6; i++) eq(7, new Slots(d).pick(6, "a"));
                eq(0, new Slots(d).pick(6, "a"));
                // 每次都活过十秒的不算
                put.put(new Slots(d), 8, 6);
                for (int i = 0; i < 20; i++) { eq(8, new Slots(d).pick(6, "a")); new Slots(d).alive(8); }
            });
            g.test("用户又装了一次，以装的为准", () -> {
                File d = new File(tmp(), "run");
                put.put(new Slots(d), 9, 6);
                eq(9, new Slots(d).pick(6, "a"));
                new Slots(d).steady(9);
                eq(0, new Slots(d).pick(7, "b"));
                eq(0, new Slots(d).peek(7));
                new Slots(d).tidy();
                yes(!new Slots(d).apk(9).exists(), "不用的要清掉");
                // 之后照样能再换
                put.put(new Slots(d), 9, 7);
                eq(9, new Slots(d).pick(7, "b"));
                eq(9, new Slots(d).pick(7, "b"));
                // 装的比换上的还新，也以装的为准
                eq(0, new Slots(d).pick(9, "b"));
            });
            g.test("文件坏了、记录坏了，都能打开", () -> {
                File d = new File(tmp(), "run");
                put.put(new Slots(d), 7, 6);
                File f = new Slots(d).apk(7);
                f.setWritable(true);
                Files.write(f.toPath(), new byte[5]);
                eq(0, new Slots(d).peek(6));
                eq(0, new Slots(d).pick(6, "a"));
                eq("文件不完整", new Slots(d).story().get("why"));
                for (String s : new String[]{"", "{", "[]", "null", "{\"now\":5}", "{\"now\":{\"v\":\"x\"}}"}) {
                    Files.write(new File(d, "slots.json").toPath(), s.getBytes(StandardCharsets.UTF_8));
                    eq(0, new Slots(d).pick(6, "a"));
                }
                put.put(new Slots(d), 8, 6);
                eq(8, new Slots(d).pick(6, "a"));
            });
            g.test("放好了没来得及重启，又来一个更新的", () -> {
                File d = new File(tmp(), "run");
                put.put(new Slots(d), 7, 6);
                new Slots(d).pick(6, "a");
                new Slots(d).steady(7);
                put.put(new Slots(d), 8, 7);
                put.put(new Slots(d), 9, 7);
                eq(9, new Slots(d).pick(6, "a"));
                new Slots(d).fell(9, "x", 1, 1);
                eq(7, new Slots(d).pick(6, "a"));
            });
        });

        SUITES.put("更新 和投屏一起", g -> {
            g.test("换新版前收回画面，重启后自己投回去", () -> {
                try (Site s = new Site()) {
                    Sim sim = UiTests.sim();
                    Cockpit c = sim.app();
                    c.onUi(() -> { c.auto(false); c.foregroundOnly(true); return null; });
                    for (String out : new String[]{Theme.CLUSTER, Theme.HUD}) c.onUi(() -> { c.project(out, c.target(out).id, true); c.confirm(out); return null; });
                    eq(2, sim.platform().windows().size());
                    c.onUi(() -> { c.handOver(); return null; });
                    eq(0, sim.platform().windows().size());
                    eq("busy", fails(Guard.Refused.class, () -> c.onUi(() -> { c.project(Theme.CLUSTER, c.target(Theme.CLUSTER).id, true); return null; })).code);
                    sim.quit();
                    sim.machine.install++;
                    Cockpit d = sim.start();
                    d.onUi(() -> { eq(0, sim.platform().windows().size()); d.onForeground(); return null; });
                    eq(2, sim.platform().windows().size());
                    // 关了“开机自动投屏”的只投这一次，之后开机不会自己亮；开着的（默认）每次都投
                    sim.quit();
                    Cockpit e = sim.start();
                    e.onUi(() -> { e.autoProject(); e.onForeground(); return null; });
                    eq(0, sim.platform().windows().size());
                    e.onUi(() -> { e.auto(true); return null; });
                    sim.quit();
                    Cockpit f = sim.start();
                    f.onUi(() -> { f.autoProject(); return null; });
                    eq(2, sim.platform().windows().size());
                    sim.quit();
                }
            });
            g.test("离开应用也留着画面的，不等界面打开就投；隔久了不投", () -> {
                Sim sim = UiTests.sim();
                Cockpit c = sim.app();
                c.onUi(() -> { c.foregroundOnly(false); c.project(Theme.CLUSTER, c.target(Theme.CLUSTER).id, true); c.confirm(Theme.CLUSTER); c.handOver(); return null; });
                sim.quit();
                sim.start();
                await("投回去", 3000, () -> sim.platform().windows().size() == 1);
                Cockpit d = sim.app();
                d.onUi(() -> { d.handOver(); return null; });
                sim.quit();
                sim.machine.advance(5 * 60000);
                Cockpit e = sim.start();
                e.onUi(() -> { e.onForeground(); return null; });
                eq(0, sim.platform().windows().size());
                sim.quit();
            });
            g.test("开着车不换，停好就能换；手机和中控页都看得到", () -> {
                try (Site s = new Site()) {
                    Sim sim = UiTests.sim();
                    Cockpit c = sim.app();
                    eq(null, Json.obj(c.onUi(c::state)).get("up"));
                    Home h = new Home() { @Override public String hold() { return c.holdUpdate(); } };
                    sim.machine.updates = new Updater(h, s.net());
                    com.cockpitlab.core.net.PageApi api = new com.cockpitlab.core.net.PageApi(c);
                    eq("0.4.0", Json.obj(Json.obj(c.onUi(c::state)).get("up")).get("now"));
                    c.feed(Sig.SPEED, 60, "测试", 10);
                    c.feedText(Sig.GEAR, "D", "测试", 10);
                    Json.parseObj(api.call("{\"act\":\"update\",\"do\":\"look\"}"));
                    await("查到", 5000, () -> Json.bool(up(api), "ask", false));
                    api.call("{\"act\":\"update\",\"do\":\"get\"}");
                    await("等停车", 5000, () -> { c.feed(Sig.SPEED, 60, "测试", 10); return Json.str(up(api), "step", "").equals("hold"); });
                    eq("停好车、挂 P 挡以后再换", up(api).get("why"));
                    c.feed(Sig.SPEED, 0, "测试", 10);
                    c.feedText(Sig.GEAR, "P", "测试", 10);
                    await("上一个线程结束", 3000, () -> !sim.machine.updates.busy());
                    api.call("{\"act\":\"update\",\"do\":\"go\"}");
                    await("换上", 5000, () -> h.used.size() == 1);
                    yes(Json.parseObj(api.call("{\"act\":\"update\",\"do\":\"没有\"}")).containsKey("error"), "不认识的动作要说");
                    sim.quit();
                }
            });
        });
    }

    private static Map<String, Object> up(com.cockpitlab.core.net.PageApi api) throws Exception { return Json.obj(Json.parseObj(api.call("{\"act\":\"state\"}")).get("up")); }
}
