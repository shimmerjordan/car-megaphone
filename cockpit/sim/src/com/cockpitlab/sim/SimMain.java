package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;

import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 用法：java -jar 仿真器.jar [--home 工程目录] [--profile tank400] [--data 数据目录] [--caps 采集目录] [--port 端口] [--phone 端口] [--quiet]
 * 默认在浏览器里打开，网页都关掉半分钟后自己退出。--quiet 不自动打开浏览器，也不自己退出；--window 用旧的窗口版；
 * --phone 端口 另外开一个“手机”，看手机应用里那一页，向它的 /sim/link 发 {"on":true} 就连上这台车；
 * --serve 端口 只在那个端口等手机或 car.py 来连，配对码写在屏幕上。
 */
public final class SimMain {
    private static List<Profile> profiles;
    private static File data;
    private static JFrame frame;
    private static Sim sim;

    public static void main(String[] a) throws Exception {
        File base = new File(arg(a, "--home", "."));
        String want = arg(a, "--profile", "tank400");
        data = new File(arg(a, "--data", new File(base, "sim-data").getPath()));
        // 旁边没有工程目录，就用打在 jar 里的那一份
        File home = new File(base, "profiles").isDirectory() ? base : unpack(new File(data, "files"));
        SimPlatform.home = home;
        System.setProperty("sun.java2d.uiScale.enabled", "true");
        G2d.fonts(new File(home, "assets/fonts/B612-Bold.ttf"));
        profiles = Profile.all(new File(home, "profiles"));
        Profile p = profiles.stream().filter(x -> x.id.equals(want)).findFirst().orElse(profiles.get(0));
        ScheduledExecutorService feed = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "sim-can"); t.setDaemon(true); return t; });
        feed.scheduleAtFixedRate(() -> { Sim s = sim; if (s != null) s.feedOnce(); }, 100, 100, TimeUnit.MILLISECONDS);
        String port = arg(a, "--serve", "");
        List<String> all = List.of(a);
        if (!port.isEmpty()) serve(p, Integer.parseInt(port));
        else if (all.contains("--window")) SwingUtilities.invokeLater(() -> open(p));
        else browser(p, home, Integer.parseInt(arg(a, "--port", "8124")), new File(arg(a, "--caps", new File(base, "采集").getPath())), !all.contains("--quiet"), Integer.parseInt(arg(a, "--phone", "0")));
    }

    /** 把 jar 里的网页、车型档案和字体放到 dir，每次都放新的 */
    private static File unpack(File dir) throws java.io.IOException {
        String jar = SimMain.class.getProtectionDomain().getCodeSource().getLocation().getPath();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(new File(java.net.URLDecoder.decode(jar, java.nio.charset.StandardCharsets.UTF_8)))) {
            for (java.util.zip.ZipEntry e : java.util.Collections.list(z.entries())) {
                if (e.isDirectory() || !e.getName().matches("(web|profiles|assets)/.*")) continue;
                File f = new File(dir, e.getName());
                f.getParentFile().mkdirs();
                try (java.io.InputStream in = z.getInputStream(e)) { java.nio.file.Files.copy(in, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            }
        }
        return dir;
    }

    /** 浏览器版：虚拟车一直开着，仪表和 HUD 直接投上 */
    private static void browser(Profile p, File home, int port, File caps, boolean show, int phone) throws Exception {
        Sim s = new Sim(new File(data, p.id + "-web"), screens(p));
        FakeQnx q = qnx();
        if (q == null) return;
        s.qnx(q);
        try { s.bus(new FakeBus()); } catch (java.io.IOException e) { System.err.println("假的总线没起来：" + e.getMessage()); }
        s.keys(new FakeKeys());
        // 上次直接关掉仿真器，不算问适配服务时出了事
        new File(s.machine.dir, "app/keys.mark").delete();
        WebSim w = new WebSim(s, q, new File(home, "web"), caps);
        int got;
        try { got = w.start(port); }
        catch (java.io.IOException e) {
            // 已经开着一个，就用那一个
            if (show && mine(port)) { see("http://127.0.0.1:" + port + "/web/sim.html"); System.exit(0); }
            got = w.start(0);
        }
        sim = s;
        for (Profile.Panel k : p.panels) if (k.under) s.under.add(k.screen.id);
        boolean[] first = {true};
        s.onStart = c -> {
            // 上次直接关掉仿真器留下的锁和安全模式不算数。这次运行里弄出来的照样锁
            if (first[0]) { c.guard.leaveSafeMode(); c.unlock("cluster"); c.unlock("hud"); }
            first[0] = false;
            c.foregroundOnly(false);
            // 头一次读总线、问适配服务要停稳，仿真器里不用等
            c.bus.notes.set("busGood", 3, "busGoodAsk", 3);
            c.prefs.set("keysGood", 1);
            c.qnxLink(true);
            for (String out : new String[]{"cluster", "hud"}) {
                Platform.Screen x = c.target(out);
                if (x != null) try { c.project(out, x.id, true); if (c.guard.out(out).state.equals("trial")) c.confirm(out); } catch (Exception e) { System.err.println(out + "：" + e.getMessage()); }
            }
        };
        s.start();
        if (phone > 0) { SimPhone m = new SimPhone(s, new File(home, "web"), new File(data, "phone")); m.start(phone); System.out.println(m.url()); }
        String url = "http://127.0.0.1:" + got + "/web/sim.html";
        System.out.println(url);
        System.out.flush();
        if (show) see(url);
        while (!show || !w.left(30)) Thread.sleep(1000);
        s.quit();
        System.exit(0);
    }

    private static void see(String url) throws Exception {
        if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().browse(new java.net.URI(url));
    }

    /** 那个端口上的是不是另一个仿真器 */
    private static boolean mine(int port) {
        try {
            java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URI("http://127.0.0.1:" + port + "/sim/hello").toURL().openConnection(java.net.Proxy.NO_PROXY);
            h.setConnectTimeout(1000);
            h.setReadTimeout(2000);
            return h.getResponseCode() == 200 && new String(h.getInputStream().readAllBytes(), "UTF-8").contains("\"sim\"");
        } catch (Exception e) { return false; }
    }

    private static void serve(Profile p, int port) throws Exception {
        Sim s = new Sim(new File(data, p.id), screens(p));
        FakeQnx q = qnx();
        if (q != null) s.qnx(q);
        Cockpit c = s.start();
        sim = s;
        c.onUi(() -> { c.debug(false); c.prefs.set("port", port); c.debug(true); return null; });
        System.out.println(c.debugOn() ? "配对码 " + c.pairing.open(c.pf.up()) : c.debugError());
        System.out.flush();
        Thread.currentThread().join();
    }

    private static String arg(String[] a, String k, String def) {
        for (int i = 0; i + 1 < a.length; i++) if (a[i].equals(k)) return a[i + 1];
        return def;
    }

    static List<Platform.Screen> screens(Profile p) {
        List<Platform.Screen> s = new ArrayList<>();
        for (Profile.Panel k : p.panels) s.add(k.screen);
        return s;
    }

    private static FakeQnx qnx;

    private static FakeQnx qnx() {
        // 换车型时接着用同一个
        if (qnx == null) try { qnx = new FakeQnx(0, true); } catch (java.io.IOException e) { System.err.println("假的 QNX 没起来：" + e.getMessage()); }
        return qnx;
    }

    private static FakeAdbd adb;

    private static FakeAdbd adb() {
        if (adb == null) try { adb = new FakeAdbd(0); } catch (java.io.IOException e) { System.err.println("假的 ADB 没起来：" + e.getMessage()); }
        return adb;
    }

    private static void open(Profile p) {
        Sim s = new Sim(new File(data, p.id), screens(p));
        FakeQnx q = qnx();
        if (q != null) s.qnx(q);
        FakeAdbd d = adb();
        if (d != null) {
            s.adb(d);
            // 真车上这个窗弹在车机屏幕中间
            d.onAsk = () -> SwingUtilities.invokeLater(() -> {
                if (JOptionPane.showConfirmDialog(frame, "允许 USB 调试吗？", "车机屏幕上会弹出这个", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) d.tap = true;
            });
        }
        s.start();
        sim = s;
        frame = SimWindow.open(s, p, () -> {
            Profile n = profiles.get((profiles.indexOf(p) + 1) % profiles.size());
            JFrame old = frame;
            for (java.awt.event.WindowListener l : old.getWindowListeners()) old.removeWindowListener(l);
            old.dispose();
            s.quit();
            open(n);
        });
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) { s.quit(); System.exit(0); }
        });
    }
}
