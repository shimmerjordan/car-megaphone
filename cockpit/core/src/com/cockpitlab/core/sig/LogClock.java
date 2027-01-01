package com.cockpitlab.core.sig;

/**
 * 用日志每行自带的时刻，算这一行是什么时候真正写下的。
 *
 * 两边的时钟不一样，但“收到的时刻减去写下的时刻”里最小的那个，就是没有耽搁时的差。
 * 比它多出来的都是路上耽搁的。日志积压时旧车速会晚到好几秒，靠这个认出来，不当成新的。
 */
public final class LogClock {
    /** 两边时钟快慢不同，那边对时还可能往回拨一点。基准每 0.2 秒最多放宽一毫秒，慢慢跟上 */
    private static final long CREEP_MS = 200;
    /** 晚这么多不会是积压，是那边改了时钟，或者跨了年 */
    private static final long JUMP_MS = 600000;
    private static final int[] DAYS = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};
    private static final String MONTHS = "JanFebMarAprMayJunJulAugSepOctNovDec";

    private long best, creepAt, lag;
    private boolean ready;

    public void reset() { ready = false; lag = 0; }

    /** 最近一行晚到了多少毫秒 */
    public long lag() { return lag; }

    /** 这一行写下的时刻，用 now 的时钟。认不出时刻就当是刚写的 */
    public long at(String line, long now) {
        long t = stamp(line);
        if (t < 0) return now;
        long d = now - t;
        if (!ready || d < best || d - best > JUMP_MS) { best = d; creepAt = now; ready = true; }
        else if (now - creepAt >= CREEP_MS) { creepAt = now; if (d > best) best++; }
        lag = d - best;
        return now - lag;
    }

    /** “Dec 29 18:25:33.876” → 从元旦算起的毫秒数，认不出返回 -1 */
    static long stamp(String s) {
        if (s.length() < 19 || s.charAt(9) != ':' || s.charAt(12) != ':' || s.charAt(15) != '.') return -1;
        int m = MONTHS.indexOf(s.substring(0, 3));
        if (m < 0 || m % 3 != 0) return -1;
        int day = two(s, 4), h = two(s, 7), min = two(s, 10), sec = two(s, 13), a = two(s, 16), b = s.charAt(18) - '0';
        if (day < 1 || h < 0 || min < 0 || sec < 0 || a < 0 || b < 0 || b > 9) return -1;
        return ((((DAYS[m / 3] + day) * 24L + h) * 60 + min) * 60 + sec) * 1000 + a * 10 + b;
    }

    /** 开机头几秒那边的钟还没对好，写的都是 1 月 1 日早上八点零几秒。这样的时刻不作数 */
    static boolean unset(long t) { return t >= UNSET && t < UNSET + 600000; }

    private static final long UNSET = (24 + 8) * 3600000L;

    /** a 这个时刻是不是比 b 晚。写下的时刻里没有年份，差出半年就是跨了年，反过来算 */
    static boolean after(long a, long b) { return a > b ? a - b < HALF_YEAR : b - a > HALF_YEAR; }

    private static final long HALF_YEAR = 183L * 24 * 3600 * 1000;

    private static int two(String s, int i) {
        int a = s.charAt(i) == ' ' ? 0 : s.charAt(i) - '0', b = s.charAt(i + 1) - '0';
        return a < 0 || a > 9 || b < 0 || b > 9 ? -1 : a * 10 + b;
    }
}
