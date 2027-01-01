package com.car.talk;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import com.car.talk.link.Book;
import com.car.talk.link.Journal;
import com.car.talk.link.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 车现在什么样：挡位、车速、电源、门锁、转向灯、安全带、车门、充电枪、电量。来源按可信的程度排：
 * 让人做一遍动作学会的信号 → 标准的车辆属性 → 车外系统日志里现成的（见 CarLog）。都没有就是不知道。
 * 学会的都记在记忆库里（Book）；还没有来源的，记忆库里有、日志里又听到了，就直接用上，不用再学一遍。
 */
final class CarState implements VehicleMonitor.SignalListener, SignalWatch.Sink, LogTail.Sink, AdapterSignals.Listener, FdbusClient.Listener {
    private static final String TAG = "CarState";
    /** 刚接上时翻出来的旧日志，这么久以内的还当成刚发生 */
    private static final long JUST_NOW_MS = 8000;
    /** 一直听着这么久了才头一回听到，说明是刚变的，不是重新报一遍原来的样子 */
    private static final long SETTLED_MS = 20000;

    interface Listener {
        void power(boolean on);
        void fired(List<String> scenes);
        /** 开着的那几处变了；waiting = 刚锁了车，正等着看关没关好 */
        void open(List<String> parts, boolean waiting);
    }

    /** 前三种的名字是 1.7 以前定的，换回旧版还要能用 */
    private static String pre(String topic) { return SignalMatch.LOCK.equals(topic) ? "scene_sig" : SignalMatch.BELT.equals(topic) ? "belt_sig" : SignalMatch.REVERSE.equals(topic) ? "rev_sig" : "sig_" + topic; }
    private static final String[] TAILS = {"_key", "_lock", "_unlock", "_steady", "_hold", "_scale", "_mine"};
    private Sig load(String topic) {
        String p = pre(topic), key = sp.getString(p + "_key", "");
        double scale = 1;
        try { scale = Double.parseDouble(sp.getString(p + "_scale", "1")); } catch (NumberFormatException ignore) { }
        return key.length() == 0 ? null : new Sig(topic, key, sp.getString(p + "_lock", ""), sp.getString(p + "_unlock", ""), sp.getBoolean(p + "_steady", false), sp.getInt(p + "_hold", 0), scale);
    }
    /** 恢复默认设置时要留着的那些 */
    static List<String> kept() {
        List<String> l = new ArrayList<String>();
        for (Topic t : Topic.ALL) for (String x : TAILS) l.add(pre(t.id) + x);
        return l;
    }

    private final Context app;
    private final SharedPreferences sp;
    private final SceneLogic logic;
    private final Listener to;
    private final Book book;
    private final BootLog boot;
    /** 这款车的配置：日志里哪一行是什么 */
    private final CarFile file;
    private final CarLog car;
    /** 车型配置声明的平台适配只读源与 QNX 信号总线按需只读源，以及多源融合 */
    private AdpState adpState;
    private final CanSignalState canState;
    private VehicleFusion fusion;
    private volatile QnxCanClient qnxCan;
    private volatile long powerOffSinceMs;
    /** 这台车的日志里报过哪几种，记着，下次一开机就知道 */
    private final Set<String> known;
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor();
    /** 学会的，信号 → 怎么认。换的时候整份换 */
    private volatile Map<String, Sig> sigs = Collections.emptyMap();
    /** 记忆库里有、现在还没有来源的：听到了就用上 */
    private List<JSONObject> spare = new ArrayList<JSONObject>();
    private long spareAt;
    private SignalWatch watch;
    private LogTail tail;
    private boolean soon;
    /** 正在听的这一行是多久以前打的 */
    private long old;
    /** 上一次记下的闪灯 */
    private long flash;
    private long darkAt;
    private volatile boolean altStarted;
    private volatile String seen = "";
    /** 车外日志里数字变过的都记在这里，见 CarTrace */
    private static Journal flow;
    private final CarTrace trace = new CarTrace();

    CarState(Context c, SharedPreferences sp, SceneLogic logic, Book book, Listener to) {
        app = c;
        this.sp = sp;
        this.book = book;
        this.logic = logic;
        this.to = to;
        file = Cars.now(c);
        car = new CarLog(file);
        adpState = new AdpState(file.adp);
        canState = new CanSignalState(file.fcan);
        fusion = new VehicleFusion(file, adpState, canState);
        flow = new Journal(new File(c.getFilesDir(), "car-flow"), 1 << 20, 6);
        logic.timing(file.ask, file.flash, file.ajar);
        boot = new BootLog(c);
        known = new TreeSet<String>(Arrays.asList(sp.getString("log_heard", "").split(",")));
        known.remove("");
        car.prnd = sp.getBoolean("log_prnd", false);
        if (!sp.getBoolean("lock_turned", false)) {
            /* 以前把锁车、解锁认反了，那时候照着反的学会的、记下的都不要，用自带的 */
            if (Boolean.FALSE.equals(agrees())) drop(SignalMatch.LOCK);
            sp.edit().putBoolean("lock_turned", true).remove("log_lock_is").apply();
        }
    }

    /** 车机刚开机，别的都还没起来：先听着车外的日志，照上回听的那几样。上回什么都没听到过的车不用 */
    static void ahead(Context c) {
        SharedPreferences sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        String past = sp.getString("log_past", "");
        boolean any = false;
        for (String k : Scenes.KEYS) any |= sp.getBoolean("scene_on_" + k, false);
        if (past.length() == 0 || !any) return;
        ChannelStore.init(c);
        LogTail.ahead(sp.getString("log_from", ""), past.split("\n"), OLD_LINES);
    }
    /** 听日志时先写的是哪几个程序，靠它认出留在车外的是不是我们的。没在听就是空 */
    static String hears(Context c) {
        String s = Cars.now(c).sources;
        return s.length() > 0 ? s : LogTail.main(c.getSharedPreferences("cartalk", Context.MODE_PRIVATE).getString("log_from", ""));
    }
    private static final int OLD_LINES = 60;

    void start() {
        if (justBooted()) logic.boot(System.currentTimeMillis(), boot.booted());
        VehicleMonitor.setSignalListener(this);
        VehicleMonitor.getShared(app).start();
        look();                 // 先记下现在的样子；不然什么都读不到时，第一次熄屏会被当成「初始状态」漏掉
        bind();
        /* 还没适配的车听不到车外日志：系统设置、系统广播有变化就记进流水账，同时启动只读 FDBus 与平台适配服务探路 */
        startConfiguredSources();
        if (!ChannelConfig.ready()) {
            startAltSources();
            SignalWatch.quiet(app, new SignalWatch.Sink() {
                @Override public void on(String key, String val) {
                    long t = System.currentTimeMillis();
                    String s = trace.take(key, val, t);
                    if (s.length() > 0) flow.put(t, s);
                }
            }).start();
        }
        /* 1.7 以前学会的只在设置里，也记进记忆库：手机上能留一份，换了车机带得过去 */
        for (Sig x : sigs.values()) if (book.get(x.topic, x.key) == null) jot(x.topic, "learn");
        clock.scheduleWithFixedDelay(new Runnable() {
            @Override public void run() {
                try {
                    look();
                    boot.beat(Boolean.TRUE.equals(locked()) && ignition() < 4, System.currentTimeMillis());
                } catch (RuntimeException e) { Log.w(TAG, "这一次没看成: " + e); }        // 抛出去的话，以后就再也不看了
            }
        }, 1, 1, TimeUnit.SECONDS);
    }

    // ---------------------------------------------------------------- 学会的信号

