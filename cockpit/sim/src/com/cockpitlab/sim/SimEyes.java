package com.cockpitlab.sim;

import com.cockpitlab.core.cam.Eyes;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 仿真器里的摄像头：四路画出来的假画面。小窗只记下来，由网页去画。
 *
 * 环视那四路真的去请假的 QNX 录、真的收包。只是这里没有解码器，收到画面以后照同一个场景重画一张。
 */
final class SimEyes implements Eyes {
    static final List<Cam> FOUR = List.of(new Cam("0", "1280×960", 1280, 960), new Cam("1", "1280×960", 1280, 960), new Cam("2", "1280×960", 1280, 960), new Cam("3", "1280×960", 1280, 960));
    private static final String[] VIEW = {"后视", "前视", "左侧", "右侧"};

    private final SimPlatform pf;
    private final Map<String, Pane> panes = new LinkedHashMap<>();
    /** 正在用环视的小窗，各自收到了多少 */
    private final Map<String, Ring> rings = new ConcurrentHashMap<>();
    /** 给每个小窗、网页画面里的每一块说过什么 */
    final Map<String, String> said = new ConcurrentHashMap<>();
    private Back back;

    SimEyes(SimPlatform pf) { this.pf = pf; }

    @Override public void back(Back b) { back = b; }
    @Override public List<Cam> list() { return pf.m.cams; }
    @Override public String trouble() { return !pf.m.camAllowed ? "没有允许使用摄像头" : pf.m.cams.isEmpty() ? "车机没有把摄像头开放给应用" : null; }
    @Override public String ask() { pf.m.camAllowed = true; return null; }
    @Override public int[] room() { return new int[]{2736, 1080}; }
    @Override public String missing(boolean open) { return pf.m.windowAllowed ? null : "先允许“显示在其他应用上层”"; }

    /** 车机网口的计数，照安卓 9 的写法。数的是假的录像程序发过来多少、半路拦下多少 */
    @Override public String net(String name) {
        FakeQnx q = FakeQnx.at(pf.m.qnx);
        long came = 5000 + (q == null ? 0 : q.cam.came.get()), given = came - (q == null ? 0 : q.cam.held.get());
        if (name.equals("snmp")) return "Ip: Forwarding DefaultTTL InReceives InHdrErrors InAddrErrors ForwDatagrams InUnknownProtos InDiscards InDelivers OutRequests OutDiscards OutNoRoutes ReasmTimeout ReasmReqds ReasmOKs ReasmFails FragOKs FragFails FragCreates\n"
                + "Ip: 1 64 " + came + " 0 0 0 0 0 " + given + " 4000 0 0 0 0 0 0 0 0 0\nUdp: InDatagrams NoPorts InErrors OutDatagrams RcvbufErrors SndbufErrors InCsumErrors\nUdp: " + given + " 0 0 900 0 0 0\n";
        try {
            String face = java.net.NetworkInterface.getByInetAddress(java.net.InetAddress.getLoopbackAddress()).getName();
            return "Inter-|   Receive                                                |  Transmit\n face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed\n"
                    + "  wlan0: 1234567    2345    0    0    0     0          0         0   234567    1234    0    0    0     0       0          0\n"
                    + String.format("%7s: %d %7d    0    0    0     0          0         0   234567    1234    0    0    0     0       0          0\n", face, came * 1400, came);
        } catch (java.net.SocketException e) { return ""; }
    }

    private static boolean ring(String cam) { return cam.startsWith("q"); }

    /** 收着环视的一路 */
    final class Ring implements Sink {
        final String cam, where;
        final long from = System.nanoTime();
        private final Watch w;
        /** 收到几张；头一张等了多少毫秒，-1 是还没有；最近一张是什么时候 */
        volatile int got;
        volatile long first = -1, last;

        /** where 是给哪个小窗的，手机和小图没有 */
        Ring(String cam, String where) { this.cam = cam; this.where = where; w = back.raw(cam, this); }
        @Override public synchronized void frame(char kind, byte[] data, long us) {
            if (kind == 'C') return;
            last = System.nanoTime();
            if (got++ == 0) { first = (last - from) / 1000000; if (where != null) back.shown(where); }
            notifyAll();
        }
        @Override public void end(String why) { }
        synchronized void next(int after) throws InterruptedException { while (got <= after) wait(); }
        void close() { if (w != null) w.close(); }
    }

