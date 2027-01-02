package com.car.talk;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Clean;
import com.car.talk.link.Log;
import com.car.talk.link.Mind;
import com.car.talk.link.Pair;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 手机连进来的入口。手机和车机在同一个局域网（车机热点、手机热点、家里的 Wi-Fi）时：
 *   UDP 18287  手机喊一声「谁是车外喊话」，这里应一声；
 *   TCP 18288  手机连上来。第一次要在车机上点允许，之后自动认，全程加密（见 shared/Wire、Pair）。
 *
 * 每台手机一条主连接：喊话的声音、改设置、状态变化都走它；传文件（{@link PhoneFiles}）、看摄像头（{@link PhoneEyes}）各开各的连接，互不拖累。
 * 同一时刻只有一台手机能控制，别的手机可以当 K 歌话筒（{@link Sing}）。只接同一网段的连接，移动网络那头连不进来。
 */
final class PhoneLink {
    private static final String TAG = "PhoneLink";
    /** 手机每 3 秒报一次平安，这么久没动静就当它走了 */
    private static final int QUIET_MS = 9000;

    private static PhoneLink I;
    static synchronized PhoneLink get(Context c) {
        if (I == null) I = new PhoneLink(c.getApplicationContext());
        return I;
    }

    /** 手机能用的接口。会开车里麦克风、会读车里文件、改车外连接参数的都不给 */
    private static final Set<String> OPEN = new HashSet<String>(Arrays.asList(
            "state", "setup", "shout_mode", "fx", "say", "play", "stop", "volume",
            "sound/delete", "sound/rename", "sound/builtins", "music", "music/play", "music/toggle",
            "music/step", "music/seek", "music/level", "music/again", "music/cut", "music/way", "music/key", "music/queue", "music/lyrics", "scene", "scene/set", "scene/test", "scene/learn", "scene/trial",
            "takes", "takes/save", "takes/drop", "listen", "voice", "settings", "hd", "diag", "bg", "bg/clear", "book", "mind", "cars", "auto", "sing", "rev", "morph", "quit", "deck"));
    /** 要好几秒的，另开线程，别挡住调音量 */
    private static final Set<String> SLOW = new HashSet<String>(Arrays.asList("sound/builtins", "diag", "mind", "cars", "auto", "morph", "quit", "deck"));

    private final Context app;
    private final SharedPreferences sp, book;
    private final String myId;
    private ServerSocket server;
    private DatagramSocket finder;
    private WifiManager.MulticastLock multicast;
    private final AtomicInteger open = new AtomicInteger();

    private volatile Session main;
    private volatile Ask ask;

    /** 有手机第一次连进来，等用户点 */
    private static final class Ask {
        final String id, name, code;
        volatile int say = 0;
        Ask(String id, String name, String code) { this.id = id; this.name = name; this.code = code; }
    }

    private PhoneLink(Context c) {
        app = c;
        sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        book = c.getSharedPreferences("cartalk_phones", Context.MODE_PRIVATE);
        String id = book.getString("car_id", "");
        if (id.length() == 0) book.edit().putString("car_id", id = Pair.hex(Pair.random(8))).apply();
        myId = id;
    }

    static boolean wanted(Context c) { return c.getSharedPreferences("cartalk", Context.MODE_PRIVATE).getBoolean("phone", true); }
    /** 配对过手机，值得一开机就等着 */
    static boolean known(Context c) { return wanted(c) && get(c).phones().length() > 0; }

    // ---------------------------------------------------------------- 开关

    /** 按设置打开或关掉 */
    synchronized void sync() {
        if (wanted(app)) start(); else stop();
    }

