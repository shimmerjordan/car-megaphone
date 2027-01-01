package com.cockpitlab.core.cap;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * 应用从车机内部连它自己的 ADB 服务，用来读普通应用读不到的东西（显示合成、窗口、别的应用的日志）。
 * 用户在车机上打开了“USB 调试”才有；没打开就跳过，不影响别的。
 * 和 QNX 一样，能发的命令都在 refuse() 里，全是只读的。
 */
public final class Adb implements Closeable {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f, WRTE = 0x45545257, OKAY = 0x59414b4f, CLSE = 0x45534c43;
    private static final int VERSION = 0x01000001, MAX = 256 * 1024;

    // ------------------------------------------------------------ 只读名单

    private static final String PATH = "/[A-Za-z0-9._/+@=,:-]*";
    // 没有 service list：它会挨个向系统服务问接口名，车厂有的服务认出不在白名单里的来客会让整机重启
    // dumpsys 带参数时有些会改状态（比如 battery set），所以参数也逐个列死
    private static final Pattern OK = Pattern.compile("getprop|cmd overlay list|wm (?:size|density)|ip (?:addr|route|rule)|ps -A|top -b -n 1|getevent -lp"
            + "|pm list (?:packages -f|features|libraries)|settings list (?:system|global|secure)"
            + "|dumpsys (?:-l|display|window(?: (?:displays|policy|windows|tokens))?|SurfaceFlinger|activity (?:activities|services|displays|broadcasts|processes)|package"
            + "|car_service|audio|media\\.audio_policy|media\\.audio_flinger|media_session|input|input_method|sensorservice|power|overlay|uimode|gfxinfo|meminfo|cpuinfo|statusbar|wallpaper)"
            + "|logcat -d -v threadtime -t \\d{1,5}|logcat -v threadtime -T 1|screencap -p(?: -d \\d{1,2})?|ls -l[RZ]* " + PATH + "|cat " + PATH);
    private static final Pattern CAT = Pattern.compile("/(?:vendor|system|product|odm|oem)/etc/.+|/proc/(?:version|cpuinfo|meminfo|mounts|partitions|interrupts|net/(?:route|arp|dev|tcp6?|udp6?|unix)|asound/.+)"
            + "|/sys/class/(?:drm|graphics|backlight|display)/.+");

    public static String refuse(String cmd) {
        if (!OK.matcher(cmd).matches()) return "不在只读名单里";
        int k = cmd.indexOf(" /");
        if (k < 0) return null;
        String p = cmd.substring(k + 1);
        if (p.length() > 200 || p.contains("//") || (p + "/").contains("/../") || (p + "/").contains("/./")) return "路径不对";
        if (cmd.startsWith("cat ") && !CAT.matcher(p).matches()) return "这个文件不在只读名单里";
        if (cmd.startsWith("ls ") && cmd.substring(0, k).indexOf('R') >= 0 && (p.equals("/") || p.startsWith("/proc") || p.startsWith("/sys") || p.startsWith("/data"))) return "范围太大";
        return null;
    }

    // ------------------------------------------------------------ 连接和授权

    private final Socket s;
    private final InputStream in;
    private final OutputStream out;
    private final byte[] head = new byte[24];
    private int got, id;
    /** 正在收的内容，和最近一条收全的内容 */
    private byte[] body, data;
    private int filled;

    private Adb(Socket s) throws IOException {
        this.s = s;
        in = new BufferedInputStream(s.getInputStream(), 65536);
        out = s.getOutputStream();
    }

    /** 端口开着没有。只连一下就断，不发任何内容，不会弹窗 */
    public static boolean listening(String host, int port) {
        Socket s = new Socket();
        try { s.connect(new InetSocketAddress(host, port), 800); return true; }
        catch (IOException e) { return false; }
        finally { try { s.close(); } catch (IOException e) { /* 只是探一下 */ } }
    }

