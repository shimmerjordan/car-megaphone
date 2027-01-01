package com.cockpitlab.sim;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 假的车机 ADB：陌生的钥匙要等人点“允许”，认得的直接放行。命令不会真的执行，只回一段占位的字。
 * 公钥和签名照官方格式另写了一遍来验，不用应用里的那份代码，免得两边错得一样。
 */
public final class FakeAdbd implements Closeable {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f, WRTE = 0x45545257, OKAY = 0x59414b4f, CLSE = 0x45534c43;

    private final ServerSocket server;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final Set<String> trusted = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;
    /** 有人在屏幕上点了允许。用掉一次就清掉 */
    volatile boolean tap;
    /** 弹过几次窗 */
    volatile int asked;
    /** 弹窗时叫它，桌面仿真器用来真的弹一个 */
    volatile Runnable onAsk = () -> { };
    /** 收到过的全部命令 */
    final List<String> ran = new CopyOnWriteArrayList<>();
    final Map<String, byte[]> says = new ConcurrentHashMap<>();
    /** 这条命令永远没有下文 */
    volatile String hangOn;

    public FakeAdbd(int port) throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 8);
        say("getprop", "[ro.product.model]: [SIM_ONLY]\n[ro.serialno]: [ABCDEF12]\n[ro.build.display.id]: [SIM_ONLY]\n");
        say("settings list secure", "android_id=0123456789abcdef\nsim_only=1\n");
        // 图片里有换行和零字节，一个都不能变
        says.put("screencap -p -d 0", new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, '\n', (byte) 0xff, '\r'});
        says.put("screencap -p -d 1", new byte[0]);
        Thread t = new Thread(this::accept, "fake-adbd");
        t.setDaemon(true);
        t.start();
    }

    void say(String cmd, String text) { says.put(cmd, text.getBytes(StandardCharsets.UTF_8)); }

    public int port() { return server.getLocalPort(); }

    @Override public void close() {
        closed = true;
        try { server.close(); } catch (IOException e) { /* 退出时关不掉也没关系 */ }
        for (Socket s : open) try { s.close(); } catch (IOException e) { /* 已经断了 */ }
    }

    private void accept() {
        while (!closed) {
            try {
                Socket s = server.accept();
                Thread t = new Thread(() -> { try (s) { open.add(s); new Session(s).run(); } catch (IOException | InterruptedException e) { /* 对面断开 */ } finally { open.remove(s); } }, "fake-adbd-user");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) { if (closed) return; }
        }
    }

    // ------------------------------------------------------------ 验签

    private static BigInteger little(byte[] b, int at, int n) {
        byte[] r = new byte[n];
        for (int i = 0; i < n; i++) r[i] = b[at + n - 1 - i];
        return new BigInteger(1, r);
    }

    /** 公钥：字数 64、n0inv、模数、rr、指数。签名：PKCS#1 v1.5，令牌本身当作 SHA-1 摘要 */
    static boolean signed(String key, byte[] token, byte[] sig) {
        byte[] b = Base64.getDecoder().decode(key);
        if (b.length != 524 || sig.length != 256 || ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt() != 64) return false;
        byte[] want = new byte[256], oid = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
        Arrays.fill(want, (byte) 0xff);
        want[0] = 0;
        want[1] = 1;
        int at = 256 - token.length - oid.length;
        want[at - 1] = 0;
        System.arraycopy(oid, 0, want, at, oid.length);
        System.arraycopy(token, 0, want, at + oid.length, token.length);
        return new BigInteger(1, sig).modPow(little(b, 520, 4), little(b, 8, 256)).equals(new BigInteger(1, want));
    }

    // ------------------------------------------------------------ 一个连接

    private final class Session {
        private static final int CHUNK = 4096;
        final DataInputStream in;
        final OutputStream out;
        byte[] data;
        /** 每条命令还没发完的部分 */
        final Map<Integer, ByteBuffer> left = new HashMap<>();
        final Map<Integer, Integer> peer = new HashMap<>();

        Session(Socket s) throws IOException { in = new DataInputStream(s.getInputStream()); out = s.getOutputStream(); }

        void send(int cmd, int a0, int a1, byte[] d) throws IOException {
            // 新版协议不算校验和，真的 adbd 也是填 0
            out.write(ByteBuffer.allocate(24 + d.length).order(ByteOrder.LITTLE_ENDIAN).putInt(cmd).putInt(a0).putInt(a1).putInt(d.length).putInt(0).putInt(~cmd).put(d).array());
            out.flush();
        }

        int[] recv() throws IOException {
            byte[] h = new byte[24];
            in.readFully(h);
            ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
            int[] m = {b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt()};
            if (m[5] != ~m[0]) throw new IOException("魔数不对");
            in.readFully(data = new byte[m[3]]);
            return m;
        }

        String text() { return new String(data, StandardCharsets.UTF_8).replace("\0", ""); }

        void run() throws IOException, InterruptedException {
            if (recv()[0] != CNXN) return;
            if (!login()) return;
            send(CNXN, 0x01000001, 256 * 1024, "device::ro.product.name=sim;ro.product.model=SIM_ONLY;features=cmd,shell_v2".getBytes(StandardCharsets.UTF_8));
            for (int id = 100; ; ) {
                int[] m = recv();
                if (m[0] == OPEN) {
                    String c = text();
                    if (!c.startsWith("exec:")) { send(CLSE, 0, m[1], new byte[0]); continue; }
                    c = c.substring(5);
                    ran.add(c);
                    int me = ++id;
                    peer.put(me, m[1]);
                    send(OKAY, me, m[1], new byte[0]);
                    if (c.equals(hangOn)) continue;
                    left.put(me, ByteBuffer.wrap(says.getOrDefault(c, ("SIM_ONLY " + c + "\n").getBytes(StandardCharsets.UTF_8))));
                    more(me);
                } else if (m[0] == OKAY) more(m[2]);
                else if (m[0] == CLSE) { left.remove(m[2]); peer.remove(m[2]); }
            }
        }

        /** 对面确认收到一块才发下一块 */
        void more(int me) throws IOException {
            ByteBuffer b = left.get(me);
            if (b == null) return;
            if (!b.hasRemaining()) { left.remove(me); send(CLSE, me, peer.remove(me), new byte[0]); return; }
            byte[] d = new byte[Math.min(CHUNK, b.remaining())];
            b.get(d);
            send(WRTE, me, peer.get(me), d);
        }

        boolean login() throws IOException, InterruptedException {
            byte[] token = new byte[20];
            while (true) {
                new SecureRandom().nextBytes(token);
                send(AUTH, 1, 0, token);
                int[] m = recv();
                if (m[0] != AUTH) return false;
                if (m[1] == 2) {
                    for (String k : trusted) if (signed(k, token, data)) return true;
                    continue;
                }
                String key = text().split(" ")[0];
                asked++;
                onAsk.run();
                while (!tap) { if (closed) return false; Thread.sleep(20); }
                tap = false;
                trusted.add(key);
                return true;
            }
        }
    }
}
