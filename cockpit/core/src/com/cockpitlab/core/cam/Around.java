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
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 环视：车身四周那四个镜头。它们接在仪表系统（QNX）上，安卓这边看不到，要请那边车上自带的录像程序把画面从车里的网线上发过来。
 *
 * 平时什么也不开。有人要看哪一路，才登录进去开哪一路；有人看就一直登录着，没人看了过一会儿停掉、删掉临时文件、退出来。
 * 设置、端口、先后和间隔都照同款车上跑通过的来（见 CamCmd、AroundPlan），不另想花样。
 * 画面文件写在那边的内存里，会不会变大要上车才知道：开着的时候定时去看，长得快就早点换新的。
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
    /** 开了以后、画面停了以后多久，去看程序还在不在；多久一个包也没来，就敲一下门；停掉一个以后等多久再接着办 */
    private static final long LOOK = 1500, KNOCK = 4500, CALM = 300;
    /** 画面文件最多让它长到多大；它说的话超过多少，下次就不留了；不管怎样半小时换一次 */
    private static final long FULL = 80L << 20, CHATTY = 1 << 20, HALF = 1800000;
    /** 见 paper */
    private static final String[] PAPERS = {"/etc/vidc_enc_test_cfg.txt", "/etc/pf.conf", "/etc/infra_firewall.conf", "/etc/rtp.cfg"};
    private static final long PAPER = 3000;
    private static final int DONE = 99;
    private static final String CUT = "和仪表系统断开过，录像程序跟着停了";

    /** 开着的一路，这一次的情况。除了大小，都只在干活的线程上用 */
    private static final class Run {
        /** 什么时候开的；从哪一刻起没动静的，已经去看过了；上次、下次什么时候看文件多大 */
        long at, looked = -1, sized, next;
        int frames;
        /** 敲过门了；来过画面；上次看文件时有画面；没成，停掉以后还要再看它说了什么 */
        boolean knocked, came, live, failed;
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
    private final AroundFeed[] feeds = new AroundFeed[N];
    private final Run[] runs = new Run[N];
    private final Object bell = new Object();
    private boolean rung;
    private Thread worker;
    private volatile boolean checking, over, dead;
    private long overAt;

    /** 下面这些只在干活的线程上用 */
    private Qnx q;
    /** 仪表系统的地址，和连着它的那个网口 */
    private InetAddress home;
    private String face = "";
    /** 断开过一次，正要再登录；这个时刻以前不再去看 */
    private boolean broke;
    private long later;
    /** 我们自己开的程序；别人开的，记过一次的不再记 */
    private List<String> ours = new ArrayList<String>();
    private final Set<String> met = new HashSet<String>();
    private volatile boolean others;
    /** 有画面时它说的话，这次启动以来记过了没有 */
    private boolean quoted;
    /** 下一样读 PAPERS 里的第几份，DONE 是不用读、读完了；已经花了多久。told 是这次启动已经安排过一回 */
    private int page = DONE;
    private long spent;
    private boolean told;
    /** 上次看的时候开着哪几路 */
    private final boolean[] was = new boolean[N];
    private volatile Lens lens;

    Around(Cockpit c, Host host) {
        this.c = c;
        this.host = host;
        for (int i = 0; i < N; i++) { feeds[i] = new AroundFeed(i, this); runs[i] = new Run(); }
        // 0.6.0 有两种录法，现在只有一种
        if (c.prefs.raw("ringHow") != null || c.prefs.raw("ringStay") != null) c.prefs.set("ringHow", null, "ringStay", null);
        try { lens = Lens.of(Json.obj(c.prefs.raw("ringLens"))); } catch (RuntimeException e) { lens = null; }
        if (c.prefs.raw("ringLeft") == null || c.guard.safeMode()) return;
        // 刚启动时事情多，过一会儿再去看；这期间有人要看哪一路，那一路会先停旧的
        long up = c.pf.up();
        plan.leftover(up + 20000, up + HALF + 60000);
        wake();
    }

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
        if (!plan.alive(i)) f.ask();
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

    /** 这一路现在有画面 */
    boolean alive(int i) { return plan.alive(i); }

    /** 去查一查这台车能不能用，查完告诉 host */
    void check() { checking = true; wake(); }

    boolean checking() { return checking; }

    /** 那边还有我们开的程序，后台服务先别退 */
    boolean busy() { return checking || plan.dirty(); }

    void tick(long up) { for (AroundFeed f : feeds) f.tick(up); }

    Map<String, Object> state(int i) {
        Map<String, Object> m = feeds[i].state();
        m.put("on", plan.on(i));
        m.put("live", plan.alive(i));
        m.put("users", plan.users(i));
        m.put("tries", plan.tries(i));
        long f = runs[i].file, l = runs[i].log;
        m.put("fileKB", f < 0 ? null : f >> 10);
        m.put("logKB", l < 0 ? null : l >> 10);
        return m;
    }

    @Override public void heard(AroundFeed f) {
        if (!plan.heard(f.i, c.pf.up())) return;
        wake();
        host.cam(IDS[f.i], null);
    }

    /** 应用要退出了。停掉那边的程序要登录一次，在后台做；来不及做完也不要紧，下次启动会接着停 */
    void stop() {
        if (over) return;
        overAt = System.nanoTime();
        plan.quit();
        for (AroundFeed f : feeds) f.shut();
        over = true;
        synchronized (bell) { rung = true; bell.notifyAll(); }
        if (plan.dirty()) wake();
    }

    /** 仿真器用它模拟断电和崩溃：什么都不收拾 */
    void halt() {
        dead = over = true;
        for (AroundFeed f : feeds) f.shut();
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
        // 退出时只留几秒收拾
        @Override public boolean on() { return !dead && (!over || System.nanoTime() - overAt < 6000000000L); }
    };

    private void work() {
        while (keep.on()) {
            AroundPlan.Job j = null;
            try {
                if (checking && !over) { check(in()); continue; }
                j = plan.next(c.pf.up());
                notice();
                if (j != null) { if (j.start) start(j.one()); else finish(j.which); }
                else if (over || !care(c.pf.up())) {
                    if (over && !plan.dirty()) break;
                    // 有人看就一直登录着，都停了才退出来
                    if (q != null && !plan.busy()) out();
                    // 没有事就一直睡，有人来看会叫醒
                    rest(q != null ? 100 : plan.busy() ? 250 : 0);
                    continue;
                }
                broke = false;
            } catch (IOException e) { trouble(j, e); }
            catch (RuntimeException e) { trouble(j, new IOException("出错了：" + e)); }
        }
        out();
    }

    private void trouble(AroundPlan.Job j, IOException e) {
        long up = c.pf.up();
        boolean inside = q != null;
        String why = plain(e);
        out();
        if (over) return;
        if (checking) {
            checking = false;
            c.box.warn("环视", "没查成：" + e);
            host.checked(why);
            return;
        }
        // 登录着的时候断的：再登一次，看看谁还在跑，接着办
        if (inside && !broke) { broke = true; c.box.warn("环视", "办到一半断了：" + e + "。再登录一次"); return; }
        if (j == null) { later = up + 15000; return; }
        if (!j.start) { plan.stuck(up); c.box.warn("环视", "停录像程序没成：" + e); return; }
        c.box.warn("环视", label(j.one()) + "没开成：" + e);
        // 连都没连上，别的几路也不用再各敲一遍门
        for (int i = 0; i < N; i++) if (i == j.one() || !inside && plan.wanted(i) && !plan.on(i)) { plan.failed(i, why, up); host.cam(IDS[i], why); }
    }

    /** 安卓自己给的原因是英文的，换成看得懂的 */
    private static String plain(IOException e) {
        String s = e.getMessage() == null ? "" : e.getMessage();
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= 0x4e00 && s.charAt(i) < 0xa000) return s;
        return "连不上仪表系统。车刚启动的话等一分钟再试，别的车型可能用不了";
    }

    /** 看看有没有哪一路断了、没开成，哪一路来画面了 */
    private void notice() {
        for (int i = 0; i < N; i++) {
            if (was[i] && !runs[i].came && plan.came(i)) came(i);
            boolean on = plan.on(i);
            String why = plan.why(i);
            if (was[i] && !on && why != null && !over) lost(i, why);
            was[i] = on;
        }
    }

    private void came(int i) {
        runs[i].came = true;
        if (c.prefs.raw("ringCame") == null) c.prefs.set("ringCame", true);
        if (!runs[i].knocked || c.prefs.bool("ringKnock", false)) return;
        c.prefs.set("ringKnock", true);
        c.box.warn("环视", label(i) + "敲过门以后画面才来，中间多半有防火墙。以后一开就敲");
    }

    private void lost(int i, String why) {
        AroundFeed f = feeds[i];
        long came = f.came(), got = f.packets();
        try { why = reason(i, why, came, got); }
        catch (IOException e) { c.box.warn("环视", label(i) + "没查完：" + e); out(); }
        c.box.warn("环视", label(i) + why + "。端口 " + f.port() + " 收到 " + came + " 个包，认得 " + got + " 个" + (f.odd() == null ? "" : "。头一个不认得的：" + f.odd()));
        host.cam(IDS[i], why);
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
        long file = AroundClue.size(lines(CamCmd.LIST, 5000, 1 << 14), CamCmd.file(cam));
        c.box.info("环视", label(i) + (me != null ? "程序还在跑（" + me.trim() + "）" : "程序已经没了") + "。画面文件" + (r.sized > 0 ? "第 " + (r.sized - r.at) / 1000 + " 秒时 " + big(r.file) + "，" : "") + "现在 " + big(file) + "。它说：" + brief(r.said));
        if (r.came && me != null && !others) return why;
        if (!r.came) {
            // 没成就把它说的话都留着，下次看得出原因
            if (c.prefs.raw("ringCame") != null || c.prefs.raw("ringHush") != null) c.prefs.set("ringCame", null, "ringHush", null);
            if (!told) { told = true; page = 0; c.box.info("环视", counted(r, net, ms)); }
        }
        return AroundClue.verdict(others, me != null, AroundClue.words(r.said), came, got, AroundClue.stopped(r.net, net), ms, r.sized > 0 && file > Math.max(0, r.file));
    }

    /** 这边的网口从开录到现在多了什么，只记多了的 */
    private String counted(Run r, Map<String, Long> net, long ms) {
        StringBuilder b = new StringBuilder("这边的网口 " + face + "，" + ms / 1000 + " 秒里多了：");
        for (String k : net.keySet()) { long d = AroundClue.more(r.net, net, k); if (d > 0) b.append(k).append(' ').append(d).append("，"); }
        return b + "没交给任何程序的 " + AroundClue.stopped(r.net, net) + " 个";
    }

    /**
     * 没有画面时再从那边读几份东西记下来：车上自带的样例设置、防火墙的规则、录像程序写在系统日志里的。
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
        for (int i = 0; i < N && up >= later; i++) {
            if (!plan.on(i)) continue;
            Run r = runs[i];
            long quiet = plan.quiet(i, up);
            if (quiet >= LOOK && r.looked != up - quiet) { there(i, r, up - quiet); return true; }
            if (!plan.alive(i) && !r.knocked && feeds[i].came() == 0 && quiet >= (c.prefs.bool("ringKnock", false) ? LOOK : KNOCK)) { tap(i, r); return true; }
            if (up >= r.next) { weigh(up); return true; }
        }
        return up >= later && paper(up);
    }

    /** 有一阵没动静了：程序还在不在。已经没了就不等够时间，马上看它说了什么 */
    private void there(int i, Run r, long since) throws IOException {
        in();
        // 重新登录时已经看过了
        if (!plan.on(i)) return;
        ours = running();
        String me = mine(i);
        r.looked = since;
        if (me == null) plan.gone(i, "录像程序自己退出了", c.pf.up());
        else if (!plan.alive(i)) c.box.info("环视", label(i) + "开了 " + (c.pf.up() - r.at) + " 毫秒，程序在跑（" + me.trim() + "），收到 " + feeds[i].came() + " 个包，还没有画面");
    }

    /** 一个包也没来：从收画面的端口往它的端口发一个字节。有的防火墙要我们先开口，才放那边的进来 */
    private void tap(int i, Run r) throws IOException {
        in();
        if (!plan.on(i)) return;
        List<String> l = udp();
        List<Integer> to = AroundClue.from(l, q.local(), feeds[i].port(), r.ports);
        r.knocked = true;
        if (!told) c.box.info("环视", "那边开着的 UDP：\n" + join(l));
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
            boolean live = plan.alive(i), first = r.sized == 0;
            r.sized = up;
            r.next = up - r.at < 14000 ? r.at + 15000 : up + 60000;
            r.file = file;
            r.log = log;
            if (first) {
                c.box.info("环视", label(i) + "开了 " + (up - r.at) / 1000 + " 秒，端口 " + feeds[i].port() + " 收到 " + feeds[i].came() + " 个包，" + (live ? "有画面" : "没有画面") + "。画面文件 " + big(file) + "，它说的话 " + big(log));
                if (live && !quoted) { quoted = true; c.box.info("环视", label(i) + "有画面时它说：" + brief(read("cat " + CamCmd.log(cam), 5000, 2048))); }
            // 两次都有画面，也看得到文件，才知道它长不长
            } else if (live && r.live && file >= 0) grows(i, r, more > 1 << 20, more);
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
            c.box.step("环视", label(i) + (yes ? "画面文件在变大，一分钟 " + big(more) + "。以后一次只录五分钟" : "画面文件不变大。以后一次录半小时"));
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
        home = InetAddress.getByName(at.substring(0, k));
        NetworkInterface n = NetworkInterface.getByInetAddress(InetAddress.getByName(q.local()));
        face = n == null ? "" : n.getName();
        int on = 0, left = 0;
        for (int i = 0; i < N; i++) if (plan.on(i)) on++;
        if (on == 0) return q;
        // 中间断过：开着的几路还在不在跑
        ours = running();
        for (int i = 0; i < N; i++) if (plan.on(i)) { if (mine(i) == null) plan.gone(i, CUT, c.pf.up()); else left++; }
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
        kill(1 << i);
        again(i);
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
        // 先掐表再开：车机忙的时候，这一句还没办完画面就可能到了
        feeds[i].ask();
        q.run(CamCmd.start(cam, !c.prefs.bool("ringHush", false)), 3000, keep);
        r.at = c.pf.up();
        r.next = r.at + 5000;
        runs[i] = r;
        plan.begun(i, r.at, Math.min(HALF, frames * 1000L / 30));
        was[i] = true;
        c.box.info("环视", label(i) + "已请它录，发到 " + me + " 的端口 " + port + "，用了 " + (r.at - from) + " 毫秒。别的在录的：" + (ours.isEmpty() ? "" : "我们的 " + ours.size() + " 路，") + (others ? "有别的应用" : "没有别的应用"));
    }

    /** 一次录多少张。看清楚画面文件不会变大，才录得久一点 */
    private int frames() { return Boolean.FALSE.equals(c.prefs.raw("ringGrow")) ? CamCmd.LONG : CamCmd.SHORT; }

    /** 停掉这几路，删掉临时文件 */
    private void finish(int which) throws IOException {
        in();
        kill(which);
        for (int i = 0; i < N; i++) if ((which >> i & 1) != 0) {
            again(i);
            q.run(CamCmd.clean(CamCmd.FIRST + i), 3000, keep);
            feeds[i].shut();
            runs[i].file = runs[i].log = -1;
        }
        plan.stopped(which);
        if (!plan.dirty()) c.prefs.set("ringLeft", null);
        c.box.info("环视", "已停掉第 " + names(which) + " 路");
    }

    /** 没成的那一次，它说的话可能要等它退出才写进文件，停掉以后再看一眼 */
    private void again(int i) throws IOException {
        Run r = runs[i];
        if (!r.failed) return;
        r.failed = false;
        String s = read("cat " + CamCmd.log(CamCmd.FIRST + i), 5000, 4096);
        if (!s.isEmpty() && !s.equals(r.said)) c.box.info("环视", label(i) + "停掉以后它说：" + brief(s));
    }

    private static String names(int which) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < N; i++) if ((which >> i & 1) != 0) b.append(b.length() == 0 ? "" : "、").append(CamCmd.FIRST + i);
        return b.toString();
    }

    /** 我们自己开的程序，请它停；还不停就强行停。停了以后等一会儿，镜头和编码器才放得开 */
    private void kill(int which) throws IOException {
        for (int n = 0; ; n++) {
            ours = running();
            List<String> l = new ArrayList<String>();
            for (String s : ours) if ((which >> CamCmd.mine(s) - CamCmd.FIRST & 1) != 0) l.add(s);
            if (l.isEmpty()) return;
            if (n == 6) throw new IOException("旧的录像程序停不掉");
            if (n == 0 || n == 2) for (String s : l) q.run(CamCmd.kill(s, n > 0), 3000, keep);
            try { Thread.sleep(CALM); } catch (InterruptedException e) { throw new IOException("已停止"); }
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
