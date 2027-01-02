package com.car.talk;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;

import com.car.talk.link.Beam;
import com.car.talk.link.Clean;
import com.car.talk.link.Log;
import com.car.talk.link.Pair;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * K 歌的话筒：几部手机一起当。
 *   每支话筒一条自己的连接，认人和加密跟主连接一样（{@link PhoneLink}）；声音走 UDP（{@link Beam}），走不通就走这条连接。
 *   从车内音响出来的，每 5 毫秒合一次：{@link SingIn} 接网络，{@link SingFx} 修人声。伴奏不归这里管，别的软件放的也行，所以不抢音频焦点。
 *   歌在车外放的，人声也往车外送：放着歌就写进歌里（{@link MusicEngine}），没放歌就自己开一路（{@link Road}）。
 */
final class Sing {
    private static final String TAG = "Sing";
    static final int MOST = 4;
    private static final int RATE = SingIn.RATE, PART = RATE / 200;
    /** 手机每秒报一次平安，这么久没动静就当它走了 */
    private static final int QUIET_MS = 6000;

    private static volatile Sing I;
    static Sing get(Context c) {
        synchronized (Sing.class) {
            if (I == null) I = new Sing(c.getApplicationContext());
            return I;
        }
    }

    /** 一支话筒 */
    private static final class Mic {
        final Wire wire;
        final String id, name;
        final int no;
        final Beam beam;
        final SingIn in = new SingIn();
        final SingFx.Voice fx = new SingFx.Voice();
        /** 跟着歌走：歌在车外放，这支也往车外唱；不然总从车里出来 */
        volatile boolean song;
        /** 现在往车外唱 */
        volatile boolean far;
        /** 走 UDP 收到第几包了，-1 = 还没收到过 */
        volatile int got = -1;
        /** 手机录音慢多少、路上多少，毫秒；从嘴到喇叭一共多少 */
        volatile int age = 20, road = 5, ms;
        volatile float top;

        Mic(Wire w, Pair.Peer p, int no) throws IOException { wire = w; id = p.id; name = p.name; this.no = no; beam = new Beam(w.fast(), no); }

        /** @param b 前两个字节是录下来到发出来过了多久，0.1 毫秒 */
        void put(int n, byte[] b, int off) {
            age += (Math.min(3000, (b[off] & 255) << 8 | b[off + 1] & 255) - age * 10) / 40;
            in.put(n, b, off + 2);
        }
        /** 告诉手机为什么，再断开。网络卡住时发不出去，所以不在这里等 */
        void bye(final String why) {
            new Thread(new Runnable() {
                @Override public void run() {
                    try { wire.send(Wire.JSON, new JSONObject().put("t", "bye").put("why", why).toString()); } catch (Exception ignore) { }
                    wire.close();
                }
            }, "sing-bye").start();
        }
    }

    private final Context app;
    private final SharedPreferences sp;
    private final AudioManager am;
    private volatile Mic[] mics = new Mic[0];
    private int last;
    private DatagramSocket air;
    private volatile Thread mixer, router;
    /** 最后一支话筒刚走又连上，等旧线程收掉输出再开新的一路。 */
    private final Object routeLock = new Object();
    private volatile int vol, echo, song, outMs;
    /** 正在打电话，不出声 */
    private volatile boolean call;
    /** 上次够用的缓冲，下次直接从它开始；0 = 还没试过 */
    private int room;
    private WifiManager.WifiLock wifi;

    private Sing(Context c) {
        app = c;
        sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        room = sp.getInt("sing_room", 0);
        load();
    }

    void load() {
        vol = sp.getInt("sing_vol", 7);
        echo = sp.getInt("sing_echo", 4);
        song = sp.getInt("sing_song", 7);
    }

    // ---------------------------------------------------------------- 给界面用

    int count() { return mics.length; }
    /** 伴奏放多大声 */
    float songGain() { return SingFx.song(song); }

    /** 状态签名的一部分：话筒来了走了，界面就重拉 */
    int sig() {
        int r = 0;
        for (Mic m : mics) r = r * 31 + m.no * 2 + (m.far ? 1 : 0);
        return r;
    }

