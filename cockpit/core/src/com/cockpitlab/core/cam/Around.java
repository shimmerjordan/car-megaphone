package com.cockpitlab.core.cam;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cap.CamCmd;
import com.cockpitlab.core.cap.Qnx;
import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 环视：车身四周那四个镜头。它们接在仪表系统（QNX）上，安卓这边看不到，要请那边车上自带的录像程序把画面从车里的网线上发过来。
 *
 * 平时什么也不开。有人要看哪一路，才登录进去开哪一路；开着就一直登录着，没人看了留一阵再停掉、删掉临时文件、退出来。
 * 什么时候开、停、再试，见 AroundPlan。录像程序常常一开就崩，所以刚开的半秒就去看一眼还在不在。
 * 一次只停一路，最早开的最后停。停只用普通的 kill；那边只剩它一路时，先像在终端里按 Ctrl-C 那样请它。不理的放着，不强行停。
 * 有的车上它还往那边的内存里写画面文件：开着的时候看一看，会变大的一次只录几分钟。
 * 没有画面时把两头看得到的都记进日志，给用户一句话说卡在哪，见 AroundClue。
 * 应用突然没了，下次启动再去看一眼，还有剩的就停掉。
 *
 * 和 QNX 说话全在一个线程上，所以永远只占一个登录名额。能改那边的话写死在 CamCmd 里。
 */
final class Around implements AroundFeed.News {
    interface Host {
        /** 出画面了（why 是 null），或者没成。任何线程 */
        void cam(String id, String why);
        /** 能不能用查完了：能用是 null */
        void checked(String why);
    }

    static final int N = AroundPlan.N;
    private static final String[] IDS = {"q4", "q5", "q6", "q7"};
    static final List<Eyes.Cam> LIST = list();
    /** 收画面的端口，四路连着。被占着才往后挪 */
    private static final int PORT = 46001;
    private static final String TUNE = "/etc/gwalgserver/p02-1/config/avm/camera_info.json";
    /** 安卓模拟器里看到的电脑 */
    private static final String PC = "10.0.2.2";
    /** 开了以后多久头一次去看程序还在不在；没有画面的时候，隔多久再看；等久了、原厂用着的时候看得稀一点 */
    private static final long EARLY = 450, LOOK = 500, SLOW = 1500, SELDOM = 10000;
    /** 多久一个包也没来，就敲一下门；知道要敲的，开了以后多久就敲 */
    private static final long KNOCK = 4500, KNOWN = 1500;
    /** 请它停以后最多等多久。开头请一次，到这些时候还在就再请：平常，和先按 Ctrl-C 的 */
    private static final long WAIT = 6000;
    private static final long[] AGAIN = {0, 3000}, SOFTLY = {0, 2000, 4500};
    /** 要退出时最多再留多久收拾 */
    private static final long LEAVE = 20000;
    /** 画面文件最多让它长到多大；它说的话超过多少，下次就不留了 */
    private static final long FULL = 80L << 20, CHATTY = 1 << 20;
    /** 见 paper */
    private static final String[] PAPERS = {"/etc/vidc_enc_test_cfg.txt", "/etc/pf.conf", "/etc/infra_firewall.conf", "/etc/rtp.cfg"};
    private static final long PAPER = 3000;
    private static final int DONE = 99;
    private static final String GONE = "录像程序自己退出了", CUT = "和仪表系统断开过，录像程序跟着停了", USED = "原车正在用摄像头，用完自己会接着来", JAM = "录像的硬件像是卡住了，歇一会儿自己再试", STOP = "画面停住了，正在恢复",
            ANEW = "几路要一起重新打开，大约要半分钟", DEAD = "录像程序起不来了，重启车机才会好";
    /** 还没轮到它开的时候说的。一开就换成 STOP */
    private static final List<String> WAITS = Arrays.asList(USED, JAM, ANEW, DEAD, AroundClue.CRASH, AroundClue.FULL);
    /** 没说出毛病在哪的。要等位子的时候，换成“要等十几秒” */
    private static final List<String> VAGUE = Arrays.asList(null, STOP, USED, JAM, ANEW, DEAD, CUT, AroundPlan.LOST);

    /** 开着的一路，这一次的情况。除了大小，都只在干活的线程上用 */
    private static final class Run {
        /** 什么时候开的；下次什么时候看程序还在不在；上次、下次什么时候看文件多大，看过几次 */
        long at, look, sized, next;
        int frames, seen;
        /** 敲过门了；来过画面；上次看文件时有画面；没成，停掉以后还要再看它说了什么；记过“在跑但没有画面” */
        boolean knocked, came, live, failed, noted;
        /** 画面文件、它说的话各多少字节，-1 是没有 */
        volatile long file = -1, log = -1;
        String said = "";
        /** 开之前的样子：那边开着的 UDP 端口（没看是 null），这边网口的计数 */
        Set<Integer> ports;
        Map<String, Long> net = Collections.emptyMap();
    }