    /** @param from 怎么来的，见 Book */
    void learned(String topic, SignalMatch.Hit h, String from) {
        keep(topic, h.key, h.on, h.off, h.seen > 8, h.hold, h.scale);
        jot(topic, from);
        mine(topic);
        bind();
    }
    /**
     * 自带的读得到，识别前也提示过不用识别，还是识别了，认出来的又不是自带的那一行：说明自带的在这辆车上不对，照识别的来。
     * 1.10.2 和更早的版本没有提示，也没有这一笔，更新后都改用自带的。
     */
    private void mine(String topic) { if (heard(topic)) sp.edit().putBoolean(pre(topic) + "_mine", true).apply(); }
    /** 车型配置里写了怎么读，这辆车也真的报过 */
    private boolean heard(String topic) {
        return known.contains(Topic.gear(topic) ? "lever" : topic.equals("left") || topic.equals("right") || topic.equals("hazard") ? "turn" : topic.equals("low") ? "battery" : topic);
    }
    /** 把正用着的这一条记进记忆库 */
    private void jot(String topic, String from) {
        String p = pre(topic);
        try {
            book.put(new JSONObject().put("topic", topic).put("key", sp.getString(p + "_key", "")).put("on", sp.getString(p + "_lock", "")).put("off", sp.getString(p + "_unlock", ""))
                    .put("steady", sp.getBoolean(p + "_steady", false)).put("hold", sp.getInt(p + "_hold", 0)).put("scale", Double.parseDouble(sp.getString(p + "_scale", "1"))).put("car", Build.MODEL).put("from", from));
        } catch (JSONException | NumberFormatException ignore) { }
    }

    /** 用记忆库里的这一条 */
    synchronized void adopt(JSONObject o) {
        keep(o.optString("topic"), o.optString("key"), o.optString("on"), o.optString("off"), o.optBoolean("steady"), o.optInt("hold"), o.optDouble("scale", 1));
        mine(o.optString("topic"));
        bind();
    }
    /** 记忆库变了，看看有没有能顶上的 */
    synchronized void recheck() {
        List<JSONObject> was = spare;
        recall();
        if (!was.equals(spare)) bind();
    }

    private void keep(String topic, String key, String on, String off, boolean steady, int hold, double scale) {
        String p = pre(topic);
        Log.i(TAG, "按 " + key + " 判断" + topic + "，" + on + " / " + off + (hold > 0 ? "，停了 " + hold + " 毫秒算没了" : "") + (scale == 1 ? "" : "，乘以 " + scale));
        sp.edit().putString(p + "_key", key).putString(p + "_lock", on).putString(p + "_unlock", off).putBoolean(p + "_steady", steady).putInt(p + "_hold", hold).putString(p + "_scale", String.valueOf(scale)).apply();
    }

    /** 不用这个了。@param bad 试过，不对：记忆库里也记一笔，以后不会自己用上 */
    void forget(String topic, boolean bad) {
        Sig x = sigs.get(topic);
        if (x != null && bad) book.mark(topic, x.key, "bad");
        drop(topic);
        bind();
    }
    private void drop(String topic) {
        SharedPreferences.Editor e = sp.edit();
        for (String t : TAILS) e.remove(pre(topic) + t);
        e.apply();
    }

    boolean has(String topic) { return sigs.containsKey(topic); }
    /** 正按哪个信号判断，没有就是空 */
    String key(String topic) { Sig x = sigs.get(topic); return x == null ? "" : x.key; }

    /** 正用着的、识别出来的那几条，导出车型配置时带上 */
    synchronized JSONArray learned() {
        JSONArray a = new JSONArray();
        for (Sig x : sigs.values()) {
            String p = pre(x.topic);
            try {
                JSONObject o = new JSONObject().put("topic", x.topic).put("key", x.key).put("on", sp.getString(p + "_lock", "")).put("off", sp.getString(p + "_unlock", ""));
                if (sp.getBoolean(p + "_steady", false)) o.put("steady", true);
                if (x.hold > 0) o.put("hold", x.hold);
                if (x.scale != 1) o.put("scale", x.scale);
                a.put(o);
            } catch (JSONException ignore) { }
        }
        return a;
    }

    /** 识别时参考以前的经验 */
    final SignalMatch.Memory memory = new SignalMatch.Memory() {
        @Override public double of(String topic, SignalMatch.Hit h) {
            /* 车型配置里写着的那一个，又正好跟着提示变，就是它 */
            Boolean own = file.same(topic, h.key, h.on);
            if (own != null) return own ? 60 : -60;
            /* 别的动作正用着同一个值：左转灯和双闪、倒挡和前进挡不会是同一个 */
            for (Sig x : sigs.values()) if (!x.topic.equals(topic) && x.key.equals(h.key) && x.on(h.on)) return -200;
            JSONObject o = book.get(topic, h.key);
            String s = o == null ? "gone" : o.optString("state");
            return "gone".equals(s) ? 0 : "bad".equals(s) ? -30 : 25 + Math.min(15, o.optInt("n"));
        }
    };

    /** 有一个场景真的触发了：记忆库里给它记一次 */
    void counted(String topic) {
        String k = key(topic);
        if (k.length() == 0) for (JSONObject o : book.of(topic, Build.MODEL)) if ("built".equals(o.optString("from")) && !file.foreign(o)) { k = o.optString("key"); break; }
        if (k.length() > 0) book.hit(topic, k);
    }

    /** 不用学就有来源了 */
    private boolean sourced(String topic) {
        if (SignalMatch.LOCK.equals(topic)) return VehicleMonitor.doorLocked() != null || known.contains("lock") || AdapterSignals.doorLocked() != null;
        if (SignalMatch.BELT.equals(topic)) return VehicleMonitor.belted() != null || known.contains("belt");
        if (Topic.gear(topic)) return builtGear();
        if ("left".equals(topic) || "right".equals(topic)) return VehicleMonitor.turnState() >= 0 || known.contains("turn");
        if ("hazard".equals(topic)) return VehicleMonitor.hazard() != null || known.contains("turn");
        if ("door".equals(topic)) return VehicleMonitor.doorOpen() != null || known.contains("door")
                || known.contains("doorfl") || known.contains("doorfr") || known.contains("doorrl") || known.contains("doorrr")
                || AdapterSignals.doorOpen() != null;
        if ("power".equals(topic)) return VehicleMonitor.ignition() >= 0 || known.contains("power") || AdapterSignals.ignition() >= 0;
        if ("charge".equals(topic)) return VehicleMonitor.chargeConnected() != null || known.contains("charge");
        if (Topic.part(topic)) return known.contains(topic);
        return VehicleMonitor.battery() >= 0 || known.contains("battery") || AdapterSignals.battery() >= 0;
    }

    /** 换挡杆自己报得出是哪个挡，挡位都不用识别 */
    boolean levered() { return known.contains("lever"); }
    /** 挡位不用学就知道 */
    private boolean builtGear() { return VehicleMonitor.gearCanonical().length() > 0 || known.contains("lever") || car.prnd || AdapterSignals.gear().length() > 0; }

    /** 记忆库里的哪些可以顶上。别的车主认出来的，要正用着他那份配置才算，配置里的规则认得的也不用它 */
    private void recall() {
        List<JSONObject> l = new ArrayList<JSONObject>();
        for (Topic t : Topic.ALL) if (!sigs.containsKey(t.id) && !sourced(t.id)) for (JSONObject o : book.of(t.id, Build.MODEL)) {
            String from = o.optString("from");
            if (!"built".equals(from) && !file.foreign(o) && !("seed".equals(from) && file.covers(t.id)) && !odd(t.id, o.optString("key"), o)) l.add(o);
        }
        spare = l;
    }