    private void start() {
        if (server != null) return;
        try {
            final ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(Wire.TCP));
            server = ss;
            new Thread(new Runnable() { @Override public void run() { accept(ss); } }, "phone-accept").start();
        } catch (IOException e) {
            Log.w(TAG, "手机连接打不开: " + e);
            return;
        }
        try {
            final DatagramSocket ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(Wire.UDP));
            finder = ds;
            new Thread(new Runnable() { @Override public void run() { answer(ds); } }, "phone-find").start();
            /* 车机连着别人的 Wi-Fi 时，不拿这把锁收不到广播 */
            WifiManager w = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            if (w != null) {
                multicast = w.createMulticastLock("cartalk");
                multicast.acquire();
            }
        } catch (Exception e) {
            Log.w(TAG, "手机找车的应答打不开（还能按地址连）: " + e);
        }
        Log.w(TAG, "等手机连进来");
    }

    private void stop() {
        if (server != null) try { server.close(); } catch (IOException ignore) { }
        server = null;
        if (finder != null) finder.close();
        finder = null;
        if (multicast != null && multicast.isHeld()) multicast.release();
        multicast = null;
        Session s = main;
        // 只关连接手机会当成临时掉线，常开麦还在录。
        if (s != null) s.bye("车机关闭了手机连接");
        cut("");
        PhoneEyes.drop("", "车机关闭了手机连接");
        Sing.get(app).stop("车机断开了连接");
    }

    // ---------------------------------------------------------------- 给界面用

    /** 设置页和状态里的「手机」 */
    JSONObject json() throws Exception {
        Session s = main;
        Ask a = ask;
        return new JSONObject().put("on", wanted(app)).put("peer", s == null ? "" : s.name).put("open", s != null && s.always)
                .put("ask", a == null || a.say != 0 ? JSONObject.NULL : new JSONObject().put("id", a.id + a.code).put("name", a.name).put("code", a.code));
    }

    /** 这台车机的编号 */
    String id() { return myId; }

    /** 手机现在是从车机的哪个地址连进来的，没连着就是空；上一次是哪个 */
    String via() { Session s = main; return s == null ? "" : s.wire.here(); }
    String lastVia() { return book.getString("via", ""); }

    /** 连着的手机叫什么，没连着就是空 */
    String peer() { Session s = main; return s == null ? "" : s.name; }

    JSONArray list() throws Exception {
        JSONArray r = new JSONArray(), a = phones();
        for (int i = 0; i < a.length(); i++) r.put(new JSONObject().put("id", a.getJSONObject(i).getString("id")).put("name", a.getJSONObject(i).getString("name")));
        return r;
    }

    void op(String op, String id) throws Exception {
        Ask a = ask;
        if ("allow".equals(op) && a != null) a.say = 1;
        else if ("deny".equals(op) && a != null) a.say = -1;
        else if ("kick".equals(op)) { Session s = main; if (s != null) disconnect(s.id, "车机断开了连接"); }
        else if ("forget".equals(op)) {
            JSONArray r = new JSONArray(), all = phones();
            for (int i = 0; i < all.length(); i++) if (!all.getJSONObject(i).getString("id").equals(id)) r.put(all.getJSONObject(i));
            Set<String> m = minds();
            m.remove(id);
            book.edit().putString("list", r.toString()).putStringSet("minds", m).apply();
            disconnect(id, "车机已移除这台手机，请重新配对");
        }
    }

    /** 话筒单独连，访客甚至没有主连接；传文件、看摄像头的也是单独一条。只关这台手机的，别的还能唱。 */
    private void disconnect(String id, String why) {
        Sing.get(app).op("drop", 0, id);
        cut(id);
        PhoneEyes.drop(id, why);
        Session s = main;
        if (s != null && s.id.equals(id)) s.bye(why);
    }

    /** 状态签名的一部分：手机来了走了、要不要点允许，变了界面就重拉 */
    int sig() {
        Session s = main;
        Ask a = ask;
        return (s == null ? 0 : System.identityHashCode(s) * 2 + (s.always ? 1 : 0)) + (a == null || a.say != 0 ? 0 : System.identityHashCode(a));
    }

    /** 手机那边也停下来，不然下一句又响了。@param why 为什么停；空 = 车机上点了停止 */
    void pause(String why) {
        Session s = main;
        if (s == null) return;
        try { s.event(new JSONObject().put("t", "stop").put("why", why).toString()); } catch (JSONException ignore) { }
    }

    /** 车机上点了「发到手机」：手机自己来取日志 */
    void logs() {
        Session s = main;
        if (s != null) s.event("{\"t\":\"logs\"}");
    }

    /** 车机上的提示，手机也看得到 */
    void note(String text, boolean warn) {
        Session s = main;
        if (s == null) return;
        try { s.event(new JSONObject().put("t", "note").put("text", text).put("warn", warn).toString()); } catch (Exception ignore) { }
    }

    // ---------------------------------------------------------------- AI 设置，和手机对一对

    /** 用户在车机上点过「也给手机用」的那几台 */
    private Set<String> minds() { return new HashSet<String>(book.getStringSet("minds", new HashSet<String>())); }

    /** 手机报上它那份是什么样（里面没有密钥）。点过给它用、之后这边又改了的，再送一份过去 */
    void meet(JSONObject card, Mind mind) throws JSONException {
        Session s = main;
        if (s == null || card == null) return;
        s.card = card;
        if (!minds().contains(s.id)) return;
        String what = mind.meet(card);
        if (what.equals("push")) s.event(new JSONObject().put("t", "mind").put("cfg", mind.whole()).toString());
        else if (what.equals("drop")) s.event(new JSONObject().put("t", "mind").put("drop", card.optString("by")).toString());
    }

    /** 车机上点了「也给手机用」。@return 手机还在不在 */
    boolean give(Mind mind) throws JSONException {
        Session s = main;
        JSONObject c = mind.whole();
        if (s == null || s.card == null || c == null) return false;
        Set<String> m = minds();
        m.add(s.id);
        book.edit().putStringSet("minds", m).apply();
        s.event(new JSONObject().put("t", "mind").put("cfg", c).put("force", true).toString());
        return true;
    }

    /** 「也给手机用」那一行：连着的手机叫什么、它有没有自己的、和这边是不是同一份。没连着、或者手机端太旧就是 null */
    JSONObject twin(Mind mind) throws JSONException {
        Session s = main;
        JSONObject c = s == null ? null : s.card;
        return c == null ? null : new JSONObject().put("name", s.name).put("has", c.optBoolean("on")).put("same", Mind.same(c, mind.card()));
    }

    // ---------------------------------------------------------------- 认识的手机

    private synchronized JSONArray phones() {
        try { return new JSONArray(book.getString("list", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    private synchronized void remember(Pair.Peer p) {
        try {
            JSONArray r = new JSONArray(), all = phones();
            r.put(new JSONObject().put("id", p.id).put("name", p.name).put("key", Pair.hex(p.token)));
            /* 最多记 8 台，最近配对的在前 */
            for (int i = 0; i < all.length() && r.length() < 8; i++) if (!all.getJSONObject(i).getString("id").equals(p.id)) r.put(all.getJSONObject(i));
            book.edit().putString("list", r.toString()).apply();
        } catch (Exception e) { Log.w(TAG, "记不住这台手机: " + e); }
    }

    private final Pair.Book known = new Pair.Book() {
        @Override public byte[] token(String id) {
            JSONArray a = phones();
            try {
                for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getString("id").equals(id)) return Pair.unhex(a.getJSONObject(i).getString("key"));
            } catch (Exception ignore) { }
            return null;
        }
        @Override public int show(String id, String name, String code) {
            Ask a = ask;
            if (a == null || !a.id.equals(id) || !a.code.equals(code)) {
                if (a != null && a.say == 0) return -1;          // 正在问另一台
                ask = new Ask(id, name, code);
                if (!BoardActivity.isForeground()) TalkHost.get(app).notice("「" + name + "」请求连接，请打开「鸣野」点「允许」");
                return 0;
            }
            return a.say;
        }
    };

    // ---------------------------------------------------------------- 连接

    private void accept(ServerSocket ss) {
        while (!ss.isClosed()) {
            final Socket s;
            try { s = ss.accept(); } catch (IOException e) { break; }
            if (!sameLan(s) || open.get() >= 10 + Sing.MOST) { try { s.close(); } catch (IOException ignore) { } continue; }
            open.incrementAndGet();
            new Thread(new Runnable() {
                @Override public void run() {
                    try { greet(new Wire(s)); }
                    catch (Exception e) { Log.w(TAG, "手机连接结束: " + e); }
                    finally { open.decrementAndGet(); try { s.close(); } catch (IOException ignore) { } }
                }
            }, "phone-link").start();
        }
    }

    /** 只接直接连在一起的：对方地址要落在本机某个网卡的网段里 */
    private static boolean sameLan(Socket s) {
        try {
            InetAddress peer = s.getInetAddress(), me = s.getLocalAddress();
            if (!(peer instanceof Inet4Address) || !(peer.isSiteLocalAddress() || peer.isLinkLocalAddress())) return peer.isLoopbackAddress();
            NetworkInterface n = NetworkInterface.getByInetAddress(me);
            if (n == null || n.isPointToPoint()) return false;
            byte[] a = peer.getAddress(), b = me.getAddress();
            for (InterfaceAddress x : n.getInterfaceAddresses()) {
                if (!x.getAddress().equals(me)) continue;
                int bits = x.getNetworkPrefixLength(), i = 0;
                while (i < bits && (a[i / 8] >> 7 - i % 8 & 1) == (b[i / 8] >> 7 - i % 8 & 1)) i++;
                return i >= bits;
            }
        } catch (Exception e) { Log.w(TAG, "看不出对方在哪个网段: " + e); }
        return false;
    }

    private void greet(Wire w) throws Exception {
        Pair.Peer p;
        try { p = Pair.car(w, myId, carName(), known); }
        finally { ask = null; }
        if (p.fresh) { remember(p); TalkHost.get(app).notice("「" + p.name + "」已连接"); }
        w.timeout(QUIET_MS);
        JSONObject first = new JSONObject(w.read().text());
        if ("file".equals(first.optString("open"))) { files(w, p.id); return; }
        if ("mic".equals(first.optString("open"))) { Sing.get(app).serve(w, p); return; }
        if ("eye".equals(first.optString("open"))) {
            // 摄像头只给正连着的那台手机看
            Session s = main;
            if (s != null && s.id.equals(p.id)) PhoneEyes.serve(CockpitLink.get(app).eyes, w, p.id, p.name);
            return;
        }

        Session old = main;
        if (old != null) {
            if (!old.id.equals(p.id)) {
                w.send(Wire.JSON, new JSONObject().put("t", "bye").put("why", "「" + old.name + "」已连接，请先断开那台手机").put("full", true).toString());      // full：不能控制，还能当 K 歌话筒
                return;
            }
            old.wire.close();           // 同一台手机断线重连，旧的那条不要了
        }
        Session s = new Session(w, p, first.optInt("v"));
        main = s;
        if (!w.here().equals(lastVia())) book.edit().putString("via", w.here()).apply();
        try { s.run(); }
        finally {
            if (main == s) main = null;
            s.over();
        }
    }

    /** 正开着的传文件的连接，各是哪台手机的 */
    private final Map<Wire, String> files = new HashMap<Wire, String>();

    private void files(Wire w, final String id) throws Exception {
        synchronized (files) { files.put(w, id); }
        try {
            /* 记上以后再看一眼：刚好在这之前被移除、整个关掉的，没有人会来断这一条 */
            if (known.token(id) != null && wanted(app)) PhoneFiles.serve(app, w, new PhoneDisk.Whose() { @Override public boolean here() { return linked(id); } });
        } finally { synchronized (files) { files.remove(w); } }
    }

    /** 断开这台手机传文件的连接，传到一半的不留。id 空的是全部 */
    private void cut(String id) {
        List<Wire> l = new ArrayList<Wire>();
        synchronized (files) { for (Map.Entry<Wire, String> e : files.entrySet()) if (id.isEmpty() || id.equals(e.getValue())) l.add(e.getKey()); }
        for (Wire w : l) w.close();
    }

    /** 正连着的是不是这台手机。它可能刚掉线，正在重连，等它一会儿 */
    private boolean linked(String id) {
        for (int i = 0; ; i++) {
            Session s = main;
            if (s != null) return s.id.equals(id);
            if (i == 15) return false;
            try { Thread.sleep(200); } catch (InterruptedException e) { return false; }
        }
    }

    private String carName() { return Cars.now(app).brief; }

    /** 手机来找车：告诉它我在这儿。只应同网段的，回答里没有别的信息 */
    private void answer(DatagramSocket ds) {
        byte[] b = new byte[256];
        while (!ds.isClosed()) {
            try {
                DatagramPacket p = new DatagramPacket(b, b.length);
                ds.receive(p);
                if (!new String(p.getData(), 0, p.getLength(), "UTF-8").startsWith("cartalk?") || !p.getAddress().isSiteLocalAddress()) continue;
                byte[] r = ("cartalk!" + new JSONObject().put("id", myId).put("name", carName()).put("port", Wire.TCP)).getBytes("UTF-8");
                ds.send(new DatagramPacket(r, r.length, p.getSocketAddress()));
            } catch (Exception e) {
                if (!ds.isClosed()) Log.w(TAG, "应答找车出错: " + e);
            }
        }
    }

    // ---------------------------------------------------------------- 主连接

    private final class Session {
        final Wire wire;
        final String id, name;
        /** 手机那边把麦克风设成常开 */
        volatile boolean always;
        /** 手机那份 AI 设置是什么样，1.8 起的手机端一连上就会报 */
        volatile JSONObject card;
        private volatile boolean dead;
        private volatile PhoneMic mic;
        private final ExecutorService calls = Executors.newSingleThreadExecutor();

        /** 手机端的版本号，1.9 以前的不报，是 0 */
        private final int version;

        Session(Wire w, Pair.Peer p, int v) { wire = w; id = p.id; name = p.name; version = v; }

        void run() throws Exception {
            Log.w(TAG, "手机连上了：" + Clean.name(name) + (version > 0 ? "，版本 " + version : ""));
            Log.did("手机", "连上了");
            wire.send(Wire.JSON, new JSONObject().put("t", "hi").put("car", carName()).put("version", AppVersion.NAME)
                    .put("android", Build.VERSION.SDK_INT).toString());
            new Thread(new Runnable() { @Override public void run() { watch(); } }, "phone-watch").start();
            while (true) {
                Wire.Msg m = wire.read();
                if (m.type == Wire.AUDIO) {
                    PhoneMic x = mic;
                    if (x != null) x.push(m.data);
                } else if (m.type == Wire.JSON) {
                    JSONObject o = new JSONObject(m.text());
                    String t = o.optString("t");
                    if ("call".equals(t)) call(o);
                    else if ("talk".equals(t)) talk(o);
                    else if ("gap".equals(t)) { PhoneMic x = mic; if (x != null) x.pause(); }
                    else if ("always".equals(t)) always = o.optBoolean("on");
                    else if ("ping".equals(t)) event("{\"t\":\"pong\"}");        // 手机靠它知道车机还在
                }
            }
        }

        /** 手机界面调的接口，和车机界面用的是同一套，只开放一部分 */
        private void call(JSONObject o) {
            final int no = o.optInt("id");
            final String path = o.optString("path");
            final JSONObject body = o.optJSONObject("body");
            Runnable r = new Runnable() {
                @Override public void run() {
                    JSONObject b = body == null ? new JSONObject() : body;
                    /* 别处可能已经卡死了，退出不从那里绕 */
                    JSONObject d = "quit".equals(path) ? Rescue.ask(app, b) : "deck".equals(path) ? PhoneDeck.ask(CockpitLink.get(app).hand, b) : OPEN.contains(path) ? TalkHost.get(app).rpc("/api/" + path, b)
                            : TalkHost.errObj("手机上不能用这个功能");
                    if (version == 0) Scenes.old(d.optJSONObject("scene"));
                    try { event(new JSONObject().put("t", "res").put("id", no).put("data", d).toString()); }
                    catch (Exception e) { Log.w(TAG, "回不了手机: " + e); }
                }
            };
            if (SLOW.contains(path)) new Thread(r, "phone-slow").start();
            else calls.execute(r);
        }

        /** 手机开始说、说完了 */
        private void talk(JSONObject o) {
            if (!o.optBoolean("on")) {
                PhoneMic m = mic;
                mic = null;
                if (m != null) BallTalk.endPhone(m, o.optBoolean("drop"));
                return;
            }
            final PhoneMic x = new PhoneMic();
            final int n = o.optInt("n");
            mic = x;            // 先占住：没开成、一开就停的，下面会还回来
            String why = TalkHost.get(app).phoneTalk(o.optString("kind"), o.optBoolean("defer"), x, new BallTalk.Listener() {
                @Override public void onTalkState(boolean on, String msg) {
                    if (on) return;
                    if (mic == x) mic = null;
                    said(n, msg);
                }
            });
            if (why != null) { mic = null; said(n, why); }
        }

        /** 第 n 场结束了；why 不为空 = 没开成，或者中途出错 */
        private void said(int n, String why) {
            try { event(new JSONObject().put("t", "talk").put("on", false).put("n", n).put("why", why).toString()); }
            catch (Exception ignore) { }
        }

        /** 车里的状态一变就告诉手机，手机再来拉完整的。记忆库、AI 设置变了也说一声，手机好来对一对 */
        private void watch() {
            String last = "";
            TalkHost h = TalkHost.get(app);
            int known = Scenes.get(app).book().rev();
            long mind = h.mindAt();
            while (!dead) {
                if (known != Scenes.get(app).book().rev()) { known = Scenes.get(app).book().rev(); event("{\"t\":\"book\"}"); }
                if (mind != h.mindAt()) { mind = h.mindAt(); event("{\"t\":\"mind\"}"); }
                boolean busy = ExtPlayer.get().current() != null || Morph.busy(), own = h.micBusy(), song = h.songOn();
                String now = h.sig() + (busy ? "b" : "") + (own ? "o" : "") + (song ? "s" : "");
                if (!now.equals(last)) {
                    last = now;
                    event("{\"t\":\"sig\",\"busy\":" + busy + ",\"own\":" + own + ",\"air\":" + h.phoneOnAir() + ",\"song\":" + song + "}");
                }
                try { Thread.sleep(80); } catch (InterruptedException e) { return; }
            }
        }

        void event(String json) {
            if (dead) return;
            try { wire.send(Wire.JSON, json); }
            catch (IOException e) { wire.close(); }
        }

        void bye(String why) {
            try { event(new JSONObject().put("t", "bye").put("why", why).toString()); } catch (Exception ignore) { }
            wire.close();
        }

        void over() {
            dead = true;
            calls.shutdown();
            PhoneMic m = mic;
            mic = null;
            if (m != null) BallTalk.endPhone(m, false);
            Log.w(TAG, "手机断开了：" + Clean.name(name));
            Log.did("手机", "断开了");
        }
    }
}
