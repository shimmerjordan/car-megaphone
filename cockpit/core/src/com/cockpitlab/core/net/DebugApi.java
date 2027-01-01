package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.HttpServer.Halt;
import com.cockpitlab.core.net.HttpServer.Req;
import com.cockpitlab.core.net.HttpServer.Res;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.theme.MediaBox;
import com.cockpitlab.core.theme.Theme;
import com.cockpitlab.core.theme.ThemeStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** 调试接口。除了打招呼和配对，其余都要口令。没有执行任意命令的接口。 */
public final class DebugApi implements HttpServer.Handler {
    private final Cockpit c;
    private PageApi page;

    public DebugApi(Cockpit c) { this.c = c; }

    /** 手机上的那一页找核心办事，和中控页走同一个入口。用到时才建：PageApi 自己也带着一个 DebugApi */
    private synchronized PageApi page() {
        if (page == null) {
            page = new PageApi(c);
            final Garage g = new Garage(c);
            page.extra(new PageApi.Extra() { @Override public Object act(String act, Map<String, Object> m) throws Exception { return g.act(act, m); } });
        }
        return page;
    }

    @Override public void handle(Req q, Res r) throws Exception {
        String at = q.method + " " + q.path;
        if (at.equals("GET /api/hello")) { r.json(c.hello()); return; }
        if (at.equals("POST /api/pair")) {
            Map<String, Object> m = q.json();
            String name = Json.str(m, "name", "手机");
            String token;
            try { token = c.pairing.pair(Json.str(m, "pin", ""), name, Json.str(m, "dev", ""), c.pf.up(), c.pf.wall()); }
            catch (Halt h) { c.box.warn("配对", q.peer.getHostAddress() + "：" + h.getMessage()); throw h; }
            c.box.step("配对", name + " 已配对（" + q.peer.getHostAddress() + "）");
            r.json(Json.map("token", token, "car", c.hello()));
            return;
        }
        String auth = q.head.get("authorization");
        String key = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null, who = c.pairing.who(key, c.pf.up());
        if (who == null) throw new Halt(401, "没有配对，或车机上已把这部手机移除");

        if (at.equals("GET /api/state")) {
            c.need(Needs.LOG, Needs.PHONE);
            r.json(c.onUi(new Callable<Object>() {
                @Override public Object call() { return c.state(); }
            }));
        }
        else if (at.equals("GET /api/logs")) logs(q, r);
        else if (at.equals("GET /api/shot")) shot(q, r);
        else if (at.equals("GET /api/cam")) c.cams.live(q, r, who);
        else if (at.equals("GET /api/peek")) {
            byte[] b = c.cams.glance(q.q("id", ""), 480, who);
            if (b == null) throw new Halt(404, "还没有画面");
            r.bytes(200, "image/jpeg", b);
        }
        else if (at.equals("GET /api/live")) live(q, r, key);
        else if (at.equals("POST /api/page")) {
            if (q.length > 512 * 1024) throw new Halt(413, "内容太大");
            r.bytes(200, "application/json; charset=utf-8", page().call(new String(q.bytes(), "UTF-8"), who).getBytes("UTF-8"));
        } else if (at.equals("GET /api/res")) {
            File f = PageFiles.find(c.pf.dir(), q.q("at", ""));
            if (f == null) throw new Halt(404, "没有这个文件");
            c.files.send(f, q, r);
        }
        else if (at.equals("GET /api/report")) r.json(report());
        else if (at.equals("GET /api/report.zip")) r.bytes(200, "application/zip", c.reports.zip(null));
        else if (at.equals("GET /api/files")) r.json(Json.map("items", c.files.list(q.q("root", ""), q.q("path", ""))));
        else if (at.equals("POST /api/files")) r.json(c.desk.act(q.json(), who));
        else if (at.equals("GET /api/stat")) {
            if (q.query.containsKey("need")) accept(q.q("root", ""), q.q("path", ""), q.qn("need", 0));
            r.json(q.q("root", "").equals("wrap") ? Json.map("exists", false) : c.files.stat(q.q("root", ""), q.q("path", "")));
        }
        else if (at.equals("GET /api/file")) c.files.send(c.files.resolve(q.q("root", ""), q.q("path", ""), false), q, r);
        else if (at.equals("PUT /api/file")) put(q, r, who);
        else if (at.equals("DELETE /api/file")) {
            c.files.delete(q.q("root", ""), q.q("path", ""));
            c.box.info("文件", who + " 删除了" + BlackBox.name(q.q("path", "")));
            reload(c, q.q("root", ""));
            r.json(Json.map("ok", true));
        } else if (at.equals("GET /api/capture")) r.json(c.cap.state());
        else if (at.equals("POST /api/capture")) capture(q.json(), r, who);
        else if (at.equals("POST /api/do")) act(q.json(), r, who);
    }

