package com.cockpitlab.sim;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToDoubleFunction;

/**
 * 假的车内总线：名字服务、信号服务、转发原始报文的服务。
 * 消息的格式照公开的 fdbus（2020-09）写，和真的那一份逐字节比过。哪个数在哪里、什么时候发，照两台实车上录到的；
 * 这里自己写了一份，不从车型配置里拿：配置写错了，测试要看得出来。
 *
 * 信号服务：先听名字，一条消息订一个编号，马上回现在的数，以后变了才发；转速这些一秒最多给安卓一次。
 * 原始报文：通道 0 里变了的才发，连上以前的样子不补发。发动机停着，转速和节气门那两个报文一条都没有。
 */
public final class FakeBus implements Closeable {
    static final String FRAMES = "fdbus_mcu_ipc", SIGNALS = "fdbus_can_service";

    /** 一个数：叫什么，在哪个报文的第几位起、几位，一格多少、从几算起，信号服务里的编号 */
    private record Num(String key, int id, int bit, int len, double scale, double base, int sid) {
        Num(String key, int id, int bit, int len, double scale, double base) { this(key, id, bit, len, scale, base, id * 65536 + bit * (len < 2 ? 32 : len < 4 ? 64 : len < 8 ? 128 : len < 16 ? 256 : 512) + len * 16); }
    }

    private static final double PCT = 100 / 254.0;
    /** 写着编号的，是在车上订过、或者车上自己的清单里有的；别的照同一个算法 */
    private static final Num[] NUMS = {
            new Num("eng", 0x117, 31, 3, 1, 0, 18286576), new Num("rpm", 0x111, 47, 16, 0.125, 0, 17915648), new Num("pedal", 0x60, 103, 8, PCT, 0, 6317952), new Num("throttle", 0x271, 39, 8, PCT, 0, 40970112), new Num("torque", 0x8e, 27, 12, 0.25, -224, 9313216),
            new Num("coolant", 0x371, 31, 8, 0.75, -48, 57745280), new Num("gearOil", 0x236, 87, 8, 1, -40, 37115776), new Num("lever", 0x236, 111, 3, 1, 0, 37100528), new Num("gearNo", 0x221, 55, 4, 1, 0, 35724224), new Num("four", 0x251, 6, 4, 1, 0, 38863680),
            new Num("speed", 0x137, 332, 13, 0.05625, 0, 20466896), new Num("mode", 0x137, 119, 5, 1, 0, 20397008), new Num("brake", 0x19c, 24, 1, 1, 0, 27001616), new Num("dT", 0x319, 23, 1, 1, 0, 51970800), new Num("dH", 0x19b, 21, 1, 1, 0, 26935984),
            new Num("tp0", 0x395, 7, 8, 1.3725, 0, 60098432), new Num("tp1", 0x395, 23, 8, 1.3725, 0, 60102528), new Num("tp2", 0x395, 39, 8, 1.3725, 0, 60106624), new Num("tp3", 0x395, 55, 8, 1.3725, 0, 60110720),
            new Num("tt0", 0x395, 15, 8, 1, -50, 60100480), new Num("tt1", 0x395, 31, 8, 1, -50, 60104576), new Num("tt2", 0x395, 47, 8, 1, -50, 60108672), new Num("tt3", 0x395, 63, 8, 1, -50, 60112768),
            new Num("baro", 0x371, 15, 8, 0.59, 0), new Num("outTemp", 0x385, 23, 8, 0.5, -40), new Num("cabin", 0x29d, 15, 8, 0.5, -40), new Num("soc", 0x285, 31, 8, 1, 0), new Num("volt", 0xbe, 15, 12, 0.25, 0), new Num("amp", 0xf1, 15, 14, 0.2, -1000),
            new Num("accel", 0x245, 15, 16, 0.00098, -21.592), new Num("accelY", 0x245, 31, 16, 0.00098, -21.592), new Num("steer", 0xa1, 15, 15, 0.1, 0), new Num("dFL", 0x319, 22, 1, 1, 0),
            new Num("w0", 0x231, 12, 13, 0.05625, 0), new Num("w1", 0x231, 28, 13, 0.05625, 0), new Num("w2", 0x246, 12, 13, 0.05625, 0), new Num("w3", 0x246, 28, 13, 0.05625, 0)};
    /** 信号服务限了次数的 */
    private static final Set<String> LIMITED = Set.of("rpm", "pedal", "steer", "w0", "w1", "w2", "w3", "accel", "amp", "volt");
    /** 车没说的，写平常的样子。两边都没有的写成“没有” */
    private static final Map<String, Double> USUAL = Map.of("coolant", 82.5, "gearOil", 31.0, "baro", 101.48, "cabin", 21.0, "accel", 0.11, "accelY", 0.05);
    /** 一直在变、不知道是什么的报文 */
    private static final Set<Integer> NOISE = Set.of(0x109, 0x14f, 0x2d3, 0x3e1);
    /** 里面是车架号，分几条轮着发 */
    private static final int VIN = 0x3f1;
    private static final Set<Integer> IDS = new LinkedHashSet<>();
    static { for (Num n : NUMS) IDS.add(n.id); IDS.addAll(NOISE); IDS.add(VIN); }

