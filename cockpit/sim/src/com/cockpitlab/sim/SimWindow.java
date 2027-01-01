package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.demo.Demo;
import com.cockpitlab.core.gfx.Gfx;
import com.cockpitlab.core.gfx.Painter;
import com.cockpitlab.core.net.Discovery;
import com.cockpitlab.core.sig.Sig;

import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;

/** 仿真器窗口：上面是仪表和 HUD，下面是中控（可以直接用鼠标点），右边是车辆信号和故障开关。 */
final class SimWindow extends JPanel {
    static final int W = 1880, H = 960;
    private static final int INK = 0xFFF2EFE8, SUB = 0xFFA3ABB2, OFF = 0xFF666E76, PANEL = 0xFF1B1F23, LIVE = 0xFFFF8B2B, RED = 0xFFFF6A5E;

    private record Hit(float x, float y, float w, float h, Runnable tap, DoubleConsumer slide) { }

    private final Sim sim;
    private final Profile profile;
    private final Runnable next;
    private List<Hit> hits = new ArrayList<>();
    private Hit held;
    private boolean onCenter;
    private int seen, skipped;
    private double scale = 1;
    private Gfx g;

    // 中控的位置和大小（设计坐标）
    private final float cx = 24, cy = 440, cw, chh;

    SimWindow(Sim sim, Profile profile, Runnable next) {
        this.sim = sim;
        this.profile = profile;
        this.next = next;
        Profile.Panel c = profile.first("center");
        float r = Math.min(1410f / c.screen.w, 496f / c.screen.h);
        cw = c.screen.w * r;
        chh = c.screen.h * r;
        setPreferredSize(new Dimension(W, H));
        setFocusable(true);
        sim.machine.asker = (t, i, b) -> SwingUtilities.invokeLater(() -> {
            String s = (String) JOptionPane.showInputDialog(this, t, "键盘输入（真车上会弹出输入框）", JOptionPane.PLAIN_MESSAGE, null, null, i);
            if (s != null) b.text(s);
        });
        MouseAdapter m = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { down(e.getX() / scale, e.getY() / scale); }
            @Override public void mouseDragged(MouseEvent e) { drag(e.getX() / scale, e.getY() / scale); }
            @Override public void mouseReleased(MouseEvent e) { up(e.getX() / scale, e.getY() / scale); }
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                double x = e.getX() / scale, y = e.getY() / scale;
                Cockpit a = sim.app();
                if (a != null && in(x, y, cx, cy, cw, chh))
                    sim.platform().runUi(() -> a.ui.wheel(px(x - cx), px(y - cy), (float) e.getPreciseWheelRotation() * 90));
            }
        };
        addMouseListener(m);
        addMouseMotionListener(m);
        addMouseWheelListener(m);
        new Timer(33, e -> {
            sim.pump();
            // 有新画面才重画；没有的话每秒 5 次，够转向灯闪和文字更新用
            if (sim.drawn == seen && held == null && ++skipped < 6) return;
            seen = sim.drawn;
            skipped = 0;
            repaint();
        }).start();
    }

    private static boolean in(double x, double y, double a, double b, double w, double h) { return x >= a && x < a + w && y >= b && y < b + h; }

    /** 设计坐标到中控图片像素 */
    private float px(double v) { return (float) (v * pixels()); }
    private double pixels() { int[] z = sim.sizes.get("center"); return z == null ? 1 : z[0] / (double) cw; }

    private void touch(int type, double x, double y) {
        Cockpit a = sim.app();
        if (a != null) sim.platform().runUi(() -> a.ui.touch(type, px(x - cx), px(y - cy)));
    }

    private void down(double x, double y) {
        onCenter = in(x, y, cx, cy, cw, chh);
        if (onCenter) { touch(0, x, y); return; }
        for (Hit h : hits) if (in(x, y, h.x, h.y, h.w, h.h)) held = h;
        if (held != null && held.slide != null) held.slide.accept(Math.max(0, Math.min(1, (x - held.x) / held.w)));
    }

    private void drag(double x, double y) {
        if (onCenter) touch(1, x, y);
        else if (held != null && held.slide != null) held.slide.accept(Math.max(0, Math.min(1, (x - held.x) / held.w)));
    }

    private void up(double x, double y) {
        if (onCenter) touch(2, x, y);
        else if (held != null && held.tap != null && in(x, y, held.x, held.y, held.w, held.h)) held.tap.run();
        held = null;
        onCenter = false;
    }

    // ------------------------------------------------------------ 绘制

    @Override protected void paintComponent(Graphics g0) {
        Graphics2D g2 = (Graphics2D) g0.create();
        double dpi = g2.getTransform().getScaleX();
        scale = Math.min(getWidth() / (double) W, getHeight() / (double) H);
        double k = scale * dpi;
        BufferedImage b = compose(k, Math.max(1, (int) Math.round(getWidth() * dpi)), Math.max(1, (int) Math.round(getHeight() * dpi)));
        AffineTransform t = g2.getTransform();
        t.scale(1 / dpi, 1 / dpi);
        g2.setTransform(t);
        g2.drawImage(b, 0, 0, null);
        g2.dispose();
    }

    BufferedImage compose(double k, int pw, int ph) {
        int[] z = {(int) Math.round(cw * k), (int) Math.round(chh * k)};
        sim.sizes.put("center", z);
        BufferedImage b = SimPlatform.paint(pw, ph, true, (gfx, w, h) -> {
            g = gfx;
            g.scale((float) k);
            g.rect(0, 0, W + 400, H + 400, 0, 0xFF0A0B0D);
            hits = new ArrayList<>();
            screens();
            panel(1460);
        });
        // 三块屏按实际像素贴上去，字才清楚
        Graphics2D d = b.createGraphics();
        for (int i = 0; i < 2; i++) {
            String role = i == 0 ? "cluster" : "hud";
            Profile.Panel p = shown(role);
            if (p == null) continue;
            float x = i == 0 ? 24 : 24 + 830 + 40, w = i == 0 ? 830 : 540, h = w * p.screen.h / p.screen.w;
            int x0 = (int) Math.round(x * k), y0 = (int) Math.round(64 * k), w0 = (int) Math.round(w * k), h0 = (int) Math.round(h * k);
            sim.sizes.put(role, new int[]{w0, h0});
            if (!sim.plugged(p.screen.id)) continue;
            d.drawImage(Factory.draw(role, sim, w0, h0), x0, y0, null);
            BufferedImage f = sim.frames.get(role);
            if (f != null && sim.platform() != null && sim.platform().windows.containsKey(role)) d.drawImage(f, x0, y0, null);
        }
        BufferedImage c = sim.frames.get("center");
        if (c != null && sim.running()) d.drawImage(c, (int) Math.round(cx * k), (int) Math.round(cy * k), null);
        d.dispose();
        return b;
    }

    /** 这一路正投在哪块屏就显示哪块，没投时显示第一块 */
    private Profile.Panel shown(String role) {
        Integer at = sim.platform() == null ? null : sim.platform().windows.get(role);
        for (Profile.Panel p : profile.panels) if (at != null && p.screen.id == at) return p;
        return profile.first(role);
    }

    private void screens() {
        for (int i = 0; i < 2; i++) {
            String role = i == 0 ? "cluster" : "hud";
            Profile.Panel p = shown(role);
            if (p == null) continue;
            float x = i == 0 ? 24 : 894, w = i == 0 ? 830 : 540, h = w * p.screen.h / p.screen.w;
            boolean live = sim.platform() != null && sim.platform().windows.containsKey(role), in = sim.plugged(p.screen.id);
            g.text((i == 0 ? "仪表" : "HUD") + "，屏 " + p.screen.id + "，" + p.screen.w + "×" + p.screen.h + "（" + p.basis + "）", x, 44, 20, Gfx.BOLD, 0, INK);
            g.text(!in ? "已拔掉" : live ? "座舱工坊在投" : "原车画面", x + w, 44, 18, Gfx.REGULAR, 2, live ? LIVE : in ? SUB : RED);
            g.rect(x, 64, w, h, 0, 0xFF000000);
            if (!in) g.text("没有信号", x + w / 2, 64 + h / 2, 24, Gfx.REGULAR, 1, OFF);
            g.frame(x, 64, w, h, 0, live ? 3 : 1, live ? LIVE : 0xFF2E343A);
        }
        Profile.Panel c = profile.first("center");
        g.text("中控触屏，" + c.screen.w + "×" + c.screen.h + "（" + c.basis + "），用鼠标直接点", cx, cy - 14, 20, Gfx.BOLD, 0, INK);
        g.rect(cx, cy, cw, chh, 0, 0xFF000000);
        if (!sim.running()) g.text(sim.status + "，正在重新启动", cx + cw / 2, cy + chh / 2, 28, Gfx.BOLD, 1, RED);
        g.frame(cx, cy, cw, chh, 0, 1, 0xFF2E343A);
    }

    private void btn(String s, float x, float y, float w, float h, boolean main, Runnable r) {
        g.rect(x, y, w, h, 5, main ? INK : PANEL);
        if (held != null && held.x == x && held.y == y) g.rect(x, y, w, h, 5, 0x30888888);
        g.text(Painter.fit(g, s, 17, Gfx.BOLD, w - 8), x + w / 2, y + h / 2 + 6, 17, Gfx.BOLD, 1, main ? 0xFF15120D : INK);
        hits.add(new Hit(x, y, w, h, r, null));
    }

    private float slider(String name, String val, double at, float x, float y, float w, DoubleConsumer c) {
        g.text(name, x, y + 18, 17, Gfx.REGULAR, 0, SUB);
        g.text(val, x + w, y + 18, 17, Gfx.BOLD, 2, INK);
        g.rect(x, y + 30, w, 6, 3, 0xFF2E343A);
        g.rect(x, y + 30, (float) (w * at), 6, 3, SUB);
        g.circle(x + (float) (w * at), y + 33, 10, INK);
        hits.add(new Hit(x, y + 18, w, 30, null, c));
        return y + 54;
    }

    private static final String[][] BODY = {{"brake", "踩刹车", "松刹车"}, {"belt", "解安全带", "系安全带"}, {"door", "开车门", "关车门"}, {"lock", "锁车", "解锁"},
            {"hazard", "开双闪", "关双闪"}, {"low", "开近光", "关近光"}, {"high", "开远光", "关远光"}};

    private void panel(float x) {
        float w = W - x - 24, y = 24;
        g.text(profile.name, x, y + 20, 22, Gfx.BOLD, 0, INK);
        btn("换车型", x + w - 90, y - 4, 90, 34, false, next);
        y += 48;
        for (String l : Painter.wrap(g, profile.note, 15, w)) { g.text(l, x, y + 12, 15, Gfx.REGULAR, 0, SUB); y += 21; }
        y += 12;

        g.text("车辆信号", x, y + 18, 19, Gfx.BOLD, 0, INK);
        boolean on = sim.carOnline;
        btn(on ? "断开" : "接回", x + w - 90, y - 4, 90, 34, !on, () -> sim.carOnline = !sim.carOnline);
        y += 40;
        double sp = num(Sig.SPEED);
        y = slider("车速", Math.round(sp) + " km/h", sp / 200, x, y, w, v -> sim.set(Sig.SPEED, Math.rint(v * 200)));
        double po = num(Sig.POWER);
        y = slider("功率", Math.round(po) + " kW", (po + 100) / 400, x, y, w, v -> sim.set(Sig.POWER, Math.rint(v * 400 - 100)));
        double so = num(Sig.SOC);
        y = slider("电量", Math.round(so) + " %", so / 100, x, y, w, v -> sim.set(Sig.SOC, Math.rint(v * 100)));
        String[] gears = {"P", "R", "N", "D"};
        for (int i = 0; i < 4; i++) {
            String gr = gears[i];
            btn(gr, x + i * (w + 8) / 4, y, (w - 24) / 4, 38, gr.equals(sim.get(Sig.GEAR)), () -> sim.set(Sig.GEAR, gr));
        }
        y += 48;
        int turn = (int) num(Sig.TURN);
        btn("左转向", x, y, (w - 8) / 2, 38, (turn & 2) != 0, () -> sim.set(Sig.TURN, turn == 2 ? 0.0 : 2.0));
        btn("右转向", x + (w + 8) / 2, y, (w - 8) / 2, 38, (turn & 1) != 0, () -> sim.set(Sig.TURN, turn == 1 ? 0.0 : 1.0));
        y += 46;
        // 这几样应用看不到，只写进假 QNX 的日志，用来在电脑上演练采集
        for (int i = 0; i < BODY.length; i++) {
            String k = BODY[i][0];
            boolean set = sim.body(k) != 0;
            btn(BODY[i][set ? 2 : 1], x + i % 4 * (w + 8) / 4, y + i / 4 * 46, (w - 24) / 4, 38, set, () -> sim.body(k, set ? 0 : 1));
        }
        y += 46;
        String[] power = {"智慧", "纯电", "混动"};
        int at = (int) sim.body("power");
        btn("动力：" + power[at], x + 3 * (w + 8) / 4, y, (w - 24) / 4, 38, false, () -> sim.body("power", (at + 1) % 3));
        y += 64;

        g.text("故障", x, y + 18, 19, Gfx.BOLD, 0, INK);
        y += 34;
        float half = (w - 8) / 2;
        btn("车机重启", x, y, half, 38, false, () -> sim.reboot("车机重启了"));
        btn("应用崩溃", x + half + 8, y, half, 38, false, () -> sim.crash("应用崩溃"));
        y += 46;
        btn("界面卡死", x, y, half, 38, false, () -> sim.freezeUi(60000));
        boolean fo = sim.machine.failOpen;
        btn(fo ? "开窗被拒：开" : "开窗被拒：关", x + half + 8, y, half, 38, fo, () -> sim.machine.failOpen = !fo);
        y += 46;
        for (int i = 0; i < 2; i++) {
            Profile.Panel p = shown(i == 0 ? "cluster" : "hud");
            if (p == null) continue;
            boolean in = sim.plugged(p.screen.id);
            btn((in ? "拔掉" : "接回") + (i == 0 ? "仪表" : " HUD"), x + i * (half + 8), y, half, 38, !in, () -> sim.plug(p.screen.id, !in));
            boolean jam = sim.machine.jammed() == p.screen.id;
            btn((i == 0 ? "仪表" : "HUD ") + (jam ? "不取画面：开" : "不取画面：关"), x + i * (half + 8), y + 46, half, 38, jam, () -> sim.machine.jam(jam ? -1 : p.screen.id));
        }
        y += 46;
        y += 64;

        g.text("手机调试", x, y + 18, 19, Gfx.BOLD, 0, INK);
        y += 30;
        Cockpit a = sim.app();
        List<String> ip = ips();
        String t = a == null ? "应用没有在跑" : !a.debugOn() ? "在中控“调试”页打开后，手机助手能直接连上这台电脑，和连车机完全一样。"
                : "手机上填 " + (ip.isEmpty() ? "127.0.0.1" : String.join(" 或 ", ip)) + "。连不上时检查 Windows 防火墙有没有放行 47401 端口。";
        for (String l : Painter.wrap(g, t, 15, w)) { g.text(l, x, y + 12, 15, Gfx.REGULAR, 0, SUB); y += 21; }
        if (a != null && a.sig.isDemo()) {
            y += 8;
            g.text("正在用演示数据：" + sceneName(a.demo.scene()), x, y + 12, 15, Gfx.BOLD, 0, LIVE);
        }
    }

    private List<String> ipCache = new ArrayList<>();
    private long ipAt;

    private List<String> ips() {
        if (System.nanoTime() - ipAt > 5_000_000_000L) { ipCache = Discovery.addresses(); ipAt = System.nanoTime(); }
        return ipCache;
    }

    private static String sceneName(String id) {
        for (int i = 0; i < Demo.IDS.length; i++) if (Demo.IDS[i].equals(id)) return Demo.NAMES[i];
        return id;
    }

    private double num(Sig s) { return sim.get(s) instanceof Number n ? n.doubleValue() : 0; }

    static JFrame open(Sim sim, Profile p, Runnable next) {
        JFrame f = new JFrame("座舱工坊仿真器");
        f.setContentPane(new SimWindow(sim, p, next));
        f.pack();
        Dimension s = java.awt.Toolkit.getDefaultToolkit().getScreenSize();
        if (f.getWidth() > s.width || f.getHeight() > s.height - 40) f.setSize(Math.min(f.getWidth(), s.width), Math.min(f.getHeight(), s.height - 40));
        f.setLocationRelativeTo(null);
        f.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        f.setVisible(true);
        return f;
    }
}
