package com.cockpitlab.core.log;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 上次是怎么结束的。有画面时最多十秒往一个小文件里记一次“还活着”，退出时写下原因。
 * 下次启动时和开机时刻、自己在系统日志里留下的出错记录对一对，写进日志，报告里也有。
 */
public final class LastRun {
    private static final String TAG = "上次";
    private static final long EVERY = 10000;
    /** 说了要关机，过这么久还在跑，那就是没有关 */
    private static final long STILL = 30000;
    /** 文件定长，原地盖掉：不换文件，断电时不会剩半个 */
    private static final int SIZE = 400;

    private final File file;
    private final BlackBox box;
    private final Platform pf;
    /** 上次留下的，没有就是空的 */
    private final Map<String, Object> was;
    private final long from;
    private final Map<String, Object> facts = Collections.synchronizedMap(new LinkedHashMap<String, Object>());
    private long beatAt, byeAt;
    /** 画面出来多少秒了，没有画面是 -1 */
    private long show = -1;
    private String bye = "";
    /** 要看一眼 QNX 那边怎么说 */
    private volatile boolean asks;
    private long booted;
    /** 上次用着用着车机重启了 */
    public final boolean cut;

    public LastRun(File file, BlackBox box, Platform pf) {
        this.file = file;
        this.box = box;
        this.pf = pf;
        from = pf.wall();
        was = read(file);
        cut = cut(was, from - pf.up(), !pf.bootId().equals(Json.str(was, "boot", "")));
    }

    private static Map<String, Object> read(File f) {
        if (!f.isFile()) return new LinkedHashMap<String, Object>();
        byte[] b = new byte[SIZE];
        try {
            RandomAccessFile r = new RandomAccessFile(f, "r");
            try { r.readFully(b); } finally { r.close(); }
            return Json.parseObj(new String(b, "UTF-8").trim());
        } catch (IOException e) { return new LinkedHashMap<String, Object>(); }
        catch (Json.ParseError e) { return new LinkedHashMap<String, Object>(); }
    }

    // ------------------------------------------------------------ 这次：还活着、再见

    /** 磁盘线程每秒一次。shown 是最早那块画面出来的时刻，没有画面是 0 */
    public synchronized void beat(long up, long shown) {
        boolean late = !bye.isEmpty() && up - byeAt > STILL;
        if (late) bye = "";
        if (shown == 0 ? show < 0 && !late : up - beatAt < EVERY && !late) return;
        show = shown == 0 ? -1 : (up - shown) / 1000;
        beatAt = up;
        write();
    }

    /** 要走了。why 接在“上次”后面念，比如“正常退出” */
    public synchronized void bye(String why) {
        bye = why.length() > 80 ? why.substring(0, 80) : why;
        byeAt = pf.up();
        write();
    }

    private void write() {
        try {
            byte[] b = new byte[SIZE], s = Json.write(Json.map("boot", pf.bootId(), "app", pf.installId(), "from", from, "at", pf.wall(), "show", show, "bye", bye)).getBytes("UTF-8");
            Arrays.fill(b, (byte) ' ');
            System.arraycopy(s, 0, b, 0, Math.min(s.length, SIZE));
            RandomAccessFile r = new RandomAccessFile(file, "rw");
            try { r.write(b); r.getFD().sync(); } finally { r.close(); }
        } catch (IOException e) { /* 存储满了就不记，别的照常 */ }
    }

    // ------------------------------------------------------------ 上次：启动时说一遍

    /** 启动时在自己的线程上叫一次，要等系统日志一小会儿 */
    public void tell() {
        synchronized (this) { write(); }
        booted = pf.wall() - pf.up();
        Map<String, Object> why = boot(pf.lines("getprop"));
        facts.put("upSec", pf.up() / 1000);
        facts.put("boot", why);
        StringBuilder b = new StringBuilder("车机是 " + time(booted) + " 开机的，开了 " + span(pf.up() / 1000));
        for (Map.Entry<String, Object> e : why.entrySet()) b.append('，').append(e.getKey()).append('=').append(e.getValue());
        box.step("开机", b.toString());
        if (was.isEmpty()) return;
        boolean gone = Json.str(was, "bye", "").isEmpty(), reboot = !pf.bootId().equals(Json.str(was, "boot", ""));
        // 换版本时系统会先把正在跑的收掉
        if (gone && !reboot && !pf.installId().equals(Json.str(was, "app", ""))) {
            was.put("bye", "用着的时候换了版本");
            gone = false;
        }
        String how = how(was, booted, reboot);
        facts.put("how", how);
        if (gone) box.warn(TAG, how); else box.info(TAG, how);
        asks = gone && reboot;
        if (gone && !reboot) own("", false, (long) Json.num(was, "from", 0), from);
    }

