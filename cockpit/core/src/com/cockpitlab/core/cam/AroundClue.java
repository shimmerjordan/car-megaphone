package com.cockpitlab.core.cam;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 环视没有画面的时候，从两头看到的东西里认出卡在哪一步。只认字，不和谁说话。 */
final class AroundClue {
    /** QNX 的 netstat：协议、两个队列、本机地址.端口、对面地址.端口 */
    private static final Pattern UDP = Pattern.compile("udp4?\\s+\\d+\\s+\\d+\\s+(\\S+)\\.(\\d+)\\s+(\\S+)\\.(\\d+|\\*)\\s*"), ROW = Pattern.compile("\\S+\\s+\\d+\\s+\\S+\\s+\\S+\\s+(\\d+)\\s.*");
    private static final Pattern BOOK = Pattern.compile("(?i)\\s(camcorder\\w*)\\.\\d+\\s*$");
    private static final Pattern BAD = Pattern.compile("(?i)error|fail|cannot|can't|could not|unable|invalid|unsupported|unknown|not found|no such|denied|busy|time.?out");
    /** 给用户看的：录像程序崩了；刚停掉、刚换过新版，那边还没收拾好 */
    static final String CRASH = "车上的录像程序崩了，一般二十秒以内自己重开", FULL = "车上的录像程序刚停，要等十几秒才能再开";
    /** 一秒有这么多包没交给任何程序，就是被拦下了。一路画面一秒一百多个 */
    private static final long MANY = 30;

    private AroundClue() { }

    /** 开着的 UDP 端口 */
    static Set<Integer> ports(List<String> netstat) {
        Set<Integer> a = new TreeSet<Integer>();
        for (String s : netstat) { Matcher m = UDP.matcher(s); if (m.matches()) a.add(Integer.parseInt(m.group(2))); }
        return a;
    }

    /** 录像程序是从哪个端口往 to:port 发的。表里没写着对面是谁，就是开录以后新冒出来的那几个，多过我们能开的路数就不猜；before 是开录之前有的，没看过是 null */
    static List<Integer> from(List<String> netstat, String to, int port, Set<Integer> before) {
        List<Integer> sure = new ArrayList<Integer>(), maybe = new ArrayList<Integer>();
        for (String s : netstat) {
            Matcher m = UDP.matcher(s);
            if (!m.matches()) continue;
            int p = Integer.parseInt(m.group(2));
            if (m.group(3).equals(to) && m.group(4).equals(String.valueOf(port))) sure.add(p);
            else if (before != null && m.group(4).equals("*") && !before.contains(p)) maybe.add(p);
        }
        return sure.isEmpty() && maybe.size() <= 4 ? maybe : sure;
    }

    /** ls -l 里这个文件有多大，没有是 -1 */
    static long size(List<String> ls, String file) {
        String n = file.substring(file.lastIndexOf('/') + 1);
        for (String s : ls) {
            String t = s.trim();
            Matcher m = ROW.matcher(t);
            if ((t.endsWith("/" + n) || t.endsWith(" " + n)) && m.matches()) return Long.parseLong(m.group(1));
        }
        return -1;
    }

    /** 一堆输出里最要紧的一句：最后一行说出了毛病的，没有就是最后一行 */
    static String words(String log) {
        String last = "", bad = "";
        for (String s : log.split("\n")) {
            String t = s.replaceAll("[\\x00-\\x1f\\x7f]+", " ").trim();
            if (t.isEmpty()) continue;
            last = t;
            if (BAD.matcher(t).find()) bad = t;
        }
        String t = bad.isEmpty() ? last : bad;
        return t.length() > 60 ? t.substring(0, 60) + "…" : t;
    }

    /** 它是崩了，不是自己好好退出的：QNX 会替它留一句 */
    static boolean crashed(String said) { return said.contains("terminated SIG"); }

