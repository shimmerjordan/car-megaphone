package com.cockpitlab.core.cap;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 采集包里不该有的东西在写盘之前就涂掉：车架号、网卡地址、公网地址、手机号、卡号、邮箱、口令、经纬度。
 * 传进来的文字可能是任何编码按单字节读的，所以规则只看 ASCII，别的字节原样放过。
 */
public final class Mask {
    private Mask() { }

    private static final String[][] RULES = {
            // Wi-Fi 名里会有空格，带引号的整个涂掉
            {"(?i)\\b((?:[a-z0-9]+[._-])*ssid)(\"?\\s*[=:]\\s*)\"[^\"]*\"", "$1$2\"<已隐藏>\""},
            // 名字=值，名字留着，值涂掉
            {"(?i)\\b((?:[a-z0-9]+[._-])*(?:password|passwd|passphrase|psk|token|secret|imei|meid|iccid|imsi|msisdn|serialno|serial_no|ssid|bssid|vin|vincode|vin_code|vin_num|androidid|android_id))"
                    + "(\"?\\s*[=:]\\s*\"?)(?!null|<|\\s|\"|0\\b|1\\b)[^\\s,;\"'}\\]]+", "$1$2<已隐藏>"},
            {"(?i)\\b((?:[a-z0-9]+[._-])*(?:latitude|longitude|lat|lng|lon))(\"?\\s*[=:]\\s*\"?)-?\\d{1,3}\\.\\d{3,}", "$1$2<位置>"},
            {"(?<![0-9A-Za-z])[0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5}(?![0-9A-Za-z:])", "<网卡地址>"},
            // 公网的 IPv6，2 或 3 开头。至少四段或者带双冒号，免得把日期当成地址
            {"(?<![0-9A-Za-z:.])[23][0-9A-Fa-f]{3}(?:(?::[0-9A-Fa-f]{1,4}){3,7}|(?::[0-9A-Fa-f]{1,4}){0,5}::[0-9A-Fa-f:]*)(?![0-9A-Za-z:])", "<公网地址>"},
            // audio@2.0-impl.so 这种是系统接口的版本，不是邮箱
            {"(?<![0-9A-Za-z._%+-])[0-9A-Za-z._%+-]+@(?!\\d+\\.\\d)[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*\\.[A-Za-z]{2,}(?![0-9A-Za-z])", "<邮箱>"},
            // 车架号 17 位，不用 I、O、Q。必须同时有字母和数字，全是十六进制字符的不算
            {"(?<![0-9A-Za-z_])(?=[A-HJ-NPR-Z0-9]*[G-HJ-NPR-Z])(?=[A-Z]*[0-9])[A-HJ-NPR-Z0-9]{17}(?![0-9A-Za-z_])", "<车架号>"},
            {"(?<![0-9A-Za-z._])1[3-9]\\d{9}(?![0-9A-Za-z._])", "<手机号>"},
            {"(?<![0-9A-Za-z._])(?:86|35|460)\\d{12,13}(?![0-9A-Za-z._])", "<卡号>"},
            {"(?<![0-9A-Za-z._])89\\d{17,18}(?![0-9A-Za-z._])", "<卡号>"},
    };
    private static final Pattern[] P = new Pattern[RULES.length];

    static { for (int i = 0; i < P.length; i++) P[i] = Pattern.compile(RULES[i][0]); }

    /** 一行里有这些词，前三条规则才值得试 */
    private static final String[] WIFI = {"ssid"}, PLACE = {"lat", "lon", "lng"},
            NAMED = {"pass", "psk", "token", "secret", "imei", "meid", "iccid", "imsi", "msisdn", "serial", "ssid", "vin", "androidid", "android_id"};

    private static boolean any(String s, String[] w) {
        for (String x : w) if (s.contains(x)) return true;
        return false;
    }

    /** 日志一次有几十万行，绝大多数什么都没有。先扫一眼有没有可疑的样子，有才动用正则，快十几倍。顺序和 RULES 一一对应 */
    private static boolean[] suspect(String s) {
        int colon = 0, digit = 0, digits = 0, code = 0, codes = 0;
        boolean at = false;
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            boolean d = c >= '0' && c <= '9';
            digit = d ? digit + 1 : 0;
            code = d || c >= 'A' && c <= 'Z' ? code + 1 : 0;
            if (digit > digits) digits = digit;
            if (code > codes) codes = code;
            if (c == ':') colon++; else if (c == '@') at = true;
        }
        String low = s.toLowerCase(Locale.ROOT);
        return new boolean[]{any(low, WIFI), any(low, NAMED), any(low, PLACE), colon >= 5, colon >= 2, at, codes >= 17, digits >= 11, digits >= 14, digits >= 19};
    }

    /** 替换用的中文。原始字节按 ISO-8859-1 读成的文字要用 raw，免得写回去变成问号 */
    public static String text(String s) { return run(s, false); }

    public static String raw(String s) { return run(s, true); }

    private static String run(String s, boolean raw) {
        if (s.length() < 6) return s;
        boolean[] maybe = suspect(s);
        for (int i = 0; i < P.length; i++) {
            if (!maybe[i]) continue;
            java.util.regex.Matcher m = P[i].matcher(s);
            if (m.find()) s = m.replaceAll(raw ? Qnx.raw(RULES[i][1]) : RULES[i][1]);
        }
        return s;
    }

    private static final Pattern IP = Pattern.compile("(?<![0-9.])(\\d{1,3})\\.(\\d{1,3})\\.\\d{1,3}\\.\\d{1,3}(?![0-9.])");

    /** 网络地址表用：内网的留着，公网的能看出人在哪，涂掉。193.18 是这台车的内部网络 */
    static String ip(String s) {
        java.util.regex.Matcher m = IP.matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            int x = Integer.parseInt(m.group(1)), y = Integer.parseInt(m.group(2));
            boolean inside = x == 0 || x == 10 || x == 127 || x >= 224 || x == 172 && y >= 16 && y < 32 || x == 192 && y == 168 || x == 169 && y == 254 || x == 193 && y == 18;
            m.appendReplacement(b, inside ? "$0" : Qnx.raw("<公网地址>"));
        }
        return m.appendTail(b).toString();
    }

    private static final String[] KEYS = {"password", "passwd", "psk", "token", "secret", "imei", "iccid", "imsi", "serial", "ssid", "android_id", "androidid",
            "bluetooth_name", "bluetooth_address", "device_name", "phone", "account", "vin", "mac", "sim", "contact", "license", "plate", "uuid", "userid", "user_id",
            "username", "user_name", "nickname", "owner", "address", "sn", "wifi_ap", "hotspot", "secure_id"};

    /** 设置项、系统属性的名字一看就是个人信息，值整个不要 */
    public static boolean secret(String key) {
        String[] w = key.toLowerCase(Locale.ROOT).split("[^a-z0-9_]+");
        for (String p : w) for (String k : KEYS) {
            int i = p.indexOf(k);
            if (i < 0) continue;
            // 短词要单独成段：vin 不该命中 moving，sn 不该命中 snooze
            if (k.length() > 5 || (i == 0 || p.charAt(i - 1) == '_') && (i + k.length() == p.length() || p.charAt(i + k.length()) == '_')) return true;
        }
        return false;
    }

    /** 名字和值一起过：该藏的藏，不该藏的也过一遍规则 */
    public static String value(String key, String v) { return v == null ? "null" : v.isEmpty() ? v : secret(key) ? "<已隐藏>" : text(v); }
}
