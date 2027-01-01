package com.cockpitlab.core.cam;

/**
 * 环视四路什么时候开、什么时候停、没成隔多久再试。这里只算不动手，时刻（毫秒）都由外面给，用假的钟就能试。
 *
 * 录像程序开一次、停一次、崩一次，都可能拖住安卓和仪表合用的显卡和编码器，整台车机跟着卡。所以：
 * 能不开就不开，能不停就不停；要动一次只动一路，动完歇一下；看着像硬件被拖住了，先停手；原厂在用摄像头的时候，什么也不动。
 * 没成的一直会再试，只是越来越稀，没有“试够了就算了”。
 *
 * 一次只办一件事：外面问 next()，照着做，做完报 begun、stopped，做不成报 failed、later、stuck 或者 away。
 */
final class AroundPlan {
    static final int N = 4;
    /** 没人看了再留多久；不用热着了、功能关了，再留多久 */
    static final long STAY = 600000, COOL = 3000;
    /** 开始以后多久还没有画面算没成；多久没有新的一张算停住了；多久算断了 */
    static final long FIRST = 8000, STILL = 1000, SILENT = 3000;
    /** 两次开始之间至少隔多久；上一路还没有画面，最多等它多久；停过、崩过以后歇多久；退出时来不及，歇得短一点 */
    static final long GAP = 2200, TURN = 4000, REST = 2500, HURRY = 1000;
    /** 没成的隔多久再试：有人等着看的，只是热着的。到头以后一直照最后一个来 */
    private static final int[] EAGER = {2500, 2500, 3000, 5000, 8000, 12000, 20000, 30000}, LAZY = {5000, 10000, 20000, 40000, 60000, 120000};
    /** 像是硬件被拖住了，停手多久；停不掉的那一路，隔多久再请它停一次 */
    private static final int[] HOLD = {25000, 50000, 100000, 180000}, DEAF = {30000, 60000, 120000, 300000};
    /** 两路在这么久里先后断了，算一起断的；接连几次开不成就停手：一路画面都没有的时候；别的路还好好的，又不只是一路开不成的时候 */
    private static final long JOINT = 3000;
    private static final int ALONE = 5, BESIDE = 6;
    /** 顺利播了这么久，前面没成的就不算了；这么久没再出事，停手的时间从头算 */
    private static final long STEADY = 10000, WELL = 480000;
    /** 原厂用完以后多久再动。半分钟里用了又用的（低速打转向，原厂每次都会弹），只是热着的等它消停 */
    static final long AFTER = 1500, CALM = 10000;
    private static final long OFTEN = 30000;
    private static final long NEVER = Long.MIN_VALUE / 4;

    static final class Job {
        /** 是开还是停 */
        final boolean start;
        final int i;
        Job(boolean start, int i) { this.start = start; this.i = i; }
        @Override public String toString() { return (start ? "开" : "停") + i; }
    }

    private static final class One {
        /** 有几个地方在看；打转向要用的，先热着 */
        int users;
        boolean warm;
        /** 已经叫它开始了；这一次来过画面；原厂用的时候断的，不怪它 */
        boolean on, alive, excused;
        /** 那边可能还有我们开的程序；可能还有我们的文件；正在停 */
        boolean runs, dirty, ending;
        /** 最近一次有人来看，是第几个来的。几处一起打开时是同一毫秒，记时刻分不出先后 */
        long joined;
        /** left、cooled 是什么时候没人看、不用热着的；录到 until 该换新的了，最晚到 gone 它自己也录完了；again 以前不去开它，off 以前不去停它 */
        long left = NEVER, cooled = NEVER, begun = NEVER, until, gone, seen, again, off;
        /** 连着几次没成；请了几次都停不掉 */
        int tries, deaf;
        String why;
        boolean wanted() { return users > 0 || warm; }
        boolean live(long t) { return on && alive && t - seen <= STILL; }
    }

    private final One[] all = new One[N];
    private long came;
    /** 最近开的是哪一路；最近断的是哪一路，什么时候 */
    private int last = -1, broke = -1;
    private long brokeAt = NEVER;
    /** 这以前不动：刚停过、崩过；硬件像是被拖住了；登录不进去 */
    private long hush = NEVER, pause = NEVER, door = NEVER;
    /** 什么时候开始停手的，这是第几次，为什么；是不是因为停不掉 */
    private long held = NEVER;
    private int holds;
    private String jam;
    private boolean jammed;
    /** 接连几次没开成，是哪几路；接连几次登录不进去 */
    private int fails, who, knocks;
    /** 原厂正在用；上次用完是什么时候；这一次离上次很近 */
    private boolean used, often;
    private long freed = NEVER;
    /** 没人看以后还留不留；要退出了 */
    private boolean stay = true, quit;

