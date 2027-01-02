package com.cockpitlab.core.cam;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 四路画面各用哪种解码器，什么时候换。整个进程一份；只算，不碰安卓，时间由外面给，毫秒。
 *
 * 显卡里的解码器和仪表系统合用一套硬件：那边的录像程序开、停、崩的时候，它会跟着停住，叫它收也不一定收得回来。用处理器解不碰那套硬件，
 * 所以先用处理器；处理器忙不过来了，再分一部分给显卡。坏了就悄悄换，两种都不行才说出来。
 * 录像程序刚停、刚崩的那十几秒，显卡里的一个也不开，见 VideoRest。
 */
public final class Tapes {
    public static final int SOFT = 0, HARD = 1;
    private static final String[] NAME = {"处理器", "显卡"};
    /** 画面一直在来却解不出来，这么久算卡住：平常，和头一张还没解出来的时候。处理器多等一会儿，它停住多半是整台车机在停顿，换了也一样 */
    private static final long[] STUCK = {2500, 800}, FIRST = {4000, 2500};
    /** 停住过、报过错以后，隔多久再用，越坏越久。两种都在等的时候还是先用处理器，不能什么都不放 */
    private static final long[][] HOLD = {{0, 5000, 15000, 30000}, {600000, 3600000}}, FAIL = {{0, 60000, 600000}, {600000, 3600000}};
    /** 几路差不多同时坏，是同一件事，只算一次；这么久没再坏，从头算起 */
    private static final long SAME = 3000, FORGET = 600000;
    /** 叫它收，这么久还没收完就是卡着。显卡的卡着一个就先不用它，处理器的可以多攒几个 */
    private static final long LATE = 2000;
    private static final int[] MOST = {8, 1};
    private static final int ALL = 4;
    /** 两种都试过，接连这么多次、这么久，一张都没解出来：再换也没用了。隔了这么久没再坏的，不连着算 */
    private static final int BLANK = 4;
    private static final long GONE = 20000, APART = 120000;

    /** 正开着几个；连着坏了几次；坏了以后到什么时候再用；最近一次坏 */
    private final int[] on = new int[2], times = new int[2];
    private final long[] until = new long[2], badAt = new long[2];
    /** 叫它收了，还没收完的 */
    private final List<Use> ending = new ArrayList<Use>();
    /** 处理器同时最多解几路，到 roomEnd 为止 */
    private int room = ALL;
    private long roomEnd, moved = Long.MIN_VALUE / 2;
    /** 这以前不开显卡里的 */
    private long calm;
    /** 没有一路有画面，接连几个解码器坏了；从什么时候起；是哪几种 */
    private int blanks, tried;
    private long blankAt, blankEnd;

    /** 一个正在用的解码器 */
    public final class Use {
        public final int kind;
        private final long at;
        /** 连着几次来问都没解出来 */
        private int n;
        private boolean left, gone;
        private long leftAt;

        private Use(int kind, long at) { this.kind = kind; this.at = at; }

        public boolean soft() { return kind == SOFT; }
        public String name() { return NAME[kind]; }

        /**
         * 隔一会儿来问一次：要不要换一个。返回为什么要换，好好的是 null。
         * late 是画面一直在来、有多久一张都没解出来；born 是解出来过；slow 是一直解得晚；stall 是显卡自己正没跟上，这时候不怪解码器。
         */
        public String mind(long up, long late, boolean born, boolean slow, boolean stall) {
            synchronized (Tapes.this) {
                if (left) return null;
                if (stall) { n = 0; return null; }
                // 连着两次都这样才算：两次之间画面那个线程是走得动的，说明停住的不是整台车机
                n = late > (born ? STUCK : FIRST)[kind] ? n + 1 : 0;
                if (n > 1) { bad(this, up, HOLD); return NAME[kind] + "解码 " + late / 100 / 10.0 + " 秒没有出画面"; }
                return slow && move(up) ? NAME[kind] + "解码跟不上" : null;
            }
        }

        /** 画面出来了 */
        public void fine() { synchronized (Tapes.this) { blanks = tried = 0; } }

        /** 它自己报错了，或者解出来的用不了 */
        public void failed(long up) { synchronized (Tapes.this) { if (!left) bad(this, up, FAIL); } }

        /** 去别处解会不会好一些：处理器忙不过来就分一路给显卡，显卡慢就让给处理器。一次只挪一路，看看再说 */
        private boolean move(long up) {
            if (up - moved < SAME) return false;
            if (kind == HARD ? !fit(SOFT, up) || on[SOFT] >= room(up) : !fit(HARD, up)) return false;
            moved = up;
            if (kind == SOFT) { room = on[SOFT] - 1; roomEnd = up + FORGET; }
            return true;
        }

        /** 叫它收了。收完再叫 ended */
        public void close(long up) {
            synchronized (Tapes.this) {
                if (left) return;
                left = true;
                leftAt = up;
                on[kind]--;
                if (!gone) ending.add(this);
            }
        }

        public void ended() { synchronized (Tapes.this) { gone = true; ending.remove(this); } }
    }

    /** until 以前不开显卡里的，已经开着的不管 */
    public synchronized void rest(long until) { calm = until; }

    /** 车机的视频解码停了：哪一种都解不出来，已经有一阵了。实车上见过，重启车机才好 */
    public synchronized boolean dead(long up) { return tried == 3 && blanks >= BLANK && up - blankAt >= GONE; }

    /** 新开一个。收不完的攒得太多、再开也是卡住的时候是 null，过一会儿再来 */
    public synchronized Use open(long up) {
        boolean s = fit(SOFT, up), h = fit(HARD, up);
        int k = s && (on[SOFT] < room(up) || !h) ? SOFT : h ? HARD : stuck(SOFT, up) < MOST[SOFT] ? SOFT : -1;
        if (k < 0) return null;
        on[k]++;
        return new Use(k, up);
    }

    /** 叫它收了却一直没收完的有几个 */
    public synchronized int stuck(long up) { return stuck(SOFT, up) + stuck(HARD, up); }

    private int stuck(int k, long up) {
        int n = 0;
        for (Iterator<Use> i = ending.iterator(); i.hasNext(); ) { Use u = i.next(); if (u.kind == k && up - u.leftAt > LATE) n++; }
        return n;
    }

    private boolean fit(int k, long up) { return up >= until[k] && (k == SOFT || up >= calm) && stuck(k, up) < MOST[k]; }

    private int room(long up) { return up < roomEnd ? room : ALL; }

    private void bad(Use u, long up, long[][] hold) {
        int k = u.kind;
        if (up - blankEnd > APART) blanks = tried = 0;
        if (blanks++ == 0) blankAt = up;
        blankEnd = up;
        tried |= 1 << k;
        long w = up - badAt[k];
        // 换上来的新的又坏，不算同一件事
        if (times[k] > 0 && w < SAME && u.at <= badAt[k]) return;
        if (w > FORGET) times[k] = 0;
        badAt[k] = up;
        until[k] = up + hold[k][Math.min(times[k]++, hold[k].length - 1)];
    }
}
