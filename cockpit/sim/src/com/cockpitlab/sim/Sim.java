package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.cap.Tape;
import com.cockpitlab.core.sig.Sig;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 一台虚拟的车：车上的信号、几块屏、以及跑在里面的座舱工坊。 */
public final class Sim {
    static final String SRC = "虚拟车";

    public final SimPlatform.Machine machine;
    private final List<Platform.Screen> all = new ArrayList<>();
    /** 压在原厂画面下面的屏 */
    final java.util.Set<Integer> under = new java.util.TreeSet<>();
    /** 车辆网络上的真实值，应用只能通过 feed 看到它们 */
    final Map<Sig, Object> car = new EnumMap<>(Sig.class);
    volatile boolean carOnline = true;
    volatile String status = "";
    private volatile Cockpit app;
    private volatile SimPlatform pf;
    private volatile long restartAt;
    /** 应用每次起来以后要做的事，在界面线程上 */
    volatile java.util.function.Consumer<Cockpit> onStart;
    /** 每块屏最新一帧 */
    final Map<String, BufferedImage> frames = new ConcurrentHashMap<>();
    final Map<String, int[]> sizes = new ConcurrentHashMap<>();
    private final Map<String, Long> drawnAt = new ConcurrentHashMap<>();
    private final Map<String, Boolean> moving = new ConcurrentHashMap<>();
    private volatile boolean drawing;
    /** 一共画了多少帧，窗口靠它知道有没有新画面 */
    volatile int drawn;

    public Sim(java.io.File dir, List<Platform.Screen> screens) {
        machine = new SimPlatform.Machine(dir);
        all.addAll(screens);
        machine.screens(new ArrayList<>(all));
        machine.onPanic = w -> { crash("应用自己退出：" + w); };
        car.put(Sig.SPEED, 0.0);
        car.put(Sig.GEAR, "P");
        car.put(Sig.SOC, 71.0);
        car.put(Sig.FUEL, 63.0);
        car.put(Sig.RANGE, 688.0);
        car.put(Sig.OUT_TEMP, 3.0);
        car.put(Sig.POWER, 0.0);
        car.put(Sig.TURN, 0.0);
    }

    // ------------------------------------------------------------ 车外的 QNX

    private FakeQnx qnx;
    /** 只在仿真里有的开关：刹车、安全带、车门、灯、模式。应用看不到，日志里有 */
    private final Map<String, Double> body = new ConcurrentHashMap<>();

    /** 给这台虚拟车接上假的 QNX */
    public FakeQnx qnx(FakeQnx q) {
        qnx = q;
        q.screens(all);
        machine.qnx = "127.0.0.1:" + q.port();
        tell();
        return q;
    }

    FakeBus bus;

    /** 给这台虚拟车接上假的车内总线 */
    void bus(FakeBus b) { bus = b; machine.bus = List.of(b.address()); }

    FakeKeys keys;

    /** 给这台虚拟车接上假的适配服务 */
    void keys(FakeKeys k) { machine.keys = keys = k; }

    /** 给这台虚拟车打开“USB 调试” */
    public FakeAdbd adb(FakeAdbd a) { machine.adb = a.port(); return a; }

    double body(String k) { return body.getOrDefault(k, 0.0); }

    void body(String k, double v) {
        body.put(k, v);
        Tape t = machine.tape;
        if (t != null) t.put(Tape.SET, "sim/" + k + " = " + v);
        tell();
    }

    /** 车上的状态告诉 QNX，由它写进日志 */
    private void tell() {
        FakeQnx q = qnx;
        if (q == null) return;
        q.put("speed", num(Sig.SPEED));
        q.put("soc", num(Sig.SOC));
        q.put("rpm", num(Sig.RPM));
        q.put("gear", List.of("P", "R", "N", "D").indexOf(String.valueOf(get(Sig.GEAR))));
        q.put("turnL", ((int) num(Sig.TURN) & 2) / 2);
        q.put("turnR", (int) num(Sig.TURN) & 1);
        body.forEach(q::put);
    }

    private double num(Sig s) { return get(s) instanceof Number n ? n.doubleValue() : 0; }

    // ------------------------------------------------------------ 应用

    public Cockpit app() { return app; }
    public SimPlatform platform() { return pf; }
    public boolean running() { return app != null; }

