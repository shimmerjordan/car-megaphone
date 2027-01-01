package com.cockpitlab.core.cam;

import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.net.BindException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 环视的一路：自己一个线程收包，拼成一张张以后分给正在看的，不解码。
 *
 * 从最近一张完整的画面起，到现在的都留在手上（半秒，一百多 KB）：后来的人不用等，马上从完整的一张看起。
 */
final class AroundFeed implements Rtp.Out {
    interface News { void heard(AroundFeed f); }

    /** 收包的缓冲。画面一来就是一串，手机解码、写日志抢走处理器的那一会儿不能丢 */
    private static final int ROOM = 4 << 20;
    /** 手上这一组最多留这么多张。正常 15 张就有一张完整的 */
    private static final int MOST = 120;
    /** 断了这么久（微秒），手上的就是旧画面，不能再给人看 */
    private static final long OLD = 1000000;

    final int i;
    private final News news;
    private final List<CamWire.Frame> group = new ArrayList<CamWire.Frame>();
    private CamWire.Frame head;
    private boolean whole, mute;
    private volatile Eyes.Sink[] to = {};
    private volatile DatagramSocket s;
    private volatile Thread ear;
    private volatile Rtp rtp;
    /** 这一次收在哪个端口；一共来了几个包，不认得的也算；第一个不认得的什么样 */
    private volatile int port;
    private volatile long came;
    private volatile String odd;
    private long last;
    /** 一共收了多少张、多少字节；上一秒的速度 */
    private long frames, bytes, wasFrames, wasBytes, wasAt;
    private volatile int fps, kbps;
    /** 从什么时候起在等第一张，0 是没在等；等了多久，-1 是还没有过 */
    private long asked;
    private volatile int first = -1;

    AroundFeed(int i, News news) { this.i = i; this.news = news; }

    // ------------------------------------------------------------ 收

    /**
     * 开始收，port 被占着就往后挪。返回用的是哪个端口。
     * 和同款车上跑通过的一样，本机哪个地址上来的都收；home 是仪表系统的地址，不是那一段来的（热点、无线网）只数一数，不当画面。
     */
    int listen(final InetAddress home, int port) throws IOException {
        shut();
        // 上次收包的那个线程走完，端口才真的空出来
        if (ear != null) try { ear.join(500); } catch (InterruptedException e) { throw new IOException("已停止"); }
        for (int k = 0; ; k += 10) {
            final DatagramSocket x = new DatagramSocket(null);
            try {
                x.setReceiveBufferSize(ROOM);
                x.setSoTimeout(1000);
                x.bind(new InetSocketAddress(port + k));
            } catch (IOException e) {
                x.close();
                if (e instanceof BindException && k < 50) continue;
                throw new IOException("收画面的端口开不了：" + e.getMessage());
            }
            final Rtp r = new Rtp(this);
            synchronized (this) { rtp = r; s = x; this.port = port + k; came = 0; odd = null; }
            Thread t = ear = new Thread(new Runnable() { @Override public void run() { hear(x, r, home.getAddress()); } }, "around-" + (i + 1));
            t.setDaemon(true);
            t.setPriority(8);
            t.start();
            return port + k;
        }
    }

    /** 从收画面的端口往外发一个字节，见 Around.tap */
    void knock(InetAddress to, int port) throws IOException {
        DatagramSocket x = s;
        if (x != null) x.send(new DatagramPacket(new byte[1], 1, to, port));
    }

