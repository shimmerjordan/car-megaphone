package com.cockpitlab.core.cap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 看懂 QNX 的 ls 和 pidin 输出，从里面挑出值得读的文件。纯文字处理，不碰网络。 */
final class Listing {
    private Listing() { }

    /** 类型、大小、名字。设备文件的大小那一栏是“主, 次”，用不上，所以不认 */
    private static final Pattern ROW = Pattern.compile("^([-dlnsp])\\S{9}\\S*\\s+\\d+\\s+\\S+\\s+\\S+\\s+(\\d+)\\s+\\S+\\s+\\S+\\s+\\S+\\s+(.+?)\\s*$");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._+@=,-]+");

    private static final class Row {
        char type;
        long size;
        String path;
    }

    private static List<Row> rows(List<String> l, String dir) {
        List<Row> a = new ArrayList<Row>();
        for (String s : l) {
            // ls -R 每进一个目录先单独打一行“/目录:”
            if (s.startsWith("/") && s.endsWith(":")) { dir = s.substring(0, s.length() - 1); continue; }
            Matcher m = ROW.matcher(s);
            if (!m.matches()) continue;
            Row r = new Row();
            r.type = m.group(1).charAt(0);
            r.size = Long.parseLong(m.group(2));
            String n = m.group(3);
            int k = n.indexOf(" -> ");
            if (k > 0) n = n.substring(0, k);
            if (!NAME.matcher(n).matches() || n.equals(".") || n.equals("..")) continue;
            r.path = (dir.endsWith("/") ? dir : dir + "/") + n;
            a.add(r);
        }
        return a;
    }

    /** 根目录下能进去的目录名，链接也算 */
    static List<String> dirs(List<String> l) {
        List<String> a = new ArrayList<String>();
        for (Row r : rows(l, "/")) if (r.type == 'd' || r.type == 'l') a.add(r.path.substring(1));
        return a;
    }

    /** 屏幕服务里能读的文字快照：先显示屏，再窗口，最后数据流 */
    static List<String> screen(List<String> l) {
        String dir = "/dev/screen";
        Set<String> dpy = new LinkedHashSet<String>(), win = new LinkedHashSet<String>(), str = new LinkedHashSet<String>();
        for (String s : l) {
            if (s.startsWith("/") && s.endsWith(":")) { dir = s.substring(0, s.length() - 1); continue; }
            String n = s.trim();
            n = n.substring(n.lastIndexOf(' ') + 1);
            String p = (dir.endsWith("/") ? dir : dir + "/") + n;
            if (Qnx.refuse("cat " + p) != null) continue;
            if (n.startsWith("dpy-")) dpy.add(p); else if (n.startsWith("win-")) win.add(p); else if (n.startsWith("str-")) str.add(p);
        }
        List<String> a = new ArrayList<String>(dpy);
        a.addAll(win);
        a.addAll(str);
        return a;
    }

    /** 程序启动参数里写着的配置文件。屏幕服务的排最前 */
    static List<String> args(List<String> l) {
        List<String> first = new ArrayList<String>(), rest = new ArrayList<String>();
        Pattern p = Pattern.compile("(?:^|[\\s=:,])(/[A-Za-z0-9._/+@-]+\\.(?:conf|cfg|ini|json|xml|ya?ml|txt|prop|lua|csv|rc|config))(?=$|[\\s,;])");
        for (String s : l) {
            Matcher m = p.matcher(s);
            while (m.find()) if (!personal(m.group(1))) (s.contains("graphics") || s.contains("screen") ? first : rest).add(m.group(1));
        }
        first.addAll(rest);
        return first;
    }

    private static final String[] HOT = {"graphics", "display", "screen", "hud", "cluster", "gauge", "meter", "kanzi", "hmi", "vehicle", "signal", "dbc", "can", "gear", "drive", "energy", "theme",
            "skin", "layout", "panel", "lcd", "backlight", "dimming", "ivi", "whud", "animai", "avas", "safety", "warn", "chime", "power", "hypervisor", "vdev", "guest", "qvm", "startup", "carconfig", "variant"};
    private static final String[] TEXT = {"conf", "cfg", "ini", "json", "xml", "yaml", "yml", "txt", "sh", "prop", "lua", "csv", "dbc", "rc", "lst", "map", "ver", "version", "config", "properties", "fidl", "fdepl", "build", "qvmconf"};
    private static final String[] NOT = {"password", "passwd", "shadow", "secret", "token", "private", "cert", ".pem", ".crt", ".key", "keystore", "authorized", "wifi", "wpa", "wlan", "phone", "contact", "account", "history",
            "license", "copyright", "notice", "/vin", "_vin", "vin_", "serial", "imei", "/var/log", "/logs/", "coredump", ".bak", "timezone", "zoneinfo", "/man/", "/doc/", "terminfo", "keyboard"};

    /** 名字里带着个人信息或密钥的不读 */
    static boolean personal(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        for (String n : NOT) if (p.contains(n)) return true;
        return false;
    }

    /** 从目录清单里挑配置类的文字文件，和屏幕、信号有关的排前面 */
    static List<String> configs(List<String> l) {
        final List<Object[]> a = new ArrayList<Object[]>();
        for (Row r : rows(l, "/")) {
            if (r.type != '-' || r.size == 0 || r.size > 384 << 10 || personal(r.path)) continue;
            String p = r.path.toLowerCase(Locale.ROOT), n = p.substring(p.lastIndexOf('/') + 1);
            int dot = n.lastIndexOf('.');
            boolean text = dot < 0 ? p.contains("/etc/") && r.size < 65536 : false;
            for (String e : TEXT) if (dot >= 0 && n.substring(dot + 1).equals(e)) text = true;
            if (!text) continue;
            int hot = 0;
            // 文件名里就有的比目录里有的更对路
            for (String h : HOT) if (n.contains(h)) hot += 3; else if (p.contains(h)) hot++;
            a.add(new Object[]{r.path, hot, r.size});
        }
        Collections.sort(a, new Comparator<Object[]>() {
            @Override public int compare(Object[] x, Object[] y) {
                int k = (Integer) y[1] - (Integer) x[1];
                return k != 0 ? k : Long.compare((Long) x[2], (Long) y[2]);
            }
        });
        List<String> out = new ArrayList<String>();
        for (Object[] x : a) out.add((String) x[0]);
        return out;
    }
}
