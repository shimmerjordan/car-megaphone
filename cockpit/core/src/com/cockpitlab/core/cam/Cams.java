package com.cockpitlab.core.cam;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer.Halt;
import com.cockpitlab.core.net.HttpServer.Req;
import com.cockpitlab.core.net.HttpServer.Res;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.sig.SignalStore;
import com.cockpitlab.core.theme.Theme;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 车上的摄像头：手机远程看、打转向时弹出那一侧、悬浮窗、网页画面里要的一块。
 *
 * 画面只有车身四周那四路（Around），编号 q4 到 q7，“环视摄像头”打开以后才有。安卓开放给应用的那几路在车上是黑的，不用。
 * 小窗都是系统的悬浮窗，离开本应用也在。
 * 头几次打开摄像头和第一次投屏一样小心：先记下“正要打开”，之后车机重启或者应用没了，下次就先停用，等人点了再试。
 *
 * 界面能办的事（act）：
 *   camSet {set}       改设置，有哪些见 SET。ring 是“环视摄像头”，只能在车机上打开；打开时先去查这台车能不能用（state 里 ring.busy），查完才算开
 *   camSeat {id, seat} 这一路是哪边：front、rear、left、right，空的是不用
 *   camSure            环视四路的位置看过了，是对的。没点过这个、也没自己认过位置，不能打开转向小窗
 *   camLook {id, look} 怎么摆：view（raw 原样、flat 平视、back 后视）、turn、flip、zoom、x、y，只写要改的
 *   camTry {side}      不打转向也看一下：left、right，空的是收掉
 *   camWindow          去要悬浮窗权限
 *   camAgain           停用以后重新启用
 *
 * state() 里每一路（list）除了位置和摆法，还有 run：on 已请它录、live 有画面、users 几处在看、fps、kbps、first 等第一张用了几毫秒、
 * lost 丢了几个包、dropped 扔了几张、tries 连着几次没成、port 收在哪个端口、came 一共来了几个包、fileKB 和 logKB 那边的画面文件和日志多大；
 * bad 是为什么没有画面。
 */
public final class Cams implements Eyes.Back, Around.Host {
    public static final String[] SEATS = {"front", "rear", "left", "right"}, NAMES = {"前", "后", "左", "右"};
    private static final Map<String, Object> SET = Json.map("ring", false, "remote", true, "turn", false, "turnAt", "center", "turnPos", "side", "turnView", Eyes.Look.BACK, "turnSize", 1, "turnKeep", 0,
            "float", false, "floatWhat", "gauge", "floatSize", 1, "floatX", 0.98, "floatY", 0.06);
    /** 选项只收这几种 */
    private static final Map<String, String> ONLY = only("turnAt", "center|cluster|both", "turnPos", "side|mid", "turnView", "raw|flat|back", "floatWhat", "gauge|front|rear|left|right");
    private static final long TRY_MS = 8000, CALM_MS = 10000, STUCK_MS = 8000, PEEK_MS = 3000, LOST_MS = 4000;
    /** 刚启动时事情多，过这么久才开始热；挂着 P 挡这么久就不热着了；挡位、车速都断了，最多照断之前的算这么久 */
    private static final long BOOT_MS = 20000, PARK_MS = 600000, BLIND_MS = 300000;
    /** 小窗没开出来，隔多久自己再试，一次比一次久 */
    private static final long BAD_MS = 3000, BAD_MOST = 120000;
    /** “原厂的全景开着”这句话最多信多久；车速过了 AVM_FAST 并且持续 AVM_OUT，它早就自己关了：漏听了“关”那一句，不能从此再也不弹 */
    private static final long AVM_MS = 300000, AVM_OUT = 10000;
    private static final double AVM_FAST = 30;
    /** 车速低于这个，一打转向原厂多半要弹全景，开新的一路之前先等等看 */
    private static final double SLOW = 20;
    private static final long POP_MS = 700;
    /** 顺利打开过几次，记在哪 */
    private static final String GOOD = "ringGood";
    /** 顺利打开过这么多次，就不再每次先记一笔 */
    private static final int PROVEN = 3, MOST_SEATS = 8, MOST_SHOWS = 2;
    /** 熄火这么久还没再启动，屏上的画面就停下 */
    private static final long OFF_MS = 30000;
    /** 还没打开环视，要画面的都答这一句 */
    private static final String OFF = "先在“影像”里打开“环视摄像头”";
    private static final String ABOUT = "打开后，有人看时会启动仪表系统里车自带的录像程序，只取画面，没人看就停";
    /** 环视四路各是哪边。照一台坦克 400 上车主认过的来，别的车不敢肯定，所以还是要人看过一眼才能用来打转向 */
    private static final Map<String, Object> GUESS = Json.map("front", "q6", "rear", "q4", "left", "q7", "right", "q5");

    private final Cockpit c;
    private final Eyes eyes;
    private final Around around;
    /** 环视查完了不能用的原因 */
    private volatile String ringWhy;
    private final TurnCam turn = new TurnCam();
    private final Map<String, Eyes.Pane> open = new LinkedHashMap<String, Eyes.Pane>();
    /** 哪一种小窗开不出来，为什么，连着几次了。改了设置马上再试，不改也隔一阵自己再试：badAt 是下次什么时候，0 是没有要试的 */
    private final Map<String, String> bad = new LinkedHashMap<String, String>();
    private final Map<String, Integer> flops = new LinkedHashMap<String, Integer>();
    private volatile long badAt;
    private final List<Seat> seats = new ArrayList<Seat>();
    /** 正在看的几部手机，一部一条。和 seats 用一把锁 */
    private final List<Show> shows = new ArrayList<Show>();
    private final Map<String, String> fault = new LinkedHashMap<String, String>();
    private final Map<String, Peek> peeks = new LinkedHashMap<String, Peek>();
    /** 哪部手机在看设置页上的小图，最近一次是什么时候。和 seats 用一把锁 */
    private final Map<String, Long> glances = new LinkedHashMap<String, Long>();
    private volatile int side, trying;
    private volatile long tryEnd;
    /** 0 没有在留意，-1 已经记下、等第一张画面，其余是第一张画面的时刻 */
    private long marked;
    /** 网页画面里要的几块，见 spot */
    private final Map<String, Spot> spots = new LinkedHashMap<String, Spot>();
    /** 每个小窗、每一块最后一次告诉它的话 */
    private final Map<String, String> said = new LinkedHashMap<String, String>();
    /** 每个小窗、每一块从什么时候起在等第一张画面。打转向弹的从灯亮起来算 */
    private final Map<String, Long> since = new ConcurrentHashMap<String, Long>();
    /** 几块的清单，给别的线程看的一份 */
    private volatile Spot[] ready = {};
    private volatile boolean cover, dirty = true, stopped, tried;
    private volatile String lock;
    /** 从什么时候起熄着火，0 是没有熄，或者不知道；从什么时候起停着；最近一次知道车停没停；从什么时候起开得快 */
    private long offAt, parkAt, knewAt, fastAt;
    private final long born;
    private volatile boolean asleep;
    /** 已经为哪一次打转向去催过了 */
    private volatile long lit;
    /** 这以前报的“全景开着”不算数了 */
    private volatile long avmOff;

    /** 正在看的一部手机 */
    private static final class Seat {
        String who;
        Res res;
        Line line;
        /** 从什么时候起一直没写出去，0 是没有卡着 */
        volatile long stuck;
    }