    private final Cockpit c;
    private final Host host;
    private final AroundPlan plan = new AroundPlan();
    /** 录像程序刚没的那一阵，安卓这边先别开视频硬件 */
    private final VideoRest rest;
    private final AroundFeed[] feeds = new AroundFeed[N];
    private final Run[] runs = new Run[N];
    private final Object bell = new Object();
    private boolean rung;
    private Thread worker;
    private volatile boolean checking, over, dead;
    private volatile long overAt;

    /** 下面这些只在干活的线程上用 */
    private Qnx q;
    /** 仪表系统的地址，和连着它的那个网口 */
    private InetAddress home;
    private String face = "";
    /** 断开过一次，正要再登录；这个时刻以前不再去看；上次去看时原厂正在用 */
    private boolean broke, rare;
    private long later;
    /** 我们自己开的程序；别人开的，记过一次的不再记 */
    private List<String> ours = new ArrayList<String>();
    private final Set<String> met = new HashSet<String>();
    private volatile boolean others;
    /** 有画面时它说的话，这次启动以来记过了没有 */
    private boolean quoted;
    /** 下一样读 PAPERS 里的第几份，DONE 是不用读、读完了；已经花了多久。asked 是这次启动已经安排过一回 */
    private int page = DONE;
    private long spent;
    private boolean asked;
    /** 以前来过画面的车，又开不成、停住了：它在系统日志里说了什么，这次启动读过几回 */
    private int dug;
    /** 上次看的时候开着哪几路；每一路最近一次说的为什么没有画面；为什么停手，记过的不再记 */
    private final boolean[] was = new boolean[N];
    private final String[] told = new String[N];
    private String held;
    /** 上一次是怎么停掉的，记日志用 */
    private String how = "";
    /** 上次看钟是什么时候，两只钟各是几点，见 clock */
    private long wasUp, wasReal;
    private volatile Lens lens;

    Around(Cockpit c, Host host) {
        this.c = c;
        this.host = host;
        for (int i = 0; i < N; i++) { feeds[i] = new AroundFeed(i, this); runs[i] = new Run(); }
        // 0.6.0 有两种录法，现在只有一种
        if (c.prefs.raw("ringHow") != null || c.prefs.raw("ringStay") != null) c.prefs.set("ringHow", null, "ringStay", null);
        try { lens = Lens.of(Json.obj(c.prefs.raw("ringLens"))); } catch (RuntimeException e) { lens = null; }
        long up = c.pf.up();
        boolean left = c.prefs.raw("ringLeft") != null;
        rest = new VideoRest(c.pf.dir(), c.pf.bootId(), up, left || c.prefs.raw("ringCame") != null);
        if (rest.till() > up) plan.full(rest.till() - AroundPlan.EMPTY);
        if (!left || c.guard.safeMode()) return;
        // 刚启动时事情多，过一会儿再去看；这期间有人要看哪一路，那一路会先停旧的
        plan.leftover(up + 20000, up + life(CamCmd.LONG) + 60000, rest.near());
        wake();
    }

    private static long life(int frames) { return frames * 1000L / 30; }

    static int index(String id) {
        for (int i = 0; i < N; i++) if (IDS[i].equals(id)) return i;
        return -1;
    }

    private static List<Eyes.Cam> list() {
        List<Eyes.Cam> l = new ArrayList<Eyes.Cam>();
        for (String s : IDS) l.add(new Eyes.Cam(s, "环视 " + Lens.W + "×" + Lens.H, Lens.W, Lens.H));
        return Collections.unmodifiableList(l);
    }

    Lens lens() { Lens l = lens; return l == null ? Lens.CAR : l; }

    // ------------------------------------------------------------ 看

    /** 看一路。给的是压好的 H.264，从完整的一张开始。中间断了重开，还接着给，不会说结束。任何线程 */
    Eyes.Watch watch(int i, final Eyes.Sink to) {
        final AroundFeed f = feeds[i];
        if (!alive(i)) f.ask();
        f.add(to);
        plan.join(i, c.pf.up());
        wake();
        return new Eyes.Watch() {
            private boolean shut;
            @Override public void fresh() { }
            @Override public void close() {
                synchronized (this) { if (shut) return; shut = true; }
                f.remove(to);
                plan.leave(f.i, c.pf.up());
                wake();
            }
        };
    }

    /** 打转向要用的那两路先热着：画面一直收着，不解码 */
    void warm(int i, boolean on) {
        if (i >= 0 && plan.warm(i, on, c.pf.up())) wake();
    }

    /** 没人看的那几路还留不留 */
    void stay(boolean on) { if (plan.stay(on)) wake(); }

    /** 这一路用不着了，没人看就不用留着 */
    void drop(int i) { if (i >= 0) { plan.drop(i); wake(); } }

    /** 人点了、转向灯亮了：这一路没成的次数清零，马上再来。later 毫秒以内先别动 */
    void nudge(int i, long later) {
        if (i < 0) return;
        long up = c.pf.up();
        if (later > 0 && !plan.alive(i, up)) plan.hush(up + later);
        plan.nudge(i, up);
        wake();
    }

    /** 原厂在不在用摄像头。用着的时候不开、不停、不重试，用完自己接着来 */
    void factory(boolean on) {
        if (!plan.factory(on, c.pf.up())) return;
        if (plan.busy()) c.box.info("环视", on ? "原厂在用摄像头，先不动" : "原厂用完了，没有画面的重新来");
        wake();
    }

