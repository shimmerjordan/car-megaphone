package com.car.talk.link;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志交给作者之前过一遍，查问题用不上的几样去掉：通话短信、账号、密码和密钥、邮箱、手机号、位置坐标、车架号、网卡地址。
 * 别的都留着：打过的字、歌名、文件名、手机名称、局域网地址、总里程都有用。日志里有哪些、没有哪些，界面上写明了（credit.js 的 LOGS），改这里要一起改。
 * 打包时每个文件都从这里过。只有计算，两端共用，可以单独测试。
 */
public final class Clean {
    private Clean() { }

    private static final Pattern MAIL = Pattern.compile("(?i)[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+"),
            CELL = Pattern.compile("(?<![\\w.])(?:\\+?86)?1[3-9]\\d{9}(?![\\w.])"),
            KEY = Pattern.compile("(?i)\\b(?:sk|pk|ak)-[\\w*.-]{6,}|(?<=(?:bearer|token|(?:api|access|secret|app)[ _-]?key)[\"'=:： ]{1,4})(?=[\\w*+/-]*\\d)[\\w*+/-]{16,}"),
            PASS = Pattern.compile("(?i)(\"(?:pass\\w*|pwd|token|secret)\" ?: ?\")[^\"]+"),
            FINE = Pattern.compile("(?<![\\d.])(\\d{2,3})\\.(\\d{4,}[1-9])0*(?!\\d)");

    /** 一行普通的日志 */
    static String line(String l) {
        if (l.length() < 6) return l;
        if (l.indexOf('@') > 0) l = MAIL.matcher(l).replaceAll("（邮箱）");
        if (l.indexOf("\":") > 0) l = PASS.matcher(l).replaceAll("$1（密码）");
        l = KEY.matcher(CELL.matcher(l).replaceAll("（手机号）")).replaceAll("（密钥）");
        if (place(l)) l = FINE.matcher(l).replaceAll("（位置）");
        return Mind.noId(l);
    }

    // ---------------------------------------------------------------- 车外系统的日志

    /** 通话短信、账号、位置：整行不要。下面每一种都从 {@link #HEADS} 里的字母开始，只在那几个位置上比 */
    private static final String WHO = "(?i)phone|contact(?!or)|caller|(?<![a-z])call(?:s|er|ing|_?(?:num|name|log))?(?![a-z])|(?<=(?:incoming|outgoing|missed)_?)call|(?<![a-z])dial(?:ed|ing|_?num)?(?![a-z])|(?<!u)sms(?!g)"
            + "|latitude|longitude|(?<![a-z])(?:lat|lon|lng|gps)(?![a-z])|(?<!al)location|ssid|wifi|passw|token|account|user_?name|(?<=e-?)mail|nickname|iccid|imei|imsi|(?<![a-z])vin(?![a-z])";
    /** 流水一直在记，地方有限，歌曲、导航的行用不上，也不要。黑匣子里的留着 */
    private static final Pattern FEW = Pattern.compile(WHO), ALL = Pattern.compile(WHO + "|lyric|song|artist|album|track_?(?:name|title)|music|(?<!im)media|title|navi|(?<!b)road|street|(?<![a-z])poi(?![a-z])|poi_?(?:name|info)|destination");
    /** 中文之类的字、手机号、一长串字节 */
    private static final Pattern WORDS = Pattern.compile("[^\\x00-\\x7f]+|(?<!\\d)1[3-9]\\d{9}(?!\\d)|(?:\\b[0-9a-fA-F]{2} ){12,}");
    /** 上面每一种开头的三个字母。几十万行里大多数位置都不是，用不着拿那一长串去比 */
    private static final String[] HEADS = {"pho", "con", "cal", "dia", "sms", "lyr", "son", "art", "alb", "tra", "mus", "med", "tit", "nav", "roa", "str", "poi", "des", "lat", "lon", "lng", "gps",
            "loc", "ssi", "wif", "pas", "tok", "acc", "use", "mai", "nic", "icc", "ime", "ims", "vin"};
    private static final boolean[] HEAD = new boolean[1 << 15];
    static { for (String h : HEADS) HEAD[key(h, 0)] = true; }

