package com.cockpitlab.core.sig;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 向车机自带的适配服务问车窗、天窗、驾驶模式这些。日志里没有的从这里来，日志断了也由它顶上。
 *
 * 1. 只问不改。平台那边（{@link Platform.Keys}）只有“问一个键”这一种请求，要问哪些键写在车型配置里。
 * 2. 那是整台车机共用的服务，所以一个一个慢慢问（{@link KeyPlan}），没有画面要用就不问。
 * 3. 问一句可能一直不回来，所以另有一条线程去问。两秒不回答就放下，过一会儿再来，一次比一次等得久。
 * 4. 头一次要停好车；一行日志都读不到的车，不知道挡位，看卫星说的车速。每次启动，没问过的键问之前先记一笔，没出事再划掉（{@link KeyGuard}）。车机因此重启过就锁住，等人点“再试”。
 */
public final class KeyFeed {
    public static final String SRC = "适配服务", LABEL = "车机适配服务";
    /** 接不上的两种原因，平台那边照着说。后一句跟着它自己报的名字 */
    public static final String NONE = "这台车机没有这个服务", ODD = "这台车机的适配服务不认识，不读：";
    /** 头一句总是问它：电源开没开，问了不会有事 */
    public static final String HELLO = "car.basic.power_mode";
    /** 一句最多等多久；问了多久没事才算没事；日志多久没动静算断了 */
    private static final long SLOW = 2000, CALM = 20000, LINK = 6000;
    /** 启动这么久还一行日志都没有，就不等它了 */
    private static final long ALONE = 60000;
    private static final long[] WAIT = {5000, 10000, 30000, 60000, 300000};

    private final Cockpit c;
    private final KeyGuard guard;
    /** 从什么时候起一直有人要用。没人要的时候日志和定位都歇着，等多久都不说明日志读不到 */
    private volatile long want;
    private volatile Thread worker;
    private volatile Hub hub;
    private volatile KeyPlan plan;
    /** 最近去问的那条线程。它还有一句没回来，就不再问，免得越堵越多；那一笔也先不划掉 */
    private volatile Asker last;
    /** 这次启动以来问过没出事的键；刚问了、还在看出不出事的，最近一个是什么时候问的 */
    private final Set<String> fine = new HashSet<String>(), trying = new HashSet<String>();
    private long tried;
    private boolean answered;
    /** 给报告：接上过没有，最近一次为什么断，问了几句，错了几句，最慢的一句 */
    private volatile boolean open;
    private volatile String why, slowKey;
    private volatile long count, errors, slowest;

    public KeyFeed(Cockpit c) {
        this.c = c;
        guard = new KeyGuard(c.pf.dir(), c.pf);
        want = c.pf.up();
        if (guard.note() != null) c.box.warn(LABEL, guard.note());
    }

    public synchronized void start() {
        if (worker != null) return;
        final Hub h = hub = c.hub();
        final KeyPlan p = plan = new KeyPlan(h.car(), HELLO);
        Thread t = new Thread(new Runnable() { @Override public void run() { loop(h, p); } }, "keys");
        t.setDaemon(true);
        worker = t;
        t.start();
    }

    public synchronized void stop() {
        if (worker == null) return;
        worker = null;
        if (!out()) clean(false);
        hub.off(Rule.Kind.KEY);
    }

    /** 有一句问出去了，还没回来 */
    private boolean out() { return last != null && last.busy(); }

    /** 停下以后，没回来的那一句才回来 */
    private synchronized void back() { if (worker == null) clean(false); }

    /** 车主关掉了 */
    public void off() {
        stop();
        c.source(LABEL, "已关掉");
    }

    /** 仿真器用它模拟断电和崩溃：记的那一笔留着 */
    public synchronized void kill() {
        worker = null;
        guard.kill();
    }

    /** 每秒一次，在界面线程上，不能慢：变得慢的那些替它再说一遍 */
    public void tick(long now) {
        Hub h = hub;
        if (h != null && h.alive(Rule.Kind.KEY, now)) c.live.beat(now);
    }

    private boolean mine() { return worker == Thread.currentThread(); }

    private final Runnable again = new Runnable() {
        @Override public void run() {
            stop();
            // 出过事的，要像头一次那样停好车再来
            if (!guard.lock().isEmpty()) c.prefs.set("keysGood", null);
            guard.again();
            start();
        }
    };