    JSONObject json() throws JSONException {
        JSONArray a = new JSONArray();
        for (Mic m : mics) a.put(new JSONObject().put("id", m.id).put("name", m.name).put("on", m.fx.open).put("far", m.far).put("level", LiveMeter.height((int) (m.top * 32767))).put("ms", m.ms).put("hot", m.fx.howl.hot()));
        return new JSONObject().put("mics", a).put("most", MOST).put("vol", vol).put("echo", echo).put("song", song);
    }

    /** @return 没做成的原因 */
    String op(String op, int v, String id) {
        v = Math.max(0, Math.min(10, v));
        switch (op) {
            case "vol": sp.edit().putInt("sing_vol", vol = v).apply(); return null;
            case "echo": sp.edit().putInt("sing_echo", echo = v).apply(); return null;
            case "song": sp.edit().putInt("sing_song", song = v).apply(); MusicEngine.get(app).trim(); return null;
            case "drop":
                for (Mic m : mics) if (m.id.equals(id)) m.bye("车机关闭了这支话筒");
                return null;
            default: return "没有这个功能";
        }
    }

    /** 全都关掉 */
    void stop(String why) { for (Mic m : mics) m.bye(why); }

    static final String CARD_GONE = "USB 声卡已变更，请确认输出设备后重新开麦";

    /** 声卡拔出时先从混音中摘掉跟唱麦，再异步通知手机。只在车内唱的继续用。 */
    synchronized void stopFollowing(String why) {
        for (Mic m : mics) if (m.song) {
            remove(m);
            m.bye(why);
        }
    }

    // ---------------------------------------------------------------- 话筒来了

    /** 占着这条连接，直到话筒关掉 */
    void serve(Wire w, Pair.Peer p) throws Exception {
        final Mic m;
        final int port;
        synchronized (this) {
            for (Mic x : mics) if (x.id.equals(p.id)) { x.wire.close(); remove(x); }       // 断线重连，旧的那条不要了
            if (mics.length >= MOST) {
                w.send(Wire.JSON, new JSONObject().put("t", "bye").put("why", "最多 " + MOST + " 支话筒，请先关掉一支").toString());
                return;
            }
            m = new Mic(w, p, last = last % 255 + 1);
            Mic[] a = Arrays.copyOf(mics, mics.length + 1);
            a[a.length - 1] = m;
            open();
            port = air.getLocalPort();
            mics = a;
        }
        try {
            w.timeout(QUIET_MS);
            w.send(Wire.JSON, new JSONObject().put("t", "mic").put("id", m.no).put("port", port).toString());
            Log.w(TAG, "话筒接入：" + Clean.name(m.name) + "，共 " + mics.length + " 支");
            Log.did("手机", "当话筒");
            TalkHost.get(app).notice("「" + m.name + "」的话筒已打开");
            while (true) {
                Wire.Msg g = w.read();
                if (g.type == Wire.AUDIO) {
                    if (g.data.length != 4 + Beam.SIZE) continue;
                    int no = 0;
                    for (int i = 0; i < 4; i++) no = no << 8 | g.data[i] & 255;
                    if (no >= 0) m.put(no, g.data, 4);
                } else if (g.type == Wire.JSON) {
                    JSONObject o = new JSONObject(g.text());
                    if (o.has("to")) m.song = "song".equals(o.optString("to"));
                    if (o.has("vol")) m.fx.gain = SingFx.volume(Math.max(0, Math.min(10, o.optInt("vol"))));
                    if (!"ping".equals(o.optString("t"))) continue;
                    if (o.has("rtt")) m.road = Math.max(0, Math.min(500, o.optInt("rtt") / 2));
                    w.send(Wire.JSON, new JSONObject().put("t", "pong").put("at", o.optLong("at")).put("got", m.got).put("on", m.fx.open).put("ms", m.ms).put("hot", m.fx.howl.hot()).put("far", m.far).toString());
                }
            }
        } finally {
            synchronized (this) { remove(m); }
            Log.w(TAG, "话筒走了：" + Clean.name(m.name) + "，晚 " + m.ms + " 毫秒，丢 " + m.in.lost + " 晚 " + m.in.late + " 断 " + m.in.cuts + "，啸叫 " + m.fx.howl.count + " 次" + (m.got < 0 ? "，没走成 UDP" : ""));
        }
    }