    private void use(JSONObject o) {
        String t = o.optString("topic");
        Log.i(TAG, "记忆库里有" + Topic.of(t).name + "，听到了，用上");
        keep(t, o.optString("key"), o.optString("on"), o.optString("off"), o.optBoolean("steady"), o.optInt("hold"), o.optDouble("scale", 1));
        load();
        recall();
    }

    /** 日志里听到了记忆库里的哪一个，就用上哪一个 */
    private void remind(String[] line) {
        for (JSONObject o : spare) {
            if (sourced(o.optString("topic"))) continue;
            for (String k : SignalMatch.parts(o.optString("key"))) if (k.startsWith("log:") && SignalMatch.logValue(k, line) != null) { use(o); return; }
        }
    }

    /** 不在日志里的：读得到就用上 */
    private void present(long t) {
        if (spare.isEmpty() || t - spareAt < 10000) return;
        spareAt = t;
        for (JSONObject o : spare) {
            String k = o.optString("key");
            if (k.startsWith("log:") || sourced(o.optString("topic"))) continue;
            String v = k.startsWith("prop:") ? VehicleMonitor.read(k) : k.startsWith("set:") ? setting(k) : o.optString("car").equals(Build.MODEL) ? "" : null;
            if (v == null) continue;
            use(o);
            bind();
            return;
        }
    }
    private String setting(String k) {
        String[] p = k.substring(4).split("/", 2);
        try { return p.length < 2 ? null : "global".equals(p[0]) ? Settings.Global.getString(app.getContentResolver(), p[1]) : "secure".equals(p[0]) ? Settings.Secure.getString(app.getContentResolver(), p[1]) : Settings.System.getString(app.getContentResolver(), p[1]); }
        catch (RuntimeException e) { return null; }
    }

    /**
     * 自带的听得到就用自带的，那是在实车上核对过的。识别是碰运气的：好几行日志一起变，认成哪一行都有过，
     * 「不在 P 挡」当过倒挡，安全带取过上一次的数。锁车学出来是反着的就听学会的，别的车可能真是那样。
     */
    private void tidy() {
        for (Topic t : Topic.ALL) {
            Sig x = load(t.id);
            if (x == null) continue;
            if (odd(t.id, x.key, book.get(t.id, x.key))) book.mark(t.id, x.key, "bad");
            else if (Topic.gear(t.id) || !heard(t.id) || sp.getBoolean(pre(t.id) + "_mine", false) || t.id.equals(SignalMatch.LOCK) && Boolean.FALSE.equals(agrees())) continue;
            forgetQuietly(t.id);
        }
        Sig b = load(SignalMatch.BELT);
        if (Boolean.TRUE.equals(agrees())) forgetQuietly(SignalMatch.LOCK);
        if (b != null && file.same(SignalMatch.BELT, b.key, b.on[0]) != null) forgetQuietly(SignalMatch.BELT);
        for (Topic t : Topic.ALL) {
            Sig c = t.id.equals("charge") || Topic.part(t.id) ? load(t.id) : null;
            if (c != null && file.same(t.id, c.key, c.on[0]) != null) forgetQuietly(t.id);
        }
        lever();
    }
    /**
     * 换挡杆自己报得出是哪个挡，就不用识别来的。识别倒挡只在 P 和 R 之间换，「不在 P 挡」也对得上，
     * 有人就认成了它，一挂 D 就响倒车。是同一行、认出了别的数的才留着，别的车可能真是那样。
     */
    private void lever() {
        if (known.contains("lever")) for (String[] k : Sig.GEARS) {
            Sig g = load(k[0]);
            if (g == null) continue;
            String say = g.part.length > 1 ? null : file.says("gear", g.key, g.on[0]);
            if (say == null || say.equals(k[1])) forgetQuietly(k[0]);
        }
    }
    /** 自动认出来的一对日志，其实两句没关系。自己挑的、AI 挑的不管 */
    private static boolean odd(String topic, String key, JSONObject o) {
        return SignalMatch.odd(topic, key) && (o == null || !o.optString("from").matches("pick|ai"));
    }
    /** 学会的锁车信号和自带的方向一不一样 */
    private Boolean agrees() {
        String p = pre(SignalMatch.LOCK);
        return file.agrees(sp.getString(p + "_key", ""), sp.getString(p + "_lock", ""), sp.getString(p + "_unlock", ""));
    }
    private void forgetQuietly(String topic) {
        Log.i(TAG, "以前识别的" + topic + "信号不用了，用自带的");
        drop(topic);
    }

    private void load() {
        Map<String, Sig> m = new LinkedHashMap<String, Sig>();
        for (Topic t : Topic.ALL) {
            Sig x = load(t.id), was = sigs.get(t.id);
            if (x != null) m.put(t.id, x.same(was) ? was : x);       // 没换的留着，现在的样子别丢了
        }
        sigs = m;
        logic.explicitLock = m.containsKey(SignalMatch.LOCK) || known.contains("lock");
        logic.powerSure = m.containsKey("power") || known.contains("power") || sp.getBoolean("saw_off", false);
        logic.guarded(known.contains("guard"));
    }

    private synchronized void bind() {
        if (watch != null) watch.stop();
        if (tail != null) tail.stop();
        watch = null;
        tail = null;
        tidy();
        load();
        recall();
        List<String> logs = new ArrayList<String>(), rest = new ArrayList<String>();
        StringBuilder past = new StringBuilder(file.past[1]);
        for (Sig x : sigs.values()) for (String k : x.part) {
            (k.startsWith("log:") ? logs : rest).add(k);
            /* 刚接上时也找找它以前打的那几行，知道现在是什么样。车外一条命令不能太长 */
            String w = k.startsWith("log:") && x.hold == 0 ? word(k) : "";
            if (w.length() > 0 && past.length() + w.length() < 150 && !past.toString().contains(w)) past.append(past.length() > 0 ? "|" : "").append(w);
        }
        if (!rest.isEmpty()) {
            watch = new SignalWatch(app, rest.toArray(new String[0]), this);
            watch.start();
        }
        String from = sources(logs), old = file.past[0] + "\n" + past;
        if (from == null) return;                                                 // 这份配置什么日志都不认得，也没学过
        boolean must = !logs.isEmpty() || !known.isEmpty();
        tail = LogTail.join(from, old.split("\n"), OLD_LINES, must, this);
        if (must && !(from.equals(sp.getString("log_from", "")) && old.equals(sp.getString("log_past", "")))) sp.edit().putString("log_from", from).putString("log_past", old).apply();
    }

    /** 听哪几个程序：配置里认得的、学会的，还有记忆库里也许用得上的；加号后面是只拿来看的。空 = 全听，null = 没有要听的 */
    private String sources(List<String> logs) {
        List<String> l = new ArrayList<String>();
        if (file.sources.length() > 0) l.addAll(Arrays.asList(file.sources.split(",")));
        String mine = SignalMatch.logSource(logs.toArray(new String[0]));
        if (!logs.isEmpty() && mine.length() == 0) return "";                     // 名字不规矩，只能全听
        for (String s : mine.split(",")) if (s.length() > 0 && !l.contains(s)) l.add(s);
        int size = 0;
        for (String s : l) size += s.length() + 1;
        if (size > 170) return "";                                                // 一条命令写不下
        for (JSONObject o : spare) for (String s : SignalMatch.logSource(o.optString("key")).split(",")) {
            if (s.length() == 0 || l.contains(s) || size + s.length() > 170) continue;
            l.add(s);
            size += s.length() + 1;
        }
        StringBuilder b = new StringBuilder(), more = new StringBuilder();
        for (String s : l) b.append(b.length() > 0 ? "," : "").append(s);
        for (String s : file.also.split(",")) {
            if (s.length() == 0 || l.contains(s) || size + s.length() > 170) continue;
            more.append(more.length() > 0 ? "," : "+").append(s);
            size += s.length() + 1;
        }
        return b.length() + more.length() == 0 ? null : b.append(more).toString();
    }

