package com.cockpitlab.core.guard;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 投屏保护。思路和换显示器分辨率时的“15 秒内不确认就还原”一样，再加上断电也不丢的标记：
 *
 * 1. 每次开窗前先把“正要投到哪块屏”落盘。之后车机重启或应用崩溃，下次启动就能看见这个标记，
 *    知道是哪一步出的事，并把那块屏锁住，不会再自动投。
 * 2. 没有确认过的屏只能试投，时间到自动收回。
 * 3. 应用短时间内连续起不来，进入安全模式：不投屏、不连车辆接口，只留日志和调试。
 *
 * 主动退出、换版本都不算出事：换版本时系统会先把正在跑的收掉。
 */
public final class Guard {
    public static final String OFF = "off";
    public static final String TRIAL = "trial";
    public static final String ON = "on";
    public static final String LOCKED = "locked";
    /** 连接车辆接口，也当作有风险的一步来保护 */
    public static final String LINK = "carlink";

    public static final long TRIAL_MS = 15000;
    /** 副屏的网页头一次打开要几秒。画面出来以前不算试投的时间，最多等这么久 */
    public static final long APPEAR_MS = 25000;
    /** 投屏稳定这么久以后再断电，就当作正常熄火 */
    public static final long STABLE_MS = 120000;
    private static final long CLEAN_MS = 60000;
    private static final long LOOP_WINDOW_MS = 10 * 60000;
    private static final int LOOP_COUNT = 3;

    public interface Clock {
        long wall();
        /** 开机后的毫秒数，不受改时间影响 */
        long up();
        /** 每次开机都不同的编号 */
        String bootId();
        /** 每次安装或升级都不同的编号 */
        String installId();
    }

    public static final class Out {
        public final String name;
        public String state = OFF;
        public int display = -1;
        public String sign = "";
        public String lockReason = "";
        public long openedUp;
        /** 窗口开了，画面还没出来；画面是什么时候出来的 */
        boolean waiting;
        long shownUp;
        boolean stable;
        long nextBeat;

        Out(String name) { this.name = name; }
    }

    public static final class Refused extends Exception {
        public final String code;
        public Refused(String code, String msg) { super(msg); this.code = code; }
    }

    private final Prefs prefs;
    private final Clock clock;
    private final Map<String, Out> outs = new LinkedHashMap<String, Out>();
    private final long startUp;
    private boolean safeMode;
    private boolean clean;
    private final List<String> findings = new ArrayList<String>(), notes = new ArrayList<String>();

    public Guard(Prefs prefs, Clock clock, String... names) {
        this.prefs = prefs;
        this.clock = clock;
        this.startUp = clock.up();
        for (String n : names) outs.put(n, new Out(n));
        outs.put(LINK, new Out(LINK));
        recover();
        noteStart();
    }

    // ------------------------------------------------------------ 启动时检查上次的结局