    private final ServerSocket[] at = new ServerSocket[3];
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;
    /** 车现在的状况，名字见上面，没说是 NaN。off 是 1 就是断了电，什么都不发 */
    volatile ToDoubleFunction<String> car = k -> 0;

    /** 收到过的、不该有的消息。必须一直是空的 */
    final List<String> strange = new CopyOnWriteArrayList<>();
    /** 收到过的订阅：哪个服务（0 名字，1 原始报文，2 信号）、编号、名字 */
    final List<String> asked = new CopyOnWriteArrayList<>();
    /** 同一时刻最多有几个连接 */
    volatile int most;
    /** 一共来过几个连接，问地址的不算 */
    final AtomicInteger came = new AtomicInteger();

    // ---- 毛病
    /** 名字服务不回答 */
    volatile boolean mute;
    /** 两个服务各怎么样：""正常，none 不发，other 换一种格式，junk 发坏掉的消息，refuse 说不行，cut 发一会儿就断开，shut 连不上 */
    volatile String frames = "", signals = "";
    /** 信号服务限了次数的那几个，最快多少毫秒给一次 */
    volatile int every = 1000;
    /** 转速放错地方：发动机停着也有一个大数 */
    volatile boolean wrong;
    /** 原始报文里的车速放错地方：一直是 0 */
    volatile boolean lost;
    /** 脚和发动机一点不抖：数不变，报文照样来 */
    volatile boolean still;
    /** 变速箱油温在相邻的两格之间来回跳 */
    volatile boolean flicker;
    /** 下一条转速报文写成这么多，只有一条 */
    volatile double jump;
    /** 数旁边的标志，键：rpm pedal。平时是 1，有效 */
    final Map<String, Integer> flags = new ConcurrentHashMap<>();
    /** 写成“没有”的数；再也不发的数 */
    final Set<String> none = ConcurrentHashMap.newKeySet(), gone = ConcurrentHashMap.newKeySet();

    public FakeBus() throws IOException { this(0); }

