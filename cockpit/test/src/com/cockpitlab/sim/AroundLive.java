package com.cockpitlab.sim;

import com.cockpitlab.core.cam.CamWire;
import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.net.PhoneSide;
import com.cockpitlab.core.sig.Sig;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.DatagramSocket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import static com.cockpitlab.sim.T.*;

/** 环视从头走到尾：假的 QNX，真的登录、真的收包，一直到手机和小窗。小窗该开哪些、开在哪，见 CamTests。 */
final class AroundLive {
    /** 一台有环视的车。一直有人报挡位和车速，和真的一样 */
    static final class Car implements AutoCloseable {
        /** 几组同时在跑，收画面的端口一共只能往后挪五次，电脑也忙不过来。所以最多三台一起开着 */
        private static final Semaphore ROOM = new Semaphore(3);
        { ROOM.acquireUninterruptibly(); }
        final FakeQnx q = new FakeQnx(0, false);
        final Sim s = UiTests.sim();
        private final ScheduledExecutorService feed = Executors.newSingleThreadScheduledExecutor(x -> { Thread t = new Thread(x, "feed"); t.setDaemon(true); return t; });

        Car() throws Exception {
            q.cam.warm = 150;
            q.clock = () -> s.platform().up();
            s.qnx(q);
            feed.scheduleAtFixedRate(this::say, 0, 200, TimeUnit.MILLISECONDS);
        }

        /** 日志断了，车速挡位还有别处报 */
        volatile boolean silent;

        /** 车上的数据、日志都还在来 */
        private void say() {
            s.feedOnce();
            var a = s.app();
            if (a != null && !silent) a.live.alive(a.pf.up());
        }

        Map<String, Object> act(Object... kv) { return Json.parseObj(new PageApi(s.app()).call(Json.write(Json.map(kv)))); }
        Map<String, Object> set(Object... kv) { return act("act", "camSet", "set", Json.map(kv)); }
        Map<String, Object> cams() { return Json.obj(act("act", "state").get("cams")); }
        Map<String, Object> ring() { return Json.obj(cams().get("ring")); }
        List<Object> list() { return Json.arr(cams().get("list")); }
        Map<String, Object> cam(int n) { return Json.obj(list().get(n - 4)); }
        Map<String, Object> run(int n) { return Json.obj(cam(n).get("run")); }

        Car open() throws Exception {
            eq(null, set("ring", true).get("error"));
            await("查完打开", 5000, () -> Json.bool(ring(), "on", false));
            return this;
        }

        /** 以前顺利开成过、位置也认过，应用启动有一阵了，正在路上开着 */
        Car road() throws Exception {
            open();
            s.app().prefs.set("ringGood", 3, "ringGrow", false);
            act("act", "camSure");
            s.machine.advance(21000);
            s.set(Sig.SPEED, 40.0);
            s.set(Sig.GEAR, "D");
            s.feedOnce();
            return this;
        }

        void turn(int v) { s.set(Sig.TURN, (double) v); s.feedOnce(); }

        /** 原厂开始用摄像头，我们的跟着遭殃：1 画面停住，2 程序退出。0 是用完了 */
        void avm(int how) {
            q.cam.taken = how;
            s.app().live.put("avmOn", how > 0 ? 1 : 0, s.app().pf.up());
        }

        boolean live(int n) { return Json.bool(run(n), "live", false); }

        /** 钟一秒一秒地快进，画面照常在来 */
        void pass(long ms) throws Exception { jump(1000, ms); }
        private void jump(long step, long ms) throws Exception { for (long t = 0; t < ms; t += step) { s.machine.advance(step); say(); Thread.sleep(60); } }

        /** 快进到成立为止。电脑忙的时候真的钟也在走，所以不按次数算 */
        void until(String what, java.util.concurrent.Callable<Boolean> x) throws Exception { until(1000, what, x); }
        /** 要等十几分钟的，一步走得大一点 */
        void until(long step, String what, java.util.concurrent.Callable<Boolean> x) throws Exception { for (int i = 0; i < 100 && !x.call(); i++) jump(step, step); wait(what, 3000, x); }

        /** 开停是不是都隔开了：开过一路、停过一路以后，多久才动下一下。同一路请第二次不算 */
        private void calm(List<FakeQnx.Move> l) {
            for (int i = 1; i < l.size(); i++) {
                FakeQnx.Move a = l.get(i - 1), b = l.get(i);
                if (!a.start() && !b.start() && a.cam() == b.cam()) continue;
                long ms = b.at() - a.at();
                yes(ms >= (i >= left ? 900 : a.start() ? 2100 : 2400), "刚" + (a.start() ? "开" : "停") + "第 " + a.cam() + " 路，" + ms + " 毫秒就" + (b.start() ? "开" : "停") + "第 " + b.cam() + " 路：" + l);
            }
        }

        /** 正在看的手机，最多两部。看同一路的是两部手机，看别的一路还用原来那部 */
        private final List<Watcher> hands = new ArrayList<>();
        Phone phone(int cam) throws Exception {
            for (Watcher w : hands) if (w.room("q" + cam)) return new Phone(this, w, cam);
            Watcher w = new Watcher(s.app(), "测试手机" + (hands.size() + 1));
            hands.add(w);
            return new Phone(this, w, cam);
        }

        /** 手机要看这一路，车机不让，说了什么 */
        String refused(int cam) throws Exception {
            try (Phone x = phone(cam)) {
                wait("说为什么不让看", 3000, () -> !x.said().isEmpty());
                eq(0, x.seen());
                return x.said();
            }
        }

        /** 应用自己记下的环视日志 */
        String log() { StringBuilder b = new StringBuilder(); for (var l : s.app().box.after(0, 500)) if (l.tag.equals("环视")) b.append(l.msg).append('\n'); return b.toString(); }

        /** 没等到的时候，看看应用自己记了什么 */
        String tale() {
            StringBuilder b = new StringBuilder("；在录 " + q.recording() + " 路");
            for (var l : s.app().box.after(0, 500)) if (l.tag.equals("环视") || l.tag.equals("摄像头")) b.append("\n        ").append(l.wall % 100000).append(' ').append(l.msg);
            for (Object o : list()) b.append("\n        ").append(Json.write(Json.obj(o).get("run")));
            return b.toString();
        }

        void wait(String what, long ms, java.util.concurrent.Callable<Boolean> x) throws Exception {
            try { await(what, ms, x); } catch (AssertionError e) { throw new AssertionError(e.getMessage() + tale()); }
        }

        @Override public void close() throws Exception {
            List<FakeQnx.Move> l = new ArrayList<>(q.moves);
            try { feed.shutdownNow(); s.quit(); q.close(); }
            finally { for (DatagramSocket x : held) x.close(); ROOM.release(); }
            calm(l);
            if (rough) return;
            eq(0, q.cam.hurt.get());
            yes(!q.cam.spoilt, "有停住的还在那边就开新的，以后哪一路都开不成了：" + l);
            yes(q.cam.stalls.get() == 0, "刚没的还占着位子，那边一路都没有在跑就又去开，整台车机卡住了 " + q.cam.stalls.get() + " 次：" + l);
            yes(q.cam.full.get() == 0, "四个位子占满了又去开 " + q.cam.full.get() + " 次：" + l);
        }

        /** 就是要试那边已经坏掉的样子 */
        boolean rough;

        /** 正常退出。这以后停得急一点 */
        private int left = Integer.MAX_VALUE;
        void quit() { left = q.moves.size(); s.quit(); }

        private final List<DatagramSocket> held = new ArrayList<>();
        /** 突然没了。录像程序还在往原来的端口发，替它占着，不然会发到同时在跑的别的几组那里 */
        void crash() { s.crash("测试"); hold(); }
        private void hold() {
            for (int i = 4; i < 8; i++) { FakeCamcorder x = q.recorder(i); if (x != null) try { held.add(new DatagramSocket(x.port)); } catch (IOException e) { /* 已经被别的几组占去了 */ } }
        }
    }

    private static boolean taken(int port) { try (DatagramSocket x = new DatagramSocket(port)) { return false; } catch (IOException e) { return true; } }

    /** 手机那头看着一路，收到的都记下来 */
    static final class Phone implements AutoCloseable {
        private final Car c;
        private final Watcher w;
        final Watcher.Feed f;
        final int seat;

        Phone(Car c, Watcher w, int cam) {
            this.c = c;
            this.w = w;
            f = w.add("q" + cam);
            seat = FakeCamcorder.SEAT[cam - 4];
        }

        long first() { return f.first; }
        String said() { return f.said; }
        int seen() { return f.pictures(); }

        void more(int n) throws Exception { int want = seen() + n; c.wait("再来 " + n + " 张", 12000, () -> seen() >= want); }

