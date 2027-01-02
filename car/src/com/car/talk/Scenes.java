package com.car.talk;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.Environment;
import android.os.SystemClock;

import com.car.talk.link.Book;
import com.car.talk.link.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 场景音：锁车、解锁、倒车等时刻，自动响一段自选的声音，在车里还是车外响可以选。
 * 默认在车外；提醒车里人的几种（安全带、低电量、启动、熄火）默认在车里。
 *
 * 车外的声音提前传过去备好，触发时只发一条播放命令，锁车那一刻不用再传数据。
 * 正在喊话时不响；正在放音效时只有倒车提醒会插进来。
 * 车现在什么样由 CarState 去听，什么时候算触发由 SceneLogic 判断，这里只管响。
 */
final class Scenes implements CarState.Listener, SignalLearn.Voice, SignalLearn.Done {
    private static final String TAG = "Scenes";
    static final String[] KEYS = {"lock", "unlock", "ajar", "reverse", "belt", "low", "left", "right", "drive", "park", "start", "off", "neutral", "hazard", "door", "charge"};
    private static final String[] NAMES = {"锁车", "解锁", "没关好", "倒车", "安全带", "低电量", "左转", "右转", "起步", "停车", "启动", "熄火", "空挡", "双闪", "开门", "充电"};
    private static final String[] WHEN = {
            "在车外锁车时响一次，行车自动落锁不响", "在车外解锁时响一次", "锁车时车门、后备箱或车窗没关好就响，并说出是哪里", "挂入 R 挡时响，退出即停", "挂 D 或 R 挡，主驾未系安全带时响", "电量低于设定值时响，每次行程响一次",
            "打左转向灯时响，关灯即停", "打右转向灯时响，关灯即停",
            "从 P 挡挂 D 挡时响一次", "挂回 P 挡时响一次", "车通电时响一次", "车断电时响一次",
            "挂入 N 挡时响一次", "打开双闪时响，关闭即停", "停车开门时响一次，提醒后方来人", "插上充电枪时响一次"
    };
    /** 条件一直在就可以一直响的；倒车、转向、双闪默认一直响，安全带默认只响一次 */
    private static final List<String> LASTING = Arrays.asList("reverse", "left", "right", "hazard", "belt"), LOOPED = LASTING.subList(0, 4);
    /** 闪灯类：左转、右转、双闪。灯亮着就接着响，自己传的长音效也照样循环，最多响 3 分钟 */
    private static final List<String> BLINK = Arrays.asList("left", "right", "hazard");
    /** 默认在车里响的 */
    private static final List<String> INSIDE = Arrays.asList("belt", "low", "start", "off");
    /** 默认提示音后面跟一句话的：光叮一声听不出是什么事 */
    private static final List<String> SPOKEN = Arrays.asList("belt", "low", "start", "off", "ajar");
    /** 1.9 以前的手机端不认得的场景 */
    private static final List<String> NEW = Arrays.asList("ajar");
    /** 发给旧手机端的：去掉它不认得的 */
    static void old(JSONObject scene) {
        JSONArray a = scene == null ? null : scene.optJSONArray("list");
        for (int i = a == null ? -1 : a.length() - 1; i >= 0; i--) if (NEW.contains(a.optJSONObject(i).optString("key"))) a.remove(i);
    }

    private static volatile Scenes I;
    static Scenes get(Context c) {
        synchronized (Scenes.class) {
            if (I == null) I = new Scenes(c.getApplicationContext());
            return I;
        }
    }

    private final Context app;
    private final SharedPreferences sp;
    private final SceneLogic logic = new SceneLogic();
    /** 认出来过的信号都记在这里 */
    private final Book book;
    private final CarState car;
    private final SignalLearn learn;
    private final Trial trial;
    /** 只在这次运行有效。普通场景和车型预设始终工作，手动采集、试车和改信号需要另行打开。 */
    private volatile boolean debug;
    static final String DEBUG_OFF = "请先在车机「设置 → 通用」打开调试模式";
    boolean debugging() { return debug; }
    synchronized void debug(boolean enable) {
        if (debug == enable) return;
        debug = enable;
        if (!enable) {
            aiNo++;
            ai = aiSay = "";
            learn.cancel();
            if (trial.on()) trial.stop();
        }
    }
    private final Past past;
    private final Map<String, Clip> chimes = new HashMap<String, Clip>();
    private final Often often = new Often();
    private final LockLog locks = new LockLog();
    private volatile boolean started;
    private volatile String lastKey = "", lastNote = "";
    private volatile long lastAt = 0;