    /** 一行日志里最长的那个词，拿去 grep */
    private static String word(String key) {
        String bus = SignalMatch.bus(key), best = "";
        if (bus.length() > 0) return bus.substring(0, bus.indexOf(','));          // 总线上的没有名字，找它的编号
        for (String w : SignalMatch.logText(key).split("[^A-Za-z_]+")) if (w.length() > best.length()) best = w;
        return best.length() < 5 ? "" : best;
    }

    // ---------------------------------------------------------------- 听到变化

    /** 车辆属性、系统设置之类 */
    @Override public void on(String key, String val) {
        List<String> hits = null;
        synchronized (this) {
            Boolean was = locked();
            int power = ignition();
            boolean got = false;
            for (Sig x : sigs.values()) for (int i = 0; i < x.part.length; i++) if (x.part[i].equals(key)) got |= x.set(i, val, System.currentTimeMillis());
            if (got) hits = step(was, power, car.charge);
        }
        if (hits != null) to.fired(hits);
    }

    /** 车外系统的一行日志 */
    @Override public void line(String s, long age) {
        List<String> hits;
        synchronized (this) {
            Boolean was = locked(), gun = car.charge;
            int power = ignition();
            long t = System.currentTimeMillis() - Math.max(0, age);
            String keep = age < 0 ? "" : trace.take(s, t);
            if (keep.length() > 0) flow.put(t, keep);
            boolean got = car.line(s, t);
            String[] kv = null;
            if (!spare.isEmpty()) remind(kv = SignalMatch.splitLog(s));
            for (Sig x : sigs.values()) {
                if (!x.log()) continue;
                if (kv == null) kv = SignalMatch.splitLog(s);
                for (int i = 0; i < x.part.length; i++) {
                    String v = SignalMatch.logValue(x.part[i], kv);
                    if (v != null) got |= x.set(i, v, t);
                }
            }
            if (!got) return;
            if (known.addAll(car.heard)) remember();
            if (car.flashAt != flash) {
                flash = car.flashAt;
                Log.i(TAG, "两边的转向灯一起亮了" + (age > 1000 ? "，" + age / 1000 + " 秒前" : ""));
            }
            if (car.prnd && !sp.getBoolean("log_prnd", false)) {
                Log.i(TAG, "开起来看出了挡位数字的顺序：0 1 2 3 是 P R N D");
                sp.edit().putBoolean("log_prnd", true).apply();
            }
            if (age < 0 || age > JUST_NOW_MS) {
                logic.settle(snap());
                if (logic.owing()) again();
                return;
            }
            old = age;
            hits = step(was, power, gun);
            old = 0;
        }
        to.fired(hits);
    }

    private void remember() {
        StringBuilder b = new StringBuilder();
        for (String k : known) b.append(b.length() > 0 ? "," : "").append(k);
        sp.edit().putString("log_heard", b.toString()).apply();
        logic.explicitLock |= known.contains("lock");
        logic.powerSure |= known.contains("power");
        logic.guarded(known.contains("guard"));
        /* 头一回听到配置里写的：以前自己识别的那条换掉。充电枪就容易认成仪表的提示音，只在通电时才有，熄火后插枪就不响 */
        tidy();
        load();
        recall();
        Log.i(TAG, "车外日志里报得出的：" + b);
    }

    @Override public synchronized void lost() {
        car.lost();
        for (Sig x : sigs.values()) if (x.log() && x.hold > 0) x.forget();
    }

    /** 这一条是跟着别的车型配置来的 */
    boolean foreign(JSONObject o) { return file.foreign(o); }

    /** 头一回听到的也可能是刚变的：先把上一刻补成相反的样子，再看触发了什么 */
    private List<String> step(Boolean was, int power, Boolean gun) {
        Boolean is = locked();
        int now = ignition();
        Sig lock = sigs.get(SignalMatch.LOCK), pow = sigs.get("power");
        boolean settled = tail != null && tail.steadyMs() > SETTLED_MS;
        /* 刚开机时会把原来的样子报一遍，不算；可要是灯也跟着闪了，就是真有人在锁车、解锁 */
        boolean flashed = car.flashAt > 0 && Math.abs(System.currentTimeMillis() - old - car.flashAt) <= file.flash;
        if (was == null && is != null && (lock != null ? lock.first() : settled || flashed || !is && !fresh())) logic.before(!is, -1, null);
        if (power < 0 && now >= 0 && (pow != null ? pow.first() : settled || car.power > 1)) logic.before(null, now >= 4 ? 1 : 4, null);
        if (gun == null && car.charge != null && settled) logic.before(null, -1, !car.charge);
        return step();
    }

    private List<String> step() {
        SceneLogic.Snap s = snap();
        record(s);
        if (!logic.powerSure && s.ignition > 0 && s.ignition < 4) {      // 有的车机一直报通着电；报过断电的才信得过
            logic.powerSure = true;
            sp.edit().putBoolean("saw_off", true).apply();
        }
        SceneLogic.Hits hits = logic.step(s);
        if (hits.power != null) to.power(hits.power);
        tellOpen(s.open);
        /* 车开走过，上一次锁车就翻篇了。锁车时车外日志可能断过，不清掉的话下次锁车会被当成重复的 */
        if (s.kmh > 5) {
            Sig lock = sigs.get(SignalMatch.LOCK);
            car.locked = null;
            if (lock != null && lock.log()) lock.forget();
        }
        /* 转向灯是闪的，关掉时没有一行告诉我们，得自己接着看 */
        boolean live = car.flashing(s.now) || logic.soon();
        for (Sig x : sigs.values()) live |= x.live(s.now);
        if (live) again();
        return hits;
    }

    /** 过 200 毫秒再看一次 */
    private void again() {
        if (soon) return;
        soon = true;
        clock.schedule(new Runnable() {
            @Override public void run() {
                synchronized (CarState.this) { soon = false; }
                look();
            }
        }, 200, TimeUnit.MILLISECONDS);
    }

    /**
     * 启动车型配置里声明的增强只读源（adp 平台适配 getData + fcan QNX CAN 信号按需订阅）。
     * 与 startAltSources 的区别：不要求全车已知信号为空；坦克 400 有锁车/转向日志，但依然缺车窗、天窗、机盖和真转速油门，
     * 靠这两路补上。锁车/防盗/转向仍优先走作者实车校准过的日志规则。
     */
    private void startConfiguredSources() {
        if (!file.adp.isEmpty()) {
            AdapterSignals.configure(file.adp);
            AdapterSignals as = AdapterSignals.get(app);
            this.adpState = as.adpState();          // 与 AdapterSignals 单例共享同一份缓存，保证读到最新轮询值
            this.fusion = new VehicleFusion(file, this.adpState, canState);
            AdapterSignals.setListener(this);
            as.start();
        }
        if (!file.fcan.isEmpty()) {
            QnxCanClient qc = QnxCanClient.createOrGet(canState);
            qnxCan = qc;
            qc.setListener(new QnxCanClient.Listener() {
                @Override public void onCanUpdated() { look(); }
            });
            qc.setAwakeSupplier(new QnxCanClient.AwakeSupplier() {
                @Override public boolean isAwake() { return signalsAwake(); }
            });
            qc.start();
        }
    }

