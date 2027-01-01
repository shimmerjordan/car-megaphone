package com.cockpitlab.core.sig;

import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 发动机转速、油门、水温这些：从车内总线 FDBus 上读，原厂仪表也是从那里拿的，日志里没有。哪个数在哪里，写在车型配置的 bus 里。
 *
 * 1. 只订阅，不发指令，Fdb 里没有发指令的代码。开关默认开着，车主可以关。
 * 2. 那边的服务还管着 HUD 和空调，所以一次只连一条，没上电马上断开，画面上用不到的过半分钟也断开。
 * 3. 头一次要停稳。一行日志都没有的车不知道挡位，等一分钟，看卫星说的车速。头几次连之前先记一笔，车机因此重启过就锁住，等人点“再试”。只是应用自己没了，不锁。
 * 4. 走信号服务还是原始报文，什么时候换，由 {@link BusRun} 定；两条路各算各的“走过没有”。
 * 5. 读来的数算不算数，由 {@link Valid} 判断。不算数的马上收回，连原因一起交给页面。
 * 6. 日志读不到的时候，走过的路照样走，日志里有的那几样也从这里出。
 * 7. 座舱和鸣野的声浪都用它，是两个进程：保险记在一起，同一时刻只有一个在连，见 {@link BusNotes}。
 */
public final class BusFeed {
    public static final String LABEL = "车内总线", SRC = Hub.BUS;
    /** 走过几次没事，连之前就不用再记一笔；信号服务在这次开机里连着几次没用上，就不再试 */
    private static final int PROVEN = 3, MISSES = 3;
    /** 日志多久没有动静算断；刚开始等它多久，没走过的路又等多久；采集开始后多久还当车停着 */
    private static final long LINK = 6000, FIRST = 15000, ALONE = 60000, START = 30000;
    /** 没读到，过多久再来。好好读过一阵的从头数 */
    private static final long[] WAIT = {1000, 5000, 10000, 30000, 60000, 300000};
    private static final long GOOD = 20000;
    /** 读着的时候应用自己没了，第几次要歇多久再读。隔了半小时以上的不算“又” */
    private static final long[] REST = {0, 30000, 120000, 600000};
    private static final long AGO = 1800000;

    private static final String OFF = "车内总线关着";
    /** 锁住了；正连着的那一笔；退出过几次 */
    private static final String LOCK = "busLock", MARK = "busMark", EXIT = "busExit";

    /** 采集要的整条报文。b 只在这次调用里有效；可能是车架号的已经换成 *。在读总线的线程上叫，不能慢 */
    public interface Tap { void frame(long up, int id, byte[] b, int len); }

    private final BusHost h;
    public final BusNotes notes;
    private volatile Thread worker;
    private Thread before;
    private volatile Hub hub;
    private volatile BusRun run;
    /** 连之前记的那一笔：走的哪几条路。没有记、划掉了是空的 */
    private volatile String marked = "";
    private volatile BusTape tape;
    private volatile long tapeAt, from, heard;
    /** 从什么时候起一直有人要用。没人要的时候日志和定位都歇着，等多久都不说明日志读不到 */
    private volatile long want;
    /** 到这时才接着读 */
    private volatile long rest;
    /** 上次告诉页面的原因 */
    private Map<String, Object> told;
    /** 记过的怪事不再记 */
    private final Set<String> noted = new HashSet<String>();

    /** 到现在一共收到多少条 */
    public long heard() { return heard; }
    void heard(long n) { heard += n; }

    public BusFeed(BusHost h) {
        this.h = h;
        notes = h.notes();
        String boot = h.boot(), way = null;
        boolean out = false;
        for (Map.Entry<String, Object> e : notes.all().entrySet()) {
            if (!e.getKey().startsWith(MARK)) continue;
            Map<String, Object> m = Json.obj(e.getValue());
            // 另一个进程这次开机记的，是它正连着
            if (boot.equals(Json.str(m, "boot", ""))) { out |= e.getKey().equals(notes.mine(MARK)); continue; }
            way = Json.str(m, "way", "");
            notes.set(e.getKey(), null, LOCK, "上次读的时候，车机重启了。熄过火或刚更新过，点“再试”");
        }
        if (way != null) h.warn(lock() + "。那时走的是" + way); else if (out) exited(boot);
    }

    /** 锁住的原因，没锁是空的 */
    private String lock() { return notes.str(LOCK, ""); }

