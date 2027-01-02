package com.cockpitlab.core.cam;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 环视四路什么时候开、什么时候停、没成隔多久再试。这里只算不动手，时刻（毫秒）都由外面给，用假的钟就能试。
 *
 * 车自带的录像程序有几样脾气，都是实车上见过的：
 *   最早开的那一路一停，别的几路过一秒就全停住，程序还在。这时候又去开新的，以后哪一路都开不成，要重启车机。
 *   所以最早开的总是最后才停，要换它就几路一起换；有停住的还在那边，就不开新的。
 *   十次里有三次一开就崩。
 *   车上的摄像头服务只给我们四个位子。程序没了，崩的也好、请它停的也好，它十五秒以后才发现，这期间位子还占着。
 *   占满了又去开，一声不响就退，有时候还连累好好的几路停住。所以在跑的加上刚没的满了四个，就等位子空出来。
 *   那边一路也没在跑、刚没的还占着位子，这时候去开，整台车机可能卡住十几秒，视频硬件也可能坏掉，要重启车机才好。所以等位子都空出来。
 *
 * 开一次、停一次，都可能拖住安卓和仪表合用的显卡和编码器。所以能不开就不开，能不停就不停；要动一次只动一路，动完歇一下；
 * 看着像硬件被拖住了，先停手；原厂在用摄像头的时候，什么也不动。
 * 没成的一直会再试，只是越来越稀，没有“试够了就算了”。
 *
 * 一次只办一件事：外面问 next()，照着做，做完报 found、begun、stopped，做不成报 failed、later、stuck 或者 away。
 */
final class AroundPlan {
    static final int N = 4;
    static final String LOST = "画面断了";
    /** 没人看了再留多久；不用热着了、功能关了，再留多久 */
    static final long STAY = 600000, COOL = 3000;
    /** 开始以后多久还没有画面算没成；多久没有新的一张算停住了；多久算断了 */
    static final long FIRST = 8000, STILL = 1000, SILENT = 3000;
    /** 画面 33 毫秒一张，这么久没有来，多半是停住了 */
    private static final long HICCUP = 300;
    /** 两次开始之间至少隔多久；上一路还没有画面，最多等它多久，头一路要等到有画面；停过、崩过以后歇多久；退出时来不及，歇得短一点 */
    static final long GAP = 2200, TURN = 4000, REST = 2500, HURRY = 1000;
    /** 我们一共有几个位子；程序没了多久，它的位子才空出来。实车上 15.2 秒 */
    private static final int PLACES = 4;
    static final long EMPTY = 17500;
    /** 没成的隔多久再试：有人等着看的，只是热着的。到头以后一直照最后一个来 */
    private static final int[] EAGER = {2500, 2500, 3000, 5000, 8000, 12000, 20000, 30000}, LAZY = {5000, 10000, 20000, 40000, 60000, 120000};
    /** 像是硬件被拖住了，停手多久；停不掉的那一路，隔多久再请它停一次 */
    private static final int[] HOLD = {25000, 50000, 100000, 180000}, DEAF = {25000, 60000, 120000, 300000};
    /** 两路在这么久里先后断了，算一起断的；接连几次开不成就停手：一路画面都没有的时候；别的路还好好的，又不只是一路开不成的时候 */
    private static final long JOINT = 3000;
    private static final int ALONE = 5, BESIDE = 6;
    /** 顺利播了这么久，前面没成的就不算了；这么久没再出事，停手的时间从头算 */
    private static final long STEADY = 10000, WELL = 480000;
    /** 原厂用完以后多久再动；画面停着的，等它自己接上等多久。半分钟里用了又用的（低速打转向，原厂每次都会弹），只是热着的等它消停 */
    static final long AFTER = 1500, BACK = 4000, CALM = 10000;
    private static final long OFTEN = 30000;
    /** 最早开的那一路坏了，别的几路正有人看着：忍多久才几路一起重开，两次之间至少隔多久 */
    private static final long BEAR = 20000, RARE = 300000;
    /** 一声不响就退，接连这么多次、这么久，就是再试也没用了 */
    private static final int DUMB = 5;
    private static final long DEAD = 30000;
    private static final long NEVER = Long.MIN_VALUE / 4;

