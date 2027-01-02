package com.cockpitlab.core.cam;

/** 打转向时该看哪一边。双闪两边都亮，哪边也不看。 */
public final class TurnCam {
    public static final int NONE = 0, RIGHT = 1, LEFT = 2, BOTH = 3;
    /**
     * 打双闪时两边的灯是一行一行报上来的，先报的那一下不能当成打转向。实车录像里两行写在同一毫秒，另一个程序再晚 4 到 23 毫秒说一遍；
     * 等得越久，小窗出来得越晚
     */
    private static final long SETTLE = 40;

    private int now;
    private long since, until;
    private boolean lit, mute;

    public synchronized void feed(int v, long t) {
        if (v == LEFT || v == RIGHT) {
            if (v != now) { mute = false; since = t; }
            now = v;
            lit = true;
        } else {
            if (lit) until = t;
            // 关双闪时两边也不是同时灭的，只亮了一下的那边不算
            if (lit && t - since < SETTLE) now = NONE;
            lit = false;
            if (v == BOTH) now = NONE;
        }
    }

    /** 正打着的这一次转向是什么时候开始的，没打是 0 */
    public synchronized long since() { return lit && now != NONE ? since : 0; }

    /** 刚打转向的话，还要多久才知道是不是双闪；别的时候和超过 most 的，都算 most */
    synchronized long left(long t, long most) {
        long l = SETTLE - (t - since);
        return lit && now != NONE && l > 0 ? Math.min(l, most) : most;
    }

    /** 车上的人把小窗点掉了，这一次不再弹 */
    public synchronized void dismiss() { mute = true; }

    /** 现在该看哪边。keep 是转向灯停了以后再多留多久 */
    public synchronized int at(long t, long keep) {
        if (now != NONE && !lit && t - until > keep) now = NONE;
        return mute || t - since < SETTLE ? NONE : now;
    }
}
