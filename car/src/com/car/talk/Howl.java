package com.car.talk;

import android.content.Context;
import android.content.SharedPreferences;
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
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * 声浪：一台假想的发动机，踩多少油门响多少。声音由 {@link Roar} 现算，仪表看的也是它的转速。
 *   车里：直接给车内音响（{@link LocalSpeaker#open}），可按车机需要启用兼容模式，默认可以和歌一起放；
 *   车外：换成喇叭放得出的样子（{@link Horn}），走低延迟那条路（{@link Flow}），晚半秒左右。
 * 一次只响一边。屏幕上的油门要停着车才能用，开着车只能跟着真的车速走，也只在车里响。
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
    private volatile boolean out, stopping, usbLoud;
    static boolean playing() { Howl h = I; return h != null && h.on(); }
    private volatile long touched, still;
    private volatile Far road;
    /** 有人在说话、在打电话，先不出声 */
    private volatile boolean hush;
    private int room;
    private volatile boolean reopen;
    void reopen() { reopen = true; }

    // ---- 设置
    private volatile String car = Engines.FIRST, look = "";
    private volatile int mode = Revs.AUTO, eager = 1, pipe = 1, pops = 1, turbo = 1, echo = 0, vol = 7, volOut = 5;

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
    }
    private static int in(int v, int most) { return Math.max(0, Math.min(most, v)); }

    private JSONObject set() throws JSONException {
        return new JSONObject().put("car", car).put("look", look).put("mode", mode).put("eager", eager).put("pipe", pipe).put("pops", pops).put("turbo", turbo).put("echo", echo).put("vol", vol).put("volOut", volOut);
    }

    /** 记下来。v 是给 load 看的：1.10.2 没有这一项；用 commit 避免刚切仪表立刻断电丢失 */
    private void keep() throws JSONException { sp.edit().putString(KEY, set().put("v", 1).toString()).commit(); }

    // ---------------------------------------------------------------- 给界面用

    boolean on() { return player != null && !stopping; }
    /** 正在车外响 */
    boolean outside() { return player != null && out; }
    /** 车外已经接通，正往外放 */
    boolean loud() { Far f = road; return outside() && (usbLoud || f != null && f.talk != null); }
    boolean follow() { return mode == Revs.FOLLOW; }
    String title() { return Engines.of(car).name; }

    /** op: start 点火 / stop 熄火 / gear 升降挡 / set 改设置 / 空 = 只看 */
    JSONObject call(JSONObject b) throws JSONException {
        String op = b.optString("op"), why = "";
        if (op.equals("start")) why = start();
        else if (op.equals("stop")) { if (follow()) emergency(); else stop(); }
        else if (op.equals("follow")) {
            if (b.optBoolean("on")) {
                why = set(new JSONObject().put("mode", Revs.FOLLOW).put("out", false));
                if (why.isEmpty()) why = start();
                if (!why.isEmpty() && !on()) mode = Revs.AUTO;
            } else if (follow()) emergency();
        }
        else if (op.equals("gear")) shift(b.optInt("d") > 0 ? 1 : -1);
        else if (op.equals("set")) why = set(b);
        JSONObject o = why.length() > 0 ? TalkHost.errObj(why) : TalkHost.ok();
        o.put("rev", json());
        if (b.optBoolean("list")) o.put("cars", cars());
        return o;
    }

    JSONObject json() throws JSONException {
        Far f = road;
        CarState c = Scenes.get(app).car();
        return set().put("on", on()).put("out", out).put("name", title()).put("lag", f == null ? 0 : f.late()).put("ready", f == null || f.talk != null).put("testing", f != null && f.talk == null && MusicEngine.get(app).trying())
                .put("speed", c.pace() >= 0).put("locked", TalkHost.get(app).driving())
                .put("reads", new JSONObject().put("brake", c.foot() >= 0 || c.pedal(false) >= 0).put("gear", c.cog() > 0 || lever() > 0)
                        .put("gas", c.pedal(true) >= 0).put("rpm", c.liveRpm() >= 0).put("access", VehicleMonitor.pedalAccess(app)).put("fresh", c.roadLive()));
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
    /** 车上的挡杆：0 不知道，1 P，2 R，3 N，4 D */
    private int lever() {
        CarState c = Scenes.get(app).car();
        int i = "PRND".indexOf(c.gear().isEmpty() ? "?" : c.gear()) + 1;
        return i > 0 ? i : c.cog() == CarLog.BACK ? 2 : 0;
    }
    private static JSONArray cars() throws JSONException {
        JSONArray a = new JSONArray();
        for (Motor m : Engines.ALL) a.put(new JSONObject().put("id", m.id).put("name", m.name).put("group", m.group).put("brief", m.brief)
                .put("idle", m.idle).put("red", m.red).put("cut", m.cut).put("gears", m.top.length).put("fast", Math.round(m.top[m.top.length - 1])).put("turbo", m.turbo > 0 ? 1 : 0).put("blower", m.blower > 0 ? 1 : 0).put("hum", m.hum != null ? 1 : 0));
        return a;
    }

    /**
     * 页面每画一帧来问一次，顺便说油门、刹车踩了多少（0~1000）。
     * 返回「状态|转速|车速×10|挡位|进气|涡轮|标记|放炮几次|油门|刹车|挡杆」。标记：1 断油 2 换挡 4 弹射 16 不出声。
     * 油门、刹车是百分之几，刹车 -1 = 车上读不到；挡杆只有跟着车速时才有：0 不知道，1 P，2 R，3 N，4 D
     */
    String touch(int gas, int brake) {
        long t = SystemClock.elapsedRealtime();
        if (player != null && t - touched < 1000) { frames++; drew += t - touched; }
        touched = t;
        Roar r = roar;
        if (r == null || !on()) return "0|0|0|0|0|0|0|0|0|0|0";
        Revs v = r.revs;
        boolean own = mode != Revs.FOLLOW;
        if (own) { v.gas = gas / 1000.0; v.brake = brake / 1000.0; }
        int f = (v.cutting ? 1 : 0) | (v.shifting ? 2 : 0) | (v.launching ? 4 : 0) | (hush ? 16 : 0);
        // 32 实测油门，64 实测刹车百分比，128 有实际挡位，256 挡杆在 M。
        if (!own) f |= (v.throttle >= 0 ? 32 : 0) | (v.brakePct >= 0 ? 64 : 0)
                | (v.real > 0 && v.lever != 1 && v.lever != 2 && v.lever != 3 && r.m.top.length > 1 ? 128 : 0) | (v.manual ? 256 : 0);
        long gasPct = own ? Math.round(v.gas * 100) : v.throttle >= 0 ? v.throttle : Math.round(v.est * 100);
        long brakePct = own ? Math.round(v.brake * 100) : v.brakePct >= 0 ? v.brakePct : v.foot > 0 ? 100 : v.foot;
        // 实测转速可用时，仪表转速直接显示车上真实转速（保留 flag 128 表示有实际挡位）
        long showRpm = (!own && v.realRpm >= 0) ? Math.round(v.realRpm) : Math.round(v.rpm);
        long flags = f | (!own && v.realRpm >= 0 ? 512 : 0);
        return v.state + "|" + showRpm + "|" + Math.round(v.kmh * 10) + "|" + v.gear + "|" + Math.round(v.load * 100) + "|" + Math.round(v.boost * 100) + "|" + flags + "|" + v.shots
                + "|" + gasPct + "|" + brakePct + "|" + (own ? 0 : v.lever);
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
        boolean wide = b.optBoolean("out", out);
        int m = in(b.optInt("mode", mode), 3);
        if (b.has("mode") && m == Revs.FOLLOW) {
            if (Scenes.get(app).car().pace() < 0) return "这款车读不到实时车速";
            if (!b.has("out")) wide = false;
        }
        if (m == Revs.FOLLOW && out) wide = false;              // 车外响着的时候改成跟随行车：换回车内
        if (wide || b.has("mode")) Scenes.get(app).start();     // 场景全关着的话，还没在听车的信号，不知道是不是在开
        if (wide && !out) {
            if (!b.optBoolean("sure")) return "车外播放可能损伤喇叭，需要确认后打开";
            if (TalkHost.isSandbox()) return TalkHost.muted();
            if (TalkHost.get(app).driving()) return "停车后才能在车外播放";
            if (m == Revs.FOLLOW) return "「跟随行车」只能在车内播放";
            String no = UsbSpeaker.fuse().refuseOpen(Fuse.now());
            if (no.length() > 0) return no;
        }
        if (b.has("volOut")) TalkHost.get(app).hot(volOut, b.optInt("volOut"));
        String was = car;
        car = Engines.of(b.optString("car", car)).id;
        if (b.has("look") && !look.equals(b.optString("look"))) drawn();
        look = b.optString("look", look);
        /* 切换为跟车时先停掉车外队列，不能把下一次行车读数送到车外。 */
        if (m == Revs.FOLLOW && out) {
            out = false;
            Far f = road;
            if (f != null) f.discard();
        }
        if (mode != m) still = SystemClock.elapsedRealtime();
        mode = m;
        if (on()) VehicleMonitor.follow(follow());
        eager = in(b.optInt("eager", eager), 2);
        pipe = in(b.optInt("pipe", pipe), 2);
        pops = in(b.optInt("pops", pops), 2);
        turbo = in(b.optInt("turbo", turbo), 2);
        echo = in(b.optInt("echo", echo), 2);
        vol = in(b.optInt("vol", vol), 10);
        volOut = in(b.optInt("volOut", volOut), 10);
        keep();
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
    }

    // ---------------------------------------------------------------- 点火、熄火

    private synchronized String start() {
        if (stopping && player != null) return "正在关闭声浪，请稍后再试";
        stopping = false;
        Scenes.get(app).start();
        if (mode == Revs.FOLLOW && Scenes.get(app).car().pace() < 0) return "这款车读不到实时车速";
        if (mode != Revs.FOLLOW && TalkHost.get(app).driving()) return DRIVING;
        if (out) {
            if (TalkHost.isSandbox()) out = false;
            String no = out ? UsbSpeaker.fuse().refuseOpen(Fuse.now()) : "";
            if (no.length() > 0) return no;
        }
        if (mode == Revs.FOLLOW) out = false;
        if (player == null) { looked = ended = 0; hush = false; }
        touched = still = SystemClock.elapsedRealtime();
        Roar r = roar;
        if (r == null || player == null || !r.m.id.equals(car)) roar = r = new Roar(Engines.of(car));
        apply();
        r.revs.ignite();
        if (player == null) {
            Thread t = new Thread(new Runnable() { @Override public void run() { play(); } }, "howl");
            player = t;
            t.start();
            Log.did("声浪", title() + (out ? "，车外" : "，车内"));
        }
        VehicleMonitor.follow(follow());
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
            VehicleMonitor.follow(false);
        }
        Far f = road;
        if (f != null) f.discard();
    }

    private boolean running() { return player == Thread.currentThread() && !stopping; }

    /** 车外要放别的了，马上把喇叭让出来 */
    static void free() {
        Howl h = I;
        if (h == null || !h.outside()) return;
        Thread t = h.player;
        h.emergency();
        if (t != null && t != Thread.currentThread()) try { t.join(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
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
            while (running()) if (out) far(); else near();
        } catch (Exception e) {
            Log.w(TAG, "声浪放不了: " + e);
            if (player == Thread.currentThread()) TalkHost.get(app).notice(TalkHost.plain(e, "声浪放不出来，请重试"));
        } finally {
            drawn();
            synchronized (this) {
                if (player == Thread.currentThread()) {
                    VehicleMonitor.follow(false);
                    if (follow()) mode = Revs.AUTO;
                    out = stopping = hush = false;
                    player = null;
                }
            }
            if (FloatBallService.alive()) TalkHost.get(app).applyBall();
        }
    }

    /** 下一小段，PART 个采样 */
    private void part(float[] l, float[] r, double gain) {
        Roar x = roar;
        if (now != x) { was = now; now = x; fade = 0; }
        Revs v = x.revs;
        if (mode == Revs.FOLLOW) {
            if (parts++ % 5 == 0 || v.road < 0) {
                CarState c = Scenes.get(app).car();
                v.road = c.pace();
                v.foot = c.foot();
                v.brakePct = c.pedal(false);
                v.throttle = c.pedal(true);
                // 实测发动机转速（FOLLOW 模式直接跟真实发动机走；没有新鲜实测转速时保持 -1，退回原车模拟）
                int realRpm = c.liveRpm();
                v.realRpm = realRpm >= 0 ? realRpm : -1;
                double tp = c.liveThrottlePlatePct();
                v.realThrottlePct = tp >= 0 ? tp : -1;
                double tq = c.liveTorqueNm();
                v.realTorqueNm = tq > -900 ? tq : -999;
                v.real = Math.max(0, c.cog());
                v.manual = c.manual();
                v.lever = lever();
            }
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
        double to = hush ? 0 : gain;
        for (int i = 0; i < PART; i++) {
            level += (to - level) * 0.0008;
            l[i] *= level;
            r[i] *= level;
        }
    }

    private long looked, ended;

    /** 每四分之一秒看一眼：该不该停。@return false = 放完了 */
    private boolean look() {
        long t = SystemClock.elapsedRealtime();
        if (t - looked < 250) return true;
        looked = t;
        TalkHost h = TalkHost.get(app);
        CarState c = Scenes.get(app).car();
        Revs v = roar.revs;
        hush = h.micBusy() || am.getMode() != AudioManager.MODE_NORMAL;
        if (v.off()) {
            if (ended == 0) ended = t;
            return v.rpm > 1 || t - ended < 700 || !quit();
        }
        ended = 0;
        if (mode == Revs.FOLLOW && (c.ignition() == 1 || !pm.isInteractive() && c.ignition() < 0)) stop();          // 车断电了，别让车机一直醒着
        else if (mode != Revs.FOLLOW && h.driving()) stop(DRIVING + "，已熄火");
        else if (mode == Revs.FOLLOW && t - still > NO_DATA_MS
                && !c.speedWithin(NO_DATA_MS) && !VehicleMonitor.speedWithin(NO_DATA_MS)) stop("行车信号中断，已关闭声浪");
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

    private void near() throws IOException {
        float[] l = new float[PART], r = new float[PART];
        short[] b = new short[PART * 2];
        int under = 0, bad = 0, first = room, late = -1, peak = 0, silent = 0;
        reopen = false;
        long wrote = 0;
        String way = null;
        AudioTimestamp ts = new AudioTimestamp();
        AudioTrack t = speaker();
        try {
            while (running() && !out && !reopen) {
                if (!look()) break;
                if (CabinAudio.lost() && !roar.revs.off()) stop("其他应用接管了车内音响，声浪已关闭");
                part(l, r, SingFx.song(vol));
                if (hush) silent++;
                for (int i = 0; i < PART; i++) {
                    b[i * 2] = (short) (l[i] * 32000);
                    b[i * 2 + 1] = (short) (r[i] * 32000);
                    peak = Math.max(peak, Math.max(Math.abs(b[i * 2]), Math.abs(b[i * 2 + 1])));
                }
                int off = 0;
                long wait = 0;
                while (off < b.length && running() && !out && !reopen) {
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
                if (!running() || out || reopen) break;
                if (off < b.length) {              // 换了输出设备之类的，重开一个
                    if (++bad > 5) throw new IOException("车内音响打不开");
                    CabinAudio.detach(t);
                    t.release();
                    t = null;
                    if (!running() || out || reopen) break;
                    SystemClock.sleep(100);
                    if (!running() || out || reopen) break;
                    t = speaker();
                    wrote = under = 0;
                    way = null;
                    continue;
                }
                wrote += PART;
                if (wrote % (PART * 50) != 0) continue;
                int more = t.getUnderrunCount() - under;
                if (!CabinAudio.compatible() && more > 0 && wrote > RATE / 2) t.setBufferSizeInFrames(room = Math.min(t.getBufferCapacityInFrames(), t.getBufferSizeInFrames() + RATE / 100 * Math.min(4, more)));
                under += more;
                if (way == null) way = LocalSpeaker.exit(t, "声浪");
                late = Math.max(late, LocalSpeaker.late(t, ts, wrote));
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

    // ---------------------------------------------------------------- 车外

    /** 车外响到头了：停下来，说为什么 */
    private boolean full(Fuse f) {
        String why = f.fullOpen(Fuse.now());
        if (why.length() == 0) return false;
        stop(why);
        return stopping = true;
    }

    private void far() throws IOException {
        if (UsbSpeaker.isUsbReady()) { farUsb(); return; }
        float[] l = new float[PART], r = new float[PART];
        Horn horn = new Horn();
        byte[] block = new byte[QnxClient.BLOCK], b;
        int have = 0;
        TalkHost.get(app).clear();
        ExtPlayer.get().stop(400);
        TalkHost.get(app).watch();
        Far f = road = new Far(MusicEngine.get(app));
        long due = SystemClock.elapsedRealtime();
        boolean done = false;
        try {
            while (running() && out && !TalkHost.isSandbox()) {
                if (!look()) { done = true; break; }
                if (f.bad) throw new IOException("连不上车外喇叭");
                if (full(Fuse.CAR)) break;
                part(l, r, 1);
                b = horn.feed(l, r, PART, Render.gain(volOut));
                for (int i = 0; i < b.length; ) {
                    int n = Math.min(b.length - i, block.length - have);
                    System.arraycopy(b, i, block, have, n);
                    i += n;
                    have += n;
                    if (have == block.length) { f.push(block); block = new byte[QnxClient.BLOCK]; have = 0; }
                }
                due += PART * 1000 / RATE;
                long t = SystemClock.elapsedRealtime();
                if (due > t) SystemClock.sleep(due - t); else if (t - due > 300) due = t;
            }
            if (TalkHost.isSandbox() && player == Thread.currentThread()) stopping = true;          // 换到演练模式了
        } finally {
            road = null;
            f.close(!done);
        }
    }

    /** USB 外接声卡车外声浪：直接 48 kHz 立体声直出，不走 QNX，不抢车内焦点 */
    private void farUsb() throws IOException {
        android.media.AudioDeviceInfo dev = UsbSpeaker.activeDevice();
        if (dev == null) throw new IOException("未检测到 USB 声卡");
        float[] l = new float[PART], r = new float[PART];
        short[] b = new short[PART * 2];
        TalkHost.get(app).clear();
        ExtPlayer.get().stop(400);
        TalkHost.get(app).watch();
        AudioTrack t = LocalSpeaker.openUsb(RATE, AudioFormat.CHANNEL_OUT_STEREO, 200, dev);
        Fuse.Stream sound = new Fuse.Stream(Fuse.USB);
        t.play();
        usbLoud = true;
        try {
            while (running() && out && !TalkHost.isSandbox() && UsbSpeaker.isUsbReady()) {
                if (!look()) break;
                if (full(Fuse.USB)) break;
                part(l, r, SingFx.song(volOut));
                for (int i = 0; i < PART; i++) {
                    b[i * 2] = (short) (l[i] * 32000);
                    b[i * 2 + 1] = (short) (r[i] * 32000);
                }
                int off = 0;
                while (off < b.length && running() && out && !TalkHost.isSandbox()) {
                    int n = t.write(b, off, b.length - off, AudioTrack.WRITE_NON_BLOCKING);
                    if (n < 0) return;
                    if (n == 0) SystemClock.sleep(2);
                    else off += n;
                }
                if (off == b.length && LiveTalk.heard(b)) sound.ring(PART * 1000 / RATE, Fuse.now());
            }
            if (TalkHost.isSandbox() && player == Thread.currentThread()) stopping = true;
        } finally {
            usbLoud = false;
            try { t.pause(); t.flush(); } catch (RuntimeException ignore) { }
            try { t.release(); } catch (RuntimeException ignore) { }
        }
    }

    /** 去车外的路。接通要一会儿，这中间的不攒，攒了就一直晚 */
    static final class Far {
        private static final byte[] END = new byte[0];
        private final ArrayBlockingQueue<byte[]> q = new ArrayBlockingQueue<byte[]>(24);
        private final Thread t;
        private final MusicEngine music;
        volatile LiveTalk talk;
        volatile boolean bad, drop, over;

        Far(MusicEngine m) {
            music = m;
            t = new Thread(new Runnable() { @Override public void run() { carry(); } }, "howl-far");
            t.start();
        }
        synchronized void push(byte[] pcm) { if (!over && talk != null && !q.offer(pcm)) q.clear(); }
        synchronized void discard() { drop = over = true; q.clear(); q.offer(END); }
        int late() { LiveTalk x = talk; int ms = x == null ? 0 : x.lateness(); return ms > 0 ? ms : 1200; }
        /** @param now 不是熄火以后自己停的：没放的不要了 */
        void close(boolean now) {
            synchronized (this) {
                if (now) drop = true;
                over = true;
                q.clear();
                q.offer(END);
            }
            try { t.join(6000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }

        private void carry() {
            music.settle(this);
            if (over) return;
            LiveTalk x = new LiveTalk(true, true);
            x.latest = true;
            try {
                x.start();
                x.rouse(ExtPlayer.get().humReady());
                talk = x;
                for (byte[] b; (b = q.take()) != END; ) x.push(b, Horn.RATE, LiveTalk.heard(b));
            } catch (Exception e) {
                Log.w(TAG, "往车外放断了: " + e.getMessage());
                bad = true;
            } finally { x.stop(drop); }
        }
    }
}