    private synchronized void say(String s, boolean stuck) { if (mine()) c.source(LABEL, s, stuck ? "再试" : null, stuck ? again : null); }

    /** 现在为什么不该问，能问返回 null */
    private String hold() {
        String lock = guard.lock();
        if (!lock.isEmpty()) return lock;
        if (c.guard.safeMode()) return "安全模式下不读";
        if (!c.needed(Needs.ALL)) { want = c.pf.up(); return QnxFeed.REST; }
        if (c.pf.up() < guard.rest()) return "上次读着的时候应用退出了，过一会儿再读";
        if (c.prefs.num("keysGood", 0) > 0 || c.heatingParked()) return null;
        if (c.live.link() == 0) return c.pf.up() - want < ALONE ? "等实车数据" : c.truth.num(Sig.SPEED, c.pf.up()) >= 3 ? "头一次要停好车" : null;
        // 照着提示核对的时候，日志让给了采集。开始的时候是停好的
        SignalStore.Val g = c.truth.last(Sig.GEAR);
        if (checking() && g != null && "P".equals(g.text)) return null;
        return logged() ? "头一次要停好车、挂 P 挡" : "等实车数据";
    }

    /** 车主正照着提示做动作 */
    private boolean checking() { return c.cap.busy() && !c.cap.mode().equals(Capture.DRIVE); }

    /** 日志还在走 */
    private boolean logged() { long t = c.live.link(); return t > 0 && c.pf.up() - t <= LINK; }

    private void loop(Hub h, KeyPlan p) {
        int bad = 0;
        while (mine()) {
            String s = hold();
            if (s != null) {
                h.off(Rule.Kind.KEY);
                p.fresh();
                calm();
                say(s, !guard.lock().isEmpty() || c.pf.up() < guard.rest());
                nap(300);
                continue;
            }
            if (bad == 0) say("正在连接", false);
            long[] on = {0};
            try { talk(h, p, on); bad = 0; continue; }
            catch (Exception e) { s = tell(e); }
            if (!mine()) return;
            h.away(Rule.Kind.KEY);
            // 接上以后好好地问了一阵才断的，等多久从头算
            if (on[0] > 0 && c.pf.up() - on[0] > CALM) bad = 0;
            long to = c.pf.up() + WAIT[Math.min(bad++, WAIT.length - 1)];
            boolean none = s.equals(NONE);
            // 根本没有这个服务，就没有碰过它
            if (none) clean(false);
            say(none || s.startsWith(ODD) ? s.split("：")[0] : "没读到：" + s, !none);
            while (mine() && c.pf.up() < to && hold() == null) { stale(h, p); calm(); nap(200); }
        }
    }

    private String tell(Exception e) {
        String s = e instanceof SecurityException ? "车机不让读" : QnxFeed.own(e);
        if (s == null) { c.box.info(LABEL, e.toString()); s = "出错了"; }
        errors++;
        why = s;
        tried = c.pf.up();
        return s;
    }

    /** 接上，一个一个地问，直到不该问了。断了、太慢、不让读，都抛异常。on 里记下什么时候接上的 */
    private void talk(Hub h, KeyPlan p, long[] on) throws Exception {
        if (last != null) last.rest();
        Asker a = last = new Asker(c.pf.keys());
        try {
            mark(HELLO);
            a.ask(null);
            synchronized (this) { if (!mine()) return; h.on(Rule.Kind.KEY); }
            open = true;
            on[0] = c.pf.up();
            p.asking(p.hello(), on[0]);
            put(h, p, p.hello(), a);
            for (long told = 0; mine() && hold() == null; ) {
                long now = c.pf.up();
                boolean log = logged();
                int who = who();
                KeyPlan.Ask q = p.next(now, log, who);
                if (q != null) put(h, p, q, a);
                if (now - told >= 500) {
                    told = now;
                    if (log) p.look(c.live, now);
                    stale(h, p);
                    calm();
                    List<String> l = p.names(log);
                    say(l.isEmpty() ? "接上了，还没有用得上的" : "正常：" + list(l), false);
                }
                // 核对数据时排得满，等久了一轮就超过两秒
                nap(q != null ? 5 : who == KeyPlan.CHECK ? 10 : 30);
            }
        } finally { a.over(); }
    }

    /** 应用开在前面、手机在看、正在采集，都是样样要。投着的画面只要它自己那几样，没核对过的就不用问 */
    private int who() {
        if (checking()) return KeyPlan.CHECK;
        for (int b = 1; b <= Needs.ALL; b <<= 1) if (!c.needed(b)) return KeyPlan.SHOWN;
        return KeyPlan.ALL;
    }