    /** 电源分层：明确 OFF（ignition==1）后，动力类信号（非 keepOff=true）不再使用旧缓存；ACC/ON/未知由流新鲜度自管 */
    private boolean signalsAwake() {
        int ig = ignition();
        long now = SystemClock.elapsedRealtime();
        if (ig == 1) {
            if (powerOffSinceMs == 0) powerOffSinceMs = now;
            // OFF 后给 10 秒过渡（车门、尾门正在动作），超过 10 秒非安防信号暂停
            return now - powerOffSinceMs < 10000L;
        }
        powerOffSinceMs = 0;
        return true;
    }

    /** 启动备选只读信号源（平台适配服务 getData + FDBus MCU CAN），仅在无 QNX 日志/标准 VHAL 为样板时兜底 */
    private void startAltSources() {
        if (altStarted) return;
        altStarted = true;
        AdapterSignals.setListener(this);
        AdapterSignals.get(app).start();
        FdbusClient.setListener(this);
        FdbusClient.get(app).start();
    }

    private void look() {
        if (!altStarted && VehicleMonitor.toy() && known.isEmpty()) startAltSources();
        List<String> hits;
        synchronized (this) {
            present(System.currentTimeMillis());
            hits = step();
        }
        to.fired(hits);
    }

    @Override public void onAdapterUpdated() { look(); }
    @Override public void onFdbusUpdated() { look(); }

    /** 上一次说出去的：哪几处开着、是不是正等着 */
    private List<String> told = Collections.emptyList();
    private boolean toldWait;
    private void tellOpen(List<String> open) {
        boolean wait = logic.waiting();
        if (open.equals(told) && wait == toldWait) return;
        told = open;
        toldWait = wait;
        to.open(open, wait);
    }

    @Override public void onVehicleSignalUpdated() { look(); }

    @Override public void onScreenInteractiveChanged(boolean on) {
        long now = System.currentTimeMillis();
        synchronized (this) {
            /* 车睡着时听不到车外的日志，醒来就当不知道系没系，等下一条 */
            if (on && now - darkAt > 60000) {
                Sig belt = sigs.get(SignalMatch.BELT);
                if (belt != null && belt.log()) belt.forget();
                car.belted = null;
            }
            if (!on) darkAt = now;
        }
        look();
    }

    /** 车机刚开机 */
    private static boolean fresh() { return SystemClock.elapsedRealtime() < 180000; }
    /** 这次开机以后头一回跑起来。更新完重开的不算，那时人在车里 */
    private boolean justBooted() {
        int n = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        if (!fresh() || n > 0 && n == sp.getInt("boot_seen", 0)) return false;
        sp.edit().putInt("boot_seen", n).apply();
        return true;
    }

    // ---------------------------------------------------------------- 现在的样子

    /** 日历的钟比走时的钟多走了多少，见 {@link #snap} */
    private long drift = System.currentTimeMillis() - SystemClock.uptimeMillis();

    private SceneLogic.Snap snap() {
        SceneLogic.Snap s = new SceneLogic.Snap();
        s.now = System.currentTimeMillis();
        /* 走时的钟停过、日历的钟没停，就是睡了一觉刚醒（LogTail 也这样认）。联网改了时间也会进来，不要紧 */
        long d = s.now - SystemClock.uptimeMillis();
        if (d - drift > 3000) {
            Log.i(TAG, "车机睡了 " + (d - drift) / 1000 + " 秒，刚醒");
            logic.woke(s.now);
        }
        drift = d;
        s.old = old;
        s.gear = read();
        float v = VehicleMonitor.speedKmh();
        if (v < 0 && car.paced()) v = car.kmh;
        if (v < 0) v = FdbusClient.speedKph();
        if (v < 0) v = AdapterSignals.speedKmh();
        float cv = canState.speedKmh(SystemClock.elapsedRealtime());
        if (v < 0 && cv >= 0) v = cv;
        s.kmh = Math.max(0, v >= 0 ? v : car.kmh);
        s.ignition = ignition();
        s.locked = locked();
        s.guard = car.guard;
        s.guardAt = car.guardAt;
        s.flashAt = car.flashAt;
        s.door = door(s.now);
        s.open = open(s.now);
        s.turn = turn(s.now);
        s.hazard = hazard(s.now);
        s.belted = belted();
        s.battery = battery();
        s.charge = charge(s.now);
        s.fresh = fresh();
        s.screen = VehicleMonitor.isScreenInteractive();
        return s;
    }

    /** P / R / N / D；- 是认得出不是 P、R，说不准是哪个；空 = 不知道 */
    String gear() { return logic.gear(); }
    /** 信号现在报的挡位，断电以后的也照报 */
    private String read() {
        boolean lever = known.contains("lever");
        String mine = Sig.gear(sigs, System.currentTimeMillis(), !lever);       // 换挡杆自己报得出，就不用从别的挡去推
        if (mine.length() > 0 && !mine.equals("-")) return mine;
        String g = VehicleMonitor.gearCanonical();
        if (g.length() == 0) g = lever ? car.lever() : car.prnd ? CarLog.letter(car.gear, "1", "0") : "";
        if (g.length() == 0) g = AdapterSignals.gear();
        return g.length() > 0 ? g : mine;
    }

    /** 1 断电，3 ACC，4 通电，-1 不知道 */
    int ignition() {
        Sig x = sigs.get("power");
        Boolean off = x == null ? null : x.state(System.currentTimeMillis());
        if (off != null) return off ? 1 : 4;
        if (VehicleMonitor.ignition() >= 0) return VehicleMonitor.ignition();
        int c = car.ignition();
        return c >= 0 ? c : AdapterSignals.ignition();
    }

    private Boolean door(long t) {
        Sig x = sigs.get("door");
        if (x != null) return x.known(t);
        if (VehicleMonitor.doorOpen() != null) return VehicleMonitor.doorOpen();
        Boolean cd = car.door == null && known.contains("door") ? Boolean.FALSE : car.door;
        if (cd != null) return cd;
        Boolean ad = fusion.door(null, SystemClock.elapsedRealtime());
        return ad != null ? ad : AdapterSignals.doorOpen();
    }

    /** 这一处开没开着，空 = 不知道（手动识别 > 日志规则 > 车型 adp 映射 > 车型 CAN 信号） */
    Boolean open(String part, long t) {
        Sig x = sigs.get(part);
        if (x != null) return x.state(t);
        return fusion.openPart(part, car.open(part), SystemClock.elapsedRealtime());
    }
    /** 现在开着的几处，见 {@link SceneLogic.Snap#open} */
    synchronized List<String> open() { return open(System.currentTimeMillis()); }
    /** 现在开着的几处。一个门都分不出来的车，用报「有门开着」的那个信号 */
    private List<String> open(long t) {
        List<String> l = new ArrayList<String>();
        boolean each = false;
        for (String k : Topic.PARTS) {
            if (k.startsWith("door")) each |= has(k) || known.contains(k) || file.covers(k) || fusion.supported(k);
            if (Boolean.TRUE.equals(open(k, t))) l.add(k);
        }
        if (!each && Boolean.TRUE.equals(door(t))) l.add(0, "door");
        return l;
    }

    private Boolean charge(long t) {
        Sig x = sigs.get("charge");
        return x != null ? x.known(t) : VehicleMonitor.chargeConnected() != null ? VehicleMonitor.chargeConnected() : car.charge;
    }

    private Boolean hazard(long t) {
        Sig x = sigs.get("hazard"), l = sigs.get("left"), r = sigs.get("right");
        if (x != null) return Boolean.TRUE.equals(x.known(t)) && !x.recent(t) ? null : x.known(t);
        Boolean hz = VehicleMonitor.hazard();
        if (hz != null) return hz;
        if (l != null && r != null) return Sig.both(l, r, t) && l.recent(t) && r.recent(t);
        return known.contains("turn") ? Boolean.valueOf(Boolean.TRUE.equals(car.hazard(t))) : null;
    }