    @Override public Watch watch(String cam, Look look, int w, boolean plain, Sink to) {
        Ring r = ring(cam) ? new Ring(cam, null) : null;
        int[] z = size(look, w);
        Thread t = new Thread(r != null ? () -> {
            try {
                for (int n = 0; !Thread.interrupted(); Thread.sleep(plain ? 250 : 60)) {
                    r.next(n);
                    n = r.got;
                    to.frame('J', jpeg(around(cam, look, 1, z[0], z[1], n), .6f), System.nanoTime() / 1000);
                }
            } catch (InterruptedException e) { /* 不看了 */ }
        } : () -> {
            int n = 0;
            try {
                while (!Thread.interrupted()) {
                    String bad = pf.m.camBroken.get(cam);
                    if (bad != null) { back.cam(cam, bad); to.end(bad); return; }
                    byte[] b = jpeg(put(paint(cam, System.nanoTime() / 1e9), look, 1, z[0], z[1]), .6f);
                    if (n++ == 0) back.cam(cam, null);
                    to.frame('J', b, System.nanoTime() / 1000);
                    Thread.sleep(80);
                }
            } catch (InterruptedException e) { /* 不看了 */ }
        }, "sim-cam-" + cam);
        t.setDaemon(true);
        t.start();
        pf.m.camsOpen.incrementAndGet();
        return new Watch() {
            private boolean shut;
            @Override public void fresh() { }
            @Override public synchronized void close() { if (shut) return; shut = true; pf.m.camsOpen.decrementAndGet(); t.interrupt(); if (r != null) r.close(); }
        };
    }

    @Override public void soon(String cam) { }

    // ------------------------------------------------------------ 小窗

    @Override public void pane(Pane p) {
        if (pf.m.failPane) throw new IllegalStateException("仿真故障：系统拒绝创建小窗");
        synchronized (panes) { panes.put(p.where, p); }
        boolean ring = p.what.equals(CAM) && ring(p.cam);
        Ring r = rings.get(p.where);
        // 还是同一路就接着收，只是换个地方、换个样子
        if (r != null && (!ring || !r.cam.equals(p.cam))) { rings.remove(p.where); r.close(); r = null; }
        if (ring && r == null) rings.put(p.where, new Ring(p.cam, p.where));
        // 环视出没出画面由核心自己知道
        if (p.what.equals(CAM) && !ring) back.cam(p.cam, pf.m.camBroken.get(p.cam));
    }

    @Override public void shut(String where) {
        synchronized (panes) { panes.remove(where); }
        Ring r = rings.remove(where);
        if (r != null) r.close();
    }

    @Override public void told(String where, String text) { said.put(where, text); }

    Ring ring(Pane p) { return rings.get(p.where); }

    /** 一个小窗、网页画面里的一块现在的样子，宽高照它自己的比例。没有画面、画面停了都是 null */
    byte[] shot(String where, int w) {
        Pane p = panes().get(where);
        Ring r = rings.get(where);
        if (p == null) return null;
        int h = Math.max(16, Math.round(w * p.h / (float) p.w)) & ~1;
        float wider = p.w / (float) p.h * (p.look.lies() ? 4 / 3f : 3 / 4f);
        if (!ring(p.cam)) return pf.m.camBroken.get(p.cam) != null ? null : jpeg(put(paint(p.cam, System.nanoTime() / 1e9), p.look, wider, w, h), .7f);
        return r == null || r.got == 0 || System.nanoTime() - r.last > 1200000000L ? null : jpeg(around(p.cam, p.look, wider, w, h, r.got), .7f);
    }

    Map<String, Pane> panes() { synchronized (panes) { return new LinkedHashMap<>(panes); } }

    /** 有人在屏上拖了、点了小窗 */
    void moved(String where, int x, int y) {
        synchronized (panes) { panes.computeIfPresent(where, (k, p) -> new Pane(p.where, p.what, p.cam, p.title, p.look, p.display, x, y, p.w, p.h)); }
        pf.runUi(() -> back.moved(where, x, y));
    }
    void closed(String where) { pf.runUi(() -> back.closed(where)); }

    // ------------------------------------------------------------ 画一张假的

    private static final Map<Integer, Scene.Film> FILMS = new ConcurrentHashMap<>();

    /** 环视的第 n 张，照 look 摆好，成 w×h。wider 见 Look.corners */
    private BufferedImage around(String cam, Look look, float wider, int w, int h, int n) {
        int seat = FakeCamcorder.SEAT[cam.charAt(1) - '4'];
        BufferedImage m = Scene.mark(FILMS.computeIfAbsent(seat, k -> new Scene.Film(k, 640, false)).shot(n), seat, n % Scene.LOOP);
        float[] mesh = back.mesh(cam, look, wider, 32, 24);
        return mesh == null ? put(m, look, wider, w, h) : Scene.warp(m, mesh, 32, 24, w, h);
    }

