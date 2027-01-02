package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cap.Adb;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.cap.Mask;
import com.cockpitlab.core.cap.Peek;
import com.cockpitlab.core.cap.Peers;
import com.cockpitlab.core.cap.Qnx;
import com.cockpitlab.core.cap.Steps;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.KeyFeed;
import com.cockpitlab.core.sig.Sig;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.RSAPrivateCrtKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static com.cockpitlab.sim.T.*;

/** 采集：只读名单、QNX 登录、整个流程、出错和重启后的收尾。 */
final class CapTests {
    private static final Qnx.Keep ON = () -> true;

    static final class Rig implements AutoCloseable {
        final FakeQnx q;
        final Sim s;
        final Cockpit c;

        Rig() throws Exception { this(true); }

        Rig(boolean spam) throws Exception { this(spam, null); }

        /** keys：这台车的适配服务，没有就是 null */
        Rig(boolean spam, FakeKeys keys) throws Exception { this(spam, keys, null); }

        /** bus：这台车的总线，没有就是 null */
        Rig(boolean spam, FakeKeys keys, FakeBus bus) throws Exception {
            q = new FakeQnx(0, spam);
            s = new Sim(tmp(), UiTests.SCREENS);
            s.qnx(q);
            if (keys != null) s.keys(keys);
            if (bus != null) s.machine.bus = List.of(bus.address());
            s.start();
            c = s.app();
        }

        Capture cap() { return s.app().cap; }

        /** 和车上一样：停着，P 挡，日志已经接上 */
        void parked() throws Exception {
            q.log("avasSvr.1753217", "slog", "[writeData][358][AVAS-OTHER]receive mode:2, gear:0, speed:0.000, speedValid:1, engineRuning:3, power mode:2, powermodValid:1");
            c.onUi(() -> { c.qnxLink(true); return null; });
            T.await("连上了", 6000, () -> "正常".equals(c.sources().get(com.cockpitlab.core.sig.QnxFeed.LABEL).state));
        }

        void start(String mode, String... list) throws Exception {
            String why = s.app().onUi(() -> s.app().cap.start(mode, List.of(list)));
            yes(why == null, "没开始：" + why);
            // 等后台真的动起来，再去拨时钟、点按钮
            T.await("动起来", 5000, () -> cap().lines(mode.equals(Capture.PARK) || mode.equals(Capture.CHECK) ? 'M' : 'N') > 0 || !cap().busy());
        }

        void idle(long ms) throws Exception { T.await("采集结束，现在 " + cap().phase() + " " + cap().nowQnx(), ms, () -> !cap().busy()); }

        /** 隔一小会儿再按，和人一样 */
        void press(String what) { s.machine.advance(400); eq(null, cap().act(what)); }

        /** 走完全部动作 */
        void steps() throws Exception {
            while (cap().step() != null) {
                Steps.Step st = cap().step();
                if (st == null) break;
                if (st.auto > 0) s.machine.advance(st.auto * 1000L);
                else { react(st.id); press("next"); }
                T.await("换到下一步", 6000, () -> cap().step() != st || cap().settling());
                s.machine.advance(700);
                T.await("换到下一步", 6000, () -> cap().step() != st);
            }
        }

        /** 按提示在虚拟车上做动作 */
        void react(String id) {
            switch (id) {
                case "gear.r" -> s.set(Sig.GEAR, "R");
                case "gear.n" -> s.set(Sig.GEAR, "N");
                case "gear.d" -> s.set(Sig.GEAR, "D");
                case "gear.p" -> s.set(Sig.GEAR, "P");
                case "belt.off" -> s.body("belt", 1);
                case "belt.on" -> s.body("belt", 0);
                case "door.open" -> s.body("door", 1);
                case "door.close" -> s.body("door", 0);
                case "turn.left" -> s.set(Sig.TURN, 2.0);
                case "turn.right" -> s.set(Sig.TURN, 1.0);
                case "turn.off" -> s.set(Sig.TURN, 0.0);
                default -> s.body(id.replace('.', '_'), 1);
            }
        }

        File pack() { yes(!cap().packs().isEmpty(), "没有包：" + cap().said()); return cap().packs().get(0); }

        @Override public void close() throws Exception { s.quit(); q.close(); }
    }

    /** 看看这一页：要有这些字，各种屏幕比例下都不重叠、不出界。name 不为 null 时存一张图 */
    private static void page(Rig r, String name, String... want) throws Exception {
        for (String w : want) UiTests.sees(r.s, w);
        r.c.onUi(() -> {
            for (int[] z : UiTests.SHAPES) {
                Probe p = new Probe();
                r.c.ui.draw(p, z[0], z[1]);
                UiTests.tidy(r.c, z, "采集 " + want[0]);
                for (Probe.Txt t : p.texts) yes(t.x() >= -1 && t.x() + t.w() <= z[0] + 1 && t.y() <= z[1], "文字出界 " + t);
            }
            if (name != null) UiTests.snapAt(r.c, name, 2736, 980);
            r.c.ui.draw(new Probe(), 2736, 980);
            return null;
        });
    }