    /** -1 不知道，0 没打，1 右转，2 左转 */
    private int turn(long t) {
        Sig l = sigs.get("left"), r = sigs.get("right");
        int own = VehicleMonitor.turnState() >= 0 ? VehicleMonitor.turnState() : known.contains("turn") ? Math.max(0, car.turn(t)) : -1;
        return l == null && r == null ? own : Sig.turn(l, r, own, Boolean.TRUE.equals(hazard(t)), t);
    }

    /** 百分之几，-1 = 读不到 */
    private int battery() {
        Sig x = sigs.get("low");
        if (x != null) return x.now() == null ? -1 : SignalMatch.percent(x.now(), x.scale);
        if (VehicleMonitor.battery() >= 0) return VehicleMonitor.battery();
        if (car.battery >= 0) return car.battery;
        int ab = AdapterSignals.battery();
        if (ab >= 0) return ab;
        return fusion.batteryPct(SystemClock.elapsedRealtime(), -1);
    }

    int kmh() {
        float cv = canState.speedKmh(SystemClock.elapsedRealtime());
        if (cv >= 0) return Math.round(cv);
        float v = VehicleMonitor.speedKmh();
        if (v < 0 && car.paced()) v = car.kmh;
        if (v < 0) v = FdbusClient.speedKph();
        if (v < 0) v = AdapterSignals.speedKmh();
        return Math.round(v >= 0 ? v : car.kmh);
    }

    /** 高精度实时车速（km/h，保留一位小数用于菜单显示）：CAN 优先，其次 getData 适配车速 */
    float liveSpeedKmh() {
        float cv = canState.speedKmh(SystemClock.elapsedRealtime());
        if (cv >= 0) return cv;
        float av = AdapterSignals.speedKmh();
        if (av >= 0) return av;
        return kmh();
    }

    /** 实测节气门开度百分比（0~100），读不到返回 -1 */
    int liveThrottlePlatePct() { return canState.throttlePlatePct(SystemClock.elapsedRealtime()); }

    /** 实测曲轴扭矩（N·m），读不到返回 -999 */
    double liveTorqueNm() { return canState.torqueNm(SystemClock.elapsedRealtime()); }

    /** 实时车速，声浪跟着它走；-1 = 这款车没有。不动的时候不会报，没听到过就是停着 */
    float pace() {
        // CAN ESP_FD2_VehSpd 高频实时车速优先，保证匀速行驶时声浪也能紧跟而不掉到推算
        float cv = canState.speedKmh(SystemClock.elapsedRealtime());
        if (cv >= 0) return cv;
        if (VehicleMonitor.freshSpeed() && !CarLog.recent(car.paceAt, System.currentTimeMillis(), 1200)) return VehicleMonitor.speedKmh();
        if (car.paced()) return roadLive() ? car.pace : 0;
        float av = AdapterSignals.speedKmh();
        if (av >= 0) return av;
        float fv = FdbusClient.speedKph();
        if (fv >= 0) return fv;
        return -1;
    }

    /** 发动机真实转速（rpm）：CAN 按需订阅 > FdbusClient MCU 0x111 > AdapterSignals getData；-1 表示当前无新鲜读数 */
    int liveRpm() {
        return fusion.rpm(SystemClock.elapsedRealtime(), FdbusClient.rpm(), AdapterSignals.rpm());
    }

    /** 日志里的车速只在变化时出现，匀速时仍有约每 30 秒一次的状态行。 */
    private boolean logFresh() { return CarLog.recent(car.liveAt, System.currentTimeMillis(), 45000); }
    boolean roadLive() { return VehicleMonitor.freshSpeed() || canState.speedKmh(SystemClock.elapsedRealtime()) >= 0 || car.paced() && speedWithin(45000) || FdbusClient.speedWithin(4000) || AdapterSignals.speedWithin(5000); }
    boolean speedWithin(long ms) { return CarLog.recent(car.speedAt, System.currentTimeMillis(), ms) || canState.speedKmh(SystemClock.elapsedRealtime(), ms) >= 0 || FdbusClient.speedWithin(ms) || AdapterSignals.speedWithin(ms); }
    int foot() {
        int cb = canState.brakeSwitch(SystemClock.elapsedRealtime());
        if (cb >= 0) return cb;
        if (logFresh() && car.foot >= 0) return car.foot;
        if (ignition() == 1) return 0;
        return car.foot;
    }
    int cog() {
        int g = VehicleMonitor.cog();
        if (g > 0) return g;
        if (logFresh() && car.cog > 0) return car.cog;
        return AdapterSignals.cog();
    }
    boolean manual() { return VehicleMonitor.manual() || car.manual && logFresh() || AdapterSignals.manual(); }
    int pedal(boolean accelerator) {
        if (accelerator) {
            int g = fusion.gasPct(SystemClock.elapsedRealtime());
            if (g >= 0) return g;
        }
        int v = VehicleMonitor.pedal(accelerator);
        if (v >= 0) return v;
        int cp = car.pedal(accelerator, System.currentTimeMillis());
        if (cp >= 0) return cp;
        if (!accelerator) { int f = foot(); if (f >= 0) return f == 1 ? 100 : 0; }
        return -1;
    }

    private Boolean locked() {
        Sig x = sigs.get(SignalMatch.LOCK);
        if (x != null) return x.state(System.currentTimeMillis());
        if (VehicleMonitor.doorLocked() != null) return VehicleMonitor.doorLocked();
        return car.locked != null ? car.locked : AdapterSignals.doorLocked();
    }

    /** 主驾安全带：true 系着，false 没系，null 不知道 */
    Boolean belted() {
        Sig x = sigs.get(SignalMatch.BELT);
        if (x != null) return x.hold > 0 ? x.state(System.currentTimeMillis()) : x.now() == null ? null : x.on(x.now()) ? Boolean.TRUE : x.now().equals(x.off) ? Boolean.FALSE : null;
        if (VehicleMonitor.belted() != null) return VehicleMonitor.belted();
        /* 仪表只在警告灯变的时候打一行：报得出安全带的车，没报就是没亮灯 */
        return car.belted == null && known.contains("belt") ? Boolean.TRUE : car.belted;
    }

    /** 车辆状态一变就记一行，事后才查得出「那一下为什么没响」。车速只记停着、在走 */
    private void record(SceneLogic.Snap s) {
        String now = "挡位 " + (s.gear.length() == 0 ? "?" : s.gear) + (car.gear.length() > 0 ? "(" + car.gear + ")" : "") + (s.kmh < 1 ? "" : " 在走") + "，电源 " + s.ignition + "，屏幕 " + (s.screen ? "亮" : "黑")
                + "，锁 " + tell(s.locked) + "，防盗 " + tell(s.guard) + "，门 " + tell(s.door) + "，转向 " + s.turn + "，双闪 " + tell(s.hazard) + "，充电枪 " + tell(s.charge) + "，安全带 " + tell(s.belted) + "，电量 " + s.battery + (s.open.isEmpty() ? "" : "，开着 " + names(s.open));
        if (now.equals(seen)) return;
        seen = now;
        Log.i(TAG, now);
        flow.put("## " + now);
        JSONArray a = now();
        for (int i = 0; i < a.length(); i++) {
            String n = a.optJSONArray(i).optString(0), v = a.optJSONArray(i).optString(1);
            Object[] old = since.get(n);
            if (old == null || !old[0].equals(v)) since.put(n, new Object[]{v, old == null ? 0L : s.now});
        }
    }
    /** 「现在」那几项：名字 → {读到的, 什么时候变的，0 = 一直是这样} */
    private final Map<String, Object[]> since = new LinkedHashMap<String, Object[]>();

