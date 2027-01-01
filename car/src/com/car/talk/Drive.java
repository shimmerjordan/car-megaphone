package com.car.talk;

import com.car.talk.link.Log;
import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.CarShelf;
import com.cockpitlab.core.car.Track;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.sig.BusFeed;
import com.cockpitlab.core.sig.BusHost;
import com.cockpitlab.core.sig.BusNotes;
import com.cockpitlab.core.sig.Hub;
import com.cockpitlab.core.sig.Motion;
import com.cockpitlab.core.sig.Needs;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * 声浪跟着真车走要的数从哪来：车速、挡位、踏板、刹车、发动机转速和扭矩。
 *
 * 座舱开着，拿它读好的（{@link Link}）；没开，自己起一份只读的车内总线（座舱的 {@link BusFeed}），只订这几样。
 * 两个进程不会各连一条：换的时候先断开，头几次连接的保险也记在一起。
 * 总线上没有的，照车外日志里的来，那是鸣野本来就在听的；油门再没有，就由 {@link Revs} 照车速估。
 * 只有「跟随行车」响着的时候才有它：一条线程，最多一条连接。不跟了马上断，什么都不留。
 */
final class Drive implements BusHost, Runnable {
    private static final String TAG = "Drive";

    /** 座舱那一头，在 Drive 自己的线程上叫，可以等 */
    interface Link {
        /** 座舱正在跑，能说上话 */
        boolean on();
        /** 第 after 号以后变了的数，{@link com.cockpitlab.core.sig.Live#diff} 那种 JSON；没有新的是空的，它没了是 null */
        String pull(long after);
        /** 这几样（{@link Needs#of} 认得的写法）接着要用，半分钟里有效 */
        void need(String names);
    }
    /** 没有座舱的时候是 null */
    static volatile Link cockpit;

    /** 系统给的，和车外日志里的。都要马上回答 */
    interface Car extends CarShelf.Box {
        /** 开机以来的毫秒数；哪一次开机；车机系统是哪一版。写法和座舱的一样，不然保险对不上 */
        long up();
        String boot();
        String build();
        /** 座舱的目录 */
        File home();
        /** 名字服务在哪，null 是照车型配置里写的 */
        List<String> at();

        /** 日志最近一次有新的一行是什么时候，0 = 还没有过 */
        long link();
        /** 车速，开着开着没有新的了是 -1；多久以前说的 */
        float road();
        long roadAge();
        /** 仪表上的整数车速，场景、判断开没开着用的那个 */
        int kmh();
        /** 挡杆：0 不知道，1 P，2 R，3 N，4 D；变速箱在第几挡；在 M 挡 */
        int lever();
        int cog();
        boolean manual();
        /** 刹车踩没踩，踏板百分比。-1 = 不知道 */
        int foot();
        int pedal(boolean gas);
        /** 1 断电，3 ACC，4 通电，-1 不知道 */
        int ignition();
    }

    /** 总线的车速一秒几十次，这么久以内的直接用；再旧就看日志里的是不是更新 */
    private static final long NEAR = 500;
    /** 日志这么久没动静，就不能照它说的当车停着 */
    private static final long LINK = 6000;
    /** 隔这么久跟座舱说一次还要用 */
    private static final long AGAIN = 5000;
    /** 多久看一次座舱开没开；从它那里多久取一次 */
    private static final long LOOK = 300, PULL = 40;
    /** 坦克 400 的发动机最大扭矩 380 牛米，平常到不了；这么多就算使足了劲 */
    private static final double FULL = 330;

    private static volatile Drive now;
    /** 正跟着的，没有在跟是 null */
    static Drive now() { return now; }

    /** 开始跟着；null 是不跟了。已经是这样就什么都不做 */
    static synchronized void follow(Car c) {
        Drive d = now;
        if (c == null) {
            now = null;
            if (d != null) d.close();
        } else if (d == null) {
            now = d = new Drive(c);
            Thread t = new Thread(d, "drive");
            t.setDaemon(true);
            t.start();
        }
    }

    private final Car car;
    private final Motion m = new Motion();
    private Hub hub;
    private BusNotes notes;
    private List<String> servers;
    private BusFeed feed;
    /** 正从座舱拿；这台车有总线可读；开关关着；刚拨过开关 */
    private volatile boolean theirs, own, off, flip;
    /** 自己这一份试着起过了 */
    private boolean tried;
    /** 上次跟座舱说还要用是什么时候 */
    private long asked;
    /** 总线现在什么情况；能点「再试」时按了做什么 */
    private volatile String say = "";
    private volatile Runnable again;
    /** 总线上最近一次有车速是什么时候 */
    private volatile long spedAt;

    private Drive(Car c) { car = c; }

    private boolean mine() { return now == this; }

    // ---------------------------------------------------------------- 从哪拿

    @Override public void run() {
        while (mine()) {
            long ms = LOOK;
            try { if (look()) ms = PULL; }
            catch (RuntimeException e) { Log.w(TAG, "这一次没取到: " + e); }
            nap(ms);
        }
    }

    /** 看一眼座舱开没开，开着就取一次。@return 取到了，马上再来 */
    private boolean look() {
        Link l = cockpit;
        boolean there = l != null && l.on();
        if (there != theirs) { close(); m.clear(); theirs = there; tried = false; asked = 0; say = ""; }
        if (!there) {
            if (flip) { flip = false; close(); m.clear(); tried = false; say = ""; }
            if (!tried) { tried = true; open(); }
            return false;
        }
        long t = car.up();
        if (asked == 0 || t - asked > AGAIN) { asked = t; l.need(Motion.NEED); }
        String s = l.pull(m.after());
        if (s != null) m.take(s, car.up());
        return s != null;
    }

