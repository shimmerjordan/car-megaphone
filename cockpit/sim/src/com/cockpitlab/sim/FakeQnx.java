package com.cockpitlab.sim;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 假的 QNX：telnet 登录、文件树、屏幕服务的文字快照，还有跟着虚拟车变化的日志。
 *
 * 日志的程序名、写法、字段是照 2026-12-28 从实车导出的日志写的。实车日志里没见过的东西（刹车、灯光、动力模式……）
 * 只用 SIM_ONLY 开头的行表示“这里变了”，等实车采集包回来再换成真的。文件树和屏幕参数也都是占位的。
 */
public final class FakeQnx implements Closeable {
    private static final int LIMIT = 8;

    private final ServerSocket server;
    private final Map<String, String> files = new TreeMap<>();
    private final Map<String, Double> car = new ConcurrentHashMap<>();
    private final List<Tail> tails = new CopyOnWriteArrayList<>();
    /** 一个跟着读的人。who 是开始时就在的程序，some 是他挑的几份，不是 null 才管用 */
    private record Tail(BlockingQueue<String> q, Set<String> who, Set<String> some) {
        boolean takes(String proc) { return (who == null || who.contains(proc)) && (some == null || some.contains(name(proc))); }
    }

    private static String name(String proc) { return proc.replaceAll("\\..*", ""); }
    /** 每个程序的日志各存各的，和真车一样：话多的程序冲不掉话少的 */
    private final Map<String, ArrayDeque<Row>> rings = new HashMap<>();
    /** 每个程序开始写日志的时刻。有人跟着读，就先补一遍 */
    private final Map<String, String> born = new java.util.LinkedHashMap<>();
    private long rows;
    private final AtomicInteger logins = new AtomicInteger();
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;
    private final boolean spam;

    /** 收到过的全部命令，测试拿来核对有没有越界 */
    final List<String> ran = new CopyOnWriteArrayList<>();
    /** 同时在线最多到过几个 */
    volatile int peak;

    // ---- 故障开关
    volatile boolean askPassword, mute, noNice, noScreen;
    /** 别人占着的名额 */
    volatile int others;
    /** 收到这条命令就断线，用一次就清掉 */
    volatile String dropOn;
    /** 这条命令一直不结束，按 Ctrl+C 才停 */
    volatile String hangOn;
    /** 登录要多久，毫秒。真车上要一秒上下；每条命令另外要多久，真车上三十多 */
    volatile int slow, lag;
    /** 按下 Ctrl+C 以后这么多毫秒里敲的字都丢掉。真车上偶尔会这样 */
    volatile int swallow;
    /** 别的程序还写了这么多行日志。真车上全部日志有三万行、三四兆 */
    volatile int bulk;
    /** 一秒最多往外倒多少字节，0 是不限。真车上约 30 万 */
    volatile int pace;
    /** slog2info 不认 -b */
    volatile boolean noPick;
    /** 挑着跟（-b 和 -W 一起用）会怎样：refuse 不认，mute 不出声，end 倒一遍旧的就完了，old 先倒一遍旧的再跟；空的是好的 */
    volatile String mix = "";
    /** 正在倒的日志不理 Ctrl+C，倒完才停 */
    volatile boolean stubborn;
    /** 跟着读只看得到开始时已经写过日志的程序，和真车一样 */
    volatile boolean late;
    /** 那边的钟比这边快多少毫秒 */
    volatile long skew;
    /** 没有录像程序的车 */
    volatile boolean noCam;

    /** 环视：在跑的录像程序，和它们会出的毛病 */
    final FakeCamcorder.Trouble cam = new FakeCamcorder.Trouble();
    private final Map<Integer, FakeCamcorder> recorders = new java.util.concurrent.ConcurrentSkipListMap<>();
    /** 正开着的，按端口找 */
    private static final Map<Integer, FakeQnx> ALL = new ConcurrentHashMap<>();
    private final AtomicInteger pids = new AtomicInteger(5300000);
    /** 一共启动过几次录像程序 */
    final AtomicInteger recorded = new AtomicInteger();
    /** 应用叫它开、请它停的每一次，和按哪只钟算的什么时候。测试拿来看是不是一次只动一路、中间隔开了 */
    record Move(long at, boolean start, int cam) { }
    final List<Move> moves = new CopyOnWriteArrayList<>();
    volatile java.util.function.LongSupplier clock = () -> System.nanoTime() / 1000000;
    { cam.clock = () -> clock.getAsLong(); }