    /** 这一路现在有画面 */
    boolean alive(int i) { return plan.alive(i, c.pf.up()); }

    /** 录像程序刚没，还要多少毫秒才能开视频硬件。任何线程 */
    long rest() { return Math.max(0, rest.till() - c.pf.up()); }

    private void mark() { rest.say(plan.running(), plan.lastEnd() + AroundPlan.EMPTY); }

    /** 去查一查这台车能不能用，查完告诉 host */
    void check() { checking = true; wake(); }

    boolean checking() { return checking; }

    /** 那边还有我们开的程序，后台服务先别退 */
    boolean busy() { return checking || plan.dirty(); }

    /** 要退出了，那边的程序还没停完。结束进程之前等它一下 */
    boolean closing() { Thread t = worker; return over && !dead && t != null && t.isAlive() && plan.dirty(); }

    void tick(long up) { for (AroundFeed f : feeds) f.tick(up); }

    Map<String, Object> state(int i) {
        Map<String, Object> m = feeds[i].state();
        m.put("on", plan.on(i));
        m.put("live", alive(i));
        m.put("users", plan.users(i));
        m.put("tries", plan.tries(i));
        long f = runs[i].file, l = runs[i].log;
        m.put("fileKB", f < 0 ? null : f >> 10);
        m.put("logKB", l < 0 ? null : l >> 10);
        return m;
    }

    @Override public void heard(AroundFeed f) {
        String was = plan.why(f.i);
        if (!plan.heard(f.i, c.pf.up())) return;
        if (was != null) c.box.info("环视", label(f.i) + "又有画面了，刚才是：" + was);
        wake();
        host.cam(IDS[f.i], null);
    }

    /** 应用要退出了。停掉那边的程序要登录一次，还要一路一路来，在后台做；来不及做完也不要紧，下次启动会接着停 */
    void stop() {
        if (over) return;
        overAt = System.nanoTime();
        plan.quit();
        for (AroundFeed f : feeds) f.mute();
        over = true;
        synchronized (bell) { rung = true; bell.notifyAll(); }
        if (plan.dirty()) wake(); else shut();
    }

    private void shut() { for (AroundFeed f : feeds) f.shut(); }

    /** 仿真器用它模拟断电和崩溃：什么都不收拾 */
    void halt() {
        dead = over = true;
        shut();
        synchronized (bell) { bell.notifyAll(); }
    }

    // ------------------------------------------------------------ 干活的线程

    private void wake() {
        synchronized (bell) {
            rung = true;
            bell.notifyAll();
            if (worker != null || dead) return;
            worker = new Thread(new Runnable() { @Override public void run() { work(); } }, "around");
            worker.setDaemon(true);
            worker.start();
        }
    }

    private void rest(long ms) {
        synchronized (bell) {
            try { if (!rung && !dead) bell.wait(ms); }
            catch (InterruptedException e) { dead = true; }
            rung = false;
        }
    }

    private final Qnx.Keep keep = new Qnx.Keep() {
        @Override public boolean on() { return !dead && (!over || System.nanoTime() - overAt < LEAVE * 1000000); }
    };

    /** 现在几点。车机睡过一觉，钟会往前跳一大截：那一段没有画面不算断 */
    private long clock() {
        long up = c.pf.up(), real = System.nanoTime() / 1000000, jump = up - wasUp - (real - wasReal);
        if (wasUp != 0 && jump > 300) plan.slept(jump, up);
        wasUp = up;
        wasReal = real;
        return up;
    }

    private void work() {
        while (keep.on()) {
            AroundPlan.Job j = null;
            try {
                if (checking && !over) { check(in()); continue; }
                long up = clock();
                j = plan.next(up);
                mark();
                notice(up);
                if (j != null) { if (j.what == AroundPlan.Job.START) start(j.i); else if (j.what == AroundPlan.Job.STOP) finish(j.i); else look(); }
                else if (over || !care(up)) {
                    if (over && !plan.dirty()) break;
                    // 开着就一直登录着，都停了才退出来
                    if (q != null && !plan.busy()) out();
                    // 没有事就一直睡，有人来看会叫醒
                    rest(q != null && !plan.easy(up) ? 100 : plan.busy() ? 250 : 0);
                    continue;
                }
                broke = false;
            } catch (IOException e) { trouble(j, e); }
            catch (RuntimeException e) { trouble(j, new IOException("出错了：" + e)); }
        }
        mark();
        out();
        shut();
    }

