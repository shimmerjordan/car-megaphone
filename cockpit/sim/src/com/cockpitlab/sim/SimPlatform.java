package com.cockpitlab.sim;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.cap.Tape;
import com.cockpitlab.core.gfx.Gfx;
import com.cockpitlab.core.json.Json;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/** 一次开机期间的“安卓系统”。重启或崩溃后换一个新的实例，数据目录还是同一个，和真机一样。 */
public final class SimPlatform implements Platform {
    /** 跨越重启的部分：时钟、屏幕、故障开关 */
    public static final class Machine {
        final File dir;
        volatile List<Screen> screens = new ArrayList<>();
        volatile long skew, bootSkew;
        volatile int boot = 1, install = 1;
        /** 车机的型号、系统的版本 */
        volatile String model = "noch sa8155_v35_p02", build = "1553";
        volatile long bootAt = System.nanoTime();
        /** 下一次开窗直接失败 */
        public volatile boolean failOpen;
        /** 最近一次主动清屏恢复原厂的屏号 */
        public volatile int lastCleared = -1;
        /** 应用突然没了以后，还停着最后一帧的屏。真机上合成器会一直留着它 */
        final java.util.Set<Integer> frozen = ConcurrentHashMap.newKeySet();
        /** 不再取画面的那块屏，-1 表示都正常 */
        private volatile int jammed = -1;
        private volatile long jammedAt;
        public volatile String lastInstall = "";
        public volatile Consumer<String> onPanic = w -> { };
        volatile AskText asker = (t, i, b) -> b.text(i);
        /** 假 QNX 和假 ADB 在哪里。默认是没人听的端口，等于没开 */
        public volatile String qnx = "127.0.0.1:1";
        public volatile int adb = 1;
        /** 假的车内总线在哪，空的就是没有 */
        public volatile List<String> bus = List.of();
        /** 假的适配服务，没有就是 null */
        public volatile Keys keys;
        /** 去仓库取文件，只有测试里有 */
        volatile com.cockpitlab.core.up.Fetch net;
        /** 读到叫这个名字的参数时一直不回来 */
        volatile String stuck = "";
        /** 应用自己的更新，只有测试里有 */
        volatile com.cockpitlab.core.up.Updater updates;
        /** 正在录的时间线，虚拟车有变化就往里写 */
        volatile Tape tape;
        /** 一启动就去连实车数据 */
        public volatile boolean eager;
        /** 系统里没有截屏确认框 */
        volatile boolean mapNone;
        /** 安卓上的命令各说什么，按开头认 */
        final Map<String, List<String>> says = new ConcurrentHashMap<>();
        /** 方向盘加热：无障碍开没开，设置页打不打得开，空调画面收了没有，按一下会怎样 */
        public volatile boolean a11yReady, a11yOpenOk = true, steerHeatFinished;
        public volatile java.util.function.Function<Boolean, String> onSteerHeat;
        /** 车上的摄像头：有哪几路，让不让用，哪几路是坏的，现在开着几路 */
        volatile List<com.cockpitlab.core.cam.Eyes.Cam> cams = SimEyes.FOUR;
        volatile boolean camAllowed = true, windowAllowed = true, failPane;
        /** 上报日志发到哪里 */
        volatile com.cockpitlab.core.net.Tell tell;
        final Map<String, String> camBroken = new ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicInteger camsOpen = new java.util.concurrent.atomic.AtomicInteger();

        public Machine(File dir) { this.dir = dir; }

        /** 快进时钟，测试不用真等 15 秒 */
        public void advance(long ms) { skew += ms; }
        public void screens(List<Screen> s) { screens = s; }
        public void jam(int display) { jammedAt = System.nanoTime() / 1000000 + skew; jammed = display; }
        public int jammed() { return jammed; }
    }

    interface AskText { void ask(String title, String initial, TextBack back); }

    public final Machine m;
    private final int boot;
    private final ExecutorService ui;
    final Map<String, Integer> windows = new ConcurrentHashMap<>();
    private volatile boolean dead;
    /** 应用是否连着虚拟车的数据接口 */
    volatile boolean linked;
    final SimEyes eyes = new SimEyes(this);
    /** 定位和姿态开着没有 */
    volatile boolean gps = true, tilt = true;