    /** 系统日志里有没有录像程序自己的那一份，文件名是“名字.编号”。没有的不能去读：碰到不认识的名字，有的系统会把整本日志倒出来 */
    static Set<String> logs(List<String> ls) {
        Set<String> a = new TreeSet<String>();
        for (String s : ls) { Matcher m = BOOK.matcher(s); if (m.find()) a.add(m.group(1)); }
        return a;
    }

    // ------------------------------------------------------------ 车机这一头

    /** /proc/net 下面的一个文件，读不到是空的 */
    static String proc(String name) {
        try {
            InputStream in = new FileInputStream("/proc/net/" + name);
            try {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                for (int n; (n = in.read(b)) > 0 && o.size() < 1 << 16; ) o.write(b, 0, n);
                return o.toString("UTF-8");
            } finally { in.close(); }
        } catch (IOException | RuntimeException e) { return ""; }
    }

    /** 网口 face 收到多少，和系统里 IP、UDP 两层的计数 */
    static Map<String, Long> net(String dev, String snmp, String face) {
        Map<String, Long> m = new LinkedHashMap<String, Long>();
        for (String s : dev.split("\n")) {
            int k = s.indexOf(':');
            if (k < 0 || !s.substring(0, k).trim().equals(face)) continue;
            String[] v = s.substring(k + 1).trim().split("\\s+");
            if (v.length > 3) { m.put("bytes", num(v[0])); m.put("packets", num(v[1])); m.put("drop", num(v[3])); }
        }
        // 一行名字，下一行是数
        String[] l = snmp.split("\n");
        for (int i = 0; i + 1 < l.length; i++) {
            String[] a = l[i].trim().split("\\s+"), b = l[i + 1].trim().split("\\s+");
            if (a.length < 2 || a.length != b.length || !a[0].equals(b[0]) || !a[0].equals("Ip:") && !a[0].equals("Udp:") || !Character.isLetter(a[1].charAt(0))) continue;
            for (int j = 1; j < a.length; j++) m.put(a[0] + a[j], num(b[j]));
        }
        return m;
    }

    private static long num(String s) { try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0; } }

    /** 两次之间多了多少，有一次没看到是 -1 */
    static long more(Map<String, Long> a, Map<String, Long> b, String k) { return a.containsKey(k) && b.containsKey(k) ? b.get(k) - a.get(k) : -1; }

    /** 两次之间到了这台机器、又没交给任何程序的包，防火墙拦下的都在里面。看不到计数是 -1 */
    static long stopped(Map<String, Long> a, Map<String, Long> b) {
        if (more(a, b, "Ip:InReceives") < 0 || more(a, b, "Ip:InDelivers") < 0) return -1;
        return Math.max(0, more(a, b, "Ip:InReceives") - more(a, b, "Ip:InDelivers") - more(a, b, "Ip:ForwDatagrams") - more(a, b, "Ip:ReasmReqds") + more(a, b, "Ip:ReasmOKs"));
    }

    // ------------------------------------------------------------ 说给用户听的一句

    /**
     * 为什么没有画面。others 有别人开的录像程序；lives 我们的还在跑；said 它说的最要紧的一句；
     * came、packets 收到几个包、认得几个；stopped 一共拦下几个，看不到是 -1；ms 开了多久；grew 它的画面文件在变大。
     */
    static String verdict(boolean others, boolean lives, String said, long came, long packets, long stopped, long ms, boolean grew) {
        if (others) return "别的应用正在录环视，先关掉它。已经关了的，打开再退出一次";
        if (!lives) return crashed(said) ? CRASH : said.isEmpty() ? "录像程序刚开就退了，自己会再试" : "录像程序自己退出了：" + said;
        if (packets > 0) return "数据来了，但是拼不出画面";
        if (came > 0) return "数据来了，但不是认得的画面格式";
        if (stopped * 1000 / Math.max(1, ms) >= MANY) return "画面多半到了车机的网口，被系统的防火墙挡住了";
        if (grew) return "录像程序录到了画面，但没有发过来";
        return stopped < 0 ? "录像程序在跑，但没有画面过来" : "录像程序在跑，画面没有从仪表系统发出来";
    }
}
