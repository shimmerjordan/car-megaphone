package com.cockpitlab.core.cam;

/**
 * 环视四路什么时候开、什么时候停、没成隔多久再试。这里只算不动手，时刻（毫秒）都由外面给，用假的钟就能试。
 *
 * 一次只办一件事：外面问 next()，照着做，做完报 begun、failed 或者 stopped。
 */
final class AroundPlan {
    static final int N = 4, ALL = (1 << N) - 1;
    /** 没人看了再留多久；叫它开始以后多久还没画面算没成；画面断了多久算停了；两路之间隔多久。后三个照同款车上跑通过的来 */
    static final long LINGER = 20000, FIRST = 8000, SILENT = 5000, GAP = 2200;
    /** 隔多久再试，每次翻倍；顺利播了这么久，前面没成的几次就不算了 */
    private static final long AGAIN = 4000, LONGEST = 60000, STEADY = 10000;
    /** 没人看、只是先热着的，试这么多次不成就不试了 */
    private static final int ENOUGH = 5;

    static final class Job {
        /** 是开（只有一路）还是停（可以好几路一起） */
        final boolean start;
        final int which;
        Job(boolean start, int which) { this.start = start; this.which = which; }
        int one() { return Integer.numberOfTrailingZeros(which); }
        @Override public String toString() { return (start ? "开" : "停") + Integer.toBinaryString(which); }
    }

    private static final class One {
        /** 有几个地方在看；打转向要用的，先热着 */
        int users;
        boolean warm;
        /** 已经叫它开始了；这一次来过画面；那边可能还有我们开的程序没停 */
        boolean on, alive, dirty;
        long joined, left, begun, until, seen, again, gone;
        int tries;
        String why;
        boolean wanted() { return users > 0 || warm && tries < ENOUGH; }
    }

    private final One[] all = new One[N];
    /** 最近开的是哪一路 */
    private int last = -1;
    private long stopAt;
    private int stops;

    AroundPlan() { for (int i = 0; i < N; i++) all[i] = new One(); }

    // ------------------------------------------------------------ 外面发生了什么

    /** 上次退出时没来得及停。t 以后去看一眼，最晚到 gone 它们自己也录完了 */
    synchronized void leftover(long t, long gone) {
        for (One o : all) { o.dirty = true; o.gone = gone; }
        stopAt = t;
    }

    synchronized void join(int i, long t) {
        One o = all[i];
        o.users++;
        // 刚有人要看，就不接着等了。不过才没成过的，还是隔一会儿。别只看是不是头一个：刚关掉又打开时，前一个还没来得及走
        if (!o.on && o.again - t > AGAIN) o.again = Math.max(t, o.again - wait(o.tries) + AGAIN);
        o.joined = t;
    }

    synchronized void leave(int i, long t) { if (--all[i].users == 0) all[i].left = t; }

    /** 返回 false 表示本来就是这样 */
    synchronized boolean warm(int i, boolean on, long t) {
        One o = all[i];
        if (o.warm == on) return false;
        o.warm = on;
        if (on) { if (!o.on && o.users == 0) o.tries = 0; } else if (o.users == 0) o.left = t;
        return true;
    }

    /** 要退出了：谁也不看了，马上都停 */
    synchronized void quit() {
        for (One o : all) { o.users = 0; o.warm = false; o.left = Long.MIN_VALUE / 2; }
        stopAt = 0;
    }

    /** 来画面了。返回 true 表示是这一次的头一张 */
    synchronized boolean heard(int i, long t) {
        One o = all[i];
        o.seen = t;
        if (!o.on || o.alive) return false;
        o.alive = true;
        o.why = null;
        return true;
    }

    /** 已经叫它开始了，最多录 life 毫秒 */
    synchronized void begun(int i, long t, long life) {
        One o = all[i];
        o.on = o.dirty = true;
        o.alive = false;
        o.begun = o.seen = t;
        o.until = t + life;
        o.gone = o.until + 60000;
        last = i;
    }

    synchronized void failed(int i, String why, long t) {
        One o = all[i];
        o.on = false;
        o.why = why;
        o.again = t + wait(++o.tries);
    }

    /** 去看过了，它的程序已经没了：不用等够时间 */
    synchronized void gone(int i, String why, long t) { if (all[i].on) miss(all[i], why, t); }

    /** 不等录满，马上换新的接着录 */
    synchronized void renew(int i, long t) { if (all[i].on) { all[i].on = false; all[i].again = t; } }