    private void recover() {
        for (Out o : outs.values()) {
            String lock = prefs.str("lock." + o.name, "");
            Object mk = prefs.raw("mark." + o.name);
            if (mk instanceof Map) {
                Map<String, Object> m = Json.obj(mk);
                boolean rebooted = !clock.bootId().equals(Json.str(m, "boot", ""));
                boolean stable = Json.bool(m, "stable", false);
                int d = (int) Json.num(m, "display", -1);
                double sec = (Json.num(m, "beatUp", 0) - Json.num(m, "openUp", 0)) / 1000.0;
                // 看门狗退出前写下的原因；空的说明是突然没的
                String why = Json.str(m, "why", "");
                boolean swapped = !rebooted && why.isEmpty() && replaced();
                if (stable || swapped) {
                    String s = label(o.name) + "：上次稳定运行后";
                    if (swapped) notes.add(label(o.name) + "：上次用着的时候换了版本");
                    else if (why.isEmpty()) notes.add(s + (rebooted ? "随车机关机结束" : "应用退出"));
                    else findings.add(s + why + "，应用自己退出了");
                    prefs.set("mark." + o.name, null);
                } else if (o.name.equals(LINK) && !why.isEmpty()) {
                    // 界面卡住和车辆接口没有关系，它在自己的线程上
                    prefs.set("mark." + o.name, null);
                } else if (Json.str(m, "sign", "").equals(prefs.str("trust." + o.name, "?"))
                        && forgive(o.name)) {
                    // 这块屏已经稳定用过两次以上，一次两分钟内的中断多半是短途熄火，先记一笔；连续两次才锁
                    findings.add(label(o.name) + "：上次不到两分钟就结束，可能是短途熄火，这次先不锁");
                    prefs.set("mark." + o.name, null, "bad." + o.name, 1);
                } else {
                    boolean link = o.name.equals(LINK);
                    lock = (link ? "上次连接车辆接口，" : "上次投到显示屏 " + d + "，") + (!why.isEmpty() ? why + "，应用自己退出，把原车画面还了回来。"
                            : (sec < 1.5 ? link ? "刚连上" : "刚打开窗口" : "大约 " + Math.round(sec) + " 秒后")
                            + (rebooted ? "车机就重启了。自己熄火的话，可以直接解除。" : "应用就退出了。"));
                    findings.add(label(o.name) + "：" + lock);
                    prefs.set("mark." + o.name, null, "lock." + o.name, lock, "trust." + o.name, null, "good." + o.name, null, "bad." + o.name, null);
                    // 先不自己投。原来开着的记一笔，等车主再确认一次画面正常就开回来，不然没人知道它被关了
                    if (!link && prefs.bool("auto", true)) prefs.set("auto", Boolean.FALSE, "autoBack", Boolean.TRUE);
                }
            }
            if (!lock.isEmpty()) {
                o.state = LOCKED;
                o.lockReason = lock;
            }
        }
    }

    /** 上次启动以后换过版本 */
    private boolean replaced() {
        List<Object> l = Json.arr(prefs.raw("starts"));
        String was = l.isEmpty() ? "" : Json.str(Json.obj(l.get(l.size() - 1)), "app", "");
        return !was.isEmpty() && !was.equals(clock.installId());
    }

    private void noteStart() {
        List<Object> keep = new ArrayList<Object>();
        int badRun = 1;
        String app = clock.installId();
        List<Object> old = Json.arr(prefs.raw("starts"));
        long now = clock.wall();
        for (int i = Math.max(0, old.size() - 8); i < old.size(); i++) keep.add(old.get(i));
        for (int i = keep.size() - 1; i >= 0; i--) {
            Map<String, Object> s = Json.obj(keep.get(i));
            if (Json.bool(s, "ok", false) || !app.equals(Json.str(s, "app", app)) || Math.abs(now - (long) Json.num(s, "t", 0)) > LOOP_WINDOW_MS) break;
            badRun++;
        }
        safeMode = badRun >= LOOP_COUNT || prefs.bool("safeMode", false);
        if (safeMode) findings.add(badRun >= LOOP_COUNT ? "应用最近连续 " + badRun + " 次没撑过一分钟，已进入安全模式" : "还在安全模式，要手动解除");
        keep.add(Json.map("t", now, "ok", false, "app", app));
        prefs.set("starts", keep, "safeMode", safeMode);
    }

    /** 把这次启动记成“没问题”。调用方负责写盘 */
    private List<Object> okStarts() {
        List<Object> st = new ArrayList<Object>(Json.arr(prefs.raw("starts")));
        if (st.isEmpty()) return st;
        Map<String, Object> last = new LinkedHashMap<String, Object>(Json.obj(st.get(st.size() - 1)));
        last.put("ok", true);
        st.set(st.size() - 1, last);
        return st;
    }

    /** 用户自己退出，用了不到一分钟也不算起不来 */
    public synchronized void quit() {
        if (clean) return;
        clean = true;
        prefs.set("starts", okStarts());
    }

    /** 上次出了什么事，要让用户看到的 */
    public synchronized List<String> findings() { return new ArrayList<String>(findings); }
    /** 上次正常结束，只记日志 */
    public synchronized List<String> notes() { return new ArrayList<String>(notes); }
    public synchronized boolean safeMode() { return safeMode; }

    public synchronized void leaveSafeMode() {
        safeMode = false;
        prefs.set("safeMode", Boolean.FALSE, "starts", new ArrayList<Object>());
        clean = true;
    }

    // ------------------------------------------------------------ 投屏