    AroundPlan() { for (int i = 0; i < N; i++) all[i] = new One(); }

    private static int of(int[] l, int n) { return l[Math.max(0, Math.min(l.length, n) - 1)]; }

    // ------------------------------------------------------------ 外面发生了什么

    /** 上次退出时没来得及停。t 以后一路一路去停，有人要看哪一路就先停哪一路；最晚到 gone 它们自己也录完了 */
    synchronized void leftover(long t, long gone) {
        for (One o : all) { o.runs = o.dirty = true; o.gone = gone; o.off = t; }
    }

    synchronized void join(int i, long t) {
        One o = all[i];
        // 刚有人要看，就不照热着的那样慢慢等。次数不清零：断了又连的手机，不能每次都算新来的
        if (!o.on) o.again = Math.min(o.again, t + (o.tries == 0 ? 0 : of(EAGER, Math.min(o.tries, 4))));
        if (o.deaf == 0) o.off = Math.min(o.off, t);
        o.users++;
        o.joined = ++came;
    }

    synchronized void leave(int i, long t) { if (--all[i].users == 0) all[i].left = t; }

    /** 人点了、转向灯亮了：没成的次数清零，马上再来。硬件被拖住的还是要歇，只是不超过头一次那么久 */
    synchronized void nudge(int i, long t) {
        One o = all[i];
        if (!o.on) { o.tries = 0; o.again = Math.min(o.again, t); o.off = Math.min(o.off, t); }
        pause = Math.min(pause, held + HOLD[0]);
        door = Math.min(door, t);
    }

    /** t 以前先别动 */
    synchronized void hush(long t) { hush = Math.max(hush, t); }

    /** 返回 false 表示本来就是这样 */
    synchronized boolean warm(int i, boolean on, long t) {
        One o = all[i];
        if (o.warm == on) return false;
        o.warm = on;
        if (!on) o.cooled = t;
        return true;
    }

    /** 用它的功能关了：没人看就不用再留一阵 */
    synchronized void drop(int i) { all[i].left = NEVER; }

    /** 没人看的那几路还留不留。全关了、熄火了就不留。返回 false 表示本来就是这样 */
    synchronized boolean stay(boolean on) { boolean was = stay; stay = on; return was != on; }

    /** 原厂开始用、用完了摄像头。它用着的时候断的都不算没成，用完从头来。返回 false 表示本来就是这样 */
    synchronized boolean factory(boolean on, long t) {
        if (used == on) return false;
        used = on;
        if (on) { often = t - freed < OFTEN; return true; }
        freed = t;
        hush(t + AFTER);
        fails = who = 0;
        if (!jammed) pause = NEVER;
        for (One o : all) {
            // 程序还在、画面停着的：等一等看它自己接不接得上
            if (o.on) { if (!o.live(t)) { o.excused = true; o.seen = t + AFTER - (o.alive ? SILENT : FIRST); } }
            else { o.tries = 0; o.again = t + (o.users == 0 && often ? CALM : AFTER); }
        }
        return true;
    }

    /** 车机睡了 ms 毫秒：钟走了，没有画面不怪谁 */
    synchronized void slept(long ms, long t) { for (One o : all) if (o.on) o.seen = Math.min(t, o.seen + ms); }

    /** 要退出了：谁也不看了，都停 */
    synchronized void quit() {
        for (One o : all) { o.users = 0; o.warm = false; o.left = o.cooled = NEVER; if (o.deaf == 0) o.off = NEVER; }
        quit = true;
        // 刚开的那一路，等它站稳了再停
        if (last >= 0 && all[last].on) hush(all[last].begun + HURRY);
    }

    /** 来画面了。返回 true 表示是开始以后、停住以后的头一张 */
    synchronized boolean heard(int i, long t) {
        One o = all[i];
        boolean still = t - o.seen > STILL;
        o.seen = t;
        // 当它断了，还没去停，它自己又好了：接着用
        if (!o.on && o.runs && !o.ending && !quit && o.wanted()) { o.on = true; o.alive = false; }
        if (!o.on || o.alive && !still) return false;
        o.alive = true;
        o.excused = false;
        o.why = null;
        fails = who = 0;
        return true;
    }

