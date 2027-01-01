package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.car.CarShelf;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.theme.Looks;
import com.cockpitlab.core.theme.MediaBox;
import com.cockpitlab.core.theme.Theme;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * 网页画面找核心办事的唯一入口：一句 JSON 进，一句 JSON 出。
 * 车机里由 WebView 的 Bridge 调，仿真器里由本机 HTTP 调，走的是同一段代码。
 */
public final class PageApi {
    /** 平台自己的事：选图片、车模、导航投屏。核心不认识的动作交给它，返回 null 表示它也不认识 */
    public interface Extra { Object act(String act, Map<String, Object> m) throws Exception; }

    private final Cockpit c;
    private final DebugApi api;
    private volatile Extra extra;

    public PageApi(Cockpit c) {
        this.c = c;
        api = new DebugApi(c);
    }

    public void extra(Extra e) { extra = e; }

    /** 任何线程可调用，不抛异常 */
    public String call(String json) { return call(json, null); }

    /** phone 是哪部手机要办的，中控页自己用时是 null */
    String call(final String json, final String phone) {
        return say(new Callable<Object>() {
            @Override public Object call() throws Exception {
                Map<String, Object> m = Json.parseObj(json);
                String act = Json.str(m, "act", "");
                // 让哪部手机连，只能在车里决定
                if (phone != null && act.equals("pair")) throw new HttpServer.Halt(403, "要在车机上操作");
                if (phone != null) {
                    c.need(Needs.ALL, Needs.PHONE);
                    // 只是看状况的不用等
                    if (!act.equals("state") && !act.equals("looks")) c.rouse();
                }
                return run(act, m, phone == null ? "中控" : phone, phone == null);
            }
        });
    }