    private Scenes(Context c) {
        app = c;
        sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        book = new Book(new File(c.getFilesDir(), "signals.json"), new File(Environment.getExternalStorageDirectory(), "CarTalk/signals.json"));
        book.seed(Cars.now(c).seeds(Cars.built(Cars.now(c).id)));
        car = new CarState(c, sp, logic, book, this);
        learn = new SignalLearn(c, sp, car.memory, this, this);
        trial = new Trial(c, this);
        past = new Past(c);
        if (!sp.getBoolean("scene_v2", false)) {
            /* 锁车、解锁、倒车装上就开；其余需要时再开 */
            sp.edit().putBoolean("scene_v2", true)
                    .putBoolean("scene_on_lock", true).putBoolean("scene_on_unlock", true)
                    .putBoolean("scene_on_reverse", true).apply();
        }
        if (!sp.getBoolean("scene_v3", false)) {
            /* 1.3.0 的「转弯」分成了左转、右转 */
            SharedPreferences.Editor e = sp.edit().putBoolean("scene_v3", true);
            for (String k : new String[]{"left", "right"}) {
                e.putBoolean("scene_on_" + k, sp.getBoolean("scene_on_turn", false)).putBoolean("scene_loop_" + k, sp.getBoolean("scene_loop_turn", true))
                        .putString("scene_snd_" + k, sp.getString("scene_snd_turn", "default"));
            }
            e.apply();
        }
        if (!sp.getBoolean("scene_v4", false)) sp.edit().putBoolean("scene_v4", true).putBoolean("scene_on_belt", true).putBoolean("scene_on_low", true).apply();
        if (!sp.getBoolean("scene_v5", false)) {
            /* 「没关好」装上就开。启动、熄火以前在车外响、不说话，已经开着的照旧 */
            SharedPreferences.Editor e = sp.edit().putBoolean("scene_v5", true).putBoolean("scene_on_ajar", true);
            for (String k : new String[]{"start", "off"}) if (on(k)) e.putBoolean("scene_out_" + k, true).putBoolean("scene_plain_" + k, true);
            e.apply();
        }
        /* v3 会给每个人写入 false。只迁移一次，不打开场景本身，之后仍可选单次。 */
        if (!sp.getBoolean("scene_v6", false)) sp.edit().putBoolean("scene_v6", true).putBoolean("scene_loop_hazard", true).apply();
        logic.low = lowAt();
        logic.watch = on("ajar");
    }

    boolean on(String key) { return sp.getBoolean("scene_on_" + key, false); }

    boolean anyOn() {
        for (String k : KEYS) if (on(k)) return true;
        return AutoPlay.get(app).any();
    }

    synchronized void start() {
        AutoPlay.get(app).locate();
        VehicleMonitor.setFastPollRequested(anyOn());
        if (started) return;
        started = true;
        car.start();
    }

    /** 在车外响的、开着的场景音，提前传过去备好 */
    void prepareAll() {
        for (String k : KEYS) {
            if (!on(k) || inside(k) || "ajar".equals(k)) continue;
            try { ExtPlayer.get().prepare(source(k)); }
            catch (IOException e) { Log.w(TAG, "预备 " + k + " 失败: " + e.getMessage()); return; }
        }
    }

    /** 开着的几处变了：「没关好」要说的话先传过去。刚锁了车、正等着看的，别让车机睡着 */
    @Override public void open(final List<String> parts, boolean waiting) {
        if (waiting) VehicleMonitor.getShared(app).acquireShortWakeLock(SceneLogic.GLASS + 8000);
        if (parts.isEmpty() || !on("ajar") || inside("ajar") || TalkHost.isSandbox()) return;
        new Thread(Log.safe("预备没关好的提醒", new Runnable() {
            @Override public void run() {
                try { ExtPlayer.get().prepare(source("ajar", parts, false)); }
                catch (IOException e) { Log.w(TAG, "预备没关好的提醒失败: " + e.getMessage()); }
            }
        }), "scene-ajar").start();
    }

    // ---------------------------------------------------------------- 触发

    @Override public void power(boolean on) {
        if (!learn.running()) AutoPlay.get(app).power(on);
    }

    /** 同一刻可能有好几个：车里的都响，车外喇叭一次只能响一个。没开的也记一笔，查得到「认出来了，只是关着」 */
    @Override public void fired(List<String> hits) {
        if (on("door") && (hits.contains("off") || hits.contains("door"))) VehicleMonitor.getShared(app).acquireShortWakeLock(12000);
        boolean used = false;
        for (final String key : hits) {
            if (key == null) continue;
            if (key.startsWith(SceneLogic.AUTO)) {
                String k = key.substring(SceneLogic.AUTO.length()), why = logic.why();
                past.add(k, name(k), why);
                Log.did("场景", name(k) + "不算：" + why);
                Log.i(TAG, name(k) + "不算：" + why);
                locks.happened(name(k) + "：" + why);
                continue;
            }
            final boolean on = on(key);
            if ("lock".equals(key) || "unlock".equals(key)) locks.happened(name(key) + "：认出来了" + (on ? "" : "，这个场景关着"));
            if ("ajar".equals(key)) locks.happened("没关好：" + CarState.names(logic.left()));
            if ("start".equals(key) || "off".equals(key)) locks.power("start".equals(key) ? "通电了" : "断电了");
            /* 识别时本来就要反复锁车、开门，别跟着响，会盖住提示 */
            if (learn.running()) { past.add(key, name(key), "正在识别信号，未播放"); continue; }
            boolean late = "unlock".equals(key) && logic.filled;
            if (late) Log.i(TAG, "车机刚开机，头一次开门，替刚才的解锁补响");
            past.add(key, name(key), on ? late ? "车机刚启动，补响" : "准备播放" : "已识别，场景未打开");
            Log.did("场景", name(key) + (on ? late ? "，车机刚开机，补响" : "" : "，这个场景关着"));
            for (String k : "ajar".equals(key) ? logic.left() : Arrays.asList(Topic.ofScene(key))) car.counted(k);
            if (trial.on()) {
                trial.heard(key, name(key), !on || inside(key) ? null : new Runnable() { @Override public void run() { ring(key, "试车中已播放", false); } });
                past.did(key, on ? "试车中已播报并播放" : "试车中已播报，场景未打开");
                continue;
            }
            if (!on || many(key)) continue;
            if (inside(key)) speak(key, null);
            else if (!used) { used = true; shout(key); }
            else past.did(key, "同时有其他声音，未播放");
        }
    }