    private static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    /** 座舱的哪份车型配置管这台车。没有、或者里面没写总线的是 null */
    static CarFile rules(Car c) {
        CarShelf s = new CarShelf(c.home(), c);
        return s.now().fits(c.model()) || s.picked() ? Motion.rules(s.now()) : null;
    }

    /** 自己连总线 */
    private void open() {
        CarFile f = rules(car);
        own = f != null;
        if (f == null) return;
        off = !sets().bool("bus", true);
        if (off) return;
        List<String> at = car.at();
        servers = at != null ? at : f.servers;
        hub = new Hub(new Track(f), m);
        notes = new BusNotes(car.home(), "Howl");
        synchronized (this) {
            if (!mine()) return;
            feed = new BusFeed(this);
            feed.start();
        }
    }

    private Prefs sets() { return new Prefs(new File(car.home(), "settings.json")); }

    /** 读不读总线。和座舱里「读转速、油门和水温」是同一个开关，座舱开着时在那边拨 */
    void allow(boolean on) {
        if (theirs || !own) return;
        sets().set("bus", on);
        off = !on;
        flip = true;
    }

    /** 断开。由总线自己的线程断，最多几十毫秒，这里不等 */
    private synchronized void close() {
        if (feed != null) feed.stop();
        feed = null;
        again = null;
    }

    // ---------------------------------------------------------------- 交给声浪

    /** 现在的数。放声音的线程几十毫秒来一次 */
    void fill(Revs v) {
        long t = car.up(), age = m.age(What.speed, t);
        double s = m.num(What.speed, t), log = car.road();
        boolean bus = s == s && (age <= NEAR || log < 0 || age <= car.roadAge());
        double road = bus ? s : log;
        if (bus) spedAt = t;
        /* 车速断了就留着刚才的挡位，落回怠速的路上不换挡 */
        if (road >= 0) {
            String g = m.gear(t);
            char c = g.isEmpty() ? 0 : g.charAt(0);
            v.lever = c == 0 ? car.lever() : c == 'M' ? 4 : "PRND".indexOf(c) + 1;
            v.real = g.length() > 1 ? g.charAt(1) - '0' : Math.max(0, car.cog());
            v.manual = c == 0 ? car.manual() : c == 'M';
        }
        double p = m.num(What.pedal, t), b = m.num(What.brake, t);
        v.throttle = p == p ? (int) Math.round(p) : car.pedal(true);
        v.brakePct = car.pedal(false);
        v.foot = b == b ? (int) b : car.foot();
        /* 发动机状态先变、转速后掉，早 0.1 秒知道就能换得平顺。转着才有力可看；没有扭矩就看节气门 */
        double e = m.num(What.eng, t), n = m.num(What.rpm, t), q = m.num(What.torque, t), k = m.num(What.throttle, t);
        double rpm = e == e && e != 2 ? 0 : n == n ? n : -1;
        v.force = rpm <= 0 ? -1 : q == q ? Math.max(0, Math.min(1, q / FULL)) : k == k ? k / 100 : -1;
        v.engine = rpm;
        v.road = road;
    }

    /** 总线上这么久以内有过车速 */
    boolean within(long ms) { return spedAt > 0 && car.up() - spedAt <= ms; }
    /** 一行日志都没有的车，总线要等一分钟才敢连 */
    boolean waits() { return !theirs && link() == 0 && !say.isEmpty(); }

    /** 给界面看：bus 总线上的数正用着；why 为什么没用上，空的是这款车没有；again 能点「再试」；sw 开关：0 不归这里管，1 关着，2 开着 */
    JSONObject json() throws JSONException {
        long t = car.up();
        boolean on = false;
        for (What w : new What[]{What.speed, What.pedal, What.rpm}) on |= !Double.isNaN(m.num(w, t));
        return new JSONObject().put("bus", on).put("why", on ? "" : theirs ? m.why(What.rpm) : say).put("again", again != null).put("sw", theirs || !own ? 0 : off ? 1 : 2);
    }

    void again() { Runnable r = again; if (r != null) r.run(); }

    // ---------------------------------------------------------------- 总线那几个类要的

    @Override public long up() { return car.up(); }
    @Override public String boot() { return car.boot(); }
    @Override public String build() { return car.build(); }
    @Override public List<String> at() { return servers; }
    @Override public Hub hub() { return hub; }
    @Override public BusNotes notes() { return notes; }
    @Override public boolean needed(int what) { return (what & Needs.BUS) != 0; }
    @Override public long often() { return 20; }
    @Override public boolean safe() { return false; }
    @Override public boolean busy() { return false; }
    @Override public long link() { return car.link(); }
    @Override public boolean parked() { return link() > 0 && up() - link() < LINK && car.lever() == 1 && car.kmh() < 1; }
    @Override public boolean moving(boolean own) { return car.kmh() >= 3 || own && m.num(What.speed, up()) >= 3; }
    @Override public String gear() { int i = car.lever(); return i < 1 ? null : "PRND".substring(i - 1, i); }
    @Override public double ignition() { int i = car.ignition(); return i < 0 ? Double.NaN : i; }
    @Override public double[] engine() { return null; }
    @Override public void beat(long now) { }
    @Override public void why(Map<String, Object> m) { }
    @Override public void state(String text, String action, Runnable go) { say = text; again = go; }
    @Override public void info(String s) { Log.i(TAG, s); }
    @Override public void warn(String s) { Log.w(TAG, s); }
    @Override public void step(String s) { Log.i(TAG, s); }
    @Override public void crash(Throwable e) { Log.w(TAG, "读总线出错了: " + e); }
}