    static final class Job {
        /** 看看那边谁在跑；开一路；停一路 */
        static final int LOOK = 0, START = 1, STOP = 2;
        final int what, i;
        Job(int what, int i) { this.what = what; this.i = i; }
        @Override public String toString() { return what == LOOK ? "看" : (what == START ? "开" : "停") + i; }
    }

    private static final class One {
        /** 有几个地方在看；打转向要用的，先热着 */
        int users;
        boolean warm;
        /** 已经叫它开始了；这一次来过画面；原厂用的时候断的，不怪它 */
        boolean on, alive, excused;
        /** 那边可能还有我们开的程序；可能还有我们的文件；正在停 */
        boolean runs, dirty, ending;
        /** 那边在跑的，是第几个开的 */
        int no;
        /** 最近一次有人来看是什么时候 */
        long asked = NEVER;
        /** left、cooled 是什么时候没人看、不用热着的；录到 until 该换新的了，最晚到 gone 它自己也录完了；again 以前不去开它，off 以前不去停它 */
        long left = NEVER, cooled = NEVER, begun = NEVER, until, gone, seen, again, off;
        /** 停不掉的，再去看它是不是自己没了，不早于这时候 */
        long peek = NEVER;
        /** 什么时候坏的 */
        long lost = NEVER;
        /** 连着几次没成；请了几次都停不掉 */
        int tries, deaf;
        String why;
        boolean wanted() { return users > 0 || warm; }
        boolean live(long t) { return on && alive && !excused && t - seen <= STILL; }
        /** 程序在那边跑着。请它停不理、画面也没有的，当它不在 */
        boolean there() { return runs && (deaf == 0 || on); }
        /** 程序还在，画面没了：停住了的，上次留下的；其中请它停也不理的 */
        boolean sick() { return there() && !on; }
        boolean stone() { return runs && !there(); }
    }

    private final One[] all = new One[N];
    /** 开过几次了；最近开的是哪一路；最近断的是哪一路，什么时候 */
    private int opened, last = -1, broke = -1;
    private long brokeAt = NEVER;
    /** 这以前不动：刚停过、崩过；硬件像是被拖住了；登录不进去 */
    private long hush = NEVER, pause = NEVER, door = NEVER;
    /** 刚没了的程序：第几个开的，什么时候没的。负的是不知道哪一个 */
    private final Map<Integer, Long> ends = new HashMap<Integer, Long>();
    /** 几路要一起重开，正在一路一路停；有几路停住过，要都停掉再开；上次是什么时候这样做的 */
    private boolean anew, tired;
    private long redone = NEVER;
    /** 那边可能有上次留下的，还没看清是哪几路、谁先开的；没人要看的话到 tidy 再去。near 是这次开机以来留下的 */
    private boolean unsure, near;
    private long tidy;
    /** 什么时候开始停手的，这是第几次，为什么；是不是因为停不掉 */
    private long held = NEVER;
    private int holds;
    private String jam;
    private boolean jammed;
    /** 接连几次没开成，是哪几路；接连几次一声不响就退，从什么时候起；接连几次登录不进去 */
    private int fails, who, mute, knocks;
    private long muteAt;
    /** 原厂正在用；上次用完是什么时候；这一次离上次很近 */
    private boolean used, often;
    private long freed = NEVER;
    /** 没人看以后还留不留；要退出了 */
    private boolean stay = true, quit;

    AroundPlan() { for (int i = 0; i < N; i++) all[i] = new One(); }

    private static int of(int[] l, int n) { return l[Math.max(0, Math.min(l.length, n) - 1)]; }

    // ------------------------------------------------------------ 外面发生了什么

