package com.cockpitlab.core.log;

import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 画面流不流畅、处理器忙不忙、内存有没有一直涨。画面出来半分钟记一行，以后每五分钟一行，最近一小时的进报告。
 * 处理器和内存只看得到自己的几个进程；画网页的那个归系统管，看不到，它忙不忙看“每帧几毫秒”，占多少看“车机还剩”。
 */
public final class Smooth {
    /** 刚出来的十秒不算，那是在装页面 */
    private static final long WARM = 10000, FIRST = 30000, EVERY = 300000;
    private static final int KEEP = 13;
    /** 处理器时间一格十毫秒，安卓上都是这样 */
    private static final int TICK = 10;
    /** 一页内存几 KB */
    private static final int PAGE = 4;
    private static final String GPU = "sys/class/kgsl/kgsl-3d0/";

    /** 一块屏这一段里报上来的，每两秒一次 */
    static final class Page {
        private static final String[] KEYS = {"fps", "ms", "draws", "gl", "paint"};
        final double[] sum = new double[KEYS.length];
        double low = Double.NaN;
        int n;

        void add(Map<String, Object> m) {
            for (int i = 0; i < KEYS.length; i++) sum[i] += Json.num(m, KEYS[i], 0);
            double l = Json.num(m, "low", Double.NaN);
            if (!(l >= low)) low = l;
            n++;
        }

        double of(int i) { return Math.round(sum[i] / n * 10) / 10.0; }

