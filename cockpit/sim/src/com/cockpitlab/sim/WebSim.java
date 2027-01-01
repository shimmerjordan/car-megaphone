package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.Garage;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.HttpServer.Halt;
import com.cockpitlab.core.net.HttpServer.Req;
import com.cockpitlab.core.net.HttpServer.Res;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.Live;
import com.cockpitlab.core.sig.BusFeed;
import com.cockpitlab.core.sig.Song;
import com.cockpitlab.core.theme.MediaBox;

import javax.imageio.ImageIO;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 浏览器里的仿真器。车、日志、应用核心都在这边跑，浏览器只画：
 * 三块屏用的就是车上那几个网页，原厂的几层由 sim.html 画在它们上面和下面。
 * 只有本机能连。
 */
public final class WebSim implements HttpServer.Handler {
    private final Sim sim;
    final VirtualCar car;
    private final FakeQnx qnx;
    private final File web, caps;
    private final HttpServer http = new HttpServer(this, true, 64);
    private volatile Cockpit known;
    private volatile PageApi api;
    private volatile Replay replay;
    /** 网页画面里正要着的摄像头，在界面线程上用 */
    private final List<String> slots = new ArrayList<>();
    private int port;
    /** 现在开着几个页面，最近一次有人用是什么时候 */
    private final java.util.concurrent.atomic.AtomicInteger open = new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean seen;
    private volatile long used = System.nanoTime();

    /** web 是网页目录；caps 是实车采集包解开后的目录，可以没有 */
    WebSim(Sim sim, FakeQnx qnx, File web, File caps) {
        this.sim = sim;
        this.qnx = qnx;
        this.web = web;
        this.caps = caps;
        car = new VirtualCar(qnx);
        if (sim.bus != null) sim.bus.car = car::bus;
        if (sim.keys != null) sim.keys.car = car::key;
        sim.machine.a11yReady = true;
        sim.machine.onSteerHeat = finger -> { car.heat(); return null; };
    }

    int start(int want) throws IOException {
        port = http.start(want);
        Thread t = new Thread(() -> {
            long last = System.nanoTime();
            while (true) {
                try { Thread.sleep(10); } catch (InterruptedException e) { return; }
                long now = System.nanoTime();
                double dt = Math.min(0.1, (now - last) / 1e9);
                last = now;
                try {
                    Cockpit c = sim.app();
                    synchronized (car) { if (replay == null) { car.step(dt); if (c != null) car.android(c); } }
                    sim.pump();
                } catch (RuntimeException e) { e.printStackTrace(); }
            }
        }, "sim-car");
        t.setDaemon(true);
        t.start();
        return port;
    }

    /** 打开过，现在页面全关了，而且关了有这么多秒 */
    boolean left(int sec) { return seen && open.get() == 0 && System.nanoTime() - used > sec * 1_000_000_000L; }

    String url() { return "http://127.0.0.1:" + port + "/web/sim.html"; }

    private PageApi api() throws Halt {
        Cockpit c = sim.app();
        if (c == null) throw new Halt(503, "应用没有在运行");
        if (c != known) { api = new PageApi(c); Garage g = new Garage(c, WebSim::small); api.extra((a, m) -> extra(c, g, a, m)); known = c; }
        return api;
    }

