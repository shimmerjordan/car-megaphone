package com.cockpitlab.sim;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 假的录像程序：照设置文件，把 sim/cam 里的一段录像一圈一圈地用 RTP 发出去，一秒 30 张。
 *
 * 和车上的一样：先发解码要用的参数，PPS 后面跟着一截没用的字节；一张画面拆成几个包，最后一个打结束记号；15 张里有一张完整的；发够张数自己退出；
 * 只往网上发，不写画面文件。
 * 包的编号和时刻都从快要绕回 0 的地方开始，每次跑都会碰到绕回。
 * 好好录着、一声不响退了的时候它什么也不说，崩了才有一句。
 * 实车上见过的毛病都学得会，见 Trouble：开不成（发两个包就崩，或者 150 毫秒就退），停不掉，画面停住程序还在，原厂一用就断。
 * 几路合用一头的脾气平常就有，见 Trouble.real。
 * 退出登录以后还在不在没见过，平常按最坏的来：跟着登录一起停。画面文件不叫 .h264 就不录。
 */
final class FakeCamcorder extends Thread {
    /** 出的毛病，几路共用，随时能改 */
    static final class Trouble {
        /** 开始以后多久才有第一张（毫秒）；每一百个包丢几个；每隔几个包就把相邻两个调个儿，0 是不调 */
        volatile int warm = 700, swap;
        volatile double loss;
        /** 哪几路没有画面，程序照样在跑（第 4 路是 1<<4）；哪几路请它停不理 */
        volatile int mute, deaf;
        /** 请它停以后过多久才退；退出登录以后它还在 */
        volatile int slow = 120;
        volatile boolean hardy;
        /** 接下来几次开始各是什么下场，见 next */
        private final Map<Integer, StringBuilder> fate = new HashMap<>();
        /** 开了半秒，说完这一句就自己退出，null 是好好录 */
        volatile String quits;
        /** 原厂正在用摄像头，新的都开不起来，开着的：1 画面停住，程序还在；2 自己退出；0 是没在用 */
        volatile int taken;
        /** 有没有画面文件，车上没有；一秒长多少字节，不是 0 就一定有 */
        volatile boolean file;
        volatile int grow;
        /** 中间的防火墙：0 没有；1 应用先从收画面的端口往这边发过包才放行；2 一直不放行。拦下的也到了车机的网口，只是没交给应用 */
        volatile int wall;
        /** 到了车机网口的包；其中被拦下的 */
        final AtomicLong came = new AtomicLong(), held = new AtomicLong();
        /** 不打“一张结束了”的记号；参数只在开头发一次 */
        volatile boolean noMark, once;
        /** 各路的镜头对着哪边，见 Scene.NAME */
        volatile int[] seat = SEAT;

        /**
         * 几路合用一头的脾气，实车上都见过，平常都有：
         * 最早开的那一路没了，别的过一秒全停住，程序还在。这时候又开新的，从此哪一路都一声不响就退，直到车机重启（spoilt）；
         * 一共四个位子。程序没了，崩的、停掉的都一样，位子十五秒半以后才空出来；占满了又去开（full 数着），一声不响就退；
         * 那边一路也没在跑、刚没的还占着位子，这时候去开，整台车机都卡住（stalls 数着），十七秒才有画面。
         * hurt 是应用先停了最早开的，一共连累过几路。
         */
        volatile boolean real = true, spoilt;
        final AtomicInteger stalls = new AtomicInteger(), hurt = new AtomicInteger(), full = new AtomicInteger();
        /** 按 Ctrl-C 请它停会怎样，没有实车试过：0 和 kill 一样；1 收拾好再退，不占位子；2 不理 */
        volatile int ctrl;
        /** 按哪只钟算 */
        volatile LongSupplier clock = () -> System.nanoTime() / 1000000;
        private static final long AFTER = 1000, DUMP = 15500, STALL = 17000;
        /** 在跑的，先开的在前；刚没了的几个，各到什么时候才空出位子 */
        private final List<FakeCamcorder> crew = new ArrayList<>();
        private final List<Long> ghosts = new ArrayList<>();

        /** 又开了一路，是什么下场：见 next，0 是好好录 */
        private synchronized char join(FakeCamcorder x) {
            long t = clock.getAsLong();
            if (real && x.ours) {
                if (crew.stream().anyMatch(y -> y.still != Long.MAX_VALUE)) spoilt = true;
                ghosts.removeIf(g -> g <= t);
                if (spoilt) return 'q';
                if (crew.size() + ghosts.size() > 3) { full.incrementAndGet(); return 'q'; }
                if (crew.isEmpty() && !ghosts.isEmpty()) { stalls.incrementAndGet(); x.late = ghosts.get(ghosts.size() - 1) + STALL - DUMP; }
            }
            char how = taken > 0 ? 'q' : fate(x.cam);
            if (how != 'q' && x.ours) crew.add(x);
            return how;
        }