    /** 启动应用。返回后核心已经在跑 */
    public synchronized Cockpit start() {
        if (app != null) return app;
        SimPlatform p = new SimPlatform(machine);
        Cockpit c = new Cockpit(p);
        G2d.images(c.themes.images());
        c.start();
        pf = p;
        app = c;
        status = "";
        if (onStart != null) p.runUi(() -> onStart.accept(c));
        return c;
    }

    /** 正常退出 */
    public synchronized void quit() {
        Cockpit c = app;
        if (c == null) return;
        app = null;
        try { c.onUi(() -> { c.stop(); return null; }); }
        catch (Exception e) { c.halt(); }
        pf.windows.clear();
        pf.kill();
        frames.clear();
    }

    /** 进程突然没了，什么收尾都来不及做 */
    public synchronized void crash(String why) {
        if (app == null) return;
        app.prefs.close();
        app.halt();
        pf.kill();
        app = null;
        frames.clear();
        status = why;
        restartAt = System.nanoTime() + 2500_000_000L;
    }

    /** 车机断电重启 */
    public synchronized void reboot(String why) {
        crash(why);
        machine.frozen.clear();
        machine.boot++;
        machine.bootAt = System.nanoTime();
        // 断电到内核起来几秒，内核起来一分钟后应用才启动
        machine.skew += 65000;
        machine.bootSkew = machine.skew;
        frames.clear();
    }

    public void freezeUi(long ms) {
        SimPlatform p = pf;
        if (p != null) p.runUi(() -> { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
    }

    public void plug(int id, boolean in) {
        List<Platform.Screen> s = new ArrayList<>();
        for (Platform.Screen x : all) if (x.id == id ? in : machine.screens.stream().anyMatch(y -> y.id == x.id)) s.add(x);
        machine.screens(s);
    }

    public boolean plugged(int id) { return machine.screens.stream().anyMatch(x -> x.id == id); }

    void feedOnce() {
        Cockpit c = app;
        SimPlatform p = pf;
        if (c == null || p == null || !p.linked) return;
        c.linkState(carOnline ? "已连上虚拟车" : "连着，但车上没有数据");
        if (!carOnline) return;
        synchronized (car) {
            for (Map.Entry<Sig, Object> e : car.entrySet()) {
                if (e.getValue() instanceof Number n) c.feed(e.getKey(), n.doubleValue(), SRC, 10);
                else c.feedText(e.getKey(), String.valueOf(e.getValue()), SRC, 10);
            }
        }
    }

    void set(Sig s, Object v) { synchronized (car) { car.put(s, v); } tell(); }
    Object get(Sig s) { synchronized (car) { return car.get(s); } }

    /** 每 33 毫秒调用一次，画需要更新的屏 */
    void pump() {
        if (app == null) {
            if (restartAt != 0 && System.nanoTime() > restartAt) { restartAt = 0; start(); }
            return;
        }
        if (drawing) return;
        SimPlatform p = pf;
        Cockpit c = app;
        drawing = true;
        // 界面线程卡死时这里会一直等，画面就停住，和真机一样
        p.runUi(() -> {
            try { drawAll(p, c); } finally { drawing = false; }
        });
        if (app != c) drawing = false;
    }

    void resetDrawing() { drawing = false; }

    private void drawAll(SimPlatform p, Cockpit c) {
        long now = System.nanoTime() / 1000000;
        for (Map.Entry<String, int[]> e : sizes.entrySet()) {
            String k = e.getKey();
            int[] z = e.getValue();
            boolean center = k.equals("center");
            if (!center && !p.windows.containsKey(k)) { frames.remove(k); continue; }
            long gap = center ? c.ui.idle() : Boolean.TRUE.equals(moving.get(k)) ? 33 : 100;
            BufferedImage old = frames.get(k);
            if (old != null && old.getWidth() == z[0] && old.getHeight() == z[1] && now - drawnAt.getOrDefault(k, 0L) < gap) continue;
            drawnAt.put(k, now);
            BufferedImage b = SimPlatform.paint(z[0], z[1], center, (g, w, h) -> {
                if (center) c.ui.draw(g, w, h);
                else moving.put(k, c.drawOut(k, g, w, h));
            });
            // 画的过程中应用可能已经崩溃
            if (app == c) { frames.put(k, b); drawn++; }
        }
    }
}
