package com.car.talk.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.provider.Settings;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Log;
import com.car.talk.link.Pair;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 和车机的主连接：找车、第一次配对、断了自己重连，之后喊话的声音、改设置、状态变化都走它。
 * 传文件另开连接，见 {@link Files}。协议的另一头是车机端的 PhoneLink.java。
 */
final class CarLink {
    private static final String TAG = "CarLink";

    /** 有事告诉界面和喊话那边 */
    interface Ear {
        void changed();
        void toast(String text);
        /** 要当心的事，比一般的提示醒目 */
        void warn(String text);
        /** 车机那边第 n 场结束了，或者没开成。-1 = 连接断了 */
        void talkOver(int n, String why);
        /** 车机要手机停下来。why = 为什么，要告诉用户的；空 = 有人在车机上点了停止 */
        void stopAll(String why);
        /** 主动断开或移除配对，独立的 K 歌话筒也要关 */
        void disconnected(String why);
        /** 车机上点了「发到手机」，要这边来取日志 */
        void logs();
        /** 车机那边的信号记忆库变了 */
        void book();
        /** 车机那边的 AI 设置变了，或者送了一份过来，见 Twin.told */
        void mind(JSONObject o);
    }
    interface Reply { void on(JSONObject data); }

    /** 没在连 / 正在找 / 没找到 / 找到了等用户选 / 正在连 / 等车机上点允许 / 连上了 / 别的手机占着，只能当 K 歌话筒 */
    static final String OFF = "off", FIND = "find", NONE = "none", PICK = "pick", JOIN = "join", PAIR = "pair", ON = "on", GUEST = "guest";

    private final Context app;
    private final SharedPreferences sp;
    private final Ear ear;
    private final String myId;

    volatile String phase = OFF, why = "", code = "", carName = "";
    /** 车机端是哪一版。没连着时是上次连着时的 */
    volatile String version;
    /** 正在连、连着的那台 */
    volatile Finder.Car car;
    volatile List<Finder.Car> found = new ArrayList<Finder.Car>();
    /** 车外正在放一段声音 / 车里的麦克风在用 / 手机说的话车外已经响了 / 车外在放歌 */
    volatile boolean busy, own, air, song;
    private volatile long airEnd, busyEnd;

    private boolean want;
    private int gen;
    private volatile Finder.Car chosen;
    /** 等车机点允许的时候，手机这边不等了 */
    private volatile boolean quit;
    private final Object kick = new Object();
    private boolean kicked;
    private volatile Line line;

    CarLink(Context c, Ear ear) {
        app = c;
        this.ear = ear;
        sp = c.getSharedPreferences("phone", Context.MODE_PRIVATE);
        String id = sp.getString("my_id", "");
        if (id.length() == 0) sp.edit().putString("my_id", id = Pair.hex(Pair.random(8))).apply();
        myId = id;
        version = sp.getString("car_version", "");
        watchWifi();
    }

    // ---------------------------------------------------------------- 开关

    synchronized void open() {
        if (want) { nudge(); return; }
        want = true;
        final int my = ++gen;
        new Thread(new Runnable() { @Override public void run() { work(my); } }, "car-link").start();
    }

    synchronized void close() {
        want = false;
        gen++;
        chosen = null;
        Line l = line;
        if (l != null) l.wire.close();
        nudge();
        phase(OFF, "");
    }

    /** 马上再找一次 */
    void again() {
        why = "";
        synchronized (this) { if (!want) { open(); return; } }
        nudge();
    }

    /** 用户点了某一台，或者自己填了地址 */
    void join(Finder.Car c) {
        why = "";
        quit = false;
        chosen = c;
        Line l = line;
        if (l != null) l.wire.close();
        again();
    }

    void cancelPair() { quit = true; }

    private void nudge() { synchronized (kick) { kicked = true; kick.notifyAll(); } }
    private void rest(long ms) {
        synchronized (kick) {
            if (!kicked) try { kick.wait(ms); } catch (InterruptedException ignore) { }
            kicked = false;
        }
    }
    private synchronized boolean live(int my) { return want && my == gen; }