    /** 挑图片时看的小图。这边的 Java 不认识 webp，原样给 */
    private static byte[] small(File f, int w, int h) throws IOException {
        BufferedImage b = ImageIO.read(f);
        if (b == null) return Files.readAllBytes(f.toPath());
        double k = Math.min(1, Math.min(w / (double) b.getWidth(), h / (double) b.getHeight()));
        BufferedImage s = new BufferedImage(Math.max(1, (int) (b.getWidth() * k)), Math.max(1, (int) (b.getHeight() * k)), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = s.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(b, 0, 0, s.getWidth(), s.getHeight(), null);
        g.dispose();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(s, "jpg", o);
        return o.toByteArray();
    }

    /** 收下一张图片当背景或者车衣，收下一个文件轮着放。车上还会缩小、转正，这里原样存 */
    private static Object take(Cockpit c, File from, String act, boolean wrap) throws Exception {
        boolean media = act.equals("takeMedia");
        String ext = MediaBox.extOf(from.getName(), null), no = media ? c.media.full("a." + ext, from.length()) : null;
        if (no != null) throw new Halt(400, no);
        File to = media ? new File(c.media.dir(), c.media.uniqueName(from.getName(), ext)) : new File(Garage.dir(c), wrap ? "wrap" : "photo");
        to.getParentFile().mkdirs();
        Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (media) c.onUi(() -> { c.touchMedia(); return null; });
        else c.web(Json.map(wrap ? "wrap" : "photo", Long.toString(System.currentTimeMillis())));
        return Json.map("ok", true, "media", c.media.list());
    }

    /** 车机上由安卓做的事，这里意思一下 */
    private static Object extra(Cockpit c, Garage g, String act, Map<String, Object> m) throws Exception {
        return switch (act) {
            case "facts" -> Json.map("nav", Json.map("turn", "仿真：虚拟车一直在发转向信息"));
            case "mapAsk" -> { c.mapReady(true); yield Json.map("ok", true); }
            case "mapStop" -> { c.mapReady(false); yield Json.map("ok", true); }
            case "tools" -> throw new Halt(409, "采集和调试只在车机上有");
            case "takePhoto", "takeMedia" -> take(c, g.pick(m, act.equals("takeMedia")), act, Json.bool(m, "wrap", false));
            default -> g.act(act, m);
        };
    }

    // ------------------------------------------------------------ HTTP

    @Override public void handle(Req q, Res r) throws Exception {
        // 别的网站不能借浏览器的手来动它
        String host = q.head.getOrDefault("host", ""), from = q.head.get("origin");
        if (!host.equals("127.0.0.1:" + port) && !host.equals("localhost:" + port) || from != null && !from.equals("http://" + host)) throw new Halt(403, "只给本机的仿真页面用");
        String at = q.method + " " + q.path;
        used = System.nanoTime();
        switch (at) {
            case "GET /", "GET /favicon.ico" -> r.head(at.endsWith("/") ? 302 : 404, "text/plain", 0, "Location: /web/sim.html\r\n");
            case "GET /live" -> hold(() -> live(q.qn("after", 0), r.stream("text/event-stream; charset=utf-8")));
            case "GET /sim/live" -> hold(() -> truth(r.stream("text/event-stream; charset=utf-8")));
            // 不看车的页面也接一条，让这边知道还有人在用
            case "GET /sim/here" -> hold(() -> { OutputStream o = r.stream("text/event-stream; charset=utf-8"); while (true) { say(o, ":\n\n"); Thread.sleep(2000); } });
            case "GET /sim/hello" -> r.json(Json.map("sim", "tank400"));
            case "POST /call" -> r.bytes(200, "application/json; charset=utf-8", api().call(new String(q.bytes(), "UTF-8")).getBytes("UTF-8"));
            case "POST /sim/do" -> r.json(act(q.json()));
            case "GET /photo", "GET /wrap" -> file(r, new File(Garage.dir(app()), q.path.substring(1)));
            case "GET /cover" -> file(r, Song.coverFile(app().pf.dir()));
            default -> {
                if (!q.method.equals("GET")) return;
                if (q.path.startsWith("/web/")) asset(r, q.path.substring(5));
                // 中控那几页用的是鸣野的样式和字体。只有在这个仓库里开着才有
                else if (q.path.startsWith("/assets/ui/")) file(r, safe(new File(web, "../../car/assets/ui"), q.path.substring(11)));
                else if (q.path.startsWith("/cars/")) file(r, safe(Garage.dir(app()), q.path.substring(1)));
                else if (q.path.startsWith("/media/")) mediaFile(q, r, q.path.substring(7));
                else if (q.path.startsWith("/file/")) {
                    int i = q.path.indexOf('/', 6);
                    file(r, app().files.picture(q.path.substring(6, Math.max(6, i)), q.path.substring(i + 1)));
                }
                else if (q.path.startsWith("/cam/")) {
                    String id = q.path.substring(5), where = q.q("where", "");
                    // 环视的小窗、网页画面里的一块各有各的摆法，照它自己的来
                    byte[] b = where.startsWith("slot:") || id.startsWith("q") && !where.isEmpty() ? sim.platform().eyes.shot(where, 480) : app().cams.peek(id, 480);
                    if (b == null) throw new Halt(404, "还没有画面");
                    r.bytes(200, "image/jpeg", b);
                }
            }
        }
    }

    private interface Job { void run() throws Exception; }

    private void hold(Job j) throws Exception {
        seen = true;
        open.incrementAndGet();
        try { j.run(); } finally { used = System.nanoTime(); open.decrementAndGet(); }
    }

    private Cockpit app() throws Halt {
        Cockpit c = sim.app();
        if (c == null) throw new Halt(503, "应用没有在运行");
        return c;
    }

    private static File safe(File dir, String path) throws Halt {
        if (path.contains("..") || path.contains("\\") || path.contains(":")) throw new Halt(400, "路径不对");
        return new File(dir, path);
    }

    static String type(String n) {
        int k = n.lastIndexOf('.');
        return switch (k < 0 ? "" : n.substring(k + 1)) {
            case "html" -> "text/html; charset=utf-8";
            case "js" -> "text/javascript; charset=utf-8";
            case "css" -> "text/css; charset=utf-8";
            case "json" -> "application/json; charset=utf-8";
            case "webp" -> "image/webp";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "mp4", "m4v", "mov", "mkv" -> "video/mp4";
            case "webm" -> "video/webm";
            case "woff2" -> "font/woff2";
            default -> "application/octet-stream";
        };
    }

    private static void file(Res r, File f) throws IOException, Halt {
        if (!f.isFile()) throw new Halt(404, "没有这个文件");
        r.bytes(200, type(f.getName()), Files.readAllBytes(f.toPath()));
    }

    private void mediaFile(Req q, Res r, String raw) throws IOException, Halt {
        String name = URLDecoder.decode(raw, StandardCharsets.UTF_8);
        if (!MediaBox.okName(name)) throw new Halt(400, "媒体文件名不对");
        File f = new File(app().media.dir(), name);
        if (!f.isFile()) throw new Halt(404, "没有这个文件");
        long len = f.length(), from = 0, to = len - 1;
        boolean part = false;
        String range = q.head.get("range");
        if (range != null && range.startsWith("bytes=") && len > 0) {
            String spec = range.substring(6).trim();
            int comma = spec.indexOf(',');
            if (comma >= 0) spec = spec.substring(0, comma).trim();
            int dash = spec.indexOf('-');
            if (dash >= 0) {
                try {
                    String a = spec.substring(0, dash).trim(), b = spec.substring(dash + 1).trim();
                    if (!a.isEmpty()) {
                        from = Math.max(0, Long.parseLong(a));
                        to = b.isEmpty() ? len - 1 : Math.min(len - 1, Long.parseLong(b));
                        if (from <= to && from < len) part = true;
                    }
                } catch (NumberFormatException ignore) { }
            }
        }
        String mime = MediaBox.mimeOf(name);
        long count = part ? to - from + 1 : len;
        String extra = "Accept-Ranges: bytes\r\n" + (part ? "Content-Range: bytes " + from + "-" + to + "/" + len + "\r\n" : "");
        r.head(part ? 206 : 200, mime, count, extra);
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            raf.seek(from);
            byte[] buf = new byte[65536];
            long left = count;
            while (left > 0) {
                int n = raf.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) break;
                r.raw().write(buf, 0, n);
                left -= n;
            }
        }
    }

    private void asset(Res r, String path) throws IOException, Halt {
        file(r, safe(web, path));
    }

    /** 应用给画面的数据，有变化马上推。应用重启后自动接上新的 */
    private void live(long after, OutputStream out) throws IOException, InterruptedException {
        Live l = null;
        long told = 0, beat = System.nanoTime();
        while (true) {
            Cockpit c = sim.app();
            if (c == null) { Thread.sleep(50); if (System.nanoTime() - beat > 1e9) { beat = System.nanoTime(); say(out, ":\n\n"); } continue; }
            if (c.live != l) { if (l != null) after = 0; l = c.live; told = 0; }
            l.await(after, 15);
            long now = c.pf.up();
            String s = l.diff(after, now, told);
            if (s.isEmpty()) { if (System.nanoTime() - beat > 1e9) { beat = System.nanoTime(); say(out, ":\n\n"); } continue; }
            Map<String, Object> m = Json.parseObj(s);
            after = (long) Json.num(m, "seq", 0);
            told = (long) Math.max(Json.num(m, "link", 0), Json.num(m, "beat", 0));
            beat = System.nanoTime();
            say(out, "data: " + s + "\n\n");
            Thread.sleep(6);
        }
    }

    private static void say(OutputStream out, String s) throws IOException { out.write(s.getBytes("UTF-8")); out.flush(); }

    /** 虚拟车的真实状态和应用的窗口，给原厂那几层用 */
    private void truth(OutputStream out) throws IOException, InterruptedException {
        while (true) {
            Map<String, Object> m = car.truth();
            Cockpit c = sim.app();
            SimPlatform p = sim.platform();
            m.put("app", c != null);
            m.put("why", sim.status);
            m.put("windows", p == null || c == null ? List.of() : new ArrayList<Object>(new TreeMap<>(p.windows()).keySet()));
            List<Object> hidden = new ArrayList<>();
            if (p != null) p.windows().forEach((o, id) -> { if (sim.under.contains(id)) hidden.add(o); });
            m.put("hidden", hidden);
            m.put("jam", sim.machine.jammed());
            m.put("frozen", new ArrayList<Object>(sim.machine.frozen));
            m.put("logins", qnx.logins());
            List<Object> panes = new ArrayList<>();
            if (p != null && c != null) p.eyes.panes().forEach((w, x) -> panes.add(Json.map("where", w, "what", x.what, "cam", x.cam, "title", x.title, "x", x.x, "y", x.y, "w", x.w, "h", x.h)));
            m.put("panes", panes);
            m.put("said", p == null ? Map.of() : new TreeMap<String, Object>(p.eyes.said));
            Replay x = replay;
            if (x != null) m.put("replay", x.state());
            say(out, "data: " + Json.write(m) + "\n\n");
            Thread.sleep(33);
        }
    }

    private Object act(Map<String, Object> m) throws Exception {
        if (m.containsKey("set")) for (Map.Entry<String, Object> e : Json.obj(m.get("set")).entrySet()) if (e.getValue() instanceof Number n) car.set(e.getKey(), n.doubleValue());
        String d = Json.str(m, "do", "");
        switch (d) {
            case "scene" -> { stopReplay(); car.scene(Json.str(m, "id", "")); }
            case "route" -> { return VirtualCar.route(Json.str(m, "id", "")); }
            case "cut" -> car.cut(Json.bool(m, "on", true));
            case "drop" -> qnx.dropAll();
            case "wipe" -> qnx.wipe();
            case "crash" -> sim.crash("仿真：应用突然没了");
            case "reboot" -> sim.reboot("仿真：车机重启");
            case "jam" -> sim.machine.jam((int) Json.num(m, "display", -1));
            // 适配服务的毛病，写法见 FakeKeys.fault
            case "keys" -> keys(Json.str(m, "fault", ""));
            // 手指在小窗上拖、点
            case "paneMove" -> { if (sim.platform() != null) sim.platform().eyes.moved(Json.str(m, "where", ""), (int) Json.num(m, "x", 0), (int) Json.num(m, "y", 0)); }
            case "paneClose" -> { if (sim.platform() != null) sim.platform().eyes.closed(Json.str(m, "where", "")); }
            case "cam" -> place(Json.str(m, "out", ""), Json.arr(m.get("list")));
            // 副屏的画面报的情况，车上是 WebOut 收的
            case "stat" -> app().stat(Json.str(m, "out", ""), Json.obj(m.get("stat")));
            case "cams" -> {
                sim.machine.cams = Json.bool(m, "none", false) ? List.of() : SimEyes.FOUR;
                sim.machine.camAllowed = Json.bool(m, "allow", true);
                sim.machine.windowAllowed = Json.bool(m, "window", true);
                sim.machine.camBroken.clear();
                if (Json.bool(m, "broken", false)) sim.machine.camBroken.put("3", "被别的应用占着");
            }
            // 上报日志发到哪里：电脑上假的收件箱。不写就是不能直接发
            case "tell" -> sim.machine.tell = Json.str(m, "to", "").isEmpty() ? null : new com.cockpitlab.core.net.Tell(Json.str(m, "to", ""), "sim");
            case "caps" -> { return caps(); }
            case "replay" -> {
                stopReplay();
                String id = Json.str(m, "id", "");
                File f = null;
                // 只认列出来的
                for (Object o : caps()) if (id.equals(Json.str(Json.obj(o), "id", ""))) f = new File(new File(caps, id), "timeline.txt");
                if (f == null) throw new Halt(404, "没有这个采集");
                // 定位、导航、音乐、总线上的数都是虚拟车编的，重放时不能混进来
                bus("none");
                keys("none");
                synchronized (car) {
                    replay = new Replay(qnx, f, Json.num(m, "from", 0), (k, v, src) -> { Cockpit c = sim.app(); if (c != null) c.feed(k, v, src, 5); });
                    Cockpit c = sim.app();
                    if (c != null) { for (String s : VirtualCar.PHONE) c.dropSource(s); c.dropSource(BusFeed.SRC); }
                }
            }
            case "stopReplay" -> stopReplay();
            default -> { }
        }
        return Json.map("ok", true);
    }

    /** 副屏的网页画面里现在一共要哪几块摄像头。车上是 CamSlots 和 CarEyes 做的 */
    private void place(String out, List<Object> list) throws Exception {
        Cockpit c = app();
        String at = "slot:" + out + "/";
        c.onUi(() -> {
            List<String> old = new ArrayList<>(slots);
            for (Object o : list) {
                Map<String, Object> p = Json.obj(o);
                String s = at + Json.str(p, "slot", "");
                c.cams.spot(s, out.equals("hud") ? 3 : 2, Json.str(p, "seat", ""), Json.str(p, "view", ""), (int) Json.num(p, "w", 0), (int) Json.num(p, "h", 0));
                if (!old.remove(s)) slots.add(s);
            }
            for (String s : old) if (s.startsWith(at)) { c.cams.unspot(s); slots.remove(s); }
            return null;
        });
    }

    private void stopReplay() { Replay r = replay; replay = null; if (r != null) { r.stop = true; bus(""); keys(""); car.again(); } }

    /** 换一种毛病，马上重新接，不用等它自己再试 */
    private void bus(String how) {
        FakeBus b = sim.bus;
        Cockpit c = sim.app();
        if (b == null || b.frames.equals(how)) return;
        b.frames = b.signals = how;
        if (c != null) c.pf.runUi(() -> { if (c.busOn()) { c.bus.stop(); c.bus.start(); } });
    }

    private void keys(String fault) {
        FakeKeys k = sim.keys;
        Cockpit c = sim.app();
        if (k == null || k.fault.equals(fault)) return;
        k.fault = fault;
        if (c != null) c.pf.runUi(() -> { if (Boolean.TRUE.equals(c.keysOn())) { c.keys.stop(); c.keys.start(); } });
    }

    private List<Object> caps() {
        List<Object> l = new ArrayList<>();
        // 没录到车上日志的，时间线只有几行，不列
        File[] d = caps == null ? null : caps.listFiles(f -> new File(f, "timeline.txt").length() > 50000);
        if (d != null) for (File f : d) l.add(Json.map("id", f.getName(), "mb", new File(f, "timeline.txt").length() >> 20));
        return l;
    }
}
