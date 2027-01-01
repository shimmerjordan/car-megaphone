package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.gfx.Painter;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.theme.Theme;
import com.cockpitlab.core.theme.Themes;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.cockpitlab.sim.T.*;

final class UiTests {
    static final List<Platform.Screen> SCREENS = List.of(
            new Platform.Screen(0, "中控", 2736, 980, 160, true, false),
            new Platform.Screen(2, "HDMI 屏幕", 1920, 720, 160, false, true),
            new Platform.Screen(3, "HDMI 屏幕", 480, 240, 160, false, true));

    private static Object box(String kind) { return Json.map("bg", "none", "items", List.of(Json.map("k", kind, "x", 100, "y", 100, "w", 400, "h", 200, "a", 70, "f", 20))); }

    static Sim sim() throws Exception {
        Sim s = new Sim(tmp(), SCREENS);
        s.start().onUi(() -> { s.app().carLink(true); return null; });
        s.feedOnce();
        return s;
    }

    /** 重画一次并返回画面上的文字 */
    static Probe look(Sim s) throws Exception {
        Cockpit c = s.app();
        return c.onUi(() -> {
            Probe p = new Probe();
            c.ui.draw(p, 2736, 980);
            eq(0, p.depth());
            return p;
        });
    }

    /** 点画面上写着这段字的地方 */
    static void tap(Sim s, String label) throws Exception { tap(s, label, 0); }

    static void tap(Sim s, String label, int nth) throws Exception {
        Probe p = look(s);
        List<Probe.Txt> hit = new ArrayList<>();
        for (Probe.Txt t : p.texts) if (t.s().equals(label)) hit.add(t);
        if (hit.isEmpty() && p.find(label) != null) hit.add(p.find(label));
        yes(hit.size() > nth, "画面上没有“" + label + "”，有：" + p.texts.stream().map(Probe.Txt::s).toList());
        Probe.Txt t = hit.get(nth);
        Cockpit c = s.app();
        c.onUi(() -> {
            c.ui.touch(0, t.x() + t.w() / 2, t.y());
            c.ui.touch(2, t.x() + t.w() / 2, t.y());
            return null;
        });
    }

    static void sees(Sim s, String what) throws Exception {
        Probe p = look(s);
        yes(p.find(what) != null, "应看到“" + what + "”，有：" + p.texts.stream().map(Probe.Txt::s).toList());
    }

    static final int[][] SHAPES = {{2736, 980}, {2880, 948}, {2880, 1080}, {1920, 720}, {1920, 1080}, {2560, 1440}, {1280, 720}, {1920, 640}};

    /** 刚画完的这一页：能点的地方不出界、不重叠 */
    static void tidy(Cockpit c, int[] z, String p) {
        float k = Math.min(z[0] / 2736f, z[1] / 980f);
        List<float[]> h = c.ui.spots();
        for (int i = 0; i < h.size(); i++) {
            float[] a = h.get(i);
            float ax = a[0] / k, ay = a[1] / k;
            String at = z[0] + "×" + z[1] + " " + p + " 页 @" + ax + "," + ay + " " + a[2] + "×" + a[3];
            yes(ax - a[2] / 2 >= -1 && ax + a[2] / 2 <= z[0] / k + 1 && ay - a[3] / 2 >= -1 && ay + a[3] / 2 <= z[1] / k + 1, "出界 " + at);
            for (int j = i + 1; j < h.size(); j++) {
                float[] b = h.get(j);
                float ow = Math.min(ax + a[2] / 2, b[0] / k + b[2] / 2) - Math.max(ax - a[2] / 2, b[0] / k - b[2] / 2);
                float oh = Math.min(ay + a[3] / 2, b[1] / k + b[3] / 2) - Math.max(ay - a[3] / 2, b[1] / k - b[3] / 2);
                // 中控页整块屏可点，返回按钮叠在上面是有意的
                yes(ow <= 1 || oh <= 1 || p.equals("dash"), "重叠 " + at + " 和 " + b[0] / k + "," + b[1] / k + " " + b[2] + "×" + b[3]);
            }
        }
    }

    static String state(Sim s, String out) { return s.app().guard.out(out).state; }

    /** 离开应用、回到应用 */
    static void go(Cockpit c, boolean front) throws Exception {
        c.onUi(() -> { if (front) c.onForeground(); else c.onBackground(); return null; });
    }