    private void hear(DatagramSocket x, Rtp r, byte[] home) {
        DatagramPacket p = new DatagramPacket(new byte[1 << 16], 1 << 16);
        boolean from = false;
        while (!x.isClosed()) {
            p.setLength(1 << 16);
            try { x.receive(p); }
            catch (SocketTimeoutException e) {
                // 静了一阵，下次可能换了一个程序来发
                if (from) { x.disconnect(); from = false; }
                continue;
            } catch (IOException e) {
                if (x.isClosed()) return;
                try { Thread.sleep(50); } catch (InterruptedException y) { return; }
                continue;
            }
            byte[] b = p.getData(), who = p.getAddress().getAddress();
            int n = p.getLength();
            came++;
            boolean near = who.length == home.length && who[0] == home[0] && who[1] == home[1];
            if (odd == null && !(near && Rtp.like(b, n))) odd = p.getAddress().getHostAddress() + ":" + p.getPort() + " 发来 " + n + " 字节，开头 " + hex(b, Math.min(16, n));
            // 认准第一个发来画面的，别处来的系统就替我们挡掉了，收一个包也不用再新开内存。认的时候排着队的包会被扔掉，所以挑一张刚收完、下一张还没来的空当
            if (near && r.feed(b, n, System.nanoTime() / 1000) && !from && b[1] < 0) try { x.connect(p.getSocketAddress()); from = true; } catch (IOException | RuntimeException e) { /* 认不了就都收 */ }
        }
    }

    private static String hex(byte[] b, int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append(i == 0 ? "" : " ").append(Character.forDigit(b[i] >> 4 & 15, 16)).append(Character.forDigit(b[i] & 15, 16));
        return s.toString();
    }

    /** 不收了。手上的画面也扔掉 */
    synchronized void shut() {
        DatagramSocket x = s;
        s = null;
        if (x != null) x.close();
        group.clear();
        whole = false;
        fps = kbps = 0;
    }

    /** 要退出了：再来的都不要，端口先留着，等程序停了再关。它还在发的时候这边忽然没人收，说不定又会崩 */
    synchronized void mute() {
        mute = true;
        group.clear();
        whole = false;
    }

    int port() { return port; }

    /** 这一次一共来了几个包，不认得的也算 */
    long came() { return came; }

    /** 其中认得的有几个 */
    long packets() { Rtp r = rtp; return r == null ? 0 : r.packets; }

    /** 第一个不认得的包：谁发来的，多大，开头是什么。没有就是 null */
    String odd() { return odd; }

    // ------------------------------------------------------------ 分

    @Override public void frame(char kind, byte[] data, long us) {
        synchronized (this) {
            if (s == null || mute) return;
            CamWire.Frame f = new CamWire.Frame(kind, us, data);
            if (kind == 'C') head = f;
            else {
                if (kind == 'K') { group.clear(); whole = true; }
                if (group.size() >= MOST) { group.clear(); whole = false; }
                if (whole) group.add(f);
                last = us;
                frames++;
                bytes += data.length;
                if (asked != 0) { first = (int) (System.nanoTime() / 1000000 - asked); asked = 0; }
            }
            for (Eyes.Sink x : to) x.frame(kind, data, us);
        }
        if (kind != 'C') news.heard(this);
    }

    /** 开始等第一张了 */
    synchronized void ask() { if (asked == 0) asked = System.nanoTime() / 1000000; }

    synchronized void add(Eyes.Sink x) {
        Eyes.Sink[] n = Arrays.copyOf(to, to.length + 1);
        n[to.length] = x;
        if (head != null) x.frame('C', head.data, 0);
        if (whole && System.nanoTime() / 1000 - last < OLD) for (CamWire.Frame f : group) x.frame(f.kind, f.data, f.us);
        to = n;
    }

    synchronized void remove(Eyes.Sink x) {
        List<Eyes.Sink> l = new ArrayList<Eyes.Sink>(Arrays.asList(to));
        l.remove(x);
        to = l.toArray(new Eyes.Sink[0]);
    }

    /** 每秒算一次快慢 */
    synchronized void tick(long up) {
        long d = up - wasAt;
        if (d < 500) return;
        fps = (int) Math.round((frames - wasFrames) * 1000.0 / d);
        kbps = (int) Math.round((bytes - wasBytes) * 8.0 / d);
        wasFrames = frames;
        wasBytes = bytes;
        wasAt = up;
    }

    Map<String, Object> state() {
        Rtp r = rtp;
        return Json.map("fps", fps, "kbps", kbps, "first", first < 0 ? null : first, "lost", r == null ? 0 : r.lost, "dropped", r == null ? 0 : r.dropped, "port", port, "came", came);
    }
}