    /** 采集只读车上的东西，这里能让它做的也只有开始、走下一步、停、删自己存的包 */
    private void capture(Map<String, Object> m, Res r, String who) throws Exception {
        String what = Json.str(m, "do", ""), bad;
        if (what.equals("start")) {
            List<String> l = new ArrayList<String>();
            for (Object o : Json.arr(m.get("list"))) l.add(String.valueOf(o));
            final String mode = Json.str(m, "mode", "");
            final List<String> list = l;
            c.box.info("遥控", who + "：开始" + Capture.title(mode));
            c.rouse();
            bad = c.onUi(new Callable<String>() {
                @Override public String call() {
                    String s = c.cap.start(mode, list);
                    // 车上的人也要看得见采到哪一步了
                    if (s == null) { c.ui.go("capture"); c.pf.tools(true); }
                    return s;
                }
            });
        } else if (what.equals("note")) bad = c.cap.note(Json.str(m, "text", ""));
        else if (what.equals("forgive")) { c.cap.forgive(); bad = null; }
        else if (what.equals("delete")) {
            File f = c.files.resolve("captures", Json.str(m, "name", ""), false);
            bad = f.isFile() && c.cap.delete(f) ? null : "没有这个包";
        } else if (what.equals("tell")) {
            c.reports.act(Json.map("what", "采集", "text", Json.str(m, "text", ""), "pack", Json.str(m, "name", "")));
            bad = null;
        } else bad = c.cap.act(what);
        if (bad != null) throw new Halt(409, bad);
        r.json(c.cap.state());
    }

    /** 实时数据，一行一份，有变化就往外送，一秒最多二十几次。手机被移除、不让手机连了就停 */
    private void live(Req q, Res r, String key) throws Exception {
        long after = q.qn("after", 0), seen = c.pf.up();
        long[] at = {after, 0};
        java.io.OutputStream o = r.stream("application/x-ndjson; charset=utf-8");
        c.need(Needs.ALL, Needs.PHONE);
        while (true) {
            c.live.await(at[0], 1000);
            long now = c.pf.up();
            if (now - seen > 3000) {
                seen = now;
                if (c.pairing.who(key, now) == null) return;
                c.need(Needs.ALL, Needs.PHONE);
            }
            o.write((c.live.diff(at[0], now, at) + "\n").getBytes("UTF-8"));
            o.flush();
            Thread.sleep(40);
        }
    }

    private void logs(Req q, Res r) throws Exception {
        // 应用重启后序号从头开始，旧的序号要作废
        long after = c.run.equals(q.q("run", c.run)) ? q.qn("after", 0) : 0, end = c.pf.up() + Math.min(8000, q.qn("wait", 0));
        // 有新记录马上返回，没有就等一会儿，手机上看起来就是实时滚动
        while (c.box.lastSeq() <= after && c.pf.up() < end) Thread.sleep(120);
        List<Object> a = new ArrayList<Object>();
        for (BlackBox.Line l : c.box.after(after, (int) Math.max(1, Math.min(500, q.qn("limit", 200))))) a.add(l.toMap());
        r.json(Json.map("items", a, "seq", a.isEmpty() ? c.box.lastSeq() : ((Map<?, ?>) a.get(a.size() - 1)).get("seq"), "run", c.run));
    }

    private void shot(Req q, Res r) throws Exception {
        String s = q.q("screen", Theme.CLUSTER);
        if (!s.equals(Theme.CLUSTER) && !s.equals(Theme.HUD) && !s.equals(Theme.CENTER)) throw new Halt(400, "没有这块屏");
        boolean jpeg = !"png".equals(q.q("type", "jpg"));
        r.bytes(200, jpeg ? "image/jpeg" : "image/png", c.shot(s, (int) q.qn("w", 960), jpeg));
    }

    private Object report() throws Exception {
        return c.onUi(new Callable<Object>() {
            @Override public Object call() { return c.report(); }
        });
    }

    /** 发内容之前就能判断的拒绝理由都在这里 */
    private void accept(String root, String path, long size) throws Exception {
        if (root.equals("wrap")) {
            if (size > Garage.WRAP_MAX) throw new Halt(413, "图片太大，最多 " + (Garage.WRAP_MAX >> 20) + " MB");
            return;
        }
        if (root.equals("images") && !ThemeStore.okImage(path)) throw new Halt(400, "主题图片只收 png、jpg，文件名不能带路径");
        if (root.equals("media")) {
            String no = c.media.full(path, size);
            if (no != null) throw new Halt(size > MediaBox.MAX_BYTES ? 413 : 400, no);
        }
        if (root.equals("themes")) {
            if (!path.endsWith(".json") || !ThemeStore.okId(path.substring(0, path.length() - 5)))
                throw new Halt(400, "主题文件名只能用字母、数字、横线，以 .json 结尾");
            if (size > Theme.MAX_BYTES * 2L) throw new Halt(413, "主题文件太大");
        }
        c.files.check(root, path, size);
    }