    /** 开始取、不再取中控上的地图 */
    static void map(Cockpit c, boolean on) throws Exception {
        c.onUi(() -> { c.mapReady(on); return null; });
    }

    static void add() {
        SUITES.put("界面流程", g -> {
            g.test("从选屏、试投、确认到停止", () -> {
                Sim s = sim();
                sees(s, "先选一块屏");
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                // 电脑很忙时，保护标记可能一时存不进去，那就不投；车速隔得太久，还会先问停好没有。和人一样再点一次
                for (int i = 0; i < 3 && Guard.OFF.equals(state(s, "cluster")); i++) { Thread.sleep(500); tap(s, look(s).find("已停好，试投") != null ? "已停好，试投" : "试投 15 秒"); }
                eq(Guard.TRIAL, state(s, "cluster"));
                eq(2, s.platform().windows().get("cluster"));
                sees(s, "秒后自动收回");
                tap(s, "画面正常，保留");
                eq(Guard.ON, state(s, "cluster"));
                tap(s, "停止");
                yes(s.platform().windows().isEmpty(), "窗口没关");
                tap(s, "投到仪表");
                eq(Guard.ON, state(s, "cluster"));
                // 默认开机自动投，离开应用也留着；打开“离开时收回”才收
                yes(s.app().autoEnabled() && !s.app().foregroundOnly(), "默认应为开机自动投、离开不收回");
                s.app().onUi(() -> { s.app().foregroundOnly(true); return null; });
                yes(s.app().env("hud").transparent && !s.app().env("cluster").transparent, "HUD 默认应为透明底，仪表默认不透明");
                s.app().onUi(() -> { s.app().onBackground(); return null; });
                eq(Guard.OFF, state(s, "cluster"));
                yes(s.platform().windows().isEmpty(), "退到后台后窗口没收回");
                // 未投屏时点“恢复原厂”也能主动清屏（清除可能残留的显存残影）
                tap(s, "恢复原厂");
                eq(2, s.machine.lastCleared);
                s.quit();
            });
            g.test("离开应用就收回，回来自动投回去", () -> {
                Sim s = sim();
                Cockpit c = s.app();
                c.onUi(() -> { c.foregroundOnly(true); return null; });
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                // 还没确认就离开：收回，回来也不自己投
                go(c, false);
                eq(Guard.OFF, state(s, "cluster"));
                go(c, true);
                eq(Guard.OFF, state(s, "cluster"));
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                go(c, false);
                yes(s.platform().windows().isEmpty(), "离开后没收回");
                go(c, true);
                eq(Guard.ON, state(s, "cluster"));
                eq(2, s.platform().windows().get("cluster"));
                // 离开以后又在手机上点了恢复原厂：回来不再投
                go(c, false);
                c.onUi(() -> { c.restoreScreen("cluster"); return null; });
                go(c, true);
                eq(Guard.OFF, state(s, "cluster"));
                s.quit();
            });
            g.test("投着地图时离开应用不收回，地图停了才收回", () -> {
                Sim s = sim();
                Cockpit c = s.app();
                c.onUi(() -> { c.foregroundOnly(true); return null; });
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                c.web(Json.map("clusterNav", "turn", "hud", "clean"));
                map(c, true);
                go(c, false);
                eq(Guard.OFF, state(s, "cluster"));
                go(c, true);
                c.web(Json.map("clusterNav", "map"));
                go(c, false);
                eq(Guard.ON, state(s, "cluster"));
                map(c, false);
                eq(Guard.OFF, state(s, "cluster"));
                yes(c.foregroundOnly(), "车主的开关被改了");
                go(c, true);
                eq(Guard.ON, state(s, "cluster"));
                c.web(Json.map("clusterNav", "turn", "cluster", "own", "clusterLayout", box("map")));
                map(c, true);
                go(c, false);
                eq(Guard.ON, state(s, "cluster"));
                go(c, true);
                c.web(Json.map("clusterNav", "map", "clusterLayout", box("media")));
                go(c, false);
                eq(Guard.OFF, state(s, "cluster"));
                go(c, true);
                // 在应用里停掉地图，画面不动
                map(c, true);
                map(c, false);
                eq(Guard.ON, state(s, "cluster"));
                s.quit();
            });
            g.test("打开开机自动投屏，离开应用就不再收回", () -> {
                Sim s = sim();
                Cockpit c = s.app();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                c.onUi(() -> { c.auto(false); c.foregroundOnly(true); return null; });
                yes(c.foregroundOnly(), "没有打开离开就收回");
                c.onUi(() -> { c.auto(true); return null; });
                yes(!c.foregroundOnly(), "没有一起关掉");
                go(c, false);
                eq(Guard.ON, state(s, "cluster"));
                // 关掉自动投屏，不动另一个开关
                c.onUi(() -> { c.auto(false); return null; });
                yes(!c.foregroundOnly(), "关掉自动投屏时不该改它");
                s.quit();
            });
            g.test("没人确认时窗口真的会关", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                s.machine.advance(15000);
                await("窗口收回", 3000, () -> s.platform().windows().isEmpty() && state(s, "cluster").equals(Guard.OFF));
                sees(s, "没有确认，已自动收回");
                s.quit();
            });
            g.test("读不到车况时先问停好没有", () -> {
                Sim s = new Sim(tmp(), SCREENS);
                s.start();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                eq(Guard.OFF, state(s, "cluster"));
                sees(s, "车停好、挂 P 挡了吗");
                tap(s, "已停好，试投");
                eq(Guard.TRIAL, state(s, "cluster"));
                s.quit();
            });
            g.test("行驶中不能试投也不能编辑", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                s.set(Sig.SPEED, 40.0);
                s.set(Sig.GEAR, "D");
                s.feedOnce();
                tap(s, "试投 15 秒");
                eq(Guard.OFF, state(s, "cluster"));
                sees(s, "第一次试投要停好、挂 P 挡");
                tap(s, "编辑");
                s.feedOnce();
                sees(s, "行驶中不能编辑");
                s.quit();
            });
            g.test("演示数据骗不过停车判断", () -> {
                Sim s = sim();
                s.app().onUi(() -> { s.app().demo(true); return null; });
                await("演示数据出现", 2000, () -> s.app().sig.last(Sig.SPEED) != null);
                s.set(Sig.SPEED, 4.0);
                s.set(Sig.GEAR, "D");
                s.feedOnce();
                await("离开驻车即退出演示", 2000, () -> !s.app().sig.isDemo());
                eq("moving", fails(Guard.Refused.class, () -> s.app().onUi(() -> { s.app().project("cluster", 2, true); return null; })).code);
                s.set(Sig.SPEED, 30.0);
                s.feedOnce();
                await("跑起来自动退出演示", 2000, () -> !s.app().sig.isDemo());
                s.quit();
            });
            g.test("系统拒绝开窗会锁住并说明原因", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                s.machine.failOpen = true;
                tap(s, "试投 15 秒");
                eq(Guard.LOCKED, state(s, "cluster"));
                sees(s, "打开窗口失败");
                s.machine.failOpen = false;
                tap(s, "解除锁定");
                tap(s, "试投 15 秒");
                eq(Guard.TRIAL, state(s, "cluster"));
                s.quit();
            });
            g.test("投着的屏被拔掉", () -> {
                Sim s = sim();
                tap(s, "屏 3", 1);
                tap(s, "试投 15 秒");
                yes(state(s, "hud").equals(Guard.TRIAL), "HUD 没投出去");
                s.plug(3, false);
                await("自动停止", 3000, () -> state(s, "hud").equals(Guard.OFF));
                s.quit();
            });
            g.test("一块屏不取画面，只收回那一路", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                tap(s, "屏 3", 1);
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                s.machine.jam(2);
                Thread.sleep(1200);
                eq(Guard.ON, state(s, "cluster"));
                s.machine.advance(6000);
                await("仪表收回", 3000, () -> state(s, "cluster").equals(Guard.LOCKED));
                eq(Guard.ON, state(s, "hud"));
                eq(java.util.Map.of("hud", 3), s.platform().windows());
                yes(s.app().carOn(), "车辆接口不该断");
                sees(s, "没有取新画面");
                s.quit();
            });
            g.test("试投时车机重启，开机后锁住且不会自动再投", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                s.reboot("测试");
                yes(s.app() == null, "应用应该没了");
                s.start();
                eq(Guard.LOCKED, state(s, "cluster"));
                s.app().onUi(() -> { s.app().prefs.set("auto", true); s.app().autoProject(); return null; });
                yes(s.platform().windows().isEmpty(), "锁住了还自动投");
                sees(s, "车机就重启了");
                s.quit();
            });
            g.test("确认过的屏开机自动投，正常退出不留标记", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                yes(s.app().autoEnabled(), "默认应开启开机投屏");
                tap(s, "开机自动投");
                yes(!s.app().autoEnabled(), "允许手动关闭");
                tap(s, "开机自动投");
                yes(s.app().autoEnabled(), "开关没打开");
                s.quit();
                s.start();
                eq(Guard.OFF, state(s, "cluster"));
                s.app().onUi(() -> { s.app().autoProject(); return null; });
                eq(Guard.ON, state(s, "cluster"));
                s.quit();
            });
            g.test("打开应用就投上，自己收回的不投，车机重启以后又投", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                s.quit();
                s.start();
                go(s.app(), true);
                eq(Guard.OFF, state(s, "cluster"));
                s.machine.advance(3000);
                T.await("打开应用后投上", 4000, () -> state(s, "cluster").equals(Guard.ON));
                eq(Guard.OFF, state(s, "hud"));
                // 自己收回，重开应用、服务被拉起来都不投
                s.app().onUi(() -> { s.app().stopByHand("cluster", "测试"); return null; });
                s.quit();
                s.start();
                go(s.app(), true);
                s.machine.advance(3000);
                Thread.sleep(1300);
                eq(Guard.OFF, state(s, "cluster"));
                s.app().onUi(() -> { s.app().autoProject(); return null; });
                eq(Guard.OFF, state(s, "cluster"));
                // 屏还没起来就先等着
                s.reboot("测试");
                s.start();
                s.machine.screens(List.of(SCREENS.get(0), SCREENS.get(2)));
                s.app().onUi(() -> { s.app().autoProject(); return null; });
                eq(Guard.OFF, state(s, "cluster"));
                s.machine.screens(SCREENS);
                s.app().onUi(() -> { s.app().screenBack(); return null; });
                s.machine.advance(7000);
                T.await("屏接上后投上", 4000, () -> state(s, "cluster").equals(Guard.ON));
                // 自己又投过，就不记着了
                s.app().onUi(() -> { s.app().stopByHand("cluster", "测试"); s.app().project("cluster", s.app().target("cluster").id, false); return null; });
                eq(null, s.app().prefs.raw("off"));
                s.quit();
                s.start();
                s.app().onUi(() -> { s.app().auto(false); return null; });
                go(s.app(), true);
                s.machine.advance(3000);
                Thread.sleep(1300);
                eq(Guard.OFF, state(s, "cluster"));
                s.quit();
            });
            g.test("车机睡一觉，副屏断开又接上，画面自己投回去；自己收回的、关了自动投的不投", () -> {
                Sim s = sim();
                Cockpit c = s.app();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                Runnable gone = () -> s.machine.screens(List.of(SCREENS.get(0), SCREENS.get(2))), back = () -> {
                    s.machine.screens(SCREENS);
                    try { c.onUi(() -> { c.screenBack(); return null; }); } catch (Exception e) { throw new RuntimeException(e); }
                };
                gone.run();
                c.onUi(() -> { c.lostScreen("cluster"); return null; });
                eq(Guard.OFF, state(s, "cluster"));
                back.run();
                // 刚接上屏幕还不稳，等几秒
                s.machine.advance(3000);
                Thread.sleep(400);
                eq(Guard.OFF, state(s, "cluster"));
                s.machine.advance(4000);
                // 状态先变，窗口晚几毫秒才开，要等窗口也在了再断
                T.await("自己投回去", 4000, () -> state(s, "cluster").equals(Guard.ON) && s.platform().windows().containsKey("cluster"));
                // 每秒看一次屏还在不在，没有收到断开的消息也一样
                gone.run();
                T.await("发现屏没了", 4000, () -> { s.machine.advance(300); return state(s, "cluster").equals(Guard.OFF); });
                back.run();
                T.await("又投回去", 4000, () -> { s.machine.advance(1500); return state(s, "cluster").equals(Guard.ON) && s.platform().windows().containsKey("cluster"); });
                // 自己收回的，屏再断开、接上也不投
                c.onUi(() -> { c.stopOut("cluster", "测试"); return null; });
                gone.run();
                c.onUi(() -> { c.lostScreen("cluster"); return null; });
                back.run();
                s.machine.advance(8000);
                Thread.sleep(1200);
                eq(Guard.OFF, state(s, "cluster"));
                // 关了开机自动投
                c.onUi(() -> { c.autoProject(); c.auto(false); return null; });
                eq(Guard.ON, state(s, "cluster"));
                gone.run();
                c.onUi(() -> { c.lostScreen("cluster"); return null; });
                back.run();
                s.machine.advance(8000);
                Thread.sleep(1200);
                eq(Guard.OFF, state(s, "cluster"));
                s.quit();
            });
            g.test("界面卡死时自己退出", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                s.freezeUi(30000);
                await("看门狗退出应用", 18000, () -> s.app() == null);
                s.start();
                eq(Guard.LOCKED, state(s, "cluster"));
                String why = s.app().guard.out("cluster").lockReason;
                yes(why.contains("界面 12 秒没有响应") && why.contains("应用自己退出"), why);
                String log = s.app().box.after(0, 500).toString() + s.app().box.after(0, 500).stream().map(l -> l.msg).toList();
                yes(log.contains("卡在") && log.contains("Sim.lambda$freezeUi"), "日志没有写出卡在哪里");
                eq(Guard.OFF, s.app().guard.out(Guard.LINK).state.equals(Guard.LOCKED) ? Guard.LOCKED : Guard.OFF);
                s.quit();
            });
            g.test("没投屏时卡一下只记日志，不退出", () -> {
                Sim s = sim();
                s.freezeUi(8500);
                Cockpit c = s.app();
                await("记下卡顿", 6000, () -> c.box.after(0, 500).stream().anyMatch(l -> l.tag.equals("卡顿") && l.msg.contains("Sim.lambda$freezeUi")));
                c.onUi(() -> null);
                yes(s.app() == c, "没投屏也退出了");
                eq(1L, c.box.after(0, 500).stream().filter(l -> l.tag.equals("卡顿")).count());
                s.quit();
            });
            g.test("存储卡死时看门狗也退得掉", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                Cockpit c = s.app();
                try (CoreTests.Stuck x = new CoreTests.Stuck(c.prefs); CoreTests.Stuck y = new CoreTests.Stuck(c.box)) {
                    s.platform().runUi(() -> c.prefs.set("x", 1));
                    await("看门狗退出应用", 18000, () -> s.app() == null);
                }
                s.start();
                eq(Guard.LOCKED, state(s, "cluster"));
                s.quit();
            });
            g.test("车机休眠再唤醒不会误判卡死", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                tap(s, "画面正常，保留");
                s.machine.advance(3_600_000);
                Thread.sleep(1600);
                yes(s.app() != null, "休眠一小时后被当成卡死");
                eq(Guard.ON, state(s, "cluster"));
                s.quit();
            });
            g.test("安全区调整和恢复", () -> {
                Sim s = sim();
                tap(s, "安全区");
                yes(s.app().ui.calibrating("cluster"), "没进入校准");
                float[] a = s.app().safe("cluster");
                tap(s, "＋");
                near(a[0] + 0.01, s.app().safe("cluster")[0], 1e-6);
                tap(s, "恢复默认");
                near(a[0], s.app().safe("cluster")[0], 1e-6);
                tap(s, "完成");
                yes(!s.app().ui.calibrating("cluster"), "没退出校准");
                s.quit();
            });
            g.test("编辑、保存、改名、删除主题", () -> {
                Sim s = sim();
                s.machine.asker = (t, i, b) -> b.text("越野一号");
                tap(s, "编辑这套主题");
                eq("edit", s.app().ui.page());
                tap(s, "时钟");
                tap(s, "我的双环（没保存）");
                await("改名", 2000, () -> s.app().ui.editor().theme().name.equals("越野一号"));
                tap(s, "保存");
                eq("越野一号", s.app().theme().name);
                eq(8, s.app().theme().get("cluster").items.size());
                s.quit();
                s.start();
                eq("越野一号", s.app().theme().name);
                tap(s, "编辑这套主题");
                tap(s, "删除这套主题");
                tap(s, "再点一次删除");
                eq("rings", s.app().theme().id);
                s.quit();
            });
            g.test("没保存就离开会自动保存", () -> {
                Sim s = sim();
                tap(s, "编辑这套主题");
                tap(s, "文字");
                tap(s, "投屏");
                eq(8, s.app().theme().get("cluster").items.size());
                yes(!s.app().theme().builtin, "改到内置主题上了");
                s.quit();
            });
            g.test("安全模式在记录页解除", () -> {
                Sim s = sim();
                for (int i = 0; i < 3; i++) { s.crash("测试"); s.start(); }
                yes(s.app().guard.safeMode(), "没进安全模式");
                tap(s, "屏 2");
                sees(s, "安全模式下不能投屏");
                tap(s, "记录");
                tap(s, "解除安全模式");
                yes(!s.app().guard.safeMode(), "没解除");
                s.quit();
            });
            g.test("车辆接口默认不连，连上后重启会锁住", () -> {
                Sim s = new Sim(tmp(), SCREENS);
                s.start();
                s.feedOnce();
                yes(s.app().truth.last(Sig.SPEED) == null, "没让连就连了");
                tap(s, "数据");
                sees(s, "没有连。连上才有车速和挡位");
                tap(s, "连接");
                s.feedOnce();
                yes(s.app().truth.last(Sig.SPEED) != null, "连上了没有数据");
                sees(s, "已连上虚拟车");
                s.reboot("测试");
                s.start();
                s.feedOnce();
                yes(!s.app().carOn() && s.app().truth.last(Sig.SPEED) == null, "出过事还自动连");
                tap(s, "数据");
                sees(s, "刚连上车机就重启");
                tap(s, "解除锁定");
                tap(s, "连接");
                yes(s.app().carOn(), "解除后连不上");
                tap(s, "断开");
                yes(!s.app().carOn(), "断不开");
                s.quit();
            });
            g.test("连稳两分钟后熄火，下次自动连上", () -> {
                Sim s = sim();
                s.machine.advance(121000);
                await("标记为稳定", 4000, () -> Json.bool(Json.obj(s.app().prefs.raw("mark.carlink")), "stable", false));
                // 上面看的是内存，再存一次，等它真的写到盘上
                yes(s.app().prefs.set("test", 1), "存不进去");
                s.reboot("熄火");
                s.start();
                yes(s.app().carOn(), "正常熄火后没有自动连");
                s.quit();
            });
            g.test("重启后“记录”页还能看到出事前的最后几步", () -> {
                Sim s = sim();
                tap(s, "屏 2");
                tap(s, "试投 15 秒");
                s.reboot("测试");
                s.start();
                tap(s, "记录");
                sees(s, "仪表：窗口已打开，试投 15 秒");
                sees(s, "车机就重启了");
                s.quit();
            });
            g.test("界面里抛异常不会静默", () -> {
                Sim s = sim();
                fails(IllegalStateException.class, () -> s.app().onUi(() -> { throw new IllegalStateException("x"); }));
                s.quit();
            });
        });

        for (int seed = 1; seed <= 8; seed++) {
            final int sd = seed;
            SUITES.put("界面乱点" + sd, g -> g.test("随机点五百次，不崩、不越界、不误投", () -> {
                Sim s = sim();
                s.machine.asker = (t, i, b) -> b.text(i + "字");
                Random r = new Random(sd);
                Cockpit c = s.app();
                for (int i = 0; i < 500; i++) {
                    if (i % 40 == 0) s.feedOnce();
                    c.onUi(() -> {
                        Probe p = new Probe();
                        c.ui.draw(p, 2736, 980);
                        List<float[]> a = c.ui.spots();
                        yes(!a.isEmpty(), "没有能点的地方，卡死在 " + c.ui.page());
                        float[] h = a.get(r.nextInt(a.size()));
                        c.ui.touch(0, h[0], h[1]);
                        if (r.nextInt(6) == 0) for (int k = 0; k < 4; k++) c.ui.touch(1, h[0] + r.nextInt(600) - 300, h[1] + r.nextInt(400) - 200);
                        c.ui.touch(r.nextInt(20) == 0 ? 3 : 2, h[0], h[1]);
                        return null;
                    });
                    if (i % 200 == 0) s.machine.advance(4000);
                }
                yes(c.box.after(0, 5000).stream().noneMatch(l -> l.tag.equals("崩溃")), "日志里有崩溃");
                s.quit();
            }));
        }

        SUITES.put("排版", g -> {
            g.test("各页文字不出屏幕，字号和触控尺寸够大", () -> {
                Sim s = sim();
                s.app().onUi(() -> { s.app().debug(true); s.app().pairing.open(s.app().pf.up()); return null; });
                for (String p : new String[]{"project", "edit", "dash", "data", "capture", "debug", "log"}) {
                    s.app().onUi(() -> { s.app().ui.go(p); return null; });
                    Probe q = look(s);
                    for (Probe.Txt t : q.texts) {
                        if (t.y() > 980 || t.y() < 0) continue;
                        yes(t.x() >= -1 && t.x() + t.w() <= 2737, p + " 页文字出界：" + t);
                    }
                    s.app().onUi(() -> {
                        for (float[] h : s.app().ui.spots())
                            yes(p.equals("edit") || h[3] >= 72 || h[1] > 900 || h[1] < 140, p + " 页触控太矮：" + h[3] + " @" + h[0] + "," + h[1]);
                        return null;
                    });
                }
                s.app().onUi(() -> { s.app().debug(false); return null; });
                s.quit();
            });
            g.test("换几种屏幕比例，可点的地方都不重叠、不出界", () -> {
                Sim s = sim();
                Cockpit c = s.app();
                c.onUi(() -> { c.debug(true); c.pairing.open(c.pf.up()); return null; });
                for (int[] z : SHAPES)
                    for (String p : new String[]{"project", "校准", "dash", "data", "capture", "debug", "log"}) c.onUi(() -> {
                        c.ui.go(p.equals("校准") ? "project" : p);
                        c.ui.draw(new Probe(), z[0], z[1]);
                        if (p.equals("校准")) {
                            Probe q = new Probe();
                            c.ui.draw(q, z[0], z[1]);
                            float k = Math.min(z[0] / 2736f, z[1] / 980f);
                            for (Probe.Txt t : q.texts) if (t.s().equals("安全区")) { c.ui.touch(0, t.x() + t.w() / 2, t.y()); c.ui.touch(2, t.x() + t.w() / 2, t.y()); break; }
                            c.ui.draw(new Probe(), z[0], z[1]);
                            yes(c.ui.calibrating("cluster"), "没进校准");
                        }
                        tidy(c, z, p);
                        return null;
                    });
                c.onUi(() -> { c.ui.go("project"); snapAt(c, "投屏_2880x948", 2880, 948); c.debug(false); return null; });
                s.quit();
            });
            g.test("安全区外的像素保持透明", () -> {
                Sim s = sim();
                Cockpit c = s.app();
                for (Theme t : Themes.builtin()) {
                    BufferedImage b = c.onUi(() -> {
                        c.useTheme(t.id);
                        c.sig.setDemo(true);
                        c.demo.scene("highway", 1);
                        c.demo.step(c.pf.up());
                        return SimPlatform.paint(1920, 720, false, (gfx, w, h) -> c.drawOut("cluster", gfx, w, h));
                    });
                    float[] z = c.safe("cluster");
                    for (int y = 0; y < 720; y += 3) for (int x = 0; x < 1920; x += 3) {
                        float dx = Math.max(z[0] * 1920 - x, x - z[2] * 1920), dy = Math.max(z[1] * 720 - y, y - z[3] * 720), d = Math.max(dx, dy);
                        if (Math.abs(d) < 2) continue;
                        boolean out = d > 0;
                        int a = b.getRGB(x, y) >>> 24;
                        yes(out ? a == 0 : a == 255, t.id + " 在 " + x + "," + y + " 透明度 " + a);
                    }
                }
                s.quit();
            });
            g.test("没有数据时画的是横线，不是 0", () -> {
                Sim s = new Sim(tmp(), SCREENS);
                s.start();
                Cockpit c = s.app();
                for (Theme t : Themes.builtin()) {
                    Probe p = c.onUi(() -> {
                        c.useTheme(t.id);
                        Probe q = new Probe();
                        c.drawWith(new Painter(), "cluster", q, 1920, 720, c.env("cluster"));
                        return q;
                    });
                    yes(p.find("--") != null, t.id + " 没有显示横线");
                    yes(p.texts.stream().noneMatch(x -> x.s().equals("0") && x.size() > 60), t.id + " 把没有数据画成了 0");
                }
                s.quit();
            });
        });

        SUITES.put("截图", g -> g.test("各页和各主题存成图片", () -> {
            File out = new File("out/snap");
            out.mkdirs();
            Sim s = sim();
            Cockpit c = s.app();
            snap(c, "投屏_初始", "project");
            // 存图可能花好几秒，车速和挡位会过期，先补一次
            s.feedOnce();
            c.onUi(() -> {
                c.demo(true);
                c.demo.scene("city", c.pf.up() - 6000);
                c.demo.step(c.pf.up());
                c.pick("cluster", SCREENS.get(1));
                c.pick("hud", SCREENS.get(2));
                c.project("cluster", 2, false);
                return null;
            });
            snap(c, "投屏_试投", "project");
            snap(c, "中控", "dash");
            snap(c, "数据", "data");
            c.onUi(() -> { c.debug(true); c.pairing.open(c.pf.up()); java.nio.file.Files.write(new File(c.pf.inbox(), "我的导航.apk").toPath(), new byte[2_500_000]); return null; });
            snap(c, "调试", "debug");
            snap(c, "记录", "log");
            c.onUi(() -> { c.ui.openEditor(); c.ui.editor().pick(376, 338); return null; });
            snap(c, "编辑", "edit");
            for (Theme t : Themes.builtin()) for (String o : new String[]{"cluster", "hud"}) {
                c.onUi(() -> {
                    c.useTheme(t.id);
                    c.demo.scene(t.id.equals("trail") ? "trail" : t.id.equals("plain") ? "highway" : "city", c.pf.up() - 9000);
                    c.demo.step(c.pf.up());
                    int w = o.equals("hud") ? 480 : 1920, h = o.equals("hud") ? 240 : 720;
                    BufferedImage b = SimPlatform.paint(w, h, true, (gfx, a, d) -> c.drawWith(new Painter(), o, gfx, a, d, c.env(o)));
                    javax.imageio.ImageIO.write(b, "png", new File(out, o + "_" + t.id + ".png"));
                    return null;
                });
            }
            c.onUi(() -> { c.debug(false); c.stopOut("cluster", "换图"); return null; });
            c.onUi(() -> { c.ui.go("project"); return null; });
            tap(s, "安全区");
            snap2(c, "安全区");
            tap(s, "完成");
            tap(s, "屏 2");
            s.feedOnce();
            tap(s, "试投 15 秒");
            s.reboot("测试");
            s.start();
            snap2(s.app(), "锁定");
            snap(s.app(), "数据_锁定", "data");
            for (int i = 0; i < 3; i++) { s.crash("测试"); s.start(); }
            snap(s.app(), "安全模式", "log");
            s.quit();
            // 副屏的真实尺寸还不知道，比例差得远的也要能看
            Sim odd = new Sim(tmp(), List.of(SCREENS.get(0), new Platform.Screen(2, "HDMI 屏幕", 1280, 800, 160, false, true),
                    new Platform.Screen(3, "HDMI 屏幕", 1024, 256, 160, false, true)));
            odd.start().onUi(() -> { odd.app().demo(true); odd.app().pick("cluster", 2); odd.app().pick("hud", 3); return null; });
            snap(odd.app(), "投屏_别的比例", "project");
            odd.quit();
        }));
    }

    static void snap2(Cockpit c, String name) throws Exception { c.onUi(() -> { snapAt(c, name, 2736, 980); return null; }); }

    static void snap(Cockpit c, String name, String page) throws Exception {
        c.onUi(() -> { if (!page.equals("edit")) c.ui.go(page); snapAt(c, name, 2736, 980); return null; });
    }

    /** 在界面线程上调用 */
    static void snapAt(Cockpit c, String name, int vw, int vh) throws Exception {
        BufferedImage b = SimPlatform.paint(vw, vh, true, (gfx, w, h) -> c.ui.draw(gfx, w, h));
        File f = new File("out/snap", "center_" + name + ".png");
        f.getParentFile().mkdirs();
        javax.imageio.ImageIO.write(b, "png", f);
    }
}