    /** 网页画面里的一块：在哪块屏上，要哪一边，怎么摆（空的照平常的来），多大 */
    private static final class Spot {
        final int display, w, h;
        final String seat, view;
        Spot(int display, String seat, String view, int w, int h) { this.display = display; this.seat = seat; this.view = view; this.w = w; this.h = h; }
    }

    /** 设置页上的一格小图：只留最新一张，没人来取就停 */
    private final class Peek implements Eyes.Sink {
        final Eyes.Look look;
        volatile byte[] last;
        /** 最近一次有人来取；什么时候断的，0 是没断 */
        volatile long asked = c.pf.up(), ended;
        private Eyes.Watch from;

        Peek(Eyes.Look look) { this.look = look; }
        @Override public void frame(char kind, byte[] data, long us) { if (kind == 'J') last = data; }
        @Override public void end(String why) { ended = c.pf.up(); last = null; }
        /** 已经不要了就马上关掉 */
        synchronized void from(Eyes.Watch w) { if (ended == 0) from = w; else w.close(); }
        synchronized void close() { ended = c.pf.up(); if (from != null) from.close(); from = null; }
    }

    public Cams(Cockpit c, Eyes eyes) {
        this.c = c;
        this.eyes = eyes;
        born = c.pf.up();
        lock = c.prefs.str("camLock", "");
        Map<String, Object> m = Json.obj(c.prefs.raw("camMark"));
        if (!m.isEmpty()) {
            lock = "上次打开摄像头后，" + (c.pf.bootId().equals(Json.str(m, "boot", "")) ? "应用突然退出了" : "车机重启了") + "。自己熄火或者刚更新的话，点“再试”就行";
            c.prefs.set("camMark", null, "camLock", lock);
            c.box.warn("摄像头", lock);
        }
        around = new Around(c, this);
        if (eyes != null) eyes.back(this);
    }

    private static Map<String, String> only(String... kv) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    // ------------------------------------------------------------ 设置

    private Map<String, Object> set() {
        Map<String, Object> m = new LinkedHashMap<String, Object>(SET);
        m.putAll(Json.obj(c.prefs.raw("cams")));
        return m;
    }

    private boolean on(String k) { return Json.bool(set(), k, false); }

    /** 环视打开了没有 */
    private boolean ring() { return eyes != null && on("ring"); }

    /** 哪个位置用哪一路 */
    private Map<String, Object> seats() {
        Object o = c.prefs.raw("ringSeats");
        return new LinkedHashMap<String, Object>(o == null ? GUESS : Json.obj(o));
    }

    private String at(String seat) { return Json.str(seats(), seat, ""); }

    private Eyes.Look look(String id) { return Eyes.Look.of(Json.obj(Json.obj(c.prefs.raw("camLooks")).get(id))); }

    private Eyes.Cam cam(String id) {
        for (Eyes.Cam x : list()) if (x.id.equals(id)) return x;
        return null;
    }

    private List<Eyes.Cam> list() { return ring() ? Around.LIST : Collections.<Eyes.Cam>emptyList(); }

    public static String name(String seat) {
        for (int i = 0; i < SEATS.length; i++) if (SEATS[i].equals(seat)) return NAMES[i];
        return "";
    }