    private static int[] size(Look look, int w) { return new int[]{Math.max(16, w & ~1), Math.max(16, (int) Math.round(Math.max(16, w & ~1) * (look.lies() ? 4 / 3.0 : 3 / 4.0)) & ~1)}; }

    private static BufferedImage paint(String cam, double t) {
        int n = Math.max(0, Math.min(3, cam.isEmpty() ? 0 : cam.charAt(0) - '0')), sw = 640, sh = 480;
        BufferedImage s = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = s.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0, 0, new Color(0x6f8fb0), 0, 210, new Color(0xc9d3d8)));
        g.fillRect(0, 0, sw, 210);
        g.setPaint(new GradientPaint(0, 210, new Color(0x5b5f63), 0, sh, new Color(0x2c2f32)));
        g.fillRect(0, 210, sw, sh - 210);
        g.setColor(new Color(0x5d7053));
        for (int i = -1; i < 9; i++) { int x = (int) (i * 90 + (t * 40 * (n == 2 ? 1 : -1)) % 90); g.fillOval(x, 168, 100, 70); }
        g.setColor(new Color(0xe8e4d6));
        boolean flat = n < 2;
        double go = t * (n == 0 ? -.9 : .9);
        for (int i = 0; i < 7; i++) {
            double a = ((i + go) % 7 + 7) % 7 / 7, b = Math.min(1, a + .06), y0 = 210 + a * a * 270, y1 = 210 + b * b * 270;
            for (int k : flat ? new int[]{-1, 1} : new int[]{n == 2 ? -1 : 1}) {
                double x0 = 320 + k * (30 + a * a * 330), x1 = 320 + k * (30 + b * b * 330), q = 2 + a * 12;
                g.fillPolygon(new int[]{(int) (x0 - q), (int) (x0 + q), (int) (x1 + q * 1.2), (int) (x1 - q * 1.2)}, new int[]{(int) y0, (int) y0, (int) y1, (int) y1}, 4);
            }
        }
        // 旁边开过去一辆车
        double c = (t * .12 + n * .3) % 1, z = 40 + c * 170, cx = flat ? 320 + (c - .5) * 220 : n == 2 ? 120 + c * 260 : 520 - c * 260;
        g.setColor(new Color(0xb8322a));
        g.fillRoundRect((int) (cx - z / 2), (int) (205 + c * 60), (int) z, (int) (z * .62), 14, 14);
        g.setColor(new Color(0x20262b));
        g.fillRoundRect((int) (cx - z * .36), (int) (205 + c * 60 + z * .07), (int) (z * .72), (int) (z * .22), 8, 8);
        g.setColor(new Color(0xffd9a0));
        g.fillOval((int) (cx - z * .42), (int) (205 + c * 60 + z * .36), (int) (z * .16), (int) (z * .12));
        g.fillOval((int) (cx + z * .26), (int) (205 + c * 60 + z * .36), (int) (z * .16), (int) (z * .12));
        // 自己的车身
        g.setColor(new Color(0x3b4148));
        if (n == 2) g.fillPolygon(new int[]{sw, sw, 470, 520}, new int[]{0, sh, sh, 0}, 4);
        if (n == 3) g.fillPolygon(new int[]{0, 0, 170, 120}, new int[]{0, sh, sh, 0}, 4);
        if (flat) g.fillRoundRect(120, 440, 400, 80, 40, 40);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 26));
        g.drawString("假画面 " + VIEW[n], 16, 34);
        g.setStroke(new BasicStroke(3));
        g.dispose();
        return s;
    }

    /** 照 look 转、翻、放大，摆成 ow×oh */
    private static BufferedImage put(BufferedImage s, Look look, float wider, int ow, int oh) {
        int sw = s.getWidth(), sh = s.getHeight();
        BufferedImage o = new BufferedImage(ow, oh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = o.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        // 三个角各对应原图哪一点，反过来就是原图该怎么摆
        float[] k = look.corners(wider);
        AffineTransform m = new AffineTransform((k[2] - k[0]) * sw / ow, (k[3] - k[1]) * sh / ow, (k[4] - k[0]) * sw / oh, (k[5] - k[1]) * sh / oh, k[0] * sw, k[1] * sh);
        try { g.drawImage(s, m.createInverse(), null); } catch (java.awt.geom.NoninvertibleTransformException e) { throw new IllegalStateException(e); }
        g.dispose();
        return o;
    }

    private static byte[] jpeg(BufferedImage b, float q) {
        ImageWriter w = ImageIO.getImageWritersByFormatName("jpg").next();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream s = new MemoryCacheImageOutputStream(o)) {
            ImageWriteParam p = w.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(q);
            w.setOutput(s);
            w.write(null, new IIOImage(b, null, null), p);
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        finally { w.dispose(); }
        return o.toByteArray();
    }
}