    /** 办一件事，写成一句 JSON。出了错写成 {error}，不抛 */
    String say(Callable<Object> x) {
        Object r;
        try { r = x.call(); }
        catch (HttpServer.Halt e) {
            Map<String, Object> m = Json.map("error", e.getMessage());
            if (e.more != null) m.putAll(e.more);
            r = m;
        } catch (Exception e) {
            c.box.crash("页面操作", e);
            r = Json.map("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return Json.write(r);
    }

    Object run(final String act, final Map<String, Object> m, String who, boolean car) throws Exception {
        if (act.equals("state")) return c.onUi(new Callable<Object>() { @Override public Object call() { return state(); } });
        if (act.equals("source")) return c.onUi(new Callable<Object>() {
            @Override public Object call() {
                Cockpit.Src s = c.sources().get(Json.str(m, "name", ""));
                if (s != null && s.go != null) s.go.run();
                return state();
            }
        });
        if (act.equals("safeOff")) return c.onUi(new Callable<Object>() { @Override public Object call() { c.leaveSafe(); return state(); } });
        if (act.equals("auto")) return c.onUi(new Callable<Object>() { @Override public Object call() { c.auto(Json.bool(m, "on", false)); return state(); } });
        if (act.equals("bus")) return c.onUi(new Callable<Object>() { @Override public Object call() { c.bus(Json.bool(m, "on", true)); return state(); } });
        if (act.equals("bench")) return c.onUi(new Callable<Object>() {
            @Override public Object call() throws Exception {
                String why = c.bench(Json.bool(m, "on", false));
                if (!why.isEmpty()) throw new HttpServer.Halt(409, why);
                return state();
            }
        });
        if (act.equals("restoreAll")) return c.onUi(new Callable<Object>() {
            @Override public Object call() {
                for (Guard.Out o : c.guard.all()) if (!o.name.equals(Guard.LINK)) c.restoreScreen(o.name);
                return state();
            }
        });
        if (act.startsWith("cam")) return c.onUi(new Callable<Object>() {
            @Override public Object call() throws Exception {
                Object v = c.cams.act(act, m, car);
                if (v == null) throw new HttpServer.Halt(400, "没有这个动作：" + act);
                return v;
            }
        });
        if (act.equals("files")) return c.desk.act(m, who);
        if (act.equals("tell")) return c.reports.act(m);
        if (act.equals("spec")) return spec(m);
        if (act.equals("keys")) return c.onUi(new Callable<Object>() { @Override public Object call() { c.keys(Json.bool(m, "on", true)); return state(); } });
        // 有哪些主题、模板、颜色，名字都从这里来
        if (act.equals("looks")) return Looks.all();
        if (act.equals("pair")) return c.onUi(new Callable<Object>() { @Override public Object call() { return pair(Json.str(m, "do", ""), (int) Json.num(m, "i", -1)); } });
        if (act.equals("lrc")) { c.song.online(Json.bool(m, "on", false)); return Json.map("ok", true); }
        if (act.equals("demo") && m.containsKey("scene")) c.scene(Json.str(m, "scene", "drive"));
        Extra e = extra;
        Object v = e == null ? null : e.act(act, m);
        if (v == null) v = c.pf.page(act, m);
        return v != null ? v : api.act(m, who);
    }

    /** 车型配置：看有哪些、换一份、收下、分享，和每条规则听到过什么。要上网、读文件，不占界面线程 */
    private Object spec(Map<String, Object> m) throws Exception {
        final String what = Json.str(m, "do", "list"), id = Json.str(m, "id", "");
        final boolean on = Json.bool(m, "on", true);
        final CarShelf s = c.cars;
        try {
            if (what.equals("values")) return Json.map("id", c.car().id, "name", c.car().name, "now", c.pf.up(), "list", c.heard());
            if (what.equals("look")) return s.look(Json.str(m, "text", ""));
            if (what.equals("add")) return Json.map("id", s.add(Json.str(m, "text", "")));
            if (what.equals("find")) return Json.map("list", s.find());
            if (what.equals("take")) return Json.map("id", s.take(Json.str(m, "at", "")));
            if (what.equals("online")) return Json.map("list", s.online());
            if (what.equals("fetch")) return Json.map("id", s.fetch(id));
            if (what.equals("share")) return Json.map("file", s.share(Json.str(m, "name", "")));
            if (what.equals("drop")) s.drop(id);
            else if (what.equals("keep")) s.keep();
            else if (what.equals("use") || what.equals("say")) c.onUi(new Callable<Object>() {
                @Override public Object call() throws Exception { if (what.equals("use")) c.useCar(id); else c.sayCar(id, on); return null; }
            });
            else if (!what.equals("list")) throw new HttpServer.Halt(400, "没有这个动作：" + what);
        } catch (IOException e) { throw new HttpServer.Halt(409, e.getMessage()); }
        return s.list();
    }

    /** 连接手机。open 打开并给一个新配对码，close 收起配对码，drop 移除一部手机，off 不让手机再连，空的只看状况 */
    private Map<String, Object> pair(String what, int i) {
        long up = c.pf.up();
        if (what.equals("open")) {
            if (!c.debugOn()) c.debug(true);
            if (c.debugOn()) c.pairing.open(up);
        } else if (what.equals("close")) c.pairing.shut();
        else if (what.equals("off")) c.debug(false);
        else if (what.equals("drop")) {
            c.pairing.remove(i);
            c.cams.kick("车机上移除了这部手机");
        }
        List<Object> peers = new ArrayList<Object>();
        for (Object o : c.pairing.peers()) peers.add(Json.map("name", Json.str(Json.obj(o), "name", "手机"), "on", c.pairing.online(o, up)));
        String pin = c.pairing.pin(up);
        return Json.map("on", c.debugOn(), "why", c.debugError(), "pin", pin == null ? "" : pin, "left", c.pairing.left(up), "addr", Discovery.addresses(), "peers", peers);
    }

    /** 中控首页要显示的全部状况 */
    private Map<String, Object> state() {
        List<Object> outs = new ArrayList<Object>(), scr = new ArrayList<Object>(), src = new ArrayList<Object>();
        for (Guard.Out o : c.guard.all()) {
            if (o.name.equals(Guard.LINK)) continue;
            Platform.Screen p = c.target(o.name);
            outs.add(Json.map("id", o.name, "name", Theme.screenName(o.name), "state", o.state, "left", c.guard.trialLeft(o.name), "wait", c.guard.waiting(o.name), "lock", o.lockReason,
                    "pick", p == null ? -1 : p.id, "trusted", p != null && c.guard.trusted(o.name, p.sign())));
        }
        for (Platform.Screen s : c.pf.screens()) if (!s.main) scr.add(Json.map("id", s.id, "name", s.name, "w", s.w, "h", s.h));
        for (Map.Entry<String, Cockpit.Src> e : c.sources().entrySet())
            src.add(Json.map("name", e.getKey(), "state", e.getValue().state, "action", e.getValue().action));
        Map<String, Object> r = Json.map("version", c.pf.version(), "outs", outs, "screens", scr, "sources", src, "demo", c.sig.isDemo(), "qnx", c.qnxOn(), "bus", c.busOn(), "keys", c.keysOn(), "spec", c.cars.brief(),
                "parked", c.truth.parked(c.pf.up()), "auto", c.autoEnabled(), "held", c.held(), "safe", c.guard.safeMode(), "fgOnly", c.foregroundOnly(), "capture", c.cap.phase(), "say", Arrays.asList(c.ui.said()), "wall", c.wallNote(), "bench", c.benchFacts(), "set", c.web(), "hudSeen", c.live.get("hudFw") != null, "layouts", c.layouts(), "media", c.media.list(), "mediaMax", MediaBox.MAX_BYTES, "steerHeat", c.steerHeat.state(), "cams", c.cams.state(), "job", c.desk.state(), "tell", c.reports.state(),
                "song", Json.map("online", c.song.online(), "asked", c.song.asked()), "up", c.update());
        Extra e = extra;
        // 平台自己的状况：用哪种画法，能不能用系统的选图
        try {
            r.putAll(Json.obj(c.pf.page("facts", r)));
            if (e != null) r.putAll(Json.obj(e.act("facts", r)));
        } catch (Exception x) { c.box.crash("页面操作", x); }
        return r;
    }
}
