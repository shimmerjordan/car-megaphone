package com.cockpitlab.core.sig;

import java.util.HashMap;
import java.util.Map;

/**
 * 现在有谁要用哪些数据。没人要的就不去取：不读日志、不连总线、不开定位和姿态。
 *
 * 每一样记着“用到几点”。要用的隔一会儿说一次，过了点没人再说，就算没人要了。
 * 投着的画面自己报要哪几样（Bridge.stat 里的 need）；不报的按全要算。
 */
public final class Needs {
    /** LOG 是车上的日志：车速、挡位、电量、灯、门都从那里来，只要有画面就要。方向盘角度（steer）也在日志里 */
    public static final int LOG = 1, RPM = 2, PEDAL = 4, THROTTLE = 8, TORQUE = 16, STEER = 32, TILT = 64, GPS = 128;
    /** SLOW 是变得慢、也只有总线上有的：水温、变速箱油温、机盖这些。TRY 是还没核对过的规则，只有“数据”页和采集要看 */
    public static final int SLOW = 256, TRY = 512;
    /** 指针要用的，只有车内总线上有，一秒要来很多次 */
    public static final int BUS = RPM | PEDAL | THROTTLE | TORQUE, ALL = 1023;
    /** 不要了以后再留这么久：换个画面、看一眼别的应用，不用断开重来 */
    public static final long KEEP = 30000;
    /** 手机来看一次，算它看这么久 */
    public static final long PHONE = 60000;
    /** 画面刚打开，还没来得及报要什么 */
    static final long SHY = 15000;
    private static final String[] NAMES = {null, "rpm", "pedal", "throttle", "torque", "steer", "tilt", "gps", "slow", "try"};

    private static final class Page {
        final long since;
        int want = -1;
        Page(long since) { this.since = since; }
    }

    private final long[] until = new long[NAMES.length];
    private final Map<String, Page> pages = new HashMap<String, Page>();

    /** 画面报上来的名字，用空格隔开。没有这一项是老的画面，按全要算；不认识的名字不管 */
    public static int of(Object names) {
        if (!(names instanceof String)) return ALL;
        int r = LOG;
        for (String s : ((String) names).trim().split("\\s+"))
            for (int i = 1; i < NAMES.length; i++) if (NAMES[i].equals(s)) r |= 1 << i;
        return r;
    }

    /** 这几样还要用 ms 毫秒 */
    public synchronized void ask(int what, long now, long ms) {
        for (int i = 0; i < until.length; i++) if ((what >> i & 1) != 0) until[i] = Math.max(until[i], now + ms);
    }

    /** 这几样里有没有还有人要的 */
    public synchronized boolean any(int what, long now) {
        for (int i = 0; i < until.length; i++) if ((what >> i & 1) != 0 && now < until[i]) return true;
        return false;
    }

    /** 一块屏上的画面报了要哪几样 */
    public synchronized void told(String out, int want, long now) { page(out, now).want = want; }

    /** 正投着的一块屏现在要哪几样。刚打开、还没报的先只读日志 */
    public synchronized int of(String out, long now) {
        Page p = page(out, now);
        return p.want >= 0 ? p.want : now - p.since < SHY ? LOG : ALL;
    }

    /** 有没有哪块屏的画面自己报了要这个 */
    public synchronized boolean said(int what) {
        for (Page p : pages.values()) if (p.want > 0 && (p.want & what) != 0) return true;
        return false;
    }

    /** 这块屏收回了 */
    public synchronized void gone(String out) { pages.remove(out); }

    private Page page(String out, long now) {
        Page p = pages.get(out);
        if (p == null) pages.put(out, p = new Page(now));
        return p;
    }
}
