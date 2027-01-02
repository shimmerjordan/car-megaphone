package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.Amap;
import com.cockpitlab.core.sig.Live;
import com.cockpitlab.core.sig.Lrclib;
import com.cockpitlab.core.sig.Lyrics;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.sig.Site;
import com.cockpitlab.core.sig.Song;
import com.cockpitlab.core.theme.Film;
import com.cockpitlab.core.theme.Layout;
import com.cockpitlab.core.theme.Looks;
import com.cockpitlab.core.theme.OemHud;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.cockpitlab.sim.T.*;

/** 自绘画面的排法、高德发来的导航、正在放的歌和歌词。 */
final class BoardTests {
    /** 记下现在屏上有什么 */
    static class Board implements Amap.Out {
        final Map<String, Object> v = new TreeMap<>();
        final List<String> said = new ArrayList<>();
        int times;
        @Override public void num(Sig s, double x) { v.put(s.key, (int) x); times++; }
        @Override public void text(Sig s, String x) { v.put(s.key, x); times++; }
        @Override public void json(String k, Object x) { v.put(k, Json.write(x)); times++; }
        @Override public void drop(String k) { v.remove(k); }
        @Override public void state(String t) { said.add(t); }
    }

    private static Map<String, Object> msg(int type, Object... kv) {
        Map<String, Object> m = Json.map(kv);
        m.put("KEY_TYPE", type);
        return m;
    }

    private static Map<String, Object> turn(int icon, int dist, Object... kv) {
        Map<String, Object> m = msg(10001, "TYPE", 0, "NEW_ICON", icon, "ICON", 9, "SEG_REMAIN_DIS", dist, "ROUTE_REMAIN_DIS", 7760, "ROUTE_REMAIN_TIME", 1040, "NEXT_ROAD_NAME", "北四环西路", "CUR_ROAD_NAME", "学院路", "CAMERA_DIST", -1);
        m.putAll(Json.map(kv));
        return m;
    }

    /** 仪表那个程序写的一行，开头到方括号为止；自带的高德在导航时，来源那一行写的话 */
    private static final String OWN = "Nov 05 09:41:11.120                     HMI.471110                  HMI      0  [KanziAlwaysOn.inc]", ONLY = "自带的高德在导航，只有几点到；转向要用高德地图车机版";

    static final String LANES = "{\"drive_way_enabled\":true,\"drive_way_size\":5,\"drive_way_info\":[{\"drive_way_number\":0,\"drive_way_lane_Back_icon\":\"16\",\"trafficLaneAdvised\":true},"
            + "{\"drive_way_lane_Back_icon\":37,\"trafficLaneAdvised\":\"true\"},{\"drive_way_lane_Back_icon\":\"4\",\"trafficLaneAdvised\":false},{\"drive_way_lane_Back_icon\":\"88\",\"trafficLaneAdvised\":true}]}";

    /** 从 from 起每半秒看一次，一直是送了 sent 帧。返回哪一刻说了什么 */
    private static String watch(Film.Eye e, long from, long to, int sent, int shown) {
        for (long t = from; t < to; t += 500) {
            String no = e.look(t, true, true, sent, shown, false);
            if (!no.isEmpty()) return t + " " + no;
        }
        return "0 ";
    }

    /** 照片子的帧率放 n 帧，看每两帧在屏上隔几次刷新。noise 是报上来的刷新时刻差多少 */
    private static int[] beat(double fps, double hz, int n, long noise) {
        Film.Beat b = new Film.Beat();
        java.util.Random r = new java.util.Random(7);
        long step = (long) (1e9 / hz), t0 = 5000000000L, was = 0;
        int[] gaps = new int[12];
        for (int i = 0; i < n; i++) {
            long now = t0 + (long) (i * 1e9 / fps) + r.nextInt(6000000);
            if (i % 30 == 0) b.screen(t0 + (now - t0) / step * step + 3000000 + (noise == 0 ? 0 : r.nextInt((int) noise * 2) - noise), step);
            long due = b.due((long) (i * 1e6 / fps), now);
            if (i > 0) gaps[(int) Math.min(11, Math.max(0, Math.round((due - was) / (double) step)))]++;
            yes(due > now && due - now < 120000000, "第 " + i + " 帧排得太早或太晚 " + (due - now) / 1000000);
            was = due;
        }
        return gaps;
    }

