package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.LastRun;
import com.cockpitlab.core.log.Smooth;
import com.cockpitlab.core.net.Reports;
import com.cockpitlab.core.sig.QnxFeed;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static com.cockpitlab.sim.T.*;

/** 上次是怎么没的，和流畅度那几行。系统日志和进程都是编的，写法照安卓 9。 */
final class RunTests {
    /** 安卓日志的一行 */
    private static String row(long at, String level, String tag, String s) {
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date(at)) + "  4321  4330 " + level + " " + tag + ": " + s;
    }

    private static String qnx(long at, String s) {
        return new SimpleDateFormat("MMM dd HH:mm:ss.SSS", Locale.US).format(new Date(at)) + "                LIFECYC.1572979              LIFECYC      0  " + s;
    }

    private static String last(Cockpit c, String k) { return String.valueOf(c.past.facts().get(k)); }

    private static void show(Cockpit c) throws Exception {
        c.onUi(() -> { c.foregroundOnly(false); c.project("cluster", c.target("cluster").id, true); c.confirm("cluster"); return null; });
    }

    /** 投稳了：过了两分钟，也刚记过一次还活着 */
    private static void settle(Sim s) throws Exception {
        s.machine.advance(130000);
        await("投稳了", 4000, () -> Json.bool(Json.obj(s.app().prefs.raw("mark.cluster")), "stable", false) && alive(s).matches(".*\"show\":\\d{3,},.*"));
    }

    private static String alive(Sim s) throws Exception {
        File f = new File(s.platform().dir(), "alive.json");
        return f.isFile() ? Files.readString(f.toPath()).trim() : "";
    }

    private static void put(File root, String name, String s) throws Exception {
        File f = new File(root, name);
        f.getParentFile().mkdirs();
        Files.writeString(f.toPath(), s);
    }

    /** 一个进程到现在用了多少格处理器时间。自己占多少 MB 照进程号编：100 号是 10 MB */
    private static void proc(File root, int pid, String name, long user, long sys) throws Exception {
        put(root, "proc/" + pid + "/cmdline", name + "\0\0\0");
        put(root, "proc/" + pid + "/statm", "450000 " + (20000 + pid * 256 / 10) + " 20000 5 0 39000 0\n");
        put(root, "proc/" + pid + "/stat", pid + " (a b) c) S 1 2 3 4 5 6 7 8 9 10 " + user + " " + sys + " 0 0 20 0 50 0 12345 99 88");
    }

    static void add() {
        SUITES.put("上次怎么没的", g -> {
            g.test("应用自己没了：说清最后一次活着、画面出来多久，带上系统记下的崩溃；正常退出也认得", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                s.machine.says.put("getprop", List.of("[ro.serialno]: [ABC]", "[sys.boot.reason]: [reboot,kernel_panic]", "[vendor.gwm.bootanimation.only_reboot_android]: [false]", "[ro.boot.bootreason]: []"));
                Cockpit c = s.start();
                await("头一次没有上次", 3000, () -> c.past.facts().containsKey("upSec"));
                eq("null", last(c, "how"));
                eq("{sys.boot.reason=reboot,kernel_panic, vendor.gwm.bootanimation.only_reboot_android=false}", last(c, "boot"));
                show(c);
                await("记了一次还活着", 4000, () -> alive(s).matches(".*\"show\":\\d+.*"));
                String was = alive(s);
                Thread.sleep(1500);
                eq(was, alive(s));
                s.machine.advance(9000);
                await("十秒再记一次", 3000, () -> alive(s).matches(".*\"show\":1\\d,.*"));
                s.crash("测试");
                long now = s.machine.skew + System.currentTimeMillis();
                s.machine.says.put("logcat -d -b crash", List.of("--------- beginning of crash", row(now, "E", "AndroidRuntime", "FATAL EXCEPTION: main"), row(now, "E", "AndroidRuntime", "Process: com.cockpitlab.car, PID: 4321"),
                        row(now, "E", "AndroidRuntime", "java.lang.OutOfMemoryError: pthread_create"), row(now, "E", "AndroidRuntime", "\tat java.lang.Thread.start(Thread.java:733)")));
                Thread.sleep(50);
                Cockpit d = s.start();
                await("说了上次", 3000, () -> d.past.facts().containsKey("errors"));
                yes(last(d, "how").matches("上次应用自己没了，车机没有重启。最后一次还活着是 \\d\\d-\\d\\d [\\d:]{8}，画面出来 1\\d 秒"), last(d, "how"));
                yes(last(d, "crash").contains("OutOfMemoryError") && last(d, "crash").contains("Thread.java:733"), last(d, "crash"));
                yes(d.box.after(0, 1000).stream().anyMatch(l -> l.tag.equals("上次") && l.msg.contains("OutOfMemoryError")), "日志里没有崩溃");
                // 报告里也有
                String car = "", json = "";
                ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(d.reports.zip()));
                for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    if (e.getName().equals(Reports.CAR)) car = new String(z.readAllBytes(), "UTF-8");
                    if (e.getName().equals("report.json")) json = new String(z.readAllBytes(), "UTF-8");
                }
                yes(car.contains("上次应用自己没了"), car);
                yes(Json.str(Json.obj(Json.parseObj(json).get("last")), "how", "").startsWith("上次应用自己没了"), "报告里没有");
                d.onUi(() -> { d.stopByHand("cluster", "不看了"); return null; });
                await("收了也记一次", 3000, () -> alive(s).contains("\"show\":-1"));
                s.quit();
                Cockpit e = s.start();
                await("说了上次", 3000, () -> e.past.facts().containsKey("how"));
                yes(last(e, "how").startsWith("上次正常退出。"), last(e, "how"));
                yes(!e.past.facts().containsKey("crash"), "正常退出还去翻日志");
                // 装新版时系统先把它收掉，不算自己没了
                s.crash("换版本");
                s.machine.install++;
                Cockpit n = s.start();
                await("说了上次", 3000, () -> n.past.facts().containsKey("how"));
                yes(last(n, "how").startsWith("上次用着的时候换了版本。") && !n.past.facts().containsKey("crash"), last(n, "how"));
                s.quit();
            });
            g.test("车机重新开过机：看一眼 QNX 是不是一起重启的，只看一次", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.driven = true;
                    Sim s = new Sim(tmp(), UiTests.SCREENS);
                    s.qnx(f);
                    s.onStart = c -> c.qnxLink(true);
                    show(s.start());
                    await("连上了", 4000, () -> f.ran.stream().anyMatch(x -> x.endsWith(" -W")));
                    yes(!f.ran.contains(LastRun.LIFE), "没出事也去看");
                    await("记了一次还活着", 4000, () -> alive(s).matches(".*\"show\":\\d+.*"));
                    s.reboot("测试");
                    long boot = System.currentTimeMillis() - 60000;
                    // 开机头几秒 QNX 的钟还没对好
                    f.replay("Jan 01 08:00:02.367" + qnx(boot, "LIFECYC slog register SUCCESS").substring(19), false);
                    f.replay(qnx(boot, "[printfInfo][140][1]enable 1, self_restart: 0, ivi_reset: 0 qnx_reset: 1, max_self_reset_times: 0, system_reset_reason_: 4"), false);
                    f.replay(qnx(boot, "[setIviStatus][353][14]iviStatusMonitor ivi status form 0 to 1"), false);
                    Cockpit d = s.start();
                    await("看了 QNX", 6000, () -> d.past.facts().containsKey("qnx"));
                    yes(last(d, "how").matches("上次用着用着车机重启了。最后一次还活着是 \\d\\d-\\d\\d [\\d:]{8}，画面出来 \\d 秒，过了 \\d+ 秒车机重新开机"), last(d, "how"));
                    yes(last(d, "qnx").endsWith("和安卓一起开的机：整机重启过"), last(d, "qnx"));
                    yes(last(d, "qnxSays").contains("ivi status form 0 to 1") && !last(d, "qnxSays").contains("qnx_reset"), last(d, "qnxSays"));
                    f.dropAll();
                    await("断了再连上", 9000, () -> f.ran.stream().filter(x -> x.endsWith(" -W")).count() >= 3);
                    eq(1L, f.ran.stream().filter(x -> x.equals(LastRun.LIFE)).count());
                    s.quit();
                }
            });
            g.test("投着屏的时候车机十分钟里重启两次：这次开机不自己投，点一下又能投；隔久了不算", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                Cockpit a = s.start();
                eq(20000L, a.autoWait());
                show(a);
                settle(s);
                s.reboot("测试");
                Cockpit b = s.start();
                // 头一次照样自己投，只是多等一会儿
                eq(60000L, b.autoWait());
                b.onUi(() -> { b.autoProject(); return null; });
                yes(b.anyLive() && !b.held(), "头一次重启就不投了");
                settle(s);
                s.reboot("测试");
                Cockpit d = s.start();
                d.onUi(() -> { d.autoProject(); d.onForeground(); return null; });
                s.machine.advance(3000);
                Thread.sleep(1300);
                yes(!d.anyLive() && d.held(), "又重启了还自己投");
                // 应用中间退出过，再打开也一样，等人来点
                s.quit();
                Cockpit p = s.start();
                p.onUi(() -> { p.onForeground(); return null; });
                s.machine.advance(3000);
                Thread.sleep(1300);
                yes(!p.anyLive() && p.held(), "退出再打开就忘了");
                p.onUi(() -> { p.project("cluster", p.target("cluster").id, false); return null; });
                yes(p.anyLive() && !p.held() && p.prefs.raw("held") == null, "人点了也不投");
                s.machine.advance(700000);
                settle(s);
                s.reboot("测试");
                Cockpit e = s.start();
                e.onUi(() -> { e.autoProject(); return null; });
                yes(e.anyLive(), "隔了十分钟还算在一起");
                // 好好退出的、熄火以后再来的，都不算
                s.quit();
                Cockpit f = s.start();
                yes(!f.past.cut, "正常退出也算");
                f.onUi(() -> { f.autoProject(); return null; });
                settle(s);
                s.machine.advance(300000);
                s.reboot("测试");
                s.quit();
            });
            g.test("几种结局的说法", () -> {
                long at = 1800000000000L;
                Map<String, Object> was = Json.map("at", at, "show", 200, "bye", "");
                String t = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date(at));
                eq("上次用着用着车机重启了。最后一次还活着是 " + t + "，画面出来 3 分 20 秒，过了 25 秒车机重新开机", LastRun.how(was, at + 25000, true));
                eq("上次没说再见就断了，多半是熄火断电。最后一次还活着是 " + t + "，画面出来 3 分 20 秒，过了 13 小时 2 分车机重新开机", LastRun.how(was, at + 46940000, true));
                // 开机以后时钟校准过，往回拨了几秒也认得；拨多了就说不准
                eq("上次用着用着车机重启了。最后一次还活着是 " + t + "，画面出来 3 分 20 秒", LastRun.how(was, at - 8000, true));
                eq("上次没说再见就断了，后来车机重新开过机。最后一次还活着是 " + t + "，画面出来 3 分 20 秒", LastRun.how(was, at - 90000, true));
                was.put("show", -1);
                eq("上次没说再见就断了，多半是熄火断电。最后一次还活着是 " + t + "，当时没有画面，过了 25 秒车机重新开机", LastRun.how(was, at + 25000, true));
                eq("上次应用自己没了，车机没有重启。最后一次还活着是 " + t + "，当时没有画面", LastRun.how(was, 0, false));
                was.put("bye", "随车机关机");
                eq("上次随车机关机。最后一次还活着是 " + t + "，当时没有画面", LastRun.how(was, at + 25000, true));
                eq("，比安卓早：只有安卓重启过", LastRun.both(at - 3600000, at));
                eq("", LastRun.both(at + 3600000, at));
                eq("", LastRun.both(-1, at));
            });
            g.test("出错记录：只要上次那一段，原生崩溃只留信号和调用栈；歌名、地名、坐标、网址都不带", () -> {
                long to = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("2027-01-01 00:10").getTime(), from = to - 1200000;
                List<String> log = new ArrayList<>(List.of(row(from - 5000, "E", "AndroidRuntime", "FATAL EXCEPTION: old"), row(from - 5000, "E", "AndroidRuntime", "上上次的"),
                        row(to - 900000, "F", "DEBUG", "*** *** *** *** ***"), row(to - 900000, "F", "DEBUG", "Build fingerprint: 'x'"), row(to - 900000, "F", "DEBUG", "pid: 4321, tid: 4400, name: RenderThread  >>> com.cockpitlab.car:cluster <<<"),
                        row(to - 900000, "F", "DEBUG", "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0"), row(to - 900000, "F", "DEBUG", "    x0  0000000000000000  x1  0000007b2c5f0000"), row(to - 900000, "F", "DEBUG", "backtrace:"),
                        row(to - 900000, "F", "DEBUG", "    #00 pc 000000000001d9a8  /system/lib64/libc.so (strlen+24)"), row(to - 900000, "F", "DEBUG", "stack:")));
                // 去年 12 月 31 日的也认得出早晚
                String c = String.valueOf(LastRun.crashes(log, from, to));
                yes(c.contains("signal 11") && c.contains("#00 pc") && c.contains("car:cluster"), c);
                yes(!c.contains("上上次") && !c.contains("x0 ") && !c.contains("fingerprint"), c);
                for (int i = 0; i < 90; i++) log.add(row(to - 1000, "E", "chromium", "error number " + i));
                log.add(row(to - 900, "E", "MediaSessionRecord", "title SONG"));
                log.add(row(to - 900, "I", "chromium", "not an error"));
                log.add(row(to - 900, "E", "ACodec", "open 晴天 - 周杰伦.mp3 from https://a.b/c?d=e near 116.397428,39.90923 failed"));
                log.add(row(to + 5000, "E", "chromium", "this run"));
                List<String> e = LastRun.errors(log, from, to);
                eq(60, e.size());
                eq("error number 89", e.get(58).replaceAll(".*：", ""));
                String l = e.get(59);
                yes(l.startsWith("00:09:59 ACodec：open …") && l.endsWith("failed") && !l.matches(".*(晴天|周杰伦|a\\.b|116|39\\.).*"), l);
                yes(!String.valueOf(e).contains("SONG") && !String.valueOf(e).contains("this run"), "带了不该带的");
            });
            g.test("写不进去、写坏了都不碍事", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                File f = new File(s.machine.dir, "app/alive.json");
                f.getParentFile().mkdirs();
                Files.writeString(f.toPath(), "{\"boot\":\"bo");
                Cockpit c = s.start();
                await("当作没有上次", 3000, () -> c.past.facts().containsKey("upSec"));
                eq("null", last(c, "how"));
                s.quit();
                yes(Files.readString(f.toPath()).contains("正常退出"), "没有重新写好");
            });
        });

        SUITES.put("流畅度", g -> {
            g.test("半分钟一行，以后五分钟一行：帧数、处理器、内存、日志、总线、显卡；睡过一觉重新算", () -> {
                File root = tmp();
                Smooth m = new Smooth(root);
                // 自己是 :cockpit，别的几个照它的包名认；名字只是开头一样的不算
                put(root, "proc/self/cmdline", "com.car.talk:cockpit\0\0");
                put(root, "proc/meminfo", "MemTotal:        7800000 kB\nMemFree:          555924 kB\nMemAvailable:    2662400 kB\n");
                proc(root, 100, "com.car.talk", 1000, 500);
                proc(root, 150, "com.car.talk:cockpit", 40, 20);
                proc(root, 200, "com.car.talk:cluster", 100, 100);
                proc(root, 300, "com.car.talk:hud", 100, 100);
                proc(root, 400, "com.android.systemui", 100, 100);
                proc(root, 500, "com.car.talk.phone", 100, 100);
                List<String> said = new ArrayList<>();
                long up = 50000, lines = 0;
                for (int i = 0; i <= 30; i++, up += 1000, lines += 90) {
                    // 第 10 秒开始算，到第 30 秒：鸣野 200 格 2 秒，是 10%
                    if (i == 30) {
                        proc(root, 100, "com.car.talk", 1150, 550);
                        proc(root, 150, "com.car.talk:cockpit", 120, 40);
                        proc(root, 200, "com.car.talk:cluster", 300, 120);
                        proc(root, 300, "com.car.talk:hud", 130, 130);
                        proc(root, 400, "com.android.systemui", 9999, 9999);
                        proc(root, 500, "com.car.talk.phone", 9999, 9999);
                    }
                    if (i % 2 == 0) { m.stat("cluster", Json.map("fps", i < 10 ? 5 : 60, "low", i == 20 ? 48 : 58, "ms", .8, "draws", 60, "gl", 30, "paint", 4, "need", "tilt")); m.stat("hud", Json.map("fps", 30, "low", 29, "ms", .25)); }
                    String s = m.step(up, 1800000000000L, true, lines, i * 12L);
                    if (s != null) said.add(i + " " + s);
                }
                eq(List.of("30 画面：仪表 60 帧（最低 48），每帧 0.8 毫秒，HUD 30 帧（最低 29），每帧 0.3 毫秒；处理器：鸣野 10%，座舱 5%，仪表 11%，HUD 3%；内存：鸣野 10 MB，座舱 15 MB，仪表 20 MB，HUD 30 MB，车机还剩 2600 MB；日志每秒 90 行，总线每秒 12 条"), said);
                put(root, "sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "41 %\n");
                int n = 0;
                for (int i = 0; i < 3900; i++, up += 1000) if (m.step(up, 0, true, lines, 0) != null) n++;
                eq(13, n);
                List<Object> h = m.facts();
                eq(13, h.size());
                eq("处理器：鸣野 0%，座舱 0%，仪表 0%，HUD 0%；显卡 41%；内存：鸣野 10 MB，座舱 15 MB，仪表 20 MB，HUD 30 MB，车机还剩 2600 MB；日志每秒 0 行", Json.obj(h.get(12)).get("say"));
                // 睡了一夜：不能拿一整夜去平均
                up += 30000000;
                eq(null, m.step(up, 0, true, lines, 0));
                for (int i = 1; i < 30; i++) eq(null, m.step(up + i * 1000, 0, true, lines, 0));
                yes(m.step(up + 30000, 0, true, lines + 2000, 0).endsWith("日志每秒 100 行"), "没有重新算");
                // 没有画面就不记
                for (int i = 31; i < 500; i++) eq(null, m.step(up + i * 1000, 0, false, lines, 0));
            });
            g.test("老内核的显卡数、没有进程表、画面没报帧数，都能出一行", () -> {
                File root = tmp();
                put(root, "sys/class/kgsl/kgsl-3d0/gpubusy", " 250000 1000000\n");
                Smooth m = new Smooth(root);
                m.stat("cluster", Json.map("need", "tilt"));
                String s = null;
                for (int i = 0; i <= 30; i++) s = m.step(9000 + i * 1000, 0, true, i * 5, 0);
                eq("显卡 25%；日志每秒 5 行", s);
            });
            g.test("接进应用：有画面才记，日志和报告里都有", () -> {
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                Cockpit c = s.start();
                show(c);
                // 电脑忙的时候会漏掉几秒，当成睡过一觉重新算，所以一直报到有了为止
                await("记了一行", 30000, () -> {
                    c.stat("cluster", Json.map("fps", 60, "low", 57, "ms", 1.2, "need", ""));
                    s.machine.advance(1300);
                    Thread.sleep(130);
                    return c.box.after(0, 1000).stream().anyMatch(l -> l.tag.equals("流畅") && l.msg.startsWith("画面：仪表 60 帧（最低 57），每帧 1.2 毫秒"));
                });
                List<Object> h = Json.arr(c.onUi(c::report).get("smooth"));
                eq(1, h.size());
                eq(60, Json.num(Json.obj(Json.obj(h.get(0)).get("cluster")), "fps", 0));
                s.quit();
            });
        });
    }
}