    public synchronized Out out(String name) { return outs.get(name); }
    /** 各路投屏，不含车辆接口 */
    public synchronized List<Out> all() {
        List<Out> a = new ArrayList<Out>(outs.values());
        a.remove(outs.get(LINK));
        return a;
    }

    private static String label(String name) { return name.equals(LINK) ? "车辆接口" : name.equals("cluster") ? "仪表" : name.equals("hud") ? "HUD" : name; }

    /** 准备连接车辆接口。通过后标记已落盘 */
    public synchronized void beginLink() throws Refused {
        Out o = outs.get(LINK);
        if (safeMode) throw new Refused("safe", "安全模式下不连车辆接口，先解除安全模式");
        if (o.state.equals(LOCKED)) throw new Refused("locked", o.lockReason);
        if (o.state.equals(ON)) return;
        mark(o, -1, LINK);
        o.state = ON;
        prefs.set("trust." + LINK, LINK);
    }

    private void mark(Out o, int display, String sign) throws Refused {
        long up = clock.up();
        boolean saved = prefs.set("mark." + o.name, Json.map("boot", clock.bootId(), "display", display, "sign", sign,
                "openUp", up, "beatUp", up, "openWall", clock.wall(), "stable", false));
        // 标记写不进去就不做：否则真出了重启，下次不会知道，会再来一遍
        if (!saved) throw new Refused("disk", "保护标记存不进去，先不继续。" + prefs.error());
        o.display = display;
        o.sign = sign;
        o.openedUp = up;
        o.waiting = false;
        o.shownUp = 0;
        o.nextBeat = up + 1000;
        o.stable = false;
    }

    public boolean trusted(String name, String sign) { return sign.equals(prefs.str("trust." + name, "")); }

    /**
     * 准备开窗。通过后标记已经落盘，调用方才能真正创建窗口。
     * parked：TRUE 停着，FALSE 在走，null 判断不了；saidParked：用户手动确认过已停车。
     */
    public synchronized String begin(String name, int display, String sign, Boolean parked, boolean saidParked) throws Refused {
        Out o = outs.get(name);
        if (o == null || name.equals(LINK)) throw new Refused("bad", "没有这个输出：" + name);
        if (safeMode) throw new Refused("safe", "安全模式下不能投屏，先解除安全模式");
        if (o.state.equals(LOCKED)) throw new Refused("locked", "这块屏已锁住：" + o.lockReason);
        if (!o.state.equals(OFF)) throw new Refused("busy", "已经在投了，先停止再换");
        for (Out x : outs.values()) {
            if (x != o && !x.state.equals(OFF) && !x.state.equals(LOCKED) && x.display == display)
                throw new Refused("busy", "显示屏 " + display + " 正被另一路使用");
        }
        boolean known = trusted(name, sign);
        if (!known) {
            if (Boolean.FALSE.equals(parked)) throw new Refused("moving", "车没有停在 P 挡。第一次试投要停好、挂 P 挡");
            if (parked == null && !saidParked) throw new Refused("ask", "读不到车速和挡位，请先确认车已停好、挂 P 挡");
        }
        mark(o, display, sign);
        o.state = known ? ON : TRIAL;
        return o.state;
    }

    /** 用户看到画面正常，确认保留 */
    public synchronized void confirm(String name) throws Refused {
        Out o = outs.get(name);
        if (o == null || !o.state.equals(TRIAL)) throw new Refused("state", "现在没有在试投");
        o.state = ON;
        boolean back = prefs.bool("autoBack", false);
        prefs.set("trust." + name, o.sign, "good." + name, null, "bad." + name, null, "autoBack", null, "auto", back ? Boolean.TRUE : prefs.raw("auto"));
    }

    /** 窗口已正常关闭 */
    public synchronized void end(String name) {
        Out o = outs.get(name);
        if (o == null || o.state.equals(LOCKED)) return;
        o.state = OFF;
        o.display = -1;
        prefs.set("mark." + name, null);
    }

    /** 开窗时直接抛了异常：窗口没出来，但这块屏不能再自动投 */
    public synchronized void failed(String name, String why) {
        Out o = outs.get(name);
        if (o != null) lock(o, "打开窗口失败：" + why);
    }

