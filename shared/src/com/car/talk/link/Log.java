package com.car.talk.link;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * 运行记录。用法和 android.util.Log 一样，另外在软件自己的目录里留一份，「导出日志」时用。
 * 操作记录单独一份：谁在什么时候点了什么、哪个场景响了，见 {@link #did}。
 *
 * 车机上开不了 USB 调试，问题又常常是「昨天锁车那一下没响」，所以要在本机留得住几天。
 * 只写在本机，不会自己发到任何地方。最多占 4 × 512 KB，操作记录另占一半。
 */
public final class Log {
    private static final int EACH = 512 * 1024, KEEP = 4;
    private static volatile Journal main, acts;

    private Log() { }

    public static int d(String tag, String msg) { put('D', tag, msg); return android.util.Log.d(tag, msg); }
    public static int i(String tag, String msg) { put('I', tag, msg); return android.util.Log.i(tag, msg); }
    public static int w(String tag, String msg) { put('W', tag, msg); return android.util.Log.w(tag, msg); }
    public static int e(String tag, String msg) { put('E', tag, msg); return android.util.Log.e(tag, msg); }

    private static void put(char level, String tag, String msg) {
        Journal j = main;
        if (j != null) j.put(level + " " + tag + ": " + msg);
    }

    /**
     * 记一笔操作。打的字、密码、文件路径别写进来。
     * @param who 从哪里来的：车机、手机、悬浮球、方向盘、场景、软件
     */
    public static void did(String who, String what) {
        Journal j = acts;
        if (j != null) j.put(who + " " + what);
    }

    private static final Pattern PLAIN = Pattern.compile("[\\w.:-]{0,24}"), HIDE = Pattern.compile("(?i).*(?:pass|pwd|token|secret|pin|url|host|user|text|name|say|word).*");
    /** 一次操作带的内容：数字、开关、短的代号照写，别的只写有这一项 */
    public static String brief(JSONObject b) {
        StringBuilder s = new StringBuilder();
        for (Iterator<String> i = b.keys(); i.hasNext() && s.length() < 300; ) {
            String k = i.next();
            Object v = b.opt(k);
            boolean show = !HIDE.matcher(k).matches() && (v instanceof Number || v instanceof Boolean || v instanceof String && PLAIN.matcher((String) v).matches());
            s.append(' ').append(k).append(show ? "=" + v : "…");
        }
        return s.toString();
    }
    /** 页面上点了哪里：哪一页、哪个按钮。只留代号 */
    public static String spot(String at) {
        String s = at.replaceAll("[^\\w:. -]", "");
        return "点 " + (s.length() > 60 ? s.substring(0, 60) : s);
    }

    /** 软件一启动就调。hello = 开头那一行，写明是哪一版、什么机器 */
    public static synchronized void open(File dir, String hello) {
        if (main != null) return;
        start(dir, EACH);
        i("Log", hello);
        acts.put(hello);
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                if (slow(t, e)) { put('W', "系统", "回收得太慢，接着用：" + e.getMessage()); return; }
                put('E', "闪退", "线程 " + t.getName() + "\n" + stack(e));
                acts.put("软件 闪退 " + e);
                acts.flush(300);
                flush(800);
                if (old != null) old.uncaughtException(t, e);
            }
        });
    }

    /** 画面忙的时候，系统回收一个关掉的窗口要是超过 10 秒，就会把软件结束掉。东西没坏，忙完就好了，不用结束 */
    public static boolean slow(Thread t, Throwable e) { return e instanceof TimeoutException && t.getName().equals("FinalizerWatchdogDaemon"); }

    private static String stack(Throwable e) {
        StringWriter s = new StringWriter();
        e.printStackTrace(new PrintWriter(s));
        return s.toString();
    }

    /** 没料到的错，接住了，没有闪退。连出错的地方一起记下 */
    public static void slip(String what, Throwable e) { e("出错", what + "\n" + stack(e)); }

    /** 一次性的活（放一段声音、找一遍文件）包一层：出了没料到的错只记下来，不带倒整个软件。一直要转的线程别包，悄悄停了更难发现 */
    public static Runnable safe(final String what, final Runnable r) {
        return new Runnable() {
            @Override public void run() {
                try { r.run(); } catch (RuntimeException | OutOfMemoryError e) { slip(what, e); }
            }
        };
    }

    /** 平时由 open 调；自检时直接指定目录 */
    public static void start(File dir, int each) {
        main = new Journal(dir, each, KEEP);
        acts = new Journal(new File(dir.getPath() + "-acts"), each / 2, KEEP);
    }

    /** 等前面的都写进文件 */
    public static void flush(long ms) {
        Journal j = main;
        if (j != null) j.flush(ms);
    }

    /** 全部运行记录，从旧到新 */
    public static void copy(OutputStream out) throws IOException { if (main != null) main.copy(out); }
    /** 全部操作记录 */
    public static void copyActs(OutputStream out) throws IOException { if (acts != null) acts.copy(out); }

    private static final int BACK = 64 * 1024, WIDE = 160;

    /**
     * 最近的提醒和错误，旧的在前，给 AI 看的。
     * @param like 只要「标签: 内容」像这样的（正则）。别的记录里可能有文件名、打过的字、手机的名字，不往外带
     */
    public static String tail(int most, String like) {
        flush(800);
        Journal w = main;
        if (w == null) return "";
        Pattern want = Pattern.compile("\\d\\d-\\d\\d \\S+ [WE] (?:" + like + ").*"), head = Pattern.compile("\\d\\d-\\d\\d \\d\\d:.*");
        List<String> l = new ArrayList<String>();
        boolean crash = false;
        int left = 0;
        for (int i = 1; i >= 0; i--) {
            String[] all;
            try { all = end(w.file(i)).split("\n"); } catch (IOException e) { continue; }
            for (String s : all) {
                if (head.matcher(s).matches()) {
                    crash = s.contains(" E 闪退: ");
                    left = 3;
                    if (!want.matcher(s).matches()) { crash = false; continue; }
                } else {
                    if (s.startsWith("Caused by")) left = 2;
                    if (!crash || left-- <= 0) continue;            // 闪退后面跟着出错的地方，头几行就够了
                }
                l.add(s.length() > WIDE ? s.substring(0, WIDE) + "…" : s);
            }
        }
        StringBuilder b = new StringBuilder();
        for (String s : l.subList(Math.max(0, l.size() - most), l.size())) b.append(s).append('\n');
        return b.toString();
    }

    private static String end(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long from = Math.max(0, r.length() - BACK);
            byte[] b = new byte[(int) (r.length() - from)];
            r.seek(from);
            r.readFully(b);
            String s = new String(b, "UTF-8");
            return from == 0 ? s : s.substring(s.indexOf('\n') + 1);          // 开头那半行不要
        }
    }
}
