package com.car.talk;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;

import com.car.talk.link.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * 声浪：一台假想的发动机，踩多少油门响多少。声音由 {@link Roar} 现算，仪表看的也是它的转速。
 *   车里：直接给车内音响（{@link LocalSpeaker#open}），可按车机需要启用兼容模式，默认可以和歌一起放；
 *   车外：原车的喇叭走低延迟那条路（{@link Far}），晚半秒左右；接了 USB 声卡的直接给声卡（{@link Card}）；
 *   两边：算一份，放车内的那条线程顺手送一份到车外。车内的存着晚点放（{@link Later}），和车外同时响。
 * 车外要停着车、确认过才放，响到上限、车一开走就停；两边一起放的，那时车内接着放。
 * 屏幕上的油门要停着车才能用，开着车只能跟着真的车速走。
 */
final class Howl {
    private static final String TAG = "Howl", KEY = "rev";
    private static final int RATE = Roar.RATE, PART = RATE / 200;
    /** 页面这么久没来问，就当松开了油门 */
    private static final int GONE_MS = 400;
    /** 没有任何有效行车数据时，不要在后台一直响。 */
    private static final int NO_DATA_MS = 45000;
    static final String DRIVING = "行驶中只能用「跟随行车」";

    private static volatile Howl I;
    static Howl get(Context c) {
        synchronized (Howl.class) {
            if (I == null) I = new Howl(c.getApplicationContext());
            return I;
        }
    }

    private final Context app;
    private final SharedPreferences sp;
    private final AudioManager am;
    private final PowerManager pm;
    private volatile Roar roar;
    private volatile Thread player;
    /** 车外也响；车外响着的时候车内也响 */
    private volatile boolean out, both, stopping;
    static boolean playing() { Howl h = I; return h != null && h.on(); }
    private volatile long touched, still;
    /** 车外正用着的那一路；最近一次用的，可能还没断干净 */
    private volatile Way road, last;
    /** 有人在说话、在打电话，先不出声 */
    private volatile boolean hush;
    private int room;
    private volatile boolean reopen;
    void reopen() { reopen = true; }

    // ---- 设置
    private volatile String car = Engines.FIRST, look = "";
    private volatile int mode = Revs.AUTO, eager = 1, pipe = 1, pops = 1, turbo = 1, echo = 0, vol = 7, volOut = 5, gap = 2;
    /** 跟随行车时，真发动机转着就照它的转速 */
    private volatile boolean copy;

    private Howl(Context c) {
        app = c;
        sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        load();
    }

    void load() {
        JSONObject o;
        try { o = new JSONObject(sp.getString(KEY, "{}")); } catch (JSONException e) { o = new JSONObject(); }
        car = Engines.of(o.optString("car")).id;
        look = o.optString("look");
        mode = in(o.optInt("mode", Revs.AUTO), 3);
        if (mode == Revs.FOLLOW && !on()) mode = Revs.AUTO;   // 不跨进程自动点火
        if (mode == Revs.NEUTRAL && !o.has("v")) mode = Revs.AUTO;          // 1.10.2 默认是空挡，车速一直是 0；改成自动，再选空挡就留着
        eager = in(o.optInt("eager", 1), 2);
        pipe = in(o.optInt("pipe", 1), 2);
        pops = in(o.optInt("pops", 1), 2);
        turbo = in(o.optInt("turbo", 1), 2);
        echo = in(o.optInt("echo"), 2);
        vol = in(o.optInt("vol", 7), 10);
        volOut = in(o.optInt("volOut", 5), 10);
        gap = in(o.optInt("gap", 2), 4);
        copy = o.optBoolean("copy");
    }
    private static int in(int v, int most) { return Math.max(0, Math.min(most, v)); }

    private JSONObject set() throws JSONException {
        return new JSONObject().put("car", car).put("look", look).put("mode", mode).put("eager", eager).put("pipe", pipe).put("pops", pops).put("turbo", turbo).put("echo", echo).put("vol", vol).put("volOut", volOut).put("gap", gap).put("copy", copy);
    }

    /** 记下来。v 是给 load 看的：1.10.2 没有这一项；用 commit 避免刚切仪表立刻断电丢失 */
    private void keep() throws JSONException { sp.edit().putString(KEY, set().put("v", 1).toString()).commit(); }

    // ---------------------------------------------------------------- 给界面用

    boolean on() { return player != null && !stopping; }
    /** 正在车外响 */
    boolean outside() { return player != null && out; }
    /** 车外已经接通，正往外放 */
    boolean loud() { Way w = road; return outside() && w != null && w.ready; }
    boolean follow() { return mode == Revs.FOLLOW; }
    String title() { return Engines.of(car).name; }

    /** op: start 点火 / stop 熄火 / gear 升降挡 / set 改设置 / 空 = 只看 */
    JSONObject call(JSONObject b) throws JSONException {
        String op = b.optString("op"), why = "";
        if (op.equals("start")) why = start();
        else if (op.equals("stop")) { if (follow()) emergency(); else stop(); }
        else if (op.equals("follow")) {
            if (b.optBoolean("on")) {
                why = set(new JSONObject().put("mode", Revs.FOLLOW));
                if (why.isEmpty()) why = start();
                if (!why.isEmpty() && !on()) mode = Revs.AUTO;
            } else if (follow()) emergency();
        }
        else if (op.equals("gear")) shift(b.optInt("d") > 0 ? 1 : -1);
        else if (op.equals("set")) why = set(b);
        else if (op.equals("bus")) {          // 车内总线：on 是拨开关，没有就是「再试」
            Drive d = Drive.now();
            if (d != null && b.has("on")) d.allow(b.optBoolean("on")); else if (d != null) d.again();
        }
        JSONObject o = why.length() > 0 ? TalkHost.errObj(why) : TalkHost.ok();
        o.put("rev", json());
        if (b.optBoolean("list")) o.put("cars", cars());
        return o;
    }

    JSONObject json() throws JSONException {
        Way w = road;
        CarState c = Scenes.get(app).car();
        return set().put("on", on()).put("out", out).put("both", both).put("name", title()).put("lag", w == null ? 0 : w.late() > 0 ? w.late() : 1200).put("ready", w == null || w.ready).put("testing", w != null && !w.ready && MusicEngine.get(app).trying())
                .put("speed", c.pace() >= 0).put("locked", TalkHost.get(app).driving()).put("reads", reads(c));
    }
    /** 跟随行车时正读到哪几样，页面上写出来 */
    private JSONObject reads(CarState c) throws JSONException {
        Drive d = Drive.now();
        Roar r = roar;
        JSONObject o = d == null ? new JSONObject() : d.json();
        boolean on = d != null && r != null;
        return o.put("brake", on ? r.revs.foot >= 0 || r.revs.brakePct >= 0 : c.foot() >= 0 || c.pedal(false) >= 0).put("gear", on ? r.revs.lever > 0 || r.revs.real > 0 : c.cog() > 0 || c.prnd() > 0)
                .put("gas", on ? r.revs.throttle >= 0 : c.pedal(true) >= 0).put("access", VehicleMonitor.pedalAccess(app)).put("fresh", on ? r.revs.road >= 0 && (o.optBoolean("bus") || c.roadLive()) : c.roadLive());
    }
    /** 升挡、降挡。空挡、自动时按了就是要自己换，改成手动 */
    private void shift(int d) throws JSONException {
        Roar r = roar;
        if (r == null || player == null || mode == Revs.FOLLOW) return;
        if (mode != Revs.MANUAL) {
            mode = Revs.MANUAL;
            keep();
            apply();
        }
        r.revs.paddle(d);
    }
    private static JSONArray cars() throws JSONException {
        JSONArray a = new JSONArray();
        for (Motor m : Engines.ALL) a.put(new JSONObject().put("id", m.id).put("name", m.name).put("group", m.group).put("brief", m.brief)
                .put("idle", m.idle).put("red", m.red).put("cut", m.cut).put("gears", m.top.length).put("fast", Math.round(m.top[m.top.length - 1])).put("turbo", m.turbo > 0 ? 1 : 0).put("blower", m.blower > 0 ? 1 : 0).put("hum", m.hum != null ? 1 : 0));
        return a;
    }

    /**
     * 页面每画一帧来问一次，顺便说油门、刹车踩了多少（0~1000）。
     * 返回「状态|转速|车速×10|挡位|进气|涡轮|标记|放炮几次|油门|刹车|挡杆|真发动机的转速」。标记：1 断油 2 换挡 4 弹射 16 不出声。
     * 油门、刹车是百分之几，刹车 -1 = 车上读不到；后两项只有跟着车速时才有。挡杆：0 不知道，1 P，2 R，3 N，4 D；真发动机：0 停着，-1 不知道
     */
    String touch(int gas, int brake) {
        long t = SystemClock.elapsedRealtime();
        if (player != null && t - touched < 1000) { frames++; drew += t - touched; }
        touched = t;
        Roar r = roar;
        if (r == null || !on()) return "0|0|0|0|0|0|0|0|0|0|0|-1";
        Revs v = r.revs;
        boolean own = mode != Revs.FOLLOW;
        if (own) { v.gas = gas / 1000.0; v.brake = brake / 1000.0; }
        int f = (v.cutting ? 1 : 0) | (v.shifting ? 2 : 0) | (v.launching ? 4 : 0) | (hush ? 16 : 0);
        // 32 实测油门，64 实测刹车百分比，128 有实际挡位，256 挡杆在 M，512 转速正照着真发动机。
        if (!own) f |= (v.throttle >= 0 ? 32 : 0) | (v.brakePct >= 0 ? 64 : 0)
                | (v.real > 0 && v.lever != 1 && v.lever != 2 && v.lever != 3 && r.m.top.length > 1 ? 128 : 0) | (v.manual ? 256 : 0) | (v.copied() > 0.5 ? 512 : 0);
        long gasPct = own ? Math.round(v.gas * 100) : v.throttle >= 0 ? v.throttle : Math.round(v.est * 100);
        long brakePct = own ? Math.round(v.brake * 100) : v.brakePct >= 0 ? v.brakePct : v.foot > 0 ? 100 : v.foot;
        return v.state + "|" + Math.round(v.rpm) + "|" + Math.round(v.kmh * 10) + "|" + v.gear + "|" + Math.round(v.load * 100) + "|" + Math.round(v.boost * 100) + "|" + f + "|" + v.shots
                + "|" + gasPct + "|" + brakePct + "|" + (own ? "0|-1" : v.lever + "|" + Math.round(v.engine));
    }

    /** 仪表画了几帧、画了多久。车上画得顺不顺，看记录就知道 */
    private volatile int frames;
    private volatile long drew;
    private void drawn() {
        if (drew > 3000) Log.w(TAG, "仪表 " + (look.isEmpty() ? "默认" : look) + " 每秒画 " + frames * 1000L / drew + " 帧");
        frames = 0;
        drew = 0;
    }

    private synchronized String set(JSONObject b) throws JSONException {
        boolean wide = b.optBoolean("out", out), two = wide && b.optBoolean("both", both);
        int m = in(b.optInt("mode", mode), 3);
        if (b.has("mode") && m == Revs.FOLLOW && Scenes.get(app).car().pace() < 0) return "这款车读不到实时车速";
        if (wide || b.has("mode")) Scenes.get(app).start();     // 场景全关着的话，还没在听车的信号，不知道是不是在开
        if (m == Revs.FOLLOW && wide && !two) {
            if (b.optBoolean("out")) return "「跟随行车」时车内也要响，请选「两边」";
            wide = false;              // 只在车外响着的时候改成跟随行车：换回车内
        }
        if (wide && out && !parked(m)) wide = two = false;
        if (wide && !out) {
            if (!b.optBoolean("sure")) return "车外播放可能损伤喇叭，需要确认后打开";
            if (TalkHost.isSandbox()) return TalkHost.muted();
            if (!parked(m)) return m == Revs.FOLLOW ? "挂 P 挡后才能在车外播放" : "停车后才能在车外播放";
            String no = UsbSpeaker.fuse().refuseOpen(Fuse.now());
            if (no.length() > 0) return no;
        }
        if (b.has("volOut")) TalkHost.get(app).hot(volOut, b.optInt("volOut"));
        String was = car;
        car = Engines.of(b.optString("car", car)).id;
        if (b.has("look") && !look.equals(b.optString("look"))) drawn();
        look = b.optString("look", look);
        if (!wide) shut();          // 先停车外再改别的，不能把行车读数送到车外
        if (mode != m) still = SystemClock.elapsedRealtime();
        mode = m;
        if (on()) track(follow());
        eager = in(b.optInt("eager", eager), 2);
        pipe = in(b.optInt("pipe", pipe), 2);
        pops = in(b.optInt("pops", pops), 2);
        turbo = in(b.optInt("turbo", turbo), 2);
        echo = in(b.optInt("echo", echo), 2);
        vol = in(b.optInt("vol", vol), 10);
        volOut = in(b.optInt("volOut", volOut), 10);
        gap = in(b.optInt("gap", gap), 4);
        copy = b.optBoolean("copy", copy);
        keep();
        both = two;          // 先定要不要车内，再放开车外：反过来车内会断一下
        out = wide;
        if (out && player == null) MusicEngine.get(app).warm();          // 低延迟先试着，点火时多半试好了
        Roar r = roar;
        if (r != null && !was.equals(car) && player != null) {
            Roar n = new Roar(Engines.of(car));
            n.revs.like(r.revs);
            roar = n;
        }
        apply();
        return "";
    }
    private void apply() {
        Roar r = roar;
        if (r == null) return;
        r.pipe = pipe;
        r.pops = pops;
        r.turbo = turbo;
        r.room = echo;
        r.revs.mode = mode;
        r.revs.eager = eager;
        r.revs.copy = copy;
    }

    /** 跟随行车响着的时候才去读踏板、连总线；不跟了马上放手 */
    private void track(boolean on) {
        VehicleMonitor.follow(on);
        Drive.follow(on ? new DriveCar(app, Scenes.get(app).car()) : null);
    }

    // ---------------------------------------------------------------- 点火、熄火

    private synchronized String start() {
        if (stopping && player != null) return "正在关闭声浪，请稍后再试";
        stopping = false;
        Scenes.get(app).start();
        if (mode == Revs.FOLLOW && Scenes.get(app).car().pace() < 0) return "这款车读不到实时车速";
        if (mode != Revs.FOLLOW && TalkHost.get(app).driving()) return DRIVING;
        if (out) {
            if (TalkHost.isSandbox() || mode == Revs.FOLLOW && !(both && parked(mode))) shut();
            String no = out ? UsbSpeaker.fuse().refuseOpen(Fuse.now()) : "";
            if (no.length() > 0) return no;
        }
        if (player == null) { looked = ended = sank = 0; hush = false; }
        touched = still = SystemClock.elapsedRealtime();
        Roar r = roar;
        if (r == null || player == null || !r.m.id.equals(car)) roar = r = new Roar(Engines.of(car));
        apply();
        r.revs.ignite();
        track(follow());
        if (player == null) {
            Thread t = new Thread(new Runnable() { @Override public void run() { play(); } }, "howl");
            player = t;
            t.start();
            Log.did("声浪", title() + (!out ? "，车内" : both ? "，两边" : "，车外"));
        }
        TalkHost.get(app).applyBall();
        TalkHost.get(app).watch();
        return "";
    }

    /** 熄火。转速掉到底就不响了 */
    void stop() { Roar r = roar; if (r != null) r.revs.kill(); }

    private void stop(String why) {
        stop();
        if (why.length() > 0) TalkHost.get(app).warn(why);
    }

    /** 界面不在前面了：没有人踩油门，关掉。跟着车速的接着响 */
    void away() { if (on() && mode != Revs.FOLLOW) stop(); }

    /** 一触急停，不等熄火动画或排队的音频播完，不在窗口线程等待网络。 */
    synchronized void emergency() {
        stopping = true;
        hush = true;
        stop();
        if (follow()) {
            mode = Revs.AUTO;
            track(false);
        }
        Way w = road;
        if (w != null) w.end(true);
    }

    /** 车外不放了。先关车外再改 both，反过来会有一瞬间成了只放车外，车内要断一下 */
    private synchronized void shut() {
        out = false;
        both = false;
        Way w = road;
        if (w != null) w.end(true);
    }

    private boolean running() { return player == Thread.currentThread() && !stopping; }

    /** 车外能响：没在开车。跟随行车的还要挂着 P 挡，不然等红灯时挂空挡踩油门也会响；读不到挡位的看车速 */
    private boolean parked(int m) { return !TalkHost.get(app).driving() && (m != Revs.FOLLOW || Scenes.get(app).car().prnd() < 2); }

    /** 两边一起放时只停车外，车内接着放。@param why 为什么停，给人看；空的不用说 */
    private void inside(String why) {
        synchronized (this) {
            if (!out || !both) return;
            shut();
        }
        Log.did("声浪", "车外停了，车内接着放");
        if (why.length() > 0) TalkHost.get(app).warn(why);
    }

    /** 车外要放别的了，马上把喇叭让出来 */
    static void free() {
        Howl h = I;
        if (h == null) return;
        Thread t = h.player;
        if (h.outside()) {
            if (h.both) h.inside("");
            else {
                h.emergency();
                if (t != null && t != Thread.currentThread()) try { t.join(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
        Way w = h.last;
        if (w != null) w.gone(3000);
    }

    // ---------------------------------------------------------------- 一直算，一直放

    private Roar now, was;
    private double fade, level;
    private int parts;
    private final float[] l2 = new float[PART], r2 = new float[PART];

    private void play() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        now = was = null;
        level = 0;
        try {
            while (running()) if (out && !both) far(); else near();
        } catch (Exception e) {
            Log.w(TAG, "声浪放不了: " + e);
            if (player == Thread.currentThread()) TalkHost.get(app).notice(TalkHost.plain(e, "声浪放不出来，请重试"));
        } finally {
            drawn();
            Way w = road;
            if (w != null) {
                if (!w.over) w.end(true);
                w.gone(6000);
            }
            synchronized (this) {
                if (player == Thread.currentThread()) {
                    track(false);
                    if (follow()) mode = Revs.AUTO;
                    out = false;
                    both = stopping = hush = false;
                    road = null;
                    player = null;
                }
            }
            if (FloatBallService.alive()) TalkHost.get(app).applyBall();
        }
    }

    /** 下一小段，PART 个采样，还没乘音量 */
    private void part(float[] l, float[] r) {
        Roar x = roar;
        if (now != x) { was = now; now = x; fade = 0; }
        Revs v = x.revs;
        if (mode == Revs.FOLLOW) {
            Drive d = parts++ % 5 == 0 ? Drive.now() : null;
            if (d != null) d.fill(v);
        }
        else if (SystemClock.elapsedRealtime() - touched > GONE_MS) v.gas = v.brake = 0;
        x.render(l, r, PART);
        /* 换了一台：旧的收小，新的放大，不会「哒」一声 */
        if (was != null) {
            was.render(l2, r2, PART);
            for (int i = 0; i < PART; i++) {
                double f = Math.min(1, fade + i / (RATE * 0.12)), g = 1 - f;
                l[i] = (float) (l[i] * f + l2[i] * g);
                r[i] = (float) (r[i] * f + r2[i] * g);
            }
            fade += PART / (RATE * 0.12);
            if (fade >= 1) was = null;
        }
        double to = hush ? 0 : 1;
        for (int i = 0; i < PART; i++) {
            level += (to - level) * 0.0008;
            l[i] *= level;
            r[i] *= level;
        }
    }

    /** 上次看是什么时候；什么时候熄的火；转速最后一次还没掉到底 */
    private long looked, ended, sank;
    /** 车内的晚这么多毫秒放，熄火以后要等它放完 */
    private int tail;

    /** 每四分之一秒看一眼：该不该停。@return false = 放完了 */
    private boolean look() {
        long t = SystemClock.elapsedRealtime();
        if (stopping || t - looked < 250) return true;
        looked = t;
        TalkHost h = TalkHost.get(app);
        CarState c = Scenes.get(app).car();
        Revs v = roar.revs;
        hush = h.micBusy() || am.getMode() != AudioManager.MODE_NORMAL;
        /* 车外只在停着的时候放。总线上的挡位、车速来得早，也看一眼 */
        if (out && both && (!parked(mode) || mode == Revs.FOLLOW && (v.road > 3 || v.lever > 1))) inside(mode == Revs.FOLLOW ? "开车了，车外已停，车内接着放" : "");
        if (v.off()) {
            if (ended == 0) ended = t;
            if (v.rpm > 1) sank = t;
            return t - ended < 700 || t - sank <= tail || !quit();
        }
        ended = 0;
        if (mode == Revs.FOLLOW && (c.ignition() == 1 || !pm.isInteractive() && c.ignition() < 0)) stop();          // 车断电了，别让车机一直醒着
        else if (mode != Revs.FOLLOW && h.driving()) stop(DRIVING + "，已熄火");
        else if (mode == Revs.FOLLOW && t - still > NO_DATA_MS && !c.speedWithin(NO_DATA_MS) && !VehicleMonitor.speedWithin(NO_DATA_MS)) {
            Drive d = Drive.now();
            if (d == null || !d.within(NO_DATA_MS) && (t - still > 2 * NO_DATA_MS || !d.waits())) stop("行车信号中断，已关闭声浪");
        }
        return true;
    }

    /** 真的停下来。和点火错开：正好又按了启动，就接着转 */
    private synchronized boolean quit() {
        if (player != Thread.currentThread()) return true;
        if (!roar.revs.off()) return false;
        stopping = true;
        return true;
    }

    // ---------------------------------------------------------------- 车里

    private AudioTrack speaker() {
        AudioTrack t = LocalSpeaker.open(RATE, AudioFormat.CHANNEL_OUT_STEREO, 200);
        /* 从小的试起，断了就加，够用的数记着 */
        if (room == 0) room = Math.max(LocalSpeaker.least(RATE), sp.getInt("rev_room", 0));
        // 有的车机能写入、路由也对，缩小媒体缓冲后却听不到。兼容时保留整段缓冲；默认保底 125ms 减轻手机端杂音断续。
        try {
            if (!CabinAudio.compatible()) t.setBufferSizeInFrames(Math.max(RATE / 8, room));
            CabinAudio.attach(t);
            t.play();
            return t;
        } catch (RuntimeException e) {
            CabinAudio.detach(t);
            t.release();
            throw e;
        }
    }

    /** 车内。两边一起放时，车外那一份也从这里送 */
    private void near() throws IOException {
        float[] l = new float[PART], r = new float[PART];
        short[] b = new short[PART * 2];
        int under = 0, bad = 0, first = room, late = -1, own = -1, peak = 0, silent = 0, moved = 0, lost = 0;
        double gain = SingFx.song(vol);
        Later later = null;
        reopen = false;
        compat = CabinAudio.compatible();
        long wrote = 0;
        String way = null;
        AudioTimestamp ts = new AudioTimestamp();
        AudioTrack t = speaker();
        try {
            while (cabin()) {
                if (!look()) break;
                if (CabinAudio.lost() && !roar.revs.off()) stop("其他应用接管了车内音响，声浪已关闭");
                part(l, r);
                Way w = beside();
                if (w != null) {
                    w.put(l, r, volOut, false);
                    if (later == null) later = new Later();
                    int ms = w.late(), my = own < 0 ? t.getBufferSizeInFrames() * 1000 / RATE + 20 : own;
                    if (ms > 0) { later.aim(ms + gap() - my); lost = 0; }
                    else if (++lost > 3000 / 5) later.live();          // 车外换下一段时有一会儿量不到；一直量不到的是对不齐，车内就不等了
                    if (Math.abs(later.ms() - moved) > 5) Log.w(TAG, "两边一起放：车外晚 " + ms + " 毫秒，车内自己晚 " + my + "，再往后挪 " + (moved = later.ms()));
                } else if (later != null) {
                    later.live();
                    if (!later.on()) { later = null; moved = 0; }
                }
                if (later != null) later.pass(l, r, PART);
                tail = later == null ? 0 : later.ms();
                if (hush) silent++;
                double to = hush ? 0 : SingFx.song(vol);
                for (int i = 0; i < PART; i++) {
                    gain += (to - gain) * 0.0008;
                    b[i * 2] = (short) (l[i] * gain * 32000);
                    b[i * 2 + 1] = (short) (r[i] * gain * 32000);
                    peak = Math.max(peak, Math.max(Math.abs(b[i * 2]), Math.abs(b[i * 2 + 1])));
                }
                int off = 0;
                long wait = 0;
                while (off < b.length && cabin()) {
                    int n = t.write(b, off, b.length - off, AudioTrack.WRITE_NON_BLOCKING);
                    if (n < 0) break;
                    if (n == 0) {
                        // 输出设备卡住也要能急停。超过正常缓冲几倍仍写不进去就重新打开。
                        long t0 = SystemClock.elapsedRealtime();
                        if (wait == 0) wait = t0;
                        if (t0 - wait > 700) break;
                        SystemClock.sleep(2);
                    } else { off += n; wait = 0; }
                }
                if (!cabin()) break;
                if (off < b.length) {              // 换了输出设备之类的，重开一个
                    if (++bad > 5) throw new IOException("车内音响打不开");
                    CabinAudio.detach(t);
                    t.release();
                    t = null;
                    if (!cabin()) break;
                    SystemClock.sleep(100);
                    if (!cabin()) break;
                    t = speaker();
                    wrote = under = 0;
                    own = -1;
                    way = null;
                    continue;
                }
                wrote += PART;
                if (wrote % (PART * 50) != 0) continue;
                int more = t.getUnderrunCount() - under;
                if (!CabinAudio.compatible() && more > 0 && wrote > RATE / 2) t.setBufferSizeInFrames(room = Math.min(t.getBufferCapacityInFrames(), t.getBufferSizeInFrames() + RATE / 100 * Math.min(4, more)));
                under += more;
                if (way == null) way = LocalSpeaker.exit(t, "声浪");
                int ms = LocalSpeaker.late(t, ts, wrote);
                if (ms >= 0) own = ms;
                late = Math.max(late, ms);
            }
        } finally {
            if (t != null) {
                try {
                    Log.w(TAG, "车内峰值 " + peak + "，音量 " + vol + "，静默 " + (silent * 5L)
                            + " 毫秒，已播帧/写入帧 " + (t.getPlaybackHeadPosition() & 0xffffffffL) + "/" + wrote + "，实际缓冲 " + t.getBufferSizeInFrames());
                    t.pause();
                    t.flush();
                } catch (RuntimeException ignore) { }
                CabinAudio.detach(t);
                t.release();
            }
            if (room != first && room > 0) sp.edit().putInt("rev_room", room).apply();
            Log.w(TAG, "车内放了 " + wrote / RATE + " 秒，从「" + way + "」出去，最多晚 " + late + " 毫秒，缓冲 " + room + "，断过 " + under + " 次");
        }
    }

    private boolean compat;
    /** 还是放车内的样子，不用换一种放法、重新打开 */
    private boolean cabin() { return running() && (!out || both) && !reopen && compat == CabinAudio.compatible(); }
    /** 耳朵听着两边没对齐，自己挪的：往前是负的 */
    private int gap() { return (gap - 2) * GAP_MS; }

    // ---------------------------------------------------------------- 车外

    /** 车外那一路：该有的接上，不该有的放手。接通要等几秒，不在这里等。@return 没有是 null */
    private Way way() {
        Way w = road;
        if (!out) {
            if (w != null) w.end(true);
            return road = null;
        }
        if (w == null) synchronized (this) {
            AudioDeviceInfo usb = UsbSpeaker.activeDevice();
            if (out && !stopping) road = last = w = usb != null ? new Card(TalkHost.get(app), usb, last) : new Far(TalkHost.get(app), MusicEngine.get(app), last);
            if (w != null) w.go();
        }
        return w;
    }

    /** 两边一起放时的车外那一路。它到头了、断了、换到演练模式了，就只剩车内 */
    private Way beside() {
        Way w = way();
        if (w == null) return null;
        String why = w.bad ? w.why + "，车内接着放" : w.fuse.fullOpen(Fuse.now());
        if (why.isEmpty() && !TalkHost.isSandbox()) return w;
        inside(why);
        return way();
    }

    /** 车外响到头了：停下来，说为什么 */
    private boolean full(Fuse f) {
        String why = f.fullOpen(Fuse.now());
        if (why.length() == 0) return false;
        stop(why);
        return stopping = true;
    }

    /** 只放车外 */
    private void far() throws IOException {
        float[] l = new float[PART], r = new float[PART];
        tail = 0;
        while (running() && out && !both) {
            if (TalkHost.isSandbox()) { stopping = true; return; }          // 换到演练模式了
            Way w = way();
            if (w == null) return;
            if (!look()) { w.end(false); return; }
            if (w.bad) throw new IOException(w.why);
            if (full(w.fuse)) return;
            part(l, r);
            w.put(l, r, volOut, true);
        }
    }

    /** 喊话时从麦克风量过，从启动播放程序到听见要 50～300 毫秒，每次不一样。放的时候量不到，先按这么多算；听着不齐，每一档挪这么多 */
    private static final int SPIN_MS = 90, GAP_MS = 60;

    /** 车外的一路。接通、断开都要等，在它自己的线程上做；放声音的那条线程只管送，不等它 */
    abstract static class Way implements Runnable {
        /** 响了多久记在哪一笔上 */
        final Fuse fuse;
        private final TalkHost host;
        private final Thread t = new Thread(this, "howl-far");
        private Way before;
        private long due;
        /** 接通了；断了；不要了；没放完的也不要了 */
        volatile boolean ready, bad, over, drop;
        /** 断了是为什么 */
        volatile String why = "连不上车外喇叭";

        /** @param before 上一路，等它断干净了再接 */
        Way(TalkHost h, Fuse f, Way before) {
            host = h;
            fuse = f;
            this.before = before;
        }
        void go() { t.start(); }

        @Override public void run() {
            if (before != null) before.gone(6000);
            before = null;
            try {
                if (!over) host.clear();
                if (!over) ExtPlayer.get().stop(400);
                host.watch();
                if (!over) carry();
            } catch (Exception e) {
                Log.w(TAG, "往车外放断了: " + e.getMessage());
                bad = true;
            } finally { ready = false; }
        }

        /** 接通，一直放到不要了为止 */
        abstract void carry() throws Exception;
        /** 送一小段，PART 个采样。没接通的时候不攒，攒了就一直晚。@param wait 送完等到该送下一段；和车内一起放的由车内那边等 */
        abstract void put(float[] l, float[] r, int vol, boolean wait);
        /** 现在送的过多少毫秒从喇叭出来；0 = 说不准 */
        abstract int late();

        /** 不放了。@param now 没放完的也不要了 */
        void end(boolean now) {
            if (now) drop = true;
            over = true;
        }
        /** 等它断干净 */
        final void gone(long ms) { if (t != Thread.currentThread()) try { t.join(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

        final void pace() {
            long now = SystemClock.elapsedRealtime();
            if (now - due > 300) due = now;
            due += PART * 1000 / RATE;
            if (due > now) SystemClock.sleep(due - now);
        }
    }

    /** 原车的喇叭：换成它放得出的样子（{@link Horn}），走低延迟那条路（{@link Flow}） */
    static final class Far extends Way {
        private static final byte[] END = new byte[0];
        private final ArrayBlockingQueue<byte[]> q = new ArrayBlockingQueue<byte[]>(24);
        private final MusicEngine music;
        private final Horn horn = new Horn();
        private byte[] block = new byte[QnxClient.BLOCK];
        private int have;
        private volatile LiveTalk talk;

        Far(TalkHost h, MusicEngine m, Way before) {
            super(h, Fuse.CAR, before);
            music = m;
        }

        @Override void put(float[] l, float[] r, int vol, boolean wait) {
            byte[] b = horn.feed(l, r, PART, Render.gain(vol));
            for (int i = 0, n; i < b.length; i += n) {
                n = Math.min(b.length - i, block.length - have);
                System.arraycopy(b, i, block, have, n);
                if ((have += n) < block.length) continue;
                push(block);
                block = new byte[QnxClient.BLOCK];
                have = 0;
            }
            if (wait) pace();
        }
        private synchronized void push(byte[] pcm) { if (ready && !over && !q.offer(pcm)) q.clear(); }
        @Override synchronized void end(boolean now) {
            super.end(now);
            q.clear();
            q.offer(END);
        }

        /** 量到的是一块交出去以后的；块里的声音平均早来半块 */
        @Override int late() {
            LiveTalk x = talk;
            int ms = x == null ? 0 : x.lateness();
            return ms <= 0 ? 0 : ms + ExtStream.BLK_MS / 2 + SPIN_MS;
        }

        @Override void carry() throws Exception {
            music.settle(this);
            if (over) return;
            LiveTalk x = new LiveTalk(true, true);
            x.latest = true;
            try {
                x.start();
                x.rouse(ExtPlayer.get().humReady());
                talk = x;
                ready = true;
                for (byte[] b; (b = q.take()) != END; ) x.push(b, Horn.RATE, LiveTalk.heard(b));
            } finally { x.stop(drop); }
        }
    }

    /** 车主接在 USB 声卡上的喇叭：直接放 48 kHz 立体声，不经过原车，也不占车内的出口 */
    static final class Card extends Way {
        private final AudioDeviceInfo dev;
        private final Fuse.Stream sound = new Fuse.Stream(Fuse.USB);
        private final AudioTimestamp ts = new AudioTimestamp();
        private final short[] b = new short[PART * 2];
        private AudioTrack t;
        private double gain;
        private long wrote;
        private int parts;
        private volatile int late;

        Card(TalkHost h, AudioDeviceInfo d, Way before) {
            super(h, Fuse.USB, before);
            dev = d;
        }

        @Override void carry() throws Exception {
            AudioTrack x = LocalSpeaker.openUsb(RATE, AudioFormat.CHANNEL_OUT_STEREO, 200, dev);
            try {
                x.play();
                synchronized (this) {
                    t = x;
                    ready = true;
                    while (!over && !bad) wait(200);
                }
            } finally {
                synchronized (this) { t = null; }
                try { x.pause(); x.flush(); } catch (RuntimeException ignore) { }
                x.release();
            }
        }

        @Override void end(boolean now) {
            super.end(now);
            synchronized (this) { notifyAll(); }
        }

        @Override void put(float[] l, float[] r, int vol, boolean wait) {
            double to = SingFx.song(vol);
            for (int i = 0; i < PART; i++) {
                gain += (to - gain) * 0.0008;
                b[i * 2] = (short) (l[i] * gain * 32000);
                b[i * 2 + 1] = (short) (r[i] * gain * 32000);
            }
            if (ready) write(wait); else if (wait) pace();
        }

        private synchronized void write(boolean wait) {
            if (t == null) return;
            if (parts++ % 50 == 0) {
                /* 声卡拔了、换了就停，不能自己转到别的喇叭去响 */
                AudioDeviceInfo d = UsbSpeaker.activeDevice();
                if (d == null || d.getId() != dev.getId()) { fail("USB 声卡已断开"); return; }
                late = Math.max(0, LocalSpeaker.late(t, ts, wrote));
            }
            int off = 0;
            while (off < b.length && !over) {
                int n = t.write(b, off, b.length - off, AudioTrack.WRITE_NON_BLOCKING);
                if (n < 0) { fail("USB 声卡放不出声音"); return; }
                off += n;
                if (n > 0) continue;
                if (!wait) break;
                SystemClock.sleep(2);
            }
            wrote += off / 2;
            if (off == b.length && LiveTalk.heard(b)) sound.ring(PART * 1000 / RATE, Fuse.now());
        }
        private void fail(String s) {
            why = s;
            bad = true;
        }

        @Override int late() { return late; }
    }
}