    /**
     * 连上并等人在屏幕上点“允许”。每条新连接都可能要人再点一次，所以整个过程只连一次，等得起就一直等，绝不反复重连反复弹窗。
     * asked 在真的弹窗之后调用一次。
     */
    public static Adb open(String host, int port, KeyPair key, long wait, Qnx.Keep keep, Runnable asked) throws IOException {
        Socket s = new Socket();
        try {
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(host, port), 3000);
        } catch (ConnectException e) { closeQuiet(s); throw new IOException("车机没有开 USB 调试"); }
        catch (IOException e) { closeQuiet(s); throw e; }
        Adb a = new Adb(s);
        try { a.hello(key, wait, keep, asked); return a; }
        catch (IOException e) { closeQuiet(s); throw e; }
        catch (GeneralSecurityException e) { closeQuiet(s); throw new IOException("签名失败：" + e.getMessage()); }
    }

    private static void closeQuiet(Socket s) { try { s.close(); } catch (IOException e) { /* 本来就要关 */ } }

    private void hello(KeyPair key, long wait, Qnx.Keep keep, Runnable asked) throws IOException, GeneralSecurityException {
        send(CNXN, VERSION, MAX, bytes("host::\0"));
        long to = System.nanoTime() + wait * 1000000;
        boolean signed = false, told = false;
        while (true) {
            int[] m = recv(500);
            if (m == null) {
                if (!keep.on()) throw new IOException("已停止");
                if (System.nanoTime() > to) throw new IOException(told ? "没等到在屏幕上点“允许 USB 调试”" : "ADB 没有回应");
                continue;
            }
            if (m[0] == CNXN) return;
            if (m[0] != AUTH || m[1] != 1) continue;
            if (!signed) {
                signed = true;
                send(AUTH, 2, 0, sign(key, data));
            } else if (!told) {
                told = true;
                send(AUTH, 3, 0, bytes(publicKey((RSAPublicKey) key.getPublic()) + " cockpit@car\0"));
                asked.run();
            }
        }
    }

    /** SHA-1 的 DigestInfo 头。ADB 把 20 字节令牌当成已经算好的摘要来签 */
    private static final byte[] SHA1 = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};

    private static byte[] sign(KeyPair k, byte[] token) throws GeneralSecurityException {
        Signature g = Signature.getInstance("NONEwithRSA");
        g.initSign(k.getPrivate());
        g.update(SHA1);
        g.update(token);
        return g.sign();
    }

    /** ADB 自己的公钥格式：字数、-1/n mod 2^32、模数、2^4096 mod n、指数，都是小端，整个再 base64 */
    static String publicKey(RSAPublicKey k) {
        BigInteger n = k.getModulus(), r32 = BigInteger.ONE.shiftLeft(32);
        int len = 256;
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + len + len + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(len / 4);
        b.putInt(r32.subtract(n.mod(r32).modInverse(r32)).intValue());
        b.put(little(n, len));
        b.put(little(BigInteger.ONE.shiftLeft(len * 8 * 2).mod(n), len));
        b.putInt(k.getPublicExponent().intValue());
        return Base64.getEncoder().encodeToString(b.array());
    }

    private static byte[] little(BigInteger v, int len) {
        byte[] a = v.toByteArray(), r = new byte[len];
        for (int i = 0; i < len && i < a.length; i++) r[i] = a[a.length - 1 - i];
        return r;
    }

    // ------------------------------------------------------------ 收发

    private static byte[] bytes(String t) { return t.getBytes(Qnx.UTF); }

    private void send(int cmd, int a0, int a1, byte[] data) throws IOException {
        int sum = 0;
        for (byte x : data) sum += x & 0xff;
        ByteBuffer b = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(cmd).putInt(a0).putInt(a1).putInt(data.length).putInt(sum).putInt(~cmd).put(data);
        out.write(b.array());
        out.flush();
    }

    /** 收一条消息，内容放进 data。ms 内没收全返回 null，收到一半的留着下次接着收 */
    private int[] recv(int ms) throws IOException {
        s.setSoTimeout(Math.max(1, ms));
        try {
            while (got < 24) got += need(in.read(head, got, 24 - got));
            ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            int[] m = {h.getInt(), h.getInt(), h.getInt(), h.getInt(), h.getInt(), h.getInt()};
            if (m[5] != ~m[0] || m[3] < 0 || m[3] > MAX + 1024) throw new IOException("ADB 协议对不上");
            if (body == null) { body = new byte[m[3]]; filled = 0; }
            while (filled < body.length) filled += need(in.read(body, filled, body.length - filled));
            got = 0;
            data = body;
            body = null;
            return m;
        } catch (SocketTimeoutException e) { return null; }
    }

    private static int need(int n) throws IOException {
        if (n < 0) throw new IOException("ADB 断开了连接");
        return n;
    }

    /** 返回 false 表示够了 */
    public interface Bytes { boolean more(byte[] b, int n) throws IOException; }

    /** 跑一条只读命令，把输出原样交给 sink。返回没读全的原因，读全了是 null */
    public synchronized String run(String cmd, long ms, long max, Bytes sink, Qnx.Keep keep) throws IOException {
        String why = refuse(cmd);
        if (why != null) throw new Qnx.Refused("“" + cmd + "”" + why);
        int me = ++id, peer = 0;
        send(OPEN, me, 0, bytes("exec:" + cmd + "\0"));
        long to = System.nanoTime() + ms * 1000000, n = 0;
        String cut = null;
        while (true) {
            int[] m = recv(250);
            if (m != null) {
                // 上一条被叫停的命令可能还有尾巴，只认自己的编号
                if (m[2] != me) { if (m[0] == WRTE) send(CLSE, m[2], m[1], new byte[0]); }
                else if (m[0] == OKAY) peer = m[1];
                else if (m[0] == CLSE) {
                    if (peer != 0) send(CLSE, me, m[1], new byte[0]);
                    else if (n == 0 && cut == null) throw new IOException("ADB 不肯执行");
                    return cut;
                } else if (m[0] == WRTE) {
                    n += data.length;
                    if (cut == null && !sink.more(data, data.length)) cut = "够了";
                    if (cut == null && n > max) cut = "太长，只留前面 " + (max >> 10) + " KB";
                    if (cut != null) { send(CLSE, me, m[1], new byte[0]); return cut; }
                    send(OKAY, me, m[1], new byte[0]);
                }
            }
            if (cut == null && (System.nanoTime() > to || !keep.on())) {
                cut = keep.on() ? "超过 " + ms / 1000 + " 秒，没读完" : "已停止";
                if (peer != 0) send(CLSE, me, peer, new byte[0]);
                return cut;
            }
        }
    }

    @Override public void close() { closeQuiet(s); }
}