    private void put(Req q, Res r, String who) throws Exception {
        String root = q.q("root", ""), path = q.q("path", "");
        accept(root, path, Math.max(0, q.qn("total", 0) - q.qn("offset", 0)));
        if (root.equals("themes")) {
            if (q.length > Theme.MAX_BYTES * 2L) throw new Halt(413, "主题文件太大");
            // 先整个读进来检查，坏主题不落盘
            String id = path.substring(0, path.length() - 5);
            final Theme t;
            try { t = Theme.fromJson(id, new String(q.bytes(), "UTF-8")); }
            catch (Json.ParseError e) { throw new Halt(400, "主题有误：" + e.getMessage()); }
            c.onUi(new Callable<Object>() {
                @Override public Object call() throws Exception {
                    c.themes.save(t);
                    if (c.theme().id.equals(t.id)) c.useTheme(t.id);
                    return null;
                }
            });
            c.box.step("主题", who + " 传来主题 " + t.name);
            r.json(Json.map("done", true, "id", t.id));
            return;
        }
        // 车衣不算文件，只有一张，直接换上
        if (root.equals("wrap")) {
            if (q.length > Garage.WRAP_MAX) throw new Halt(413, "图片太大");
            Garage.wrap(c, q.bytes());
            c.box.step("车衣", who + " 换了车衣");
            r.json(Json.map("done", true));
            return;
        }
        Map<String, Object> m = c.files.put(root, path, q.qn("offset", 0), q.qn("total", -1), q.q("sha", ""), "1".equals(q.q("replace", "0")), q.body, q.length);
        if (Json.bool(m, "done", false)) {
            c.box.step("文件", who + " 传来" + BlackBox.name(path) + "，" + size(q.qn("total", 0)));
            if (root.equals("media")) reload(c, "media");
        }
        r.json(m);
    }

    /** 主题、轮播的文件变了，画面要跟着变 */
    static void reload(final Cockpit c, String root) throws Exception {
        if (root.equals("media")) {
            c.onUi(new Callable<Object>() {
                @Override public Object call() { c.touchMedia(); return null; }
            });
            return;
        }
        if (!root.equals("themes")) return;
        c.onUi(new Callable<Object>() {
            @Override public Object call() {
                c.themes.reload();
                if (c.themes.find(c.theme().id) == null) c.useTheme("rings");
                return null;
            }
        });
    }

    public static String size(long n) {
        if (n < 1024) return n + " B";
        if (n < 1024 * 1024) return String.format("%.0f KB", n / 1024.0);
        return String.format("%.1f MB", n / 1048576.0);
    }

    private void act(final Map<String, Object> m, Res r, final String who) throws Exception {
        c.rouse();
        r.json(act(m, who));
    }

    /** 做一件事。手机和车上的网页画面都从这里走 */
    Object act(final Map<String, Object> m, final String who) throws Exception {
        final String act = Json.str(m, "act", ""), out = Json.str(m, "out", "");
        if (act.equals("install")) c.rouse();
        Object v = c.onUi(new Callable<Object>() {
            @Override public Object call() throws Exception {
                try { return run(m, act, out, who); }
                catch (Guard.Refused e) { throw new Halt(409, e.getMessage(), Json.map("why", e.code)); }
            }
        });
        return v == null ? Json.map("ok", true) : v;
    }

    /** 日志里给人看的名字 */
    private static String actName(String act) {
        String[] a = {"pick", "选屏", "project", "投屏", "confirm", "画面正常，保留", "stop", "停止", "restore", "恢复原厂", "unlock", "解除锁定", "demo", "切换数据", "scene", "换场景",
                "theme", "换主题", "qnxlink", "实车数据", "web", "改画面设置", "layoutSave", "存模板", "layoutDrop", "删模板", "fgonly", "仅前台投屏", "install", "安装", "update", "更新",
                "steerHeat", "方向盘加热", "steerHeatSettings", "打开无障碍设置", "steerHeatDump", "记下空调按钮",
                "mediaMove", "调整轮播顺序", "mediaDrop", "删除轮播媒体",
                "camSet", "改摄像头设置", "camSeat", "认摄像头", "camSure", "确认环视的位置", "camLook", "调摄像头画面", "camTry", "试一下转向小窗", "camAsk", "要摄像头权限", "camWindow", "要悬浮窗权限", "camAgain", "重新启用摄像头"};
        for (int i = 0; i < a.length; i += 2) if (a[i].equals(act)) return a[i + 1];
        return act;
    }

