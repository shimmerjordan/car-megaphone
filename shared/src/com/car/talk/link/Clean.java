package com.car.talk.link;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志交给作者之前，看得出是谁、人在哪里、听什么歌、说什么话的都去掉。
 * 打包时每个文件都从这里过，以前的版本留在车机、手机上的日志也一样。
 * 只有计算，两端共用，可以单独测试。
 *
 * 新写的日志：打过的字只记几个字，用户自己起的名字用 {@link #name} 包上。下面那些旧句子是给以前的日志用的。
 */
public final class Clean {
    private Clean() { }

    /** 用户自己起的名字：文件、歌、场景、手机。写进日志时包上，交出去时整个去掉 */
    public static String name(Object s) { return "『" + String.valueOf(s).replaceAll("[『』\\n]", " ") + "』"; }

    // ---------------------------------------------------------------- 我们自己的日志

    /** 运行记录、操作记录、系统日志里和本软件有关的 */
    public static String log(String s) {
        StringBuilder b = new StringBuilder(s.length());
        int skip = 0;
        for (int i = 0, k; i < s.length(); i = k + 1) {
            k = s.indexOf('\n', i);
            if (k < 0) k = s.length();
            String l = s.substring(i, k);
            if (skip > 0) { skip = SAID.matcher(l).find() ? 0 : skip - 1; continue; }
            if (l.contains("合成 \"") && !SAID.matcher(l).find()) skip = 60;          // 打的字里有换行，一直到说了几毫秒的那一行
            b.append(line(l)).append('\n');
        }
        return b.toString();
    }

    private static final Pattern SAID = Pattern.compile("\" \\d+ms\\s*$"), WRAP = Pattern.compile("『[^』]*』"), QUOTE = Pattern.compile("「([^」]*)」"),
            KNOWN = Pattern.compile("鸣野|允许|场景|设置|更新|下载|座舱|喊话|声音|发给别人");

    /** 系统日志里标签后面带着进程号：「CarLink ( 1234): 」，我们自己的是「CarLink: 」 */
    private static final String TAG = " *(?:\\( *\\d+\\))?: ";
    /** 1.10.10 和以前写的那几句：句子里有这几个字，就按后面的写法换掉 */
    private static final Object[][] OLD = {
            {"合成 \"", Pattern.compile("(合成 \").*?(?:(\" \\d+ms)\\s*$|$)"), "$1…$2"},
            {"手机连上了：", Pattern.compile("(手机连上了：).*?(，版本 \\d+|)$"), "$1…$2"},
            {"手机断开了：", Pattern.compile("(手机断开了：).*"), "$1…"},
            {"找到 ", Pattern.compile("(CarLink" + TAG + "找到 ).*"), "$1…"},
            {"连上了 ", Pattern.compile("(CarLink" + TAG + "连上了 ).*?(，车机端 |$)"), "$1…$2"},
            {"连接断了", Pattern.compile("(CarLink" + TAG + "连接断了.*?(?:host \"|connect to ))[^\" (]+"), "$1…"},
            {"自动播放 ", Pattern.compile("(自动播放 (?:到了一处地点|上车)：).*"), "$1…"},
            {"自动播放 ", Pattern.compile("(自动播放 )(?!到了一处地点：|上车：)[^：]{1,80}(：)"), "$1…$2"},
            {"AutoPlay", Pattern.compile("(AutoPlay" + TAG + ")[^：]{1,80}(：)"), "$1…$2"},
            {"存入音效 ", Pattern.compile("(存入音效 ).*( [\\d.]+ 秒，共)"), "$1…$2"},
            {"读不出 ", Pattern.compile("(SoundLib" + TAG + "读不出 ).*?(: )"), "$1…$2"},
            {"声音包里的 ", Pattern.compile("(声音包里的 ).*( 没收进来)"), "$1…$2"},
            {"没能找回 ", Pattern.compile("(没能找回 ).*?(: )"), "$1…$2"},
            {"「", Pattern.compile("(传|打不开|收不下|广播要放的|话筒接入：|话筒走了：)「[^」]*」"), "$1「…」"},
            {" from /", Pattern.compile(" from /\\S+ \\(port \\d+\\)"), ""}};

    /** 我们自己写的一行 */
    static String line(String l) {
        if (l.indexOf('『') >= 0) l = WRAP.matcher(l).replaceAll("『…』");
        for (Object[] o : OLD) if (l.contains((String) o[0])) l = ((Pattern) o[1]).matcher(l).replaceAll((String) o[2]);
        if (l.contains("提醒：") || l.contains("提示：")) l = quoted(l);
        int at = l.indexOf("点了: ");
        if (at > 0) l = tapped(l, at);
        return plain(l, true);
    }

    /** 提示里「」中间的多半是用户起的名字，界面上的字留着 */
    private static String quoted(String l) {
        Matcher m = QUOTE.matcher(l);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, KNOWN.matcher(m.group(1)).matches() ? "$0" : "「…」");
        return m.appendTail(b).toString();
    }

    /** 点了什么、带着什么。以前的手机端把带的内容整个写了进来 */
    private static String tapped(String l, int at) {
        int k = l.indexOf('{', at);
        if (k < 0) return l;
        try { return l.substring(0, k).trim() + Log.brief(new JSONObject(l.substring(k))); }
        catch (JSONException e) { return l.substring(0, k) + "…"; }          // 太长截断了的
    }

    // ---------------------------------------------------------------- 别的文字

    /** 检查结果、车机情况这些。车里几台机器之间的地址留着，适配新车要用。最后带着的系统日志按我们自己的日志去 */
    public static String text(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0, k; i < s.length(); i = k + 1) {
            k = s.indexOf('\n', i);
            if (k < 0) k = s.length();
            String l = s.substring(i, k);
            b.append(plain(l, l.startsWith("局域网地址："))).append('\n');
            if (l.equals("== 本软件最近的记录") || l.equals("== 系统日志里和本软件有关的")) return b.append(log(s.substring(Math.min(s.length(), k + 1)))).toString();
        }
        if (!s.endsWith("\n") && b.length() > 0) b.setLength(b.length() - 1);
        return b.toString();
    }

    private static final Pattern FILE = Pattern.compile("(/storage|/sdcard|/mnt/media_rw|content:/)/(?:(?!: )[^\"])*?(\\.\\w{1,5})?(?=\"|: |$)"),
            MAIL = Pattern.compile("(?i)[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+"),
            LAN = Pattern.compile("(?<![\\d.])(?:10\\.\\d{1,3}|192\\.168|172\\.(?:1[6-9]|2\\d|3[01])|100\\.(?:6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])|169\\.254)\\.\\d{1,3}\\.\\d{1,3}(?![\\d.])"),
            SIX = Pattern.compile("(?i)(?<![\\w:.])(?=[0-9a-f:]*[0-9a-f]{3}:)(?=(?:[0-9a-f]*:){3})(?:[0-9a-f]{1,4}:{1,2}){2,7}[0-9a-f]{0,4}(?:%\\w+)?"),
            CELL = Pattern.compile("(?<![\\w.])(?:\\+?86)?1[3-9]\\d{9}(?![\\w.])"),
            KEY = Pattern.compile("(?i)\\b(?:sk|pk|ak)-[\\w*.-]{6,}|(?<=(?:bearer|token|(?:api|access|secret|app)[ _-]?key)[\"'=:： ]{1,4})(?=[\\w*+/-]*\\d)[\\w*+/-]{16,}"),
            WIFI = Pattern.compile("(?i)(ssid\\w*\"?\\s*[=:：]\\s*).+"),
            MILES = Pattern.compile("((?:总里程(?:（\\w+）)?|(?i:(?<!remain_)odometer))[\"：:= ]{1,4})\\d[\\d.,：]*");

    /** @param net 局域网的地址要不要去掉 */
    private static String plain(String l, boolean net) {
        if (l.length() < 6) return l;
        if (l.indexOf('/') >= 0) l = FILE.matcher(l).replaceAll("$1/…$2");
        if (l.indexOf('@') > 0) l = MAIL.matcher(l).replaceAll("（邮箱）");
        if (l.contains("ssid") || l.contains("SSID")) l = WIFI.matcher(l).replaceAll("$1（不写）");
        if (net) l = SIX.matcher(LAN.matcher(l).replaceAll("（局域网地址）")).replaceAll("（网络地址）");
        l = MILES.matcher(KEY.matcher(CELL.matcher(l).replaceAll("（手机号）")).replaceAll("（密钥）")).replaceAll("$1（不写）");
        if (place(l)) l = FINE.matcher(l).replaceAll("（位置）");
        return Mind.noId(l);
    }

    // ---------------------------------------------------------------- 车外系统的日志

    /** 电话、短信、歌曲、导航、位置、账号、总里程：整行不要。每一种都从 {@link #HEADS} 里的字母开始，只在那几个位置上比 */
    private static final Pattern PRIVATE = Pattern.compile("(?i)phone|contact(?!or)|caller|(?<![a-z])call(?:s|er|ing|_?(?:num|name|log))?(?![a-z])|(?<=(?:incoming|outgoing|missed)_?)call|(?<![a-z])dial(?:ed|ing|_?num)?(?![a-z])|(?<!u)sms(?!g)"
            + "|lyric|song|artist|album|track_?(?:name|title)|music|(?<!im)media|title|navi|(?<!b)road|street|(?<![a-z])poi(?![a-z])|poi_?(?:name|info)|destination|latitude|longitude|(?<![a-z])(?:lat|lon|lng|gps)(?![a-z])|(?<!al)location"
            + "|ssid|wifi|passw|token|account|user_?name|(?<=e-?)mail|nickname|iccid|imei|imsi|(?<![a-z])vin(?![a-z])"
            + "|(?<![a-z])odo(?:meter)?(?![a-z])|mileage|(?<=broadcas)t 7012373,");
    /** 中文之类的字、手机号、一长串字节 */
    private static final Pattern WORDS = Pattern.compile("[^\\x00-\\x7f]+|(?<!\\d)1[3-9]\\d{9}(?!\\d)|(?:\\b[0-9a-fA-F]{2} ){12,}");
    private static final Pattern FINE = Pattern.compile("(?<![\\d.])(\\d{2,3})\\.(\\d{4,}[1-9])0*(?!\\d)");
    /** 上面每一种开头的三个字母。几十万行里大多数位置都不是，用不着拿那一长串去比 */
    private static final String[] HEADS = {"pho", "con", "cal", "dia", "sms", "lyr", "son", "art", "alb", "tra", "mus", "med", "tit", "nav", "roa", "str", "poi", "des", "lat", "lon", "lng", "gps",
            "loc", "ssi", "wif", "pas", "tok", "acc", "use", "mai", "nic", "icc", "ime", "ims", "vin", "odo", "mil", "t 7"};
    private static final boolean[] HEAD = new boolean[1 << 15];
    static { for (String h : HEADS) HEAD[key(h, 0)] = true; }

    private static int key(String s, int i) { return (s.charAt(i) & 31) << 10 | (s.charAt(i + 1) & 31) << 5 | s.charAt(i + 2) & 31; }
    private static boolean secret(String s) {
        Matcher m = null;
        for (int i = 0, n = s.length() - 3; i <= n; i++) {
            if (!HEAD[key(s, i)]) continue;
            if (m == null) m = PRIVATE.matcher(s).useTransparentBounds(true);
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

    /** 车外系统的一行，去掉个人信息。整行都不能留的返回空 */
    public static String heard(String s) { return secret(s) ? "" : Mind.noId(odd(s) ? WORDS.matcher(s).replaceAll("…") : s); }

    /**
     * 存着的车外日志：一行行的，中间插着我们自己的话（## 开头）。
     * @param raw 原样存的（黑匣子）；不是的话，写下的时候已经去过一遍，只补上后来才加的几样
     */
    public static String tape(String s, boolean raw) {
        StringBuilder b = new StringBuilder(s.length());
        int gone = 0;
        for (int i = 0, k; i < s.length(); i = k + 1) {
            k = s.indexOf('\n', i);
            if (k < 0) k = s.length();
            String l = s.substring(i, k);
            if (raw && l.startsWith("##")) l = line(l);
            else if (secret(l)) { gone++; continue; }
            else if (raw && odd(l)) l = WORDS.matcher(l).replaceAll("…");
            b.append(l).append('\n');
        }
        if (gone > 0 && raw) b.append("## 电话、歌曲、导航、位置有关的去掉了 ").append(gone).append(" 行\n");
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

    /** 日志包里的一个文件，按名字决定怎么去。是用户自己写的说明和联系方式，不动 */
    public static String file(String name, String s) {
        if (name.startsWith("哪里不对")) return s;
        if (name.matches(".*(?:运行记录|操作记录)\\.txt")) return log(s);
        if (name.matches(".*(?:signal|car|boot|lock)_log_\\w+\\.txt")) return tape(s, true);
        if (name.matches(".*(?:车辆信号记录|车外系统日志)\\.txt")) return tape(s, false);
        return text(s);
    }
}