    /** port 是名字服务的端口，0 就随便找 */
    public FakeBus(int port) throws IOException {
        int[] step = {0, 11, 5};
        IOException last = null;
        // 和车上一样：信号服务在名字服务后面第 5 个端口，原始报文在第 11 个
        for (int i = 0; i < 50 && at[2] == null; i++) {
            int base = port > 0 ? port : ThreadLocalRandom.current().nextInt(20000, 40000);
            try {
                for (int k = 0; k < 3; k++) { at[k] = new ServerSocket(); at[k].bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), base + step[k]), 16); }
            } catch (IOException e) {
                last = e;
                for (int k = 0; k < 3; k++) { if (at[k] != null) at[k].close(); at[k] = null; }
            }
        }
        if (at[2] == null) throw last;
        for (int k = 0; k < 3; k++) { int n = k; go(() -> accept(n)); }
    }

    public String address() { return "127.0.0.1:" + at[0].getLocalPort(); }
    /** 现在有几个连接 */
    int links() { return open.size(); }

    private static void go(Runnable r) { Thread t = new Thread(r, "fake-bus"); t.setDaemon(true); t.start(); }

    private String fault(int k) { return k == 1 ? frames : k == 2 ? signals : ""; }

    private void accept(int k) {
        while (!closed) try {
            Socket s = at[k].accept();
            if (fault(k).equals("shut")) { s.close(); continue; }
            s.setTcpNoDelay(true);
            open.add(s);
            if (k > 0) came.incrementAndGet();
            go(() -> { try { serve(s, k); } catch (IOException e) { /* 走了 */ } finally { drop(s); } });
            // 刚断开的那一个，过一小会儿这边才知道
            go(() -> { nap(60); most = Math.max(most, open.size()); });
        } catch (IOException e) { if (!closed) e.printStackTrace(); }
    }

    private static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    private void drop(Socket s) { open.remove(s); try { s.close(); } catch (IOException e) { /* 已经断了 */ } }

    /** 全部断开，和服务重启一样 */
    void dropAll() { for (Socket s : open) drop(s); }

    @Override public void close() {
        closed = true;
        for (ServerSocket s : at) try { s.close(); } catch (IOException e) { /* 没关系 */ }
        dropAll();
    }

    // ------------------------------------------------------------ 收

    private void serve(Socket s, int k) throws IOException {
        DataInputStream in = new DataInputStream(s.getInputStream());
        /* 订了的编号；这个连接上最后发出去的 */
        Set<Integer> want = ConcurrentHashMap.newKeySet();
        Map<Integer, Long> told = new ConcurrentHashMap<>();
        boolean known = k != 2, sending = false;
        while (true) {
            byte[] p = new byte[8];
            in.readFully(p);
            ByteBuffer h = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
            int all = h.getInt(), head = h.getInt();
            if (all < 30 || all > 1 << 20 || head < 22) { strange.add("长度 " + all + " " + head); return; }
            byte[] b = new byte[all - 8];
            in.readFully(b);
            ByteBuffer m = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            int type = b[0], sn = m.getInt(1), what = m.getInt(5);
            m.position(head);
            if (k == 2 && type == 5 && what == 2 && !known) {
                known = text(m).length() > 1;
                out(s, 6, sn, 2, new byte[]{0}, 0, new byte[0]);
                if (m.hasRemaining()) strange.add("名字后面多出 " + m.remaining() + " 字节");
                continue;
            }
            if (type != 3 || what != 0 || m.getInt(17) != b.length - head) { strange.add("类型 " + type + " 编号 " + what); return; }
            if (!known) { strange.add("没报名字就订"); return; }
            int n = m.getShort();
            if (k == 2 && n != 1) strange.add("一条里订了 " + n + " 个");
            for (; n > 0; n--) {
                int code = m.getInt();
                String name = m.get() == 1 ? text(m) : "";
                asked.add(k + " " + code + " " + name);
                if (k == 0) { if (!mute && code == 7 && (name.equals(FRAMES) || name.equals(SIGNALS))) send(s, 7, where(name, at[name.equals(FRAMES) ? 1 : 2].getLocalPort()), name); continue; }
                if (fault(k).equals("refuse")) { ByteArrayOutputStream o = new ByteArrayOutputStream(); o.writeBytes(new byte[]{-2, -1, -1, -1, 1}); text(o, "no"); out(s, 7, sn, code, o.toByteArray(), 0, new byte[0]); continue; }
                told.remove(code);
                want.add(code);
            }
            if (m.hasRemaining()) strange.add("多出 " + m.remaining() + " 字节");
            if (k > 0 && !sending) { sending = true; go(() -> { try { if (k == 1) frames(s, want); else signals(s, want, told); } catch (IOException e) { /* 走了 */ } finally { drop(s); } }); }
        }
    }

    private String text(ByteBuffer m) {
        byte[] t = new byte[m.getShort()];
        m.get(t);
        if (t.length == 0 || t[t.length - 1] != 0) strange.add("字没有结尾");
        return new String(t, 0, Math.max(0, t.length - 1), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------ 发

    private static void text(ByteArrayOutputStream o, String s) { byte[] b = s.getBytes(StandardCharsets.UTF_8); o.write(b.length + 1); o.write(b.length + 1 >> 8); o.writeBytes(b); o.write(0); }

    private static byte[] where(String name, int port) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        text(o, name);
        text(o, "qnx");
        o.write(0);
        o.write(2);
        o.write(0);
        text(o, "ipc:///tmp/fdb-ipc" + port);
        text(o, "tcp://193.18.1.200:" + port);
        o.writeBytes(new byte[]{1, 0, 0, 1});
        return o.toByteArray();
    }

    /** 类型 4 的事件。头里带发出的时刻，有名字的还带名字，所以头不止 22 个字节 */
    private static void send(Socket s, int code, byte[] data, String name) throws IOException {
        ByteArrayOutputStream x = new ByteArrayOutputStream();
        if (name != null) text(x, name);
        x.writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(System.nanoTime()).array());
        out(s, 4, 1, code, data, name == null ? 4 : 6, x.toByteArray());
    }

    private static void out(Socket s, int type, int sn, int code, byte[] data, int options, byte[] more) throws IOException {
        int head = 22 + more.length;
        ByteBuffer b = ByteBuffer.allocate(8 + head + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(8 + head + data.length).putInt(head).put((byte) type).putInt(sn).putInt(code).putInt(0).putInt(0).putInt(data.length).put((byte) options).put(more).put(data);
        synchronized (s) { s.getOutputStream().write(b.array()); }
    }

    /** at 是最高位，数的位往低处走，走完一个字节到下一个字节的最高位 */
    static void put(byte[] d, int at, int len, long v) {
        for (int i = len - 1, b = at; i >= 0; i--) { if ((v >> i & 1) != 0) d[b / 8] |= (byte) (1 << b % 8); b = b % 8 == 0 ? b + 15 : b - 1; }
    }

    private static long beat() { return System.nanoTime() / 30_000_000; }

    private double rpm() { double v = car.applyAsDouble("rpm"); return v == v ? v : 0; }

    /** 发动机：0 停着，1 正在起，2 转着，8 正在停 */
    private double eng() { double v = car.applyAsDouble("eng"); return rpm() > 300 ? 2 : v; }

    private double now(String k) {
        if (k.equals("eng")) return eng();
        double v = car.applyAsDouble(k), by = still ? 0 : beat() % 3 - 1;
        if (v != v) v = USUAL.getOrDefault(k, v);
        switch (k) {
            // 转着的发动机、踩着的脚一直在轻轻地抖；停着的车，加速度也在抖
            case "rpm": return v > 0 ? v + by : v;
            case "pedal": case "throttle": return v > 0 ? Math.max(0, v + by * 0.4) : v;
            case "torque": return v + by * 0.25;
            case "accel": return v + (beat() % 3 - 1) * 0.004;
            case "gearOil": return flicker ? v + beat() % 2 : v;
            case "steer": return Math.abs(v);
            default: return v;
        }
    }

    /** 这个数现在写成什么。没有的写全 1 */
    private long raw(Num n) {
        double v = none.contains(n.key) ? Double.NaN : now(n.key);
        if (n.key.equals("rpm") && wrong) return 43690 + beat() % 3;
        if (v != v) return n.len == 1 ? 0 : (1L << n.len) - 1;
        if (n.key.equals("eng")) return v == 0 ? 1 : v == 1 ? 2 : v == 2 ? 3 : 6;
        return Math.max(0, Math.round((v - n.base) / n.scale));
    }

    private byte[] data(int id) {
        if (id == VIN) return (beat() / 20 % 2 == 0 ? "LGWFF7A5" : "3SIM1234").getBytes(StandardCharsets.US_ASCII);
        byte[] d = new byte[id == 0x60 || id == 0x137 || id == 0x236 ? 64 : 8];
        if (NOISE.contains(id)) new Random(id * 1000L + beat()).nextBytes(d);
        for (Num n : NUMS) if (n.id == id) put(d, n.bit, n.len, lost && n.key.equals("speed") ? 0 : raw(n));
        // 同一个报文里别的东西一直在变，所以数不变也接着来
        if (id == 0x111 || id == 0x271 || id == 0x8e) put(d, 7, 8, beat() & 255);
        if (id == 0x111) put(d, 63, 2, flags.getOrDefault("rpm", 1));
        if (id == 0x60) { put(d, 79, 8, d[12] & 255); put(d, 127, 1, flags.getOrDefault("pedal", 1)); put(d, 85, 1, 1); }
        if (id == 0xa1) put(d, 16, 1, car.applyAsDouble("steer") > 0 ? 1 : 0);
        return d;
    }

    private static byte[] record(int channel, int id, byte[] d) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[]{0x0a, (byte) (d.length + 7), (byte) channel, 0, (byte) d.length, 0, 0, (byte) (id >> 8), (byte) id});
        o.writeBytes(d);
        return o.toByteArray();
    }

    private boolean off() { return car.applyAsDouble("off") == 1; }

    private void frames(Socket s, Set<Integer> want) throws IOException {
        Map<Integer, byte[]> was = new HashMap<>();
        for (int id : IDS) was.put(id, data(id));
        boolean ran = false;
        long from = System.nanoTime();
        for (int i = 0; ; i++) {
            nap(25);
            if (!want.contains(0x0100) || frames.equals("none") || off()) { if (s.isClosed()) return; continue; }
            if (frames.equals("junk")) { synchronized (s) { s.getOutputStream().write(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9}); } return; }
            if (frames.equals("cut") && System.nanoTime() - from > 1_200_000_000L) return;
            boolean runs = eng() > 0 || wrong;
            Set<Integer> mute = new java.util.HashSet<>();
            for (Num n : NUMS) if (gone.contains(n.key)) mute.add(n.id);
            // 停下来的时候转速最后说一次 0，以后就没有了
            if (!runs && !ran) { mute.add(0x111); mute.add(0x271); }
            ran = runs;
            List<byte[]> l = new ArrayList<>();
            for (int id : IDS) {
                if (mute.contains(id)) continue;
                byte[] d = data(id);
                if (id == 0x111 && jump > 0) { d = new byte[8]; put(d, 47, 16, Math.round(jump / 0.125)); put(d, 63, 2, 1); jump = 0; }
                if (!Arrays.equals(d, was.put(id, d))) l.add(record(0, id, d));
            }
            // 一条消息里常有好几份。前面可能是不带数据的短记录、别的通道来的、长得不像的
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            for (int k = 0; k < l.size(); k++) {
                if (k % 3 == 0) {
                    o.writeBytes(new byte[]{0x0a, 6, 0, 0, 0, 1, 9, 1});
                    o.writeBytes(record(1, 0x111, new byte[]{0, 0, 0, 0, 0, (byte) 200, 0, 0x40}));
                    o.writeBytes(new byte[]{0x0a, 9, 0, 0, 7, 0, 0, 1, 0x11, 0, 0});
                }
                // 换了格式：编号写在前面，小的在前
                if (frames.equals("other")) { byte[] x = l.get(k); o.reset(); o.write(x[8]); o.write(x[7]); o.write(x, 9, x.length - 9); } else o.writeBytes(l.get(k));
                if (k % 3 == 2 || k == l.size() - 1 || frames.equals("other")) { send(s, 0x0100, o.toByteArray(), null); o.reset(); }
            }
        }
    }

    private void signals(Socket s, Set<Integer> want, Map<Integer, Long> told) throws IOException {
        Map<Integer, Long> when = new HashMap<>();
        long from = System.nanoTime();
        while (true) {
            nap(15);
            if (signals.equals("none") || off()) { if (s.isClosed()) return; continue; }
            if (signals.equals("junk")) { synchronized (s) { s.getOutputStream().write(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9}); } return; }
            if (signals.equals("cut") && System.nanoTime() - from > 1_200_000_000L) return;
            for (Num n : NUMS) {
                // 清单里没有的编号，订了也没有声音
                if (!want.contains(n.sid) || gone.contains(n.key) || !none.contains(n.key) && Double.isNaN(now(n.key))) continue;
                long v = raw(n), t = System.nanoTime() / 1_000_000;
                Long was = told.get(n.sid);
                if (was != null && (was == v || LIMITED.contains(n.key) && t - when.get(n.sid) < every)) continue;
                told.put(n.sid, v);
                when.put(n.sid, t);
                send(s, n.sid, body(n, v), null);
            }
        }
    }

    /** 两种写法车上都有：光是数，或者里面再写一遍编号 */
    private byte[] body(Num n, long v) {
        ByteArrayOutputStream x = new ByteArrayOutputStream(), o = new ByteArrayOutputStream();
        for (int i = (n.len + 7) / 8 - 1; i >= 0; i--) x.write((int) (v >> 8 * i));
        if (signals.equals("other")) { o.write(0x12); o.write(x.size()); o.writeBytes(x.toByteArray()); return o.toByteArray(); }
        if (n.id % 2 == 0) {
            ByteArrayOutputStream y = new ByteArrayOutputStream();
            y.write(0x08);
            int c = n.sid;
            for (; c > 127; c >>>= 7) y.write(c & 127 | 128);
            y.write(c);
            y.write(0x12);
            y.write(x.size());
            y.writeBytes(x.toByteArray());
            x = y;
        }
        o.write(0x0a);
        o.write(x.size());
        o.writeBytes(x.toByteArray());
        return o.toByteArray();
    }
}