    private void lock(Out o, String why) {
        o.state = LOCKED;
        o.lockReason = why;
        o.display = -1;
        prefs.set("mark." + o.name, null, "lock." + o.name, why, "trust." + o.name, null, "good." + o.name, null, "bad." + o.name, null);
    }

    /** 稳定用过两次以上、上一次也没出事的屏，偶尔一次不正常先不锁 */
    private boolean forgive(String name) { return prefs.num("good." + name, 0) >= 2 && prefs.num("bad." + name, 0) < 1; }

    /** 投着投着那块屏不取画面了，窗口已收回。返回是否锁住 */
    public synchronized boolean broke(String name, String why) {
        Out o = outs.get(name);
        if (o == null) return false;
        if (o.state.equals(ON) && forgive(name)) {
            o.state = OFF;
            o.display = -1;
            prefs.set("mark." + name, null, "bad." + name, 1);
            return false;
        }
        lock(o, why);
        return true;
    }

    public synchronized void unlock(String name) {
        Out o = outs.get(name);
        if (o == null || !o.state.equals(LOCKED)) return;
        o.state = OFF;
        o.lockReason = "";
        prefs.set("lock." + name, null);
    }

    /** 窗口开了、画面还要等一会儿（true），画面出来了（false）。不说的，当它一开就有画面 */
    public synchronized void waiting(String name, boolean yes) {
        Out o = outs.get(name);
        if (o == null || o.waiting == yes) return;
        o.waiting = yes;
        if (!yes) o.shownUp = clock.up();
    }
    public synchronized boolean waiting(String name) { Out o = outs.get(name); return o != null && o.waiting; }

    /** 试投到什么时候为止 */
    private static long until(Out o) { return o.waiting ? o.openedUp + APPEAR_MS : Math.max(o.openedUp, o.shownUp) + TRIAL_MS; }

    /** 试投还剩多少秒，不在试投返回 -1 */
    public synchronized int trialLeft(String name) {
        Out o = outs.get(name);
        if (o == null || !o.state.equals(TRIAL)) return -1;
        return (int) Math.max(0, Math.ceil((until(o) - clock.up()) / 1000.0));
    }

    /** 界面线程每秒调用一次，不碰磁盘。返回需要立刻收回的输出。 */
    public synchronized List<String> tick() {
        List<String> close = new ArrayList<String>();
        for (Out o : outs.values()) if (o.state.equals(TRIAL) && clock.up() >= until(o)) close.add(o.name);
        return close;
    }

    private Map<String, Object> edit(String key, Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>(Json.obj(prefs.raw(key)));
        m.putAll(Json.map(kv));
        return m;
    }

    /**
     * 后台线程每秒调用一次，把“还活着”记进标记。间隔越来越长，两分钟稳定后就不再写，不磨车机的闪存。
     * 改内存时拿锁，写磁盘时不拿：界面线程每一帧都要问 out()，不能让它等磁盘。
     */
    public void beat() {
        long v = 0;
        synchronized (this) {
            long up = clock.up();
            if (!clean && up - startUp >= CLEAN_MS) {
                clean = true;
                v = prefs.put("starts", okStarts());
            }
            for (Out o : outs.values()) {
                if (o.stable || !o.state.equals(TRIAL) && !o.state.equals(ON)) continue;
                long age = up - o.openedUp;
                if (o.state.equals(ON) && age >= STABLE_MS) {
                    o.stable = true;
                    v = prefs.put("mark." + o.name, edit("mark." + o.name, "beatUp", up, "stable", true),
                            "good." + o.name, prefs.num("good." + o.name, 0) + 1, "bad." + o.name, null);
                } else if (up >= o.nextBeat) {
                    o.nextBeat = up + Math.max(1000, age / 4);
                    v = prefs.put("mark." + o.name, edit("mark." + o.name, "beatUp", up));
                }
            }
        }
        if (v > 0) prefs.flush(v);
    }

    /** 应用马上要自己退出：把原因写进标记，下次启动时能说清楚 */
    public void leaving(String why) {
        long v = 0;
        synchronized (this) {
            for (Out o : outs.values())
                if (o.state.equals(TRIAL) || o.state.equals(ON)) v = prefs.put("mark." + o.name, edit("mark." + o.name, "why", why));
        }
        if (v > 0) prefs.flush(v);
    }
}