    private void remove(Mic m) {
        List<Mic> a = new ArrayList<Mic>(Arrays.asList(mics));
        if (!a.remove(m)) return;
        mics = a.toArray(new Mic[0]);
        if (!a.isEmpty()) return;
        mixer = router = null;
        air.close();
        air = null;
        if (wifi != null) try { wifi.release(); } catch (RuntimeException ignore) { }
        wifi = null;
    }

    /** 第一支话筒来了：开始收、开始合 */
    private void open() throws IOException {
        if (air != null) return;
        DatagramSocket s = new DatagramSocket(null);
        try { s.bind(new InetSocketAddress(Beam.UDP)); }
        catch (IOException e) { s.close(); s = new DatagramSocket(); }
        try { s.setReceiveBufferSize(1 << 18); } catch (IOException ignore) { }
        final DatagramSocket ds = air = s;
        new Thread(new Runnable() { @Override public void run() { listen(ds); } }, "sing-in").start();
        Thread t = new Thread(new Runnable() { @Override public void run() { mix(); } }, "sing-out");
        mixer = t;
        t.start();
        t = new Thread(new Runnable() { @Override public void run() { synchronized (routeLock) { route(); } } }, "sing-road");
        router = t;
        t.start();
        /* Wi-Fi 省电时要隔几十毫秒才收一次，人声一顿一顿的 */
        try {
            wifi = ((WifiManager) app.getSystemService(Context.WIFI_SERVICE)).createWifiLock(Build.VERSION.SDK_INT >= 29 ? 4 /* WIFI_MODE_FULL_LOW_LATENCY */ : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "cartalk-sing");
            wifi.acquire();
        } catch (RuntimeException e) { Log.w(TAG, "Wi-Fi 省电关不掉: " + e); }
    }

