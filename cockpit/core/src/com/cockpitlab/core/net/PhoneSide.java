package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer.Halt;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.theme.Looks;
import com.cockpitlab.core.theme.Theme;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * 手机能让座舱做的事，就这里写着的几样，别的一律不放行。
 *
 * 手机的话是鸣野转过来的，它已经认过是哪部手机。这里只管三件事：哪些能做、能改哪几项、回话里留哪几样，真正做的时候和中控页走同一段代码。
 * 第一次投屏、给权限、摄像头的开关要在车上决定，所以不在里面。日志里只写“手机”，不写是谁的。
 */
public final class PhoneSide {
    private static final String WHO = "手机";
    /** 画面设置里手机能换的三项，和它们各有哪些可选，见 Looks */
    private static final String[] LOOKS = {"theme", "cluster", "hud"};

    private final Cockpit c;
    private final PageApi page;

    public PhoneSide(Cockpit c) {
        this.c = c;
        page = new PageApi(c);
    }

    /** 一句 JSON 进，一句 JSON 出。会等，不能在界面线程上，不抛异常 */
    public String call(final String json) {
        return page.say(new Callable<Object>() {
            @Override public Object call() throws Exception {
                Map<String, Object> m = Json.parseObj(json);
                return run(Json.str(m, "act", ""), m);
            }
        });
    }

    private Object run(String act, final Map<String, Object> m) throws Exception {
        if (act.equals("state")) {
            // 车停没停、方向盘加热开没开，都要看实车日志。别的手机用不着，不要
            c.need(Needs.LOG, Needs.PHONE);
            return c.onUi(new Callable<Object>() { @Override public Object call() { return state(); } });
        }
        if (act.equals("looks")) {
            Map<String, Object> all = Looks.all(), r = Json.map();
            for (String k : LOOKS) r.put(k, all.get(k));
            return r;
        }
        if (act.equals("job")) return Json.map("job", c.desk.state());
        if (act.equals("project")) return project(Json.str(m, "out", ""));
        if (act.equals("stop")) return page.run(act, Json.map("act", act, "out", out(Json.str(m, "out", ""))), WHO, false);
        if (act.equals("web")) return look(Json.obj(m.get("set")));
        if (act.equals("steerHeat") || act.equals("steerHeatDump")) {
            // 去系统设置里给权限要人坐在车上，手机只说一声，不替他把设置页打开
            if (!c.pf.steerHeatReady()) throw new Halt(409, "要先在车机上打开“无障碍”", Json.map("why", "a11y"));
            c.rouse();
            return page.run(act, Json.map("act", act, "on", Json.bool(m, "on", true)), WHO, false);
        }
        if (act.equals("files")) {
            own(Json.str(m, "root", ""));
            if (m.get("toRoot") != null) own(Json.str(m, "toRoot", ""));
            Map<String, Object> r;
            try { r = c.desk.act(m, WHO); } catch (Halt e) { throw blind(e); }
            if (r.get("roots") != null) r.put("roots", disks(Json.arr(r.get("roots"))));
            return r;
        }
        throw new Halt(403, "手机上不能做这个");
    }

    private static String out(String id) throws Halt {
        if (!id.equals(Theme.CLUSTER) && !id.equals(Theme.HUD)) throw new Halt(400, "没有这块屏");
        return id;
    }

    /** 投上。只投在车上确认过画面的屏，第一次得有人坐在车里看着 */
    private Object project(final String id) throws Exception {
        out(id);
        Platform.Screen s = c.onUi(new Callable<Platform.Screen>() {
            @Override public Platform.Screen call() throws Halt {
                Platform.Screen x = c.target(id);
                if (x == null) throw new Halt(409, "没找到" + Theme.screenName(id) + "的屏幕", Json.map("why", "gone"));
                if (!c.guard.trusted(id, x.sign())) throw new Halt(409, "第一次投要停好车，在车机上投，看清楚画面正常", Json.map("why", "first"));
                return x;
            }
        });
        return page.run("project", Json.map("act", "project", "out", id, "display", s.id), WHO, false);
    }

