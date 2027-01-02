package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer.Halt;

import java.util.Map;
import java.util.concurrent.Callable;

/** 投屏、换画面、方向盘加热这些动作真正做的地方。中控页和手机说的话都先进 PageApi，到这里照做。没有执行任意命令的动作。 */
public final class DebugApi {
    private final Cockpit c;

    DebugApi(Cockpit c) { this.c = c; }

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

    /** 做一件事。who 是写进日志的：中控，或者手机 */
    Object act(final Map<String, Object> m, final String who) throws Exception {
        final String act = Json.str(m, "act", ""), out = Json.str(m, "out", "");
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
        String[] a = {"pick", "选屏", "project", "投屏", "confirm", "画面正常，保留", "stop", "停止", "restore", "恢复原厂", "unlock", "解除锁定", "demo", "切换数据",
                "qnxlink", "实车数据", "layoutSave", "存模板", "layoutDrop", "删模板",
                "steerHeat", "方向盘加热", "steerHeatSettings", "打开无障碍设置", "steerHeatDump", "记下空调按钮",
                "mediaMove", "调整轮播顺序", "mediaDrop", "删除轮播媒体"};
        for (int i = 0; i < a.length; i += 2) if (a[i].equals(act)) return a[i + 1];
        return act;
    }

    /** 改画面的设置，日志里写明改了哪几项。中控和手机都走这里，在界面线程上 */
    static Map<String, Object> web(Cockpit c, Map<String, Object> set, String who) {
        Map<String, Object> was = c.web(), now = c.web(set);
        c.changes.add(who, set.keySet(), was, now, c.pf.up());
        return now;
    }

    private Object run(Map<String, Object> m, String act, String out, String who) throws Exception {
        if (act.equals("web")) return web(c, Json.obj(m.get("set")), who);
        c.changes.flush();
        c.box.info("遥控", who + "：" + actName(act) + (out.isEmpty() ? "" : "，" + Cockpit.label(out)));
        if (act.equals("pick")) c.pick(out, (int) Json.num(m, "display", -1));
        else if (act.equals("project")) c.project(out, (int) Json.num(m, "display", -1), Json.bool(m, "parked", false));
        else if (act.equals("confirm")) c.confirm(out);
        else if (act.equals("stop")) c.stopByHand(out, who + " 点了收回");
        else if (act.equals("restore")) c.restoreScreen(out);
        else if (act.equals("unlock")) c.unlock(out);
        else if (act.equals("demo")) c.demo(Json.bool(m, "on", false));
        else if (act.equals("qnxlink")) c.qnxLink(Json.bool(m, "on", false));
        else if (act.equals("layoutSave")) {
            String bad = c.saveLayout(Json.str(m, "screen", ""), Json.str(m, "name", ""), m.get("layout"));
            if (!bad.isEmpty()) throw new Halt(400, bad);
            return Json.map("ok", true, "layouts", c.layouts());
        } else if (act.equals("layoutDrop")) {
            c.dropLayout(Json.str(m, "id", ""));
            return Json.map("ok", true, "layouts", c.layouts());
        } else if (act.equals("tools")) {
            if (!c.pf.tools(Json.bool(m, "on", true))) throw new Halt(409, "座舱没有在车机上打开");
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
        } else throw new Halt(400, "没有这个动作：" + act);
        return null;
    }
}