    /** 响得太勤了，多半是信号认错了、来回跳：先不响，歇一阵再说 */
    private boolean many(String key) {
        often.most = UsbSpeaker.isUsbReady() ? Fuse.SUM_MS : Fuse.CAR.sum();
        String o = often.ring(key, Fuse.now());
        if (o.length() == 0) return false;
        past.did(key, "触发太频繁，已暂停");
        if (o.length() > 1) TalkHost.get(app).warn("「" + name(key) + "」已暂停。" + o + "，可以在「场景」里关闭");
        return true;
    }

    /** 别的软件发广播来触发：场景开着就响一遍 */
    void poke(String key) { if (Arrays.asList(KEYS).contains(key) && on(key) && !many(key)) once(key, "由其他软件触发"); }
    void test(String key) { once(key, "试听完成"); }
    private void once(String key, String why) { if (inside(key)) speak(key, why); else play(key, why); }

    private void shout(final String key) {
        String skip = skip(key);
        if (skip.length() > 0) { note(key, skip, true); return; }
        if ("lock".equals(key) || "ajar".equals(key)) VehicleMonitor.getShared(app).acquireShortWakeLock(8000);
        play(key, null);
    }

    private static final String MUTE = "场景音量为 0，未播放";

    /** 这会儿不能在车外响的原因，能响就是空 */
    private String skip(String key) {
        ExtPlayer.Job cur = ExtPlayer.get().current();
        return BallTalk.isLive() ? "正在喊话，未播放" : level() == 0 ? MUTE : !"reverse".equals(key) && Howl.get(app).outside() ? "正在播放声浪，未播放" : cur != null && cur.kind != ExtPlayer.SCENE && !"reverse".equals(key) ? "正在播放其他声音，未播放" : "";
    }