    private void listen(DatagramSocket s) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        byte[] b = new byte[2048], pcm = new byte[Beam.SIZE];
        DatagramPacket p = new DatagramPacket(b, b.length);
        while (!s.isClosed()) {
            try {
                p.setLength(b.length);
                s.receive(p);
            } catch (IOException e) {
                if (s.isClosed()) return;
                SystemClock.sleep(20);
                continue;
            }
            if (p.getLength() != Beam.SIZE + Beam.MORE) continue;
            for (Mic m : mics) {
                int no = m.no == (b[0] & 255) ? m.beam.open(b, p.getLength(), pcm) : -1;
                if (no < 0) continue;
                m.got = Math.max(m.got, no);
                m.put(no, pcm, 0);
            }
        }
    }

    // ---------------------------------------------------------------- 合在一起，从车内音响出来

    private AudioTrack speaker() {
        AudioTrack t = LocalSpeaker.open(RATE, AudioFormat.CHANNEL_OUT_STEREO, 200);
        /* 从小的试起，断了会加上去，记着 */
        room = Math.max(room, LocalSpeaker.least(RATE));
        t.setBufferSizeInFrames(room);
        t.play();
        Log.w(TAG, "车内音响「" + LocalSpeaker.exit(t, "人声") + "」，缓冲 " + room + "，最少 " + LocalSpeaker.least(RATE));
        return t;
    }

    private void mix() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        AudioTrack t = null;
        SingFx.Mix fx = new SingFx.Mix();
        AudioTimestamp ts = new AudioTimestamp();
        float[] one = new float[PART], sum = new float[PART];
        short[] out = new short[PART * 2];
        long wrote = 0;
        int under = 0, bad = 0, was = room;
        try {
            t = speaker();
            for (int turn = 1; mixer == Thread.currentThread(); turn++) {
                Arrays.fill(sum, 0);
                for (Mic m : mics) {
                    synchronized (m) {
                        if (m.far) continue;
                        m.in.take(one, PART);
                        m.fx.run(one, PART);
                    }
                    m.top = Math.max(m.fx.top, m.top * 0.97f);
                    if (!call) for (int i = 0; i < PART; i++) sum[i] += one[i];
                }
                fx.run(sum, PART, SingFx.volume(vol), SingFx.echo(echo), out);
                if (t.write(out, 0, out.length) < 0) {              // 换了输出设备之类的，重开一个
                    if (++bad > 5) throw new IOException("写不进去");
                    t.release();
                    t = null;
                    SystemClock.sleep(200);
                    t = speaker();
                    wrote = under = 0;
                    continue;
                }
                wrote += PART;
                if (turn % 50 != 0) continue;
                /* 每四分之一秒：断过就多备一点；算一算晚多少；正在打电话就不出声 */
                int more = t.getUnderrunCount() - under;
                if (more > 0 && wrote > RATE / 4) t.setBufferSizeInFrames(room = Math.min(t.getBufferCapacityInFrames(), room + RATE / 200 * Math.min(4, more)));
                under += more;
                int late = LocalSpeaker.late(t, ts, wrote);
                if (late >= 0) outMs = late;
                for (Mic m : mics) if (!m.far) m.ms += (m.age + m.road + m.in.depth() + outMs - m.ms) / (m.ms == 0 ? 1 : 4);
                call = am.getMode() != AudioManager.MODE_NORMAL;
            }
        } catch (Exception e) {
            Log.w(TAG, "车内音响打不开: " + e);
            if (mixer == Thread.currentThread()) { stop("车内音响打不开"); TalkHost.get(app).notice("车内音响打不开，话筒已关闭"); }
        } finally {
            if (t != null) t.release();
            if (room != was) sp.edit().putInt("sing_room", room).apply();
            Log.w(TAG, "不合音了：放了 " + wrote / RATE + " 秒，音响晚 " + outMs + " 毫秒，缓冲 " + room + "，断过 " + under + " 次");
        }
    }

    // ---------------------------------------------------------------- 往车外唱

    /** 有往车外唱的 */
    boolean out() {
        for (Mic m : mics) if (m.far) return true;
        return false;
    }

    /** 往车外唱的那几支合在一起，变成车外要的样子：8 kHz，一次 48 毫秒 */
    private final class Far {
        private static final int STEP = 256, N = RATE / 1000 * ExtStream.BLK_MS;
        private final SingFx.Mix fx = new SingFx.Mix();
        private final RateStream to = new RateStream(RATE, 1, LiveTalk.SAMPLE_RATE, false);
        private final Loud loud = new Loud(LiveTalk.SAMPLE_RATE, 0, 1.5);
        private final float[] one = new float[STEP], sum = new float[STEP];
        private final short[] lr = new short[STEP * 2];
        private final byte[] wide = new byte[N * 2];
        /** 转换器头一回要多等一点才出得来，前面先垫上，以后每次都给得齐 */
        private byte[] rest = new byte[64];

        synchronized byte[] next() {
            float up = 0;
            for (int k = 0; k < N; k += STEP) {
                Arrays.fill(sum, 0);
                for (Mic m : mics) {
                    synchronized (m) {
                        if (!m.far) continue;
                        m.in.take(one, STEP);
                        m.fx.run(one, STEP);
                    }
                    up = Math.max(up, m.fx.gain);
                    m.top = Math.max(m.fx.top, m.top * 0.97f);
                    for (int i = 0; i < STEP; i++) sum[i] += one[i];
                }
                fx.run(sum, STEP, 1, SingFx.echo(echo), lr);
                for (int i = 0; i < STEP; i++) {
                    int v = (lr[i * 2] + lr[i * 2 + 1]) / 2;
                    wide[(k + i) * 2] = (byte) v;
                    wide[(k + i) * 2 + 1] = (byte) (v >> 8);
                }
            }
            /* 压平以后，手机上调的音量只剩四分之一的作用，在这里补回来 */
            double[] x = Rates.doubles(to.feed(wide, wide.length));
            loud.feed(x, x.length);
            double g = call ? 0 : Math.pow(up, 0.75) * SingFx.volume(vol) * Render.gain(MusicEngine.get(app).level());
            for (int i = 0; i < x.length; i++) x[i] = Loud.soft(x[i] * g);
            byte[] b = Rates.bytes(x), out = new byte[QnxClient.BLOCK];
            rest = Arrays.copyOf(rest, rest.length + b.length);
            System.arraycopy(b, 0, rest, rest.length - b.length, b.length);
            System.arraycopy(rest, 0, out, 0, Math.min(out.length, rest.length));
            rest = Arrays.copyOfRange(rest, Math.min(out.length, rest.length), rest.length);
            return out;
        }
    }
    private final Far far = new Far();

    /** 接下来 48 毫秒要往车外唱的，没有就是空。谁送谁来取 */
    byte[] next() { return out() ? far.next() : null; }

    /** 没放歌、自己开的那一路；上一次有人声是什么时候 */
    private volatile Road road;
    /** 车外走 USB 声卡时，人声也写到 USB 声卡上（系统会和歌混在一起） */
    private volatile UsbSpeaker.Stream usbOut;
    /** USB 声卡上正有人单独在唱（没放歌） */
    private volatile boolean usbSolo;
    private volatile long sung;
    /** 没放歌，正有人往车外唱 */
    boolean loud() { return (road != null || usbSolo && usbOut != null) && SystemClock.elapsedRealtime() - sung < 1000; }

    /** 停掉 USB 声卡上的人声 */
    private void closeUsb() {
        usbSolo = false;
        UsbSpeaker.Stream s = usbOut;
        usbOut = null;
        if (s != null) s.stop();
    }

    /** 放着歌的时候由歌来取；别的时候在这里取，自己送过去 */
    private void route() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        MusicEngine music = MusicEngine.get(app);
        TalkHost host = TalkHost.get(app);
        Fuse.Stream usbVoice = new Fuse.Stream(Fuse.USB);
        UsbSpeaker.VoiceCard card = new UsbSpeaker.VoiceCard();
        long due = 0, again = 0;
        for (int turn = 0; router == Thread.currentThread(); turn++) {
            /* 睡醒再看声卡，不能拿上一帧的设备送这一帧。 */
            long wait = due - SystemClock.elapsedRealtime();
            if (wait > 0) SystemClock.sleep(wait);
            if (router != Thread.currentThread()) break;
            long now = SystemClock.elapsedRealtime();
            boolean on = music.claims(), quick = on && music.quick(), usbSong = music.usb();
            AudioDeviceInfo dev = on ? null : UsbSpeaker.activeDevice();
            int deviceId = dev == null ? -1 : dev.getId();
            UsbSpeaker.VoiceRoute route = UsbSpeaker.voiceRoute(on, usbSong, music.usbDeviceId(), deviceId);
            /* 没放歌、歌暂停着的时候拔了卡，也关掉跟唱麦。要在换路之前，不然人声会漏到别的喇叭 */
            if (card.lost(route, on || usbSong, out(), deviceId)) {
                closeUsb();
                stopFollowing(CARD_GONE);
                host.notice(CARD_GONE);
                continue;
            }
            /* 拔卡后等播放线程处理，期间跟唱麦也不能短暂切回车内。 */
            boolean wide = route == UsbSpeaker.VoiceRoute.WAIT || music.wide();
            for (Mic m : mics) if (m.far != (m.song && wide)) synchronized (m) { m.far = m.song && wide; m.in.reset(); m.ms = 0; }
            /* 没放歌的时候给别的让路：有人在喊话，车外正放着声浪、场景音、点的句子。马上停，也不另开一路去打断它们 */
            boolean way = !on && !usbSong && (BallTalk.isLive() || Howl.get(app).outside() || ExtPlayer.get().busy());
            boolean skip = !out() || quick || way || route == UsbSpeaker.VoiceRoute.WAIT;
            /* 切路先丢掉旧路上还没送出的帧，USB 换卡也要重开。 */
            if (road != null && (skip || route != UsbSpeaker.VoiceRoute.ROAD)) {
                road.close(way || !wide || route != UsbSpeaker.VoiceRoute.ROAD);
                road = null;
            }
            if (usbOut != null && (skip || !route.keepUsb(usbOut.deviceId(), deviceId))) closeUsb();
            UsbSpeaker.Stream u = usbOut;
            int ul = u != null ? u.late() : -1;
            int late = quick ? music.lateness() : ul > 0 ? ul : road != null ? road.late() : 1200;
            if (turn % 5 == 0) for (Mic m : mics) if (m.far) m.ms += (m.age + m.road + m.in.depth() + late - m.ms) / (m.ms == 0 ? 1 : 4);
            if (skip) {
                due = 0;
                SystemClock.sleep(50);
                continue;
            }
            if (now - due > 500) due = now;
            due += ExtStream.BLK_MS;
            byte[] b = next();
            if (b == null) continue;
            boolean voice = LiveTalk.heard(b);
            /* 没放歌，唱多久没有尽头，手机又可能挨着喇叭绕成一圈：和一直开着的麦克风一样，响到头就关，要人再点一次 */
            String full = !on && !usbSong && voice && now > again ? (route == UsbSpeaker.VoiceRoute.USB ? Fuse.USB : Fuse.CAR).fullOpen(Fuse.now()) : "";
            if (full.length() > 0) {
                if (road != null) { road.close(true); road = null; }
                closeUsb();
                again = now + 5000;
                for (Mic m : mics) if (m.far) m.bye(full);
                host.warn(full);
                continue;
            }
            if (voice) {
                if (!on && !usbSong && now - sung > 1000) host.watch();
                sung = now;
            }
            if (route == UsbSpeaker.VoiceRoute.MIX) music.voice(b, voice, false);
            else if (route == UsbSpeaker.VoiceRoute.USB) {
                if (usbOut != null && now - sung > 10000) closeUsb();
                if (usbOut == null && voice && now > again) {
                    try { usbOut = new UsbSpeaker.Stream(dev, LiveTalk.SAMPLE_RATE, 140); }
                    catch (RuntimeException e) { Log.w(TAG, "USB 声卡打不开: " + e.getMessage()); again = now + 8000; host.notice("连不上 USB 声卡"); }
                }
                UsbSpeaker.Stream s = usbOut;
                if (s != null) {
                    usbSolo = !usbSong;
                    /* 没放歌时也记在保险丝上，响够一分钟就关 */
                    if (!usbSong && voice) usbVoice.ring(ExtStream.BLK_MS, Fuse.now());
                    s.write(b);
                }
            } else if (road != null) {
                if (now - sung > 10000 || !road.push(b, voice)) {
                    road.close(false);
                    if (road.bad) { again = now + 8000; host.notice("连不上车外喇叭"); }
                    road = null;
                }
            } else if (voice && now > again) (road = new Road()).push(b, true);
        }
        Road r = road;
        road = null;
        if (r != null) r.close(!music.wide() || music.claims() || music.usb() || UsbSpeaker.isUsbReady());
        closeUsb();
    }

    /** 没放歌的时候，往车外的一条路。接通要一会儿，先攒着，第一句不丢 */
    private static final class Road {
        private static final byte[] END = new byte[0];
        private final LinkedBlockingQueue<Object[]> q = new LinkedBlockingQueue<Object[]>();
        private volatile LiveTalk talk;
        private volatile boolean bad, drop;

        Road() { new Thread(new Runnable() { @Override public void run() { carry(); } }, "sing-far").start(); }

        boolean push(byte[] pcm, boolean voice) { if (q.size() < 200) q.offer(new Object[]{pcm, voice}); return !bad; }
        /** @param now 别的声音等着用喇叭，没放的不要了 */
        void close(boolean now) {
            if (now) { drop = true; q.clear(); }
            q.offer(new Object[]{END, false});
        }
        int late() { LiveTalk t = talk; int ms = t == null ? 0 : t.lateness(); return ms > 0 ? ms : 1200; }

        private void carry() {
            LiveTalk t = new LiveTalk(true, true);
            try {
                t.start();
                if (drop) return;
                t.rouse(ExtPlayer.get().humReady());
                talk = t;
                for (Object[] o; (o = q.take())[0] != END && !drop; ) t.push((byte[]) o[0], LiveTalk.SAMPLE_RATE, (Boolean) o[1]);
            } catch (Exception e) {
                Log.w(TAG, "往车外唱断了: " + e.getMessage());
                bad = true;
            } finally { t.stop(drop); }
        }
    }
}