    /** 上次退出时没来得及停。t 以后去收拾，有人要看就马上去；最晚到 gone 它们自己也录完了。near 是这次开机以来的事，不是开机之前的 */
    synchronized void leftover(long t, long gone, boolean near) {
        for (One o : all) { o.dirty = true; o.gone = gone; }
        tidy = t;
        unsure = true;
        this.near = near;
    }

    /** 那边有想不到的：去看清楚再说 */
    synchronized void doubt(long gone) { leftover(NEVER, gone, false); }

    /** 上一个进程开的，可能是 t 才没的：四个位子都当还占着 */
    synchronized void full(long t) { for (int i = 1; i <= PLACES; i++) ends.put(-i, t); }

    /** 它没了，位子还要占一阵 */
    private void ended(One o, long t) {
        for (Iterator<Long> i = ends.values().iterator(); i.hasNext(); ) if (t - i.next() > EMPTY) i.remove();
        Long was = ends.get(o.no);
        ends.put(o.no, was == null ? t : Math.max(was, t));
    }

    /** 看清楚了，那边在跑的是这几路，先开的在前 */
    synchronized void found(List<Integer> l, long t) {
        // 本来在跑、现在不在了的，不知道什么时候没的，当刚没
        for (int i = 0; i < N; i++) {
            One o = all[i];
            if (o.on) continue;
            if (!l.contains(i)) { if (o.runs) ended(o, t); else if (unsure && near) ends.put(-1 - i, t); }
            o.runs = false;
        }
        unsure = false;
        for (int i : l) { One o = all[i]; o.runs = o.dirty = true; o.no = ++opened; }
        for (One o : all) if (!o.runs && o.deaf > 0) { o.deaf = 0; o.off = NEVER; }
    }

    synchronized void join(int i, long t) {
        One o = all[i];
        // 刚有人要看，就不照热着的那样慢慢等。次数不清零：断了又连的手机，不能每次都算新来的
        if (!o.on) o.again = Math.min(o.again, t + (o.tries == 0 ? 0 : of(EAGER, Math.min(o.tries, 4))));
        if (o.deaf == 0) o.off = Math.min(o.off, t);
        o.users++;
        o.asked = t;
    }

    synchronized void leave(int i, long t) { if (--all[i].users == 0) all[i].left = t; }

