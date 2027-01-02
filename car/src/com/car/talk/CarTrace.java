package com.car.talk;

import com.car.talk.link.Clean;
import com.car.talk.link.Mind;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 车辆信号的流水账：车外日志里数字变过的行都记，认不认得都算。还没适配的车没有日志，记系统设置和广播的变化。
 * 转速、能耗这些还没找到是哪一行，适配新车、查哪里认错了，都靠它。
 * 这里只管挑哪些要记、去掉个人信息，不碰系统，可以单独测试。
 */
final class CarTrace {
    /** 同一种行可以接连记这么多次，之后隔这么久才能再记一次。车门、挡位这种够用，转角、电流那种一直在变的只留个大概 */
    private static final int QUICK = 10;
    private static final long SLOW = 15000;
    private static final int KINDS = 3000;

    private static final class One { String said = ""; double left = QUICK; long at; }

    private final Map<String, One> seen = new LinkedHashMap<String, One>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, One> e) { return size() > KINDS; }
    };

    /** @return 要记下来的字，空 = 不用记 */
    synchronized String take(String s, long now) {
        if (SignalMatch.noise(s) || s.contains(RAW)) return "";
        String body = body(s);
        return keep(kind(body), body, now);
    }
    /** 系统设置、系统广播变了。看得出车主是谁的不要 */
    synchronized String take(String key, String val, long now) { return Mind.whose(key, val) ? "" : keep(key, key + " = " + val, now); }

    private String keep(String kind, String body, long now) {
        One o = seen.get(kind);
        if (o == null) seen.put(kind, o = new One());
        if (o.said.equals(body)) return "";
        o.left = Math.min(QUICK, o.left + Math.abs(now - o.at) / (double) SLOW);
        o.at = now;
        if (o.left < 1) return "";
        o.left--;
        o.said = body;
        return clean(body);
    }

    /** 时间 程序.进程号 缓冲区 编号 内容 → 程序 内容 */
    private static final Pattern LINE = Pattern.compile("^\\s*[A-Z][a-z]{2}\\s+\\d+\\s+[\\d:.]+\\s+([^\\s.]+)\\S*\\s+\\S+\\s+(?:\\d+\\s+)?(.*)$"), NUM = Pattern.compile("0x[0-9a-fA-F]+|\\d+");
    static String body(String s) {
        Matcher m = LINE.matcher(s);
        return m.matches() ? m.group(1) + " " + m.group(2) : s;
    }
    /** 长城 8155 车机的信号总线，编号后面跟着数值：broadcast 3997716,0 1.200000 ; 收到的原样另有一行，不用记 */
    private static final Pattern BUS = Pattern.compile("^\\S+ broadcast \\d+,\\d+ ");
    private static final String RAW = "onClientRecvSignal";
    /** 去掉数字，剩下的一样就是同一种行。信号总线的按编号分 */
    static String kind(String s) {
        Matcher m = BUS.matcher(s);
        return m.find() ? m.group() : NUM.matcher(s).replaceAll("#");
    }

    /** 去掉通话、歌曲、导航、位置、账号这些行。整行都不能留的返回空 */
    static String clean(String s) { return Clean.heard(s); }
}