    private Object run(Map<String, Object> m, String act, String out, String who) throws Exception {
        if (!act.equals("tap") && !act.equals("sig")) c.box.info("遥控", who + "：" + actName(act) + (out.isEmpty() ? "" : "，" + Cockpit.label(out)));
        if (act.equals("pick")) c.pick(out, (int) Json.num(m, "display", -1));
        else if (act.equals("project")) c.project(out, (int) Json.num(m, "display", -1), Json.bool(m, "parked", false));
        else if (act.equals("confirm")) c.confirm(out);
        else if (act.equals("stop")) c.stopByHand(out, who + " 点了收回");
        else if (act.equals("restore")) c.restoreScreen(out);
        else if (act.equals("unlock")) c.unlock(out);
        else if (act.equals("demo")) c.demo(Json.bool(m, "on", false));
        else if (act.equals("scene")) { if (!c.demo.scene(Json.str(m, "id", ""), c.pf.up())) throw new Halt(400, "没有这个场景"); }
        else if (act.equals("sig")) {
            Sig s = Sig.of(Json.str(m, "key", ""));
            if (s == null) throw new Halt(400, "没有这个信号");
            if (!c.sig.isDemo()) throw new Halt(409, "先切到演示数据");
            c.demo.manual(s, m.get("v"), c.pf.up());
        } else if (act.equals("theme")) { if (!c.useTheme(Json.str(m, "id", ""))) throw new Halt(404, "没有这套主题"); }
        else if (act.equals("qnxlink")) c.qnxLink(Json.bool(m, "on", false));
        else if (act.equals("fgonly")) c.foregroundOnly(Json.bool(m, "on", true));
        else if (act.equals("web")) return c.web(Json.obj(m.get("set")));
        else if (act.equals("layoutSave")) {
            String bad = c.saveLayout(Json.str(m, "screen", ""), Json.str(m, "name", ""), m.get("layout"));
            if (!bad.isEmpty()) throw new Halt(400, bad);
            return Json.map("ok", true, "layouts", c.layouts());
        } else if (act.equals("layoutDrop")) {
            c.dropLayout(Json.str(m, "id", ""));
            return Json.map("ok", true, "layouts", c.layouts());
        }
        else if (act.equals("tap")) {
            float x = (float) Json.num(m, "x", 0), y = (float) Json.num(m, "y", 0);
            if (!c.pf.tap(x, y)) c.ui.remoteTap(x, y);
        } else if (act.equals("tools")) {
            if (!c.pf.tools(Json.bool(m, "on", true))) throw new Halt(409, "座舱工坊没有在车机上打开");
        }
        else if (act.equals("update")) {
            if (c.pf.updates() == null || !c.pf.updates().act(Json.str(m, "do", ""))) throw new Halt(400, "没有这个动作");
            return Json.map("ok", true, "up", c.update());
        }
        else if (act.equals("steerHeat")) return c.steerHeat.set(Json.bool(m, "on", true), who);
        else if (act.equals("steerHeatSettings")) return c.steerHeat.settings();
        else if (act.equals("steerHeatDump")) return c.steerHeat.dump();
        else if (act.equals("mediaMove")) {
            String n = Json.str(m, "name", "");
            int d = (int) Json.num(m, "dir", 0);
            if (c.media.move(n, d)) c.touchMedia();
            return Json.map("ok", true, "media", c.media.list());
        } else if (act.equals("mediaDrop")) {
            String n = Json.str(m, "name", "");
            if (!c.media.delete(n)) throw new Halt(404, "没有这个轮播文件");
            c.touchMedia();
            return Json.map("ok", true, "media", c.media.list());
        } else if (act.equals("install")) {
            File f = c.files.resolve(Json.str(m, "root", "inbox"), Json.str(m, "path", ""), false);
            if (!f.isFile() || !f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) throw new Halt(404, "没有这个安装包");
            if (Boolean.FALSE.equals(c.truth.parked(c.pf.up()))) throw new Halt(409, "先停好、挂 P 挡再装");
            String t = c.pf.install(f);
            c.box.step("安装", who + " 请求安装" + BlackBox.name(f.getName()) + "：" + t);
            return Json.map("ok", true, "msg", t);
        } else {
            Object v = c.cams.act(act, m, false);
            if (v == null) throw new Halt(400, "没有这个动作：" + act);
            return v;
        }
        return null;
    }
}