    /** 人点了、转向灯亮了：没成的次数清零，马上再来。崩了的、硬件被拖住的还是要歇，只是不超过头一次那么久 */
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
            if (o.on) { if (!o.live(t)) { o.excused = true; o.seen = t + BACK - (o.alive ? SILENT : FIRST); } }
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
        boolean still = o.excused || t - o.seen > STILL;
        o.seen = t;
        // 当它断了，还没去停，它自己又好了：接着用
        if (!o.on && o.runs && !o.ending && !quit && o.wanted()) { o.on = true; o.alive = false; }
        if (!o.on || o.alive && !still) return false;
        o.alive = true;
        o.excused = false;
        o.why = null;
        fails = who = mute = 0;
        return true;
    }

    /** 那边有这一路的文件了，程序还没开。最晚到 gone 就不用管了 */
    synchronized void soil(int i, long gone) { all[i].dirty = true; all[i].gone = gone; }

    /** 准备好了，真要开的那一下再看一眼：这一会儿里，原厂可能刚开始用，看的人可能走了，开着的哪一路可能刚停住 */
    synchronized boolean ready(int i, long t) {
        for (One o : all) if (o.on && (o.excused || o.alive && t - o.seen > HICCUP)) return false;
        return !used && !quit && all[i].wanted() && t >= room();
    }

    /** 马上就要叫它开始：从这时候起，那边可能有我们的程序，最晚到 gone */
    synchronized void touch(int i, long gone) {
        One o = all[i];
        if (!o.runs) o.no = ++opened;
        o.runs = true;
        soil(i, gone);
    }

    /** 已经叫它开始了，最多录 life 毫秒 */
    synchronized void begun(int i, long t, long life) {
        One o = all[i];
        o.on = true;
        o.alive = o.excused = o.ending = false;
        o.begun = o.seen = t;
        o.until = t + life;
        // 停不掉的是上一个，不是它
        o.deaf = 0;
        tired = false;
        o.off = NEVER;
        touch(i, o.until + 60000);
        last = i;
    }

    /** 没能叫它开始 */
    synchronized void failed(int i, String why, long t) { miss(all[i], why, t); }

    /** 去看过了，它的程序自己没了：不用等够时间。sent 是它这一次发过东西。一开就崩的总是发了两个包，一声不响就退的什么也没有 */
    synchronized void gone(int i, boolean sent, String why, long t) {
        One o = all[i];
        o.runs = false;
        if (!o.on) return;
        if (sent || used) mute = 0; else if (mute++ == 0) muteAt = t;
        if (sent) ended(o, t);
        // 别的路好好的，它一声不响就退：有我们不知道的占着位子。等位子空出来，不要试一次连累别的一次
        else if (!used && living(t)) ends.put(-1, t);
        hush(t + REST);
        broken(i, why, t);
    }

    /** 看它留下的话，这一路是 t 崩的。好好退出的不占位子 */
    synchronized void crashed(int i, long t) { ended(all[i], t); }

    /** 登录断了，程序跟着没了：不算它没成。也是被掐断的，歇一下再开 */
    synchronized void cut(int i, String why, long t) {
        One o = all[i];
        if (!o.on) return;
        o.on = o.runs = false;
        o.why = why;
        o.again = t;
        ended(o, t);
        hush(t + REST);
    }

    /** 不等录满，该换新的接着录了 */
    synchronized void renew(int i, long t) { all[i].until = Math.min(all[i].until, t); }

    /** 这一路确实停了，那边的文件也删了。killed 是真的有程序被停掉 */
    synchronized void stopped(int i, long t, boolean killed) {
        One o = all[i];
        // 去停的时候已经没了的，不知道什么时候没的，当刚没
        if (o.runs) ended(o, t);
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

    /** 去停、去看的时候出了别的岔子，过一会儿再去 */
    synchronized void later(int i, long t) {
        if (i < 0) { hush(t + 5000); return; }
        all[i].ending = false;
        all[i].off = t + 5000;
    }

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
        o.lost = t;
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
    /** 有人正看着画面 */
    private boolean watched(long t) { for (One o : all) if (o.live(t) && o.users > 0) return true; return false; }

    // ------------------------------------------------------------ 该做什么

    /** 那边有几路在跑 */
    private int count() { int n = 0; for (One o : all) if (o.there()) n++; return n; }

    /** 在跑的里最早开的是哪一路，没有是 -1 */
    private int oldest() {
        int a = -1;
        for (int i = 0; i < N; i++) if (all[i].there() && (a < 0 || all[i].no < all[a].no)) a = i;
        return a;
    }

    /** 在跑的里最后开的是哪一路，sick 是只看停住了的，没有是 -1 */
    private int newest(boolean sick) {
        int a = -1;
        for (int i = 0; i < N; i++) if ((sick ? all[i].sick() : all[i].there()) && (a < 0 || all[i].no > all[a].no)) a = i;
        return a;
    }

    /** 现在该办哪件事，没有就是 null */
    synchronized Job next(long t) {
        for (int i = 0; i < N; i++) look(i, t);
        if (unsure && !dirty()) unsure = false;
        if (t < hush || t < door || !quit && (used || t < pause || opening(t))) return null;
        if (unsure) return quit || t >= tidy || waited() ? new Job(Job.LOOK, -1) : null;
        int old = oldest(), n = count(), bad = newest(true), i;
        if (bad >= 0 && !anew) {
            One o = all[bad];
            if (bad != old || n == 1) { if (t >= o.off) return stop(bad, t); }
            // 只有最早开的那一路停住了：它不能先停，要它回来就得几路一起重开。有人正看着别的，先忍一忍
            else if (t >= o.again && (!watched(t) || t - o.lost > BEAR && t - redone > RARE)) { anew = tired = true; redone = t; }
        }
        // 快录满的是最早开的那一路，也一样
        if (!anew && !quit && n > 1 && due(old, t, watched(t))) anew = true;
        if (anew && n > 0) { i = newest(false); return t < all[i].off ? null : stop(i, t); }
        anew = false;
        // 停不掉的，隔一阵再请它停一次。它要是比别的开得早，得等别的都停了，先只看它是不是自己没了
        for (i = 0; i < N; i++) {
            One o = all[i];
            if (!o.stone() || t < call(o, old)) continue;
            if (old < 0 || o.no > all[old].no) return stop(i, t);
            o.peek = t + of(DEAF, o.deaf);
            return new Job(Job.LOOK, i);
        }
        if (bad < 0 && !quit && !halted(t)) {
            i = first(t);
            if (i == WAIT) return null;
            if (i >= 0) return new Job(Job.START, i);
        }
        i = spare(old, n, t);
        if (i >= 0) return stop(i, t);
        // 快录满了，停掉换新的接着录，一次换一路。不算没成
        for (i = 0; i < N; i++) if ((i != old || n == 1) && due(i, t, all[i].users > 0)) return stop(i, t);
        return null;
    }

    /** 停不掉的那一路，什么时候再去请它停，或者看它一眼 */
    private long call(One o, int old) { return old < 0 || o.no > all[old].no ? o.off : Math.max(o.off, o.peek); }

    private Job stop(int i, long t) {
        One o = all[i];
        if (o.on) { o.on = false; o.why = null; o.again = t; }
        o.ending = true;
        return new Job(Job.STOP, i);
    }

    private void look(int i, long t) {
        One o = all[i];
        if (o.dirty && !o.on && t >= o.gone) { o.dirty = o.runs = false; o.deaf = 0; }
        if (!o.on) return;
        if (o.live(t) && t - o.begun > STEADY) o.tries = 0;
        if (used || t - o.seen <= (o.alive ? SILENT : FIRST)) return;
        broken(i, o.alive ? LOST : "请它录了，但没有画面过来", t);
        // 停住的不止一路
        for (int k = 0; k < N; k++) if (k != i && all[k].sick()) tired = true;
    }

    /** 上一路刚开，还没站稳。一起开会互相抢；头一路没站稳就开第二路，它要是坏了，第二路也得跟着重来 */
    private boolean opening(long t) {
        if (last < 0 || !all[last].on) return false;
        long ms = t - all[last].begun;
        return all[last].alive ? ms < GAP : ms < TURN || count() == 1;
    }

    /** 有哪一路本来有画面，刚停住；原厂用完了，正等它接上：还不知道是不是坏了，先别开新的 */
    private boolean halted(long t) { for (One o : all) if (o.on && (o.excused || o.alive && !o.live(t))) return true; return false; }

    private static final int NONE = -1, WAIT = -2;

    /** 有人要，还没开着 */
    private boolean waited() { for (One o : all) if (o.wanted() && !o.on) return true; return false; }

    /** 什么时候有位子开新的。停不掉的也占着一个；那边一路好的也没有，就等刚没的都空出来 */
    private long room() {
        int n = 0;
        for (One o : all) if (o.runs) n++;
        // 除了要开的这一路，还容得下几个没空出来的
        int may = count() == 0 ? 0 : Math.max(0, PLACES - 1 - n);
        if (ends.size() <= may) return NEVER;
        Object[] a = ends.values().toArray();
        Arrays.sort(a);
        return (Long) a[a.length - 1 - may] + EMPTY;
    }

    /** 什么时候才能开它 */
    private long from(One o) { return Math.max(o.again, room()); }

    /** 该开哪一路，没有是 NONE。有人等着看的马上要再试，热着的就先让一让，是 WAIT */
    private int first(long t) {
        int best = NONE;
        boolean soon = false;
        for (int i = N - 1; i >= 0; i--) {
            One o = all[i];
            if (o.on || o.runs || !o.wanted()) continue;
            if (t < from(o)) soon |= o.users > 0 && from(o) - t < GAP;
            else if (best < 0 || ahead(o, all[best])) best = i;
        }
        return soon && (best < 0 || all[best].users == 0) ? WAIT : best;
    }

    /**
     * a 是不是该排在 b 前面：有人等着看的先开；没成的次数少的先开，不然两路老开不成的轮流占着，别的一直轮不上；
     * 再就是最近才有人要看的先开。一起要的从后面那一路开起：实车上它崩得最少，有一路站稳了，别的再崩也拖不住整台车机
     */
    private static boolean ahead(One a, One b) {
        if (a.users > 0 != b.users > 0) return a.users > 0;
        return a.tries != b.tries ? a.tries < b.tries : a.users > 0 && a.asked - b.asked > 1000;
    }

    /** 没人要的里面该停哪一路，后开的先停。最早开的那一路要等别的都停了 */
    private int spare(int old, int n, long t) {
        int a = NONE;
        for (int i = 0; i < N; i++) {
            One o = all[i];
            if (o.wanted() || t < o.off || i == old && n > 1) continue;
            if (o.on ? t - o.left <= (stay ? STAY : COOL) || t - o.cooled <= COOL : o.runs || !o.dirty) continue;
            if (a < 0 || o.no > all[a].no) a = i;
        }
        return a;
    }

    /** 快录满了。没人看的早一点换，免得正看着时断一下 */
    private boolean due(int i, long t, boolean seen) {
        One o = all[i];
        return o.live(t) && t >= o.off && t >= o.until - (seen ? 30000 : Math.min((o.until - o.begun) / 5, 1200000));
    }

    // ------------------------------------------------------------ 现在怎么样

    synchronized boolean on(int i) { return all[i].on; }
    /** 正有画面。停住不动的不算 */
    synchronized boolean alive(int i, long t) { return all[i].live(t); }
    /** 最近这一次来过画面，后来断了也算 */
    synchronized boolean came(int i) { return all[i].alive; }
    synchronized boolean wanted(int i) { return all[i].wanted(); }
    /** 那边可能有我们开的这一路 */
    synchronized boolean runs(int i) { return all[i].runs; }
    /** 有没有哪一路在跑；最近一次没了的是什么时候，没有是很久以前 */
    synchronized boolean running() { for (One o : all) if (o.runs) return true; return false; }
    synchronized long lastEnd() { long t = NEVER; for (long x : ends.values()) t = Math.max(t, x); return t; }
    /** 多久没有动静了：从开始，或者最近一张算起 */
    synchronized long quiet(int i, long t) { return t - all[i].seen; }
    synchronized int users(int i) { return all[i].users; }
    synchronized String why(int i) { return all[i].why; }
    synchronized int tries(int i) { return all[i].tries; }
    /** 原厂正在用摄像头 */
    synchronized boolean used() { return used; }
    /** 正在停手，为什么；没有是 null */
    synchronized String held(long t) { return t < pause && !quit ? jam : null; }
    /** 停住的不止一路，正在一路一路停掉、歇着，要一起重开 */
    synchronized boolean anew() { return anew || tired; }
    /** 位子还没空出来，要等一会儿才能开新的 */
    synchronized boolean crowded(long t) { return t < room(); }
    /** 录像程序再也起不来了，只有重启车机 */
    synchronized boolean dead(long t) { return mute >= DUMB && t - muteAt > DEAD && !living(t); }

    /** t 以前没有哪一路要动，可以做点不着急的事 */
    synchronized boolean free(long t) {
        if (used || anew || unsure && tidy < t) return false;
        long from = Math.max(Math.max(hush, pause), Math.max(door, last < 0 ? NEVER : all[last].begun + GAP));
        int old = oldest();
        for (One o : all) if (o.sick() || o.stone() && call(o, old) < t || !o.runs && o.wanted() && Math.max(from, from(o)) < t) return false;
        return true;
    }

    /** 该开的都有画面，没有要办的：可以看得稀一点 */
    synchronized boolean easy(long t) {
        if (anew) return false;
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