    /** 换主题、换模板。只收车机上有的；自己拼的那份要真的有 */
    private Object look(Map<String, Object> want) throws Exception {
        final Map<String, Object> set = Json.map(), all = Looks.all();
        for (String k : LOOKS) {
            if (!want.containsKey(k)) continue;
            Object v = want.get(k);
            boolean ok = false;
            for (Object o : Json.arr(all.get(k))) if (Json.obj(o).get("id").equals(v)) ok = true;
            if (!ok) throw new Halt(400, "车机上没有这一种");
            set.put(k, v);
        }
        if (set.isEmpty()) throw new Halt(403, "手机上只能换主题和模板");
        return c.onUi(new Callable<Object>() {
            @Override public Object call() throws Exception {
                Map<String, Object> w = c.web();
                if ("own".equals(set.get("cluster")) && w.get("clusterLayout") == null || "own".equals(set.get("hud")) && w.get("hudLayout") == null) throw new Halt(409, "还没有自己拼过，要在车机上拼");
                c.box.info("遥控", WHO + "：换主题和模板");
                return Json.map("ok", true, "set", set(c.web(set)));
            }
        });
    }

    private static Map<String, Object> set(Map<String, Object> w) {
        return Json.map("theme", w.get("theme"), "cluster", w.get("cluster"), "hud", w.get("hud"), "mid", w.get("hudMid"),
                "own", Json.map("cluster", w.get("clusterLayout") != null, "hud", w.get("hudLayout") != null));
    }

    /** 手机上那几页要显示的。在界面线程上 */
    private Map<String, Object> state() {
        List<Object> outs = new ArrayList<Object>(), l = new ArrayList<Object>();
        for (String id : new String[]{Theme.CLUSTER, Theme.HUD}) {
            Guard.Out o = c.guard.out(id);
            Platform.Screen s = c.target(id);
            outs.add(Json.map("id", id, "name", Theme.screenName(id), "state", o.state, "left", c.guard.trialLeft(id), "wait", c.guard.waiting(id), "lock", o.lockReason,
                    "has", s != null, "sure", s != null && c.guard.trusted(id, s.sign())));
        }
        Map<String, Object> q = c.cams.state();
        for (Object o : Json.arr(q.get("list"))) {
            Map<String, Object> x = Json.obj(o);
            l.add(Json.map("id", x.get("id"), "name", x.get("name"), "seat", x.get("seat"), "bad", x.get("bad")));
        }
        return Json.map("outs", outs, "set", set(c.web()), "parked", c.truth.parked(c.pf.up()), "safe", c.guard.safeMode(), "heat", c.steerHeat.state(), "job", c.desk.state(),
                "cams", Json.map("list", l, "hold", q.get("hold"), "remote", Json.obj(q.get("set")).get("remote")));
    }

    // ------------------------------------------------------------ 文件

    /** 手机只管整个车机存储和 U 盘。主题、轮播那几个文件夹有自己的规矩，在车机上管 */
    private static boolean disk(String root) { return root.equals("disk") || root.startsWith("usb"); }
    private static void own(String root) throws Halt { if (!root.isEmpty() && !disk(root)) throw new Halt(403, "手机上不能动这里"); }
    /** 整个存储没有登记，就是系统还没让看。core 里那句“没有这个文件夹：disk”手机上看不懂 */
    private Halt blind(Halt e) { return e.code == 404 && c.files.label("disk").equals("disk") ? new Halt(403, "车机端没有存储权限，请在车机上打开「鸣野」并允许") : e; }
    private static List<Object> disks(List<Object> all) {
        List<Object> l = new ArrayList<Object>();
        for (Object o : all) if (disk(Json.str(Json.obj(o), "id", ""))) l.add(o);
        return l;
    }

    /**
     * 手机要取、要存的那个文件在哪，不是说给手机听的：鸣野照着 path 去开，不自己拼。size 是要存多大，负的是来取。
     * 要存的先写进 part，收完了改名成 path。已经有同名的，path 里已经换了名字，从不覆盖。
     */
    public String find(final String root, final String path, final long size) {
        return page.say(new Callable<Object>() {
            @Override public Object call() throws Exception {
                if (!disk(root)) throw new Halt(403, "手机上不能动这里");
                try { c.files.resolve(root, "", false); } catch (Halt e) { throw blind(e); }
                if (size < 0) {
                    File f = c.files.resolve(root, path, false);
                    if (f.isDirectory()) throw new Halt(409, "文件夹不能整个取，进去一个一个取");
                    if (!f.isFile()) throw new Halt(404, "没有这个文件了");
                    if (!f.canRead()) throw new Halt(403, "系统不让读这个文件");
                    return Json.map("path", f.getPath(), "name", f.getName(), "size", f.length());
                }
                File f = c.files.resolve(root, path, true);
                if (!f.getParentFile().isDirectory()) throw new Halt(404, "这个文件夹不在了");
                if (f.exists()) f = FileDesk.free(f.getParentFile(), f.getName());
                c.files.room(root, size);
                return Json.map("path", f.getPath(), "name", f.getName(), "part", FileDesk.free(f.getParentFile(), f.getName() + ".part").getPath());
            }
        });
    }
}