    private void put(Hub h, KeyPlan p, KeyPlan.Ask q, Asker a) throws Exception {
        mark(q.key);
        String s = null;
        boolean odd = false;
        long t = System.nanoTime();
        count++;
        try { s = a.ask(q.key); }
        catch (SecurityException e) { throw e; }
        // 它只是不认这个键，别的接着问。连头一句都这样就不问了
        catch (RuntimeException e) {
            if (q.key.equals(HELLO)) throw e;
            odd = true;
            errors++;
        }
        long ms = (System.nanoTime() - t) / 1000000, now = c.pf.up();
        if (ms > slowest) { slowest = ms; slowKey = q.key; }
        if (!mine()) return;
        answered = true;
        c.cap.answer(q.key, odd ? "报错" : s);
        if (p.heard(q, s, odd, now)) c.box.info(LABEL, "问不了 " + q.key);
        for (Rule r : q.rules) h.key(r, s, now);
    }

    private void stale(Hub h, KeyPlan p) { long now = c.pf.up(); for (Rule r : p.stale(now)) if (mine()) h.none(r, now); }

    /** 这次启动还没问过的键，先记一笔再问 */
    private synchronized void mark(String key) throws IOException {
        if (!mine() || fine.contains(key) || trying.contains(key)) return;
        if (!guard.begin()) throw new IOException("车机存储写不进去，先不读");
        trying.add(key);
        tried = c.pf.up();
    }

    /** 新问的键都过了一阵没出事，就划掉。还有一句没回来就再等等 */
    private synchronized void calm() {
        if (!mine() || !guard.marked() || c.pf.up() - tried < CALM || out()) return;
        clean(answered);
        if (answered && c.prefs.num("keysGood", 0) < 1) c.prefs.set("keysGood", 1);
    }

    private void clean(boolean good) {
        guard.end(good);
        if (good) fine.addAll(trying);
        trying.clear();
    }

    private static String list(List<String> l) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < l.size() && i < 5; i++) s.append(i == 0 ? "" : "、").append(l.get(i));
        return s + (l.size() > 5 ? "等" : "");
    }

    private static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    /** 给报告。没开过是 null */
    public Map<String, Object> facts() {
        KeyPlan p = plan;
        if (p == null) return null;
        return Json.map("open", open, "why", why, "asked", count, "errors", errors, "slowest", slowest, "slowKey", slowKey, "good", c.prefs.num("keysGood", 0) > 0, "lock", guard.lock(), "last", p.facts());
    }

    /** 真去问的那条线程。一次一句，问的人最多等两秒 */
    private final class Asker implements Runnable {
        private final Platform.Keys at;
        private String key, answer;
        private Throwable bad;
        private boolean asking, over;

        Asker(Platform.Keys at) {
            this.at = at;
            Thread t = new Thread(this, "keys-ask");
            t.setDaemon(true);
            t.start();
        }

        /** key 是 null 就是接上。用走着的钟，不用 up：车机睡一觉醒来不算等了那么久 */
        synchronized String ask(String key) throws Exception {
            this.key = key;
            bad = null;
            asking = true;
            notifyAll();
            rest();
            if (bad instanceof Exception) throw (Exception) bad;
            if (bad != null) throw new IOException(bad.toString());
            return answer;
        }

        /** 等它回来，最多两秒 */
        synchronized void rest() throws Exception {
            for (long to = System.nanoTime() + SLOW * 1000000; asking; ) {
                long ms = (to - System.nanoTime()) / 1000000;
                if (ms <= 0) throw new IOException("两秒没有回答");
                wait(ms);
            }
        }

        synchronized boolean busy() { return asking; }

        synchronized void over() { over = true; notifyAll(); }

        private synchronized boolean waits() throws InterruptedException {
            while (!asking && !over) wait();
            return asking;
        }

        private synchronized void done(String s, Throwable e) { answer = s; bad = e; asking = false; notifyAll(); }

        @Override public void run() {
            try {
                while (waits()) {
                    String s = null;
                    Throwable e = null;
                    try { if (key == null) at.open(); else s = at.get(key); }
                    catch (Throwable x) { e = x; }
                    done(s, e);
                    back();
                }
            } catch (InterruptedException e) { /* 没有人会打断它 */ }
        }
    }
}
