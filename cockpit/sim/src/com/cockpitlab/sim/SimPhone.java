package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.HttpServer.Halt;
import com.cockpitlab.core.net.HttpServer.Req;
import com.cockpitlab.core.net.HttpServer.Res;
import com.cockpitlab.core.net.Pocket;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Map;

/** 电脑上的“手机”：网页和 {@link Pocket} 都是手机应用里那一份，连的是旁边那台仿真的车。只有本机能连。 */
final class SimPhone implements HttpServer.Handler, Pocket.Host {
    private final Sim car;
    private final Pocket pocket;
    private final File web;
    private final HttpServer http = new HttpServer(this, true, 64);
    private volatile CarClient known;
    private volatile boolean on;
    /** 页面要打开手机自己的哪一页，测试看它 */
    private volatile String opened = "";
    /** 手机自己的状况：有没有新版、日志发没发出去。/sim/facts 送什么就是什么，用来看弹窗 */
    private volatile Map<String, Object> facts = Json.map();
    private int port;

    SimPhone(Sim car, File web, File dir) {
        this.car = car;
        this.web = web;
        pocket = new Pocket(new Sim(dir, new ArrayList<>()).start(), this);
    }

    int start(int want) throws IOException { return port = http.start(want); }

    String url() { return "http://127.0.0.1:" + port + "/web/center.html?phone=1"; }

    @Override public CarClient car() { return on ? known : null; }

    @Override public Map<String, Object> link() { return Json.map("name", "仿真的坦克400", "text", on ? "已连接" : "没有连接"); }

    @Override public Object act(String act, Map<String, Object> m) {
        if (act.equals("open")) {
            opened = Json.str(m, "page", "");
            return Json.map("ok", true, "msg", "手机上会打开另一页");
        }
        if (act.equals("savePic")) return Json.map("ok", true, "msg", "已存到相册");
        return act.equals("update") || act.equals("tell") ? Json.map("ok", true) : null;
    }

    @Override public Map<String, Object> facts() {
        Map<String, Object> m = Json.map("opened", opened);
        m.putAll(facts);
        return m;
    }

    private void connect(boolean want) throws Exception {
        if (want && known == null) {
            Cockpit c = car.app();
            c.onUi(() -> { if (!c.debugOn()) c.debug(true); return null; });
            CarClient k = new CarClient("127.0.0.1", c.port(), null, null);
            k.pair(c.pairing.open(c.pf.up()), "仿真手机");
            known = k;
        }
        on = want;
        if (!want) pocket.rest();
    }

    @Override public void handle(Req q, Res r) throws Exception {
        String host = q.head.getOrDefault("host", ""), from = q.head.get("origin");
        if (!host.equals("127.0.0.1:" + port) && !host.equals("localhost:" + port) || from != null && !from.equals("http://" + host)) throw new Halt(403, "只给本机的仿真页面用");
        if (q.path.equals("/")) r.head(302, "text/plain", 0, "Location: /web/center.html?phone=1\r\n");
        else if (q.path.equals("/call")) r.bytes(200, "application/json; charset=utf-8", pocket.call(new String(q.bytes(), "UTF-8")).getBytes("UTF-8"));
        else if (q.path.equals("/sim/link")) { connect(Json.bool(q.json(), "on", false)); r.json(Json.map("ok", true)); }
        else if (q.path.equals("/sim/facts")) { facts = q.json(); r.json(Json.map("ok", true)); }
        else if (q.path.equals("/live")) live(q.qn("after", 0), r.stream("text/event-stream; charset=utf-8"));
        else if (q.path.startsWith("/web/")) {
            File f = new File(web, q.path.substring(5));
            if (q.path.contains("..") || !f.isFile()) throw new Halt(404, "没有这个文件");
            r.bytes(200, WebSim.type(f.getName()), Files.readAllBytes(f.toPath()));
        } else thing(q, r);
    }

    /** 图片、视频、车型：手机里的，或者从车上要的。只认 Range: bytes=N- */
    private void thing(Req q, Res r) throws IOException, Halt {
        String range = q.head.getOrDefault("range", "");
        Pocket.Got g = pocket.file(java.net.URLDecoder.decode(q.path, "UTF-8"), range.matches("bytes=\\d+-.*") ? Long.parseLong(range.substring(6, range.indexOf('-'))) : 0);
        if (g == null) throw new Halt(404, "没有这个文件");
        try (java.io.InputStream in = g.in) {
            r.head(range.isEmpty() ? 200 : 206, g.type, g.total - g.from, "Accept-Ranges: bytes\r\n" + (range.isEmpty() ? "" : "Content-Range: bytes " + g.from + "-" + (g.total - 1) + "/" + g.total + "\r\n"));
            in.transferTo(r.raw());
        }
    }

    private void live(long after, OutputStream o) throws Exception {
        for (long beat = 0; ; ) {
            String s = pocket.pull(after);
            if (!s.isEmpty()) after = (long) Json.num(Json.parseObj(s), "seq", 0);
            else if (System.nanoTime() - beat < 1_000_000_000L) { Thread.sleep(15); continue; }
            beat = System.nanoTime();
            o.write((s.isEmpty() ? ":\n\n" : "data: " + s + "\n\n").getBytes("UTF-8"));
            o.flush();
        }
    }
}