    /** 车外日志的流水 */
    static void copyFlow(OutputStream out) throws IOException { if (flow != null) flow.copy(out); }
    private static String tell(Boolean b) { return b == null ? "?" : b ? "1" : "0"; }
    /** 主驾车门、后备箱 */
    static String names(List<String> parts) {
        StringBuilder b = new StringBuilder();
        for (String k : parts) b.append(b.length() > 0 ? "、" : "").append(Topic.of(k).name);
        return b.toString();
    }
    /** 最近记下的样子 */
    String seen() { return seen; }

    // ---------------------------------------------------------------- 给人看

    /** 现在读到的样子，一项一行：[名字, 说明] */
    JSONArray now() {
        long t = System.currentTimeMillis();
        Boolean l = locked(), b = belted(), hz = hazard(t), d = door(t), c = charge(t);
        int ig = ignition(), turn = turn(t), n = battery();
        String g = gear();
        JSONArray a = new JSONArray();
        a.put(row("车门锁", l == null ? "" : l ? "已锁" : "未锁", known.contains("lock")));
        a.put(row("防盗", car.guard == null ? "" : car.guard ? "已设防" : "未设防", known.contains("guard")));
        a.put(row("电源", ig < 0 ? "" : ig >= 4 ? "通电" : ig == 3 ? "ACC" : "断电", known.contains("power")));
        a.put(row("挡位", g.equals("-") ? "非 P 非 R" : g.length() > 0 ? (g.equals("D") && manual() ? "M 挡" : g + " 挡") : car.gear.length() > 0 ? "" : "", known.contains("gear")));
        float lsp = liveSpeedKmh();
        String lspStr = lsp < 0 ? "" : (Math.abs(lsp - Math.round(lsp)) < 0.05f ? String.valueOf(Math.round(lsp)) : String.format(java.util.Locale.US, "%.1f", lsp)) + " km/h";
        a.put(row("车速", lspStr.length() > 0 ? lspStr : kmh() < 0 ? "" : kmh() + " km/h", known.contains("speed")));
        a.put(row("转向灯", Boolean.TRUE.equals(hz) ? "双闪" : turn < 0 ? "" : turn == 0 ? "未打开" : turn == 2 ? "左转" : "右转", known.contains("turn")));
        a.put(row("安全带", b == null ? "" : b ? "已系" : "未系", known.contains("belt")));
        List<String> open = open(t);
        String doors = "", glass = "";
        boolean door = false, win = false;
        for (String k : Topic.PARTS) {
            if (k.startsWith("door")) door |= open(k, t) != null || fusion.supported(k);
            if (k.startsWith("win")) win |= open(k, t) != null || fusion.supported(k);
            if (!open.contains(k)) continue;
            String n1 = Topic.of(k).name;
            if (k.startsWith("door")) doors += (doors.length() > 0 ? "、" : "") + n1.substring(0, 2);
            if (k.startsWith("win")) glass += (glass.length() > 0 ? "、" : "") + n1.substring(0, 2);
        }
        a.put(row("车门", door ? doors.length() > 0 ? doors + "打开" : "关闭" : d == null ? "" : d ? "打开" : "关闭", known.contains("door")));
        for (String k : new String[]{"trunk", "hood", "roof"}) if (has(k) || file.has(k) || open(k, t) != null) a.put(row(Topic.of(k).name, open(k, t) == null ? "" : open(k, t) ? "打开" : "关闭", true));
        if (win) a.put(row("车窗", glass.length() > 0 ? glass + "打开" : "关闭", true));
        // 四个车窗分别显示开/关（支持读取时才显示卡片，与门/机盖/天窗并列直观展示）
        for (String[] wp : new String[][]{{"winfl", "车窗 左前"}, {"winfr", "车窗 右前"}, {"winrl", "车窗 左后"}, {"winrr", "车窗 右后"}}) {
            Boolean wo = open(wp[0], t);
            if (wo != null) a.put(row(wp[1], wo ? "打开" : "关闭", true));
        }
        a.put(row("充电枪", c == null ? "" : c ? "已插" : "未插", known.contains("charge")));
        a.put(row("电量", n < 0 ? "" : n + "%", known.contains("battery")));
        int ft = foot();
        if (ft >= 0) a.put(row("刹车踏板", ft == 1 ? "踩下" : "松开", true));
        // 已验证的只读映射与按需 CAN 信号读数（引擎盖、天窗、车窗、胎压胎温、水温、转速、油门、油电续航、灯光、手刹等）
        for (String[] r : fusion.nowExtra(SystemClock.elapsedRealtime(), liveRpm())) {
            a.put(row(r[0], r[1], true));
        }
        return a;
    }
    private static JSONArray row(String name, String now, boolean known) {
        return new JSONArray().put(name).put(now.length() > 0 ? now : known ? NONE : NEVER);
    }

    /**
     * 这个场景要的信号现在怎么样。每一种都可以再识别一次。
     * @return {ok 读得到 / guess 换别的办法判断 / learn 要识别一次 / wait 应该读得到、还没碰上过, 说明}
     */
    String[] signal(String k) {
        if ("ajar".equals(k)) return ajar();
        String topic = Topic.ofScene(k), by = key(topic);
        String learned = by.length() == 0 ? "" : "使用识别到的信号：" + SignalWatch.label(by);
        if (SignalMatch.BELT.equals(topic)) {
            Boolean b = belted();
            String is = b == null ? "" : b ? "，当前已系" : "，当前未系";
            if (by.length() > 0) return new String[]{"ok", learned + (b == null ? "，暂无数据" : is)};
            return b != null ? new String[]{"ok", "能读取主驾安全带" + is}
                    : new String[]{"guess", "读不到安全带，改为每次开车首次挂挡时提醒"};
        }
        if ("low".equals(topic)) {
            int n = battery();
            if (by.length() > 0) return new String[]{"ok", learned + (n < 0 ? "，暂无数据" : "，当前 " + n + "%")};
            return n >= 0 ? new String[]{"ok", "能读取电量，当前 " + n + "%"} : new String[]{"learn", "读不到电量，需要识别信号"};
        }
        if (SignalMatch.LOCK.equals(topic)) {
            Boolean l = locked();
            if (by.length() > 0) return new String[]{"ok", learned};
            if (l != null || known.contains("lock")) return new String[]{"ok", (known.contains("guard") ? "按车门锁和防盗判断" : "能读取车门锁") + (l == null ? "" : l ? "，当前已锁" : "，当前未锁")};
            return new String[]{"guess", "读不到车门锁，按停车断电后中控熄屏判断"};
        }
        if (Topic.gear(topic)) {
            Sig r = sigs.get(SignalMatch.REVERSE);
            String g = gear(), is = g.length() > 0 && !g.equals("-") ? "，当前 " + g + " 挡" : "";
            if (by.length() > 0) return new String[]{"ok", learned + is};
            if (builtGear()) return new String[]{"ok", "能读取挡位" + is};
            /* 倒挡和 P 紧挨着的，后面两个就是 N 和 D；学过任何一个挡位数字，P 就知道了 */
            if (r != null && !CarLog.letter("99", r.on[0], r.off).equals("-") && SignalMatch.isGear(r.key)) return new String[]{"ok", "根据倒挡信号推算" + is};
            if ("park".equals(k)) for (Sig x : sigs.values()) if (Topic.gear(x.topic) && SignalMatch.isGear(x.key)) return new String[]{"ok", "根据其他挡位推算" + is};
            return new String[]{"learn", "reverse".equals(k) ? "无法判断倒挡，需要识别信号" : "无法判断 " + ("neutral".equals(k) ? "N" : "park".equals(k) ? "P" : "D") + " 挡，需要识别信号"};
        }
        String name = "charge".equals(topic) ? "充电枪" : "door".equals(topic) ? "车门" : "power".equals(topic) ? "电源状态" : "hazard".equals(topic) ? "双闪" : "转向灯";
        if (by.length() > 0) return new String[]{"ok", learned};
        if ("hazard".equals(topic) && has("left") && has("right")) return new String[]{"ok", "按左右转向灯同时闪判断"};
        if (sourced(topic)) return new String[]{"ok", "能读取" + name};
        if (!known.isEmpty() && file.has(topic)) return new String[]{"wait", "支持读取" + name + "，还没有触发过"};       // 这台车的日志用得上，只是这一种还没碰上
        return new String[]{"learn", "读不到" + name + "，需要识别信号"};
    }