        /** 收到的是不是都解得开：从完整的一张开始，一张接一张不缺。返回看到几张 */
        int whole() throws IOException {
            Map<Integer, Integer> at = new HashMap<>();
            int n = 0, was = -1, seen = 0;
            for (byte[] b : FakeCamcorder.clip(seat)) if ((b[0] & 31) == 1 || (b[0] & 31) == 5) at.put(sum(b), n++);
            for (CamWire.Frame f : new ArrayList<>(f.got)) {
                if (f.kind == 'C') continue;
                // 前面多四个字节的起始码
                Integer i = at.get(sum(Arrays.copyOfRange(f.data, 4, f.data.length)));
                yes(i != null, "收到了一张录像里没有的画面");
                eq(i % 15 == 0, f.kind == 'K');
                yes(f.kind == 'K' || i == was + 1, "第 " + i + " 张接在第 " + was + " 张后面，会花");
                was = i;
                seen++;
            }
            return seen;
        }

        private static int sum(byte[] b) { return Arrays.hashCode(b); }

        /** 不看这一路了。一路都不看了，这部手机就走了 */
        @Override public void close() { w.drop(f); if (w.idle()) { w.close(); c.hands.remove(w); } }
    }

    /** 别的应用开的录像程序，也录前面那一路 */
    private static final String OTHER = "QcarcamInput=7\nFrameWidth=1280\nFrameHeight=960\nOutputFrameWidth=1280\nOutputFrameHeight=960\nInputFormat=3\nEnableNetworkSink=1\nEnableRTP=1\nPayLoadType=RTP_H264\nFPS=30\nNumFrames=100000\nOutFile=/tmp/fe_1.h264\nRemoteIP=127.0.0.1\nDestPort=9\n";

    /** 手机要改一样摄像头设置，车机怎么回 */
    private static String asked(Car c, String k, Object v) { return Json.str(Json.parseObj(new PhoneSide(c.s.app()).call(Json.write(Json.map("act", "camSet", "set", Json.map(k, v))))), "error", ""); }

    private static long since(long t) { return (System.nanoTime() - t) / 1000000; }

    private static long middle(List<Long> l) { List<Long> s = new ArrayList<>(l); Collections.sort(s); return s.get(s.size() / 2); }

    private static Map<String, Eyes.Pane> panes(Car c) { return c.s.platform().eyes.panes(); }

    /** 某个小窗从 from 起过了多久有画面 */
    private static long shown(Car c, String where, String cam, long from) throws Exception {
        SimEyes e = c.s.platform().eyes;
        c.wait(where + " 出画面", 9000, () -> { Eyes.Pane p = e.panes().get(where); SimEyes.Ring r = p == null ? null : e.ring(p); return r != null && r.cam.equals(cam) && r.got > 0; });
        SimEyes.Ring r = e.ring(e.panes().get(where));
        return (r.from - from) / 1000000 + r.first;
    }