    static void add() {
        SUITES.put("放视频", g -> {
            g.test("太大、帧太多、太密的才要压；压完比例不变，宽高是 16 的倍数，不放大", () -> {
                for (int[] q : new int[][]{{1920, 1080}, {1080, 1920}, {1920, 720}, {640, 480}}) eq("", Film.heavy(q[0], q[1], 30, 12000000));
                yes(Film.heavy(3840, 2160, 30, 0).contains("3840×2160"), Film.heavy(3840, 2160, 30, 0));
                yes(Film.heavy(1920, 1080, 59.94, 0).contains("60 帧"), Film.heavy(1920, 1080, 59.94, 0));
                yes(Film.heavy(1920, 1080, 30, 45000000).contains("45 兆位"), Film.heavy(1920, 1080, 30, 45000000));
                eq("", Film.heavy(0, 0, 0, 0));
                for (int[] q : new int[][]{{3840, 2160}, {2160, 3840}, {1920, 1080}, {4096, 1716}, {640, 360}, {2560, 1440}}) {
                    int[] z = Film.fit(q[0], q[1]);
                    yes(z[0] % 16 == 0 && z[1] % 16 == 0 && z[0] * z[1] < 1600 * 900 * 1.03 && z[0] <= q[0] + 8 && z[1] <= q[1] + 8, q[0] + "×" + q[1] + " → " + z[0] + "×" + z[1]);
                    near(q[0] / (double) q[1], z[0] / (double) z[1], .045);
                }
                yes(Film.bits(1600, 896) > 4000000 && Film.bits(1600, 896) < 7000000, "" + Film.bits(1600, 896));
            });
            g.test("隔几帧放一帧：30 帧以内全放，再高的隔着放", () -> {
                double[] f = {0, 15, 24, 25, 29.97, 30, 48, 50, 59.94, 60, 90, 120};
                int[] n = {1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 3, 4};
                for (int i = 0; i < f.length; i++) eq(n[i], Film.every(f[i]));
            });
            g.test("每一帧对准屏幕刷新：30 帧每帧正好两次，25 帧二三相间，29.97 帧难得多一次；刷新时刻报得不准也不来回跳", () -> {
                eq(599, beat(30, 60, 600, 0)[2]);
                eq(599, beat(30, 60, 600, 400000)[2]);
                eq(599, beat(60 / 2.0, 59.94, 600, 300000)[2] + beat(30, 59.94, 600, 300000)[1]);
                int[] a = beat(25, 60, 600, 300000);
                eq(599, a[2] + a[3]);
                near(.4, a[3] / 599.0, .02);
                a = beat(29.97, 60, 1800, 400000);
                yes(a[2] >= 1795 && a[2] + a[3] == 1799, java.util.Arrays.toString(a));
            });
            g.test("从头接着放时间往后顺延；卡住半秒以上不追，从现在重新数", () -> {
                Film.Beat b = new Film.Beat();
                long now = 1000000000L, due = b.due(0, now), d2 = b.due(33333, now + 33000000L);
                near(33.3, (d2 - due) / 1e6, .1);
                long late = b.due(66666, now + 900000000L);
                yes(late > now + 900000000L && late < now + 1000000000L, "" + late);
                near(33.3, (b.due(100000, now + 933000000L) - late) / 1e6, .1);
            });
            g.test("停住了要看得出来：单独一层放、还没看到过画面的先怪放法，看到过的、画在窗口里的怪片子", () -> {
                // 给了画布，放了两帧就不动：四秒就换
                Film.Eye e = new Film.Eye(true, 0);
                eq("0 ", watch(e, 0, 500, 0, 0));
                e.step(600);
                eq("5500 放了 2 帧就停住了", watch(e, 1000, 20000, 2, 0));
                yes(e.blame(), "该怪放法");
                // 一直不给画布；没摆上去之前不算
                e = new Film.Eye(true, 0);
                eq("", e.look(6000, false, false, 0, 0, false));
                e.step(6000);
                String no = "";
                long t = 6500;
                for (; no.isEmpty(); t += 500) no = e.look(t, true, false, 0, 0, false);
                eq("系统没给画布 11000", no + " " + t);
                // 系统一帧都没说显示了，截下来也是空的
                e = new Film.Eye(true, 0);
                for (int i = 1; i <= 6; i++) eq("", e.look(i * 500, true, true, i * 15, 0, false));
                eq("送了 105 帧，一帧都没显示", e.look(3500, true, true, 105, 0, false));
                // 有的机器系统从来不说，可是截下来看得到：不算
                e = new Film.Eye(true, 0);
                e.saw();
                for (int i = 1; i <= 40; i++) eq("", e.look(i * 500, true, true, i * 15, 0, false));
                // 放得好好的又停了：十秒收掉，怪片子
                eq("30500 视频画面停止刷新", watch(e, 20500, 60000, 600, 0));
                yes(!e.blame(), "看到过画面还怪放法");
                // 画在窗口里的不怪放法，也是十秒
                e = new Film.Eye(false, 0);
                eq("11000 视频画面停止刷新", watch(e, 500, 60000, 2, 0));
                yes(!e.blame(), "画在窗口里的怪放法");
            });
            g.test("刚开机起播慢不急着换；车机整个卡住的那一截不算；只有一帧的放着不动是对的", () -> {
                Film.Eye e = new Film.Eye(true, 0);
                for (long t = 500; t <= 3000; t += 500) eq("", e.look(t, false, false, 0, 0, false));
                e.step(3000);
                // 解码器快十秒才出来第一帧
                for (long t = 3500; t <= 12500; t += 500) eq("", e.look(t, true, true, 0, 0, false));
                eq("", e.look(13000, true, true, 1, 0, false));
                eq("23500 视频起播超时", watch(new Film.Eye(false, 13000), 13500, 60000, 0, 0));
                // 放到一半整个卡了八秒，醒来头一眼什么都还没动
                e = new Film.Eye(true, 0);
                for (int i = 1; i <= 2; i++) eq("", e.look(i * 500, true, true, i * 15, 3, false));
                eq("", e.look(9000, true, true, 30, 3, false));
                eq("", e.look(9500, true, true, 40, 3, false));
                e = new Film.Eye(true, 0);
                for (int i = 1; i < 200; i++) eq("", e.look(i * 500, true, true, 1, 0, true));
            });
        });
        SUITES.put("排法", g -> {
            g.test("位置收进屏幕，认不出来的不收，选项只留简单的值", () -> {
                Map<String, Object> one = Json.map("k", "speed", "x", -20, "y", 700.4, "w", 5000, "h", 1, "a", 140, "f", "x", "fs", "lr", "hide", true, "lock", "yes", "oops", 1,
                        "p", Json.map("s", "arc", "limit", true, "n", 3, "d", Arrays.asList("odo", "../x", 5, "trip"), "bad", Json.map("a", 1), "t", "两行\n字"));
                Map<String, Object> l = Layout.clean(false, Json.map("name", "我的\u0007", "bg", "scene", "skin", "tech", "c", "#ff8800", "items", Arrays.asList(one)));
                eq("{\"name\":\"我的\",\"base\":\"\",\"bg\":\"scene\",\"skin\":\"tech\",\"c\":\"#ff8800\",\"items\":[{\"k\":\"speed\",\"x\":0,\"y\":696,\"w\":1920,\"h\":24,\"a\":100,\"f\":0,\"fs\":\"lr\",\"hide\":true,"
                        + "\"p\":{\"s\":\"arc\",\"limit\":true,\"n\":3,\"d\":[\"odo\",\"trip\"],\"t\":\"两行 字\"}}]}", Json.write(l));
                // 整理过的再整理一遍不变
                eq(Json.write(l), Json.write(Layout.clean(false, l)));
                for (Object bad : new Object[]{null, "x", Json.map("items", "x"), Json.map("items", Arrays.asList(5)), Json.map("items", Arrays.asList(Json.map("k", "../a", "x", 1, "y", 1, "w", 1, "h", 1))),
                        Json.map("items", Arrays.asList(Json.map("k", "speed", "x", Double.NaN, "y", 1, "w", 1, "h", 1)))}) eq(null, Layout.clean(true, bad));
                List<Object> many = new ArrayList<>();
                for (int i = 0; i < 40; i++) many.add(Json.map("k", "text", "x", 1, "y", 1, "w", 50, "h", 50));
                eq(Layout.MAX, Json.arr(Layout.clean(true, Json.map("items", many)).get("items")).size());
                yes(!Layout.has(l, "speed"), "藏起来的也算有");
            });
            g.test("旧版的区域换成新的排法", () -> {
                Map<String, Object> l = Layout.old(true, "turn:1,1,20,20;map:1,1,20,20;media:28,36,86,156,70,20;info:360,40,80,150", true, "mono");
                eq("{\"name\":\"\",\"base\":\"\",\"bg\":\"none\",\"skin\":\"mono\",\"c\":\"\",\"items\":[{\"k\":\"media\",\"x\":28,\"y\":36,\"w\":86,\"h\":156,\"a\":70,\"f\":20,\"p\":{\"b\":\"line\"}},"
                        + "{\"k\":\"data\",\"x\":360,\"y\":40,\"w\":80,\"h\":150,\"a\":100,\"f\":0,\"p\":{\"d\":[\"dir\",\"alt\",\"air\",\"clock\"],\"b\":\"line\"}}]}", Json.write(l));
                eq(null, Layout.old(true, "media:1,2,3", false, ""));
                eq(null, Layout.old(true, "turn:1,1,20,20;map:28,36,86,156", false, ""));
            });
            g.test("0.5 的设置升级：删掉的主题、旧区域、旧的地图选项", () -> {
                File dir = tmp();
                String was = "{\"web\":{\"theme\":\"mecha\",\"hud\":\"mini\",\"hudNav\":\"map\",\"clusterCustom\":true,\"clusterZones\":\"media:620,136,676,344\",\"zoneFrame\":false,\"paint\":\"#e8b7c4\"}}";
                Sim s = new Sim(dir, UiTests.SCREENS);
                File f = new File(dir, "app/settings.json");
                f.getParentFile().mkdirs();
                Files.write(f.toPath(), was.getBytes(StandardCharsets.UTF_8));
                s.start();
                Map<String, Object> w = s.app().web();
                eq("suit own mini #e8b7c4", w.get("theme") + " " + w.get("cluster") + " " + w.get("hud") + " " + w.get("paint"));
                eq("media", Json.obj(Json.arr(Json.obj(w.get("clusterLayout")).get("items")).get(0)).get("k"));
                for (String k : new String[]{"hudNav", "hudCustom", "clusterCustom", "clusterZones", "zoneFrame"}) yes(!w.containsKey(k), "还留着 " + k);
                s.quit();
            });
            g.test("以前选了“地图画面”的换回默认，别的不动", () -> {
                File dir = tmp(), f = new File(dir, "app/settings.json");
                f.getParentFile().mkdirs();
                Files.write(f.toPath(), "{\"web\":{\"theme\":\"cat\",\"hud\":\"map\",\"clusterNav\":\"map\",\"mapPart\":\"left\"}}".getBytes(StandardCharsets.UTF_8));
                Sim s = new Sim(dir, UiTests.SCREENS);
                s.start();
                Map<String, Object> w = s.app().web();
                eq("cat clean turn", w.get("theme") + " " + w.get("hud") + " " + w.get("clusterNav"));
                yes(!w.containsKey("mapPart"), "还留着 mapPart");
                s.quit();
            });
            g.test("0.6 存下的“背景动起来”关掉一次，别的不动；自己再打开就留着", () -> {
                File dir = tmp(), f = new File(dir, "app/settings.json");
                f.getParentFile().mkdirs();
                Files.write(f.toPath(), "{\"web\":{\"theme\":\"rider\",\"motion\":true}}".getBytes(StandardCharsets.UTF_8));
                Sim s = new Sim(dir, UiTests.SCREENS);
                s.start();
                eq("rider false", s.app().web().get("theme") + " " + s.app().web().get("motion"));
                s.app().web(Json.map("motion", true));
                s.quit();
                s.start();
                eq(true, s.app().web().get("motion"));
                s.quit();
            });
            g.test("改排法、存成模板、删掉；换回模板时自己改过的还在", () -> {
                Sim s = UiTests.sim();
                PageApi api = new PageApi(s.app());
                Map<String, Object> l = Json.map("bg", "none", "items", Arrays.asList(Json.map("k", "lyric", "x", 28, "y", 190, "w", 400, "h", 34)));
                LiveTests.ask(api, "web", "set", Json.map("hud", "own", "hudLayout", l));
                eq("own", s.app().web().get("hud"));
                yes(Layout.has(s.app().web().get("hudLayout"), "lyric"), "没存下");
                LiveTests.ask(api, "web", "set", Json.map("hudLayout", Json.map("items", 5)));
                yes(Layout.has(s.app().web().get("hudLayout"), "lyric"), "坏的排法把好的冲掉了");
                LiveTests.ask(api, "web", "set", Json.map("hud", "clean"));
                yes(Layout.has(s.app().web().get("hudLayout"), "lyric"), "换模板把自己的丢了");
                LiveTests.ask(api, "layoutSave", "screen", "hud", "name", "唱歌", "layout", l);
                LiveTests.ask(api, "layoutSave", "screen", "hud", "name", "唱歌", "layout", l);
                List<Object> all = Json.arr(LiveTests.ask(api, "state").get("layouts"));
                eq(1, all.size());
                String id = Json.str(Json.obj(all.get(0)), "id", "");
                yes(id.startsWith("my."), id);
                yes(LiveTests.ask(api, "layoutSave", "screen", "hud", "name", "", "layout", l).containsKey("error"), "没名字也存了");
                LiveTests.ask(api, "layoutDrop", "id", id);
                eq(0, Json.arr(LiveTests.ask(api, "state").get("layouts")).size());
                s.quit();
            });
            g.test("图片视频：相册给的名字没有后缀也认得出，太大、太多、不认识的不收", () -> {
                Sim s = UiTests.sim();
                com.cockpitlab.core.theme.MediaBox m = s.app().media;
                eq("mp4", com.cockpitlab.core.theme.MediaBox.extOf("content-123", "video/mp4"));
                eq("mov", com.cockpitlab.core.theme.MediaBox.extOf("IMG_1.MOV", null));
                eq("jpg", com.cockpitlab.core.theme.MediaBox.extOf("IMG_1", "image/jpeg"));
                eq("", com.cockpitlab.core.theme.MediaBox.extOf("a.pdf", "application/pdf"));
                eq(null, m.full("a.mp4", 1000));
                yes(m.full("a.pdf", 1000) != null && m.full("../a.mp4", 1000) != null, "不认识的也收了");
                yes(m.full("a.mp4", com.cockpitlab.core.theme.MediaBox.MAX_BYTES + 1).contains("最多"), "太大也收了");
                for (int i = 0; i < com.cockpitlab.core.theme.MediaBox.MAX_ITEMS; i++) Files.write(m.dir().toPath().resolve("p" + i + ".jpg"), new byte[]{1});
                yes(m.full("new.jpg", 10).contains("最多放"), "放满了还收");
                eq(null, m.full("p1.jpg", 10));
                s.quit();
            });
            g.test("模板、组件、主题的名单，车机核心和网页写的一样", () -> {
                String t = read("web/js/templates.js"), p = read("web/js/parts.js");
                Map<String, Object> all = Looks.all();
                for (String which : new String[]{"cluster", "hud"}) for (Object o : Json.arr(all.get(which))) {
                    String id = Json.str(Json.obj(o), "id", ""), name = Json.str(Json.obj(o), "name", "");
                    if (id.isEmpty() || id.equals("own")) continue;
                    yes(t.contains("add('" + which + "', '" + id + "', '" + name + "'"), "templates.js 里没有 " + which + " 的 " + id + " " + name);
                    if (which.equals("hud")) yes(new File("web/art/thumb/hud-" + id + "-mid.webp").length() > 1000, "没有大排法的样图 " + id);
                }
                eq(17, t.split("\n  add\\('").length - 1);
                java.util.regex.Matcher k = java.util.regex.Pattern.compile("\\b(?:(?:it|top|put)\\(|turn\\([^']*)'(\\w+)'").matcher(t);
                int n = 0;
                for (; k.find(); n++) yes(p.contains("def('" + k.group(1) + "'"), "没有组件 " + k.group(1));
                yes(n > 60, "只认出 " + n + " 个组件");
            });
            g.test("自带的模板不压住原厂的字：HUD 让开中间，底下透明的仪表只用两块原厂表之间", () -> {
                for (String line : read("web/js/templates.js").split("\n")) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("^  add\\('(\\w+)', '(\\w+)'").matcher(line);
                    if (!m.find()) continue;
                    boolean hud = m.group(1).equals("hud"), bare = !line.contains("bg: '");
                    java.util.regex.Matcher q = java.util.regex.Pattern.compile("it\\('(\\w+)', (\\d+), (\\d+), (\\d+), (\\d+)").matcher(line);
                    while (q.find()) {
                        int x = Integer.parseInt(q.group(2)), y = Integer.parseInt(q.group(3)), r = x + Integer.parseInt(q.group(4)), b = y + Integer.parseInt(q.group(5));
                        String who = m.group(2) + " 的 " + q.group(1);
                        if (hud) yes(x >= 25 && r <= 442 && y >= 2 && b <= 228 && (r <= 120 || x >= 358 || b <= 33 || y >= 186), "HUD 模板 " + who + " 压到原厂的内容");
                        else yes(y >= 112 || q.group(1).equals("media") || q.group(1).equals("plate"), "仪表模板 " + who + " 在顶上一条");
                        if (!hud && bare) yes(x >= 612 && r <= 1302 && y >= 128 && b <= 580, "仪表模板 " + who + " 压到原厂的表");
                    }
                }
            });
            // 大排法的位置是算出来的，压没压到在 test/hud.test.js 里查
            g.test("原厂 HUD 显示什么：日志里只看发给 HMI 的那一行，重启以后还记得", () -> {
                String at = "Dec 29 19:46:59.101                     HUD.684108                  HUD      0  Broadcast settings to ", hmi = at + "HMI. DisplaySwitch:1, DriverDisplaySwitch:0", ivi = at + "IVI. DriverDisplaySwitch:0",
                        rest = ", NaviDisplaySwitch:0, PhoneDisplaySwitch:0, RotationLevel:9, HeightLevel:9, BrightnessLevel:8, DisplayTheme:1, Framework:%d, ActualDisplayMode:1, OffRoadInfoSwitch:0, ExhibitionModSts:0";
                Logs p = new Logs();
                LiveTests.Got o = new LiveTests.Got();
                p.feed(ivi + String.format(rest, 0), 1000, false, o);
                eq(null, o.v.get("hudFw"));
                p.feed(hmi + String.format(rest, 1), 1001, false, o);
                p.feed(ivi + String.format(rest, 0), 1002, false, o);
                eq(1, o.v.get("hudFw"));
                p.feed(hmi + String.format(rest, 0), 1003, false, o);
                eq(0, o.v.get("hudFw"));
                File f = new File(tmp(), "last.json");
                Live a = new Live("a"), b = new Live("b");
                a.put("hudFw", 1, 100);
                a.save(f);
                b.load(f);
                eq(1, b.get("hudFw"));
            });
            g.test("原厂 HUD 显示什么：自己选的优先，自动就照日志，没读到过当成全部显示", () -> {
                OemHud h = new OemHud();
                for (Object[] r : new Object[][]{{"auto", null, false}, {"auto", 0.0, false}, {"auto", 1.0, true}, {"all", null, false}, {"all", 1.0, false}, {"mid", null, true}, {"mid", 0.0, true}}) {
                    Map<String, Object> m = Json.map("hudOem", r[0]);
                    h.fill(m, r[1], 0);
                    eq(r[2], m.get("hudMid"));
                }
                // 手机上没有日志，用连着车时抄下来的那个
                Map<String, Object> m = Json.map("hudMid", true);
                h.fill(m, null, 0);
                eq(true, m.get("hudMid"));
                h.fill(m, 0.0, 0);
                eq(false, m.get("hudMid"));
                // 变了才叫一次
                Map<String, Object> set = Json.map("hudOem", "auto");
                String s = "";
                for (Object x : new Object[]{null, 0.0, 1.0, 1.0, null, 0.0}) s += h.turned(set, x, 0) ? "变" : "-";
                eq("--变-变-", s);
            });
            g.test("原厂的字占的框：只收范围里的数，默认值和范围两边写的一样；框在 HUD 上最多画两分钟，不存", () -> {
                Sim s = UiTests.sim();
                Map<String, Object> set = Json.map(), def = s.app().web();
                s.quit();
                OemHud h = new OemHud();
                java.util.regex.Matcher k = java.util.regex.Pattern.compile("(hudBox\\w): \\[(\\d+), (\\d+), (\\d+)\\]").matcher(read("web/js/factory.js"));
                int n = 0;
                for (; k.find(); n++) {
                    String id = k.group(1);
                    eq(Integer.parseInt(k.group(2)), def.get(id));
                    for (int i : new int[]{3, 4}) {
                        int end = Integer.parseInt(k.group(i));
                        h.take(set, id, end, 0);
                        eq(end, set.get(id));
                        h.take(set, id, i == 3 ? -999 : 9999, 0);
                        eq(end, set.get(id));
                    }
                    h.take(set, id, "大", 0);
                    eq(Integer.parseInt(k.group(4)), set.get(id));
                    h.take(set, id, null, 0);
                    yes(!set.containsKey(id), "还留着 " + id);
                }
                eq(4, n);
                h.take(set, "hudOem", "mid", 0);
                h.take(set, "hudOem", "别的", 0);
                eq("mid", set.get("hudOem"));
                yes(!h.take(set, "theme", "cat", 0) && !set.containsKey("theme"), "别的设置也收了");
                h.take(set, "hudAim", true, 1000);
                eq("{hudOem=mid}", set.toString());
                for (long up : new long[]{1000, 120999, 121000}) {
                    Map<String, Object> m = Json.map();
                    h.fill(m, null, up);
                    eq(up < 121000, m.get("hudAim"));
                }
                h.take(set, "hudAim", true, 200000);
                h.take(set, "hudAim", false, 200001);
                h.fill(set, null, 200002);
                eq(false, set.get("hudAim"));
            });
            g.test("在车上把辅助驾驶和导航的显示关掉，应用自己换成大排法；打开一个就换回来；重启还认得", () -> {
                try (FakeQnx q = new FakeQnx(0, false)) {
                    Sim s = new Sim(tmp(), UiTests.SCREENS);
                    s.qnx(q);
                    s.onStart = c -> c.qnxLink(true);
                    s.start();
                    VirtualCar v = new VirtualCar(q);
                    // 网页收到的那份设置
                    java.util.concurrent.Callable<Object> sent = () -> { v.step(0.02); return Json.obj(Json.parseObj(s.app().live.diff(0, 0, 0)).get("set")).get("hudMid"); };
                    // 等它看完旧日志、开始跟着读再改：夹在中间写的那一行谁也收不到
                    T.await("读到全部显示", 20000, () -> { sent.call(); return s.app().live.get("hudFw") != null && q.ran.stream().anyMatch(x -> x.endsWith(" -W")); });
                    eq(false, sent.call());
                    v.set("hudDrv", 0);
                    v.set("hudNavi", 0);
                    T.await("换成大排法", 8000, () -> Boolean.TRUE.equals(sent.call()));
                    v.set("hudNavi", 1);
                    T.await("换回来", 8000, () -> Boolean.FALSE.equals(sent.call()));
                    LiveTests.ask(new PageApi(s.app()), "web", "set", Json.map("hudOem", "mid", "hudAim", true, "hudBoxX", 250.4));
                    eq("true true 250", s.app().web().get("hudMid") + " " + s.app().web().get("hudAim") + " " + s.app().web().get("hudBoxX"));
                    LiveTests.ask(new PageApi(s.app()), "web", "set", Json.map("hudOem", "auto"));
                    eq(false, s.app().web().get("hudMid"));
                    v.set("hudNavi", 0);
                    T.await("又换成大排法", 8000, () -> Boolean.TRUE.equals(sent.call()));
                    s.quit();
                    s.onStart = c -> c.qnxLink(false);
                    s.start();
                    eq("true false 250", s.app().web().get("hudMid") + " " + s.app().web().get("hudAim") + " " + s.app().web().get("hudBoxX"));
                    s.quit();
                }
            });
        });
        SUITES.put("高德导航", g -> {
            g.test("转向、下一个转向、出口、电子眼、服务区；没有了就清掉", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                a.got(turn(2, 420, "NEXT_NEXT_TURN_ICON", 5, "NEXT_SEG_REMAIN_DIS", 1400, "NEXT_NEXT_ROAD_NAME", "京藏高速", "LIMITED_SPEED", 60, "CAMERA_DIST", 350, "CAMERA_TYPE", 0, "CAMERA_SPEED", 60,
                        "SAPA_DIST", 1800, "SAPA_TYPE", 0, "SAPA_NAME", "清河服务区", "ROUTE_ALL_DIS", 8200, "EXIT_NAME_INFO", "出口 12B"), 1000);
                eq("2 420 北四环西路 学院路 7760 1040 60 350", b.v.get("navIcon") + " " + b.v.get("navDist") + " " + b.v.get("navRoad") + " " + b.v.get("navCur") + " " + b.v.get("navLeft") + " " + b.v.get("navTime") + " " + b.v.get("limit") + " " + b.v.get("camDist"));
                eq("{\"i\":5,\"d\":1400,\"r\":\"京藏高速\"}", b.v.get("navNext"));
                eq("{\"d\":350,\"k\":0,\"v\":60}", b.v.get("cam"));
                eq("{\"d\":1800,\"k\":0,\"n\":\"清河服务区\"}", b.v.get("sapa"));
                eq("[正在导航]", b.said.toString());
                a.got(turn(3, 200), 2000);
                for (String k : new String[]{"camDist", "cam", "sapa", "navNext", "limit", "navExit"}) yes(!b.v.containsKey(k), "过去了的还留着：" + k);
                a.got(msg(10019, "EXTRA_STATE", 9), 3000);
                eq("{}", b.v.toString());
                eq("[正在导航, 导航结束]", b.said.toString());
            });
            g.test("不认识的转向编号改用通用的那个；巡航时没有转向", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                a.got(turn(77, 420, "ICON", 11, "ROUNG_ABOUT_NUM", 3), 1000);
                eq(11, b.v.get("navIcon"));
                eq("3", b.v.get("navRound"));
                a.got(turn(65, 420), 1000);
                eq(65, b.v.get("navIcon"));
                a.got(turn(0, 0, "TYPE", 2, "ICON", 0, "LIMITED_SPEED", 80), 1500);
                eq("{limit=80, navCur=学院路}", b.v.toString());
                a.got(msg(60021, "curRoadName", "知春路"), 1600);
                eq("知春路", b.v.get("navCur"));
            });
            g.test("车道：哪几条能走，一条里只有一个箭头能走的也分得清", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                a.got(msg(13012, "EXTRA_DRIVE_WAY", LANES), 1000);
                eq("[{\"d\":\"l\",\"ok\":true},{\"d\":\"slr\",\"ok\":true,\"h\":\"l\"},{\"d\":\"sr\",\"ok\":false},{\"d\":\"\",\"ok\":true}]", b.v.get("lanes"));
                a.got(msg(13012, "EXTRA_DRIVE_WAY", "{\"drive_way_enabled\":false,\"drive_way_size\":0,\"drive_way_info\":[]}"), 1000);
                eq("{}", b.v.toString());
            });
            g.test("红绿灯：路线和巡航两套编号不会认反，数完就收掉", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                a.got(msg(60073, "trafficLightStatus", 1, "dir", 1, "redLightCountDownSeconds", 20, "waitRound", 1), 1000);
                eq("{\"c\":1,\"s\":20,\"d\":2,\"w\":1}", b.v.get("light"));
                a.got(msg(60073, "trafficLightStatus", 4, "dir", 4, "redLightCountDownSeconds", 25, "greenLightLastSecond", 12), 2000);
                eq("{\"c\":2,\"s\":12,\"d\":9}", b.v.get("light"));
                a.tick(2000 + 14900);
                yes(b.v.containsKey("light"), "收早了");
                a.tick(2000 + 15100);
                eq("{}", b.v.toString());
                // 巡航：0 是红，1 是绿
                a.got(msg(60073, "trafficLightStatus", 1, "dir", 2, "redLightCountDownSeconds", 25, "lightsData", "[{\"status\":0,\"countdown\":16,\"dir\":1,\"waitNum\":0,\"showType\":1},{\"status\":1,\"countdown\":25,\"dir\":2,\"waitNum\":0,\"showType\":1}]", "lightsCount", 2), 30000);
                eq("{\"c\":2,\"s\":25,\"d\":9}", b.v.get("light"));
                eq("[{\"c\":1,\"s\":16,\"d\":2},{\"c\":2,\"s\":25,\"d\":9}]", b.v.get("lights"));
                a.got(msg(60073, "lightsData", "[]", "clearLights", true), 31000);
                eq("{}", b.v.toString());
            });
            g.test("路况合并相邻的同一种，区间测速过了就清掉", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                a.got(msg(13011, "EXTRA_TMC_SEGMENT", "{\"tmc_segment_enabled\":true,\"tmc_info\":[{\"tmc_status\":\"10\",\"tmc_segment_distance\":\"300\"},{\"tmc_status\":\"1\",\"tmc_segment_distance\":\"2600\"},{\"tmc_status\":1,\"tmc_segment_distance\":400},{\"tmc_status\":\"4\",\"tmc_segment_distance\":\"900\"},{\"tmc_status\":\"-1\",\"tmc_segment_distance\":\"50\"}]}"), 1000);
                eq("[[10,300],[1,3000],[4,900],[0,50]]", b.v.get("tmc"));
                a.got(msg(12110, "LIMITED_SPEED", 100, "AVERAGE_SPEED", 98, "END_DISTANCE", 1100f), 1000);
                eq("{\"d\":1100,\"a\":98,\"v\":100}", b.v.get("section"));
                a.got(msg(12110, "LIMITED_SPEED", 100, "AVERAGE_SPEED", 98, "END_DISTANCE", 0f), 1000);
                yes(!b.v.containsKey("section"), "区间没清");
            });
            g.test("等红灯很久没有新消息也留着，心跳会续上，两分半什么都没有才收", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                a.got(turn(2, 420), 1000);
                a.tick(100000);
                eq(2, b.v.get("navIcon"));
                int n = b.times;
                a.got(msg(10019, "EXTRA_STATE", 40), 140000);
                yes(b.times > n + 4, "心跳没有续上");
                a.tick(289000);
                eq(2, b.v.get("navIcon"));
                a.tick(291000);
                eq("{}", b.v.toString());
                eq("[正在导航, 等高德地图车机版开始导航]", b.said.toString());
            });
            g.test("乱七八糟的内容不出错也不显示", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                char[] big = new char[70000];
                Arrays.fill(big, '[');
                for (Map<String, Object> m : Arrays.asList(msg(13012, "EXTRA_DRIVE_WAY", "{坏的"), msg(13012), msg(13012, "EXTRA_DRIVE_WAY", new String(big)), msg(13011, "EXTRA_TMC_SEGMENT", "[1,2]"), msg(60073, "trafficLightStatus", "红"), msg(60073, "lightsData", "{}"),
                        msg(10019, "EXTRA_STATE", "x"), turn(-5, -9), turn(2, Integer.MAX_VALUE, "NEXT_ROAD_NAME", 5, "ROUTE_REMAIN_DIS", -3, "ROUTE_REMAIN_TIME", Double.NaN), msg(99999), Json.map("x", 1), Json.map("KEY_TYPE", "10001"))) a.got(m, 1000);
                for (String k : b.v.keySet()) yes(k.equals("navIcon") || k.equals("navCur"), "显示了 " + b.v);
            });
            g.test("车上自带的高德：日志里读得到在不在导航、几点到", () -> {
                Logs p = new Logs();
                LiveTests.Got o = new LiveTests.Got();
                p.feed(OWN + "[6510] times=10:05", 1000, false, o);
                p.feed(OWN + "[6306] tbtstate=1", 1010, false, o);
                eq("{mapEta=605.0, mapOn=1.0}", o.v.toString());
                // 2 是没有路线、只写着车道，4 是导航结束
                for (String[] s : new String[][]{{"2", "0.0"}, {"3", "1.0"}, {"4", "0.0"}, {"1", "1.0"}, {"0", "0.0"}}) {
                    p.feed(OWN + "[6306] tbtstate=" + s[0], 2000, false, o);
                    eq(s[0] + " " + s[1], s[0] + " " + o.v.get("mapOn"));
                }
                p.feed(OWN + "[6510] times=00:07", 3000, false, o);
                eq(7.0, o.v.get("mapEta"));
                // 刚接上时看的旧日志：在不在导航算数，几点到等新写的
                Logs q = new Logs();
                LiveTests.Got n = new LiveTests.Got();
                q.feed(OWN + "[6510] times=10:05", 1000, true, n);
                q.feed(OWN + "[6306] tbtstate=3", 1000, true, n);
                q.caughtUp(1000, n);
                eq("{mapOn=1.0}", n.v.toString());
            });
            g.test("车上自带的高德：只有几点到；公版在导航时听公版的，结束了、没声音了就收回", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                Live l = new Live("试");
                a.installed(true);
                // 没在导航时那一行写的是现在几点，不能当成几点到
                l.give("mapOn", 0.0, 1000, false);
                l.give("mapEta", 605.0, 1000, false);
                a.own(l, 1000);
                eq("{}", b.v.toString());
                l.give("mapOn", 1.0, 2000, false);
                a.own(l, 2000);
                eq("{navEta=\"10:05\"}", b.v.toString());
                a.got(turn(2, 420), 3000);
                a.own(l, 3000);
                yes(b.v.containsKey("navIcon") && !b.v.containsKey("navEta"), "两边的混在一起了：" + b.v);
                a.got(msg(10019, "EXTRA_STATE", 9), 4000);
                a.own(l, 4000);
                eq("{navEta=\"10:05\"}", b.v.toString());
                eq("[等高德地图车机版开始导航, " + ONLY + ", 正在导航, 导航结束, " + ONLY + "]", b.said.toString());
                // 那一行隔一秒写一次，见过隔半分钟的
                a.own(l, 1000 + 89000);
                eq("{navEta=\"10:05\"}", b.v.toString());
                a.own(l, 1000 + 91000);
                eq("{}", b.v.toString());
                l.give("mapEta", 3.0, 100000, false);
                a.own(l, 100000);
                eq("{navEta=\"00:03\"}", b.v.toString());
                l.give("mapOn", 0.0, 101000, false);
                a.own(l, 101000);
                eq("{}", b.v.toString());
                // 日志断了，或者换了车型配置
                l.give("mapOn", 1.0, 102000, false);
                a.own(l, 102000);
                l.drop("mapOn");
                a.own(l, 103000);
                eq("{}", b.v.toString());
            });
            g.test("没装公版就写没装；装上、卸掉马上改，正在导航时不改", () -> {
                Board b = new Board();
                Amap a = new Amap(b);
                a.installed(false);
                a.installed(false);
                a.installed(true);
                a.got(turn(2, 420), 1000);
                a.installed(true);
                eq("[没装高德地图车机版，装上才有转向, 等高德地图车机版开始导航, 正在导航]", b.said.toString());
                // 正在导航时卸掉：剩下的转向一起收回
                a.installed(false);
                eq("{} 没装高德地图车机版，装上才有转向", b.v + " " + b.said.get(b.said.size() - 1));
                // 改过包名的公版也发一样的广播，照收
                a.got(turn(3, 200), 3000);
                eq("正在导航", b.said.get(b.said.size() - 1));
            });
            g.test("车上自带的高德：跟着日志走，页面上只多一个几点到，导航结束就没有", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.log("HMI.471110", "HMI", "[KanziAlwaysOn.inc][6510] times=09:41");
                    Sim s = LiveTests.linked(f);
                    Cockpit c = s.app();
                    await("跟着读日志", 8000, () -> f.ran.stream().anyMatch(x -> x.endsWith(" -W")));
                    f.log("HMI.471110", "HMI", "[KanziAlwaysOn.inc][6510] times=10:05");
                    f.log("HMI.471110", "HMI", "[KanziAlwaysOn.inc][6306] tbtstate=3");
                    await("几点到", 5000, () -> "10:05".equals(c.live.get("navEta")));
                    eq(ONLY, c.sources().get("高德").state);
                    yes(c.live.get("navIcon") == null && Double.isNaN(c.truth.num(Sig.NAV_ICON, c.pf.up())), "没有转向，却当成有了");
                    f.log("HMI.471110", "HMI", "[KanziAlwaysOn.inc][6510] times=09:52");
                    f.log("HMI.471110", "HMI", "[KanziAlwaysOn.inc][6306] tbtstate=4");
                    await("收回", 5000, () -> c.live.get("navEta") == null);
                    eq("等高德地图车机版开始导航", c.sources().get("高德").state);
                    s.quit();
                }
            });
            g.test("接在核心上：信号表和网页数据表都有，结束后都没有", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                c.amap.got(turn(2, 420), c.pf.up());
                c.amap.got(msg(13012, "EXTRA_DRIVE_WAY", LANES), c.pf.up());
                near(2, c.truth.num(Sig.NAV_ICON, c.pf.up()), 0);
                eq(4, Json.arr(c.live.get("lanes")).size());
                eq("正在导航", c.sources().get("高德").state);
                c.amap.got(msg(10019, "EXTRA_STATE", 2), c.pf.up());
                yes(c.live.get("lanes") == null && c.live.get("navIcon") == null && Double.isNaN(c.truth.num(Sig.NAV_ICON, c.pf.up())), "没清干净");
                s.quit();
            });
        });
        SUITES.put("歌词", g -> {
            g.test("LRC：多个时间、提前量、逐字时间、作词作曲、翻译", () -> {
                eq("[[2000,\"第一句\"],[5500,\"第二 句\"],[8000,\"\"],[61230,\"第一句\"]]", Json.write(Lyrics.parse("[ti:歌名]\n[offset:500]\n[00:00.50]作词 : 某人\n[00:01.00]编曲：某某\n[00:02.50][01:01.73]第一句\n[00:06.0]<00:06.10>第二 <00:06.50>句\n[00:06.00]second line\n[00:08.500]\n")));
                eq(null, Lyrics.parse("没有时间的歌词\n第二行"));
                eq(null, Lyrics.parse("[00:01.00]只有一句"));
                eq(null, Lyrics.parse(null));
                eq("[[0,\"a\"],[1500,\"b\"]]", Json.write(Lyrics.parse("{\"resultCode\":20000,\"AUDIO_LYRIC\":[{\"startTime\":1500,\"time\":900,\"text\":\"b\"},{\"startTime\":0,\"text\":\"a\"}]}")));
                eq(null, Lyrics.parse("{坏的"));
            });
            g.test("播放器给的进度、封面、歌词；换歌马上清掉上一首的", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                Song.Now n = new Song.Now();
                n.id = "7";
                n.title = "一路向西";
                n.artist = "某歌手";
                n.dur = 240000;
                n.pos = 60000;
                n.age = 2000;
                n.play = true;
                n.words = "[00:01.00]第一句\n[00:05.00]第二句";
                c.song.now(n);
                c.song.cover(new byte[]{1, 2, 3});
                eq("一路向西 某歌手 1 240000", c.live.get("title") + " " + c.live.get("artist") + " " + c.live.get("mPlay") + " " + c.live.get("mDur"));
                near(62000, ((Number) c.live.get("mPos")).doubleValue(), 1);
                eq("[[1000,\"第一句\"],[5000,\"第二句\"]]", Json.write(c.live.get("lyrics")));
                yes(c.live.get("mPic") != null && c.song.cover().length == 3, "没有封面");
                // 有的播放器把歌词一句句塞进歌名
                n.title = "正在唱的这一句";
                c.song.now(n);
                eq("一路向西 正在唱的这一句", c.live.get("title") + " " + c.live.get("lyric"));
                n.id = "8";
                n.title = "下一首";
                n.words = "";
                n.age = 90000;
                c.song.now(n);
                yes(c.live.get("lyrics") == null && c.live.get("lyric") == null, "还是上一首的歌词");
                near(0, ((Number) c.live.get("mPos")).doubleValue(), 50);
                c.song.none("没有在播放");
                yes(c.live.get("title") == null && c.live.get("mPos") == null && c.song.cover() == null, "停了还留着");
                s.quit();
            });
            g.test("自己放的 .lrc，GBK 的也认", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                c.pf.inbox().mkdirs();
                Files.write(new File(c.pf.inbox(), "某歌手 - 一路向西.lrc").toPath(), "[00:01.00]从文件来\n[00:02.00]第二句".getBytes("GB18030"));
                Song.Now n = new Song.Now();
                n.title = "一路向西 (Live)";
                n.artist = "某歌手/别人";
                n.play = true;
                c.song.now(n);
                T.await("歌词", 4000, () -> c.live.get("lyrics") != null);
                yes(Json.write(c.live.get("lyrics")).contains("从文件来"), "" + c.live.get("lyrics"));
                s.quit();
            });
            g.test("联网找：打开开关才找，找过的不再问，版本不对的不要", () -> {
                List<String> asked = java.util.Collections.synchronizedList(new ArrayList<>());
                HttpServer web = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                web.createContext("/no", x -> { x.sendResponseHeaders(404, -1); x.close(); });
                web.createContext("/api", x -> {
                    String q = URLDecoder.decode(x.getRequestURI().getRawQuery(), "UTF-8");
                    asked.add(x.getRequestURI().getPath() + " " + q + " " + x.getRequestHeaders().getFirst("User-Agent"));
                    boolean search = x.getRequestURI().getPath().endsWith("/search");
                    byte[] b = (search ? "[{\"trackName\":\"一路向西\",\"artistName\":\"某歌手\",\"duration\":300,\"syncedLyrics\":\"[00:01.00]别的版本\\n[00:02.00]b\"},{\"trackName\":\"一路向西\",\"artistName\":\"某歌手\",\"duration\":241,\"syncedLyrics\":\"[00:01.00]网上来的\\n[00:02.00]b\"}]" : "{\"code\":404}").getBytes(StandardCharsets.UTF_8);
                    x.sendResponseHeaders(search ? 200 : 404, b.length);
                    x.getResponseBody().write(b);
                    x.close();
                });
                web.start();
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                // 别的两家什么也没有
                for (Site t : c.song.nets) { t.site = "http://127.0.0.1:" + web.getAddress().getPort() + (t instanceof Lrclib ? "/api" : "/no"); t.gap = 50; }
                Song.Now n = new Song.Now();
                n.title = "一路向西";
                n.artist = "某歌手";
                n.dur = 240000;
                n.play = true;
                c.song.now(n);
                Thread.sleep(1100);
                eq(0, asked.size());
                yes(!c.song.asked(), "还没问过车主");
                PageApi api = new PageApi(c);
                LiveTests.ask(api, "lrc", "on", true);
                yes(Json.bool(Json.obj(LiveTests.ask(api, "state").get("song")), "online", false), "开关没开");
                T.await("歌词", 4000, () -> c.live.get("lyrics") != null);
                yes(Json.write(c.live.get("lyrics")).contains("网上来的"), "" + c.live.get("lyrics"));
                eq("/api/get track_name=一路向西&artist_name=某歌手&duration=240 car-lyrics/1.0", asked.get(0));
                eq(2, asked.size());
                c.song.none("停");
                c.song.now(n);
                T.await("歌词", 4000, () -> c.live.get("lyrics") != null);
                eq(2, asked.size());
                web.stop(0);
                s.quit();
            });
            SongTests.run(g);
        });
    }

    private static String read(String f) throws Exception { return new String(Files.readAllBytes(new File(f).toPath()), StandardCharsets.UTF_8); }
}