    /** 只听本机。安卓模拟器里的 10.0.2.2 就是电脑的本机地址，也连得上 */
    public FakeQnx(int port, boolean spam) throws IOException {
        this.spam = spam;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 16);
        fill();
        ALL.put(port(), this);
        thread("fake-qnx", this::accept);
        thread("fake-qnx-log", this::ticks);
    }

    public int port() { return server.getLocalPort(); }

    /** 这个“地址:端口”上的那一个，没有是 null */
    static FakeQnx at(String at) { return ALL.get(Integer.parseInt(at.substring(at.lastIndexOf(':') + 1))); }

    public int logins() { return logins.get(); }

    private static void thread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    /** 现在有几个录像程序在跑 */
    int recording() { return (int) recorders.values().stream().filter(x -> !x.dead).count(); }

    /** 正在录这一路的，没有是 null */
    FakeCamcorder recorder(int cam) {
        for (FakeCamcorder x : recorders.values()) if (x.cam == cam && !x.dead) return x;
        return null;
    }

    /** 别的应用自己开的，不归我们管 */
    FakeCamcorder stranger(String file, String cfg) throws IOException {
        synchronized (files) { files.put(file, cfg); }
        return record("camcorder -n VCAP_ENCODE -s 1 -c " + file, "/dev/null");
    }

    /** log 是它说的话写到哪 */
    private FakeCamcorder record(String args, String log) throws IOException {
        String cfg;
        synchronized (files) { cfg = files.get(args.substring(args.indexOf(" -c ") + 4)); }
        if (cfg == null) throw new IOException("没有设置文件：" + args);
        int pid = pids.addAndGet(4096);
        FakeCamcorder x = new FakeCamcorder(pid, args, cfg, cam, t -> {
            // 文件删掉以后，它还开着的那一份外面就看不到了
            synchronized (files) { files.computeIfPresent(log, (k, v) -> v + t); }
            log("camcorder." + pid, "camcorder", "SIM_ONLY " + t.trim());
        });
        synchronized (files) { if (cam.file || cam.grow > 0) files.put(x.out, ""); files.put("/dev/shmem/slogger2/camcorder." + pid, ""); }
        recorders.put(x.pid, x);
        recorded.incrementAndGet();
        x.start();
        return x;
    }

    /** 有这个文件吗，内容是什么 */
    String file(String path) { synchronized (files) { return files.get(path); } }
    void file(String path, String body) { synchronized (files) { files.put(path, body); } }

    @Override public void close() {
        closed = true;
        ALL.remove(port(), this);
        for (FakeCamcorder x : recorders.values()) x.kill();
        try { server.close(); } catch (IOException e) { /* 退出时关不掉也没关系 */ }
        dropAll();
    }

    /** 所有人都断线，像车机睡了一觉 */
    void dropAll() { for (Socket s : open) try { s.close(); } catch (IOException e) { /* 已经断了 */ } }

    private void accept() {
        while (!closed) {
            try {
                Socket s = server.accept();
                thread("fake-qnx-user", () -> { try { new Session(s).run(); } catch (IOException | InterruptedException e) { /* 对面断开 */ } });
            } catch (IOException e) { if (closed) return; }
        }
    }

    // ------------------------------------------------------------ 日志

    private record Row(long n, String text) { }

    private static final ThreadLocal<SimpleDateFormat> STAMP = ThreadLocal.withInitial(() -> new SimpleDateFormat("MMM dd HH:mm:ss.SSS", Locale.US));

    /** 程序名、缓冲区名各占一栏，右对齐 */
    private String row(String proc, String buf, String text) { return row(stamp(), proc, buf, text); }

    private String stamp() { return STAMP.get().format(new Date(System.currentTimeMillis() + skew)); }

    private static String row(String stamp, String proc, String buf, String text) {
        StringBuilder b = new StringBuilder(stamp);
        for (int i = proc.length(); i < 31; i++) b.append(' ');
        b.append(proc);
        for (int i = buf.length(); i < 21; i++) b.append(' ');
        return b.append(buf).append("      0  ").append(text).toString();
    }

    /** 写一行日志 */
    void log(String proc, String buf, String text) { push(proc, row(proc, buf, text)); }

    private void push(String proc, String l) {
        synchronized (rings) {
            born.putIfAbsent(proc, l.substring(0, 19));
            ArrayDeque<Row> q = rings.computeIfAbsent(proc, k -> new ArrayDeque<>());
            q.add(new Row(rows++, l));
            if (q.size() > 1500) q.poll();
        }
        for (Tail t : tails) if (t.takes(proc)) t.q.offer(l);
    }

    /** 放一行录下来的实车日志：时刻换成现在。live 为 false 时只进缓冲，不实时往外送 */
    void replay(String l, boolean live) {
        if (l.length() < 20) return;
        String t = stamp() + l.substring(19), proc = t.substring(19).trim();
        int k = proc.indexOf(' ');
        if (k < 0) return;
        proc = proc.substring(0, k);
        if (live) { push(proc, t); return; }
        synchronized (rings) {
            born.putIfAbsent(proc, l.substring(0, 19));
            ArrayDeque<Row> q = rings.computeIfAbsent(proc, x -> new ArrayDeque<>());
            q.add(new Row(rows++, l));
            if (q.size() > 1500) q.poll();
        }
    }

    /** 清空日志缓冲，像车机刚醒来 */
    void wipe() { synchronized (rings) { rings.clear(); } }

    /** 已经写下的日志，最旧的在前。some 是只要哪几份，null 是全部 */
    private List<String> history(Set<String> some) {
        List<Row> a = new ArrayList<>();
        synchronized (rings) { rings.forEach((k, q) -> { if (some == null || some.contains(name(k))) a.addAll(q); }); }
        a.sort(java.util.Comparator.comparingLong(Row::n));
        List<String> o = new ArrayList<>(a.size());
        if (some == null) for (int i = 0; i < bulk; i++) o.add(row("watchdog.49188", "slog", "SIM_ONLY other program, line " + i + ", nothing the app needs from here"));
        for (Row r : a) o.add(r.text);
        return o;
    }

    /** 卡住不往外送，日志在里面越积越多 */
    volatile boolean stall;

    /** 自己不再定时写东西，全由虚拟车来写 */
    volatile boolean driven;

    private void ticks() {
        for (int i = 0; !closed; i++) {
            try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            if (driven) continue;
            // 实车上着电时 CLST 每秒都写，PRO 隔一两秒
            if (i % 10 == 0) log("CLST.614474", "CLST", "SIM_ONLY alive");
            if (i % 15 == 0) log("PRO.1650808", "PRO", "onSubscribe SIM_ONLY alive");
            if (spam) for (int k = 0; k < 3; k++) log("avasSvr.1753217", "slog", "[onBroadcast][507]onBroadcast msg_code:" + new int[]{38084352, 36779904, 10555376}[k] + ".");
            if (i % 50 == 0) log("GAUGE.614475", "GAUGE", "ProcessNewEnergy energyPre.PowerPointer 100 energyPre.AvailPower 0 energyPre.PowerBattery_Status 1 energyPre.PowerBattery_Percent "
                    + Math.round(get("soc")) + " energyPre.DriveHabit 100 energyPre.ChrgTime_Hour 254");
            // 开着的时候车速总在跳，一秒报很多次；停着不报
            if (get("speed") > 0) speed(get("speed") + i % 3 * 0.05625);
            // 这里的 gear 是挡杆的位置
            if (i % 300 == 0) log("avasSvr.1753217", "slog", String.format(Locale.US, "[writeData][358][AVAS-OTHER]receive mode:2, gear:%d, speed:%.3f, speedValid:1, engineRuning:%d, power mode:2, powermodValid:1",
                    (int) get(car.containsKey("lever") ? "lever" : "gear"), get("speed"), get("rpm") > 0 ? 3 : 1));
        }
    }

    private void speed(double v) { log("avasSvr.1753217", "slog", String.format(Locale.US, "[signalAdapter][222]ESP_FD2_VehSpd value:%.6f", v)); }

    private double get(String k) { Double v = car.get(k); return v == null ? 0 : v; }

    /** 总线上的数，给 FakeBus 用。没说过的是 NaN */
    private double bus(String k) {
        double x = car.getOrDefault(k, Double.NaN);
        if (k.equals("steer")) return 5.3;
        if (!k.equals("lever")) return x;
        // 总线上挡杆是 P R N D M 排下来的，gear 也是；日志里的是 0 7 6 5 8
        return x != x ? car.getOrDefault("gear", x) : x == 0 ? 0 : x == 8 ? 4 : 8 - x;
    }

    /** 虚拟车上有东西变了。写法照实车日志；实车上还没见过的写成 SIM_ONLY */
    public void put(String k, double v) {
        Double old = car.put(k, v);
        // 方向盘加热原来开着的，头一次报的就是 0
        if (old == null ? v == 0 && !k.equals("heat") : old == v) return;
        int n = (int) v;
        switch (k) {
            case "gear" -> gear(n);
            case "door", "belt" -> log("HMI.467015", "HMI", "[WarningPageCtr.cpp][364] doorWarn=" + (int) get("door") + " seatWarn=" + (int) get("belt") + " m_doorWarn=0 m_seatWarn=0 value=" + (get("door") > 0 ? 1 : 3));
            case "turnL", "turnR" -> log("avasSvr.1753217", "slog", "[signalAdapter][1477]R_PBOX1_" + (k.equals("turnL") ? "L" : "R") + "TurnLmpSts_R_PBox value:" + n);
            case "lock" -> log("HMI.467015", "HMI", "[PowerManager.cpp][102] lock cur=" + n + ",pre=" + (1 - n));
            // 挡杆：0 P、5 D、6 N、7 R
            case "lever" -> log("PRO.1654907", "PRO", "broadcast 4259857,0 " + n + " ;  ");
            case "heat" -> {
                log("PRO.1650808", "PRO", "onRecvSetREQ 6619681," + (n + 1) + " ; ");
                log("PRO.1650808", "PRO", "broadcast 4194331,0 " + n + " ;  ");
                log("PRO.1650808", "PRO", "broadcast 6619681,0 " + (n + 1) + " ;  ");
            }
            // 发动机转起来、停下来，PRO 各写一行
            case "rpm" -> { if ((old != null && old > 0) != v > 0) log("PRO.1650808", "PRO", "broadcast 4915229,0 " + (v > 0 ? 2 : 0) + " ;  "); }
            // 动力电池：往里充时电流是负的。插枪这一行只管慢充
            case "amp", "volt" -> log("PRO.1650808", "PRO", String.format(Locale.US, "broadcast %d,0 %.6f ;  ", k.equals("amp") ? 3997716 : 7340033, v));
            case "plug" -> log("WARNING.340025", "WARNING", "[callbackchimeData][634]CChimeClient:OBC2_317 CAN timeoutflag:0, sts_flag:0, OBC_ConnectSts:" + n + " !");
            case "speed" -> speed(v);
            case "soc" -> { }
            default -> log("sim.1", "sim", "SIM_ONLY " + k + "=" + n);
        }
    }

    /** 挂到一个挡时，四个程序各写一行：0 P、1 R、2 N、3 D */
    private void gear(int n) {
        log("WHUD.630864", "WHUD", "[whudkanziStruct.h][244] tt_gear=" + n + " 1 255 0");
        log("ANIMAI.421952", "ANIMAI", "[onBroadcast][545]Received gear message,the gear state is 1 and the gear value is " + n + ", animation playing status:153");
        log("safteTT.430145", "safteTT", "(onBroadcast:183) tt_gear =" + n + " 1 255 0");
        log("SAFETY.340022", "SAFETY", "[OnDataChangedSafetyGear][2849]SafetyApplication::OnDataChangedSafetyGear, gear_vlaue : " + n + ", gear_status : 1, gear_shift_value : 255");
    }

    // ------------------------------------------------------------ 文件树

    /** 每块屏一份快照。字段名参考 QNX 官方文档，数值来自车型配置 */
    void screens(List<com.cockpitlab.core.Platform.Screen> s) {
        synchronized (files) {
            files.keySet().removeIf(k -> k.startsWith("/dev/screen/"));
            files.put("/dev/screen/command", "");
            files.put("/dev/screen/requests", "\0\1二进制，不该读");
            for (com.cockpitlab.core.Platform.Screen x : s) {
                files.put("/dev/screen/0/dpy-" + (x.id + 1), "display " + (x.id + 1) + "\n    id string = SIM_ONLY " + x.name + "\n    current mode = " + x.w + "x" + x.h + " @ 60 Hz\n    dpi = " + x.dpi + "\n");
                files.put("/dev/screen/467015/win-" + (x.id + 1), "window " + (x.id + 1) + "\n    id string = SIM_ONLY\n    display = " + (x.id + 1) + "\n    destination rectangle = 0,0 " + x.w + "x" + x.h + "\n    order = 0\n");
            }
            files.put("/dev/screen/467015/str-1/str-1", "stream 1\n    format = rgba8888\n");
            files.put("/dev/screen/467015/str-1/str-1-0.bmp", "BM\0\0");
        }
    }

    private void fill() {
        files.put("/etc/system/config/display_config.json", "{\n  \"note\": \"SIM_ONLY\",\n  \"cluster\": {\"w\": 1920, \"h\": 720}\n}\n");
        files.put("/etc/hosts", "127.0.0.1 localhost\n193.18.1.200 qnx\n");
        files.put("/etc/passwd", "root::0:0::/root:/bin/sh\n");
        files.put("/etc/pf.conf", "# SIM_ONLY\npass all\n");
        files.put("/etc/vidc_enc_test_cfg.txt", "# SIM_ONLY\nOutFile=/tmp/out.h264\n");
        files.put("/usr/lib/graphics/sa8155/graphics.conf", "begin khronos\n  begin egl display 1\n    egl-dlls = SIM_ONLY\n  end egl display\nend khronos\n\nbegin winmgr\n  begin globals\n    alloc-config = SIM_ONLY\n  end globals\n"
                + "  begin display 1\n    video-mode = 1920 x 720 @ 60\n  end display\n  begin display 2\n    video-mode = 480 x 240 @ 60\n  end display\nend winmgr\n");
        files.put("/usr/bin/pidin", "\177ELF");
        files.put("/opt/hmi/config/hud_layout.ini", "; SIM_ONLY\n[hud]\nwidth=480\nheight=240\nvin=LGWFF7A53SIM12345\n");
        files.put("/opt/hmi/config/没有扩展名的不读", "x");
        files.put("/opt/hmi/bin/HMI", "\177ELF");
        files.put("/opt/hmi/res/arrow.png", "\211PNG\r\n\032\n SIM_ONLY\r\n\0\n");
        files.put("/var/log/account.txt", "password=hunter22\n");
        files.put("/pps/vehicle/status.txt", "@status\nsim_only::1");
        files.put("/dev/ser1", "");
        for (String p : new String[]{"HMI.467015", "avasSvr.1753217", "PRO.1650808"}) files.put("/dev/shmem/slogger2/" + p, "");
        files.put("/proc/1/as", "");
        for (int i = 0; i < 20; i++) log("HMI.467015", "HMI", "[SimBoot] SIM_ONLY boot line " + i);
    }

    /** 实车上一行就是八位的编号和整句命令，后面多一个空格 */
    private static final String[] PROCS = {"       1 procnto-smp-instr -v ", "   36885 screen -c /usr/lib/graphics/sa8155/graphics.conf ", "   49183 AudioEngine ", "   49185 ais_server -L0 ", "  430145 safteTT ",
            "  467015 /opt/hmi/bin/HMI --config=/opt/hmi/config/hud_layout.ini ", "  614475 GAUGE ", "  630864 WHUD ", "  380992 vt_avm ", " 1753217 avasSvr ", "   90001 telnetd "};

    private static String udp(String from, String to) { return String.format("udp        0      0  %-22s %-22s            ", from, to); }

    private static String ls(char type, long size, String name) {
        return String.format("%s  1 root      root      %10d Dec 28 2026  %s", type == 'd' ? "drwxrwxr-x" : type == 'l' ? "lrwxrwxrwx" : "-rw-r--r--", size, name);
    }

    /** dir 下面一层的名字，值为 -1 表示目录 */
    private Map<String, Long> under(String dir) {
        String at = dir.endsWith("/") ? dir : dir + "/";
        Map<String, Long> m = new TreeMap<>();
        synchronized (files) {
            for (Map.Entry<String, String> e : files.entrySet()) {
                if (!e.getKey().startsWith(at)) continue;
                String rest = e.getKey().substring(at.length());
                int k = rest.indexOf('/');
                if (k < 0) m.put(rest, (long) e.getValue().getBytes(StandardCharsets.UTF_8).length); else m.put(rest.substring(0, k), -1L);
            }
        }
        return m;
    }

    private void list(String dir, boolean deep, List<String> out) {
        String at = dir.length() > 1 && dir.endsWith("/") ? dir.substring(0, dir.length() - 1) : dir;
        Map<String, Long> m = under(at);
        if (deep) out.add(at + ":");
        out.add("total " + m.size());
        for (Map.Entry<String, Long> e : m.entrySet()) out.add(ls(e.getValue() < 0 ? 'd' : '-', Math.max(0, e.getValue()), e.getKey()));
        if (deep) for (Map.Entry<String, Long> e : m.entrySet()) if (e.getValue() < 0) { out.add(""); list((at.equals("/") ? "" : at) + "/" + e.getKey(), true, out); }
    }

    // ------------------------------------------------------------ 一个登录

    private final class Session {
        final Socket s;
        final InputStream in;
        final OutputStream out;
        final BlockingQueue<Integer> keys = new LinkedBlockingQueue<>();
        volatile boolean intr, gone;
        int code;
        final List<FakeCamcorder> mine = new ArrayList<>();

        Session(Socket s) throws IOException { this.s = s; in = s.getInputStream(); out = s.getOutputStream(); }

        void say(String t) throws IOException {
            byte[] b = t.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
            // 真的 telnet 会把 0xFF 写成两个。整段一起写：一个字节一个字节写，一秒八百行跟不上
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(b.length + 16);
            for (byte x : b) { if (x == (byte) 255) o.write(255); o.write(x); }
            synchronized (out) { out.write(o.toByteArray()); out.flush(); }
        }

        void run() throws IOException, InterruptedException {
            open.add(s);
            boolean in8 = logins.incrementAndGet() + others <= LIMIT;
            peak = Math.max(peak, logins.get() + others);
            try {
                if (!in8) { say("All network ports in use.\n"); return; }
                // 协商：DO TTYPE、DO NAWS、WILL ECHO、WILL SGA，再来一段子协商
                synchronized (out) { out.write(new byte[]{-1, -3, 24, -1, -3, 31, -1, -5, 1, -1, -5, 3, -1, -6, 24, 1, -1, -16}); out.flush(); }
                if (mute) { Thread.sleep(60000); return; }
                thread("fake-qnx-keys", this::read);
                say("\nQNX Neutrino (sim) (ttyp0)\n\nlogin: ");
                String who = line();
                if (who == null) return;
                Thread.sleep(slow);
                if (askPassword) { say("Password:"); line(); say("\nLogin incorrect\n"); return; }
                say("\n# ");
                for (String l; (l = line()) != null; ) {
                    intr = false;
                    if (!exec(l)) return;
                    say("# ");
                }
            } finally {
                gone = true;
                // 退出登录时，终端会给它启动的程序发挂断信号
                if (!cam.hardy) for (FakeCamcorder x : mine) x.kill();
                logins.decrementAndGet();
                open.remove(s);
                s.close();
            }
        }

        /** 收字节、去掉协商、回显、认 Ctrl+C */
        void read() {
            int st = 0;
            long deafTo = System.nanoTime();
            try {
                for (int c; (c = in.read()) >= 0; ) {
                    if (st == 0 && c == 255) st = 1;
                    else if (st == 1) st = c >= 251 ? 2 : 0;
                    else if (st == 2) st = 0;
                    else if (c == 3) { keys.clear(); intr = true; deafTo = System.nanoTime() + swallow * 1000000L; say("^C\n"); }
                    else if (System.nanoTime() >= deafTo) keys.add(c);
                }
            } catch (IOException e) { /* 对面断开 */ }
            gone = true;
        }

        String line() throws InterruptedException, IOException {
            StringBuilder b = new StringBuilder();
            while (!gone || !keys.isEmpty()) {
                Integer c = keys.poll(50, TimeUnit.MILLISECONDS);
                if (c == null) continue;
                if (c == '\n' || c == '\r') { say(b + "\n"); return b.toString(); }
                // 终端一行最多 255 字节，再多就丢
                if (b.length() < 255) b.append((char) (int) c);
            }
            return null;
        }

        /** 跑一行。分号隔开，按了 Ctrl+C 后面的都不跑。返回 false 表示退出登录 */
        boolean exec(String l) throws IOException, InterruptedException {
            // 单独的 & 也断句，前面那句放到后台
            for (String part : l.split(";|(?<= &)(?= )")) {
                if (intr) { code = 130; return true; }
                String c = part.trim();
                if (c.isEmpty()) continue;
                if (c.equals("exit")) return false;
                if (lag > 0 && !c.startsWith("echo ")) Thread.sleep(lag);
                java.util.regex.Matcher to = WRITE.matcher(c);
                if (to.matches()) {
                    ran.add(c);
                    synchronized (files) { files.merge(to.group(3), to.group(1) + "\n", (a, b) -> to.group(2).equals(">") ? b : a + b); }
                    code = 0;
                    continue;
                }
                if (c.startsWith("echo ")) { say(c.substring(5).replace("\"", "").replace("$?", String.valueOf(code)) + "\n"); continue; }
                if (c.endsWith(" 2>&1 &")) { ran.add(c); behind(c.substring(0, c.length() - 7)); code = 0; continue; }
                if (c.endsWith(" 2>&1")) c = c.substring(0, c.length() - 5);
                // 鸣野自己听日志时这样写
                if (c.startsWith("slog2info ") && c.endsWith(" 2>/dev/null")) c = c.substring(0, c.length() - 12);
                if (c.startsWith("nice -n 5 ")) {
                    if (noNice) { say("sh: nice: cannot execute - No such file or directory\n"); code = 1; continue; }
                    c = c.substring(10);
                }
                ran.add(c);
                if (c.equals(dropOn)) { dropOn = null; s.close(); return false; }
                if (c.equals(hangOn)) { while (!intr && !gone) Thread.sleep(20); continue; }
                code = cmd(c);
            }
            return true;
        }

        /** 放到后台去跑的，只认录像程序。说的话写进 > 后面的文件 */
        void behind(String c) throws IOException {
            int k = c.lastIndexOf(" >");
            String log = c.substring(k + 2).trim(), what = c.substring(0, k);
            if (noCam || !what.startsWith("camcorder ")) { file(log, "sh: " + what + ": cannot execute - No such file or directory\n"); return; }
            file(log, "");
            try {
                mine.add(record(what, log));
                moves.add(new Move(clock.getAsLong(), true, mine.get(mine.size() - 1).cam));
                say("[" + mine.size() + "] " + mine.get(mine.size() - 1).pid + "\n");
            } catch (IOException e) { file(log, "SIM_ONLY " + e.getMessage() + "\n"); }
        }

        void dump(List<String> l) throws IOException, InterruptedException {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < l.size() && !gone; i++) {
                b.append(l.get(i)).append('\n');
                if (b.length() > 8000 || i == l.size() - 1) {
                    if (intr && !stubborn) return;
                    say(b.toString());
                    if (pace > 0) Thread.sleep(b.length() * 1000L / pace);
                    b.setLength(0);
                }
            }
        }

        int cmd(String c) throws IOException, InterruptedException {
            boolean pick = c.startsWith("slog2info -b ") && c.endsWith(" -W") && !noPick && !mix.equals("refuse");
            if (c.equals("slog2info -W") || pick) {
                Set<String> some = pick ? Set.of(c.substring(13, c.length() - 3).split(",")) : null;
                if (pick && (mix.equals("end") || mix.equals("old"))) dump(history(some));
                if (pick && mix.equals("end")) return 0;
                BlockingQueue<String> q = new LinkedBlockingQueue<>();
                Tail me;
                synchronized (rings) {
                    me = new Tail(q, late ? Set.copyOf(rings.keySet()) : null, pick && mix.equals("mute") ? Set.of() : some);
                    for (Map.Entry<String, String> e : born.entrySet()) if (some == null || some.contains(name(e.getKey()))) q.add(row(e.getValue(), e.getKey(), "", "-----ONLINE-----"));
                }
                tails.add(me);
                try {
                    while (!intr && !gone) {
                        String l = q.poll(50, TimeUnit.MILLISECONDS);
                        if (l == null) continue;
                        StringBuilder b = new StringBuilder(l).append('\n');
                        for (int i = 0; i < 200 && (l = q.poll()) != null; i++) b.append(l).append('\n');
                        while (stall && !intr && !gone) Thread.sleep(20);
                        say(b.toString());
                    }
                } finally { tails.remove(me); }
                return 0;
            }
            List<String> o = new ArrayList<>();
            int rc = 0;
            if (c.equals("uname -a")) o.add("QNX sim 7.0.0 2026/01/01-00:00:00EST SA8155P_v3.0 aarch64le");
            else if (c.equals("date")) o.add(new SimpleDateFormat("EEE MMM dd HH:mm:ss zzz yyyy", Locale.US).format(new Date()));
            else if (c.equals("slog2info")) o.addAll(history(null));
            else if (c.startsWith("slog2info -b ") && !c.endsWith(" -W") && !noPick) o.addAll(history(Set.of(c.substring(13).split(","))));
            // 实车上不认的选项就是这么回的
            else if (c.startsWith("slog2info -")) { o.add("Error with argument '" + c.charAt(11) + "'"); o.add(""); o.add("To get help, type \"use slog2info\""); rc = 1; }
            else if (c.equals("pidin ar")) {
                o.add("     pid Arguments");
                o.addAll(List.of(PROCS));
                for (FakeCamcorder x : recorders.values()) if (!x.dead) o.add(String.format("%8d %s ", x.pid, x.args));
            } else if (c.equals("command -v camcorder")) { if (noCam) rc = 1; else o.add("/bin/camcorder"); }
            else if (c.startsWith("kill ")) {
                FakeCamcorder x = recorders.get(Integer.parseInt(c.substring(c.lastIndexOf(' ') + 1)));
                if (x == null || x.dead) { o.add("sh: kill: No such process"); rc = 1; }
                // 强行停会卡住整台车机，应用里不该有。-2 是 Ctrl-C，只许用在最后一路上
                else if (c.startsWith("kill -") && !c.startsWith("kill -2 ")) throw new IllegalStateException("强行停了：" + c);
                else if (c.startsWith("kill -") && recorders.values().stream().filter(y -> !y.dead).count() > 1) throw new IllegalStateException("别的还在录，就用了 Ctrl-C：" + c);
                else { moves.add(new Move(clock.getAsLong(), false, x.cam)); x.ask(c.startsWith("kill -")); }
            } else if (c.startsWith("rm -f ")) { synchronized (files) { for (String f : c.substring(6).split(" ")) files.remove(f); } }
            else if (c.equals("netstat -an")) {
                o.add("Active Internet connections (including servers)");
                o.add("Proto Recv-Q Send-Q  Local Address          Foreign Address        State      ");
                o.add("tcp        0     62  193.18.1.200.23        193.18.1.201.65207     ESTABLISHED");
                o.add(udp("*.514", "*.*"));
                o.add(udp("193.18.1.200.50001", "*.*"));
                for (FakeCamcorder x : recorders.values()) if (x.from() > 0) o.add(udp("*." + x.from(), "*.*"));
            } else if (c.equals("ls -l /tmp/ck_cam*")) {
                Map<String, Long> m = new TreeMap<>();
                synchronized (files) { files.forEach((k, v) -> { if (k.startsWith("/tmp/ck_cam")) m.put(k, (long) v.getBytes(StandardCharsets.UTF_8).length); }); }
                for (FakeCamcorder x : recorders.values()) m.computeIfPresent(x.out, (k, v) -> x.written);
                if (m.isEmpty()) { o.add("ls: No such file or directory (/tmp/ck_cam*)"); rc = 1; }
                m.forEach((k, v) -> o.add(ls('-', v, k)));
            } else if (c.startsWith("pidin") || c.startsWith("mount") || c.startsWith("df") || c.startsWith("ifconfig") || c.startsWith("netstat")) o.add("SIM_ONLY " + c);
            else if (c.startsWith("ls -l")) {
                String p = c.substring(c.indexOf('/'));
                if (noScreen && p.startsWith("/dev/screen") || under(p).isEmpty()) { o.add("ls: No such file or directory (" + p + ")"); rc = 1; }
                else list(p, c.startsWith("ls -lR"), o);
            } else if (c.startsWith("cat ")) {
                String b;
                synchronized (files) { b = files.get(c.substring(4)); }
                if (b == null) { o.add("cat: " + c.substring(4) + ": No such file or directory"); rc = 1; }
                // 结尾没有换行的文件，后面的记号会直接粘上来，和真的一样
                else { say(b); return 0; }
            } else if (c.startsWith("od -An -v -tx1 ")) {
                String b;
                synchronized (files) { b = files.get(c.substring(15)); }
                if (b == null) { o.add("od: No such file or directory"); rc = 1; }
                else {
                    StringBuilder x = new StringBuilder();
                    byte[] y = b.getBytes(StandardCharsets.UTF_8);
                    for (int i = 0; i < y.length; i++) { x.append(String.format(" %02x", y[i])); if (i % 16 == 15 || i == y.length - 1) { o.add(x.toString()); x.setLength(0); } }
                }
            } else { o.add("sh: " + c + ": cannot execute - No such file or directory"); rc = 127; }
            dump(o);
            return rc;
        }
    }

    private static final java.util.regex.Pattern WRITE = java.util.regex.Pattern.compile("echo (\\S+) (>>?)(/\\S+)");

    /** 从外面让环视出毛病：名字后面跟一个数 */
    private boolean spoil(String k, double v) {
        switch (k) {
            case "camLoss" -> cam.loss = v;
            case "camSwap" -> cam.swap = (int) v;
            case "camMute" -> cam.mute = (int) v;
            case "camWarm" -> cam.warm = (int) v;
            case "camHardy" -> cam.hardy = v > 0;
            case "camGrow" -> cam.grow = (int) v;
            case "camWall" -> cam.wall = (int) v;
            case "camQuit" -> cam.quits = v > 0 ? "SIM_ONLY Error: qcarcam_open failed, input is busy" : null;
            // 实车上的几种毛病：第几路下一次一开就崩、一开就退，哪几路停不掉，原厂在用，有没有画面文件
            case "camCrash" -> cam.next((int) v, "c");
            case "camGone" -> cam.next((int) v, "q");
            case "camDeaf" -> cam.deaf = (int) v;
            case "camTaken" -> cam.taken = (int) v;
            case "camFile" -> cam.file = v > 0;
            // 别的应用也来录第几路
            case "camOther" -> {
                try { stranger("/tmp/other.cfg", com.cockpitlab.core.cap.CamCmd.expect((int) v, "127.0.0.1", 47000, 9000).replace("/tmp/ck_cam", "/tmp/other")); }
                catch (IOException e) { System.out.println("没开成：" + e); }
            }
            case "camNone" -> noCam = v > 0;
            // 这一路的程序自己没了
            case "camDie" -> { FakeCamcorder x = recorder((int) v); if (x != null) x.kill(); }
            case "slow" -> slow = (int) v;
            default -> { return false; }
        }
        return true;
    }

    /** 单独跑一个，给安卓模拟器和 GitHub 上的测试用：java -cp 仿真器.jar com.cockpitlab.sim.FakeQnx 端口 [采集包里的 timeline.txt [从第几秒]] */
    public static void main(String[] a) throws Exception {
        FakeQnx q = new FakeQnx(a.length > 0 ? Integer.parseInt(a[0]) : 18323, true);
        q.screens(List.of(new com.cockpitlab.core.Platform.Screen(0, "cluster", 1920, 720, 160, false, true), new com.cockpitlab.core.Platform.Screen(1, "hud", 480, 240, 160, false, true)));
        q.put("soc", 71);
        FakeBus bus = new FakeBus(18401);
        bus.car = q::bus;
        Gate.open(46001);
        System.out.println("假的 QNX 在 " + q.port() + " 端口" + (a.length > 1 ? "，重放 " + a[1] : ""));
        if (a.length > 1) {
            q.driven = true;
            new Replay(q, new File(a[1]), a.length > 2 ? Double.parseDouble(a[2]) : 0, null);
        }
        // 从键盘这一头一行一个“名字 数”，比如 turnL 1。没发过就一直停着、挂 P 挡，隔几秒说一遍
        AtomicBoolean hand = new AtomicBoolean();
        Thread in = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(System.in))) {
                for (String l; (l = r.readLine()) != null; ) {
                    String[] p = l.trim().split(" ");
                    if (p.length != 2) continue;
                    if (q.spoil(p[0], Double.parseDouble(p[1]))) continue;
                    hand.set(true);
                    q.put(p[0], Double.parseDouble(p[1]));
                }
            } catch (IOException | NumberFormatException e) { System.out.println("读不懂：" + e); }
        });
        in.setDaemon(true);
        in.start();
        Set<String> told = new TreeSet<>();
        String was = "", sins = "";
        for (int i = 1; ; i++) {
            Thread.sleep(500);
            StringBuilder b = new StringBuilder();
            for (FakeCamcorder x : q.recorders.values()) if (!x.dead) b.append(' ').append(x.cam);
            if (!b.toString().equals(was)) { was = b.toString(); System.out.println("正在录：" + (was.isEmpty() ? "没有" : was.trim())); }
            // 应用不该做的，模拟器检查（smoke.py）看着它们是不是一直是 0
            String n = "占满了又去开 " + q.cam.full + "，没歇够就开 " + q.cam.stalls + "，先停了最早的连累了 " + q.cam.hurt + "，再也开不成 " + (q.cam.spoilt ? 1 : 0);
            if (!n.equals(sins)) { sins = n; System.out.println("记数：" + n); }
            if (i % 10 != 0) continue;
            if (!hand.get()) q.gear(0);
            for (String c : q.ran) if (told.add(c)) System.out.println("收到 " + c);
        }
    }
}