    static void add() {
        T.SUITES.put("环视开关", g -> {
            g.test("开关：先查有没有录像程序，查完才有四路；关掉就一路也没有；手机改不了", () -> {
                try (Car c = new Car()) {
                    eq(0, c.list().size());
                    eq(false, c.ring().get("on"));
                    yes(String.valueOf(c.ring().get("about")).contains("只取画面"), "没有说清楚做什么");
                    eq("手机上不能做这个", asked(c, "ring", true));
                    eq(0, c.list().size());
                    c.open();
                    List<String> ids = new ArrayList<>(), seats = new ArrayList<>();
                    for (Object o : c.list()) { ids.add(Json.str(Json.obj(o), "id", "")); seats.add(Json.str(Json.obj(o), "seat", "")); }
                    eq("[q4, q5, q6, q7]", ids.toString());
                    eq("[rear, right, front, left]", seats.toString());
                    await("查完就退出登录", 2000, () -> c.q.logins() == 0);
                    eq(0, c.q.recorded.get());
                    // 位置还没人看过，不能拿来打转向
                    yes(String.valueOf(c.set("turn", true).get("error")).contains("标对了位置"), "没拦住");
                    eq(null, c.act("act", "camSure").get("error"));
                    eq(null, c.set("turn", true).get("error"));
                    eq(true, c.ring().get("sure"));
                    eq(null, c.set("float", true, "floatWhat", "left").get("error"));
                    await("悬浮窗里是左边", 3000, () -> panes(c).containsKey("float") && panes(c).get("float").cam.equals("q7"));
                    yes(!c.s.app().cams.gauge(), "看摄像头还当是小仪表");
                    eq(null, c.set("ring", false).get("error"));
                    eq(0, c.list().size());
                    eq(false, Json.obj(c.cams().get("set")).get("turn"));
                    // 悬浮窗没有画面可放，换成小仪表
                    eq("gauge", panes(c).get("float").what);
                    yes(c.s.app().cams.gauge(), "小仪表要的数不会去取");
                }
            });

            g.test("没有录像程序、连不上仪表系统：开关不打开，说得清为什么", () -> {
                try (Car c = new Car()) {
                    c.q.noCam = true;
                    c.set("ring", true);
                    await("查完", 5000, () -> c.ring().get("why") != null);
                    yes(String.valueOf(c.ring().get("why")).contains("没有录像程序"), "没说原因：" + c.ring().get("why"));
                    eq(false, c.ring().get("on"));
                    eq(0, c.list().size());
                    c.q.close();
                    c.set("ring", true);
                    await("又查完", 9000, () -> !Json.bool(c.ring(), "busy", true));
                    yes(c.ring().get("why") != null && !Json.bool(c.ring(), "on", true), "连不上也打开了");
                }
            });

            g.test("读回这台车自己的标定；文件不对就用坦克 400 的", () -> {
                try (Car c = new Car()) {
                    c.q.file("/etc/gwalgserver/p02-1/config/avm/camera_info.json", "{\"front\": 3}");
                    c.open();
                    eq(null, c.s.app().prefs.raw("ringLens"));
                    float[] a = c.s.app().cams.mesh("q7", new Eyes.Look("flat", 0, false, 1, 0, 0), 1, 32, 24);
                    eq(33 * 25 * 3, a.length);
                    eq(null, c.s.app().cams.mesh("q7", Eyes.Look.PLAIN, 1, 32, 24));
                }
            });

            g.test("第一次只能停好车再开：在走、不知道停没停都不行", () -> {
                try (Car c = new Car().open()) {
                    c.s.set(Sig.SPEED, 30.0);
                    c.s.set(Sig.GEAR, "D");
                    c.s.feedOnce();
                    yes(c.refused(4).contains("挂 P 挡"), "没说要停好车");
                    yes(String.valueOf(c.cams().get("hold")).contains("挂 P 挡"), "没说要停好车");
                    c.feed.shutdownNow();
                    c.s.machine.advance(9000);
                    yes(String.valueOf(c.cams().get("hold")).contains("实车数据"), "不知道停没停也没拦：" + c.cams().get("hold"));
                    yes(c.refused(4).contains("实车数据"), "不知道停没停也没拦");
                    // 等红灯时挡位断了几秒：别处当它停着，这里不算
                    c.s.app().feed(Sig.SPEED, 0, "自检", 10);
                    eq(true, c.s.app().truth.parked(c.s.app().pf.up()));
                    yes(String.valueOf(c.cams().get("hold")).contains("挂 P 挡"), "挂着 D 挡等红灯也放行了：" + c.cams().get("hold"));
                    yes(c.refused(4).contains("挂 P 挡"), "挂着 D 挡等红灯也放行了");
                    eq(0, c.q.recorded.get());
                }
            });

            g.test("头三次打开先记一笔；开着的时候车机重启，下次停用，点再试才恢复", () -> {
                try (Car c = new Car().open()) {
                    c.act("act", "camSure");
                    eq(null, c.act("act", "camTry", "side", "left").get("error"));
                    shown(c, "center", "q7", System.nanoTime());
                    yes(c.s.app().prefs.raw("camMark") != null, "没有先记下");
                    c.s.reboot("测试");
                    c.hold();
                    c.q.cam.reboot();
                    // 开机后多少毫秒从头算了，和重启以前的不能放在一起比
                    c.q.moves.clear();
                    var b = c.s.start();
                    // 上次连着车辆接口的时候重启过，它也要人点了才再连。挡位和车速由别处报
                    c.feed.scheduleAtFixedRate(() -> { b.feedText(Sig.GEAR, "P", "自检", 10); b.feed(Sig.SPEED, 0, "自检", 10); }, 0, 200, TimeUnit.MILLISECONDS);
                    yes(String.valueOf(c.cams().get("trouble")).contains("车机重启"), "没有停用：" + c.cams().get("trouble"));
                    eq(true, c.cams().get("locked"));
                    yes(c.act("act", "camTry", "side", "left").get("error") != null, "停用了还能开");
                    c.act("act", "camAgain");
                    eq(null, c.cams().get("trouble"));
                    await("知道挂着 P 挡", 3000, () -> c.cams().get("hold") == null);
                    var p = b.prefs;
                    // 已经有画面的那一路再点，不算新开一次，所以每次换一路
                    String[][] l = {{"left", "q7"}, {"right", "q5"}, {"rear", "q4"}, {"front", "q6"}};
                    for (int i = 0; i < 4; i++) {
                        boolean tap = i < 2;
                        eq(null, (tap ? c.act("act", "camTry", "side", l[i][0]) : c.set("float", true, "floatWhat", l[i][0])).get("error"));
                        shown(c, tap ? "center" : "float", l[i][1], System.nanoTime());
                        eq(i < 3, p.raw("camMark") != null);
                        int n = Math.min(3, i + 1);
                        c.until("记一次顺利", () -> p.num("ringGood", 0) == n && p.raw("camMark") == null);
                        if (tap) c.until("收", () -> panes(c).isEmpty());
                    }
                }
            });

            g.test("设置页的小图：慢慢地来，没人看就停", () -> {
                try (Car c = new Car().open()) {
                    byte[][] b = {null};
                    await("有图", 9000, () -> (b[0] = c.s.app().cams.peek("q4", 320)) != null);
                    var img = javax.imageio.ImageIO.read(new ByteArrayInputStream(b[0]));
                    eq(320, img.getWidth());
                    int sky = img.getRGB(110, 20);
                    yes((sky >> 16 & 255) > (sky & 255) + 60, "后面镜头的天是橙的，这里是 " + Integer.toHexString(sky));
                    await("没人看就停", 9000, () -> c.s.machine.camsOpen.get() == 0);
                }
            });
        });

        T.SUITES.put("环视观看", g -> {
            g.test("手机看一路：原样转发，看着的时候一直登录着；后来的马上有画面；都走了再留十分钟才停掉、删干净、退出登录", () -> {
                try (Car c = new Car().open()) {
                    c.s.app().prefs.set("ringGrow", false);
                    Phone a = c.phone(4);
                    a.more(40);
                    yes(a.f.kinds.toString().startsWith("LCK"), "开头是 " + a.f.kinds);
                    yes(a.whole() >= 38, "少了");
                    eq("[0, 0, 10000, 10000, 0, 10000, 0, 10000, 10000, 10000, 10000, 10000]", String.valueOf(a.f.lay.get("at")));
                    eq(1, c.q.recording());
                    eq(1, c.q.logins());
                    Phone b = c.phone(4);
                    b.more(20);
                    yes(b.first() < 500 * SLOW, "后来的等了 " + b.first() + " 毫秒");
                    b.whole();
                    eq(1, c.q.recorded.get());
                    System.out.println("  环视 第一个看的 " + a.first() + " 毫秒（录像程序自己要 " + c.q.cam.warm + "），后来的 " + b.first() + " 毫秒");
                    await("算出快慢", 3000, () -> Json.num(c.run(4), "fps", 0) > 26);
                    Map<String, Object> m = c.run(4);
                    eq(true, m.get("live"));
                    eq(2, m.get("users"));
                    eq(0, m.get("lost"));
                    yes(Json.num(m, "first", 0) > 100 && Json.num(m, "kbps", 0) > 300, "状况不对：" + m);
                    // 换摆法不用重连，也不在车机上重做：只把新的表给手机，画面还是原来那些
                    eq(null, c.act("act", "camLook", "id", "q4", "look", Json.map("turn", 90, "zoom", 2)).get("error"));
                    c.wait("给了新的摆法", 3000, () -> a.f.lays == 2 && b.f.lays == 2);
                    near(0.75, Json.num(a.f.lay, "wide", 0), .001);
                    eq("[2500, 7500, 10000, 2500, 2500, 10000, 7500, 7500, 10000, 7500, 2500, 10000]", String.valueOf(a.f.lay.get("at")));
                    eq(null, c.act("act", "camLook", "id", "q4", "look", Json.map("view", "flat", "turn", 0, "zoom", 1)).get("error"));
                    c.wait("给了拉直的表", 3000, () -> a.f.lays == 3);
                    eq(33 * 25 * 3, Json.arr(a.f.lay.get("at")).size());
                    float[] flat = c.s.app().cams.mesh("q4", new Eyes.Look("flat", 0, false, 1, 0, 0), 1, 32, 24);
                    for (int i = 0; i < flat.length; i++) near(flat[i] * 10000, ((Number) Json.arr(a.f.lay.get("at")).get(i)).doubleValue(), .51);
                    a.more(10);
                    yes(!a.f.kinds.toString().contains("J"), "在车机上重新压了");
                    a.whole();
                    eq(1, c.q.recorded.get());
                    a.close();
                    b.close();
                    await("都走了", 5000, () -> Json.num(c.run(4), "users", 9) == 0);
                    c.until(20000, "过了八分钟", () -> c.s.app().pf.up() - c.q.moves.get(0).at() > 500000);
                    eq(1, c.q.recording());
                    c.until(20000, "停掉", () -> c.q.recording() == 0 && c.q.file("/tmp/ck_cam4.cfg") == null);
                    await("记号也去掉、退出登录", 3000, () -> c.s.app().prefs.raw("ringLeft") == null && c.q.logins() == 0);
                    eq(1, c.q.recorded.get());
                    yes(c.q.peak <= 1, "同时登录了 " + c.q.peak + " 个");
                }
            });

            g.test("手机远程看：车上看得见是谁在看；车机上能关，正在看的马上断；手机自己改不了这个开关", () -> {
                try (Car c = new Car().open()) {
                    eq("手机上不能做这个", asked(c, "remote", false));
                    Phone a = c.phone(5);
                    a.more(5);
                    await("车上有提示", 2000, () -> panes(c).containsKey("note"));
                    yes(panes(c).get("note").title.contains("测试手机"), "没写是谁");
                    yes(c.s.app().cams.busy(), "正在看，后台服务会退掉");
                    eq("[测试手机1]", String.valueOf(c.cams().get("who")));
                    yes(!c.s.app().onUi(() -> c.s.app().report()).toString().contains("测试手机"), "报告里带着手机名");
                    eq("true", String.valueOf(c.set("remote", false).get("ok")));
                    await("停了，说为什么", 9000, () -> a.said().equals("车机上关掉了远程看"));
                    await("提示收了", 4000, () -> panes(c).isEmpty());
                    eq("车机上关掉了远程看", c.refused(5));
                    eq("手机上不能做这个", asked(c, "remote", true));
                    eq("手机上不能做这个", asked(c, "ring", false));
                    eq("车机上关掉了远程看", c.refused(5));
                    c.set("remote", true);
                    try (Phone b = c.phone(5)) { b.more(3); }
                }
            });

            g.test("四路一起看：一路接一路地开，都是完整的，一共只登录一个", () -> {
                try (Car c = new Car().open()) {
                    Phone[] l = new Phone[4];
                    long t = System.nanoTime();
                    for (int i = 0; i < 4; i++) l[i] = c.phone(4 + i);
                    for (Phone x : l) c.wait("出画面", 12000, () -> x.first() >= 0);
                    System.out.println("  环视 四路都有画面用了 " + (System.nanoTime() - t) / 1000000 + " 毫秒：" + l[0].first() + "、" + l[1].first() + "、" + l[2].first() + "、" + l[3].first());
                    for (Phone x : l) x.more(45);
                    for (Phone x : l) x.whole();
                    eq(4, c.q.recording());
                    eq(1, c.q.logins());
                    eq(1, c.q.peak);
                    // 车机上按了关，手机马上知道，那边都停掉
                    c.set("ring", false);
                    await("说为什么没有了", 2000, () -> l[0].f.all.contains("车机上关掉了环视摄像头") && l[3].f.all.contains("车机上关掉了环视摄像头"));
                    c.until("都停了", () -> c.q.recording() == 0 && c.q.logins() == 0);
                }
            });

            g.test("连不上：手机上说得清，越试越慢，好了自己接上", () -> {
                try (Car c = new Car().open()) {
                    c.q.others = 8;
                    Phone a = c.phone(4);
                    await("说原因", 20000, () -> a.said().contains("还在试"));
                    yes(c.cam(4).get("bad") != null, "状况里没有原因：" + c.cam(4));
                    c.q.others = 0;
                    c.pass(6000);
                    a.more(5);
                    eq(null, c.cam(4).get("bad"));
                    a.whole();
                }
            });
        });

        T.SUITES.put("环视故障", g -> {
            g.test("丢包、乱序：不花，丢了的等下一张完整的；拔掉再来也接着播", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.loss = 1.5;
                    c.q.cam.swap = 9;
                    Phone a = c.phone(6);
                    a.more(120);
                    int n = a.whole();
                    Map<String, Object> m = c.run(6);
                    yes(Json.num(m, "lost", 0) > 0 && Json.num(m, "dropped", 0) > 0, "没有丢过：" + m);
                    c.q.cam.loss = c.q.cam.swap = 0;
                    // 录像程序自己没了：一秒半没有画面就去看，位子一空出来就重开，手机不用重连
                    long t = c.s.app().pf.up();
                    c.q.recorder(6).kill();
                    c.until("重开了一次", () -> c.q.recorded.get() == 2 && c.q.recording() == 1);
                    long ms = c.s.app().pf.up() - t;
                    yes(ms > 17500 && ms < 60000, "录像程序没了，" + ms + " 毫秒后才重开");
                    a.more(30);
                    System.out.println("  环视 丢百分之一点五：收到 " + n + " 张都不花，" + m.get("lost") + " 个包没到，扔了 " + m.get("dropped") + " 张；录像程序没了，" + ms + " 毫秒后又看了 30 张");
                    yes(!a.w.over, "手机断了");
                    a.whole();
                }
            });

            g.test("一开就崩、一开就退（实车上十次有三次这样）：半秒就看出来；崩了的说清楚，歇够才再开；手机不用重连", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.next(5, "cqqc");
                    Phone a = c.phone(5);
                    c.wait("说崩了", 4000, () -> a.said().contains("车上的录像程序崩了，一般二十秒以内自己重开"));
                    yes(c.log().contains("terminated SIGSEGV"), "没把它留下的话记下来：" + c.log());
                    c.until("又开了一次", () -> c.q.recorded.get() == 2);
                    c.wait("说退了", 4000, () -> a.said().contains("录像程序刚开就退了，自己会再试"));
                    long t = System.nanoTime();
                    c.wait("又开了两次", 9000, () -> c.q.recorded.get() == 4);
                    yes(since(t) < 7000 * SLOW, "一声不响退了的，隔得太久：" + since(t));
                    c.until("有画面", () -> a.first() >= 0);
                    List<Long> l = new ArrayList<>();
                    for (int i = 1; i < c.q.moves.size(); i++) l.add(c.q.moves.get(i).at() - c.q.moves.get(i - 1).at());
                    System.out.println("  环视 崩、退、退、崩：隔 " + l + " 毫秒再开");
                    eq(4, l.size());
                    yes(l.get(0) > 17500 && l.get(3) > 17500, "崩了没歇够：" + l);
                    a.more(5);
                    a.whole();
                    eq(null, c.cam(5).get("bad"));
                }
            });

            g.test("四路一起看，头一路就崩了：都先歇着，别的先开，崩了的最后；都写着为什么", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.next(4, "c");
                    Phone[] l = new Phone[4];
                    for (int i = 0; i < 4; i++) { l[i] = c.phone(4 + i); if (i == 0) c.wait("头一路开了", 5000, () -> c.q.recorded.get() == 1); }
                    for (Phone x : l) c.wait("说为什么", 5000, () -> x.said().contains(x == l[0] ? "车上的录像程序崩了" : "车上的录像程序刚停，要等十几秒才能再开"));
                    eq(1, c.q.recorded.get());
                    c.until("都有画面", () -> Arrays.stream(l).allMatch(x -> x.first() >= 0));
                    eq("[4, 7, 6, 5, 4]", Arrays.toString(c.q.moves.stream().map(FakeQnx.Move::cam).toArray()));
                    for (Phone x : l) { x.more(5); x.whole(); }
                }
            });

            g.test("最早开的那一路自己没了，别的过一秒也停住（实车上见过）：停干净、歇够了再开，不用重启车机", () -> {
                try (Car c = new Car().open()) {
                    Phone[] l = {c.phone(7), c.phone(6), c.phone(4)};
                    for (Phone x : l) x.more(5);
                    c.q.recorder(7).kill();
                    c.wait("先停手", 9000, () -> c.log().contains("几路画面一起断了") && l[2].said().contains("像是卡住了"));
                    c.until("说要一起重开", () -> l[1].said().contains("几路要一起重新打开"));
                    c.until("都自己回来", () -> c.live(4) && c.live(6) && c.live(7));
                    List<FakeQnx.Move> m = c.q.moves;
                    eq("[false, false, true, true, true]", Arrays.toString(m.subList(3, m.size()).stream().map(FakeQnx.Move::start).toArray()));
                    yes(m.get(5).at() - m.get(4).at() > 17500, "没歇够：" + m);
                    for (Phone x : l) { x.more(5); x.whole(); yes(!x.w.over, "手机断了"); }
                    eq(null, c.cam(4).get("bad"));
                }
            });

            g.test("哪一路都一声不响就退，试了半分钟还是这样：告诉用户要重启车机", () -> {
                try (Car c = new Car().open()) {
                    c.rough = c.q.cam.spoilt = true;
                    c.s.app().prefs.set("ringCame", true);
                    Phone a = c.phone(4), b = c.phone(6);
                    c.until("说要重启", () -> a.said().contains("重启车机才会好") && b.said().contains("重启车机才会好"));
                    yes(c.log().contains("系统日志里的 camcorder"), "没去看它在系统日志里说了什么：" + c.log());
                    c.q.cam.spoilt = false;
                    c.until("好了", () -> c.live(4) && c.live(6));
                    eq(null, c.cam(4).get("bad"));
                }
            });

            g.test("画面停住、程序还在：一秒多就说出来；自己好了就不动它，三秒没好就停掉重开", () -> {
                try (Car c = new Car().open()) {
                    c.s.app().prefs.set("ringGrow", false);
                    Phone a = c.phone(4);
                    a.more(20);
                    long t = System.nanoTime();
                    c.q.cam.mute = 1 << 4;
                    c.wait("说停住了", 4000, () -> "画面停住了，正在恢复".equals(c.cam(4).get("bad")));
                    long said = since(t);
                    yes(said < 1800 * SLOW, said + " 毫秒才说");
                    yes(!c.live(4), "停住了还算有画面");
                    c.q.cam.mute = 0;
                    a.more(5);
                    eq(null, c.cam(4).get("bad"));
                    eq("[true]", Arrays.toString(c.q.moves.stream().map(FakeQnx.Move::start).toArray()));
                    c.q.cam.mute = 1 << 4;
                    t = System.nanoTime();
                    c.wait("停掉", 7000, () -> c.q.recording() == 0);
                    long stop = since(t);
                    c.q.cam.mute = 0;
                    c.until("重开", () -> c.q.recorded.get() == 2);
                    a.more(5);
                    System.out.println("  环视 画面停住：" + said + " 毫秒说出来；一直不好的，" + stop + " 毫秒后停掉重开");
                    eq(2, c.q.recorded.get());
                    yes(!a.w.over, "手机断了");
                    a.whole();
                }
            });

            g.test("两路一起崩了：像是硬件被拖住了，先停手，说得清；到时候自己恢复", () -> {
                try (Car c = new Car().open()) {
                    c.s.app().prefs.set("ringGrow", false);
                    Phone a = c.phone(4), b = c.phone(6);
                    a.more(5);
                    b.more(5);
                    c.q.recorder(4).kill();
                    c.q.recorder(6).kill();
                    c.wait("说歇一会儿", 6000, () -> a.said().contains("像是卡住了") && b.said().contains("像是卡住了"));
                    yes(c.log().contains("几路画面一起断了，像是显卡和编码器被拖住了。先停手 25 秒"), "没记下来：" + c.log());
                    c.pass(15000);
                    eq(2, c.q.recorded.get());
                    c.until("自己恢复", () -> c.live(4) && c.live(6));
                    eq(4, c.q.recorded.get());
                    a.more(5);
                    b.more(5);
                    a.whole();
                    b.whole();
                }
            });
        });

        T.SUITES.put("环视占用", g -> {
            g.test("原厂一用就断（停住、退出、挂倒挡三种）：用着的时候不开也不停，说原车在用；用完自己回来，左右又热上，打转向照样弹", () -> {
                for (int how = 1; how <= 3; how++) try (Car c = new Car().road()) {
                    var a = c.s.app();
                    var said = c.s.platform().eyes.said;
                    eq(null, c.set("turn", true).get("error"));
                    a.onUi(() -> { a.cams.spot("slot:cluster/a", 2, "front", "flat", 480, 270); return null; });
                    c.until("都有画面", () -> c.live(5) && c.live(6) && c.live(7));
                    c.s.set(Sig.SPEED, 8.0);
                    int n = c.q.moves.size();
                    if (how < 3) c.avm(how); else { c.s.set(Sig.GEAR, "R"); c.q.cam.taken = 2; }
                    c.wait("说原车在用", 4000, () -> String.valueOf(said.get("slot:cluster/a")).contains("原车正在用摄像头"));
                    if (how == 1) Thread.sleep(3500);
                    c.pass(20000);
                    eq(n, c.q.moves.size());
                    long t = System.nanoTime();
                    if (how < 3) c.avm(0); else { c.q.cam.taken = 0; c.s.set(Sig.GEAR, "D"); }
                    c.wait("正开着的自己回来", 6000, () -> c.live(6));
                    long own = since(t);
                    java.util.concurrent.Callable<Boolean> both = () -> c.live(5) && c.live(7);
                    if (how == 2) c.wait("左右又热上", 12000, both); else c.until("左右又热上", both);
                    String side = how == 3 ? "" : "，左右 " + since(t) + " 毫秒热好";
                    yes(own < 2800 * SLOW, "过了 " + own + " 毫秒才回来");
                    // 程序没走、只是停住的，接着用，不重开
                    if (how == 1) eq(n, c.q.moves.size());
                    c.wait("不再说了", 2000, () -> "".equals(said.get("slot:cluster/a")));
                    t = System.nanoTime();
                    c.turn(2);
                    long ms = shown(c, "center", "q7", t);
                    System.out.println("  环视 原厂用完（" + (how == 1 ? "画面停住的" : how == 2 ? "程序退出的" : "倒挡") + "）：正开着的 " + own + " 毫秒回来" + side + "，再打转向 " + ms + " 毫秒有画面");
                }
            });

            g.test("低速打转向，原厂跟着就弹全景：等着看出来了，不抢着开；它收了，灯还亮着就接着弹", () -> {
                try (Car c = new Car().open()) {
                    c.s.app().prefs.set("ringGood", 3, "ringGrow", false);
                    c.act("act", "camSure");
                    c.s.set(Sig.SPEED, 8.0);
                    c.s.set(Sig.GEAR, "D");
                    c.s.feedOnce();
                    // 应用刚启动，左右还没热上
                    eq(null, c.set("turn", true).get("error"));
                    c.turn(2);
                    Thread.sleep(200);
                    c.avm(2);
                    Thread.sleep(2500);
                    eq("[]", c.q.moves.toString());
                    eq(0, panes(c).size());
                    long t = System.nanoTime();
                    c.avm(0);
                    long ms = shown(c, "center", "q7", t);
                    System.out.println("  环视 低速打转向，原厂全景收了 " + ms + " 毫秒后弹出来有画面");
                    yes(ms < 2800 * SLOW, "过了 " + ms + " 毫秒");
                }
            });

            g.test("“全景关了”那一句没听到：车跑起来了、日志断了、过了五分钟，都不再信它还在用", () -> {
                try (Car c = new Car().road()) {
                    var a = c.s.app();
                    var said = c.s.platform().eyes.said;
                    a.onUi(() -> { a.cams.spot("slot:cluster/a", 2, "front", "", 480, 270); return null; });
                    c.wait("有画面", 9000, () -> c.live(6));
                    for (int how = 0; how < 3; how++) {
                        c.s.set(Sig.SPEED, 8.0);
                        c.pass(3000);
                        c.avm(2);
                        c.wait("说原车在用", 4000, () -> String.valueOf(said.get("slot:cluster/a")).contains("原车正在用摄像头"));
                        c.q.cam.taken = 0;
                        c.pass(5000);
                        yes(!c.live(6), "还没说用完就开了");
                        if (how == 0) c.s.set(Sig.SPEED, 60.0);
                        if (how == 1) c.silent = true;
                        c.until(how == 2 ? 5000 : 1000, "自己回来", () -> c.live(6));
                        c.silent = false;
                    }
                    eq(3, c.log().split("原厂用完了", -1).length - 1);
                }
            });
        });

        // 要开四路，时间长，单独一组好和别的一起跑
        T.SUITES.put("环视占用 四处", g -> {
            g.test("中控页面、仪表、悬浮窗、转向小窗四处一起开着：原厂用完，四处都自己回来", () -> {
                for (int how = 1; how <= 2; how++) try (Car c = new Car().road()) {
                    var a = c.s.app();
                    var e = c.s.platform().eyes;
                    String[] all = {"center/eye-front", "slot:cluster/a", "float", "center"}, pages = {all[0], all[1]};
                    a.onUi(() -> { a.cams.spot(all[0], 0, "front", "", 900, 675); a.cams.spot(all[1], 2, "right", "flat", 480, 270); return null; });
                    eq(null, c.set("turn", true, "float", true, "floatWhat", "rear").get("error"));
                    c.s.set(Sig.SPEED, 30.0);
                    c.until("左右热上", () -> c.live(5) && c.live(7));
                    c.turn(2);
                    c.wait("四处都有画面", 15000, () -> Arrays.stream(all).allMatch(w -> e.shot(w, 64) != null));
                    c.s.set(Sig.SPEED, 8.0);
                    c.avm(how);
                    c.wait("四处都停了", 4000, () -> Arrays.stream(all).allMatch(w -> e.shot(w, 64) == null));
                    c.wait("页面上写着原车在用", 4000, () -> Arrays.stream(pages).allMatch(w -> String.valueOf(e.said.get(w)).contains("原车正在用摄像头")));
                    eq(false, panes(c).containsKey("float") || panes(c).containsKey("center"));
                    c.pass(5000);
                    long t = a.pf.up();
                    c.avm(0);
                    Map<String, Long> back = new java.util.LinkedHashMap<>();
                    java.util.concurrent.Callable<Boolean> four = () -> { for (String w : all) if (!back.containsKey(w) && e.shot(w, 64) != null) back.put(w, a.pf.up() - t); return back.size() == all.length; };
                    if (how == 1) c.wait("四处都自己回来", 14000, four); else c.until("四处都自己回来", four);
                    // 四路是一路一路重开的，正打着灯的那一侧先开
                    if (how == 2) eq("center", back.keySet().iterator().next());
                    c.wait("不再说了", 2000, () -> Arrays.stream(pages).allMatch(w -> "".equals(e.said.get(w))));
                    System.out.println("  环视 原厂用完（" + (how == 1 ? "画面停住的" : "程序退出的") + "），过了多少毫秒回来：" + back);
                }
            });
        });

        T.SUITES.put("环视没画面", g -> {
            g.test("录像程序自己退出：两三秒就知道，把它说的话告诉用户；好了自己接上", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.quits = "SIM_ONLY Error: qcarcam_open failed";
                    Phone a = c.phone(4);
                    long t = System.nanoTime();
                    c.wait("说原因", 9000, () -> a.said().contains("录像程序自己退出了：SIM_ONLY Error: qcarcam_open failed"));
                    long ms = (System.nanoTime() - t) / 1000000;
                    yes(ms < 4000 * SLOW, "等了 " + ms + " 毫秒才说");
                    yes(c.log().contains("程序已经没了") && c.log().contains("session 1\nSIM_ONLY input 4"), "日志里没有它说的话：" + c.log());
                    c.q.cam.quits = null;
                    a.more(10);
                    a.whole();
                    eq(null, c.cam(4).get("bad"));
                }
            });

            g.test("程序在跑，就是没有包过来：说清卡在哪，两头的情况记进日志；有一样读不完，也不耽误再试", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.mute = 0xF0;
                    c.q.cam.grow = 300000;
                    c.q.hangOn = "cat /etc/pf.conf";
                    Phone a = c.phone(5);
                    c.wait("说原因", 14000, () -> a.said().contains("录像程序录到了画面，但没有发过来"));
                    // 读这些按真的钟，不快进：歇着的那十几秒足够读完
                    long t = c.s.app().pf.up();
                    c.wait("记全了", 9000, () -> c.log().contains("系统日志里的 camcorder"));
                    eq(1, c.q.recorded.get());
                    c.until("又开了一次", () -> c.q.recorded.get() == 2);
                    long ms = c.s.app().pf.up() - t;
                    yes(ms < 24000, "读东西耽误了再试：" + ms + " 毫秒");
                    String log = c.log();
                    for (String x : new String[]{"程序在跑（", "还没有包过来，往它的端口 [", "那边开着的 UDP：\nudp ", "收到 0 个包，没有画面。画面文件 ", "程序还在跑（", "画面文件第 5 秒时 ", "没交给任何程序的 0 个", "/etc/vidc_enc_test_cfg.txt：\n# SIM_ONLY", "/etc/rtp.cfg：\n什么也没有"})
                        yes(log.contains(x), "日志里没有“" + x + "”：" + log);
                    for (String x : c.q.ran) yes(!x.startsWith("use ") && !x.equals("slog2info"), "不该跑 " + x);
                    c.q.cam.mute = 0;
                    a.more(10);
                    a.whole();
                }
            });

            g.test("记情况不着急：几路都等着开的时候先开，开完才去读", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.quits = "SIM_ONLY Error: qcarcam_open failed";
                    c.phone(4);
                    c.wait("第一路没开成", 5000, () -> Json.num(c.run(4), "tries", 0) == 1);
                    for (int i = 5; i < 8; i++) c.phone(i);
                    c.wait("读了", 30000, () -> c.q.ran.contains("cat /etc/vidc_enc_test_cfg.txt"));
                    List<String> l = new ArrayList<>(c.q.ran);
                    long n = l.subList(0, l.indexOf("cat /etc/vidc_enc_test_cfg.txt")).stream().filter(x -> x.startsWith("camcorder ")).map(x -> x.replaceAll("\\D+", "")).distinct().count();
                    yes(n == 4, "只开了 " + n + " 路就去读了：" + l);
                }
            });

            g.test("中间有只放行回话的防火墙：敲一下门画面就来；记住，下一路一开就敲", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.wall = 1;
                    Phone a = c.phone(4);
                    a.more(10);
                    c.wait("记住要敲门", 3000, () -> Boolean.TRUE.equals(c.s.app().prefs.raw("ringKnock")));
                    eq(1, c.q.recorded.get());
                    Phone b = c.phone(6);
                    b.more(5);
                    yes(b.first() < 3500 * SLOW, "下一路等了 " + b.first() + " 毫秒");
                    System.out.println("  环视 要敲门的：头一路 " + a.first() + " 毫秒，下一路 " + b.first() + " 毫秒");
                    a.whole();
                }
            });

            g.test("一直被防火墙挡着：说是防火墙，不说成录像程序的毛病", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.wall = 2;
                    Phone a = c.phone(4);
                    c.wait("说原因", 14000, () -> a.said().contains("被系统的防火墙挡住了"));
                    yes(String.valueOf(c.cam(4).get("bad")).contains("防火墙"), "状况里没有：" + c.cam(4));
                    yes(Json.write(c.s.app().report()).contains("被系统的防火墙挡住了"), "上报里没有原因");
                }
            });

            g.test("别的应用也在录：没有画面就请用户先关掉它，自己不去停；它走了就好", () -> {
                try (Car c = new Car().open()) {
                    FakeCamcorder other = c.q.stranger("/tmp/fe_1.cfg", OTHER);
                    c.q.cam.mute = 1 << 4;
                    Phone a = c.phone(4);
                    c.wait("说原因", 14000, () -> a.said().contains("别的应用正在录环视，先关掉它"));
                    yes(!other.dead, "把别人的停了");
                    yes(c.log().contains("别的应用也在录，不去动它：" + other.pid + " camcorder"), "没记下是谁：" + c.log());
                    other.kill();
                    c.q.cam.mute = 0;
                    c.until("它走了就好", () -> c.live(4));
                    a.more(5);
                    a.whole();
                }
            });
        });

        T.SUITES.put("环视内存", g -> {
            g.test("画面文件在变大：几秒就看得出来，马上换成一次只录五分钟；长得再快也不过上限", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.grow = 3000000;
                    Phone a = c.phone(4);
                    a.more(5);
                    yes(c.q.file("/tmp/ck_cam4.cfg").contains("NumFrames=324000\n"), "头一次也要有个头");
                    c.until("看清楚了", () -> Boolean.TRUE.equals(c.s.app().prefs.raw("ringGrow")));
                    c.until("换成短的", () -> c.q.recorded.get() == 2 && c.live(4));
                    yes(c.q.file("/tmp/ck_cam4.cfg").contains("NumFrames=9000\n"), "没有换成五分钟");
                    a.more(10);
                    yes(Json.num(c.run(4), "tries", 9) == 0, "换新的算成没成了");
                    int n = c.q.recorded.get();
                    c.q.cam.grow = 2000000000;
                    c.until("换新的", () -> c.q.recorded.get() > n);
                    yes(c.log().contains("换新的接着录"), "没记下来");
                    c.q.cam.grow = 0;
                    a.more(5);
                    yes(!a.w.over, "手机断了");
                    a.whole();
                    eq(1, c.q.recording());
                }
            });

            g.test("没有画面文件（车上就是这样）：五秒就看得出来，以后一次录三小时", () -> {
                try (Car c = new Car().open()) {
                    Phone a = c.phone(4);
                    a.more(5);
                    c.pass(4000);
                    c.wait("看清楚了", 3000, () -> Boolean.FALSE.equals(c.s.app().prefs.raw("ringGrow")));
                    eq(null, c.run(4).get("fileKB"));
                    // 换新的要断一下，所以头一次就录三小时
                    c.pass(60000);
                    eq(1, c.q.recorded.get());
                    yes(c.q.file("/tmp/ck_cam4.cfg").contains("NumFrames=324000\n"), "不是三小时");
                }
            });

            g.test("快录满了：几路一起换新的，后开的先停，最早开的最后停；不算没成，手机不用重连", () -> {
                try (Car c = new Car().open()) {
                    c.s.app().prefs.set("ringGrow", false);
                    Phone[] l = {c.phone(4), c.phone(5), c.phone(6)};
                    for (Phone x : l) x.more(5);
                    c.until(600000, "停了", () -> c.q.moves.size() > 3);
                    c.wait("又都开了", 30000, () -> c.q.recorded.get() == 6 && c.live(4) && c.live(5) && c.live(6));
                    List<FakeQnx.Move> m = c.q.moves;
                    List<Integer> first = new ArrayList<>(), gone = new ArrayList<>();
                    for (FakeQnx.Move x : m.subList(0, 3)) first.add(0, x.cam());
                    for (FakeQnx.Move x : m.subList(3, 6)) { yes(!x.start(), "没停完就开：" + m); gone.add(x.cam()); }
                    eq(first, gone);
                    yes(m.get(3).at() - m.get(0).at() > 10700000, "换早了：" + m);
                    for (Phone x : l) { x.more(5); x.whole(); yes(!x.w.over, "手机断了"); }
                    for (int i = 4; i < 7; i++) eq(0, (int) Json.num(c.run(i), "tries", 9));
                }
            });

            g.test("有画面文件、不变大：一次录三小时；大小报得出来", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.file = true;
                    Phone a = c.phone(4);
                    a.more(5);
                    c.until("看清楚了", () -> Boolean.FALSE.equals(c.s.app().prefs.raw("ringGrow")));
                    eq(1, c.q.recorded.get());
                    yes(c.run(4).get("fileKB") != null && c.run(4).get("logKB") != null && Json.num(c.run(4), "port", 0) > 46000, "状况里没有：" + c.run(4));
                    yes(c.q.file("/tmp/ck_cam4.cfg").contains("NumFrames=324000\n"), "不是三小时");
                }
            });
        });

        T.SUITES.put("环视登录", g -> {
            g.test("读日志的一直登录着：环视另占一个，最多两个，日志不断", () -> {
                try (Car c = new Car()) {
                    c.s.app().onUi(() -> { c.s.app().qnxLink(true); return null; });
                    await("日志登录了", 5000, () -> c.q.logins() == 1);
                    c.open();
                    Phone a = c.phone(4);
                    a.more(10);
                    eq(2, c.q.logins());
                    c.q.put("turnL", 1);
                    await("日志照样在读", 3000, () -> c.s.app().live.get("turn") != null);
                    c.set("ring", false);
                    c.until("环视退出来，日志还在", () -> c.q.logins() == 1 && c.q.recording() == 0);
                    eq(2, c.q.peak);
                }
            });

            g.test("登录断了：录像程序跟着停的，再登录歇一下重开；还在跑的，画面不断也不重开", () -> {
                for (boolean hardy : new boolean[]{false, true}) try (Car c = new Car().open()) {
                    c.q.cam.hardy = hardy;
                    Phone a = c.phone(4);
                    a.more(20);
                    eq(1, c.q.logins());
                    long t = c.s.app().pf.up();
                    c.q.dropAll();
                    if (hardy) {
                        a.more(30);
                        c.until("再登录，去看了", () -> c.log().contains("原来开着 1 路，还在跑的 1 路"));
                        eq(1, c.q.logins());
                        eq(1, c.q.recorded.get());
                    } else {
                        c.until("重开", () -> c.q.recorded.get() == 2);
                        long ms = c.s.app().pf.up() - t;
                        // 快进的时候，重新登录那半秒要算成好几秒
                        yes(ms > 17500 && ms < 60000, "登录断了，" + ms + " 毫秒后才重开");
                        a.more(10);
                        System.out.println("  环视 登录断了，" + ms + " 毫秒后重开");
                    }
                    yes(!a.w.over, "手机断了");
                    a.whole();
                    eq(1, c.q.recording());
                }
            });

            g.test("照车上的快慢算：登录一秒多，一条命令三十多毫秒，录像程序自己要 0.7 秒", () -> {
                try (Car c = new Car().open()) {
                    c.q.slow = 1200;
                    c.q.lag = 33;
                    c.q.cam.warm = 700;
                    Phone[] l = new Phone[4];
                    for (int i = 0; i < 4; i++) l[i] = c.phone(4 + i);
                    for (Phone x : l) c.wait("出画面", 20000, () -> x.first() >= 0);
                    List<Long> t = new ArrayList<>();
                    for (Phone x : l) t.add(x.first());
                    Collections.sort(t);
                    System.out.println("  环视 照车上的快慢，四路各等了 " + t + " 毫秒");
                    yes(t.get(0) < 4000 * SLOW && t.get(3) < 11000 * SLOW, "慢了：" + t);
                }
            });
        });

        T.SUITES.put("环视收尾", g -> {
            g.test("应用突然没了，录像程序还在跑：下次启动停掉自己开的，别人开的不动", () -> {
                try (Car c = new Car().open()) {
                    c.q.cam.hardy = true;
                    FakeCamcorder other = c.q.stranger("/tmp/fe_1.cfg", OTHER);
                    Phone a = c.phone(4), b = c.phone(5);
                    a.more(5);
                    b.more(5);
                    eq(3, c.q.recording());
                    // 0.6.0 留下的设置，用不着了
                    c.s.app().prefs.set("ringHow", 1, "ringStay", true);
                    c.crash();
                    Thread.sleep(300);
                    eq(3, c.q.recording());
                    c.s.start();
                    yes(c.s.app().prefs.raw("ringLeft") != null, "没有记下来");
                    yes(c.s.app().prefs.raw("ringHow") == null && c.s.app().prefs.raw("ringStay") == null, "旧设置还在");
                    Thread.sleep(300);
                    eq(3, c.q.recording());
                    c.until("停掉自己的", () -> c.q.recording() == 1);
                    yes(!other.dead, "把别人的停了");
                    await("删掉文件", 3000, () -> c.q.file("/tmp/ck_cam4.cfg") == null && c.q.file("/tmp/ck_cam5.cfg") == null);
                    yes(c.q.file("/tmp/fe_1.cfg") != null, "删了别人的文件");
                    await("记号去掉", 3000, () -> c.s.app().prefs.raw("ringLeft") == null);
                    for (String x : c.q.ran) yes(!x.startsWith("kill") || !x.endsWith(" " + other.pid), "去停别人的：" + x);
                }
            });

            g.test("关掉环视、没人看了：后开的先停，最早开的最后停", () -> {
                try (Car c = new Car().open()) {
                    c.s.app().prefs.set("ringGrow", false);
                    Phone a = c.phone(6);
                    a.more(5);
                    Phone[] l = {c.phone(4), c.phone(5), c.phone(7)};
                    for (Phone x : l) x.more(5);
                    // 最早开的那一路先没人看，别的还要：都不停
                    a.close();
                    c.until(60000, "过了一刻钟", () -> c.s.app().pf.up() - c.q.moves.get(0).at() > 900000);
                    eq(4, c.q.moves.size());
                    for (Phone x : l) { x.more(5); x.close(); }
                    c.set("ring", false);
                    c.until("都停了", () -> c.q.recording() == 0);
                    List<Integer> m = new ArrayList<>();
                    for (FakeQnx.Move x : c.q.moves) m.add(x.cam());
                    eq("[6, 7, 5, 4, 4, 5, 7, 6]", m.toString());
                }
            });

            g.test("只剩最后一路要停：先按 Ctrl-C，让它收拾好再退；不理的两秒后照旧 kill，以后不再按；前面几路都是 kill", () -> {
                for (int how = 0; how < 3; how++) try (Car c = new Car().open()) {
                    c.q.cam.ctrl = how;
                    c.s.app().prefs.set("ringGrow", false);
                    Phone a = c.phone(6), b = c.phone(4);
                    a.more(5);
                    b.more(5);
                    int last = c.q.recorder(6).pid, first = c.q.recorder(4).pid;
                    java.util.function.Supplier<String> kills = () -> Arrays.toString(c.q.ran.stream().filter(x -> x.startsWith("kill")).map(x -> x.replace("" + last, "后").replace("" + first, "先")).toArray());
                    c.set("ring", false);
                    c.until("都停了", () -> c.q.recording() == 0);
                    String done = "第 6 路：已停掉，" + (how == 2 ? "kill" : "Ctrl-C");
                    c.until("记下来", () -> c.log().contains(done));
                    eq(how == 2 ? "[kill 先, kill -2 后, kill 后]" : "[kill 先, kill -2 后]", kills.get());
                    eq(how == 2 ? false : null, c.s.app().prefs.raw("ringInt"));
                    if (how < 2) continue;
                    a.close();
                    b.close();
                    c.open();
                    Phone d = c.phone(6);
                    c.until("又有画面", () -> d.first() >= 0);
                    int again = c.q.recorder(6).pid;
                    c.set("ring", false);
                    c.until("又停了", () -> c.q.recording() == 0);
                    yes(c.q.ran.contains("kill " + again) && !c.q.ran.contains("kill -2 " + again), "不理的还去按：" + kills.get());
                }
            });

            g.test("换新版：刚停掉录像，新的马上就起来。歇够了才开，这期间别的进程放视频也先等着；崩了又起来也一样", () -> {
                for (boolean neat : new boolean[]{true, false}) try (Car c = new Car().open()) {
                    c.q.cam.hardy = !neat;
                    // 已经顺利开过三次，应用突然没了也不用人点“再试一次”
                    c.s.app().prefs.set("ringGood", 3);
                    Phone a = c.phone(4), b = c.phone(6);
                    a.more(5);
                    b.more(5);
                    java.util.function.LongSupplier rest = () -> com.cockpitlab.core.cam.VideoRest.left(c.s.app().pf.dir(), c.s.app().pf.bootId(), c.s.app().pf.up(), 0);
                    eq(0L, rest.getAsLong());
                    if (neat) { c.quit(); await("停完", 20000, () -> c.q.recording() == 0); } else c.crash();
                    int n = c.q.moves.size();
                    c.s.start();
                    yes(rest.getAsLong() > 14000, "刚停就说能放视频了：" + rest.getAsLong());
                    await("查完打开", 5000, () -> Json.bool(c.ring(), "on", false));
                    c.hands.clear();
                    Phone d = c.phone(4);
                    c.until("有画面", () -> d.first() >= 0);
                    List<FakeQnx.Move> m = c.q.moves;
                    int k = n;
                    while (!m.get(k).start()) k++;
                    yes(m.get(k).at() - m.get(k - 1).at() > 17000, "没歇够就开：" + m);
                    eq(0L, rest.getAsLong());
                }
            });

            g.test("应用退出：那边一路一路停完，不挡着退出；没停完之前问得出来", () -> {
                try (Car c = new Car().open()) {
                    Phone[] l = {c.phone(4), c.phone(5), c.phone(6)};
                    for (Phone x : l) x.more(5);
                    var a = c.s.app();
                    int n = c.q.moves.size();
                    FakeCamcorder last = c.q.recorder(6);
                    long t = System.nanoTime();
                    c.quit();
                    yes(since(t) < 1500 * SLOW, "退出卡了 " + since(t) + " 毫秒");
                    yes(a.cams.closing(), "还没停完就说好了");
                    yes(taken(last.port) || last.dead, "还在发，端口就关了");
                    await("停掉", 12000, () -> c.q.recording() == 0);
                    await("退出登录", 3000, () -> c.q.logins() == 0);
                    yes(!a.cams.closing(), "都停了还说没停完");
                    System.out.println("  环视 退出时停三路用了 " + since(t) + " 毫秒");
                    eq(3, c.q.moves.size() - n);
                }
            });

            g.test("停不掉的录像程序：不强行停，放着；别的路不受连累；过一阵再请它，停了就自己恢复", () -> {
                try (Car c = new Car().open()) {
                    c.s.app().prefs.set("ringGrow", false);
                    Phone b = c.phone(6);
                    b.more(5);
                    c.q.cam.mute = c.q.cam.deaf = 1 << 5;
                    Phone a = c.phone(5);
                    c.wait("开了", 5000, () -> c.q.recorded.get() == 2);
                    c.pass(6000);
                    c.wait("请不动", 15000, () -> c.log().contains("请它停，6 秒了还在"));
                    c.wait("说得清", 3000, () -> c.log().contains("有一路录像程序停不掉，像是显卡和编码器被拖住了。先停手 25 秒") && a.said().contains("像是卡住了"));
                    b.more(30);
                    c.q.cam.deaf = 0;
                    c.until("再请它就停了", () -> c.q.recording() == 1);
                    c.q.cam.mute = 0;
                    c.until("自己恢复", () -> c.live(5));
                    eq(3, c.q.recorded.get());
                    a.more(5);
                    b.more(5);
                    eq(null, c.cam(5).get("bad"));
                    yes(!a.w.over && !b.w.over, "手机断了");
                    a.whole();
                    b.whole();
                }
            });
        });

        T.SUITES.put("环视小窗", g -> {
            g.test("打转向：开着车时左右先热着，打了灯 0.3 秒内有画面，默认是后视", () -> {
                try (Car c = new Car().road()) {
                    eq(0, c.q.recording());
                    // 冷的：没热过，从登录开始
                    long t = System.nanoTime();
                    c.act("act", "camTry", "side", "left");
                    long cold = shown(c, "center", "q7", t);
                    eq(null, c.set("turn", true).get("error"));
                    await("左右都热着", 9000, () -> c.live(5) && c.live(7));
                    eq(2, c.q.recording());
                    c.act("act", "camTry", "side", "");
                    await("收掉", 2000, () -> panes(c).isEmpty());
                    List<Long> l = new ArrayList<>();
                    for (int i = 0; i < 6; i++) {
                        Thread.sleep(170 + i * 37);
                        t = System.nanoTime();
                        c.turn(i % 2 == 0 ? 2 : 1);
                        l.add(shown(c, "center", i % 2 == 0 ? "q7" : "q5", t));
                        eq("back", panes(c).get("center").look.view);
                    }
                    System.out.println("  环视 打转向到有画面：冷的 " + cold + " 毫秒，热着的 " + l);
                    // 电脑正忙时个别的会慢，看多数
                    yes(middle(l) < 300, "慢了：" + l);
                    // 应用自己也记着，在车上照这个看
                    List<String> said = new ArrayList<>(), how = new ArrayList<>();
                    for (var x : c.s.app().box.after(0, 500)) if (x.msg.startsWith("中控的转向小窗等了")) { said.add(x.msg.replaceAll("\\D", "")); how.add(x.msg.replaceAll(".*，", "")); }
                    eq(7, said.size());
                    eq("摄像头是现开的", how.get(0));
                    eq(6, java.util.Collections.frequency(how, "摄像头早就开着"));
                    l.clear();
                    for (String x : said.subList(1, 7)) l.add(Long.parseLong(x));
                    yes(middle(l) < 300, "自己记的慢了：" + said);
                    eq(2, c.q.recording());
                    // 小窗里真的是那一边，朝后看
                    byte[] j = c.s.platform().eyes.shot("center", 320);
                    var img = javax.imageio.ImageIO.read(new ByteArrayInputStream(j));
                    eq(320, img.getWidth());
                    java.nio.file.Files.write(new java.io.File("out/snap/转向小窗-右.jpg").toPath(), j);
                    int sky = img.getRGB(160, 6);
                    yes((sky & 255) > 150 && (sky >> 8 & 255) < (sky & 255), "右边镜头的天是紫的，这里是 " + Integer.toHexString(sky));
                    c.turn(0);
                    await("收", 2000, () -> panes(c).isEmpty());
                    // 停一会儿还热着，挂 P 久了才放掉；再开车自己又热上；转向小窗关了马上停
                    int n = c.q.moves.size();
                    c.s.set(Sig.SPEED, 0.0);
                    c.s.set(Sig.GEAR, "P");
                    long p = c.s.app().pf.up();
                    c.until(20000, "停了八分钟", () -> c.s.app().pf.up() - p > 480000);
                    eq(n, c.q.moves.size());
                    c.until(20000, "停久了才放掉", () -> c.q.recording() == 0);
                    c.s.set(Sig.SPEED, 40.0);
                    c.s.set(Sig.GEAR, "D");
                    c.until("又热上", () -> c.live(5) && c.live(7));
                    c.set("turn", false);
                    c.until("关了就停", () -> c.q.recording() == 0);
                    eq(n + 6, c.q.moves.size());
                }
            });

            g.test("网页画面里的一块：要了就有，换边就换，不要了就停；没有画面时说为什么", () -> {
                try (Car c = new Car().open()) {
                    var a = c.s.app();
                    long t = System.nanoTime();
                    a.onUi(() -> { a.cams.spot("slot:cluster/a", 2, "left", "", 480, 270); a.cams.spot("slot:cluster/b", 2, "front", "flat", 400, 300); return null; });
                    shown(c, "slot:cluster/a", "q7", t);
                    shown(c, "slot:cluster/b", "q6", t);
                    eq("back", panes(c).get("slot:cluster/a").look.view);
                    eq("flat", panes(c).get("slot:cluster/b").look.view);
                    eq("", c.s.platform().eyes.said.get("slot:cluster/a"));
                    a.onUi(() -> { a.cams.spot("slot:cluster/a", 2, "right", "raw", 480, 270); return null; });
                    shown(c, "slot:cluster/a", "q5", t);
                    eq("raw", panes(c).get("slot:cluster/a").look.view);
                    c.q.cam.mute = 1 << 5;
                    await("停住了要说", 3000, () -> !"".equals(c.s.platform().eyes.said.get("slot:cluster/a")));
                    c.q.cam.mute = 0;
                    await("好了就不说了", 15000, () -> "".equals(c.s.platform().eyes.said.get("slot:cluster/a")));
                    a.onUi(() -> { a.cams.unspot("slot:cluster/a"); a.cams.unspot("slot:cluster/b"); return null; });
                    eq(0, panes(c).size());
                    // 屏上的小窗也一样，一直没画面要说
                    c.act("act", "camSure");
                    c.q.cam.mute = 1 << 7;
                    c.act("act", "camTry", "side", "left");
                    c.wait("小窗里说了", 12000, () -> { String x = c.s.platform().eyes.said.get("center"); if (x == null || x.isEmpty()) c.act("act", "camTry", "side", "left"); return x != null && !x.isEmpty(); });
                    c.q.cam.mute = 0;
                    c.act("act", "camTry", "side", "");
                    c.until(20000, "都停了", () -> c.q.recording() == 0);
                }
            });

            g.test("热着的一路连着开不成：不放弃，只是越试越稀；这时候打转向，马上再试", () -> {
                try (Car c = new Car().road()) {
                    c.q.cam.next(7, "qqqqq");
                    eq(null, c.set("turn", true).get("error"));
                    c.until("右边热着，左边连着四次没成", () -> c.live(5) && Json.num(c.run(7), "tries", 0) >= 4);
                    c.pass(5000);
                    int n = c.q.recorded.get();
                    // 下一次本来要等四十秒
                    long t = System.nanoTime();
                    c.turn(2);
                    c.wait("马上又开了一次", 4000, () -> c.q.recorded.get() > n);
                    long again = since(t), ms = shown(c, "center", "q7", t);
                    System.out.println("  环视 左边没热上时打转向：" + again + " 毫秒再开，又退一次，" + ms + " 毫秒有画面");
                    yes(again < 1500 * SLOW, "过了 " + again + " 毫秒才去");
                }
            });

            g.test("熄火半分钟，仪表里的画面停下，那边也不录了；启动了接着放。手机上正看着的不停", () -> {
                try (Car c = new Car().open()) {
                    var a = c.s.app();
                    c.s.set(Sig.IGNITION, 4.0);
                    long t = System.nanoTime();
                    a.onUi(() -> { a.cams.spot("slot:cluster/a", 2, "left", "", 480, 270); return null; });
                    shown(c, "slot:cluster/a", "q7", t);
                    c.s.set(Sig.IGNITION, 2.0);
                    c.pass(5000);
                    yes(panes(c).containsKey("slot:cluster/a"), "刚熄火就停了");
                    c.until("停下", () -> panes(c).isEmpty() && c.q.recording() == 0);
                    yes(String.valueOf(c.s.platform().eyes.said.get("slot:cluster/a")).contains("熄火"), "没说为什么停");
                    Phone ph = c.phone(5);
                    c.until("手机照常看", () -> c.q.recording() == 1);
                    ph.close();
                    c.until("手机不看了", () -> c.q.recording() == 0);
                    c.s.set(Sig.IGNITION, 4.0);
                    c.until("接着放", () -> panes(c).containsKey("slot:cluster/a") && c.q.recording() == 1);
                    c.wait("有了画面就不说了", 4000, () -> "".equals(c.s.platform().eyes.said.get("slot:cluster/a")));
                }
            });
        });
    }

    private AroundLive() { }
}