    private static int key(String s, int i) { return (s.charAt(i) & 31) << 10 | (s.charAt(i + 1) & 31) << 5 | s.charAt(i + 2) & 31; }
    private static boolean secret(String s, Pattern p) {
        Matcher m = null;
        for (int i = 0, n = s.length() - 3; i <= n; i++) {
            if (!HEAD[key(s, i)]) continue;
            if (m == null) m = p.matcher(s).useTransparentBounds(true);
            if (m.region(i, s.length()).lookingAt()) return true;
        }
        return place(s);
    }
    /** 有没有要打掉的字：中文、连着十一个数字、一长串字节 */
    private static boolean odd(String s) {
        int run = 0, pairs = 0;
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c > 127) return true;
            run = c >= '0' && c <= '9' ? run + 1 : 0;
            if (run == 11) return true;
            if (c == ' ' && i >= 2 && hex(s.charAt(i - 1)) && hex(s.charAt(i - 2))) { if (i >= 3 && s.charAt(i - 3) != ' ') pairs = 0; if (++pairs == 12) return true; }
            else if (!hex(c)) pairs = 0;
        }
        return false;
    }
    private static boolean hex(char c) { return c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F'; }

    /** 记进流水的一行。整行都不能留的返回空 */
    public static String heard(String s) { return secret(s, ALL) ? "" : Mind.noId(odd(s) ? WORDS.matcher(s).replaceAll("…") : s); }

    /** 黑匣子：原样存的，一行行的车外日志，中间插着我们自己的话（## 开头） */
    public static String tape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        int gone = 0;
        for (int i = 0, k; i < s.length(); i = k + 1) {
            k = s.indexOf('\n', i);
            if (k < 0) k = s.length();
            String l = s.substring(i, k);
            if (l.startsWith("##")) l = line(l);
            else if (secret(l, FEW)) { gone++; continue; }
            else if (odd(l)) l = CELL.matcher(l).replaceAll("（手机号）");
            b.append(l).append('\n');
        }
        if (gone > 0) b.append("## 通话短信、账号、位置有关的去掉了 ").append(gone).append(" 行\n");
        return b.toString();
    }

    /** 一行里既有像经度的、又有像纬度的 */
    private static boolean place(String s) {
        int dot = 0;
        for (int i = s.indexOf('.'); i >= 0 && dot < 2; i = s.indexOf('.', i + 1)) if (i + 5 < s.length() && digit(s, i + 1) && digit(s, i + 2) && digit(s, i + 3) && digit(s, i + 4) && digit(s, i + 5)) dot++;
        if (dot < 2) return false;
        boolean east = false, north = false;
        for (Matcher m = FINE.matcher(s); m.find(); ) {
            int d = Integer.parseInt(m.group(1));
            if (d >= 73 && d <= 135) east = true; else if (d >= 17 && d <= 54) north = true;
        }
        return east && north;
    }
    private static boolean digit(String s, int i) { char c = s.charAt(i); return c >= '0' && c <= '9'; }

    // ---------------------------------------------------------------- 一个日志包

    /** 日志包里的一个文件，按名字决定怎么过。是用户自己写的说明和联系方式，不动 */
    public static String file(String name, String s) {
        if (name.startsWith("哪里不对")) return s;
        if (name.matches(".*(?:signal|car|boot|lock)_log_\\w+\\.txt")) return tape(s);
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0, k; i < s.length(); i = k + 1) {
            k = s.indexOf('\n', i);
            if (k < 0) return b.append(line(s.substring(i))).toString();
            b.append(line(s.substring(i, k))).append('\n');
        }
        return b.toString();
    }
}