        /** 这一路没了 */
        private synchronized void left(FakeCamcorder x, boolean crash) {
            long t = clock.getAsLong();
            int k = crew.indexOf(x);
            if (k < 0) return;
            crew.remove(k);
            if (!x.neat) ghosts.add(t + DUMP);
            if (!crash && real && k == 0 && x.frames > 0) for (FakeCamcorder y : crew) { y.still = Math.min(y.still, t + AFTER); if (x.asked) hurt.incrementAndGet(); }
        }

        /** 车机重启，那边也从头来：在跑的没了，位子都空出来 */
        synchronized void reboot() { crew.clear(); ghosts.clear(); spoilt = false; }

        /** 第 cam 路接下来几次开始，一次一个字，用完就好好录：c 发两个包就崩，q 150 毫秒就退、什么也不说 */
        void next(int cam, String how) { synchronized (fate) { fate.computeIfAbsent(cam, k -> new StringBuilder()).append(how); } }

        private char fate(int cam) {
            synchronized (fate) {
                StringBuilder b = fate.get(cam);
                if (b == null || b.length() == 0) return 0;
                char k = b.charAt(0);
                b.deleteCharAt(0);
                return k;
            }
        }
    }

    /** 和实车一样：后、右、前、左 */
    static final int[] SEAT = {1, 3, 0, 2};

    private static final Map<Integer, List<byte[]>> CLIPS = new HashMap<>();
    private static final int PART = 1400;
    private static final String CRASH = "Process %d (camcorder) terminated SIGSEGV code=1 fltno=11 ip=0000000db468fb5c(/lib64/libslog2.so.1@vslog2f+0x000000000000000c) mapaddr=0000000000001b5c. ref=0000000547480fd0\n";

    final int pid, cam, port;
    /** 启动的整句话；画面文件写在哪 */
    final String args, out;
    private final Trouble bad;
    private final Consumer<String> says;
    private final int most;
    private final InetAddress to;
    private final Gate gate;
    private final Random dice = new Random(7);
    volatile boolean dead;
    /** 请它停了；它会收拾好再退 */
    private volatile boolean asked, neat;
    /** 是鸣野开的；到这时候才有画面；从这时候起停住 */
    private final boolean ours;
    private volatile long late, still = Long.MAX_VALUE;
    /** 画面文件多大了；应用敲过门了 */
    volatile long written = 24;
    private volatile boolean open;
    /** 发了几张、几个包 */
    volatile int frames, packets;
    private int seq = 65500;
    private volatile DatagramSocket s;
    private byte[] held;

    /** says 收它说的话。设置不对就开不了，原因在异常里 */
    FakeCamcorder(int pid, String args, String cfg, Trouble bad, Consumer<String> says) throws IOException {
        super("fake-camcorder-" + pid);
        setDaemon(true);
        Map<String, String> m = new HashMap<>();
        for (String l : cfg.split("\n")) { int k = l.indexOf('='); if (k > 0) m.put(l.substring(0, k).trim(), l.substring(k + 1).trim()); }
        this.pid = pid;
        this.args = args;
        this.bad = bad;
        this.says = says;
        cam = Integer.parseInt(m.get("QcarcamInput"));
        port = Integer.parseInt(m.get("DestPort"));
        most = Integer.parseInt(m.get("NumFrames"));
        out = m.get("OutFile");
        ours = args.contains(" /tmp/ck_cam");
        for (String k : new String[]{"FrameWidth=1280", "FrameHeight=960", "OutputFrameWidth=1280", "OutputFrameHeight=960", "InputFormat=3", "EnableNetworkSink=1", "EnableRTP=1", "PayLoadType=RTP_H264", "FPS=30"})
            if (!k.endsWith("=" + m.get(k.substring(0, k.indexOf('='))))) throw new IOException("Error: bad config, want " + k);
        if (!out.endsWith(".h264")) throw new IOException("Error: unknown codec for OutFile " + out);
        to = InetAddress.getByName(m.get("RemoteIP"));
        // 这个地址不在这台电脑上：是安卓模拟器里的应用
        gate = NetworkInterface.getByInetAddress(to) == null ? Gate.at(port) : null;
    }