    /** 这几路确实停了，那边的文件也删了 */
    synchronized void stopped(int which) {
        for (int i = 0; i < N; i++) if ((which >> i & 1) != 0) { all[i].dirty = all[i].on = false; }
        stops = 0;
    }

    /** 去停没停成 */
    synchronized void stuck(long t) { stopAt = t + wait(++stops); }

    private static long wait(int tries) { return tries < 1 ? 0 : Math.min(LONGEST, AGAIN << Math.min(10, tries - 1)); }

    // ------------------------------------------------------------ 该做什么

    /** 现在该办哪件事，没有就是 null */
    synchronized Job next(long t) {
        for (int i = 0; i < N; i++) look(all[i], t);
        int i = first(t);
        if (i >= 0) return new Job(true, 1 << i);
        if (soon()) return null;
        int m = 0;
        for (i = 0; i < N; i++) if (over(all[i], t)) m |= 1 << i;
        return m == 0 || t < stopAt ? null : new Job(false, m);
    }

    private void look(One o, long t) {
        if (o.dirty && !o.on && t >= o.gone) o.dirty = false;
        if (!o.on) return;
        if (o.alive && t - o.begun > STEADY && t - o.seen < 1000) o.tries = 0;
        if (!o.alive && t - o.begun > FIRST) miss(o, "请它录了，但没有画面过来", t);
        else if (o.alive && t - o.seen > SILENT) miss(o, "画面断了", t);
        // 快录满了，换新的接着录。没人看的时候早一点换，免得正看着时断一下
        else if (o.wanted() && t >= (o.users == 0 ? o.begun + (o.until - o.begun) / 2 : o.until - 60000)) { o.on = false; o.again = t; }
    }

    private static void miss(One o, String why, long t) {
        o.on = false;
        o.why = why;
        o.tries++;
        // 本来播得好好的，马上再开
        o.again = t + (o.tries == 1 && o.alive ? 0 : wait(o.tries));
    }

    /** 最近才有人要看的先开，只是热着的排后面。上一路刚开，先等等，一起开会互相抢 */
    private int first(long t) {
        if (last >= 0 && t - all[last].begun < GAP) return -1;
        int best = -1;
        for (int i = 0; i < N; i++) {
            One o = all[i];
            if (o.on || !o.wanted() || t < o.again) continue;
            if (best < 0 || rank(o) > rank(all[best])) best = i;
        }
        return best;
    }

    private static long rank(One o) { return o.users > 0 ? o.joined + 1 : 0; }

    /** 有一路马上要开，正等着上一路 */
    private boolean soon() {
        if (last < 0) return false;
        for (One o : all) if (!o.on && o.wanted() && o.again <= all[last].begun + GAP) return true;
        return false;
    }

    private static boolean over(One o, long t) {
        if (o.on) return !o.wanted() && t - o.left > LINGER;
        // 一会儿就要重开的不用专门去停，开之前会先停掉旧的
        return o.dirty && !(o.wanted() && o.again - t < 1500);
    }

    // ------------------------------------------------------------ 现在怎么样

    synchronized boolean on(int i) { return all[i].on; }
    synchronized boolean alive(int i) { return all[i].on && all[i].alive; }
    /** 最近这一次来过画面，后来断了也算 */
    synchronized boolean came(int i) { return all[i].alive; }
    synchronized boolean wanted(int i) { return all[i].wanted(); }
    /** 多久没有动静了：从开始，或者最近一张算起 */
    synchronized long quiet(int i, long t) { return t - all[i].seen; }
    synchronized int users(int i) { return all[i].users; }
    synchronized String why(int i) { return all[i].why; }
    synchronized int tries(int i) { return all[i].tries; }

    /** t 以前没有哪一路要开，可以做点不着急的事 */
    synchronized boolean free(long t) {
        long from = last < 0 ? 0 : all[last].begun + GAP;
        for (One o : all) if (!o.on && o.wanted() && Math.max(from, o.again) < t) return false;
        return true;
    }

    /** 那边可能还有我们开的程序 */
    synchronized boolean dirty() {
        for (One o : all) if (o.dirty || o.on) return true;
        return false;
    }

    /** 有事要盯着：开着、要开、要停 */
    synchronized boolean busy() {
        for (One o : all) if (o.dirty || o.on || o.wanted()) return true;
        return false;
    }
}