    /** 车机没重启，只是应用没了：和总线多半没关系，接着读。短时间里一再这样，就一次比一次等得久 */
    private void exited(String boot) {
        Map<String, Object> x = Json.obj(notes.raw(notes.mine(EXIT)));
        long now = h.up();
        int n = boot.equals(Json.str(x, "boot", "")) && now - Json.num(x, "at", 0) < AGO ? (int) Json.num(x, "n", 0) + 1 : 0;
        long ms = REST[Math.min(n, REST.length - 1)];
        rest = now + ms;
        notes.set(notes.mine(MARK), null, notes.mine(EXIT), Json.map("boot", boot, "at", now, "n", n));
        h.warn("上次读着的时候应用退出了" + (ms == 0 ? "，接着读" : "，连着第 " + (n + 1) + " 次，" + ms / 1000 + " 秒后再读"));
    }

    // ------------------------------------------------------------ 开、关

    public synchronized void start() {
        if (worker != null) return;
        final Thread old = before;
        hub = h.hub();
        told = null;
        from = want = h.up();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                // 上一个还在断开：等它走了再连，不能同时有两条
                try { if (old != null) old.join(3000); } catch (InterruptedException e) { return; }
                loop();
            }
        }, "bus");
        t.setDaemon(true);
        worker = before = t;
        t.start();
    }

    /** 不等它断开：断开由它自己的线程做，最多几十毫秒 */
    public synchronized void stop() {
        worker = null;
        unmark();
        if (hub != null) hub.off(Rule.Kind.BUS);
    }

    /** 车主关掉了 */
    public synchronized void off() {
        tell(all(OFF));
        stop();
    }

    /** 仿真器用它模拟断电和崩溃：那一笔留着 */
    public synchronized void kill() {
        worker = null;
        marked = "";
    }

    boolean mine() { return worker == Thread.currentThread(); }

    /** 问到地址了，开始收。已经关掉了返回 false */
    synchronized boolean begin() {
        if (mine()) hub.on(Rule.Kind.BUS);
        return mine();
    }

    private final Runnable again = new Runnable() {
        @Override public void run() {
            stop();
            rest = 0;
            notes.set(LOCK, null, "busGood", null, "busGoodAsk", null, notes.mine(EXIT), null, "busMiss", null, "busSlow", null);
            start();
        }
    };

    // ------------------------------------------------------------ 说给人听

    /** 和关掉排着队：不然“已关掉”说完了，旧的线程又补一句“正在连接” */
    synchronized void say(String s, boolean stuck) { if (mine()) h.state(s, stuck ? "再试" : null, stuck ? again : null); }

    /** 还没连上，或者不该连：四项都没有数，是同一个原因。只要第一句 */
    private static Map<String, Object> all(String why) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (What w : Valid.KEYS) m.put(w.name(), why.split("。")[0]);
        return m;
    }

    /** 关掉以后，旧的线程不能再改它 */
    synchronized void why(Map<String, Object> m) { if (mine()) tell(m); }

    private void tell(Map<String, Object> m) { if (!m.equals(told)) h.why(told = m); }

    /** 怪事只记一次 */
    void once(String s) { if (noted.add(s.replaceAll("[\\d.]+", "#"))) h.warn(s); }

    // ------------------------------------------------------------ 能不能连

    /** 现在为什么不该连，能连返回 null */
    String hold() {
        // 在另一个进程里关掉的，这边也停
        if (!notes.on()) return OFF;
        String lock = lock();
        if (!lock.isEmpty()) return lock;
        if (h.safe()) return "安全模式下不读";
        long now = h.up();
        boolean alone = alone(), never = alone && h.link() == 0, sure = good(false) + good(true) > 0;
        if (tape == null && !h.needed(Needs.BUS | Needs.SLOW | Needs.TRY) && !(alone && (sure || never) && h.needed(Needs.LOG))) {
            want = now;
            return Why.REST;
        }
        if (now < rest) return "应用连着退出了几次，过一会儿再读";
        if (alone && (sure ? never && now - from <= FIRST : !never || now - want < ALONE)) return "等实车数据";
        double ign = h.ignition();
        if (ign == ign && ign != 4) return "没上电";
        return may(false) || may(true) ? null : never ? "头一次要停好车" : "头一次要停好车、挂 P 挡";
    }

    /** 日志读不到。只有日志来了一行才续这个时刻，适配服务和总线都不续。采集的时候是让给它读了，不算 */
    boolean alone() {
        long link = h.link();
        return !h.busy() && (link == 0 || h.up() - link > LINK);
    }

    private static String key(boolean raw) { return raw ? "busGood" : "busGoodAsk"; }

    private double good(boolean raw) { return notes.num(key(raw), 0); }

    /** 这条路现在能不能走：没走过的要停稳了。采集停好才开始，可它一开始就看不到挡位了 */
    boolean may(boolean raw) {
        if (!raw && h.boot().equals(Json.str(miss(), "boot", "")) && Json.num(miss(), "n", 0) >= MISSES) return false;
        return good(raw) > 0 || h.parked() || tape != null && h.up() - tapeAt < START || blind(raw);
    }

    /**
     * 日志从启动起一行都没有过，挡位无从知道：等够了，没有谁说车在走，就当停着。
     * 正走着的这条，总线自己说开起来了也不断：一断又不知道了，会断断续续一直连。
     */
    private boolean blind(boolean raw) {
        long now = h.up();
        if (!alone() || h.link() > 0 || now - want < ALONE) return false;
        return marked.contains(BusRun.CALL[raw ? 1 : 0]) ? !h.moving(false) : !h.moving(true) && h.gear() == null;
    }

    private Map<String, Object> miss() { return Json.obj(notes.raw("busMiss")); }

    /** 信号服务这次没用上。下次还试，一次开机里连着几次就算了 */
    void missed() {
        Map<String, Object> m = miss();
        String boot = h.boot();
        notes.set("busMiss", Json.map("boot", boot, "n", boot.equals(Json.str(m, "boot", "")) ? Json.num(m, "n", 0) + 1 : 1));
    }

    void answered() { if (notes.raw("busMiss") != null) notes.set("busMiss", null); }

    /** 这台车限了信号服务的次数，转速一秒才给一次。换了系统版本再看一遍 */
    boolean slow() { return h.build().equals(notes.str("busSlow", "")); }

    void slowed() {
        if (slow()) return;
        notes.set("busSlow", h.build());
        h.info("信号服务隔好一会儿才给一次转速，指针要用时改听原始报文");
    }

    // ------------------------------------------------------------ 车机会不会因此重启

    synchronized void mark(String way, boolean raw) {
        if (!mine() || marked.contains(way) || good(raw) >= PROVEN) return;
        marked += (marked.isEmpty() ? "" : "、") + way;
        notes.set(notes.mine(MARK), Json.map("boot", h.boot(), "way", marked));
    }

    private void unmark() {
        if (!marked.isEmpty()) notes.set(notes.mine(MARK), null);
        marked = "";
    }

    /** 这条路走了一阵没事。all 是这次走过的都没事了 */
    synchronized void calm(boolean raw, boolean all) {
        if (!mine()) return;
        if (good(raw) < PROVEN) notes.set(key(raw), good(raw) + 1, notes.mine(EXIT), null);
        if (all) unmark();
    }

    // ------------------------------------------------------------ 采集

    /**
     * 采集时把整条报文交给 t，null 是不要了。all 是每个编号都要，不然只要车型配置里写了的。
     * 这时候走原始报文，画面上的数照样有。和上次一样的不给，一个编号一秒最多五条，最后那条一定给；返回以后不会再叫原来那个 t。
     */
    public void tape(Tap t, boolean all) {
        CarFile car = h.hub().car();
        Set<Integer> only = all ? null : new HashSet<Integer>(car.record);
        if (!all) for (Rule r : car.bus) only.add(r.at);
        BusTape old = tape;
        tapeAt = h.up();
        tape = t == null ? null : new BusTape(t, only);
        if (old != null) old.end();
    }

    BusTape tape() { return tape; }

    // ------------------------------------------------------------ 连、等、再连

    private void loop() {
        int bad = 0;
        while (mine()) {
            String why = hold();
            if (why != null) {
                why(all(why));
                say(why, !lock().isEmpty() || h.up() < rest);
                bad = 0;
                nap(500);
                continue;
            }
            why(all("正在连接"));
            boolean ours = notes.take();
            say(ours ? "正在连接" : "等另一边断开", false);
            if (!ours) { nap(200); continue; }
            long at = h.up(), wait = 0;
            try { (run = new BusRun(this, h, hub)).run(); }
            catch (IOException e) {
                if (h.up() - at > GOOD) bad = 0;
                wait = WAIT[Math.min(bad++, WAIT.length - 1)];
                why = "没读到：" + (Why.own(e) == null ? "出错了" : e.getMessage());
                h.warn(why);
            } catch (RuntimeException e) {
                h.crash(e);
                why = "出错了，先停下";
            } finally { notes.free(); }
            String no = why == null ? hold() : why;
            synchronized (this) {
                if (!mine()) return;
                why(all(no == null ? "正在连接" : no));
                unmark();
                hub.off(Rule.Kind.BUS);
            }
            if (why == null) continue;
            say(why, true);
            if (wait == 0) return;
            BusTape t = tape;
            for (long to = h.up() + wait; mine() && h.up() < to && hold() == null && (tape == null || tape == t); ) nap(200);
        }
    }

    static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    /** 给诊断看 */
    public Map<String, Object> facts() {
        BusRun r = run;
        return r == null ? null : r.facts();
    }
}