    public SimPlatform(Machine m) {
        this.m = m;
        this.boot = m.boot;
        ui = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "sim-ui");
            t.setDaemon(true);
            return t;
        });
    }

    /** 进程没了：窗口消失，界面线程不再干活 */
    public void kill() {
        dead = true;
        m.frozen.addAll(windows.values());
        windows.clear();
        ui.shutdownNow();
    }

    public Map<String, Integer> windows() { return windows; }

    @Override public File dir() { return new File(m.dir, "app"); }
    @Override public File inbox() { return new File(m.dir, "inbox"); }
    @Override public File shared() { return new File(m.dir, "Download"); }
    @Override public List<Disk> disks() {
        List<Disk> l = new ArrayList<>();
        File sd = new File(m.dir, "sdcard"), usb = new File(m.dir, "usb");
        for (String s : new String[]{"Android", "Download", "Music"}) new File(sd, s).mkdirs();
        l.add(new Disk("disk", "车机存储", sd, true));
        if (usb.isDirectory()) l.add(new Disk("usb-1234-ABCD", "U 盘", usb, false));
        return l;
    }
    @Override public List<Screen> screens() { return m.screens; }

    @Override public void open(String out, Screen s, boolean overlay) {
        if (m.failOpen) throw new IllegalStateException("仿真故障：系统拒绝创建窗口");
        if (m.screens.stream().noneMatch(x -> x.id == s.id)) throw new IllegalArgumentException("显示屏 " + s.id + " 不存在");
        windows.put(out, s.id);
        m.frozen.remove(s.id);
    }

    @Override public String missing(Screen s, boolean overlay) { return null; }

    @Override public void sense(boolean gps, boolean tilt) { this.gps = gps; this.tilt = tilt; }

    @Override public void close(String out) { windows.remove(out); }

    @Override public void clearDisplay(Screen s, boolean overlay) { m.lastCleared = s.id; m.frozen.remove(s.id); }

    @Override public String trouble(String out) {
        Integer d = windows.get(out);
        long sec = (System.nanoTime() / 1000000 + m.skew - m.jammedAt) / 1000;
        return d == null || d != m.jammed || sec < 6 ? null : "显示屏 " + d + " 有 " + sec + " 秒没有取新画面，窗口已收回。";
    }

    @Override public void runUi(Runnable r) {
        if (dead) return;
        try { ui.execute(r); } catch (RejectedExecutionException e) { /* 应用刚好退出 */ }
    }

    public static BufferedImage paint(int w, int h, boolean opaque, Draw d) {
        BufferedImage b = new BufferedImage(w, h, opaque ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        G2d g = new G2d(b);
        try { d.draw(g, w, h); } finally { g.dispose(); }
        return b;
    }

    @Override public byte[] render(int w, int h, boolean jpeg, Draw d) throws Exception {
        BufferedImage b = paint(w, h, false, d);
        if (jpeg) {
            BufferedImage o = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = o.createGraphics();
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, w, h);
            g.drawImage(b, 0, 0, null);
            g.dispose();
            b = o;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(b, jpeg ? "jpg" : "png", out)) throw new IllegalStateException("编码失败");
        return out.toByteArray();
    }

    /** 网页、车型档案这些文件在哪 */
    static volatile File home = new File(".");

    @Override public byte[] asset(String path) {
        try { return java.nio.file.Files.readAllBytes(new File(home, path).toPath()); }
        catch (java.io.IOException e) { return null; }
    }

    @Override public Map<String, Object> facts() {
        return Json.map("platform", "电脑仿真器", "java", System.getProperty("java.version"), "build", m.build);
    }

    @Override public com.cockpitlab.core.cam.Eyes eyes() { return eyes; }

    @Override public com.cockpitlab.core.up.Updater updates() { return m.updates; }
    @Override public com.cockpitlab.core.net.Tell tell() { return m.tell; }

    @Override public String install(File apk) {
        m.lastInstall = apk.getName();
        return "仿真器：真车上会打开系统安装界面 " + apk.getName();
    }

    @Override public void askText(String title, String initial, TextBack back) {
        m.asker.ask(title, initial, s -> runUi(() -> back.text(s)));
    }

    @Override public boolean eager() { return m.eager; }
    @Override public boolean mapNone() { return m.mapNone; }
    @Override public List<String> lines(String... cmd) {
        String c = String.join(" ", cmd);
        for (Map.Entry<String, List<String>> e : m.says.entrySet()) if (c.startsWith(e.getKey())) return e.getValue();
        return List.of();
    }

    @Override public void carLink(boolean on) { linked = on; }

    @Override public boolean steerHeatReady() { return m.a11yReady; }
    @Override public boolean steerHeatOpenSettings() { return m.a11yOpenOk; }
    @Override public String steerHeatPress(boolean finger) {
        java.util.function.Function<Boolean, String> fn = m.onSteerHeat;
        return fn == null ? "仿真器里没有空调" : fn.apply(finger);
    }
    @Override public String steerHeatFinish() { m.steerHeatFinished = true; return null; }
    @Override public String steerHeatDump() { return "仿真器里没有空调"; }

    @Override public String qnx() { return m.qnx == null ? "" : m.qnx; }
    @Override public String model() { return m.model; }
    @Override public String build() { return m.build; }
    @Override public com.cockpitlab.core.up.Fetch net() { return m.net; }
    @Override public Keys keys() { return m.keys; }
    @Override public List<String> bus() { return m.bus; }
    @Override public int adbPort() { return m.adb; }

    @Override public void collect(Capture.Shelf shelf) {
        for (String k : new String[]{"build", "displays", "packages"}) shelf.put("android/" + k + ".json", "仿真 " + k, 5, s -> {
            if (m.stuck.equals(k)) Thread.sleep(60000);
            List<Object> d = new ArrayList<>();
            for (Screen x : m.screens) d.add(Json.map("id", x.id, "name", x.name, "w", x.w, "h", x.h, "dpi", x.dpi));
            s.json(k.equals("displays") ? d : facts());
        });
    }

    @Override public Closeable watch(Tape tape) {
        m.tape = tape;
        return () -> m.tape = null;
    }

    @Override public boolean extra(String line, Capture.Sheet s) throws Exception {
        if (!line.matches("(file|dir) /.*|prop 0x[0-9a-fA-F]{8}|props")) return false;
        if (s != null) s.line("仿真器里没有 " + line);
        return true;
    }

    @Override public void panic(String why) { m.onPanic.accept(why); }
    @Override public String version() { return "0.7.0"; }
    @Override public long wall() { return System.currentTimeMillis() + m.skew; }
    @Override public long up() { return (System.nanoTime() - m.bootAt) / 1000000 + m.skew - m.bootSkew + 60000; }
    @Override public String bootId() { return "boot-" + boot; }
    @Override public String installId() { return "app-" + m.install; }
}