    /** 马上就要叫它开始：从这时候起，那边可能有我们的程序，最晚到 gone */
    synchronized void touch(int i, long gone) { One o = all[i]; o.runs = o.dirty = true; o.gone = gone; }

    /** 已经叫它开始了，最多录 life 毫秒 */
    synchronized void begun(int i, long t, long life) {
        One o = all[i];
        o.on = true;
        o.alive = o.excused = o.ending = false;
        o.begun = o.seen = t;
        o.until = t + life;
        touch(i, o.until + 60000);
        last = i;
    }

    /** 没能叫它开始 */
    synchronized void failed(int i, String why, long t) { miss(all[i], why, t); }

    /** 去看过了，它的程序自己没了：不用等够时间 */
    synchronized void gone(int i, String why, long t) {
        One o = all[i];
        o.runs = false;
        if (!o.on) return;
        hush(t + REST);
        broken(i, why, t);
    }

    /** 登录断了，程序跟着没了：不算它没成。也是被掐断的，歇一下再开 */
    synchronized void cut(int i, String why, long t) {
        One o = all[i];
        if (!o.on) return;
        o.on = o.runs = false;
        o.why = why;
        o.again = t;
        hush(t + REST);
    }

    /** 不等录满，该换新的接着录了 */
    synchronized void renew(int i, long t) { all[i].until = Math.min(all[i].until, t); }

    /** 这一路确实停了，那边的文件也删了。killed 是真的有程序被停掉 */
    synchronized void stopped(int i, long t, boolean killed) {
        One o = all[i];
        o.on = o.runs = o.dirty = o.ending = false;
        o.deaf = 0;
        if (!o.wanted()) o.alive = false;
        if (killed) hush(t + (quit ? HURRY : REST));
    }

    /** 请它停，它不停。放着，隔一阵再请；头一次多半是硬件被拖住了，别的路也先别动 */
    synchronized void stuck(int i, long t) {
        One o = all[i];
        o.on = o.ending = false;
        o.why = "旧的录像程序停不掉";
        if (o.deaf++ == 0) { hold("有一路录像程序停不掉", t); jammed = true; }
        o.off = t + of(DEAF, o.deaf);
    }

    /** 去停的时候出了别的岔子，过一会儿再去 */
    synchronized void later(int i, long t) { all[i].ending = false; all[i].off = t + 5000; }

    /** 登录不进去，哪一路都办不了。越等越久 */
    synchronized void away(long t) {
        for (One o : all) o.ending = false;
        door = t + of(EAGER, ++knocks);
    }

    /** 登录进去了 */
    synchronized void home() { knocks = 0; }

    // ------------------------------------------------------------ 坏了怎么办

    private static void miss(One o, String why, long t) {
        o.on = false;
        o.why = why;
        o.again = t + of(o.users > 0 ? EAGER : LAZY, ++o.tries);
    }

    /** 开着的一路坏了：没开成，或者播着播着断了 */
    private void broken(int i, String why, long t) {
        One o = all[i];
        // 原厂用着的时候断的，不算它没成，也不算硬件的毛病
        if (used || o.excused) { o.on = o.excused = false; o.why = why; o.again = t; return; }
        miss(o, why, t);
        if (!o.alive) {
            who |= 1 << i;
            boolean much = living(t) ? ++fails >= BESIDE && Integer.bitCount(who) > 1 : ++fails >= ALONE;
            if (much) { hold("接连 " + fails + " 次没开成", t); fails /= 2; }
            return;
        }
        // 本来播得好好的，头一次马上再开
        if (o.tries == 1) o.again = t;
        boolean both = broke != i && t - brokeAt < JOINT && t - freed > 2 * JOINT;
        broke = i;
        brokeAt = t;
        if (both) hold("几路画面一起断了", t);
    }

    private void hold(String why, long t) {
        // 已经歇着了，不再往上加
        if (t < pause) return;
        if (t - held > WELL) holds = 0;
        held = t;
        pause = t + of(HOLD, ++holds);
        jam = why + "，像是显卡和编码器被拖住了。先停手 " + (pause - t) / 1000 + " 秒，不开也不停";
        jammed = false;
    }

    private boolean living(long t) { for (One o : all) if (o.live(t)) return true; return false; }

    // ------------------------------------------------------------ 该做什么