    private void phase(String p, String reason) {
        if (!p.equals(phase)) {
            Log.i(TAG, "连接：" + phase + " → " + p + (reason == null || reason.length() == 0 ? "" : "，" + reason));
            Log.did("手机", "连接：" + p + (reason == null || reason.length() == 0 ? "" : "，" + reason));
        }
        phase = p;
        if (reason != null) why = reason;
        ear.changed();
    }

    /** 一连上 Wi-Fi 就找车，不等下一轮 */
    private void watchWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            /* 车机热点常常上不了网，所以不要求能上网 */
            cm.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { if (!ON.equals(phase)) nudge(); }
            });
        } catch (Exception e) { Log.w(TAG, "听不到网络变化: " + e); }
    }

    // ---------------------------------------------------------------- 找车、连车

    private void work(int my) {
        int fails = 0;
        while (live(my)) {
            Finder.Car c = chosen;
            if (c == null) {
                if (!PICK.equals(phase)) phase(FIND, null);      // 找到的车还列着，再找一遍时「连接」按钮别闪没了
                final List<Finder.Car> now = new ArrayList<Finder.Car>();
                List<Finder.Car> all = Finder.search(app, cars(), new Finder.Found() {
                    @Override public void on(Finder.Car x) { Log.i(TAG, "找到 " + x.host + " " + x.name); }
                });
                if (!live(my)) return;
                for (Finder.Car x : all) { now.add(x); if (x.known && c == null) c = x; }
                found = now;
                if (chosen != null) continue;
                if (c == null) {
                    phase(now.isEmpty() ? NONE : PICK, null);
                    rest(now.isEmpty() ? 4000 : 8000);
                    continue;
                }
            }
            boolean picked = c == chosen;
            try {
                run(c, my, picked);
                fails = 0;
                if (live(my)) why = "";
            } catch (Pair.Refused e) {
                chosen = null;
                if (!live(my)) return;
                if (!picked && Pair.NEW.equals(e.getMessage())) {
                    /* 车机清过数据，或者点了「不再允许」 */
                    forget(c.id);
                    c.known = false;
                    found = java.util.Collections.singletonList(c);
                    phase(PICK, "配对已失效，请重新连接");
                } else {
                    phase(NONE, quit ? "" : e.getMessage());
                }
                rest(15000);
                continue;
            } catch (Exception e) {
                Log.w(TAG, "连接断了: " + e);
                if (!live(my)) return;
                boolean was = ON.equals(phase);
                if (picked && !was) {
                    chosen = null;
                    ear.toast("连不上 " + c.host);
                    phase(NONE, "连不上 " + c.host);
                    rest(4000);
                    continue;
                }
                fails = was ? 0 : fails + 1;
                phase(FIND, was ? "连接断开，正在重连" : null);
            }
            if (live(my)) rest(Math.min(4000, fails * 1000 + 200));
        }
    }

    private String myName() {
        String n = null;
        try { n = Settings.Global.getString(app.getContentResolver(), "device_name"); } catch (Exception ignore) { }
        return n == null || n.trim().length() == 0 ? Build.MODEL : n.trim();
    }

    /** 开一条到这台车的连接并认人。第一次见面要在车机上点允许 */
    private Wire greet(Finder.Car c, final boolean mayPair) throws IOException {
        Socket s = Finder.dial(app, c.host, c.port, 4000);
        Wire w = new Wire(s);
        try {
            Pair.Peer p = Pair.phone(w, myId, myName(), new Pair.Book() {
                @Override public byte[] token(String id) { return key(id); }
                @Override public int show(String id, String name, String n) {
                    if (!mayPair) return -1;            // 不认识的车不自己配对，等用户点
                    if (n.length() > 0 && !n.equals(code)) { code = n; carName = name; phase(PAIR, ""); }
                    return want && !quit ? 0 : -1;
                }
            });
            remember(p, c);
            c.id = p.id;
            c.name = p.name;
            c.known = true;
            return w;
        } catch (IOException e) {
            w.close();
            throw e;
        } finally { code = ""; }
    }

    /** 另开一条连接：file 传文件，mic 当 K 歌话筒 */
    Wire second(String what) throws IOException {
        Finder.Car c = car;
        if (c == null || !ON.equals(phase) && !(GUEST.equals(phase) && "mic".equals(what))) throw new IOException("没连上车机");
        Wire w = greet(c, false);
        w.send(Wire.JSON, "{\"open\":\"" + what + "\"}");
        return w;
    }

    private void run(Finder.Car c, int my, boolean picked) throws IOException, JSONException {
        phase(JOIN, null);
        Wire w = greet(c, picked);
        chosen = null;
        Line l = new Line(w);
        try {
            w.send(Wire.JSON, "{\"open\":\"main\",\"v\":" + AppVersion.CODE + "}");
            w.timeout(9000);
            car = c;
            carName = c.name;
            if (!live(my)) return;
            line = l;
            l.start();
            l.listen();
        } finally {
            line = null;
            l.over();
            w.close();
            busy = own = air = song = false;
            ear.talkOver(-1, "");
            ear.changed();
        }
    }

    // ---------------------------------------------------------------- 认识的车

    private synchronized JSONArray book() {
        try { return new JSONArray(sp.getString("cars", "[]")); } catch (JSONException e) { return new JSONArray(); }
    }
    private byte[] key(String id) {
        JSONArray a = book();
        try { for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getString("id").equals(id)) return Pair.unhex(a.getJSONObject(i).getString("key")); }
        catch (Exception ignore) { }
        return null;
    }
    private synchronized void remember(Pair.Peer p, Finder.Car c) {
        try {
            JSONArray r = new JSONArray(), a = book();
            r.put(new JSONObject().put("id", p.id).put("name", p.name).put("key", Pair.hex(p.token)).put("host", c.host).put("port", c.port));
            for (int i = 0; i < a.length() && i < 7; i++) if (!a.getJSONObject(i).getString("id").equals(p.id)) r.put(a.getJSONObject(i));
            sp.edit().putString("cars", r.toString()).apply();
        } catch (JSONException e) { Log.w(TAG, "记不住这台车: " + e); }
    }
    List<Finder.Car> cars() {
        List<Finder.Car> r = new ArrayList<Finder.Car>();
        JSONArray a = book();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            Finder.Car c = new Finder.Car();
            c.id = o.optString("id");
            c.name = o.optString("name");
            c.host = o.optString("host");
            c.port = o.optInt("port", Wire.TCP);
            c.known = true;
            r.add(c);
        }
        return r;
    }
    synchronized void forget(String id) {
        JSONArray r = new JSONArray(), a = book();
        for (int i = 0; i < a.length(); i++) if (!a.optJSONObject(i).optString("id").equals(id)) r.put(a.optJSONObject(i));
        sp.edit().putString("cars", r.toString()).apply();
        Finder.Car c = car;
        Line l = line;
        if (c != null && c.id.equals(id)) {
            if (l != null) l.wire.close();
            if (GUEST.equals(phase)) phase(NONE, "配对已失效，请重新连接");
            ear.disconnected("配对已失效，请重新连接");
        }
    }

    // ---------------------------------------------------------------- 给别处用

    boolean on() { return line != null && ON.equals(phase); }
    /** 这台手机的编号 */
    String id() { return myId; }

    /** 车外的声音可能还在往车里传：正在响，或者两秒内刚停 */
    boolean echo() { return air || busy || System.currentTimeMillis() - Math.max(airEnd, busyEnd) < 2000; }
    /** 车外在放别的，或者车里的人在说：手机先别听 */
    boolean deaf() { return busy || own || System.currentTimeMillis() - busyEnd < 400; }

    /** 调车机的接口，结果在别的线程回来 */
    void call(String path, JSONObject body, Reply r) {
        Line l = line;
        if (l == null) { r.on(err("没连上车机")); return; }
        l.call(path, body, r);
    }
    boolean send(JSONObject o) {
        Line l = line;
        return l != null && l.out.offer(new Out(Wire.JSON, o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    /** 声音。网络卡住攒了两秒还没发出去的就不要了，不然会越拖越晚 */
    boolean voice(byte[] pcm) {
        Line l = line;
        if (l == null || pcm.length == 0) return l != null;
        if (l.out.size() > 100) return false;
        return l.out.offer(new Out(Wire.AUDIO, pcm));
    }

    static JSONObject err(String text) {
        try { return new JSONObject().put("ok", false).put("error", text); } catch (JSONException e) { return new JSONObject(); }
    }

    private static final class Out {
        final int type; final byte[] data;
        Out(int type, byte[] data) { this.type = type; this.data = data; }
    }

    /** 一条连着的主连接 */
    private final class Line {
        final Wire wire;
        final LinkedBlockingQueue<Out> out = new LinkedBlockingQueue<Out>();
        private final Map<Integer, Reply> waiting = new HashMap<Integer, Reply>();
        private int no;
        private volatile boolean dead;

        Line(Wire w) { wire = w; }

        void start() {
            new Thread(new Runnable() { @Override public void run() {
                long ping = 0;
                try {
                    while (!dead) {
                        Out o = out.poll(1, TimeUnit.SECONDS);
                        if (o != null) wire.send(o.type, o.data, o.data.length);
                        long now = System.currentTimeMillis();
                        if (now - ping > 3000) { ping = now; wire.send(Wire.JSON, "{\"t\":\"ping\"}"); }
                    }
                } catch (Exception e) { wire.close(); }
            } }, "car-send").start();
        }

        void listen() throws IOException, JSONException {
            while (true) {
                Wire.Msg m = wire.read();
                if (m.type != Wire.JSON) continue;
                JSONObject o = new JSONObject(m.text());
                String t = o.optString("t");
                if ("res".equals(t)) {
                    Reply r;
                    synchronized (waiting) { r = waiting.remove(o.optInt("id")); }
                    if (r != null) r.on(o.optJSONObject("data"));
                } else if ("hi".equals(t)) {
                    version = o.optString("version");
                    sp.edit().putString("car_version", version).apply();
                    Log.i(TAG, "连上了 " + carName + "，车机端 " + version);
                    phase(ON, "");
                } else if ("sig".equals(t)) {
                    long now = System.currentTimeMillis();
                    boolean b = o.optBoolean("busy"), a = o.optBoolean("air");
                    if (busy && !b) busyEnd = now;
                    if (air && !a) airEnd = now;
                    busy = b;
                    air = a;
                    own = o.optBoolean("own");
                    song = o.optBoolean("song");
                    ear.changed();
                } else if ("talk".equals(t)) {
                    if (!o.optBoolean("on")) ear.talkOver(o.optInt("n"), o.optString("why"));
                } else if ("stop".equals(t)) {
                    ear.stopAll(o.optString("why"));
                } else if ("logs".equals(t)) {
                    ear.logs();
                } else if ("book".equals(t)) {
                    ear.book();
                } else if ("mind".equals(t)) {
                    ear.mind(o);
                } else if ("note".equals(t)) {
                    if (o.optBoolean("warn")) ear.warn(o.optString("text")); else ear.toast(o.optString("text"));
                } else if ("bye".equals(t)) {
                    synchronized (CarLink.this) { want = false; gen++; }        // 车机不要这条连接了，别再自己连回去
                    boolean guest = o.optBoolean("full");
                    phase(guest ? GUEST : NONE, o.optString("why"));
                    if (guest) ear.stopAll(why);      // 主连接被别的手机占着，仍能当话筒
                    else ear.disconnected(why);
                    return;
                }
            }
        }

        void call(String path, JSONObject body, final Reply r) {
            final int id;
            synchronized (waiting) { waiting.put(id = ++no, r); }
            try {
                byte[] b = new JSONObject().put("t", "call").put("id", id).put("path", path).put("body", body).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                out.offer(new Out(Wire.JSON, b));
            } catch (JSONException e) { synchronized (waiting) { waiting.remove(id); } r.on(err("发送失败")); return; }
            if (dead) over();
        }

        void over() {
            dead = true;
            List<Reply> all;
            synchronized (waiting) { all = new ArrayList<Reply>(waiting.values()); waiting.clear(); }
            for (Reply r : all) r.on(err("和车机的连接断开了"));
        }
    }
}