    static Map<String, String> unzip(File f) throws IOException {
        Map<String, String> m = new TreeMap<>();
        try (ZipFile z = new ZipFile(f)) {
            for (ZipEntry e : java.util.Collections.list(z.entries())) m.put(e.getName(), new String(z.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
        }
        return m;
    }

    /** 时间线里总线的那些：[毫秒, 编号, 内容] */
    private static List<String[]> frames(String timeline) { return timeline.lines().filter(x -> x.startsWith("C ")).map(x -> x.substring(2).split(" ")).toList(); }
    /** 某个动作从哪一毫秒到哪一毫秒 */
    private static long[] span(Map<String, Object> info, String id) {
        for (Object o : Json.arr(info.get("steps"))) { Map<String, Object> m = Json.obj(o); if (id.equals(m.get("id"))) return new long[]{(long) Json.num(m, "from", 0), (long) Json.num(m, "to", 0)}; }
        throw new AssertionError("没有这一步 " + id);
    }

    static List<String> run(Qnx q, String cmd) throws IOException {
        List<String> a = new ArrayList<>();
        q.run(cmd, 5000, 1 << 20, l -> a.add(Qnx.human(l)), ON);
        return a;
    }

    static String adb(Adb a, String cmd) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        eq(null, a.run(cmd, 20000, 64 << 20, (x, n) -> { b.write(x, 0, n); return true; }, ON));
        return b.toString(StandardCharsets.UTF_8);
    }

    /** 每个流程自己一组，可以同时跑 */
    private static void flow(String name, Body b) { SUITES.put("采集流程：" + name, g -> g.test(name, b)); }

    static void add() {
        SUITES.put("采集名单", g -> {
            g.test("QNX 只放行读的命令", () -> {
                for (String s : new String[]{"uname -a", "date", "mount", "df -k", "pidin", "pidin ar", "pidin fds", "slog2info", "slog2info -W", "slog2info -b PRO,avasSvr,vt_avm", "slog2info -b PRO,CLST -W", "ls -l /dev/shmem/slogger2", "ifconfig -a", "netstat -an",
                        "ls -l /", "ls -l /etc/system", "ls -lR /usr/lib/", "ls -ld /tmp", "cat /etc/system/config/a.json", "cat /pps/x/y", "use /usr/bin/screen", "cat /dev/screen/0/dpy-1",
                        "cat /dev/screen/467015/win-12", "cat /dev/screen/9/str-3/str-3", "ls -lR /dev/screen", "od -An -v -tx1 /opt/hmi/res/a.png", "hd -v /a/b", "xxd -p /a/b", "base64 /a/b", "openssl base64 -in /a/b"}) eq(null, Qnx.refuse(s));
                for (String s : new String[]{"", "reboot", "shutdown", "rm /tmp/a", "slay HMI", "kill 1", "slog2info -c", "slog2info -b PRO -c", "slog2info -b", "slog2info -b PRO,", "slog2info -b PRO;reboot", "slog2info -b PRO avasSvr", "slog2info -W -b PRO", "slog2info -b PRO -W -c", "slog2info -b PRO -W;reboot", "slog2info -l /dev/shmem/slogger2/PRO.1", "slog2info -r", "mount -u /", "mount -uw /", "echo 1", "date 010100002030", "ifconfig en0 down",
                        "cat /etc/a > /tmp/b", "cat /etc/a|sh", "cat /etc/a;reboot", "cat /etc/a\nreboot", "cat /etc/$(reboot)", "cat /etc/`reboot`", "cat /etc/a&", "cat /etc/*", "cat a", "cat /dev/ser1", "cat /dev/mem",
                        "cat /dev/screen/command", "cat /dev/screen/requests", "cat /dev/screen/0/ctx-1", "cat /dev/screen/9/str-3/str-4", "cat /dev/screen/9/str-3/str-3-0.bmp", "cat /proc/1/as", "cat /net/x/etc/a",
                        "cat /etc/../dev/mem", "cat /etc/./a", "cat //dev/mem", "cat /etc/", "ls -lR /", "ls -lR /proc", "ls -lR /dev", "ls -lR /dev/", "ls -lR /net/", "pidin -p 1 kill", "pidin arm", "cp /a /b", "dd if=/a of=/b",
                        "od -An -v -tx1 /dev/mem", "od -An -v -tx1 /dev/screen/9/str-3/str-3-0.bmp", "base64 /proc/1/as", "base64 -d /a", "xxd -r /a /b", "openssl base64 -in /a -out /b", "openssl", "use /dev/ser1", "use /proc/1/as",
                        "nice -n 5 reboot", "sh /tmp/a", "on -p 1 reboot", "cat /" + "a".repeat(200)}) yes(Qnx.refuse(s) != null, "不该放行：" + s);
            });
            g.test("ADB 只放行读的命令", () -> {
                for (String s : new String[]{"getprop", "dumpsys display", "dumpsys SurfaceFlinger", "dumpsys window displays", "dumpsys car_service", "settings list system", "pm list packages -f", "logcat -d -v threadtime -t 20000",
                        "logcat -v threadtime -T 1", "screencap -p", "screencap -p -d 1", "ls -l /vendor/etc", "ls -lR /vendor/etc/", "cat /vendor/etc/audio_policy_configuration.xml", "cat /proc/meminfo", "cat /sys/class/drm/card0/modes"})
                    eq(null, Adb.refuse(s));
                for (String s : new String[]{"", "service list", "service call x 1", "dumpsys", "dumpsys gwm_x", "reboot", "setprop a b", "settings put system a 1", "settings delete system a", "pm uninstall x", "pm clear x", "am start x", "input tap 1 1", "input keyevent 4", "wm size 1x1", "wm density 160 ",
                        "dumpsys battery", "dumpsys battery set level 5", "dumpsys car_service day-night-mode night", "dumpsys display x", "dumpsys activity service x", "svc wifi disable", "cmd overlay enable x", "logcat -c", "screencap -p /sdcard/a.png",
                        "getprop;reboot", "getprop|sh", "getprop > /sdcard/a", "getprop\nreboot", "cat /data/a", "cat /dev/block/sda", "cat /vendor/etc/../../data/a", "cat /proc/1/mem", "cat /sys/power/state", "ls -lR /", "ls -lR /data", "sh", "su"})
                    yes(Adb.refuse(s) != null, "不该放行：" + s);
            });
            g.test("网络表里只挑和 QNX 的连接，车外的不记", () -> {
                String tail = " 00000000:00000000 02:000A7B1C 00000000 10066        0 123456 2 0000000000000000 20 4 30 10 -1";
                Peers.Row r = Peers.of("  12: 650212C1:EE7F 640212C1:EA6C 01" + tail);
                eq(10066, r.uid);
                eq("本机 61055 ↔ 193.18.2.100:60012", r.toString());
                eq("本机 61055 ↔ 193.18.2.100:60012", Peers.of("   3: 0000000000000000FFFF0000650212C1:EE7F 0000000000000000FFFF0000640212C1:EA6C 01" + tail).toString());
                // 在等人来连的、连着外网的、表头
                eq(null, Peers.of("   0: 650212C1:EA61 00000000:0000 0A" + tail));
                eq(null, Peers.of("   1: E5C6620A:B1D2 0101A8C0:01BB 01" + tail));
                eq(null, Peers.of("  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode"));
            });
            g.test("个人信息在落盘前就涂掉，车上的数不受影响", () -> {
                String[] hide = {"vin LTESTF7A53PH12345 ok", "mac 02:1a:2B:3c:4d:5e", "call 13812345678 end", "imei 861234567890123", "iccid=89860012345678901234", "password=abc123", "\"ssid\": \"我家\"", "wifi.psk = hunter22",
                        "latitude=39.123456, longitude:116.654321", "ro.serialno=ABCDEF12", "mWifiInfo SSID: \"My Home 5G\", rssi -50", "from a.b@example.com ok", "Account {name=some.one+x@mail.example.com, type=x}",
                        "inet6 2408:8411:5c10:1a2b::5/64 scope global", "LinkAddresses: [2409:8a00:1234:5678:9abc:def0:1:2/64,192.168.43.5/24]"};
                for (String s : hide) {
                    String m = Mask.text(s);
                    yes(!m.equals(s) && m.contains("<"), "没有涂：" + m);
                    yes(!m.matches(".*(123456|12345678|3c:4d|abc123|我家|hunter|654321|ABCDEF|Home|a\\.b|some|8411|1a2b|5678|def0).*"), "还看得见：" + m);
                    eq(m, Qnx.human(Mask.raw(new String(s.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1))));
                }
                for (String s : new String[]{"[writeData][358][AVAS-OTHER]receive mode:2, gear:0, speed:0.000, speedValid:1, engineRuning:1", "[onBroadcast][507]onBroadcast msg_code:38084352.", "signal id:557854781, signal name:GWM_GET_HAP_FD1_AP",
                        "tt_gear=0 1 255 0", "ABM2_VehLgtAccel value:0.088540", "Dec 28 14:51:38.004 HMI.467015", "Display Id=0 mBaseDisplayInfo 1920 x 720, 60.000004 fps", "time 1735368698004 ns 123456789012345678", "windowToken=android.os.Binder@1234567", "vin=0 ssid=null",
                        "/vendor/lib64/hw/android.hardware.audio@2.0-impl.so", "android.hardware.graphics.composer@2.1::IComposer/default", "vendor.display.config@1.0.so", "2026:12:28 09:30:00", "at 20:15:30:123 inet6 fe80::1/64 fd00::2", "193.18.1.200 up"})
                    eq(s, Mask.text(s));
                eq("inet <公网地址>/10 scope global tun0", Qnx.human(Peek.ip("inet 100.64.1.2/10 scope global tun0")));
                eq("src <公网地址> uid 0", Qnx.human(Peek.ip("src 36.110.1.2 uid 0")));
                // 先扫一眼再用正则，不能因此漏掉。每条规则都拿最短的样子试一次
                for (String s : new String[]{"SsId: \"a b\"", "a.pSk=xy", "Lat=1.234", "02:00:00:00:00:0a", "2408::1a", "a@b.cn", "LTESTF7A53PH12345", "13812345678", "86123456789012", "8986001234567890123"})
                    yes(!Mask.text(s).equals(s), "漏掉了：" + s);
                for (String s : new String[]{"inet 192.168.43.5/24 brd 192.168.43.255", "default via 10.0.2.2 dev wlan0", "193.18.1.200 dev eth0", "127.0.0.1/8 172.20.10.2 255.255.255.0 224.0.0.1", "version 66.0.3359.158"}) eq(s, Peek.ip(s));
                for (String k : new String[]{"android_id", "bluetooth_address", "ro.serialno", "persist.vin", "gsm.sim.state", "user_phone", "wifi_ap_ssid"}) yes(Mask.secret(k), "该藏：" + k);
                for (String k : new String[]{"screen_brightness", "ro.build.display.id", "driving_mode", "snooze", "display_density_forced", "hud_height", "moving", "machine", "simple_mode"}) yes(!Mask.secret(k), "不该藏：" + k);
            });
            g.test("动作清单：编号不重复，R、N、D 都在踩着刹车时做，最后回到 P", () -> {
                Set<String> ids = new HashSet<>();
                List<String> order = new ArrayList<>();
                for (Steps.Step s : Steps.park()) { yes(ids.add(s.id), "编号重复 " + s.id); order.add(s.id); if (s.id.startsWith("gear.")) yes(s.text.contains("踩着刹车"), s.text); }
                yes(order.indexOf("brake.on") < order.indexOf("gear.r") && order.indexOf("gear.p") < order.indexOf("brake.off"), "刹车和挡位的先后不对");
                eq(order.indexOf("gear.d") + 1, order.indexOf("gear.p"));
            });
            g.test("核对数据的清单：编号不重复，打开过的都有关上的一步，同一组挨在一起", () -> {
                Set<String> ids = new HashSet<>(), groups = new HashSet<>();
                String at = "";
                for (Steps.Step s : Steps.check()) {
                    yes(ids.add(s.id), "编号重复 " + s.id);
                    if (!s.group.equals(at) && !s.group.equals("静止")) yes(groups.add(s.group), "一组分成了两处 " + s.group);
                    at = s.group;
                }
                for (String k : ids) {
                    if (k.endsWith(".open")) yes(ids.contains(k.replace(".open", ".close")), "没有关上 " + k);
                    if (k.endsWith(".on")) yes(ids.contains(k.replace(".on", ".off")), "没有关掉 " + k);
                }
            });
        });

        SUITES.put("采集QNX", g -> {
            g.test("登录、协商、跑命令、读到结尾没有换行的文件", () -> {
                try (FakeQnx f = new FakeQnx(0, true)) {
                    Qnx q = Qnx.open("127.0.0.1", f.port(), ON);
                    yes(run(q, "uname -a").get(0).startsWith("QNX sim"), "uname 不对");
                    List<String> a = run(q, "cat /pps/vehicle/status.txt");
                    eq(List.of("@status", "sim_only::1"), a);
                    Qnx.Done d = q.run("cat /etc/nothing", 5000, 1000, null, ON);
                    eq(1, d.code);
                    yes(d.head.contains("No such file"), d.head);
                    eq(1, f.logins());
                    q.close();
                    T.await("退出登录", 3000, () -> f.logins() == 0);
                }
            });
            g.test("名单外的命令一个字都不发", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    Qnx q = Qnx.open("127.0.0.1", f.port(), ON);
                    int n = f.ran.size();
                    fails(Qnx.Refused.class, () -> q.run("reboot", 1000, 1000, null, ON));
                    fails(Qnx.Refused.class, () -> q.run("cat /etc/hosts;reboot", 1000, 1000, null, ON));
                    run(q, "date");
                    eq(n + 1, f.ran.size());
                    q.close();
                }
            });
            g.test("太长和太久都能用 Ctrl+C 叫停，叫停后还能接着用", () -> {
                try (FakeQnx f = new FakeQnx(0, true)) {
                    Qnx q = Qnx.open("127.0.0.1", f.port(), ON);
                    Thread.sleep(1500);
                    Qnx.Done d = q.run("slog2info", 5000, 2000, null, ON);
                    yes(d.cut != null && d.cut.contains("太长"), "没有截断 " + d.cut);
                    yes(d.bytes < 3000, "截断后还在收 " + d.bytes);
                    f.hangOn = "pidin fds";
                    d = q.run("pidin fds", 700, 2000, null, ON);
                    yes(d.cut != null && d.cut.contains("没读完"), "没有超时 " + d.cut);
                    yes(run(q, "uname -a").get(0).startsWith("QNX sim"), "叫停后用不了");
                    q.close();
                }
            });
            g.test("没有 nice 时按普通优先级跑", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.noNice = true;
                    Qnx q = Qnx.open("127.0.0.1", f.port(), ON);
                    yes(run(q, "uname -a").get(0).startsWith("QNX sim"), "跑不了");
                    q.close();
                }
            });
            g.test("名额满了、要密码、端口没开，都说得清原因", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.others = 8;
                    yes(fails(Qnx.Refused.class, () -> Qnx.open("127.0.0.1", f.port(), ON)).getMessage().contains("名额满了"), "没说满了");
                    f.others = 0;
                    f.askPassword = true;
                    yes(fails(Qnx.Refused.class, () -> Qnx.open("127.0.0.1", f.port(), ON)).getMessage().contains("密码"), "没说要密码");
                }
                fails(IOException.class, () -> Qnx.open("127.0.0.1", 1, ON));
            });
            g.test("跟着日志读：换接不丢行，叫停后登录还能用", () -> {
                try (FakeQnx f = new FakeQnx(0, true)) {
                    Qnx q = Qnx.open("127.0.0.1", f.port(), ON);
                    List<String> a = java.util.Collections.synchronizedList(new ArrayList<>());
                    long to = System.nanoTime() + 2500_000_000L;
                    q.follow(l -> a.add(l), 700, 5000, () -> System.nanoTime() < to);
                    yes(a.size() > 40, "只收到 " + a.size());
                    for (String l : a) yes(l.matches("\\w{3} \\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3} .*"), "混进了别的：" + l);
                    yes(f.ran.stream().filter(x -> x.equals("slog2info -W")).count() >= 3, "没有定时重接");
                    yes(run(q, "date").size() == 1, "叫停后用不了");
                    q.close();
                }
            });
        });

        SUITES.put("采集ADB", g -> {
            g.test("公钥的写法和谷歌的工具一字不差", () -> eq(Peek.OFFICIAL, Peek.again()));
            g.test("头一次要人点允许，之后凭钥匙直接进；钥匙存得住", () -> {
                try (FakeAdbd d = new FakeAdbd(0)) {
                    File f = new File(tmp(), "adb.key");
                    AtomicInteger told = new AtomicInteger();
                    try (Adb a = Adb.open("127.0.0.1", d.port(), Peek.key(f), 5000, ON, () -> { told.incrementAndGet(); d.tap = true; })) { eq("SIM_ONLY dumpsys display\n", adb(a, "dumpsys display")); }
                    eq(1, told.get());
                    try (Adb a = Adb.open("127.0.0.1", d.port(), Peek.key(f), 5000, ON, told::incrementAndGet)) { yes(adb(a, "getprop").contains("SIM_ONLY"), "读不到"); }
                    eq(1, d.asked);
                    eq(1, told.get());
                }
            });
            g.test("在安卓上读回来的也还是原来那把钥匙，不会每次都换新的、每次都要人点", () -> {
                try (FakeAdbd d = new FakeAdbd(0)) {
                    File f = new File(tmp(), "adb.key");
                    KeyPair a = Peek.key(f), b = Peek.keyOnAndroid(f);
                    eq(a.getPublic(), b.getPublic());
                    yes(!(b.getPrivate() instanceof RSAPrivateCrtKey), "没有按安卓的方式读");
                    try (Adb x = Adb.open("127.0.0.1", d.port(), a, 5000, ON, () -> d.tap = true)) { yes(adb(x, "getprop").contains("SIM_ONLY"), "读不到"); }
                    try (Adb x = Adb.open("127.0.0.1", d.port(), b, 5000, ON, () -> { })) { yes(adb(x, "getprop").contains("SIM_ONLY"), "读不到"); }
                    eq(1, d.asked);
                }
            });
            g.test("没人点就等到时间，只弹一次窗；叫停马上停", () -> {
                try (FakeAdbd d = new FakeAdbd(0)) {
                    KeyPair k = Peek.key(new File(tmp(), "adb.key"));
                    yes(fails(IOException.class, () -> Adb.open("127.0.0.1", d.port(), k, 1200, ON, () -> { })).getMessage().contains("没等到"), "没说原因");
                    eq(1, d.asked);
                    long t = System.nanoTime();
                    fails(IOException.class, () -> Adb.open("127.0.0.1", d.port(), k, 60000, () -> System.nanoTime() - t < 500_000_000L, () -> { }));
                    yes(System.nanoTime() - t < 3_000_000_000L * SLOW, "叫停后还在等");
                }
                yes(fails(IOException.class, () -> Adb.open("127.0.0.1", 1, Peek.key(new File(tmp(), "k")), 1000, ON, () -> { })).getMessage().contains("没有开"), "没说没开");
            });
            g.test("内容原样收下；太长和太久都能停，停完接着用；名单外的不发", () -> {
                try (FakeAdbd d = new FakeAdbd(0)) {
                    d.say("dumpsys package", "一行字\n".repeat(300000));
                    d.hangOn = "logcat -v threadtime -T 1";
                    try (Adb a = Adb.open("127.0.0.1", d.port(), Peek.key(new File(tmp(), "k")), 5000, ON, () -> d.tap = true)) {
                        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                        eq(null, a.run("screencap -p -d 0", 5000, 1 << 20, (x, n) -> { b.write(x, 0, n); return true; }, ON));
                        yes(java.util.Arrays.equals(d.says.get("screencap -p -d 0"), b.toByteArray()), "图片变样了");
                        eq("一行字\n".repeat(300000), adb(a, "dumpsys package"));
                        yes(a.run("dumpsys package", 5000, 20000, (x, n) -> true, ON).contains("太长"), "没有截断");
                        yes(a.run("logcat -v threadtime -T 1", 600, 20000, (x, n) -> true, ON).contains("没读完"), "没有超时");
                        eq("SIM_ONLY ps -A\n", adb(a, "ps -A"));
                        int n = d.ran.size();
                        fails(Qnx.Refused.class, () -> adb(a, "input tap 1 1"));
                        eq("SIM_ONLY ps -A\n", adb(a, "ps -A"));
                        eq(n + 1, d.ran.size());
                    }
                }
            });
        });

        flow("车机开了 USB 调试：点了允许就多读一批，藏掉编号", () -> {
            try (Rig r = new Rig(false); FakeAdbd d = new FakeAdbd(0)) {
                r.s.adb(d);
                r.start(Capture.PARK);
                T.await("等人点允许", 8000, () -> r.cap().adbState().startsWith("等"));
                d.tap = true;
                r.press("read");
                r.idle(30000);
                Map<String, String> z = unzip(r.pack());
                for (String want : new String[]{"adb/display.txt", "adb/surfaceflinger.txt", "adb/car_service.txt", "adb/logcat.txt", "adb/screen0.png"}) yes(z.containsKey(want), "包里没有 " + want);
                yes(z.get("adb/getprop.txt").contains("[ro.serialno]: [<已隐藏>]") && z.get("adb/getprop.txt").contains("SIM_ONLY"), z.get("adb/getprop.txt"));
                yes(z.get("adb/settings-secure.txt").contains("android_id=<已隐藏>"), z.get("adb/settings-secure.txt"));
                yes(z.values().stream().noneMatch(x -> x.contains("ABCDEF12") || x.contains("0123456789abcdef")), "编号漏出来了");
                for (String c : d.ran) eq(null, Adb.refuse(c));
                yes(!z.containsKey("adb/screen1.png"), "空的也存了");
            }
        });
        flow("USB 调试的窗没人点：不等它，别的照读", () -> {
            try (Rig r = new Rig(false); FakeAdbd d = new FakeAdbd(0)) {
                r.s.adb(d);
                r.start(Capture.PARK);
                T.await("等人点允许", 8000, () -> r.cap().adbState().startsWith("等"));
                r.press("read");
                T.await("开始读参数", 8000, () -> r.cap().phase().equals(Capture.READ));
                r.press("skip");
                r.idle(30000);
                Map<String, String> z = unzip(r.pack());
                yes(z.containsKey("qnx/pidin-ar.txt") && z.get("info.json").contains("没有点允许"), "不对：" + z.keySet());
                eq(1, d.asked);
            }
        });

        flow("停车采集从头走到尾，包里该有的都有", () -> {
            try (Rig r = new Rig()) {
                r.start(Capture.PARK);
                T.await("开始录 QNX", 8000, () -> r.cap().lines('Q') > 5);
                r.steps();
                r.idle(25000);
                Map<String, String> z = unzip(r.pack());
                Map<String, Object> m = Json.parseObj(z.get("info.json"));
                eq(Steps.park().size(), Json.arr(m.get("steps")).size());
                for (Object o : Json.arr(m.get("steps"))) eq("next", Json.obj(o).get("did"));
                String t = z.get("timeline.txt");
                for (String want : new String[]{"tt_gear=1 1 255 0", "tt_gear=3 1 255 0", "LTurnLmpSts_R_PBox value:1", "doorWarn=1", "begin gear.r 踩着刹车，挂 R", "next gear.r", "QNX 已连上"}) yes(t.contains(want), "时间线里没有 " + want);
                // 挂 R 的日志要落在“挂 R”这一步里
                int b = t.indexOf("begin gear.r"), e = t.indexOf("next gear.r"), at = t.indexOf("tt_gear=1 1");
                yes(b < at && at < e, "日志没有落在对应的步骤里 " + b + " " + at + " " + e);
                for (String want : new String[]{"android/displays.json", "qnx/pidin-ar.txt", "qnx/screen/list.txt", "qnx/screen/0/dpy-1.txt", "qnx/screen/467015/win-3.txt", "qnx/screen/467015/str-1/str-1.txt",
                        "qnx/files/usr/lib/graphics/sa8155/graphics.conf", "qnx/files/opt/hmi/config/hud_layout.ini", "qnx/files/etc/system/config/display_config.json", "qnx/slog2info.txt"}) yes(z.containsKey(want), "包里没有 " + want + "，有 " + z.keySet());
                for (String no : new String[]{"qnx/files/etc/passwd", "qnx/files/var/log/account.txt", "qnx/files/usr/bin/pidin"}) yes(!z.containsKey(no), "不该读 " + no);
                yes(z.get("qnx/files/opt/hmi/config/hud_layout.ini").contains("vin=<已隐藏>"), "车架号没涂：" + z.get("qnx/files/opt/hmi/config/hud_layout.ini"));
                yes(z.values().stream().noneMatch(x -> x.contains("LGWFF7A53SIM12345") || x.contains("hunter22")), "包里有个人信息");
                eq(1, r.q.peak);
                for (String c : r.q.ran) eq(null, Qnx.refuse(c));
                T.await("退出登录", 3000, () -> r.q.logins() == 0);
                yes(!new File(r.c.pf.dir(), "cap-work").exists() || new File(r.c.pf.dir(), "cap-work").list().length == 0, "临时文件没清");
                eq(null, r.c.prefs.raw("cap.now"));
            }
        });
        flow("上一步、跳过、跳过一组、直接去读参数", () -> {
            try (Rig r = new Rig(false)) {
                r.start(Capture.PARK);
                r.s.machine.advance(9000);
                T.await("第二步", 4000, () -> r.cap().stepIndex() == 1);
                // 刚换到这一步就按，算是上一下没松手，不认
                eq(null, r.cap().act("skip"));
                Thread.sleep(450);
                eq(1, r.cap().stepIndex());
                r.press("skip");
                T.await("第三步", 4000, () -> r.cap().stepIndex() == 2);
                r.press("back");
                T.await("回第二步", 4000, () -> r.cap().stepIndex() == 1);
                r.press("group");
                T.await("下一组", 4000, () -> "belt.off".equals(r.cap().step().id));
                // 刚点完“做完了”，还在收尾就说剩下的不做了：要记住
                r.press("next");
                T.await("记下了", 3000, () -> r.cap().settling());
                eq(null, r.cap().act("read"));
                r.idle(25000);
                Map<String, Object> m = Json.parseObj(unzip(r.pack()).get("info.json"));
                List<Object> did = new ArrayList<>();
                for (Object o : Json.arr(m.get("steps"))) did.add(Json.obj(o).get("did"));
                eq(List.of("next", "skip", "back", "group", "next", "read"), did);
            }
        });
        flow("人走开十几分钟，自己往下读完", () -> {
            try (Rig r = new Rig(false)) {
                r.start(Capture.PARK);
                r.s.machine.advance(9000);
                T.await("第二步", 4000, () -> r.cap().stepIndex() == 1);
                r.s.machine.advance(13 * 60000);
                r.idle(25000);
                yes(r.pack().length() > 0, "没有包");
            }
        });
        flow("行车采集：录日志和车速，停下就打包", () -> {
            try (FakeBus b = new FakeBus(); Rig r = new Rig(true, null, b)) {
                Map<String, Double> car = Map.of("rpm", 1500.0, "pedal", 14.0, "throttle", 9.0, "torque", 60.0);
                b.car = k -> car.getOrDefault(k, Double.NaN);
                r.parked();
                r.start(Capture.DRIVE);
                T.await("开始录", 8000, () -> r.cap().lines('Q') > 5);
                T.await("总线也在录", 9000, () -> r.cap().lines('C') > 40);
                // 录着的时候，画面上的数照常走
                r.q.log("PRO.1654907", "PRO", "broadcast 65537,0 21.500000 ;  ");
                T.await("车速照常", 3000, () -> r.c.truth.num(Sig.SPEED, r.c.pf.up()) == 21.5);
                eq("正在采集，日志照常读", r.c.sources().get(com.cockpitlab.core.sig.QnxFeed.LABEL).state);
                r.c.feed(Sig.SPEED, 43.2, "定位", 5);
                eq(null, r.cap().note("过了一个路口"));
                r.press("stop");
                r.idle(15000);
                String t = unzip(r.pack()).get("timeline.txt");
                yes(t.contains("speed 43.2 定位") && t.contains("note 过了一个路口"), "没有录到车速或备注");
                // 行车时只录配置里写着的那几条
                Set<String> ids = new HashSet<>();
                for (String[] x : frames(t)) ids.add(x[1]);
                yes(ids.contains("111") && ids.contains("60") && !ids.contains("109") && !ids.contains("3f1"), "总线录得不对 " + ids);
                // 采完以后，平常读日志的马上又登录了。关掉它再数，采集那一条要是没退就还剩着
                r.c.onUi(() -> { r.c.qnxLink(false); return null; });
                T.await("退出登录", 9000, () -> r.q.logins() == 0);
            }
        });
        flow("行车采集忘了关，一小时自己停", () -> {
            try (Rig r = new Rig(false)) {
                r.start(Capture.DRIVE);
                r.s.machine.advance(61 * 60000);
                r.idle(20000);
                yes(unzip(r.pack()).get("timeline.txt").contains("录满 60 分钟"), "没有自己停");
            }
        });
        flow("车在动、正在投屏、已经在采时不开始", () -> {
            try (Rig r = new Rig(false)) {
                r.s.app().onUi(() -> { r.c.carLink(true); return null; });
                r.s.set(Sig.SPEED, 30.0);
                r.s.feedOnce();
                for (String m : new String[]{Capture.PARK, Capture.DRIVE}) yes(r.c.onUi(() -> r.cap().start(m, List.of())).contains("先停好"), "车在动也开始了");
                r.s.set(Sig.SPEED, 0.0);
                r.s.feedOnce();
                r.start(Capture.DRIVE);
                yes(r.c.onUi(() -> r.cap().start(Capture.PARK, List.of())).contains("正在采集"), "重复开始了");
                yes(fails(com.cockpitlab.core.guard.Guard.Refused.class, () -> r.c.onUi(() -> { r.c.project("cluster", 2, true); return null; })).getMessage().contains("正在采集"), "采集时还能投屏");
                r.press("cancel");
                r.idle(15000);
                yes(r.cap().packs().isEmpty(), "说了不要还存了包");
            }
        });
        flow("在车机屏幕上点着走，每一步都排得下", () -> {
            try (Rig r = new Rig()) {
                Cockpit c = r.c;
                UiTests.tap(r.s, "采集");
                page(r, "采集_初始", "核对数据", "停车采集", "行车采集");
                UiTests.tap(r.s, "开始", 1);
                T.await("动起来", 5000, () -> r.cap().lines('M') > 0);
                page(r, "采集_自动步骤", "先别动任何东西", "不用按，还有");
                r.s.machine.advance(9000);
                T.await("第二步", 4000, () -> r.cap().stepIndex() == 1);
                page(r, "采集_步骤", "踩住刹车，别松", "做完了", "跳过这一组", "动作不做了，去读参数");
                r.s.machine.advance(400);
                UiTests.tap(r.s, "做完了");
                T.await("记下了", 3000, () -> r.cap().settling());
                r.s.machine.advance(700);
                T.await("第三步", 4000, () -> r.cap().stepIndex() == 2);
                // 每一步的字都放得下
                for (int i = 2; i < Steps.park().size() - 1; i++) {
                    int n = i;
                    String text = Steps.park().get(i).text;
                    page(r, null, text.substring(0, Math.min(4, text.length())));
                    r.s.machine.advance(400);
                    UiTests.tap(r.s, "跳过");
                    T.await("下一步", 4000, () -> r.cap().stepIndex() == n + 1);
                }
                r.q.hangOn = "pidin info";
                r.s.machine.advance(6000);
                T.await("读参数", 6000, () -> r.cap().phase().equals(Capture.READ) && !r.cap().nowQnx().isEmpty());
                page(r, "采集_读参数", "动作做完了，正在读参数", "停下并保存");
                UiTests.tap(r.s, "停下并保存");
                r.idle(25000);
                r.s.machine.advance(2000);
                page(r, "采集_完成", "已存好 采集_", "存到下载目录");
                UiTests.tap(r.s, "存到下载目录");
                T.await("复制好", 4000, () -> new File(r.s.platform().shared(), r.pack().getName()).length() == r.pack().length());
                UiTests.tap(r.s, "开始", 2);
                T.await("动起来", 5000, () -> r.cap().lines('N') > 0);
                page(r, "采集_行车", "正在录，放心开车", "停下并保存");
                UiTests.tap(r.s, "不要了");
                UiTests.tap(r.s, "再点一次不要");
                r.idle(15000);
                eq(1, r.cap().packs().size());
                r.s.machine.advance(5000);
                UiTests.tap(r.s, "删除");
                UiTests.tap(r.s, "再点一次删除");
                eq(0, r.cap().packs().size());
            }
        });
        flow("核对数据：投着屏也能做，每一步都排得下，做完只倒一遍日志，包能直接发给作者", () -> {
            FakeKeys keys = new FakeKeys();
            keys.car = k -> k.equals("car.basic.window_status") ? "{1,9,1,26}" : k.equals(KeyFeed.HELLO) ? "2" : "<null>";
            Map<String, Double> car = new java.util.concurrent.ConcurrentHashMap<>(Map.of("rpm", 812.5, "dH", 0.0));
            try (FakeBus b = new FakeBus(); Rig r = new Rig(true, keys, b)) {
                b.car = k -> car.getOrDefault(k, Double.NaN);
                byte[][] got = {null};
                r.s.machine.mail = f -> { got[0] = java.nio.file.Files.readAllBytes(f.toPath()); return "R0102-AB2C"; };
                r.parked();
                UiTests.tap(r.s, "采集");
                UiTests.tap(r.s, "开始");
                T.await("动起来", 5000, () -> r.cap().lines('M') > 0);
                eq(Capture.CHECK, r.cap().mode());
                T.await("开始录 QNX", 8000, () -> r.cap().lines('Q') > 5);
                T.await("总线也在录", 9000, () -> r.cap().lines('C') > 20);
                r.s.machine.advance(11000);
                T.await("第二步", 4000, () -> r.cap().stepIndex() == 1);
                T.await("适配服务也在录", 9000, () -> r.cap().lines('K') > 0);
                page(r, "采集_核对", "主驾车窗开到底", "做完了", "跳过这一组", "剩下的不做了", "车内总线：已录", "车机适配服务：已录");
                for (int i = 1; i < Steps.check().size() - 1; i++) {
                    int n = i;
                    String text = Steps.check().get(i).text;
                    page(r, null, text.substring(0, Math.min(4, text.length())));
                    String id = Steps.check().get(i).id;
                    if (id.startsWith("hood.")) {
                        double want = id.equals("hood.open") ? 1 : 0;
                        car.put("dH", want);
                        // 等这边真的收到那一条。数来了多少条不准：电脑忙的时候，先到的是积压着的旧报文
                        T.await("机盖那一条", 9000, () -> r.c.live.get("dH") instanceof Number v && v.doubleValue() == want);
                    }
                    r.s.machine.advance(400);
                    UiTests.tap(r.s, "跳过");
                    T.await("下一步", 4000, () -> r.cap().stepIndex() == n + 1);
                }
                r.s.machine.advance(9000);
                r.idle(25000);
                Map<String, String> z = unzip(r.pack());
                Map<String, Object> info = Json.parseObj(z.get("info.json"));
                eq(Steps.check().size(), Json.arr(info.get("steps")).size());
                // 总线的原文：不认识的也录，车架号涂掉；机盖是哪一步开的、哪一步关的，看得出来
                List<String[]> bus = frames(z.get("timeline.txt"));
                Set<String> ids = new HashSet<>();
                for (String[] x : bus) ids.add(x[1]);
                yes(ids.containsAll(List.of("111", "109", "245", "19b")) && bus.stream().noneMatch(x -> x[1].equals("3f1") && !x[2].equals("2a2a2a2a2a2a2a2a")), "总线录得不对 " + ids);
                for (String id : new String[]{"hood.open", "hood.close"}) {
                    long[] w = span(info, id);
                    List<String> l = bus.stream().filter(x -> x[1].equals("19b") && Long.parseLong(x[0]) >= w[0] && Long.parseLong(x[0]) <= w[1]).map(x -> x[2]).toList();
                    eq(List.of(id.equals("hood.open") ? "0000200000000000" : "0000000000000000"), l);
                }
                yes(Json.str(Json.obj(info.get("bus")), "state", "").length() > 0 && Json.obj(Json.obj(info.get("bus")).get("facts")).containsKey("way"), "没写总线怎么样 " + info.get("bus"));
                yes(z.containsKey("qnx/slog2info.txt") && !z.containsKey("qnx/pidin-ar.txt") && z.keySet().stream().noneMatch(x -> x.startsWith("adb/") || x.startsWith("android/")), "读多了或者读少了：" + z.keySet());
                yes(z.get("timeline.txt").contains("begin win.fl.open 主驾车窗开到底"), "时间线里没有步骤");
                // 适配服务答过的也在里面，同样的回答只记一次
                List<String> said = z.get("timeline.txt").lines().filter(x -> x.startsWith("K ")).toList();
                eq(1L, said.stream().filter(x -> x.endsWith(" car.basic.window_status {1,9,1,26}")).count());
                yes(said.stream().anyMatch(x -> x.endsWith(" car.basic.sunroof_status <null>")), "没有答案的键也要记：" + said);
                // 发给作者：日志在外面，采集包原样在里面
                r.s.machine.advance(2000);
                page(r, "采集_发送", "发给作者", "存到下载目录", "删除");
                UiTests.tap(r.s, "发给作者");
                UiTests.tap(r.s, "再点一次");
                T.await("发完", 8000, () -> !Json.bool(r.c.reports.state(), "busy", false));          // 先有编号，收拾完才算发完
                page(r, null, "已发给作者，编号 R0102-AB2C");
                Map<String, byte[]> sent = new TreeMap<>();
                try (java.util.zip.ZipInputStream y = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(got[0]))) { for (ZipEntry e; (e = y.getNextEntry()) != null; ) sent.put(e.getName(), y.readAllBytes()); }
                yes(java.util.Arrays.equals(java.nio.file.Files.readAllBytes(r.pack().toPath()), sent.get("采集/" + r.pack().getName())), "采集包走了样 " + sent.keySet());
                eq("【座舱】采集\n", new String(sent.get(com.cockpitlab.core.net.Reports.SAY), StandardCharsets.UTF_8));
                yes(sent.containsKey("report.json"), "没有诊断报告");
                yes(!new File(r.s.platform().dir(), "tell.zip").exists(), "发完没有收走打好的包");
            }
        });
        flow("刚录完就点“存到下载目录”，存的是新包，不是上一个", () -> {
            try (Rig r = new Rig(false)) {
                UiTests.tap(r.s, "采集");
                for (int i = 0; i < 2; i++) {
                    r.start(Capture.EXTRA, "prop 0x11600207");
                    r.idle(8000);
                    UiTests.tap(r.s, "存到下载目录");
                    T.await("第 " + (i + 1) + " 个包复制好", 4000, () -> new File(r.s.platform().shared(), r.pack().getName()).length() == r.pack().length());
                    eq(i + 1, r.cap().packs().size());
                    // 包按时间起名，隔两秒才不会重名。再画一次，让画面上是旧的清单
                    r.s.machine.advance(2000);
                    UiTests.look(r.s);
                }
            }
        });
        flow("QNX 连不上照样能走完，原因写在包里", () -> {
            Sim s = new Sim(tmp(), UiTests.SCREENS);
            s.start();
            Cockpit c = s.app();
            eq(null, c.onUi(() -> c.cap.start(Capture.PARK, List.of())));
            T.await("说出原因", 15000, () -> c.cap.qnxState().contains("没连上"));
            c.cap.act("read");
            T.await("结束", 40000, () -> !c.cap.busy());
            Map<String, String> z = unzip(c.cap.packs().get(0));
            yes(z.get("info.json").contains("连不上 QNX") && z.containsKey("android/build.json"), z.get("info.json"));
            s.quit();
        });
        flow("录到一半断线会自己重连", () -> {
            try (Rig r = new Rig()) {
                r.start(Capture.DRIVE);
                T.await("开始录", 8000, () -> r.cap().lines('Q') > 5);
                r.q.dropAll();
                T.await("发现断线", 4000, () -> r.cap().qnxState().contains("没连上"));
                int n = r.cap().lines('Q');
                T.await("重新连上", 12000, () -> r.cap().lines('Q') > n + 5);
                r.press("stop");
                r.idle(15000);
                yes(unzip(r.pack()).get("timeline.txt").contains("QNX 断开"), "没记断线");
            }
        });
        flow("读到一半断线，换一次登录接着读", () -> {
            try (Rig r = new Rig(false)) {
                r.q.dropOn = "pidin info";
                r.start(Capture.PARK);
                r.press("read");
                r.idle(25000);
                Map<String, String> z = unzip(r.pack());
                yes(!z.containsKey("qnx/pidin-info.txt") && z.containsKey("qnx/pidin-ar.txt") && z.containsKey("qnx/slog2info.txt"), "没有接着读：" + z.keySet());
                yes(r.q.peak <= 1, "占了 " + r.q.peak + " 个登录");
            }
        });
        flow("没有 screen-debug 时只少那几项", () -> {
            try (Rig r = new Rig(false)) {
                r.q.noScreen = true;
                r.start(Capture.PARK);
                r.press("read");
                r.idle(25000);
                Map<String, String> z = unzip(r.pack());
                yes(z.containsKey("qnx/files/usr/lib/graphics/sa8155/graphics.conf") && z.keySet().stream().noneMatch(k -> k.contains("dpy-")), "不对：" + z.keySet());
            }
        });
        flow("应用中途没了：录到的下次启动自动打包", () -> {
            try (Rig r = new Rig()) {
                r.start(Capture.DRIVE);
                T.await("开始录", 8000, () -> r.cap().lines('Q') > 20);
                // 时间线每秒落一次文件
                Thread.sleep(1500);
                r.s.crash("测试");
                r.s.start();
                T.await("自动打包", 8000, () -> !r.cap().packs().isEmpty());
                yes(unzip(r.pack()).get("timeline.txt").contains("onBroadcast msg_code"), "录到的没了");
                eq(0, r.cap().skipped());
            }
        });
        flow("读到某一项时车机重启，下次跳过它；可以手动再试", () -> {
            try (Rig r = new Rig(false)) {
                r.s.machine.stuck = "displays";
                r.start(Capture.PARK);
                T.await("读到那一项", 5000, () -> r.cap().nowApp().contains("displays"));
                r.s.reboot("测试");
                r.s.start();
                eq(1, r.cap().skipped());
                r.start(Capture.PARK);
                r.press("read");
                r.idle(25000);
                Map<String, String> z = unzip(r.pack());
                yes(!z.containsKey("android/displays.json") && z.containsKey("android/packages.json") && z.get("info.json").contains("车机重启了"), "没有跳过");
                r.cap().forgive();
                eq(0, r.cap().skipped());
            }
        });
        flow("补采：照清单读，清单里有不认识的就整个不做", () -> {
            try (Rig r = new Rig(false)) {
                yes(r.c.onUi(() -> r.cap().start(Capture.EXTRA, List.of("qnx cat /etc/hosts", "qnx reboot"))).contains("不在只读名单里"), "没拦住");
                yes(r.c.onUi(() -> r.cap().start(Capture.EXTRA, List.of("adb input tap 1 1"))).contains("不在只读名单里"), "没拦住");
                yes(r.c.onUi(() -> r.cap().start(Capture.EXTRA, List.of("随便写"))).contains("看不懂"), "没拦住");
                eq("补采清单是空的", r.c.onUi(() -> r.cap().start(Capture.EXTRA, List.of("", "# 说明"))));
                r.start(Capture.EXTRA, "# 说明", "qnx cat /etc/hosts", "file /vendor/etc/a.xml", "prop 0x11600207", "qnx od -An -v -tx1 /opt/hmi/res/arrow.png");
                r.idle(20000);
                Map<String, String> z = unzip(r.pack());
                yes(z.get("extra/001.txt").contains("193.18.1.200 qnx") && z.get("extra/002.txt").contains("/vendor/etc/a.xml"), "内容不对 " + z.keySet());
                yes(z.get("extra/004.txt").startsWith(" c2 89 50 4e 47 0d 0a 1a 0a 20"), "二进制读走样了：" + z.get("extra/004.txt"));
                T.await("退出登录", 3000, () -> r.q.logins() == 0);
            }
        });
        flow("QNX 实时喂数：读取电量与挡位，采集时自动让出连接、采完恢复", () -> {
            try (Rig r = new Rig(true)) {
                r.s.set(Sig.SOC, 88.0);
                r.c.onUi(() -> { r.c.qnxLink(true); return null; });
                T.await("QNX 实时读到电量 88", 12000, () -> Math.abs(r.c.sig.num(Sig.SOC, r.c.pf.up()) - 88.0) < 1.0);
                r.start(Capture.EXTRA, "qnx date");
                r.idle(15000);
                yes(r.q.peak <= 2, "并发连接异常：" + r.q.peak);
                T.await("采完后 QNX 实时数据恢复", 10000, () -> r.q.logins() == 1);
                r.c.onUi(() -> { r.c.qnxLink(false); return null; });
                T.await("断开后退出登录", 4000, () -> r.q.logins() == 0);
            }
        });
    }
}