    /** 现在该办哪件事，没有就是 null */
    synchronized Job next(long t) {
        for (int i = 0; i < N; i++) look(i, t);
        if (t < hush || t < door || !quit && (used || t < pause || opening(t))) return null;
        int i = first(t);
        if (i == WAIT) return null;
        // 旧的还在那边，先停掉它，歇一下再开
        if (i >= 0) return all[i].runs ? stop(i) : new Job(true, i);
        for (i = 0; i < N; i++) if (over(all[i], t)) return stop(i);
        // 快录满了，停掉换新的接着录，一次换一路。不算没成
        for (i = 0; i < N; i++) if (due(all[i], t)) { all[i].on = false; all[i].again = t; return stop(i); }
        return null;
    }

    private Job stop(int i) { all[i].ending = true; return new Job(false, i); }

    private void look(int i, long t) {
        One o = all[i];
        if (o.dirty && !o.on && t >= o.gone) { o.dirty = o.runs = false; o.deaf = 0; }
        if (!o.on) return;
        if (o.live(t) && t - o.begun > STEADY) o.tries = 0;
        if (!used && t - o.seen > (o.alive ? SILENT : FIRST)) broken(i, o.alive ? "画面断了" : "请它录了，但没有画面过来", t);
    }

    /** 上一路刚开，还没站稳。一起开会互相抢 */
    private boolean opening(long t) { return last >= 0 && all[last].on && t - all[last].begun < (all[last].alive ? GAP : TURN); }

    private static final int NONE = -1, WAIT = -2;

    /** 该开哪一路，没有是 NONE。有人等着看的马上要再试，热着的就先让一让，是 WAIT */
    private int first(long t) {
        int best = NONE;
        boolean soon = false;
        for (int i = 0; i < N; i++) {
            One o = all[i];
            if (o.on || !o.wanted()) continue;
            long from = o.runs ? o.off : o.again;
            if (t < from) soon |= o.users > 0 && from - t < GAP;
            else if (best < 0 || ahead(o, all[best])) best = i;
        }
        return soon && (best < 0 || all[best].users == 0) ? WAIT : best;
    }

    /** a 是不是该排在 b 前面：有人等着看的先开；没成的次数少的先开，不然两路老开不成的轮流占着，别的一直轮不上；再就是最近才有人要看的先开 */
    private static boolean ahead(One a, One b) {
        if (a.users > 0 != b.users > 0) return a.users > 0;
        return a.tries != b.tries ? a.tries < b.tries : a.users > 0 && a.joined > b.joined;
    }

    private boolean over(One o, long t) {
        if (o.wanted() || t < o.off) return false;
        return o.on ? t - o.left > (stay ? STAY : COOL) && t - o.cooled > COOL : o.dirty;
    }

    /** 没人看的早一点换，免得正看着时断一下 */
    private static boolean due(One o, long t) {
        return o.live(t) && t >= o.off && t >= o.until - (o.users > 0 ? 30000 : Math.min((o.until - o.begun) / 5, 1200000));
    }

    // ------------------------------------------------------------ 现在怎么样

    synchronized boolean on(int i) { return all[i].on; }
    /** 正有画面。停住不动的不算 */
    synchronized boolean alive(int i, long t) { return all[i].live(t); }
    /** 最近这一次来过画面，后来断了也算 */
    synchronized boolean came(int i) { return all[i].alive; }
    synchronized boolean wanted(int i) { return all[i].wanted(); }
    /** 多久没有动静了：从开始，或者最近一张算起 */
    synchronized long quiet(int i, long t) { return t - all[i].seen; }
    synchronized int users(int i) { return all[i].users; }
    synchronized String why(int i) { return all[i].why; }
    synchronized int tries(int i) { return all[i].tries; }
    /** 原厂正在用摄像头 */
    synchronized boolean used() { return used; }
    /** 正在停手，为什么；没有是 null */
    synchronized String held(long t) { return t < pause && !quit ? jam : null; }

    /** t 以前没有哪一路要动，可以做点不着急的事 */
    synchronized boolean free(long t) {
        if (used) return false;
        long from = Math.max(Math.max(hush, pause), Math.max(door, last < 0 ? NEVER : all[last].begun + GAP));
        for (One o : all) if (!o.on && o.wanted() && Math.max(from, o.runs ? o.off : o.again) < t) return false;
        return true;
    }

    /** 该开的都有画面，没有要办的：可以看得稀一点 */
    synchronized boolean easy(long t) {
        for (One o : all) if (o.wanted() ? !o.live(t) : o.dirty && !o.on) return false;
        return true;
    }

    /** 那边可能还有我们开的程序、留下的文件 */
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