    /** 自动播放里的一段短声音，和场景音走一条路，音量也是同一个。@return 怎么样了 */
    String extra(String ref, final String name, boolean out) {
        final Clip c = TalkHost.get(app).clipOf(ref);
        String why = c == null ? "声音已经删除，未播放" : out ? skip("") : level() == 0 ? MUTE : "";
        if (why.length() > 0) return why;
        if (!out) {
            final int turn = quiet;
            cabin.execute(Log.safe("自动播放", new Runnable() {
                @Override public void run() {
                    speaking = name;
                    yields = SystemClock.elapsedRealtime() + LONG_MS;
                    try {
                        LocalSpeaker.playOnce(Render.cabin(c, Render.gain(level())), c.rate, new LocalSpeaker.CancelCheck() { @Override public boolean isCancelled() { return turn != quiet; } });
                    } finally { speaking = ""; }
                }
            }));
            return "已在车里播放";
        }
        new Thread(Log.safe("自动播放", new Runnable() {
            @Override public void run() {
                ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.SCENE, "auto", name);
                j.busyWaitMs = 2500;
                try { ExtPlayer.get().play(j, once(c)); }
                catch (IOException e) { Log.w(TAG, name + " 没响: " + e.getMessage()); }
            }
        }), "scene-auto").start();
        return "已在车外播放";
    }
    /** 在车外放一遍，太长的只放开头 */
    private ExtPlayer.Pcm once(final Clip c) {
        return new ExtPlayer.Pcm() {
            @Override public int ms() { return Math.min(c.ms(), Fuse.ONE_MS); }
            @Override public byte[] get(int rate) { return Render.first(c, level(), rate, Fuse.ONE_MS); }
        };
    }

    /** 安全带读不到时不知道什么时候系上，只响一次 */
    private boolean holding(String key) { return LASTING.contains(key) && !("belt".equals(key) && car.belted() == null); }

    /** @param why 空 = 车的状态触发的；试听之类写明原因，不看车的状态，只响一遍 */
    private void play(final String key, final String why) {
        final boolean hold = why == null && holding(key);
        new Thread(new Runnable() { @Override public void run() { ring(key, why, hold); } }, "scene-" + key).start();
    }

    /** 在车外响，响完才返回。hold = 车的状态还在就接着响 */
    private void ring(final String key, String why, boolean hold) {
        ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.SCENE, key, name(key));
        j.busyWaitMs = 2500;          // 原厂的锁车提示可能正在响，等它响完
        if (hold) {
            if (loops(key)) j.rounds = 0;
            j.most = most(key);
            j.hold = new ExtPlayer.Hold() {
                @Override public boolean ok() {
                    return on(key) && !inside(key) && level() > 0 && logic.holds(key, System.currentTimeMillis());
                }
            };
        }
        if (why == null) Log.i(TAG, name(key) + "要响了：" + sourceName(key) + "。那时的车：" + car.seen());
        try {
            try { ExtPlayer.get().play(j, source(key, open(why == null), j.rounds == 0)); }
            finally { if (why == null) often.loud(j.rang, Fuse.now()); }
            if (j.over.length() > 0 && BLINK.contains(key)) logic.mute(key, System.currentTimeMillis());          // 响满了：灯还亮着也不再响
            note(key, j.over.length() > 0 ? j.over : j.rang == 0 ? "已停止，未播放" : why == null ? "已播放" : why, why == null);
            if (j.over.length() > 0) TalkHost.get(app).warn(Fuse.told(j.over) ? j.over : "「" + name(key) + "」" + j.over);
        } catch (IOException e) {
            note(key, e.getMessage(), why == null);
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.slip("场景音 " + key, e);
            note(key, "出错了，没放出来", why == null);
        }
    }

    /** 条件一直在的场景，最多重复到多久 */
    private static int most(String key) { return "reverse".equals(key) ? Fuse.REVERSE_MS : BLINK.contains(key) ? Fuse.BLINK_MS : Fuse.REPEAT_MS; }

    /** 识别信号、试车时的一句提示，念完才返回。车里车外一起念：人可能在车上，也可能下了车。音量跟场景走 */
    @Override public void say(String cue, boolean outside) {
        final Clip c = Phrases.cue(app, cue);
        if (c == null) return;
        final int vol = cueLevel();
        Thread in = new Thread(Log.safe("念提示", new Runnable() {
            @Override public void run() { LocalSpeaker.playOnce(Render.cabin(c, Render.gain(vol)), c.rate, null); }
        }), "cue");
        in.start();
        try {
            if (outside && !TalkHost.isSandbox() && !BallTalk.isLive()) {
                ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.SCENE, "cue:" + cue, "提示");
                j.busyWaitMs = 1500;
                ExtPlayer.get().play(j, spoken(c, vol));
            }
            in.join(5000);
        } catch (IOException e) { Log.w(TAG, "车外念不了提示: " + e.getMessage()); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static ExtPlayer.Pcm spoken(final Clip c, final int vol) {
        return new ExtPlayer.Pcm() {
            @Override public int ms() { return c.ms(); }
            @Override public byte[] get(int rate) { return Render.out(c, vol, rate); }
        };
    }

    // ---------------------------------------------------------------- 在车里响

    /** 车里的提醒最多念几遍。念了这么多遍还没理，多半是信号卡住了 */
    private static final int CABIN_MOST = 10;
    /** 车里正在放一段长的，放了这么久以后就让给后来的 */
    private static final int LONG_MS = 8000;
    private volatile long yields;
    private final ExecutorService cabin = Executors.newSingleThreadExecutor();
    private volatile int quiet = 0;
    private volatile String speaking = "";

    boolean inside(String key) { return !sp.getBoolean("scene_out_" + key, !INSIDE.contains(key)); }
    /** 车里正在响的是哪个场景，没有就是空 */
    String speaking() { return speaking; }
    /** 车里的提醒马上停 */
    private void hush() { quiet++; }
    /** 人按了停止：车里的马上停；转向、双闪的灯还亮着也不再响。@param outside 车外正在响的那个场景，没有是空 */
    void halt(String outside) {
        long now = System.currentTimeMillis();
        logic.mute(outside, now);
        logic.mute(speaking, now);
        hush();
    }

    private void speak(final String key, final String why) {
        if (speaking.length() > 0 && SystemClock.elapsedRealtime() > yields) hush();       // 自己选了一段长的还在放，让给新的
        final int turn = quiet;
        final List<String> parts = open(why == null);
        final boolean hold = why == null && holding(key), again = hold && loops(key);
        final LocalSpeaker.CancelCheck over = new LocalSpeaker.CancelCheck() {
            @Override public boolean isCancelled() {
                return turn != quiet || hold && (!on(key) || !inside(key) || level() == 0 || again && !loops(key)
                        || !logic.holds(key, System.currentTimeMillis()));
            }
        };
        if (level() == 0) { note(key, MUTE, why == null); return; }
        final long[] began = {0};
        cabin.execute(Log.safe("车里的提醒", new Runnable() {
            @Override public void run() {
                /* 有人正对着车里的麦克风说话，等他说完，不然提醒会被一起播到车外 */
                for (int i = 0; i < 150 && TalkHost.get(app).micBusy() && !over.isCancelled(); i++) SystemClock.sleep(200);
                if (over.isCancelled()) return;
                Clip c = clip(key, parts);
                byte[] pcm = Render.cabin(c, Render.gain(level()));
                if (hold) pcm = Render.cut(pcm, c.rate, Fuse.ONE_MS);
                long from = SystemClock.elapsedRealtime();
                yields = hold ? Long.MAX_VALUE : from + LONG_MS;
                speaking = key;
                /* 安全带隔三秒再说一遍；倒车、转向的提示音接着响，和车外一样到时候就停 */
                boolean slow = !LOOPED.contains(key);
                long most = most(key), one = c.rate <= 0 ? 0 : pcm.length * 500L / c.rate;
                if (began[0] == 0) began[0] = from;
                String done = why == null ? "已在车里播放" : why;
                try {
                    int n = 0;
                    do {
                        LocalSpeaker.playOnce(pcm, c.rate, over);
                        for (int i = 0; again && i < (slow ? 30 : GAP_MS / 100) && !over.isCancelled(); i++) SystemClock.sleep(100);
                        if (again && BLINK.contains(key) && !over.isCancelled()) {
                            /* 闪灯类每次只排一遍，后来的安全带、开门等提示也有机会响；长音效也照样循环。 */
                            if (SystemClock.elapsedRealtime() - began[0] + one <= most) {
                                cabin.execute(Log.safe("车里的提醒", this));
                                return;
                            }
                            logic.mute(key, System.currentTimeMillis());
                            done = "已重复 " + Fuse.span(most) + "，自动停止";
                            break;
                        }
                    } while (again && !over.isCancelled() && (slow ? ++n < CABIN_MOST : SystemClock.elapsedRealtime() - from < most));
                } finally { speaking = ""; }
                note(key, done, why == null);
            }
        }));
    }

    /** @param real 车的状态触发的，不是试听 */
    private void note(String key, String text, boolean real) {
        if (real && "ajar".equals(key)) text = CarState.names(logic.left()) + "，" + text;
        if (real) past.did(key, text);
        lastKey = key;
        lastNote = text;
        lastAt = System.currentTimeMillis();
        Log.w(TAG, name(key) + "：" + text);
        Log.did("场景", name(key) + (real ? "：" : "试听：") + text);
    }

    // ---------------------------------------------------------------- 声音

    int level() { return sp.getInt("scene_level", WavUtil.SFX_VOLUME_DEFAULT); }
    /** 识别的每一步都要听提示，场景静音时按最小的念 */
    private int cueLevel() { return Math.max(1, level()); }
    private int lowAt() { return sp.getInt("scene_low_at", 20); }
    private boolean loops(String key) { return sp.getBoolean("scene_loop_" + key, LOOPED.contains(key)); }

    static String name(String key) {
        for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(key)) return NAMES[i];
        return key;
    }

    private static final int GAP_MS = 350;

    private Clip clip(String key) { return clip(key, open(false)); }
    /** @param open 「没关好」用的：要说哪几处 */
    private Clip clip(String key, List<String> open) {
        Clip p = TalkHost.get(app).clipOf(sp.getString("scene_snd_" + key, "default"));
        return p != null && p.ms() > 0 ? p : standard(key, open);
    }

    /** 「没关好」说的是哪几处。@param real 刚提醒的那几处；不是就用现在开着的，都关着就拿车门举例 */
    private List<String> open(boolean real) {
        List<String> l = real ? logic.left() : car.open();
        return l.isEmpty() ? Arrays.asList("door") : l;
    }

    Clip standard(String key) { return standard(key, open(false)); }
    /** 默认提示音，有的后面跟一句话 */
    private Clip standard(String key, List<String> open) {
        Clip a = BuiltinSounds.scene(key);
        if (!SPOKEN.contains(key) || sp.getBoolean("scene_plain_" + key, false)) return a;
        java.util.Calendar now = java.util.Calendar.getInstance();
        List<String> say = "ajar".equals(key) ? Topic.lines(open) : Arrays.asList("start".equals(key) ? hello(now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.DAY_OF_YEAR)) : key);
        synchronized (chimes) {
            Clip c = chimes.get(say + Phrases.who);
            if (c != null) return c;
            byte[] all = a.pcm;
            for (String id : say) {
                Clip b = Phrases.clip(app, id);
                if (b == null) continue;
                byte[] x = Rates.convert(b.pcm, b.rate, a.rate);
                int gap = all == a.pcm ? 0 : a.rate / 5 * 2, from = all.length + gap;
                all = Arrays.copyOf(all, from + x.length);
                System.arraycopy(x, 0, all, from, x.length);
            }
            if (all == a.pcm) return a;
            chimes.put(say + Phrases.who, c = new Clip(all, a.rate, true));
            return c;
        }
    }

    /** 启动时说哪一句：看是几点，每天换一句。行车语的编号，h_ 开头 */
    static String hello(int hour, int day) {
        String[] l = hour < 5 || hour >= 22 ? new String[]{"h_night"}
                : hour < 11 ? new String[]{"h_am1", "h_am2", "h_go", "h_easy", "h_day"}
                : hour < 13 ? new String[]{"h_noon", "h_go", "h_easy"}
                : hour < 18 ? new String[]{"h_pm1", "h_pm2", "h_go", "h_easy"}
                : new String[]{"h_eve1", "h_eve2", "h_easy"};
        return l[day % l.length];
    }

    private ExtPlayer.Pcm source(String key) { return source(key, open(false), LASTING.contains(key) && loops(key)); }
    /** 这个场景要在车外放的声音。一直响的把几遍接成一段，少启动几次播放 */
    private ExtPlayer.Pcm source(String key, List<String> open, boolean repeat) {
        final Clip c = clip(key, open);
        final int n = repeat && c.ms() < 4000
                ? Math.max(1, 4000 / (c.ms() + GAP_MS)) : 0;
        return new ExtPlayer.Pcm() {
            @Override public int ms() { return n == 0 ? Math.min(c.ms(), Fuse.ONE_MS) : n * (c.ms() + GAP_MS); }
            @Override public byte[] get(int rate) {
                byte[] one = Render.first(c, level(), rate, Fuse.ONE_MS);
                if (n == 0) return one;
                int step = one.length + rate * GAP_MS / 1000 * 2;
                byte[] all = new byte[n * step];
                for (int i = 0; i < n; i++) System.arraycopy(one, 0, all, i * step, one.length);
                return all;
            }
        };
    }

    private String sourceName(String key) {
        String n = TalkHost.get(app).nameOf(sp.getString("scene_snd_" + key, "default"));
        return n.length() > 0 ? n : "默认提示音";
    }

    Clip chime(String file) {
        synchronized (chimes) {
            Clip p = chimes.get(file);
            if (p == null) {
                try {
                    p = new Clip(Chimes.pcm(app, file), Chimes.RATE, false);
                    chimes.put(file, p);
                } catch (Exception e) {
                    Log.w(TAG, "提示音读不出来 " + file + ": " + e);
                }
            }
            return p;
        }
    }

    // ---------------------------------------------------------------- 页面

    JSONObject set(JSONObject b) {
        JSONObject deck = b.optJSONObject("deck");
        if (deck != null) {                                    // 只是把能挑的声音重新排了排
            String s = deck.toString();
            if (s.length() < 20000) sp.edit().putString("scene_deck", s).apply();
            return json();
        }
        SharedPreferences.Editor e = sp.edit();
        if (b.has("level")) {
            int v = Math.max(0, Math.min(10, b.optInt("level", WavUtil.SFX_VOLUME_DEFAULT)));
            TalkHost.get(app).hot(level(), v);
            e.putInt("scene_level", v);
        }
        String k = b.optString("key", "");
        if (b.has("on")) e.putBoolean("scene_on_" + k, b.optBoolean("on"));
        if (b.has("loop")) e.putBoolean("scene_loop_" + k, b.optBoolean("loop"));
        if (b.has("sound")) e.putString("scene_snd_" + k, b.optString("sound", "default")).remove("scene_plain_" + k);
        if (b.has("out")) e.putBoolean("scene_out_" + k, b.optBoolean("out"));
        if (b.has("at")) e.putInt("scene_low_at", Math.max(5, Math.min(50, b.optInt("at", 20))));
        e.apply();
        if (b.has("on")) often.clear(k);
        logic.low = lowAt();
        logic.watch = on("ajar");
        boolean stop = b.has("out") || b.has("sound") || b.has("on") && !b.optBoolean("on") || b.has("loop") && !b.optBoolean("loop");
        if (k.equals(speaking) && stop) hush();
        if (stop) {
            ExtPlayer.Job j = ExtPlayer.get().current();
            if (j != null && j.kind == ExtPlayer.SCENE && j.id.equals(k)) j.stop = true;
        }
        start();
        final String picked = (b.has("sound") || b.has("out")) && !inside(k) ? k : "";
        new Thread(Log.safe("预备场景音", new Runnable() {
            @Override public void run() {
                /* 真响的时候人多半不在屏幕前，所以挑的时候就提醒 */
                int ms = picked.length() == 0 ? 0 : clip(picked).ms();
                if (ms > TooLong.LIMIT_MS) TalkHost.get(app).warn("这段声音有 " + ms / 1000 + " 秒。播放太久可能损伤车外喇叭，建议换短一点的");
                if (!TalkHost.isSandbox()) prepareAll();
            }
        }), "scene-prep").start();
        return json();
    }

    /** 音效被删掉了：用着它的场景换回默认提示音 */
    void forget(String soundId) {
        for (String k : KEYS) {
            if (!sp.getString("scene_snd_" + k, "").equals("lib:" + soundId)) continue;
            try { set(new JSONObject().put("key", k).put("sound", "default")); } catch (org.json.JSONException ignore) { }
        }
    }

    /** 恢复默认设置之后：锁车、解锁、没关好、倒车、安全带、低电量开着，其余关着 */
    void defaults() {
        debug(false);
        SharedPreferences.Editor e = sp.edit();
        for (String k : new String[]{"lock", "unlock", "ajar", "reverse", "belt", "low"}) e.putBoolean("scene_on_" + k, true);
        e.apply();
        logic.low = lowAt();
        logic.watch = true;
        start();
        VehicleMonitor.setFastPollRequested(true);
    }

    /** 最近认出的动作，检查结果里用 */
    String recent() {
        StringBuilder b = new StringBuilder();
        JSONArray a = past.json();
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            b.append("  ").append(f.format(new java.util.Date(o.optLong("at")))).append(' ').append(o.optString("name")).append("：").append(o.optString("did")).append('\n');
        }
        return b.toString();
    }

    /** 最近一次场景音，诊断用 */
    String lastNote() { return lastKey.length() == 0 ? "还没响过" : lastKey + " " + lastNote + " " + new java.util.Date(lastAt); }

    /**
     * 识别信号。op: start 开始（电量要带上仪表上的数 n）/ finish 做完了 / cancel 不找了 / use 换成单子里的第几个 / clear 正用着的不对，不用了
     */
    synchronized JSONObject learn(JSONObject b) throws JSONException {
        if (!debug) return json();
        String op = b.optString("op", ""), topic = SignalLearn.topicOf(b.optString("topic"));
        aiNo++; ai = aiSay = "";          // 重新来过，上一次 AI 说的就不算了
        often.clear();                                            // 换了信号，响得太勤的重新数
        if ("start".equals(op)) {
            int n = b.optInt("n");
            if (Topic.of(topic).number() && (n < 1 || n > 100)) return json();
            start();
            learn.start(topic, n);
        }
        else if ("finish".equals(op)) learn.finish();
        else if ("cancel".equals(op)) learn.cancel();
        else if ("use".equals(op)) {
            SignalMatch.Hit was = learn.used(), h = learn.pick(b.optInt("index", 0));
            if (h == null) return json();
            if (was != null && was != h) book.mark(learn.topic(), was.key, "bad");       // 用过了又换，说明原来那个不对
            car.learned(learn.topic(), h, h.why.length() > 0 ? "ai" : "pick");
        } else if ("clear".equals(op)) car.forget(topic, true);
        return json();
    }
    @Override public synchronized void found(String topic, SignalMatch.Hit h, String from) { if (debug) car.learned(topic, h, from); }

    /** 请 AI 挑的进展：空 / ask 正在问 / done、bad 问完了，要给人看的话在 aiSay 里 */
    private String ai = "", aiSay = "";
    private int aiNo;

    /** 开始问。@return 这一次的编号，问完了带上 */
    synchronized int asking() { if (!debug) return -1; ai = "ask"; aiSay = ""; return ++aiNo; }

    /** 问完了。中途又重新识别了的，旧的回答不要 */
    synchronized void asked(int no, String text, String bad) {
        if (!debug || no != aiNo) return;
        String say = bad.length() > 0 ? bad : answer(text);
        ai = bad.length() > 0 ? "bad" : "done"; aiSay = say;
    }

    /** 刚识别完的那一次，拿去问 AI 的话。没什么可问就是 null */
    JSONArray question() throws JSONException {
        if (!debug) return null;
        SignalAsk a = learn.ask();
        if (a == null || a.empty()) return null;
        List<JSONObject> known = new ArrayList<JSONObject>();
        /* 这一次刚用上、还没触发过的，是不是它还不知道，不能说成确认过 */
        for (JSONObject o : book.about(a.topic.id)) if (o.optLong("at") < learn.since() || o.optInt("n") > 0 || "bad".equals(o.optString("state"))) known.add(o);
        return a.messages(known);
    }

    /** AI 回答了：核得上的就用上。@return 给人看的一句话 */
    private String answer(String text) {
        SignalAsk a = learn.ask();
        if (a == null) return "识别记录已失效，请重新识别";
        List<SignalMatch.Hit> l = a.read(text);
        SignalMatch.Hit h = learn.take(a.topic.id, l);
        Log.i(TAG, "AI 挑了 " + l.size() + " 个" + (h == null ? "" : "，用 " + h.key));
        if (h == null) return a.say.length() > 0 ? a.say : "没有找到匹配的信号，请重新识别，听到提示后马上操作";
        car.learned(a.topic.id, h, "ai");
        return a.say.length() > 0 ? a.say : "已选择并启用";
    }

    /**
     * 记忆库。op: 空 = 看 / mark 把一条改成 state / use 现在就用这一条 / merge 和手机上那份合到一起
     */
    synchronized JSONObject book(JSONObject b) throws JSONException {
        String op = b.optString("op"), topic = b.optString("topic"), key = b.optString("key"), state = b.optString("state");
        if (!debug && ("mark".equals(op) || "use".equals(op))) throw new IllegalStateException(DEBUG_OFF);
        if ("mark".equals(op) && Arrays.asList("", "bad", "gone").contains(state)) {
            if (state.length() > 0 && Topic.of(topic) != null && car.key(topic).equals(key)) car.forget(topic, false);
            book.mark(topic, key, state);
            car.recheck();
        } else if ("use".equals(op) && Topic.of(topic) != null) {
            JSONObject o = book.get(topic, key);
            if (o != null) { book.mark(topic, key, ""); car.adopt(o); }
        } else if ("merge".equals(op) && book.merge(b.optJSONArray("list"))) car.recheck();
        JSONObject use = new JSONObject();
        for (Topic t : Topic.ALL) if (car.has(t.id)) use.put(t.id, car.key(t.id));
        /* 别的车型配置带来的，对这台车没有用：和手机合并时要给全，给人看的时候不列 */
        JSONArray all = book.json(), list = "merge".equals(op) ? all : new JSONArray();
        if (list != all) for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            if (!car.foreign(o) || o.optString("key").equals(use.optString(o.optString("topic")))) list.put(o);
        }
        return new JSONObject().put("rev", book.rev()).put("list", list).put("use", use).put("car", android.os.Build.MODEL);
    }
    Book book() { return book; }

    /** 试车：on 开始 / 结束，mark 在黑匣子里记一笔，clear 清掉「最近认出的」 */
    synchronized JSONObject trial(JSONObject b) {
        if (!debug && (b.optBoolean("on") || b.has("mark"))) throw new IllegalStateException(DEBUG_OFF);
        if (b.has("on")) {
            if (b.optBoolean("on")) { start(); trial.start(); } else trial.stop();
        }
        String m = b.optString("mark", "");
        if (m.length() > 0) trial.mark("用户说：" + m.substring(0, Math.min(40, m.length())));
        if (b.optBoolean("clear")) past.clear();
        return json();
    }
    /** 挡位、车速，设置页和检查结果用 */
    CarState car() { return car; }

    JSONObject json() {
        JSONObject o = new JSONObject();
        try {
            o.put("level", level()).put("debug", debug);
            o.put("last_key", lastKey);
            o.put("last_note", lastNote);
            o.put("last_at", lastAt);
            synchronized (this) { o.put("learn", learn.json().put("ai", ai).put("say", aiSay)); }
            JSONObject got = new JSONObject();
            for (Topic t : Topic.ALL) got.put(t.id, car.has(t.id));
            o.put("learned", got);
            o.put("trial", trial.json()).put("past", past.json()).put("now", car.now());
            o.put("deck", new JSONObject(sp.getString("scene_deck", "{}")));
            JSONArray a = new JSONArray();
            for (int i = 0; i < KEYS.length; i++) {
                String k = KEYS[i];
                String[] sig = signal(k);
                String topic = Topic.ofScene(k);
                boolean none = !debug || "ajar".equals(k) || Topic.gear(topic) && car.levered() && !car.has(topic);
                if (!debug) sig[1] = sig[1].replace("，需要识别信号", "，请检查车型配置").replace("需要识别", "暂未适配");
                a.put(new JSONObject().put("key", k).put("name", NAMES[i]).put("when", WHEN[i])
                        .put("on", on(k)).put("sound", sp.getString("scene_snd_" + k, "default"))
                        .put("sound_name", sourceName(k))
                        .put("loop", LASTING.contains(k) ? loops(k) : JSONObject.NULL)
                        .put("out", !inside(k)).put("parts", "ajar".equals(k) ? car.places() : JSONObject.NULL).put("at", "low".equals(k) ? lowAt() : JSONObject.NULL)
                        .put("sig", sig[0]).put("sig_text", sig[1]).put("teach", none ? "" : teach(k)).put("learn", none ? "" : topic));
            }
            o.put("list", a);
        } catch (Exception e) {
            Log.w(TAG, "状态出错: " + e);
        }
        return o;
    }

    /** 读电量要用户点一下允许，而且还没允许。系统里没有这项权限、或者不给第三方软件的，问了也没用 */
    boolean wantsEnergy() {
        if (!on("low") || VehicleMonitor.toy() || VehicleMonitor.battery() >= 0 || app.checkSelfPermission(VehicleMonitor.ENERGY) == PackageManager.PERMISSION_GRANTED) return false;
        try {
            return (app.getPackageManager().getPermissionInfo(VehicleMonitor.ENERGY, 0).protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS;
        } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** {ok 读得到 / guess 换别的办法判断 / learn 要识别一次 / wait 应该读得到、还没碰上过 / ask 要去允许, 说明} */
    private String[] signal(String k) { return "low".equals(k) && wantsEnergy() ? new String[]{"ask", "没有读取电量的权限"} : car.signal(k); }

    /** 1.7 的手机只认得这三种信号，别的不能告诉它；新的手机看 learn */
    private static String teach(String k) {
        return "lock".equals(k) || "unlock".equals(k) ? SignalMatch.LOCK : "belt".equals(k) ? SignalMatch.BELT
                : "reverse".equals(k) || "drive".equals(k) || "park".equals(k) || "neutral".equals(k) ? SignalMatch.REVERSE : "";
    }
}