    /** 一段录像拆成一段一段（去掉起始码） */
    static List<byte[]> clip(int seat) throws IOException {
        synchronized (CLIPS) {
            List<byte[]> l = CLIPS.get(seat);
            if (l != null) return l;
            byte[] b;
            try (InputStream in = FakeCamcorder.class.getResourceAsStream("/sim/cam/" + seat + ".h264")) { b = in != null ? in.readAllBytes() : Files.readAllBytes(new File("sim/cam/" + seat + ".h264").toPath()); }
            l = new ArrayList<>();
            int from = -1;
            for (int i = 0; i + 2 < b.length; i++) if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) {
                if (from >= 0) l.add(java.util.Arrays.copyOfRange(b, from, b[i - 1] == 0 ? i - 1 : i));
                from = i + 3;
                i += 2;
            }
            l.add(java.util.Arrays.copyOfRange(b, from, b.length));
            // 编码器自己的说明不发
            l.removeIf(x -> (x[0] & 31) == 6);
            CLIPS.put(seat, l);
            return l;
        }
    }

    @Override public void run() {
        boolean crash = false;
        try (DatagramSocket x = new DatagramSocket()) {
            s = x;
            if (bad.quits != null) { says.accept("SIM_ONLY test VCAP_ENCODE, session 1\nSIM_ONLY input " + cam + "\n"); sleep(500); says.accept(bad.quits + "\n"); return; }
            char fate = bad.join(this);
            if (fate == 'q') { sleep(150); return; }
            Thread door = new Thread(() -> door(x), "fake-camcorder-door");
            door.setDaemon(true);
            door.start();
            List<byte[]> all = clip(bad.seat[cam - 4]);
            byte[] sps = null, pps = null;
            List<byte[]> pics = new ArrayList<>();
            for (byte[] n : all) { int t = n[0] & 31; if (t == 7) sps = n; else if (t == 8) pps = n; else pics.add(n); }
            byte[] tail = java.util.Arrays.copyOf(pps, pps.length + 6);
            for (int i = 0; i < 6; i++) tail[pps.length + i] = (byte) (0x5a + i * 37);
            sleep(bad.warm);
            long from = System.nanoTime();
            int ts = -90000;
            if (fate == 'c') { send(sps, 0, sps.length, null, ts, false); send(tail, 0, tail.length, null, ts, false); crash = true; says.accept(String.format(CRASH, pid)); return; }
            for (int n = 0; n < most && !dead; n++, ts += 3000) {
                long wait = from + n * 33333333L - System.nanoTime();
                if (wait > 0) sleep(wait / 1000000, (int) (wait % 1000000));
                written += bad.grow / 30;
                if (bad.taken > 1) return;
                long now = bad.clock.getAsLong();
                if ((bad.mute >> cam & 1) != 0 || bad.taken > 0 || now < late || now >= still) continue;
                // 停住以后接着来的，还是上一张的下一张
                byte[] p = pics.get(frames % pics.size());
                if (frames == 0 || (p[0] & 31) == 5 && !bad.once) { send(sps, 0, sps.length, null, ts, false); send(tail, 0, tail.length, null, ts, false); }
                picture(p, ts);
                frames++;
            }
        } catch (IOException e) { if (!dead) System.out.println("假的录像程序停了：" + e); }
        catch (InterruptedException e) { /* 被停掉 */ }
        finally {
            // 好好请它停的，要过一会儿才放得开镜头
            if (asked && !dead) try { Thread.sleep(bad.slow); } catch (InterruptedException e) { /* 被强行停掉 */ }
            bad.left(this, crash);
            dead = true;
        }
    }

    /** 等应用来敲门 */
    private void door(DatagramSocket x) {
        while (!open && !x.isClosed()) try { x.receive(new DatagramPacket(new byte[16], 16)); open = true; } catch (IOException e) { /* 上次发的没人收，或者停了 */ }
    }

    /** 从哪个端口往外发，还没开是 0 */
    int from() { DatagramSocket x = s; return x == null || x.isClosed() ? 0 : x.getLocalPort(); }

    private void picture(byte[] p, int ts) throws IOException {
        if (p.length <= PART) { send(p, 0, p.length, null, ts, true); return; }
        for (int at = 1; at < p.length; at += PART) {
            int n = Math.min(PART, p.length - at);
            boolean end = at + n == p.length;
            send(p, at, n, new byte[]{(byte) (p[0] & 0xE0 | 28), (byte) (p[0] & 31 | (at == 1 ? 128 : 0) | (end ? 64 : 0))}, ts, end);
        }
    }

    private void send(byte[] b, int at, int n, byte[] head, int ts, boolean end) throws IOException {
        int h = head == null ? 0 : head.length;
        byte[] o = new byte[12 + h + n];
        o[0] = (byte) 0x80;
        o[1] = (byte) (96 | (end && !bad.noMark ? 128 : 0));
        o[2] = (byte) (seq >> 8);
        o[3] = (byte) seq;
        for (int i = 0; i < 4; i++) { o[4 + i] = (byte) (ts >> 24 - i * 8); o[8 + i] = (byte) (pid * 7919 >> 24 - i * 8); }
        if (h > 0) System.arraycopy(head, 0, o, 12, h);
        System.arraycopy(b, at, o, 12 + h, n);
        seq = seq + 1 & 0xffff;
        packets++;
        if (bad.loss > 0 && dice.nextDouble() * 100 < bad.loss) return;
        if (bad.swap > 0 && held == null && packets % bad.swap == 0) { held = o; return; }
        put(o);
        if (held != null) { put(held); held = null; }
    }

    private void put(byte[] o) throws IOException {
        bad.came.incrementAndGet();
        if (bad.wall > 1 || bad.wall == 1 && !open) { bad.held.incrementAndGet(); return; }
        if (gate != null) gate.send(o);
        else s.send(new DatagramPacket(o, o.length, to, port));
    }

    /** 自己没了、跟着登录没了 */
    void kill() { dead = true; interrupt(); }

    /** 请它停，ctrl 是按 Ctrl-C。不理的那几路当没听见 */
    void ask(boolean ctrl) {
        if ((bad.deaf >> cam & 1) != 0 || asked || ctrl && bad.ctrl == 2) return;
        neat = ctrl && bad.ctrl == 1;
        asked = true;
        interrupt();
    }
}