    /** 「没关好」要看的几处：哪些读得到，哪些要识别 */
    private String[] ajar() {
        Set<String> yes = new LinkedHashSet<String>(), no = new LinkedHashSet<String>();
        for (String k : Topic.PARTS) {
            String n = k.startsWith("door") ? "车门" : k.startsWith("win") ? "车窗" : Topic.of(k).name;
            (reads(k) ? yes : no).add(n);
        }
        if (sourced("door") || has("door")) yes.add("车门");
        no.removeAll(yes);
        return yes.isEmpty() ? new String[]{"learn", "读不到车门、后备箱和车窗，需要识别信号"}
                : new String[]{"ok", "能检查" + list(yes) + (no.isEmpty() ? "" : "。" + list(no) + "需要识别")};
    }
    private static String list(Set<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() > 0 ? "、" : "").append(s);
        return b.toString();
    }
    /** 这一处读得到：识别过、听到过，或者配置里写了（含 adp/fcan 只读源） */
    private boolean reads(String part) { return has(part) || known.contains(part) || file.has(part) || fusion.supported(part); }

    /** 「没关好」那一页：一处一格，open 开着 / shut 关着 / wait 读得到、还没变过 / 空 = 要识别 */
    JSONArray places() throws JSONException {
        long t = System.currentTimeMillis();
        JSONArray a = new JSONArray();
        for (String k : Topic.PARTS) {
            Boolean o = open(k, t);
            a.put(new JSONObject().put("id", k).put("name", Topic.of(k).name).put("is", o != null ? o ? "open" : "shut" : reads(k) ? "wait" : ""));
        }
        return a;
    }

    /** 能读但还没有收到，和从来没读到过 */
    private static final String NONE = "暂无数据", NEVER = "未读到";
    /** 想要、但不是每款车都读得到的。配置里写了同名的就用配置的，否则问标准车辆属性 */
    private static final String[] WANT = {"发动机转速", "能量模式", "能耗", "充电功率", "油量", "续航", "水温", "车外温度", "总里程", "驻车制动", "后备箱", "车窗 左前", "主驾有人", "安全带 副驾", "大灯", "远光"};

    /** 车上各处现在什么样，一行一项，导出日志时用 */
    synchronized String parts() {
        List<String[]> l = new ArrayList<String[]>();
        Set<String> had = new HashSet<String>();
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US);
        JSONArray a = now();
        for (int i = 0; i < a.length(); i++) {
            String n = a.optJSONArray(i).optString(0), v = a.optJSONArray(i).optString(1);
            Object[] o = since.get(n);
            l.add(new String[]{n, v.equals(NONE) || v.equals(NEVER) ? "" : v, o == null || (Long) o[1] == 0 ? "" : f.format(new Date((Long) o[1]))});
            had.add(n);
        }
        for (Object[] o : car.shown()) {
            l.add(new String[]{(String) o[0], o[1].equals("") ? "" : o[1] + (o[2].equals("") ? "" : " " + o[2]), (Long) o[3] == 0 ? "" : f.format(new Date((Long) o[3]))});
            had.add((String) o[0]);
        }
        // 原有 now() 或 car.shown() 里出现过的名字可能值还是空的（尚未触发日志），若融合层有对应映射值，先补进空行里
        long mnow0 = SystemClock.elapsedRealtime();
        for (int i = 0; i < l.size(); i++) {
            String[] row = l.get(i);
            if (row[1].length() == 0) {
                if ("实时车速".equals(row[0]) || "车速".equals(row[0])) {
                    float sp = liveSpeedKmh();
                    if (sp >= 0) l.set(i, new String[]{row[0], String.format(java.util.Locale.US, "%.1f km/h", sp), ""});
                }
                String[] fs = fusion.show(row[0], mnow0);
                if (fs != null && fs[0] != null) l.set(i, new String[]{row[0], fs[0] + (fs[1].length() > 0 ? " " + fs[1] : ""), ""});
            }
        }
        for (String n : WANT) if (had.add(n)) {
            String v = "";
            // 1. 车型 adp/fcan 里声明的同名 show 读数（最新鲜）
            long mnow = SystemClock.elapsedRealtime();
            String[] fs = fusion.show(n, mnow);
            if (fs != null && fs[0] != null) v = fs[0] + (fs[1].length() > 0 ? " " + fs[1] : "");
            // 2. 非样板 VHAL 标准属性
            if (v.length() == 0) v = VehicleMonitor.known(n);
            // 3. 发动机转速专用回退
            if (v.length() == 0 && "发动机转速".equals(n)) {
                int r = liveRpm();
                if (r >= 0) v = r + " rpm";
            }
            l.add(new String[]{n, v, ""});
        }
        // 额外车型映射展示项（如变速箱油温、机油温度、胎温、驾驶模式等）也附在报告里，标上最新变化时间
        for (String[] row : fusion.extraShown(SystemClock.elapsedRealtime())) {
            if (had.add(row[0])) l.add(new String[]{row[0], row[1], ""});
        }
        int got = 0;
        StringBuilder yes = new StringBuilder(), no = new StringBuilder();
        for (String[] r : l) {
            if (r[1].length() == 0) { no.append(no.length() > 0 ? "、" : "").append(r[0]); continue; }
            got++;
            yes.append(r[0]).append("：").append(r[1]).append(r[2].length() > 0 ? "（" + r[2] + " 变的）" : "").append('\n');
        }
        return "车型配置：" + file.name + "\n读到 " + got + " 项：\n" + yes + "\n读不到：" + (no.length() == 0 ? "没有" : no) + "\n";
    }

    /** 检查结果里用的几行 */
    String about() {
        StringBuilder b = new StringBuilder("车辆属性").append(VehicleMonitor.toy() ? "是系统自带的样板数据，没有用\n" : "是真的\n");
        b.append("车外日志：连续听了 ").append(tail == null ? 0 : tail.steadyMs() / 1000).append(" 秒，报得出的 ").append(known).append('\n');
        b.append("备选信号：FDBus ").append(FdbusClient.brief(app)).append("；平台适配 ").append(AdapterSignals.brief(app)).append("；QNX信号 ").append(QnxCanClient.brief()).append('\n');
        for (Sig x : sigs.values()) b.append("学会的 ").append(x.topic).append("：").append(x.key).append("，").append(Arrays.toString(x.on)).append(" / ").append(x.off)
                .append(x.hold > 0 ? "，停了 " + x.hold + " 毫秒算没了" : "").append("，现在 ").append(x.last()).append('\n');
        JSONArray a = now();
        for (int i = 0; i < a.length(); i++) {
            try { b.append(a.getJSONArray(i).getString(0)).append(' ').append(a.getJSONArray(i).getString(1)).append(i < a.length() - 1 ? "，" : "\n"); }
            catch (JSONException ignore) { }
        }
        return b.toString();
    }
}