    /** 有画面，没说再见，不到一分钟车机又重新开机。熄火再上车没有这么快。时钟开机后可能校准过，差几秒不要紧 */
    static boolean cut(Map<String, Object> was, long booted, boolean reboot) {
        return reboot && !was.isEmpty() && Json.str(was, "bye", "").isEmpty() && Json.num(was, "show", -1) >= 0 && Math.abs(booted - Json.num(was, "at", 0)) < 60000;
    }

    public static String how(Map<String, Object> was, long booted, boolean reboot) {
        String bye = Json.str(was, "bye", "");
        long at = (long) Json.num(was, "at", 0), show = (long) Json.num(was, "show", -1), gap = (booted - at) / 1000;
        String last = "最后一次还活着是 " + time(at) + (show < 0 ? "，当时没有画面" : "，画面出来 " + span(show));
        if (!bye.isEmpty()) return "上次" + bye + "。" + last;
        if (!reboot) return "上次应用自己没了，车机没有重启。" + last;
        boolean cut = cut(was, booted, true);
        if (gap < 0) return (cut ? "上次用着用着车机重启了。" : "上次没说再见就断了，后来车机重新开过机。") + last;
        return (cut ? "上次用着用着车机重启了。" : "上次没说再见就断了，多半是熄火断电。") + last + "，过了 " + span(gap) + "车机重新开机";
    }

