package com.cockpitlab.sim;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** 极小的测试框架：一组一个线程，互不依赖，几组同时跑。没过的最后单独再跑一遍 */
final class T {
    interface Body { void run() throws Exception; }

    static final class Group {
        final String name;
        final List<String> ok = new ArrayList<>(), bad = new ArrayList<>();
        long sec;
        Group(String name) { this.name = name; }

        Group run() {
            long t = System.nanoTime();
            try { SUITES.get(name).run(this); }
            catch (Throwable x) { bad.add("整组中断 " + x + " @ " + (x.getStackTrace().length > 0 ? x.getStackTrace()[0] : "")); }
            sec = (System.nanoTime() - t) / 1000000000;
            return this;
        }

        void test(String n, Body b) {
            long t = System.nanoTime();
            try { b.run(); ok.add(n); }
            catch (Throwable e) {
                StringBuilder at = new StringBuilder();
                int k = 0;
                // 帮手方法里抛的，要看得出是哪一行叫的它
                for (StackTraceElement x : e.getStackTrace())
                    if (!x.getClassName().endsWith(".T") && !x.getClassName().contains("T$") && (k == 0 || x.getClassName().contains(".sim.")) && k++ < 3) at.append(k > 1 ? " ← " : "").append(x);
                bad.add(n + "\n      " + e + "\n      " + at);
            }
            long ms = (System.nanoTime() - t) / 1000000;
            if (ms > 5000) System.out.println("  慢：" + name + " / " + n + " " + ms + " ms");
        }
    }

    interface Suite { void run(Group g) throws Exception; }

    static final Map<String, Suite> SUITES = new TreeMap<>();

    static void eq(Object want, Object got) {
        if (want instanceof Number a && got instanceof Number b) { if (a.doubleValue() == b.doubleValue()) return; }
        else if (want == null ? got == null : want.equals(got)) return;
        String a = String.valueOf(want), b = String.valueOf(got);
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) i++;
        int f = a.length() + b.length() > 200 ? Math.max(0, i - 60) : 0;
        throw new AssertionError((f > 0 ? "从第 " + i + " 个字开始不同：" : "") + "应为 <" + a.substring(f, Math.min(a.length(), f + 140)) + ">，实际 <" + b.substring(Math.min(f, b.length()), Math.min(b.length(), f + 140)) + ">");
    }

    static void near(double want, double got, double tol) {
        if (!(Math.abs(want - got) <= tol)) throw new AssertionError("应接近 " + want + "，实际 " + got);
    }

    static void yes(boolean b, String why) { if (!b) throw new AssertionError(why); }

    static <E extends Throwable> E fails(Class<E> type, Body b) {
        try { b.run(); }
        catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("应抛 " + type.getSimpleName() + "，实际 " + t, t);
        }
        throw new AssertionError("应抛 " + type.getSimpleName() + "，却没有出错");
    }

    /** 同时跑几组。全放开的话，一开头几十组抢几个核，谁碰巧轮不上谁就超时 */
    private static final int AT_ONCE = Math.max(6, Runtime.getRuntime().availableProcessors() * 2);
    /** 这些要跑半分钟以上 */
    private static final Pattern LONG = Pattern.compile("(总线|实车数据|适配服务|采集流程|环视).*");

    /** GitHub 的机器时快时慢，卡时间的地方都放宽这么多倍 */
    static final int SLOW = System.getenv("GITHUB_ACTIONS") == null ? 1 : 3;

    /** 等条件成立，最多 ms 毫秒 */
    static void await(String what, long ms, Callable<Boolean> c) throws Exception {
        long end = System.nanoTime() + ms * 1000000 * SLOW;
        while (System.nanoTime() < end) { if (c.call()) return; Thread.sleep(15); }
        throw new AssertionError("等了 " + ms + " 毫秒还没有：" + what);
    }

    static File tmp() throws IOException {
        File f = Files.createTempDirectory(new File(System.getProperty("tmp")).toPath(), "t").toFile();
        return f;
    }

    public static void main(String[] a) throws Exception {
        G2d.fonts(new File("assets/fonts/B612-Bold.ttf"));
        CoreTests.add();
        NetTests.add();
        UiTests.add();
        CapTests.add();
        TellTests.add();
        HubTests.add();
        LiveTests.add();
        PageTests.add();
        EnergyTests.add();
        CarTests.add();
        PoseTests.add();
        RunTests.add();
        BenchTests.add();
        BusTests.add();
        KeyTests.add();
        BoardTests.add();
        CamTests.add();
        TapeTests.add();
        ShowTests.add();
        PhoneTests.add();
        AroundTests.add();
        AroundLive.add();
        PanelTests.add();
        List<Group> gs = new ArrayList<>();
        for (String s : SUITES.keySet()) if (a.length == 0 || s.matches(a[0])) gs.add(new Group(s));
        // 久的先跑
        List<Group> line = new ArrayList<>(gs);
        line.sort(Comparator.comparingInt(g -> LONG.matcher(g.name).matches() ? 0 : 1));
        ExecutorService pool = Executors.newFixedThreadPool(AT_ONCE);
        for (Group g : line) pool.execute(g::run);
        pool.shutdown();
        pool.awaitTermination(1, TimeUnit.HOURS);
        int ok = 0, bad = 0, twice = 0, broken = (int) gs.stream().filter(g -> !g.bad.isEmpty()).count();
        for (Group was : gs) {
            // 机器一忙，卡时间的会误报。一大片都没过就不是忙，不用再跑
            Group g = was.bad.isEmpty() || broken > 8 ? was : new Group(was.name).run();
            if (g != was && g.bad.isEmpty()) twice++;
            ok += g.ok.size();
            bad += g.bad.size();
            System.out.println((!g.bad.isEmpty() ? "失败 " : g != was ? "第二遍才过 " : "通过 ") + g.name + "：" + g.ok.size() + "/" + (g.ok.size() + g.bad.size()) + (was.sec > 20 ? "，" + was.sec + " 秒" : ""));
            for (String s : was.bad) System.out.println((g != was ? "    头一遍 ✗ " : "    ✗ ") + s);
            if (g != was) for (String s : g.bad) System.out.println("    ✗ " + s);
        }
        System.out.println("合计 " + ok + " 通过，" + bad + " 失败" + (twice > 0 ? "，" + twice + " 组第二遍才过" : ""));
        System.exit(bad == 0 && ok > 0 ? 0 : 1);
    }
}