    private void trouble(AroundPlan.Job j, IOException e) {
        long up = c.pf.up();
        boolean inside = q != null;
        String why = plain(e);
        out();
        if (over) shut();
        if (checking && !over) {
            checking = false;
            c.box.warn("环视", "没查成：" + e);
            host.checked(why);
            return;
        }
        // 登录着的时候断的：再登一次，看看谁还在跑，接着办
        if (inside && !broke) { broke = true; c.box.warn("环视", "办到一半断了：" + e + "。再登录一次"); return; }
        later = up + (e instanceof Qnx.Locked ? 30000 : 5000);
        if (!inside) {
            // 连都没连上，哪一路都办不了，不用挨个敲门
            plan.away(up);
            c.box.warn("环视", "登录不进去：" + e);
            for (int i = 0; i < N && !over; i++) if (plan.wanted(i) && !plan.on(i)) tell(i, why);
        } else if (j == null) return;
        else if (j.what != AroundPlan.Job.START) { plan.later(j.i, up); c.box.warn("环视", (j.i < 0 ? "没看成谁在跑：" : label(j.i) + "没停成：") + e); }
        else { plan.failed(j.i, why, up); c.box.warn("环视", label(j.i) + "没开成：" + e); tell(j.i, why); }
    }

    /** 安卓自己给的原因是英文的，换成看得懂的 */
    private static String plain(IOException e) {
        String s = e.getMessage() == null ? "" : e.getMessage();
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= 0x4e00 && s.charAt(i) < 0xa000) return s;
        return "连不上仪表系统。车刚启动的话等一分钟再试，别的车型可能用不了";
    }

    /** 看看有没有哪一路断了、没开成，哪一路来画面了；等着看的人，告诉他为什么没有 */
    private void notice(long up) {
        String h = plan.held(up);
        if (h != null && !h.equals(held)) c.box.warn("环视", h);
        held = h;
        boolean dead = plan.dead(up), anew = plan.anew(), full = plan.crowded(up);
        for (int i = 0; i < N; i++) {
            if (was[i] && !runs[i].came && plan.came(i)) came(i);
            boolean on = plan.on(i);
            String why = plan.why(i);
            if (was[i] && !on && why != null && !over) lost(i, why);
            was[i] = on;
            if (over || !plan.wanted(i)) told[i] = null;
            else if (plan.alive(i, up)) { if (told[i] != null) tell(i, null); }
            else if (plan.used()) tell(i, USED);
            else if (on) { if (plan.came(i) || WAITS.contains(told[i])) tell(i, STOP); }
            else if (dead) tell(i, DEAD);
            else if (h != null) tell(i, JAM);
            else if (anew) tell(i, ANEW);
            // 崩了、被防火墙挡住这些说得出毛病的，不盖掉它
            else if (full && VAGUE.contains(told[i])) tell(i, AroundClue.FULL);
        }
    }

    /** 同样的话不说两遍 */
    private void tell(int i, String why) {
        if (why == null ? told[i] == null : why.equals(told[i])) return;
        told[i] = why;
        host.cam(IDS[i], why);
    }

    private void came(int i) {
        runs[i].came = true;
        if (c.prefs.raw("ringCame") == null) c.prefs.set("ringCame", true);
        if (!runs[i].knocked || c.prefs.bool("ringKnock", false)) return;
        c.prefs.set("ringKnock", true);
        c.box.warn("环视", label(i) + "敲过门以后画面才来，中间多半有防火墙。以后一开就敲");
    }

    private void lost(int i, String why) {
        // 原厂用着的时候断的不用查，也少去打扰那边
        if (plan.used()) { c.box.info("环视", label(i) + "原厂用着摄像头，" + why); return; }
        AroundFeed f = feeds[i];
        long came = f.came(), got = f.packets();
        try { why = reason(i, why, came, got); }
        catch (IOException e) { c.box.warn("环视", label(i) + "没查完：" + e); out(); }
        c.box.warn("环视", label(i) + why + "。端口 " + f.port() + " 收到 " + came + " 个包，认得 " + got + " 个" + (f.odd() == null ? "" : "。头一个不认得的：" + f.odd()));
        tell(i, why);
    }

    private static String label(int i) { return "第 " + (CamCmd.FIRST + i) + " 路："; }

    // ------------------------------------------------------------ 为什么没有画面

    /** 两头都看一看，说得出卡在哪。它还没被停掉，说的话也还在 */
    private String reason(int i, String why, long came, long got) throws IOException {
        if (why.equals(CUT)) return why;
        Run r = runs[i];
        int cam = CamCmd.FIRST + i;
        long ms = c.pf.up() - r.at;
        Map<String, Long> net = net();
        in();
        ours = running();
        String me = mine(i);
        r.said = read("cat " + CamCmd.log(cam), 5000, 4096);
        r.failed = me != null;
        // 发过两个包才崩的，那时候就知道了。包被挡在外面的，只有它留下的话说得清
        if (me == null && AroundClue.crashed(r.said)) plan.crashed(i, fell(r));
        long file = AroundClue.size(lines(CamCmd.LIST, 5000, 1 << 14), CamCmd.file(cam));
        c.box.info("环视", label(i) + (me != null ? "程序还在跑（" + me.trim() + "）" : "程序已经没了") + "。画面文件" + (r.sized > 0 ? "第 " + (r.sized - r.at) / 1000 + " 秒时 " + big(r.file) + "，" : "") + "现在 " + big(file) + "。它说：" + brief(r.said));
        if (page == DONE && dug < 3 && c.prefs.raw("ringCame") != null) { dug++; spent = 0; page = PAPERS.length; }
        if (r.came && me != null && !others) return why;
        if (!r.came) {
            // 没成就把它说的话都留着，下次看得出原因
            if (c.prefs.raw("ringHush") != null) c.prefs.set("ringHush", null);
            // 这台车从来没有出过画面，才值得多读几样
            if (!asked && c.prefs.raw("ringCame") == null) { asked = true; page = 0; c.box.info("环视", counted(r, net, ms)); }
        }
        return AroundClue.verdict(others, me != null, AroundClue.words(r.said), came, got, AroundClue.stopped(r.net, net), ms, r.sized > 0 && file > Math.max(0, r.file));
    }

    /** 它是什么时候崩的。没来过画面的都崩在一开头；上次启动留下的、来过画面的说不准，当成刚崩 */
    private long fell(Run r) { long up = c.pf.up(); return r.came || r.at == 0 ? up : Math.min(up, r.at + 1500); }

    /** 这边的网口从开录到现在多了什么，只记多了的 */
    private String counted(Run r, Map<String, Long> net, long ms) {
        StringBuilder b = new StringBuilder("这边的网口 " + face + "，" + ms / 1000 + " 秒里多了：");
        for (String k : net.keySet()) { long d = AroundClue.more(r.net, net, k); if (d > 0) b.append(k).append(' ').append(d).append("，"); }
        return b + "没交给任何程序的 " + AroundClue.stopped(r.net, net) + " 个";
    }

    /**
     * 没有画面时再从那边读几份东西记下来：车上自带的样例设置、防火墙的规则、录像程序写在系统日志里的。以前来过画面的车只读最后一样，最多三回。
     * 不着急，有哪一路快要开了就先让它。一次只读一样，一样最多 3 秒，一共最多 15 秒，每次启动只读一回。没什么要读的返回 false
     */
    private boolean paper(long up) throws IOException {
        if (page > PAPERS.length || !plan.free(up + PAPER)) return false;
        int k = page;
        // 中间断了就不再读
        page = DONE;
        in();
        if (k < PAPERS.length) c.box.info("环视", PAPERS[k] + "：\n" + brief(read("cat " + PAPERS[k], PAPER, 4096)));
        else for (String s : AroundClue.logs(lines("ls -l /dev/shmem/slogger2", PAPER, 1 << 16))) {
            final ArrayDeque<String> l = new ArrayDeque<String>();
            q.run("slog2info -b " + s, PAPER, 1 << 16, new Qnx.Sink() {
                @Override public boolean line(String t) { if (l.size() == 25) l.poll(); return l.add(Qnx.human(t)); }
            }, keep);
            c.box.info("环视", "系统日志里的 " + s + "：\n" + join(l));
            break;
        }
        spent += c.pf.up() - up;
        if (spent < 9000) page = k + 1;
        return true;
    }

    private static String brief(String s) { return s.isEmpty() ? "什么也没有" : s.length() > 3000 ? s.substring(0, 1500) + "\n……\n" + s.substring(s.length() - 1500) : s; }

    private static String join(Collection<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() == 0 ? "" : "\n").append(s);
        return brief(b.toString());
    }

    private Map<String, Long> net() {
        Eyes e = c.pf.eyes();
        return e == null ? Collections.<String, Long>emptyMap() : AroundClue.net(e.net("dev"), e.net("snmp"), face);
    }

    // ------------------------------------------------------------ 开着的时候看着点

    /** 开着的几路，到时候了就去看一眼。一次只看一样，别耽误开别的。没什么要看的返回 false */
    private boolean care(long up) throws IOException {
        if (up < later) return false;
        boolean used = plan.used();
        // 原厂用着的时候看得稀，用完了马上都看一眼
        if (rare && !used) for (Run r : runs) r.look = 0;
        rare = used;
        for (int i = 0; i < N; i++) {
            if (!plan.on(i)) continue;
            Run r = runs[i];
            long quiet = plan.quiet(i, up);
            if (quiet < (plan.came(i) ? AroundPlan.STILL : EARLY)) r.look = 0;
            else if (up >= r.look) { r.look = up + (used ? SELDOM : quiet < 3000 ? LOOK : SLOW); there(i, r); return true; }
            if (used) continue;
            if (!plan.came(i) && !r.knocked && feeds[i].came() == 0 && quiet >= (c.prefs.bool("ringKnock", false) ? KNOWN : KNOCK)) { tap(i, r); return true; }
            if (up >= r.next) { weigh(up); return true; }
        }
        return paper(up);
    }

    /** 没有画面：程序还在不在。一开就崩的、自己退出的，早点看出来就能早点再开，不用等够时间 */
    private void there(int i, Run r) throws IOException {
        in();
        // 重新登录时已经看过了
        if (!plan.on(i)) return;
        ours = running();
        String me = mine(i);
        long up = c.pf.up();
        if (me == null) { plan.gone(i, feeds[i].packets() > 0, GONE, up); return; }
        if (r.noted || plan.came(i) || up - r.at < SLOW) return;
        r.noted = true;
        c.box.info("环视", label(i) + "开了 " + (up - r.at) + " 毫秒，程序在跑（" + me.trim() + "），收到 " + feeds[i].came() + " 个包，还没有画面");
    }

    /** 一个包也没来：从收画面的端口往它的端口发一个字节。有的防火墙要我们先开口，才放那边的进来 */
    private void tap(int i, Run r) throws IOException {
        in();
        if (!plan.on(i)) return;
        List<String> l = udp();
        List<Integer> to = AroundClue.from(l, q.local(), feeds[i].port(), r.ports);
        r.knocked = true;
        if (!asked) c.box.info("环视", "那边开着的 UDP：\n" + join(l));
        for (int p : to) knock(i, p);
        c.box.info("环视", label(i) + "还没有包过来，" + (to.isEmpty() ? "那边没看到它开着 UDP 端口" : "往它的端口 " + to + " 敲了一下"));
    }

    private void knock(int i, int port) {
        try { feeds[i].knock(home, port); } catch (IOException e) { c.box.info("环视", label(i) + "敲不了：" + e); }
    }

    /** 到时候的几路，文件各有多大。都在内存里，不能由着它长 */
    private void weigh(long up) throws IOException {
        in();
        List<String> l = lines(CamCmd.LIST, 5000, 1 << 14);
        for (int i = 0; i < N; i++) {
            Run r = runs[i];
            if (!plan.on(i) || up < r.next - 500) continue;
            int cam = CamCmd.FIRST + i;
            long file = AroundClue.size(l, CamCmd.file(cam)), log = AroundClue.size(l, CamCmd.log(cam)), gap = Math.max(1, up - r.sized), more = Math.max(0, file - Math.max(0, r.file)) * 60000 / gap;
            boolean live = plan.alive(i, up), first = r.sized == 0;
            r.sized = up;
            // 看过几次都不变大的，就看得稀一点
            r.next = up - r.at < 14000 ? r.at + 15000 : up + (++r.seen < 5 || more > 0 ? 60000 : 600000);
            r.file = file;
            r.log = log;
            if (first) {
                c.box.info("环视", label(i) + "开了 " + (up - r.at) / 1000 + " 秒，端口 " + feeds[i].port() + " 收到 " + feeds[i].came() + " 个包，" + (live ? "有画面" : "没有画面") + "。画面文件 " + big(file) + "，它说的话 " + big(log));
                if (live && !quoted) { quoted = true; c.box.info("环视", label(i) + "有画面时它说：" + brief(read("cat " + CamCmd.log(cam), 5000, 2048))); }
                // 有画面却没有这个文件：只往网上发，不会变大。几秒就有这么大的，当它会
                if (live && file < 0) grows(i, r, false, 0);
                else if (live && file > 1 << 18) grows(i, r, true, file * 60000 / Math.max(1, up - r.at));
            // 别的看得到文件的，两次都有画面才知道它长不长
            } else if (live && r.live) grows(i, r, more > 1 << 20, more);
            r.live = live;
            // 只在有画面时换：没有画面的马上就会停掉重来
            if (live && !first && Math.max(0, file) + Math.max(0, log) + more > FULL) { c.box.info("环视", label(i) + "画面文件 " + big(file) + "，换新的接着录"); plan.renew(i, c.pf.up()); }
            if (log > CHATTY && !c.prefs.bool("ringHush", false)) { c.prefs.set("ringHush", true); c.box.warn("环视", label(i) + "它说的话太多，" + big(log) + "，以后不留了"); }
        }
    }

    /** 画面文件会不会变大，看清楚了就记住，以后照这个定一次录多久 */
    private void grows(int i, Run r, boolean yes, long more) {
        if (!Boolean.valueOf(yes).equals(c.prefs.raw("ringGrow"))) {
            c.prefs.set("ringGrow", yes);
            c.box.step("环视", label(i) + (yes ? "画面文件在变大，一分钟 " + big(more) + "。以后一次只录五分钟" : "没有会变大的画面文件，一次录三小时"));
        }
        // 应用万一突然没了，没人去停它，所以不能一直录下去
        if (yes && r.frames != CamCmd.SHORT) plan.renew(i, c.pf.up());
    }

    private static String big(long n) { return n < 0 ? "没有" : n < 10240 ? n + " 字节" : n < 10 << 20 ? (n >> 10) + " KB" : (n >> 20) + " MB"; }

    // ------------------------------------------------------------ 和 QNX 说话

    private Qnx in() throws IOException {
        if (q != null) return q;
        String at = c.qnxAt();
        int k = at == null ? -1 : at.lastIndexOf(':');
        if (k < 0) throw new IOException("这里没有仪表系统");
        q = Qnx.open(at.substring(0, k), Integer.parseInt(at.substring(k + 1)), "cam", keep);
        plan.home();
        home = InetAddress.getByName(at.substring(0, k));
        NetworkInterface n = NetworkInterface.getByInetAddress(InetAddress.getByName(q.local()));
        face = n == null ? "" : n.getName();
        int on = 0, left = 0;
        for (int i = 0; i < N; i++) if (plan.on(i)) on++;
        if (on == 0) return q;
        // 中间断过：开着的几路还在不在跑
        ours = running();
        for (int i = 0; i < N; i++) {
            if (!plan.on(i)) continue;
            if (mine(i) != null) { left++; continue; }
            if (AroundClue.crashed(read("cat " + CamCmd.log(CamCmd.FIRST + i), 5000, 4096))) plan.crashed(i, fell(runs[i]));
            plan.cut(i, CUT, c.pf.up());
        }
        c.box.info("环视", "又登录上了，原来开着 " + on + " 路，还在跑的 " + left + " 路");
        return q;
    }

    private void out() {
        if (q == null) return;
        q.close();
        q = null;
    }

    private void start(int i) throws IOException {
        long from = c.pf.up();
        Qnx q = in();
        int cam = CamCmd.FIRST + i, frames = frames();
        String me = q.local();
        ours = running();
        // 和想的不一样，这次就不开：开着的正好没了，照没了办；别的先去看清楚谁在跑、谁先开的
        boolean odd = false, lost = false;
        for (int k = 0; k < N; k++) {
            if (mine(k) != null == plan.runs(k)) continue;
            if (plan.on(k)) { lost = true; plan.gone(k, feeds[k].packets() > 0, GONE, c.pf.up()); } else odd = true;
        }
        if (odd) plan.doubt(from + life(CamCmd.LONG));
        if (odd || lost) return;
        again(i, false);
        q.run(CamCmd.clean(cam), 3000, keep);
        int port = feeds[i].listen(home, PORT + i);
        // 模拟器里的应用要自己先往外发一个包，外面的才进得来。车上不发
        if (String.valueOf(c.qnxAt()).startsWith(PC + ":")) knock(i, port);
        for (CamCmd x : CamCmd.write(cam, me, port, frames)) q.run(x, 3000, keep);
        if (!read("cat " + CamCmd.config(cam), 5000, 4096).equals(CamCmd.expect(cam, me, port, frames))) throw new IOException("录像设置没写进去");
        Run r = new Run();
        r.frames = frames;
        // 还没成过，或者要敲门的，先记下那边开着哪些端口，开了以后才认得出它的
        if (c.prefs.raw("ringCame") == null || c.prefs.bool("ringKnock", false)) r.ports = AroundClue.ports(udp());
        r.net = net();
        // 先落盘再开：应用突然没了，下次启动知道要去收拾
        if (c.prefs.raw("ringLeft") == null) c.prefs.set("ringLeft", true);
        plan.soil(i, from + life(frames) + 60000);
        if (over || !plan.ready(i, c.pf.up())) return;
        plan.touch(i, from + life(frames) + 60000);
        mark();
        // 先掐表再开：车机忙的时候，这一句还没办完画面就可能到了
        feeds[i].ask();
        q.run(CamCmd.start(cam, !c.prefs.bool("ringHush", false)), 3000, keep);
        r.at = c.pf.up();
        r.next = r.at + 5000;
        runs[i] = r;
        plan.begun(i, r.at, life(frames));
        was[i] = true;
        c.box.info("环视", label(i) + "已请它录，发到 " + me + " 的端口 " + port + "，用了 " + (r.at - from) + " 毫秒。别的在录的：" + (ours.isEmpty() ? "" : "我们的 " + ours.size() + " 路，") + (others ? "有别的应用" : "没有别的应用"));
    }

    /** 一次录多少张。画面文件会变大的车才录短的 */
    private int frames() { return Boolean.TRUE.equals(c.prefs.raw("ringGrow")) ? CamCmd.SHORT : CamCmd.LONG; }

    /** 那边在跑的是哪几路、谁先开的 */
    private void look() throws IOException {
        in();
        ours = running();
        List<String> l = new ArrayList<String>(ours);
        Collections.sort(l, new Comparator<String>() { @Override public int compare(String a, String b) { return Long.compare(CamCmd.pid(a), CamCmd.pid(b)); } });
        List<Integer> a = new ArrayList<Integer>();
        StringBuilder b = new StringBuilder();
        for (String s : l) {
            int i = CamCmd.mine(s) - CamCmd.FIRST;
            if (!a.contains(i)) { a.add(i); b.append(b.length() == 0 ? "" : "、").append(CamCmd.FIRST + i); }
        }
        plan.found(a, c.pf.up());
        c.box.info("环视", a.isEmpty() ? "我们开的都不在跑了" : "还在跑的：第 " + b + " 路，先开的在前");
    }

    /** 停掉这一路，删掉临时文件 */
    private void finish(int i) throws IOException {
        in();
        int n = kill(i);
        if (n < 0) {
            plan.stuck(i, c.pf.up());
            was[i] = false;
            c.box.warn("环视", label(i) + "请它停，" + WAIT / 1000 + " 秒了还在。放着，过一阵再请，不强行停");
            return;
        }
        again(i, n == 0);
        q.run(CamCmd.clean(CamCmd.FIRST + i), 3000, keep);
        runs[i].file = runs[i].log = -1;
        plan.stopped(i, c.pf.up(), n > 0);
        mark();
        // 马上还要再开的，接着听
        if (!plan.wanted(i)) feeds[i].shut();
        if (!plan.dirty()) c.prefs.set("ringLeft", null);
        c.box.info("环视", label(i) + (n > 0 ? "已停掉，" + how : "本来就没在跑，文件删了"));
    }

    /** 没成的那一次，它说的话可能要等它退出才写进文件，停掉以后再看一眼。gone 是去停的时候已经没了：看是不是崩的 */
    private void again(int i, boolean gone) throws IOException {
        Run r = runs[i];
        if (!r.failed && !gone) return;
        r.failed = false;
        String s = read("cat " + CamCmd.log(CamCmd.FIRST + i), 5000, 4096);
        if (gone && AroundClue.crashed(s)) plan.crashed(i, fell(r));
        if (!s.isEmpty() && !s.equals(r.said)) c.box.info("环视", label(i) + "停掉以后它说：" + brief(s));
    }

    /**
     * 请我们自己开的这一路停。返回请了几次，0 是本来就没在跑，-1 是请不动。
     *
     * 普通的 kill 它马上就没了，用着的镜头和编码器没有放开，那边十五秒以后才发现。按 Ctrl-C 的话，这一类程序多半会收拾好再退。
     * 它理不理还没有实车试过，所以只在那边剩它一路时先这样请：有别的在跑，它好好退出也会连累别的停住。两秒不理就照旧，以后不再这样请。
     */
    private int kill(int i) throws IOException {
        long from = System.nanoTime();
        long[] at = AGAIN;
        for (int n = 0; ; ) {
            ours = running();
            long ms = (System.nanoTime() - from) / 1000000;
            if (mine(i) == null) { how = (at == SOFTLY && n == 1 ? "Ctrl-C" : "kill") + "，" + ms + " 毫秒"; return n; }
            if (ms > WAIT) return -1;
            if (n == 0 && ours.size() == 1 && !others && c.prefs.bool("ringInt", true)) at = SOFTLY;
            if (n < at.length && ms >= at[n]) {
                boolean soft = at == SOFTLY && n == 0;
                if (at == SOFTLY && n == 1) { c.prefs.set("ringInt", false); c.box.info("环视", label(i) + "不理 Ctrl-C，以后直接 kill"); }
                for (String s : ours) if (CamCmd.mine(s) == CamCmd.FIRST + i) q.run(soft ? CamCmd.ask(s) : CamCmd.kill(s), 3000, keep);
                n++;
            }
            try { Thread.sleep(ms < 1000 ? 150 : 400); } catch (InterruptedException e) { throw new IOException("已停止"); }
        }
    }

    /** 我们开的录像程序。顺便看看别人有没有也在录：只记下来，不去停 */
    private List<String> running() throws IOException {
        List<String> l = new ArrayList<String>();
        boolean more = false;
        for (String s : lines("pidin ar", 8000, 1 << 18)) {
            if (CamCmd.mine(s) > 0) l.add(s);
            else if (CamCmd.other(s)) { more = true; if (met.add(s)) c.box.warn("环视", "别的应用也在录，不去动它：" + s.trim()); }
        }
        others = more;
        return l;
    }

    /** pidin ar 里我们开的这一路，没有是 null */
    private String mine(int i) {
        for (String s : ours) if (CamCmd.mine(s) == CamCmd.FIRST + i) return s;
        return null;
    }

    private List<String> udp() throws IOException {
        List<String> l = new ArrayList<String>();
        for (String s : lines("netstat -an", 8000, 1 << 18)) if (s.startsWith("udp")) l.add(s);
        return l;
    }

    /** 跑一条只读的命令，要读全 */
    private List<String> lines(String cmd, long ms, long most) throws IOException {
        final List<String> l = new ArrayList<String>();
        String cut = q.run(cmd, ms, most, new Qnx.Sink() {
            @Override public boolean line(String s) { l.add(Qnx.human(s)); return true; }
        }, keep).cut;
        if (cut != null) throw new IOException("“" + cmd + "”没读全：" + cut);
        return l;
    }

    /** 读一份文字，长了只要前面 most 字节，没有就是空的 */
    private String read(String cmd, long ms, int most) throws IOException {
        final StringBuilder b = new StringBuilder();
        Qnx.Done d = q.run(cmd, ms, most, new Qnx.Sink() {
            @Override public boolean line(String s) { b.append(b.length() == 0 ? "" : "\n").append(s); return true; }
        }, keep);
        return d.code == 0 || d.cut != null ? Qnx.human(b.toString()).trim() : "";
    }

    /** 这台车有没有那个录像程序；顺便把镜头的标定读回来，只读一次 */
    private void check(Qnx q) throws IOException {
        if (q.run(CamCmd.find(), 4000, keep).code != 0) throw new IOException("这台车的仪表系统里没有录像程序，用不了");
        Lens l = null;
        try { l = Lens.of(Json.parseObj(read("cat " + TUNE, 5000, 1 << 16))); } catch (RuntimeException e) { /* 没有这个文件，或者不是这个写法 */ }
        c.box.info("环视", l == null ? "没读到镜头的标定，用坦克 400 的" : "镜头的标定读到了：" + l);
        if (l != null) { lens = l; c.prefs.set("ringLens", l.map()); }
        checking = false;
        host.checked(null);
    }
}