    static String time(long wall) { return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date(wall)); }

    static String span(long sec) {
        return sec < 60 ? sec + " 秒" : sec < 3600 ? sec / 60 + " 分 " + sec % 60 + " 秒" : sec < 172800 ? sec / 3600 + " 小时 " + sec % 3600 / 60 + " 分" : sec / 86400 + " 天";
    }

    private static final Pattern PROP = Pattern.compile("\\[([^\\]]*)\\]: \\[(.*)\\]"),
            BOOT = Pattern.compile("(?i).*(boot|reset|shutdown)[._]?reason.*|.*only_reboot_android|.*\\.(rescue_boot_count|bootcount)|.*boottime\\.start");

    /** 系统属性里和开机有关的。坦克400 上没有开机原因，有“这次只重启了安卓” */
    static Map<String, Object> boot(List<String> props) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (String l : props) {
            Matcher x = PROP.matcher(l);
            if (x.matches() && !x.group(2).isEmpty() && BOOT.matcher(x.group(1)).matches()) m.put(x.group(1), x.group(2).length() > 60 ? x.group(2).substring(0, 60) : x.group(2));
        }
        return m;
    }

    // ------------------------------------------------------------ 自己在系统日志里留下的出错记录。不用权限，只看得到自己的

    /** 画面的进程没了，看看系统记了什么。killed 是它卡住了、被我们收掉的，没有记录就不说。自己另开线程 */
    public void died(final String who, final boolean killed) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                // 崩溃的记录是另一个程序替它写的，可能晚一点
                try { Thread.sleep(1500); } catch (InterruptedException e) { return; }
                own(who + "：", killed, pf.wall() - 60000, pf.wall());
            }
        }, "cockpit-died");
        t.setDaemon(true);
        t.start();
    }

    private void own(String who, boolean quiet, long from, long to) {
        List<String> a = crashes(pf.lines("logcat", "-d", "-b", "crash", "-v", "threadtime", "-t", "600"), from, to);
        List<String> b = errors(pf.lines("logcat", "-d", "-b", "main", "-b", "system", "-v", "threadtime", "-t", "3000", "*:E"), from, to);
        if (who.isEmpty()) facts.put("crash", a);
        if (who.isEmpty()) facts.put("errors", b);
        if (!a.isEmpty()) box.warn(TAG, who + "系统记下的崩溃：\n" + join(a));
        else if (!quiet) box.info(TAG, who + "系统没有记下崩溃，多半是系统收走的，或者是人停掉的");
        if (!b.isEmpty()) box.info(TAG, who + "没了以前自己报的错：\n" + join(b));
    }

    private static String join(List<String> a) {
        StringBuilder b = new StringBuilder();
        for (String s : a) b.append(s).append('\n');
        return b.toString();
    }

    private static final Pattern ROW = Pattern.compile("(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3}) +\\d+ +\\d+ ([A-Z]) (.*?) *: (.*)"),
            NATIVE = Pattern.compile("pid: .*|signal .*|Abort message.*|Cause: .*| +#\\d\\d pc .*"),
            PRIVATE = Pattern.compile("(?i).*(location|gnss|gps|mediasession|metadata|mediacontroller|notification|amap|music).*"),
            SECRET = Pattern.compile("https?://\\S+|\\d{1,3}\\.\\d{4,}|[\\u4e00-\\u9fff][^\\x00-\\x7f]*");

    /** 一行里的时刻。日志不写年份，按离 now 最近的算；看不懂是 -1 */
    static long at(String s, String how, Locale l, long now) {
        try {
            Calendar c = Calendar.getInstance(), n = Calendar.getInstance();
            n.setTimeInMillis(now);
            c.setTime(new SimpleDateFormat("yyyy " + how, l).parse(n.get(Calendar.YEAR) + " " + s));
            if (c.getTimeInMillis() > now + 86400000L) c.add(Calendar.YEAR, -1);
            return c.getTimeInMillis();
        } catch (ParseException e) { return -1; }
    }

    /** 最后两次崩溃，每次留前 30 行。原生代码的那种只留信号、原因和调用栈，不要寄存器和内存 */
    public static List<String> crashes(List<String> log, long from, long to) {
        List<List<String>> all = new ArrayList<List<String>>();
        for (String l : log) {
            Matcher x = ROW.matcher(l);
            if (!x.matches()) continue;
            long t = at(x.group(1), "MM-dd HH:mm:ss.SSS", Locale.US, to);
            if (t < from || t > to) continue;
            String tag = x.group(3), s = x.group(4);
            boolean java = tag.equals("AndroidRuntime");
            if (java ? s.startsWith("FATAL EXCEPTION") : s.startsWith("*** ***")) all.add(new ArrayList<String>(Collections.singletonList(x.group(1))));
            if (all.isEmpty() || !java && !NATIVE.matcher(s).matches()) continue;
            List<String> one = all.get(all.size() - 1);
            if (one.size() <= 30) one.add(cut(s, 200));
        }
        List<String> a = new ArrayList<String>();
        for (int i = Math.max(0, all.size() - 2); i < all.size(); i++) a.addAll(all.get(i));
        return a;
    }

    /** 别的出错的行，最后 60 行、三千多字以内。中文、网址和坐标去掉：里面可能有歌名和地名 */
    public static List<String> errors(List<String> log, long from, long to) {
        List<String> a = new ArrayList<String>();
        int size = 0;
        for (int i = log.size() - 1; i >= 0 && a.size() < 60 && size < 3000; i--) {
            Matcher x = ROW.matcher(log.get(i));
            if (!x.matches() || !x.group(2).matches("[EF]") || x.group(3).matches("AndroidRuntime|DEBUG") || PRIVATE.matcher(x.group(3)).matches()) continue;
            long t = at(x.group(1), "MM-dd HH:mm:ss.SSS", Locale.US, to);
            if (t < from || t > to) continue;
            String s = x.group(1).substring(6, 14) + " " + x.group(3) + "：" + cut(SECRET.matcher(x.group(4)).replaceAll("…"), 160);
            a.add(0, s);
            size += s.length();
        }
        return a;
    }

    private static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }

    // ------------------------------------------------------------ QNX 那边：是整机重启，还是只有安卓重启

    /** QNX 上管开关机的程序，日志单独一份，开机时写两三百行 */
    public static final String LIFE = "slog2info -b LIFECYC";
    private static final Pattern LIFE_ROW = Pattern.compile("([A-Z][a-z]{2} +\\d+ \\d\\d:\\d\\d:\\d\\d)\\S* +LIFECYC\\S* +\\S+ +\\d+ +(.*)"),
            SAYS = Pattern.compile("(?i)setIviStatus|heartbeat|miss|lost|reset|reboot|shutdown|crash|abnormal|timeout"),
            // 开机时念一遍的设置，和一直都有的心跳
            DULL = Pattern.compile("printfInfo|ConditionCfg|\\[init\\]|begin get all|to mcu");

    /** 上次突然断了，车机又重新开过机：连上 QNX 以后看一眼它那边，只看一次 */
    public boolean asks() { return asks; }

    public void qnx(List<String> log) {
        asks = false;
        String first = null;
        List<String> a = new ArrayList<String>();
        for (String l : log) {
            Matcher x = LIFE_ROW.matcher(l);
            if (!x.matches()) continue;
            // 开机头几秒 QNX 的钟还没对好，写的是 1 月 1 日早上八点
            if (first == null || first.startsWith("Jan 01 08:0")) first = x.group(1);
            if (SAYS.matcher(x.group(2)).find() && !DULL.matcher(x.group(2)).find()) a.add(cut(x.group(1) + " " + x.group(2), 200));
        }
        if (first == null) return;
        if (a.size() > 12) a = new ArrayList<String>(a.subList(a.size() - 12, a.size()));
        String s = "QNX 从 " + first + " 开始记" + both(at(first, "MMM dd HH:mm:ss", Locale.US, pf.wall()), booted);
        facts.put("qnx", s);
        facts.put("qnxSays", a);
        box.info(TAG, s + (a.isEmpty() ? "" : "\n" + join(a)));
    }

    public static String both(long qnx, long android) {
        if (qnx < 0) return "";
        if (Math.abs(qnx - android) < 180000) return "，和安卓一起开的机：整机重启过";
        return qnx < android - 300000 ? "，比安卓早：只有安卓重启过" : "";
    }

    /** 给报告的 */
    public Map<String, Object> facts() { synchronized (facts) { return new LinkedHashMap<String, Object>(facts); } }
}