    private String title(String id) {
        for (String s : SEATS) if (at(s).equals(id)) return name(s);
        List<Eyes.Cam> l = list();
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(id)) return "第 " + (i + 1) + " 路";
        return id;
    }

    private String trouble() {
        return eyes == null ? "这里没有摄像头" : c.guard.safeMode() ? "安全模式下不开摄像头" : lock.isEmpty() ? null : lock;
    }

    /** 界面要显示的全部状况，手机和中控共用 */
    public Map<String, Object> state() {
        List<Object> l = new ArrayList<Object>(), w = new ArrayList<Object>();
        for (Eyes.Cam x : list()) {
            String seat = "";
            for (String s : SEATS) if (at(s).equals(x.id)) seat = s;
            l.add(Json.map("id", x.id, "name", title(x.id), "about", x.name, "w", x.w, "h", x.h, "seat", seat, "look", look(x.id).map(), "bad", fault(x.id), "run", around.state(Around.index(x.id))));
        }
        w.addAll(viewers());
        return Json.map("list", l, "trouble", trouble(), "hold", hold(), "good", c.prefs.num(GOOD, 0), "locked", !lock.isEmpty(), "set", set(), "who", w, "bad", new LinkedHashMap<String, Object>(bad),
                "need", eyes == null ? null : eyes.missing(false), "ring", eyes == null || c.qnxAt() == null ? null
                        : Json.map("on", ring(), "busy", around.checking(), "why", ringWhy, "about", ABOUT, "sure", c.prefs.bool("ringSure", false)));
    }

    private String fault(String id) { synchronized (fault) { return fault.get(id); } }

    /** 办一件事。不认识的返回 null。在界面线程上 */
    public Map<String, Object> act(String act, Map<String, Object> m, boolean inCar) throws Halt {
        if (act.equals("camSet")) return change(Json.obj(m.get("set")), inCar);
        if (act.equals("camSeat")) {
            String id = Json.str(m, "id", ""), seat = Json.str(m, "seat", "");
            if (cam(id) == null) throw new Halt(404, "没有这一路摄像头");
            Map<String, Object> s = seats();
            for (String k : SEATS) if (id.equals(s.get(k))) s.remove(k);
            if (!name(seat).isEmpty()) s.put(seat, id);
            c.prefs.set("ringSeats", s, "ringSure", true);
            // 怎么拉直，看它在哪一边
            again();
            // 两边缺了一边，打转向就没得看
            if (on("turn") && (at("left").isEmpty() || at("right").isEmpty())) put("turn", false);
        } else if (act.equals("camSure")) {
            if (!ring()) throw new Halt(409, OFF);
            c.prefs.set("ringSure", true);
        } else if (act.equals("camLook")) {
            String id = Json.str(m, "id", "");
            if (cam(id) == null) throw new Halt(404, "没有这一路摄像头");
            Map<String, Object> s = new LinkedHashMap<String, Object>(Json.obj(c.prefs.raw("camLooks"))), now = look(id).map();
            now.putAll(Json.obj(m.get("look")));
            s.put(id, Eyes.Look.of(now).map());
            c.prefs.set("camLooks", s);
        } else if (act.equals("camTry")) {
            String s = Json.str(m, "side", "");
            if (!s.isEmpty()) {
                sides();
                allow();
                // 在车机上点得到这里，中控上显示的就不是原厂的全景
                if (inCar) avmOff = c.pf.up();
                around.nudge(Around.index(at(s)), 0);
            }
            trying = s.equals("left") ? TurnCam.LEFT : s.equals("right") ? TurnCam.RIGHT : TurnCam.NONE;
            tryEnd = c.pf.up() + TRY_MS;
        } else if (act.equals("camWindow")) {
            still(inCar);
            String s = eyes == null ? null : eyes.missing(true);
            return Json.map("ok", true, "msg", s == null ? "" : s, "cams", state());
        } else if (act.equals("camAgain")) {
            lock = "";
            c.prefs.set("camLock", null, GOOD, null);
            synchronized (fault) { fault.clear(); }
            c.box.step("摄像头", "重新启用");
        } else return null;
        forgive();
        refresh();
        return Json.map("ok", true, "cams", state());
    }

    /** 开不出来的小窗都再试一次 */
    private void forgive() { bad.clear(); flops.clear(); badAt = 0; }

    /** 会在车机上打开系统页面的，车在开着时不让手机来点 */
    private void still(boolean inCar) throws Halt {
        if (!inCar && Boolean.FALSE.equals(c.truth.parked(c.pf.up()))) throw new Halt(409, "车在开着。停好、挂 P 挡以后再点");
    }

    private void put(String k, Object v) {
        Map<String, Object> s = new LinkedHashMap<String, Object>(Json.obj(c.prefs.raw("cams")));
        s.put(k, v);
        c.prefs.set("cams", s);
    }

    private void sides() throws Halt {
        if (!ring()) throw new Halt(409, OFF);
        if (cam(at("left")) == null || cam(at("right")) == null) throw new Halt(409, "先给“左”和“右”各选一路摄像头");
        // 弹错了边比不弹更危险
        if (!c.prefs.bool("ringSure", false)) throw new Halt(409, "先看一遍四路画面是不是标对了位置，再打开");
    }

    private Map<String, Object> change(Map<String, Object> want, boolean inCar) throws Halt {
        Map<String, Object> s = new LinkedHashMap<String, Object>(Json.obj(c.prefs.raw("cams")));
        for (Map.Entry<String, Object> e : want.entrySet()) {
            String k = e.getKey();
            Object def = SET.get(k), v = e.getValue();
            if (def == null) continue;
            if ((k.equals("remote") || k.equals("ring")) && !inCar) throw new Halt(403, "这个开关只能在车机上改");
            if (def instanceof Boolean ? !(v instanceof Boolean) : def instanceof Number ? !(v instanceof Number) : !(v instanceof String) || !((String) v).matches(ONLY.get(k))) continue;
            if (k.equals("ring") && v.equals(true)) { if (!ring()) ask(); continue; }
            if (k.equals("floatWhat") && !v.equals(Eyes.GAUGE) && cam(at((String) v)) == null) throw new Halt(409, ring() ? "先给“" + name((String) v) + "”选一路摄像头" : OFF);
            s.put(k, k.equals("turnKeep") ? Math.max(0, Math.min(10, ((Number) v).intValue())) : v);
        }
        if ((Boolean.TRUE.equals(want.get("turn")) || Boolean.TRUE.equals(want.get("float")) || want.containsKey("turnAt")) && eyes != null && eyes.missing(false) != null) still(inCar);
        if (Boolean.TRUE.equals(want.get("turn"))) { sides(); allow(); }
        if (Json.bool(s, "turn", false) && (want.containsKey("turn") || want.containsKey("turnAt"))) window(Json.str(s, "turnAt", Eyes.CENTER));
        if (Boolean.TRUE.equals(want.get("float"))) window(Eyes.CENTER);
        boolean off = Boolean.FALSE.equals(want.get("ring")) && ring();
        // 转向小窗关了，左右两路就不用再留着
        if (Boolean.FALSE.equals(want.get("turn"))) for (String k : new String[]{"left", "right"}) around.drop(Around.index(at(k)));
        c.prefs.set("cams", s);
        forgive();
        if (Boolean.FALSE.equals(want.get("remote"))) kick("车机上关掉了远程看");
        if (off) { swap("车机上关掉了环视摄像头"); around.stay(false); }
        refresh();
        return Json.map("ok", true, "cams", state());
    }

    /** 打开环视之前先查这台车能不能用。登录要几秒，在后台查 */
    private void ask() throws Halt {
        if (eyes == null || c.qnxAt() == null) throw new Halt(409, "这里没有环视摄像头");
        if (c.guard.safeMode()) throw new Halt(409, "安全模式下不开摄像头");
        ringWhy = null;
        around.check();
    }

    @Override public void checked(final String why) {
        c.pf.runUi(new Runnable() {
            @Override public void run() {
                ringWhy = why;
                if (why != null) { c.box.warn("环视", "没有打开：" + why); return; }
                if (stopped) return;
                put("ring", true);
                c.box.step("环视", "已打开");
                swap("车机上打开了环视摄像头");
                refresh();
            }
        });
    }

    /** 环视开了、关了：小图重新开，正在看的手机断开 */
    private void swap(String why) {
        kick(why);
        again();
        synchronized (fault) { fault.clear(); }
        // 没有画面、左右还没认好，转向小窗就先关着
        try { if (on("turn")) sides(); } catch (Halt e) { put("turn", false); }
        dirty = true;
    }

    /** 设置页的小图都重新开 */
    private void again() {
        List<Peek> old;
        synchronized (peeks) { old = new ArrayList<Peek>(peeks.values()); peeks.clear(); }
        for (Peek p : old) p.close();
    }

    /** 要用的小窗现在开得出来吗，开不出来就说缺什么 */
    private void window(String at) throws Halt {
        if (!at.equals(Eyes.CLUSTER)) {
            String s = eyes == null ? "这里开不了小窗" : eyes.missing(true);
            if (s != null) throw new Halt(409, s);
        }
        if (!at.equals(Eyes.CENTER) && cluster() == null) throw new Halt(409, "先在“仪表”里投一次，确认画面正常，才能弹到仪表上");
    }

    /** 仪表那块屏。只用车主确认过画面正常的 */
    private Platform.Screen cluster() {
        Platform.Screen s = c.target(Theme.CLUSTER);
        return s != null && c.guard.trusted(Theme.CLUSTER, s.sign()) ? s : null;
    }

    // ------------------------------------------------------------ 头几次小心一点

    /** 现在为什么不能打开摄像头，能就返回 null */
    private String hold() {
        String s = trouble();
        if (s == null && !ring()) s = OFF;
        if (s != null || c.prefs.num(GOOD, 0) >= 1) return s;
        Boolean p = c.truth.parked(c.pf.up());
        SignalStore.Val g = c.truth.last(Sig.GEAR);
        // 环视要在仪表系统里启动程序，头一次必须确实知道车停着。挡位断了几秒，parked 就只看车速，等红灯也算停着，这里不算
        if (Boolean.TRUE.equals(p) && g != null && !"P".equals(g.text)) p = Boolean.FALSE;
        return Boolean.FALSE.equals(p) ? "第一次打开摄像头，先停好车、挂 P 挡" : p == null ? "第一次打开环视，要先知道车停着。到“设置”页连上实车数据，挂 P 挡再打开" : null;
    }

    private void allow() throws Halt {
        String s = hold();
        if (s != null) throw new Halt(409, s);
    }

    /** 打开之前先落盘。任何线程 */
    private void mark(String id) throws Halt {
        synchronized (fault) {
            fault.remove(id);
            if (c.prefs.num(GOOD, 0) >= PROVEN || marked != 0) return;
            if (!c.prefs.set("camMark", Json.map("boot", c.pf.bootId(), "cam", id))) throw new Halt(507, "保护标记存不进去，先不打开。" + c.prefs.error());
            marked = -1;
        }
    }

    /** 出画面以后稳了一阵，就算这次没事 */
    private void calm(long up) {
        synchronized (fault) {
            if (marked <= 0 || up - marked < CALM_MS) return;
            marked = 0;
            c.prefs.set("camMark", null, GOOD, c.prefs.num(GOOD, 0) + 1);
        }
    }

    @Override public void cam(String id, String why) {
        synchronized (fault) {
            if (why == null) { fault.remove(id); if (marked < 0) marked = c.pf.up(); }
            else {
                if (why.equals(fault.put(id, why))) return;
                // 打不开也算有了结果，车机好好的
                if (marked < 0) { marked = 0; c.prefs.set("camMark", null); }
            }
        }
        if (why != null) c.box.warn("摄像头", title(id) + "：" + why);
        else if (!tried && on("turn") && !stopped) {
            // 显卡和解码器头一次用要多花零点几秒，先空跑一次，别等到打转向的时候
            tried = true;
            eyes.soon(id);
        }
        dirty = true;
    }

    // ------------------------------------------------------------ 小窗

    /** 转向灯变了。任何线程 */
    public void turned(int v, long at) {
        turn.feed(v, at);
        long s = turn.since();
        // 灯亮着的时候一直有人报，只在刚亮那一下办
        if (v != TurnCam.LEFT && v != TurnCam.RIGHT || s == 0 || s == lit || stopped || !ring() || !on("turn")) return;
        lit = s;
        String id = at(v == TurnCam.LEFT ? "left" : "right");
        int i = Around.index(id);
        // 要等一下看是不是双闪，趁这时候先把那一路的解码开起来；还没有画面的，马上再去开
        if (i >= 0 && around.alive(i)) eyes.soon(id);
        else around.nudge(i, c.truth.num(Sig.SPEED, c.pf.up()) < SLOW ? POP_MS : 0);
    }

    /** 退出以后，仪表系统里的录像程序还没停完。结束进程之前先等它，最多等几秒 */
    public boolean closing() { return around.closing(); }
    /** 环视的录像程序正开着 */
    public boolean filming() { return around.busy(); }

    /** 有小窗要开，或者手机正在看，后台服务就不能退 */
    public boolean busy() {
        if (eyes == null || c.guard.safeMode()) return false;
        synchronized (seats) { if (!seats.isEmpty() || !shows.isEmpty()) return true; }
        return on("turn") || on("float") || around.busy();
    }

    /** 悬浮窗里放的是小仪表。选的是哪一路，那一路现在又没有，也放它 */
    public boolean gauge() { return busy() && on("float") && afloat() == null; }

    /** 悬浮窗里放哪一路，null 是小仪表 */
    private Eyes.Cam afloat() { String s = Json.str(set(), "floatWhat", Eyes.GAUGE); return s.equals(Eyes.GAUGE) ? null : cam(at(s)); }

    /** 开机后要不要起来：小窗开着的话，没人打开应用也得在 */
    public static boolean wanted(com.cockpitlab.core.guard.Prefs p) {
        Map<String, Object> m = Json.obj(p.raw("cams"));
        return Json.bool(m, "turn", false) || Json.bool(m, "float", false);
    }

    /** 隔多久再来一次 step：平时 0.1 秒，刚打转向时掐着能判断的那一刻来 */
    public long pace(long up) { return turn.left(up, 100); }

    /** 每 0.1 秒一次，在计时线程上，不能碰磁盘也不能久等 */
    public void step(long up) {
        if (eyes == null || stopped) return;
        synchronized (seats) {
            for (Seat s : seats) if (s.stuck != 0 && up - s.stuck > STUCK_MS) s.res.kill();
            for (Show s : shows) if (s.stuck != 0 && up - s.stuck > STUCK_MS) s.cut.run();
        }
        // 日志断了、采集时让出了连接，转向灯就没人报了。当它灭了，不然小窗收不掉
        SignalStore.Val t = c.truth.last(Sig.TURN);
        if (t != null && up - t.at > LOST_MS) turn.feed(TurnCam.NONE, up);
        int want = up < tryEnd && trying != TurnCam.NONE ? trying : on("turn") ? turn.at(up, (long) Json.num(set(), "turnKeep", 0) * 1000) : TurnCam.NONE;
        boolean hide = factory(up);
        around.factory(hide && ring());
        if (want == side && hide == cover && !dirty) return;
        // 上一次开不出来的，新打一次转向再试
        final boolean anew = want != side && want != TurnCam.NONE;
        side = want;
        cover = hide;
        dirty = false;
        c.pf.runUi(new Runnable() {
            @Override public void run() {
                if (anew) for (String k : new String[]{Eyes.CENTER, Eyes.CLUSTER}) { bad.remove(k); flops.remove(k); }
                refresh();
            }
        });
    }

    /** 每秒一次，在写盘的线程上 */
    public void tick(long up) {
        if (eyes == null || stopped) return;
        calm(up);
        around.tick(up);
        rest(up);
        warm(up);
        // 开不出来的小窗，隔一阵自己再试
        if (badAt != 0 && up >= badAt) {
            badAt = 0;
            c.pf.runUi(new Runnable() { @Override public void run() { bad.clear(); refresh(); } });
        }
        synchronized (seats) {
            for (String k : new ArrayList<String>(glances.keySet())) if (up - glances.get(k) > PEEK_MS) { glances.remove(k); dirty = true; }
        }
        List<Peek> old = new ArrayList<Peek>();
        synchronized (peeks) {
            for (String k : new ArrayList<String>(peeks.keySet())) if (up - peeks.get(k).asked > PEEK_MS) old.add(peeks.remove(k));
        }
        for (Peek p : old) p.close();
    }

    /** 熄火一阵以后，仪表、中控和悬浮窗里的画面都停下，再启动就接着放。手机上正看着的不停 */
    private void rest(long up) {
        SignalStore.Val g = c.truth.last(Sig.IGNITION);
        if (g == null || g.num > 2 || up - g.at > Sig.IGNITION.maxAge) offAt = 0; else if (offAt == 0) offAt = up;
        boolean z = offAt > 0 && up - offAt > OFF_MS;
        if (z == asleep) return;
        asleep = z;
        dirty = true;
        if (on("turn") || on("float") || ready.length > 0) c.box.info("摄像头", z ? "熄火了，屏上的画面先停" : "启动了，屏上的画面接着放");
    }

    /**
     * 转向小窗开着，左右两路就一直热着，打了转向马上有画面：开一次很容易崩，也会拖慢车机，所以在用车的时候不停。
     * 停车挂 P 久了、熄火了、功能关了才放掉。
     */
    private void warm(long up) {
        Boolean p = c.truth.parked(up);
        if (p != null) { knewAt = up; if (!p) parkAt = 0; else if (parkAt == 0) parkAt = up; }
        boolean ok = ring() && trouble() == null && !asleep,
                go = ok && c.prefs.num(GOOD, 0) >= 1 && up - born > BOOT_MS && knewAt != 0 && up - knewAt < BLIND_MS && (parkAt == 0 || up - parkAt < PARK_MS);
        List<String> l = new ArrayList<String>();
        if (go && on("turn")) { l.add(at("left")); l.add(at("right")); }
        if (go) for (Spot s : ready) l.add(at(s.seat));
        for (Eyes.Cam x : Around.LIST) around.warm(Around.index(x.id), l.contains(x.id));
        around.stay(ok);
    }

    /** 原厂正在用摄像头，中控上显示着倒车影像或者全景：不去盖它，也不去抢 */
    private boolean factory(long up) {
        if (!(c.truth.num(Sig.SPEED, up) > AVM_FAST)) fastAt = 0; else if (fastAt == 0) fastAt = up;
        long at = c.live.at("avmOn");
        boolean on = Integer.valueOf(1).equals(number(c.live.get("avmOn"))) && at > avmOff;
        // 只在开关那一下报一次。“关”那一句漏听了就会一直当它开着，所以日志断过、开太久、车早就跑起来了，都不再信
        if (on && (up - c.live.link() > 6000 || up - at > AVM_MS || fastAt != 0 && up - Math.max(at, fastAt) > AVM_OUT)) {
            avmOff = up;
            on = false;
            c.box.info("摄像头", "原厂的全景没有说关，当它关了");
        }
        return on || "R".equals(c.truth.text(Sig.GEAR, up));
    }

    private static Integer number(Object o) { return o instanceof Number ? ((Number) o).intValue() : null; }

    /** 按现在的情况算出该开哪些小窗，和已经开着的比，多的收、缺的开。在界面线程上 */
    public void refresh() {
        if (eyes == null || stopped) return;
        Map<String, Eyes.Pane> want = c.guard.safeMode() ? new LinkedHashMap<String, Eyes.Pane>() : want();
        for (String k : new ArrayList<String>(open.keySet())) if (!want.containsKey(k)) { open.remove(k); said.remove(k); eyes.shut(k); }
        for (Map.Entry<String, Eyes.Pane> e : want.entrySet()) {
            Eyes.Pane p = e.getValue(), o = open.get(e.getKey());
            if (bad.containsKey(e.getKey()) || p.same(o) && p.x == o.x && p.y == o.y) continue;
            try {
                // 这一路已经有画面，就不是“正要打开”，省下写盘的时间
                if (p.what.equals(Eyes.CAM) && !p.same(o) && !around.alive(Around.index(p.cam))) mark(p.cam);
                if (!p.same(o)) { said.remove(e.getKey()); since.put(e.getKey(), asked(e.getKey())); }
                open.put(e.getKey(), p);
                eyes.pane(p);
            } catch (Exception x) { drop(e.getKey(), x.getMessage() == null ? x.getClass().getSimpleName() : x.getMessage()); }
        }
        for (Eyes.Pane p : open.values()) if (p.what.equals(Eyes.CAM) && !spots.containsKey(p.where)) tell(p.where, fault(p.cam));
        for (Map.Entry<String, Spot> e : spots.entrySet()) tell(e.getKey(), say(e.getKey(), e.getValue()));
    }

    private long asked(String where) {
        long up = c.pf.up(), t = where.equals(Eyes.CENTER) || where.equals(Eyes.CLUSTER) ? turn.since() : 0;
        return up - t < 1000 ? t : up;
    }

    /** 等了多久记下来，在车上就知道快不快 */
    @Override public void shown(final String where) {
        c.pf.runUi(new Runnable() { @Override public void run() { flops.remove(where); } });
        Long t = since.remove(where);
        String s = where.equals(Eyes.CENTER) ? "中控的转向小窗" : where.equals(Eyes.CLUSTER) ? "仪表的转向小窗" : where.equals(Eyes.FLOAT) ? "悬浮窗" : "画面里的 " + where.substring(where.indexOf(':') + 1);
        if (t != null) c.box.info("小窗", s + "等了 " + (c.pf.up() - t) + " 毫秒有画面");
    }

    private void tell(String where, String why) {
        String now = why == null ? "" : why;
        if (!now.equals(said.put(where, now))) eyes.told(where, now);
    }

    // ------------------------------------------------------------ 网页画面里的一块

    /**
     * 网页画面要在 where 这一块里放一路摄像头。画到哪里平台自己记着，这里只管能不能开、开哪一路。
     * seat 是哪一边；view 空的时候左右两路和转向小窗一样，前后照各自的摆法。宽高是 0 就只先热着，不显示。在界面线程上。
     */
    public void spot(String where, int display, String seat, String view, int w, int h) {
        if (stopped) return;
        spots.put(where, new Spot(display, seat, view == null ? "" : view, w, h));
        ready = spots.values().toArray(new Spot[0]);
        bad.remove(where);
        // 那一块可能是新的，为什么没有画面要重新说一遍
        said.remove(where);
        if (ring()) around.nudge(Around.index(at(seat)), 0);
        refresh();
    }

    public void unspot(String where) {
        said.remove(where);
        if (spots.remove(where) == null) return;
        ready = spots.values().toArray(new Spot[0]);
        refresh();
    }

    /** 这一块没有画面的原因，有画面是空的 */
    private String say(String where, Spot s) {
        String why = hold();
        if (why != null) return why;
        if (asleep) return "熄火了，启动后再放";
        Eyes.Cam x = cam(at(s.seat));
        if (x == null) return "先给“" + name(s.seat) + "”选一路摄像头";
        why = bad.get(where);
        return why != null ? why : fault(x.id);
    }

    private Eyes.Look look(Spot s, String id) {
        boolean side = s.seat.equals("left") || s.seat.equals("right");
        return !s.view.isEmpty() ? look(id).with(s.view) : side ? look(id).with(Json.str(set(), "turnView", "")) : look(id);
    }

    private void drop(String where, String why) {
        open.remove(where);
        bad.put(where, why);
        Integer n = flops.get(where);
        flops.put(where, n == null ? 1 : n + 1);
        long at = c.pf.up() + Math.min(BAD_MOST, BAD_MS << Math.min(8, n == null ? 0 : n));
        if (badAt == 0 || at < badAt) badAt = at;
        // 小窗自己没开出来，不关摄像头的事，别记成车机重启
        synchronized (fault) { if (marked < 0) { marked = 0; c.prefs.set("camMark", null); } }
        c.box.warn("小窗", why);
    }

    private Map<String, Eyes.Pane> want() {
        Map<String, Eyes.Pane> w = new LinkedHashMap<String, Eyes.Pane>();
        Map<String, Object> s = set();
        boolean ok = hold() == null && !asleep;
        int[] room = eyes.room();
        if (Json.bool(s, "float", false) && !cover && room != null && eyes.missing(false) == null) {
            Eyes.Cam x = afloat();
            int[] r = afloat((int) Json.num(s, "floatSize", 1), x == null ? 2 : aspect(x), Json.num(s, "floatX", 1), Json.num(s, "floatY", 0), room[0], room[1]);
            if (x == null) w.put(Eyes.FLOAT, new Eyes.Pane(Eyes.FLOAT, Eyes.GAUGE, "", "", Eyes.Look.PLAIN, -1, r[0], r[1], r[2], r[3]));
            else if (ok) w.put(Eyes.FLOAT, pane(Eyes.FLOAT, x, name(Json.str(s, "floatWhat", "")), look(x.id), -1, r));
        }
        if (ok) for (Map.Entry<String, Spot> e : spots.entrySet()) {
            Spot p = e.getValue();
            Eyes.Cam x = cam(at(p.seat));
            if (x != null && p.w > 0 && p.h > 0) w.put(e.getKey(), pane(e.getKey(), x, "", look(p, x.id), p.display, new int[]{0, 0, p.w, p.h}));
        }
        // 放在最后：几处一起重开时，后来要的先开，正打着灯的那一侧最要紧。也正好盖在悬浮窗上面
        if (side != TurnCam.NONE && ok) {
            String seat = side == TurnCam.LEFT ? "left" : "right", at = Json.str(s, "turnAt", ""), pos = Json.str(s, "turnPos", "").equals("mid") ? "mid" : seat;
            Eyes.Cam x = cam(at(seat));
            if (x != null) {
                int z = (int) Json.num(s, "turnSize", 1);
                Eyes.Look k = look(x.id).with(Json.str(s, "turnView", ""));
                if (!at.equals(Eyes.CLUSTER) && !cover && room != null && eyes.missing(false) == null)
                    w.put(Eyes.CENTER, pane(Eyes.CENTER, x, name(seat), k, -1, onCenter(pos, z, aspect(x), room[0], room[1])));
                Platform.Screen q = at.equals(Eyes.CENTER) ? null : cluster();
                if (q != null) w.put(Eyes.CLUSTER, pane(Eyes.CLUSTER, x, name(seat), k, q.id, onCluster(pos, z, aspect(x), q.w, q.h)));
            }
        }
        String who = watching();
        // 有人远程看的时候，车上的人要看得见
        if (!who.isEmpty() && room != null && eyes.missing(false) == null) {
            int h = room[1] / 20, wide = h * 9;
            w.put(Eyes.NOTE, new Eyes.Pane(Eyes.NOTE, Eyes.TEXT, "", who + " 正在看摄像头", Eyes.Look.PLAIN, -1, (room[0] - wide) / 2, 0, wide, h));
        }
        return w;
    }

    private static Eyes.Pane pane(String where, Eyes.Cam x, String title, Eyes.Look k, int display, int[] r) {
        return new Eyes.Pane(where, Eyes.CAM, x.id, title, k, display, r[0], r[1], r[2], r[3]);
    }

    private double aspect(Eyes.Cam x) {
        double a = x.w > 0 && x.h > 0 ? x.w / (double) x.h : 4 / 3.0;
        return look(x.id).lies() ? 1 / a : a;
    }

    private static int[] box(double h, double aspect, double most) {
        double w = h * aspect;
        if (w > most) { h *= most / w; w = most; }
        return new int[]{(int) Math.round(w), (int) Math.round(h)};
    }

    /** 中控上：左转在左边、右转在右边，上面留一点，不挡最上面那排 */
    static int[] onCenter(String pos, int size, double aspect, int w, int h) {
        int[] b = box(h * new double[]{.42, .52, .64}[in(size)], aspect, w * .46);
        int gap = Math.round(w * .012f), x = pos.equals("left") ? gap : pos.equals("right") ? w - gap - b[0] : (w - b[0]) / 2;
        return new int[]{x, Math.round(h * .13f), b[0], b[1]};
    }

    /** 仪表上：躲开原厂那几盏一直在最上面的灯。它们的位置按 1920×720 记的 */
    static int[] onCluster(String pos, int size, double aspect, int w, int h) {
        double k = w / 1920.0;
        int[] b = box(new int[]{280, 340, 396}[in(size)] * k, aspect, 540 * k);
        int x = (int) Math.round(pos.equals("left") ? 240 * k : pos.equals("right") ? 1674 * k - b[0] : (w - b[0]) / 2.0);
        return new int[]{x, (int) Math.round(556 * h / 720.0) - b[1], b[0], b[1]};
    }

    /** 悬浮窗：fx、fy 是左上角在能挪的范围里的位置，0~1 */
    static int[] afloat(int size, double aspect, double fx, double fy, int w, int h) {
        int[] b = box(h * (aspect > 1.9 ? new double[]{.2, .28, .38} : new double[]{.3, .4, .54})[in(size)], aspect, w * .5);
        return new int[]{(int) Math.round(clamp(fx) * (w - b[0])), (int) Math.round(clamp(fy) * (h - b[1])), b[0], b[1]};
    }

    private static int in(int v) { return Math.max(0, Math.min(2, v)); }
    private static double clamp(double v) { return Double.isNaN(v) ? 0 : Math.max(0, Math.min(1, v)); }

    @Override public void moved(String where, int x, int y) {
        Eyes.Pane p = open.get(where);
        int[] r = eyes.room();
        if (p == null || r == null) return;
        open.put(where, new Eyes.Pane(p.where, p.what, p.cam, p.title, p.look, p.display, x, y, p.w, p.h));
        if (!where.equals(Eyes.FLOAT)) return;
        Map<String, Object> s = new LinkedHashMap<String, Object>(Json.obj(c.prefs.raw("cams")));
        s.put("floatX", Math.round(clamp(x / (double) Math.max(1, r[0] - p.w)) * 1000) / 1000.0);
        s.put("floatY", Math.round(clamp(y / (double) Math.max(1, r[1] - p.h)) * 1000) / 1000.0);
        c.prefs.set("cams", s);
    }

    @Override public void closed(String where) {
        if (where.equals(Eyes.FLOAT)) { put("float", false); c.box.step("悬浮窗", "在屏上关掉了"); }
        else if (!where.equals(Eyes.NOTE)) { turn.dismiss(); tryEnd = 0; side = TurnCam.NONE; }
        refresh();
    }

    @Override public void failed(String where, String why) { if (open.containsKey(where)) { eyes.shut(where); drop(where, why); } }

    /** 应用要退出了 */
    public void stop() {
        stopped = true;
        kick("鸣野退出了");
        synchronized (seats) { for (Show s : shows) s.close(); }
        if (eyes == null) return;
        synchronized (peeks) { for (Peek p : peeks.values()) p.close(); peeks.clear(); }
        for (String k : new ArrayList<String>(open.keySet())) eyes.shut(k);
        open.clear();
        synchronized (fault) { if (marked != 0) { marked = 0; c.prefs.set("camMark", null); } }
        around.stop();
    }

    /** 仿真器用它模拟断电和崩溃 */
    public void halt() {
        if (stopped) return;
        stopped = true;
        around.halt();
    }

    @Override public Eyes.Watch raw(String id, Eyes.Sink to) {
        int i = Around.index(id);
        return i < 0 || !ring() ? null : around.watch(i, to);
    }

    @Override public float[] mesh(String id, Eyes.Look look, float wider, int n, int m) {
        if (Around.index(id) < 0 || look.view.equals(Eyes.Look.RAW)) return null;
        // 哪边都没认的，当成朝前的那个
        int seat = 0;
        for (int i = 0; i < SEATS.length; i++) if (at(SEATS[i]).equals(id)) seat = i;
        return around.lens().mesh(seat, look.view.equals(Eyes.Look.BACK), look.corners(wider), n, m);
    }

    // ------------------------------------------------------------ 给手机和中控页看

    /** 设置页上的小图：马上给最新的一张，还没有就返回 null。一直有人来取就一直开着。任何线程 */
    public byte[] peek(String id, int w) throws Exception {
        if (cam(id) == null) throw new Halt(404, "没有这一路摄像头");
        Eyes.Look k = look(id);
        long up = c.pf.up();
        Peek p, old;
        synchronized (peeks) {
            old = peeks.get(id);
            if (old != null) {
                old.asked = up;
                // 断了的隔一会儿再试，不能一直敲门
                if (old.look.equals(k) && (old.ended == 0 || up - old.ended < PEEK_MS)) return old.last;
            }
            allow();
            peeks.put(id, p = new Peek(k));
            if (old != null && old.ended == 0) p.last = old.last;
        }
        // 刚打开这一页才算点了一下，断了重来的不算
        if (old != null) old.close(); else around.nudge(Around.index(id), 0);
        try {
            mark(id);
            p.from(eyes.watch(id, k, Math.max(160, Math.min(1280, w)), true, p));
        } catch (Exception e) { p.close(); throw e; }
        return p.last;
    }

    /** 手机上那一页的小图。和远程看一样：车机上要允许，看的时候中控有提示 */
    public byte[] glance(String id, int w, String who) throws Exception {
        if (!on("remote")) throw new Halt(403, "车机上关掉了远程看");
        byte[] b = peek(id, w);
        boolean first;
        synchronized (seats) {
            first = watching().isEmpty();
            if (glances.put(who, c.pf.up()) == null) dirty = true;
        }
        if (first) c.box.step("摄像头", who + " 开始远程看");
        return b;
    }

    /** 哪些手机正在看 */
    private List<String> viewers() {
        List<String> l = new ArrayList<String>();
        synchronized (seats) {
            for (Seat s : seats) if (!l.contains(s.who)) l.add(s.who);
            for (Show s : shows) if (s.live > 0 && !l.contains(s.who)) l.add(s.who);
            for (String s : glances.keySet()) if (!l.contains(s)) l.add(s);
        }
        return l;
    }

    /** 上面这些写成一句，没有就是空的 */
    public String watching() {
        StringBuilder b = new StringBuilder();
        for (String s : viewers()) b.append(b.length() == 0 ? "" : "、").append(s);
        return b.toString();
    }

    /** 让正在看的手机都断开。还能看的会自己再连上 */
    public void kick(String why) {
        synchronized (seats) {
            for (Seat s : seats) s.line.end(why);
            for (Show s : shows) s.end(why);
            glances.clear();
        }
        dirty = true;
    }

    /** 手机那边一直没等到画面，告诉它为什么 */
    private String whyNot(String id) {
        String s = fault(id);
        return s == null ? "" : s + "，还在试";
    }

    /** 一直往外送一路画面，直到手机不看了。在网络线程上 */
    public void live(Req q, Res r, String who) throws Exception {
        String id = q.q("id", "");
        if (!on("remote")) throw new Halt(403, "车机上关掉了远程看");
        if (cam(id) == null) throw new Halt(404, "没有这一路摄像头");
        allow();
        // 每一路占一条连接，都占满了，连“停止投屏”都点不动
        synchronized (seats) { if (seats.size() >= MOST_SEATS) throw new Halt(409, "看的手机太多了，等一会儿"); }
        mark(id);
        Line line = new Line();
        Seat me = new Seat();
        me.who = who;
        me.res = r;
        me.line = line;
        boolean mine = q.q("raw", "").equals("1");
        Eyes.Watch w = through(id, mine, line);
        CamWire.Frame lie = w == null || !mine ? null : CamWire.text('L', Json.write(look(id).map()));
        if (w == null) w = eyes.watch(id, look(id), (int) Math.max(160, Math.min(1920, q.qn("w", 640))), false, line);
        line.from = w;
        boolean first;
        synchronized (seats) { first = watching().isEmpty(); seats.add(me); }
        if (first) c.box.step("摄像头", who + " 开始远程看");
        dirty = true;
        // 正在打开的时候关掉了
        if (stopped || !on("remote")) line.end("车机上关掉了远程看");
        try {
            DataOutputStream o = new DataOutputStream(new BufferedOutputStream(r.stream("application/octet-stream"), 65536));
            if (lie != null) CamWire.write(o, lie);
            while (true) {
                CamWire.Frame f = line.take(1500);
                me.stuck = c.pf.up();
                CamWire.write(o, f == null ? CamWire.text('N', whyNot(id)) : f);
                o.flush();
                me.stuck = 0;
                if (f != null && f.kind == 'E') break;
            }
        } finally {
            w.close();
            boolean last;
            synchronized (seats) { seats.remove(me); last = seats.isEmpty(); }
            if (last) c.box.step("摄像头", "没有人在远程看了");
            dirty = true;
        }
    }

    /** 画面本来就是压好的，原样转给手机，不再编一次。mine 是手机自己会转、会翻、会放大。拉直的和手机不会摆的，还得在车机上重做 */
    private Eyes.Watch through(String id, boolean mine, Eyes.Sink to) {
        Eyes.Look k = look(id);
        return k.plain() || mine && k.view.equals(Eyes.Look.RAW) ? raw(id, to) : null;
    }

    /** 一部手机要看摄像头了。who 是给车上的人看的名字；cut 是怎么掐断往外送的那一条，写不动的时候用。拿到以后要 run。任何线程 */
    public Show show(String who, Runnable cut) throws Halt {
        synchronized (seats) {
            if (stopped) throw new Halt(503, "座舱正在退出");
            if (shows.size() >= MOST_SHOWS) throw new Halt(409, "看的手机太多了，等一会儿");
            Show s = new Show(who, cut);
            shows.add(s);
            return s;
        }
    }

    /**
     * 一部手机正在看的几路，合在一条里往外送，样子见 CamWire。手机换着看用 pick，这一条不断。
     *
     * 每一路各有一条 Line：手机收得慢，各丢各的旧画面。开不了的、断了的，隔一会儿说一句为什么，自己接着试，手机不用重连。
     * 画面原样转，不再编一次；怎么摆算成一张表（L），拉直、转、翻、放大都由手机照着表画。
     */
    public final class Show {
        /** 一部手机最多同时看几路 */
        static final int MOST = 4;
        /** 隔多久没东西就报一次平安；没开成的隔多久再试；多久看一次摆法变了没有 */
        private static final long BEAT = 1500, AGAIN = 3000, LAY = 1000;
        /** 表横着、竖着几格，和车机上拉直用的一样细 */
        private static final int NX = 32, NY = 24;

        private final String who;
        private final Runnable cut;
        private final Object bell = new Object();
        /** 第几个位置是哪一路，空的是没有。只在送的那个线程上用 */
        private final One[] all = new One[MOST];
        /** 手机现在要看的；poke 是人刚点开的；moved 是换过了还没照办。都拿着 bell 用 */
        private String[] want = {};
        private boolean poke, moved, shut;
        /** 开着几路；从什么时候起一直没写出去，0 是没卡着 */
        private volatile int live;
        private volatile long stuck;
        private int last;

        private final class One {
            final String id;
            Line line;
            /** 没开着是 null */
            Eyes.Watch from;
            String why = "";
            /** 现在照着哪种摆法，还没有就是 null；上次说话、下次再试、上次看摆法的时刻 */
            String how;
            long at, again, looked;
            One(String id) { this.id = id; }
        }

        private Show(String who, Runnable cut) { this.who = who; this.cut = cut; }

        /** 手机要看哪几路。位置不能串：同一路一直放在同一个位置，不看的那个位置留空。poke：人刚点开的，没成过的马上再试。任何线程 */
        public void pick(String[] ids, boolean poke) {
            synchronized (bell) {
                want = java.util.Arrays.copyOf(ids, Math.min(MOST, ids.length));
                this.poke |= poke;
                moved = true;
                bell.notifyAll();
            }
        }

        /** 不看了。任何线程 */
        public void close() { synchronized (bell) { shut = true; bell.notifyAll(); } }

        private void end(String why) { synchronized (bell) { for (One x : all) if (x != null && x.line != null) x.line.end(why); } }

        /** 一直往 to 里送，直到 close 或者那一头断了。在自己的线程上 */
        public void run(java.io.OutputStream to) throws IOException, InterruptedException {
            DataOutputStream o = new DataOutputStream(new BufferedOutputStream(to, 32768));
            boolean told = false;
            try {
                while (true) {
                    long up = c.pf.up();
                    if (!follow(up)) return;
                    if (live > 0 && !told) { told = true; c.box.step("摄像头", "手机开始远程看"); }
                    int i = -1;
                    CamWire.Frame f = null;
                    synchronized (bell) {
                        for (long end = up + rest(up), left; !shut && !moved && (i = next()) < 0 && (left = end - c.pf.up()) > 0; ) bell.wait(left);
                        if (i >= 0) f = all[i].line.poll();
                    }
                    up = c.pf.up();
                    if (f != null && f.kind == 'E') { off(all[i], f.text(), up); f = null; }
                    if (f != null) { lay(o, i, up); write(o, i, f, up); }
                    for (int k = 0; k < MOST; k++) {
                        One x = all[k];
                        if (x != null && up - x.at >= BEAT) write(o, k, CamWire.text('N', x.from == null ? x.why : whyNot(x.id)), up);
                    }
                }
            } finally {
                for (One x : all) if (x != null && x.from != null) x.from.close();
                boolean none;
                synchronized (seats) { shows.remove(this); none = viewers().isEmpty(); }
                if (told && none) c.box.step("摄像头", "没有人在远程看了");
                dirty = true;
            }
        }

        private void write(DataOutputStream o, int i, CamWire.Frame f, long up) throws IOException {
            all[i].at = up;
            stuck = up;
            CamWire.write(o, i, f);
            o.flush();
            stuck = 0;
        }

        /** 轮着来，一路画面大的不能挤得别的几路没得看。拿着 bell 叫 */
        private int next() {
            for (int k = 1; k <= MOST; k++) {
                int i = (last + k) % MOST;
                if (all[i] != null && all[i].line != null && !all[i].line.q.isEmpty()) return last = i;
            }
            return -1;
        }

        /** 最多能歇多久：哪一路该报平安了，哪一路该再试了 */
        private long rest(long up) {
            long at = up + BEAT;
            for (One x : all) if (x != null) { at = Math.min(at, x.at + BEAT); if (x.from == null) at = Math.min(at, x.again); }
            return Math.max(1, at - up);
        }

        /** 照手机现在要的来：不要的收掉，要的开起来，没开成的到时候再试。返回 false 是不用再送了 */
        private boolean follow(long up) {
            String[] w;
            boolean hit;
            synchronized (bell) {
                if (shut) return false;
                w = want;
                hit = poke;
                poke = moved = false;
            }
            for (int i = 0; i < MOST; i++) {
                String id = i < w.length && w[i] != null ? w[i] : "";
                One x = all[i];
                if (x != null && !x.id.equals(id)) { if (x.from != null) off(x, "", up); put(i, x = null); }
                if (id.isEmpty()) continue;
                if (x == null) put(i, x = new One(id));
                if (x.from == null && (hit || up >= x.again)) open(x, hit, up);
            }
            return true;
        }

        private void put(int i, One x) { synchronized (bell) { all[i] = x; } }

        private void open(One x, boolean hit, long up) {
            Line l = new Line(bell);
            synchronized (bell) { x.line = l; }
            x.how = null;
            x.at = 0;
            try {
                if (!on("remote")) throw new Halt(403, "车机上关掉了远程看");
                allow();
                if (cam(x.id) == null) throw new Halt(404, "没有这一路摄像头");
                mark(x.id);
                if (hit) around.nudge(Around.index(x.id), 0);
                x.from = raw(x.id, l);
                // 正好在这时关掉了
                if (x.from == null) throw new Halt(409, OFF);
                l.from = x.from;
                x.why = "";
                live++;
                dirty = true;
            } catch (Exception e) {
                x.why = e.getMessage() == null ? "打不开" : e.getMessage();
                x.again = up + AGAIN;
            }
        }

        private void off(One x, String why, long up) {
            if (x.from != null) { x.from.close(); live--; }
            x.from = null;
            x.why = why;
            x.at = 0;
            x.again = up + AGAIN;
            dirty = true;
        }

        /**
         * 头一张之前、摆法变了以后，先把表给手机。at 里每点三个数：取原图的哪一点（x、y），留多少，都放大了一万倍。wide 是摆好以后宽是高的几倍。
         */
        private void lay(DataOutputStream o, int i, long up) throws IOException {
            One x = all[i];
            if (x.how != null && up - x.looked < LAY) return;
            x.looked = up;
            Eyes.Look k = look(x.id);
            String how = Json.write(k.map()) + seats() + System.identityHashCode(around.lens());
            if (how.equals(x.how)) return;
            x.how = how;
            float[] g = mesh(x.id, k, 1, NX, NY), e = k.corners();
            int n = g == null ? 1 : NX, m = g == null ? 1 : NY;
            List<Object> at = new ArrayList<Object>();
            for (int p = 0; p < (n + 1) * (m + 1) * 3; p++) at.add(Math.round((g != null ? g[p] : p % 3 == 2 ? 1 : e[p / 3 * 2 + p % 3]) * 10000));
            Eyes.Cam size = cam(x.id);
            double wide = size == null || size.w < 1 || size.h < 1 ? 4 / 3.0 : size.w / (double) size.h;
            write(o, i, CamWire.text('L', Json.write(Json.map("id", x.id, "wide", Math.round((k.lies() ? 1 / wide : wide) * 1000) / 1000.0, "n", n, "m", m, "at", at))), up);
        }
    }

    /** 等着送出去的画面。手机收得慢就丢掉旧的，从下一张完整的接着送，不越积越多 */
    static final class Line implements Eyes.Sink {
        /** 最多积这么多。来了一张完整的，前面还积着 LATE 张以上，就直接从它接着送 */
        private static final int MOST = 45, HEAVY = 3 << 20, LATE = 8;
        private final ArrayDeque<CamWire.Frame> q = new ArrayDeque<CamWire.Frame>();
        /** 来了画面就敲它。几路合在一条里送的，合用一个，一个线程就等得过来 */
        private final Object bell;
        private CamWire.Frame head;
        private int bytes;
        /** 丢过东西，要等下一张完整的才能接着送 */
        private boolean broken = true, over;
        volatile Eyes.Watch from;

        Line() { this(new Object()); }
        Line(Object bell) { this.bell = bell; }

        @Override public void frame(char kind, byte[] data, long us) {
            boolean ask = false;
            synchronized (bell) {
                if (over) return;
                CamWire.Frame f = new CamWire.Frame(kind, us, data);
                if (kind == 'C') head = f;
                if (kind == 'J') { q.clear(); bytes = 0; }
                if (q.size() >= MOST || bytes > HEAVY || kind == 'K' && q.size() > LATE) {
                    q.clear();
                    bytes = 0;
                    broken = true;
                    if (head != null && kind != 'C') { q.add(head); bytes += head.data.length; }
                }
                if (kind == 'K') broken = false;
                if (kind == 'P' && broken) ask = true;
                else { q.add(f); bytes += data.length; bell.notifyAll(); }
            }
            Eyes.Watch w = from;
            if (ask && w != null) w.fresh();
        }

        @Override public void end(String why) {
            synchronized (bell) {
                if (over) return;
                over = true;
                q.clear();
                bytes = 0;
                broken = true;
                q.add(CamWire.text('E', why));
                bell.notifyAll();
            }
        }

        CamWire.Frame take(long ms) throws InterruptedException {
            synchronized (bell) {
                if (q.isEmpty()) bell.wait(ms);
                return poll();
            }
        }

        /** 最前面的一段，没有就是 null。拿着 bell 叫 */
        CamWire.Frame poll() {
            CamWire.Frame f = q.poll();
            if (f != null) bytes -= f.data.length;
            return f;
        }
    }
}
