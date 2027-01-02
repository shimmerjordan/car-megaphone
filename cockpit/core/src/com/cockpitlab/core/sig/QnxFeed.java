package com.cockpitlab.core.sig;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cap.Qnx;
import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.log.LastRun;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 持续只读读取车外 QNX 日志（slog2info），一行一行交给 {@link QnxParser}。读哪几个程序的、哪一行是什么，都写在车型配置里。
 *
 * 1. 只占 1 个 QNX 登录名额；一旦开始“采集”，立刻让出来，改用采集读到的那几行（{@link #lent}），采完再自己接。
 * 2. 只执行 Qnx.refuse 白名单里的只读命令（slog2info，带 -b 或 -W），不写任何文件。
 * 3. 刚连上时先看一遍已经写下的日志，油量、电量、续航、挡位马上就有，再跟着实时的往下读。
 * 4. 每个值带的是日志写下的时刻。读得慢、日志积压时，旧车速会照样过期，不会当成新的；积压太久就重连。
 * 5. 没有画面要用就断开歇着，有人要马上接着读。谁在用由 {@link Needs} 管。
 */
public final class QnxFeed {
    public static final String LABEL = "实车数据";

    private final Cockpit c;
    /** 开始的时候按那时的车型配置定下，换了配置会重新开始 */
    private volatile Hub hub;
    private volatile QnxParser parser;
    private volatile CarFile car;
    private volatile boolean wanted, paused, resting;
    /** 采集正替我们读着 */
    private volatile boolean lent;
    private volatile long lines;
    private volatile Qnx active;
    private volatile Thread worker;
    /** 打头的那个程序上次说话、采集上次借来一行，是什么时候 */
    private volatile long heard, fed;
    /** 上次断开是什么时候，上次开始接是什么时候 */
    private volatile long lost, woke;

    /** 日志晚到超过这么久，持续 LATE_FOR，就断开重来：重连后从最新的一行开始。实车上一般只晚几毫秒 */
    private static final long LATE = 1000, LATE_FOR = 3000;
    /**
     * 打头的那个程序（坦克 400 是 PRO）这么久没说话，就不替别的续了：变了才写的那些，几分钟不写也算数，全靠它还在说话来证明日志是活的。
     * 实车上着电时它最多静 2.5 秒，别的程序停着能静 5 分钟。
     */
    private static final long MUTE = 5000;
    /** 断开不到这么久，车门、空调这些就当没变过 */
    private static final long GAP = 30000;
    /** 挡位、车速、电源最多等这么久才有准信：停着时 avasSvr 每 30 秒说一遍 */
    private static final long SUM = 40000;

    /**
     * 平时只看车型配置里 follow 那几个程序的（less）：全部日志一秒一百到五百多行，这几份停着时十几行，开着时一两百行，要用的都在里面。仪表上画着前车时 HMI 一个就写三百多行，认不得的马上丢掉，不费事。
     * 坦克 400 只有停着时的挡位、零车速和电源，是 avasSvr 每 30 秒说一遍，可它开着车时一秒要写三百多行，所以放在 first 里，只在刚接上、还没弄清楚时看它（more）。
     * 看旧日志也是这几份：全部的有三四兆，倒一遍要 10～12 秒；只要这几份，一两秒就完。
     * -b 是只看指定的几份，这台车的 slog2info 自带说明里有写，看旧日志时在实车上用过；和 -W 一起用还没在车上试过，不行就退回全部的。
     */
    static final String ALL = "slog2info";
    private volatile String less = ALL, more = ALL;
    private volatile List<String> both;
    /** 这边不认 -b，看旧日志只能倒全部；不能挑着跟，只能跟全部 */
    private volatile boolean whole, plain;
    /** 已经读到的最新一行是几点写的 */
    private volatile long newest;
    /** 跟着读的时候，开头最多跳过这么久旧的。一直像是旧的，那是那边的钟往回拨过，就当新的读 */
    private static final long SKIP = 2000, SKIP_MOST = 20000;

    private volatile LogClock clock = new LogClock();
    private volatile long lag;

    /** 日志从写下到读到用了多少毫秒 */
    public long lag() { return lag; }

    /** 到现在一共读了多少行实时的 */
    public long lines() { return lines; }

    public QnxFeed(Cockpit c) { this.c = c; }

    public boolean enabled() { return wanted; }

    // ------------------------------------------------------------ 开、关、让路、歇着

    public synchronized void start() {
        if (wanted) return;
        wanted = true;
        hub = c.hub();
        car = hub.car();
        parser = new QnxParser(hub, c.song);
        both = new ArrayList<String>(car.follow);
        both.addAll(car.first);
        less = ask(car.follow);
        // 没写平时跟哪几个，就是全部都跟
        more = car.follow.isEmpty() ? ALL : ask(both);
        resting = !c.needed(Needs.LOG);
        woke = c.pf.up();
        say(idle());
        Thread t = new Thread(new Runnable() { @Override public void run() { loop(); } }, "qnx-feed");
        t.setDaemon(true);
        worker = t;
        t.start();
    }

    public synchronized void stop() {
        wanted = lent = false;
        worker = null;
        closeActive();
        notifyAll();
        if (hub != null) hub.off(Rule.Kind.LOG);
        c.dropSource(QnxParser.SRC);
    }

    private static String ask(List<String> progs) {
        StringBuilder b = new StringBuilder(ALL);
        for (int i = 0; i < progs.size(); i++) b.append(i == 0 ? " -b " : ",").append(progs.get(i));
        return b.toString();
    }

    /** 采集开始前让出 QNX 登录名额，采集结束后恢复 */
    public synchronized void pause(boolean on) {
        if (paused == on) return;
        paused = on;
        if (on) closeActive(); else { returned(); wake(); }
        if (wanted) say(idle());
    }

    /** 没在读的时候写什么 */
    private String idle() { return paused ? "正在采集，采完再连" : resting ? Why.REST : "正在连接"; }

    /** 看一眼还有没有人要用：没有就断开歇着，有就马上接着读。任何线程 */
    public synchronized void look() {
        boolean r = wanted && !c.needed(Needs.LOG);
        if (r == resting) return;
        resting = r;
        if (!r) wake();
        else {
            lent = false;
            closeActive();
            hub.away(Rule.Kind.LOG);
            parser.fresh();
            c.dropSource(QnxParser.SRC);
        }
        if (wanted) say(idle());
    }

    private void wake() {
        woke = c.pf.up();
        if (parser != null) parser.fresh();
        notifyAll();
    }

    /** 刚开始接，挡位和车速还没有准信。连不上的话不会一直这样 */
    public boolean waking() { return wanted && !paused && !resting && !hub.settled() && c.pf.up() - woke < (active == null ? 15000 : SUM + 5000); }

    /** 界面线程每秒调用一次：日志还活着，就为油量/电量/挡位等慢变信号续命 */
    public void tick() {
        if (!wanted || resting || (paused ? !lent : active == null)) return;
        long now = c.pf.up();
        if (lent && now - fed > MUTE) { returned(); return; }
        if (now - heard > MUTE) return;
        hub.alive(Rule.Kind.LOG, now - lag);
        c.live.put("lag", lag, now);
    }

    private final Runnable stopAction = new Runnable() { @Override public void run() { c.qnxLink(false); } };

    private void say(String s) { c.source(LABEL, s, "断开", stopAction); }

    private void closeActive() {
        final Qnx q = active;
        active = null;
        if (q == null) return;
        // Android 主线程禁止同步写 socket（Qnx.close 会发 Ctrl+C/exit），放后台线程安全关闭
        Thread t = new Thread(new Runnable() {
            @Override public void run() { q.close(); }
        }, "qnx-close");
        t.setDaemon(true);
        t.start();
    }

    private boolean mine() { return worker == Thread.currentThread(); }

    /** 歇着、给采集让路的时候停在这里。该连了返回 true，用不着这个线程了返回 false */
    private synchronized boolean ready() {
        while (mine() && (paused || resting)) {
            try { wait(); } catch (InterruptedException e) { return false; }
        }
        return mine();
    }

    // ------------------------------------------------------------ 采集的时候

    /**
     * 采集占着登录、跟着读全部的日志。它每读到新写的一行就借过来，画面上的数照常走，几处说的还能互相对。
     * raw 是 {@link Qnx} 交出来的原样一行。采集读日志的线程来叫，一秒几百行，没有规则要看的程序先丢掉。
     */
    public void lent(String raw) {
        if (!paused || !wanted || resting) return;
        fed = c.pf.up();
        if (!leads(raw) && !parser.knows(raw) || raw.contains(Qnx.BORN) || !lent && !borrow()) return;
        take(Qnx.human(raw), fed);
    }

    /** 借来的头一行：当成换了一条线接着读。断开前说过的先留着，断得太久就收回 */
    private synchronized boolean borrow() {
        if (!paused || !wanted || resting) return false;
        if (lost > 0 && fed - lost > GAP) { parser.fresh(); hub.hide(); }
        lent = true;
        live();
        say("正在采集，日志照常读");
        return true;
    }

    /** 采集不再借了：它也断了线，或者采完了 */
    private synchronized void returned() {
        if (!lent) return;
        lent = false;
        lost = c.pf.up();
        hub.away(Rule.Kind.LOG);
        say(idle());
    }

    /** 又有日志了，不管是自己接上的还是借来的 */
    private void live() {
        heard = c.pf.up();
        lag = 0;
        clock = new LogClock();
        hub.on(Rule.Kind.LOG);
        hub.hears(null);
    }

    /** 新写的一行：算出是几点写的，交给解析。叫停的那一下，正写着的一行会断在半截，后面跟着 ^C，数不全 */
    private void take(String s, long now) {
        if (s.endsWith("^C")) return;
        lines++;
        long at = clock.at(s, now);
        lag = clock.lag();
        if (leads(s)) heard = now;
        if (now - heard < MUTE) c.live.alive(at);
        parser.feed(s, at, false);
    }

    /** 是不是打头的那个程序写的。没写平时跟哪几个，谁写的都算 */
    private boolean leads(String s) {
        List<String> l = car.follow;
        int p = l.isEmpty() ? 0 : QnxParser.proc(s);
        return l.isEmpty() || p >= 0 && s.startsWith(l.get(0) + ".", p);
    }

    // ------------------------------------------------------------ 连上、看旧的、跟着读

    private void loop() {
        long wait = 2000;
        int locked = 0;
        Qnx.Keep keep = new Qnx.Keep() { @Override public boolean on() { return mine() && !paused && !resting; } };
        while (ready()) {
            Qnx q = null;
            boolean met = false;
            try {
                String[] hp = split(c.qnxAt());
                q = Qnx.open(hp[0], Integer.parseInt(hp[1]), keep);
                wait = 2000;
                locked = 0;
                met = hello(q);
                if (!met) continue;
                // 这个先问：看完旧日志到开始跟着读，中间写的两边都没有，越短越好
                if (c.past.asks()) life(q, keep);
                if (keep.on()) before(q, keep);
                if (keep.on()) follow(q, keep);
            } catch (IOException e) {
                if (!keep.on()) continue;
                String own = Why.own(e);
                // 要密码的，再试也一样。刚开机时它可能还没准备好，头几次照常试
                if (e instanceof Qnx.Locked) locked++;
                say(e instanceof Qnx.Locked ? "这台车的仪表系统要密码，读不了日志。别处读得到的数照常有" : own != null ? "断了，正在重连：" + own : q == null ? "连不上仪表系统。车机刚开机时要等一会儿，会自动再试" : "和仪表系统断开了，正在重连");
                c.box.warn(LABEL, (q == null ? "连不上：" : "断了：") + (own == null ? e.toString() : own));
                sleep(locked > 3 ? 600000 : e instanceof Qnx.Refused ? 30000 : wait, keep);
                wait = Math.min(30000, wait * 2);
            } catch (RuntimeException e) {
                // 日志里有没料到的东西。记下来过一会儿重连，别把整个座舱带倒
                c.box.crash(LABEL, e);
                say("读的时候出错了，过半分钟再试");
                sleep(30000, keep);
            } finally {
                if (met) bye(q);
                if (q != null) q.close();
            }
        }
    }

    /** 登录成了。这一会儿里又不用读了、换了车型配置，就返回 false */
    private synchronized boolean hello(Qnx q) {
        if (!mine() || paused || resting) return false;
        active = q;
        woke = c.pf.up();
        parser.fresh();
        // 断开久了，车门、灯、空调可能早就变了。先收回，旧日志里有的马上又会有
        if (lost > 0 && woke - lost > GAP) hub.hide();
        live();
        newest = -1;
        say("连上了，正在读");
        c.box.step(LABEL, "连上了");
        return true;
    }

    private synchronized void bye(Qnx q) {
        if (active == q) active = null;
        // 采集已经接过去了，就不算断
        if (!mine() || lent) return;
        lost = c.pf.up();
        hub.away(Rule.Kind.LOG);
    }

    /**
     * 先看一遍已经写下的：油量、里程、挡位、车门这些变了才写，不看旧的就不知道现在是什么样。
     * 倒出来的是它开始那一刻的样子，倒的这一两秒里新写的不在里面。所以倒完马上再看一眼打头的那个程序：它说得最多，只要一两百毫秒。
     */
    private void before(Qnx q, Qnx.Keep keep) throws IOException {
        if (more.equals(ALL)) whole = true;
        Qnx.Done d = whole ? null : past(q, more, 15000, keep);
        if (d == null && keep.on()) { whole = true; d = past(q, ALL, 40000, keep); }
        if (!keep.on()) return;
        // 没倒完，缺的正是最新的那一段：最后说的不是现在的样子，不能用。再看的那一眼也没看完，同样不能用
        boolean cut = d != null && d.cut != null;
        if (cut) parser.fresh();
        if (!whole) d = past(q, ask(car.follow.subList(0, 1)), 5000, keep);
        if (!keep.on()) return;
        if (cut && d != null && d.cut != null) parser.fresh();
        parser.caughtUp(newest, c.pf.up());
        hub.alive(Rule.Kind.LOG, c.pf.up());
    }

    /** 倒一遍旧日志。返回 null 是这边不认这条命令 */
    private Qnx.Done past(Qnx q, String cmd, long ms, final Qnx.Keep keep) throws IOException {
        long from = c.pf.up();
        final int[] n = new int[1];
        Qnx.Done d = q.run(cmd, ms, 12 << 20, new Qnx.Sink() {
            @Override public boolean line(String raw) {
                if (!keep.on()) return false;
                String s = Qnx.human(raw);
                long now = heard = c.pf.up();
                c.live.alive(now);
                long t = LogClock.stamp(s);
                if (t >= 0 && !LogClock.unset(t) && (newest < 0 || LogClock.after(t, newest))) newest = t;
                if (parser.feed(s, now, true)) n[0]++;
                return true;
            }
        }, keep);
        c.box.step(LABEL, (cmd.equals(ALL) ? "看了全部旧日志：" : "看了旧日志：") + d.lines + " 行，认得 " + n[0] + " 行，用了 " + (c.pf.up() - from) + " 毫秒" + (d.cut == null ? "" : "，" + d.cut)
                + (d.code > 0 && n[0] == 0 ? "，返回 " + d.code : ""));
        return n[0] > 0 || d.code == 0 || !keep.on() ? d : null;
    }

    /** 上次突然断了：看一眼 QNX 上管开关机的程序写了什么，是整机重启还是只有安卓重启 */
    private void life(Qnx q, final Qnx.Keep keep) throws IOException {
        final List<String> a = new ArrayList<String>();
        q.run(LastRun.LIFE, 3000, 1 << 18, new Qnx.Sink() {
            @Override public boolean line(String raw) { a.add(Qnx.human(raw)); return keep.on(); }
        }, keep);
        c.past.qnx(a);
    }

    /** 实时的一段一段跟着读，直到不用读了，或者断线 */
    private void follow(Qnx q, Qnx.Keep keep) throws IOException {
        say(car.checked(c.pf.build()) ? "正常" : "正常，这台车机的系统版本还没核对过");
        Ears ears = new Ears(c.pf.up(), car.follow);
        // 挑着跟没有声音：跟一会儿全部的，看是它不管用，还是那几个程序本来就没写
        Tail odd = null;
        while (keep.on()) {
            Tail t = new Tail(q, keep, ears, odd);
            hub.hears(t.cmd.equals(ALL) ? null : t.cmd.equals(less) ? car.follow : both);
            if (t.cmd.equals(less) && hub.drove() && !car.checked(c.pf.build()) && !known().equals(c.prefs.str("logSpeed", ""))) c.prefs.set("logSpeed", known());
            long first = t.cmd.equals(ALL) ? 45000 : 6000, quiet = t.cmd.equals(ALL) ? 45000 : 15000;
            Qnx.End e = q.tail(t.cmd + " -W", t, 60 * 60000L, first, quiet, keep);
            if (e == Qnx.End.ENOUGH) return;
            if (t.cmd.equals(ALL)) {
                if (e == Qnx.End.STOPPED) throw new IOException("日志自己停了");
                if (e == Qnx.End.QUIET) throw new IOException("45 秒没有新日志");
                if (t.back) odd = null; else if (odd != null) odd.fresh = true;
            } else if (e == Qnx.End.STOPPED) plain("这边不能挑着跟");
            else if (e == Qnx.End.QUIET) odd = t;
            // 听不见的那个多半重起过，说了什么都没听到：旧日志里有，再看一遍。只能倒全部的就算了，十几秒没有车速更糟
            if (t.deaf && whole) hub.settled(false);
            else if (t.deaf && keep.on()) { parser.fresh(); hub.hears(null); before(q, keep); }
        }
    }

    /** 平时跟着的那几份里有没有车速。核对过的系统版本有；别的要见过才算：要是它们不写车速，停着时的 0 就会一直当真 */
    private boolean tells() { return hub.drove() || car.checked(c.pf.build()) || known().equals(c.prefs.str("logSpeed", "")); }

    private String known() { return c.pf.build() + " " + car.id; }

    private void plain(String why) {
        plain = true;
        c.box.info(LABEL, why + "，这次改成跟全部的日志");
    }

    /** 跟着读的一段：定下跟哪几份，一行一行交给解析，该换一种跟法时说一声 */
    private final class Tail implements Qnx.Sink {
        final String cmd;
        private final Qnx q;
        private final Qnx.Keep keep;
        private final Ears ears;
        private final Tail odd;
        private final long from = c.pf.up();
        private long okAt = from;
        /** 跳过旧的：从哪一刻、日志里的几点算起，头一行是什么时候到的 */
        private long skipAt = -1, skipT, first;
        /** fresh 是来过新的一行了；back 是那几个程序又在写了，可以接着挑；deaf 是有哪个程序听不见了 */
        private boolean fresh, back, deaf;

        Tail(Qnx q, Qnx.Keep keep, Ears ears, Tail odd) {
            this.q = q;
            this.keep = keep;
            this.ears = ears;
            this.odd = odd;
            cmd = plain || odd != null ? ALL : hub.settled() && tells() ? less : more;
        }

        @Override public boolean line(String raw) throws IOException {
            if (!keep.on()) return false;
            long now = c.pf.up();
            String s = Qnx.human(raw);
            long t = LogClock.stamp(s);
            if (s.contains(Qnx.BORN) || !fresh && old(t, now)) return keep.on();
            fresh = true;
            if (t >= 0) newest = t;
            take(s, now);
            if (lag < LATE) okAt = now;
            else if (now - okAt > LATE_FOR) throw new IOException("日志晚到 " + lag / 1000 + " 秒，重新接");
            if (ears.deaf(s, now)) { deaf = true; q.again(); } else turn(s, now);
            return keep.on();
        }

        /** 万一它先把旧的倒一遍：旧的不能当成新的。一口气倒出来的，日志里的时刻跑得比真的快得多；照平常的快慢走，就是新的 */
        private boolean old(long t, long now) {
            if (t < 0 || newest < 0 || !LogClock.unset(t) && !LogClock.after(newest, t + 3000)) return false;
            if (skipAt < 0) first = now;
            if (skipAt < 0 || now - skipAt >= 1000 && t - skipT > 3 * (now - skipAt)) { skipAt = now; skipT = t; }
            return now - skipAt < SKIP && now - first < SKIP_MOST;
        }

        /** 该换一种跟法了没有 */
        private void turn(String s, long now) {
            // 听够了，还没有的就是不会有了
            if (now - from > SUM && (less.equals(more) || !cmd.equals(less))) hub.settled(true);
            if (cmd.equals(more) && !more.equals(less)) {
                if (hub.settled() && tells() && hub.calm(now)) q.again();
            } else if (cmd.equals(less) && !more.equals(less)) {
                // 换跟法的那一下没听到换挡：车动了还说是 P，就回去再听一遍
                if (!hub.settled() && now - from > 5000) q.again();
            } else if (odd != null && !plain && !back && ours(s)) {
                // 换成全部的马上就有，那就是挑着跟不管用；过了一阵才有，是它们刚才没写
                if (!odd.fresh && now - from < 3000) plain("挑着跟没有声音");
                else { back = true; q.again(); }
            }
        }
    }

    private boolean ours(String s) {
        int p = QnxParser.proc(s);
        for (String x : car.follow) if (p > 0 && s.startsWith(x + ".", p)) return true;
        return false;
    }

    /**
     * 跟着读的时候只看得到开始时已经在跑的程序，后起的、重起过的看不到，要重新接。
     * 看车型配置 follow 里打头的两个（坦克 400 是 PRO 和 CLST）：上着电时它们最多静一两秒，哪个 20 秒没动静就重接一次；
     * 还是没有就越等越久，免得熄火以后一直接。
     */
    public static final class Ears {
        static final long FIRST = 20000, MOST = 600000;
        private final String one, two;
        private long oneAt, twoAt, from, wait = FIRST;

        public Ears(long now, List<String> follow) {
            one = follow.isEmpty() ? null : follow.get(0) + ".";
            two = follow.size() < 2 ? one : follow.get(1) + ".";
            oneAt = twoAt = from = now;
        }

        /** 听到一行。该重接了返回 true */
        public boolean deaf(String line, long now) {
            if (one == null) return false;
            int p = QnxParser.proc(line);
            if (p > 0 && line.startsWith(one, p)) oneAt = now;
            if (p > 0 && line.startsWith(two, p)) twoAt = now;
            if (oneAt > from && twoAt > from) wait = FIRST;
            if (now - Math.max(from, Math.min(oneAt, twoAt)) < wait) return false;
            from = now;
            wait = Math.min(MOST, wait * 2);
            return true;
        }
    }

    private static void sleep(long ms, Qnx.Keep keep) {
        long to = System.nanoTime() + ms * 1000000L;
        try { while (keep.on() && System.nanoTime() < to) Thread.sleep(100); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static String[] split(String hp) {
        int k = hp.lastIndexOf(':');
        return k < 0 ? new String[]{hp, "23"} : new String[]{hp.substring(0, k), hp.substring(k + 1)};
    }
}