        Map<String, Object> map() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            for (int i = 0; i < KEYS.length; i++) m.put(KEYS[i], of(i));
            if (!Double.isNaN(low)) m.put("low", low);
            return m;
        }
    }

    /** 某一刻各样东西累计到多少 */
    private static final class Mark {
        final long up, lines, frames;
        /** 进程号 → 用掉多少格 */
        final Map<String, Long> cpu = new LinkedHashMap<String, Long>();
        final Map<String, String> names = new LinkedHashMap<String, String>();
        /** 进程号 → 自己占着多少 KB。和别的应用共用的那些不算 */
        final Map<String, Long> mem = new LinkedHashMap<String, Long>();

        Mark(File root, long up, long lines, long frames) {
            this.up = up;
            this.lines = lines;
            this.frames = frames;
            String own = word(text(new File(root, "proc/self/cmdline")));
            if (own.indexOf(':') > 0) own = own.substring(0, own.indexOf(':'));
            String[] l = new File(root, "proc").list();
            // 安卓只让应用看到自己的进程
            if (l != null) for (String p : l) {
                if (!NUMBER.matcher(p).matches()) continue;
                String who = name(word(text(new File(root, "proc/" + p + "/cmdline"))), own), s = text(new File(root, "proc/" + p + "/stat"));
                String[] f = s.substring(s.lastIndexOf(')') + 1).trim().split(" ");
                if (who == null || f.length < 13) continue;
                try { cpu.put(p, Long.parseLong(f[11]) + Long.parseLong(f[12])); } catch (NumberFormatException e) { continue; }
                names.put(p, who);
                String[] m = text(new File(root, "proc/" + p + "/statm")).trim().split(" ");
                try { if (m.length > 2) mem.put(p, (Long.parseLong(m[1]) - Long.parseLong(m[2])) * PAGE); } catch (NumberFormatException ignored) { }
            }
        }
    }

    private static final Pattern NUMBER = Pattern.compile("\\d+"), FREE = Pattern.compile("MemAvailable: +(\\d{1,12}) kB");

    private final File root;
    private Map<String, Page> pages = new LinkedHashMap<String, Page>();
    private final List<Object> hour = new ArrayList<Object>();
    private Mark base;
    private long since, due, last;

    /** root 平时是“/”，测试里是一个文件夹 */
    public Smooth(File root) { this.root = root; }

    /** 画面报的情况。任何线程 */
    public synchronized void stat(String out, Map<String, Object> m) {
        if (!m.containsKey("fps")) return;
        Page p = pages.get(out);
        if (p == null) pages.put(out, p = new Page());
        p.add(m);
    }

    private synchronized Map<String, Page> take() {
        Map<String, Page> p = pages;
        pages = new LinkedHashMap<String, Page>();
        return p;
    }

    /** 磁盘线程每秒一次。lines、frames 是日志和总线到现在一共收到多少。该记的时候返回那一行，别的时候是 null */
    public String step(long up, long wall, boolean showing, long lines, long frames) {
        // 车机睡过一觉，中间那段不能算进去
        boolean slept = up - last > 5000;
        last = up;
        if (!showing || slept || since == 0) {
            since = showing ? up : 0;
            due = up + FIRST;
            base = null;
            take();
            return null;
        }
        if (base == null) {
            if (up - since >= WARM) { base = new Mark(root, up, lines, frames); take(); }
            return null;
        }
        if (up < due) return null;
        due = up + EVERY;
        Mark now = new Mark(root, up, lines, frames);
        Map<String, Page> p = take();
        String s = say(p, base, now, gpu(), free());
        base = now;
        Map<String, Object> m = Json.map("at", LastRun.time(wall), "say", s);
        for (Map.Entry<String, Page> e : p.entrySet()) m.put(e.getKey(), e.getValue().map());
        synchronized (this) {
            hour.add(m);
            if (hour.size() > KEEP) hour.remove(0);
        }
        return s;
    }

    /** 最近一小时的，给报告 */
    public synchronized List<Object> facts() { return new ArrayList<Object>(hour); }

    private static String say(Map<String, Page> pages, Mark a, Mark b, int gpu, long free) {
        List<String> all = new ArrayList<String>(), one = new ArrayList<String>();
        for (Map.Entry<String, Page> e : pages.entrySet()) {
            Page p = e.getValue();
            one.add((e.getKey().equals("hud") ? "HUD " : "仪表 ") + Math.round(p.of(0)) + " 帧" + (Double.isNaN(p.low) ? "" : "（最低 " + Math.round(p.low) + "）") + "，每帧 " + p.of(1) + " 毫秒");
        }
        if (!one.isEmpty()) all.add("画面：" + join(one, "，"));
        one.clear();
        double ms = b.up - a.up;
        Map<String, Long> by = new LinkedHashMap<String, Long>();
        for (String who : ORDER) if (b.names.containsValue(who)) by.put(who, 0L);
        for (Map.Entry<String, Long> e : b.cpu.entrySet()) {
            String who = b.names.get(e.getKey());
            Long was = a.cpu.get(e.getKey()), sum = by.get(who);
            by.put(who, (sum == null ? 0 : sum) + e.getValue() - (was == null ? 0 : was));
        }
        for (Map.Entry<String, Long> e : by.entrySet()) one.add(e.getKey() + " " + Math.round(e.getValue() * TICK * 100 / ms) + "%");
        if (!one.isEmpty()) all.add("处理器：" + join(one, "，"));
        if (gpu >= 0) all.add("显卡 " + gpu + "%");
        one.clear();
        for (String who : by.keySet()) {
            long kb = 0;
            for (Map.Entry<String, Long> e : b.mem.entrySet()) if (who.equals(b.names.get(e.getKey()))) kb += e.getValue();
            if (kb > 0) one.add(who + " " + Math.round(kb / 1024.0) + " MB");
        }
        if (free >= 0) one.add("车机还剩 " + Math.round(free / 1024.0) + " MB");
        if (!one.isEmpty()) all.add("内存：" + join(one, "，"));
        all.add("日志每秒 " + Math.round((b.lines - a.lines) * 1000 / ms) + " 行" + (b.frames > a.frames ? "，总线每秒 " + Math.round((b.frames - a.frames) * 1000 / ms) + " 条" : ""));
        return join(all, "；");
    }

    private static String join(List<String> l, String by) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() == 0 ? "" : by).append(s);
        return b.toString();
    }

    private static final String[] ORDER = {"鸣野", "座舱", "仪表", "HUD"};

    /** 进程名里冒号后面是哪一个，没有冒号的是主进程。own 是本应用的包名，不是本应用的是 null */
    private static String name(String cmd, String own) {
        if (own.isEmpty() || !cmd.equals(own) && !cmd.startsWith(own + ":")) return null;
        String n = cmd.substring(own.length());
        return n.isEmpty() ? "鸣野" : n.equals(":cockpit") ? "座舱" : n.equals(":cluster") ? "仪表" : n.equals(":hud") ? "HUD" : n.substring(1);
    }

    /** 系统写的进程名，后面垫着零 */
    private static String word(String s) {
        int z = s.indexOf('\0');
        return (z < 0 ? s : s.substring(0, z)).trim();
    }

    /** 整台车机还剩多少内存，KB；看不到是 -1 */
    private long free() {
        Matcher m = FREE.matcher(text(new File(root, "proc/meminfo")));
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    /** 高通显卡忙了百分之几，车机不让看就是 -1 */
    private int gpu() {
        String s = text(new File(root, GPU + "gpu_busy_percentage")).trim();
        String[] f = (s.isEmpty() ? text(new File(root, GPU + "gpubusy")).trim() : s).split("[ %]+");
        try {
            if (!s.isEmpty()) return Integer.parseInt(f[0]);
            return f.length < 2 || Long.parseLong(f[1]) == 0 ? -1 : (int) (Long.parseLong(f[0]) * 100 / Long.parseLong(f[1]));
        } catch (NumberFormatException e) { return -1; }
    }

    private static String text(File f) {
        try {
            InputStream in = new FileInputStream(f);
            try {
                byte[] b = new byte[1024];
                int n = in.read(b);
                return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
            } finally { in.close(); }
        } catch (IOException e) { return ""; }
    }
}
