package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.theme.Looks;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 手机上的那一页，和车上的中控页是同一张网页。连着车机时，要办的事转给车机；
 * 没连时由手机里自己的一份核心来办，改了哪几样记下来，连上以后问一声再送过去。
 * 这里不碰安卓，电脑上也能跑，测试和仿真器用的就是它。
 */
public final class Pocket {
    /** 手机这边的事 */
    public interface Host {
        /** 连着的车机。没连、断了都是 null */
        CarClient car();
        /** 页面最上面那一条要说的：name 车的名字，text 一句话 */
        Map<String, Object> link();
        /** 只有手机才管的事：打开另一页、更新、上报日志。不归它管的返回 null */
        Object act(String act, Map<String, Object> m) throws Exception;
        /** 手机自己的状况，盖在车机报来的上面 */
        Map<String, Object> facts();
    }

    /** 一样东西的内容。total 是整个有多大，不知道就是 -1 */
    public static final class Got {
        public final InputStream in;
        public final String type;
        public final long from, total;
        Got(InputStream in, String type, long from, long total) { this.in = in; this.type = type; this.from = from; this.total = total; }
    }

    private static final String LATER = "unsent", SET = "set", LAYOUT = "layouts", MEDIA = "media";
    /** 这几样不是人改的，不用送 */
    private static final List<String> AUTO = Arrays.asList("mediaVer", "demo", "mapOk", "mapNone", "mapMessage", "mediaList", "bench", "spec");
    private static final int CHUNK = 192 * 1024;

    public final Cockpit home;
    private final Host host;
    private final PageApi api;
    /** 这个车机的应用太旧，没有给手机用的页面接口 */
    private volatile CarClient old;
    private volatile Map<String, Object> sending;
    private String copied = "";

    public Pocket(Cockpit home, Host host) {
        this.home = home;
        this.host = host;
        api = new PageApi(home);
        final Garage g = new Garage(home);
        api.extra(new PageApi.Extra() { @Override public Object act(String act, Map<String, Object> m) throws Exception { return g.act(act, m); } });
        // 没有车就没有数据，画面上放演示的
        home.scene("drive");
        home.demo(true);
    }

    /** 能一起改画面的车机。没连，或者那边太旧，都是 null */
    private CarClient car() {
        CarClient c = host.car();
        return c == old ? null : c;
    }

    // ------------------------------------------------------------ 办事

    /** 页面的一句话。在后台线程上调用，不抛异常 */
    public String call(String json) {
        try {
            Map<String, Object> m = Json.parseObj(json);
            String act = Json.str(m, "act", "");
            Object mine = act.equals("looks") ? Looks.all() : act.equals(LATER) ? later(Json.str(m, "do", "")) : host.act(act, m);
            if (mine != null) return Json.write(mine);
            CarClient c = car();
            if (act.equals("state")) return Json.write(state(c, json));
            // 使用声明、使用引导看没看过，手机记手机的
            if (act.equals("noticed") || act.equals("guided")) return api.call(json);
            if (c != null) return c.text("/api/page", json, 15000);
            String r = api.call(json);
            note(act, m, Json.parseObj(r));
            return r;
        } catch (CarClient.ApiError e) {
            Map<String, Object> x = Json.map("error", e.getMessage());
            if (e.body != null) x.putAll(e.body);
            return Json.write(x);
        } catch (IOException e) {
            return Json.write(Json.map("error", "车机没有回应，再试一次"));
        } catch (Exception e) {
            return Json.write(Json.map("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private Map<String, Object> state(CarClient c, String json) throws Exception {
        Map<String, Object> s = null;
        if (c != null) try {
            s = Json.parseObj(c.text("/api/page", json, 6000));
            copy(c, s);
        } catch (CarClient.ApiError e) {
            if (e.code != 404) throw e;
            old = c;
        } catch (IOException e) { /* 断了的这一两秒先看手机里的，外面自己会重连 */ }
        boolean on = s != null;
        if (!on) s = Json.parseObj(api.call(json));
        Map<String, Object> link = new LinkedHashMap<String, Object>(host.link());
        link.put("on", on);
        if (!on && old != null && old == host.car()) link.put("old", true);
        else if (!on && c != null) link.put("text", "正在重连");
        s.put("link", link);
        if (on) {
            String v = home.pf.version();
            s.put("version", v);
            s.put("notice", !v.equals(home.prefs.str("noticed", "")));
            s.put("guided", home.prefs.bool("guided", false));
        }
        s.putAll(host.facts());
        List<Object> l = unsentNames();
        if (!l.isEmpty()) s.put(LATER, l);
        if (sending != null) s.put("sending", sending);
        return s;
    }

    // ------------------------------------------------------------ 没连时改的，先记下

    private Map<String, Object> unsent() { return Json.obj(home.prefs.raw(LATER)); }

    private synchronized void keep(String kind, Collection<String> add, Collection<String> drop) {
        Map<String, Object> m = new LinkedHashMap<String, Object>(unsent());
        Set<Object> l = new LinkedHashSet<Object>(Json.arr(m.get(kind)));
        l.addAll(add);
        l.removeAll(drop);
        if (l.isEmpty()) m.remove(kind); else m.put(kind, new ArrayList<Object>(l));
        home.prefs.set(LATER, m.isEmpty() ? null : m);
    }

    private static final List<String> NONE = java.util.Collections.<String>emptyList();

    private void note(String act, Map<String, Object> m, Map<String, Object> r) {
        if (r.containsKey("error")) return;
        if (act.equals("web")) {
            List<String> l = new ArrayList<String>(Json.obj(m.get("set")).keySet());
            l.removeAll(AUTO);
            keep(SET, l, NONE);
        } else if (act.equals("save") && Json.bool(m, "last", false) && Json.str(m, "kind", "").equals("media")) keep(MEDIA, Arrays.asList(Json.str(m, "name", "")), NONE);
        else if (act.equals("mediaDrop")) keep(MEDIA, NONE, Arrays.asList(Json.str(m, "name", "")));
        else if (act.equals("layoutSave")) for (Object o : home.layouts()) { if (Json.str(m, "name", "").trim().equals(Json.obj(o).get("name"))) keep(LAYOUT, Arrays.asList(Json.str(Json.obj(o), "id", "")), NONE); }
        else if (act.equals("layoutDrop")) keep(LAYOUT, NONE, Arrays.asList(Json.str(m, "id", "")));
    }

    /** 改了哪几样，给人看的 */
    private List<Object> unsentNames() {
        Map<String, Object> m = unsent();
        Set<Object> l = new LinkedHashSet<Object>();
        for (Object k : Json.arr(m.get(SET))) l.add(name(String.valueOf(k)));
        if (m.containsKey(LAYOUT)) l.add(Json.arr(m.get(LAYOUT)).size() + " 个模板");
        if (m.containsKey(MEDIA)) l.add(Json.arr(m.get(MEDIA)).size() + " 个图片或视频");
        return new ArrayList<Object>(l);
    }

    private static String name(String k) {
        return k.startsWith("hud") ? "HUD" : k.startsWith("wrap") || k.equals("paint") ? "车衣和颜色" : k.equals("car") ? "车型" : k.startsWith("photo") ? "自选背景" : k.startsWith("media") ? "图片和视频" : "仪表";
    }

    private Map<String, Object> later(String what) throws Exception {
        final CarClient c = car();
        if (what.equals("drop")) { home.prefs.set(LATER, null); copied = ""; }
        else if (what.equals("send")) {
            if (c == null) throw new IOException("没有连车机");
            if (sending == null) {
                sending = Json.map("text", "正在送到车上", "pct", 0);
                Thread t = new Thread(new Runnable() { @Override public void run() { send(c); } }, "pocket-send");
                t.setDaemon(true);
                t.start();
            }
        }
        return Json.map("ok", true);
    }

    // ------------------------------------------------------------ 送到车上

    private void send(CarClient c) {
        String bad = "";
        try {
            Map<String, Object> m = unsent(), web = home.web();
            List<Object> keys = Json.arr(m.get(SET)), media = Json.arr(m.get(MEDIA));
            // 先送文件再改设置，不然车上先看到一张没有的图
            for (String k : new String[]{"photo", "wrap"}) {
                File f = PageFiles.find(home.pf.dir(), "/" + k);
                if (keys.contains(k) && f != null && !Json.str(web, k, "").isEmpty()) picture(c, k, source(f));
            }
            for (int i = 0; i < media.size(); i++) media(c, String.valueOf(media.get(i)), i, media.size());
            for (Object o : home.layouts()) {
                Map<String, Object> q = Json.obj(o);
                if (!Json.arr(m.get(LAYOUT)).contains(q.get("id"))) continue;
                ask(c, Json.map("act", "layoutSave", "screen", q.get("screen"), "name", q.get("name"), "layout", q.get("layout")));
                keep(LAYOUT, NONE, Arrays.asList(String.valueOf(q.get("id"))));
            }
            Map<String, Object> set = new LinkedHashMap<String, Object>();
            for (Object k : keys) set.put(String.valueOf(k), web.get(String.valueOf(k)));
            // 车衣的图片一换，内置车衣就算没选，所以选了内置的要一起说
            if (set.containsKey("wrap")) set.put("wrapSkin", web.get("wrapSkin"));
            if (!set.isEmpty()) ask(c, Json.map("act", "web", "set", set));
            home.prefs.set(LATER, null);
            copied = "";
        } catch (IOException e) {
            bad = e instanceof CarClient.ApiError ? e.getMessage() : "送到一半断了，连上再送";
        } catch (RuntimeException e) { bad = "没有送成"; }
        sending = bad.isEmpty() ? null : Json.map("text", bad, "bad", true);
        if (bad.isEmpty()) return;
        try { Thread.sleep(6000); } catch (InterruptedException e) { return; }
        sending = null;
    }

    private static Map<String, Object> ask(CarClient c, Map<String, Object> m) throws IOException {
        Map<String, Object> r;
        try { r = Json.parseObj(c.text("/api/page", Json.write(m), 15000)); } catch (Json.ParseError e) { throw new IOException(e); }
        if (r.containsKey("error")) throw new CarClient.ApiError(400, Json.str(r, "error", ""), r);
        return r;
    }

    private static CarClient.Source source(final File f) {
        return new CarClient.Source() {
            @Override public String name() { return f.getName(); }
            @Override public long size() { return f.length(); }
            @Override public InputStream open() throws IOException { return new FileInputStream(f); }
        };
    }

    private static void picture(CarClient c, String kind, CarClient.Source f) throws IOException {
        long all = f.size();
        InputStream in = f.open();
        try {
            byte[] b = new byte[CHUNK];
            for (long at = 0; at < all; ) {
                int n = 0;
                for (int k; n < b.length && (k = in.read(b, n, b.length - n)) > 0; ) n += k;
                if (n == 0) throw new IOException("文件变短了");
                ask(c, Json.map("act", "save", "kind", kind, "at", at, "last", at + n >= all, "data", base64(b, n)));
                at += n;
            }
        } finally { in.close(); }
    }

    private void media(CarClient c, String name, final int i, final int n) throws IOException {
        File f = PageFiles.find(home.pf.dir(), "/media/" + name);
        if (f != null) try {
            c.upload("media", name, source(f), false, new CarClient.Progress() {
                @Override public void at(long done, long total) { sending = Json.map("text", "正在送 " + (i + 1) + " / " + n, "pct", total > 0 ? done * 100 / total : 0); }
                @Override public boolean cancelled() { return false; }
            });
        } catch (CarClient.ApiError e) { if (!Json.bool(e.body, "exists", false)) throw e; }
        keep(MEDIA, NONE, Arrays.asList(name));
    }

    /** 核心不能用安卓 8 才有的 java.util.Base64 */
    static String base64(byte[] b, int n) {
        String t = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder s = new StringBuilder(n * 4 / 3 + 4);
        for (int i = 0; i < n; i += 3) {
            int v = (b[i] & 255) << 16 | (i + 1 < n ? (b[i + 1] & 255) << 8 : 0) | (i + 2 < n ? b[i + 2] & 255 : 0);
            s.append(t.charAt(v >> 18)).append(t.charAt(v >> 12 & 63)).append(i + 1 < n ? t.charAt(v >> 6 & 63) : '=').append(i + 2 < n ? t.charAt(v & 63) : '=');
        }
        return s.toString();
    }

    // ------------------------------------------------------------ 连着时把车上的抄一份，断开以后接着看、接着改

    private void copy(final CarClient c, Map<String, Object> s) {
        if (!unsent().isEmpty() || sending != null) return;
        final Map<String, Object> set = new LinkedHashMap<String, Object>(Json.obj(s.get("set")));
        for (String k : AUTO) set.remove(k);
        List<Object> l = Json.arr(s.get("layouts"));
        String now = Json.write(Arrays.asList(set, l));
        if (now.equals(copied) || set.isEmpty()) return;
        Map<String, Object> was = home.web();
        for (final String k : new String[]{"photo", "wrap"}) {
            final String v = Json.str(set, k, "");
            if (v.isEmpty() || v.equals(Json.str(was, k, "")) && PageFiles.find(home.pf.dir(), "/" + k) != null) continue;
            // 图片没抄下来就不算抄过，下一秒再来
            if (!fetch(c, k)) return;
        }
        copied = now;
        home.web(set);
        home.prefs.set("layouts", l.isEmpty() ? null : l);
    }

    private boolean fetch(CarClient c, String kind) {
        File f = new File(Garage.dir(home), kind), part = new File(f.getPath() + ".part");
        try {
            InputStream in = c.part("/api/res?at=/" + kind, 0).in;
            try {
                if (!f.getParentFile().isDirectory() && !f.getParentFile().mkdirs()) return true;
                FileOutputStream o = new FileOutputStream(part);
                try {
                    byte[] b = new byte[65536];
                    long all = 0;
                    for (int n; (n = in.read(b)) > 0; o.write(b, 0, n)) if ((all += n) > Garage.WRAP_MAX) return true;
                } finally { o.close(); }
            } finally { in.close(); }
            return (!f.exists() || f.delete()) && part.renameTo(f);
        } catch (CarClient.ApiError e) { return true; } catch (IOException e) { return false; }
    }

    // ------------------------------------------------------------ 网页要的图片、视频、车型

    /** 没有就返回 null。from 是从哪个字节开始要 */
    public Got file(String path, long from) throws IOException {
        CarClient c = car();
        if (c != null) try {
            CarClient.Part p = path.startsWith("/cam/") ? c.part("/api/peek?id=" + CarClient.enc(path.substring(5)), 0) : c.part("/api/res?at=" + CarClient.enc(path), from);
            return new Got(p.in, PageFiles.type(path), p.from, p.total);
        } catch (CarClient.ApiError e) { return null; }
        File f = PageFiles.find(home.pf.dir(), path);
        if (f == null) return null;
        long at = from > 0 && from < f.length() ? from : 0;
        FileInputStream in = new FileInputStream(f);
        in.getChannel().position(at);
        return new Got(in, PageFiles.type(path), at, f.length());
    }

    // ------------------------------------------------------------ 实时数据

    /** 车上来的一条一直开着的连接，收到一份放一份。页面不来拿了就自己关掉 */
    private final class Feed extends Thread {
        final CarClient from;
        final long after;
        final ConcurrentLinkedQueue<String> got = new ConcurrentLinkedQueue<String>();
        volatile long asked = System.nanoTime();
        volatile boolean over;
        volatile CarClient.Stream s;
        /** 已经给过页面东西 */
        boolean given;

        Feed(CarClient from, long after) {
            super("pocket-feed");
            this.from = from;
            this.after = after;
            setDaemon(true);
            start();
        }

        @Override public void run() {
            try {
                s = from.open("/api/live?after=" + after, 6000);
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int n; !over && (n = s.in.read(buf)) > 0; ) {
                    int at = 0;
                    for (int i = 0; i < n; i++) if (buf[i] == '\n') {
                        b.write(buf, at, i - at);
                        at = i + 1;
                        if (b.size() > 0) got.add(b.toString("UTF-8"));
                        b.reset();
                    }
                    b.write(buf, at, n - at);
                    if (System.nanoTime() - asked > 5000000000L || got.size() > 200) break;
                }
            } catch (IOException e) { /* 断了，下一次来拿时再开 */ } finally { quit(); }
        }

        void quit() {
            over = true;
            CarClient.Stream x = s;
            if (x != null) x.close();
        }
    }

    private Feed feed;
    private long retry, told;

    /** 页面每画一帧来问一次，不能等网络。没有新的返回空串 */
    public synchronized String pull(long after) {
        CarClient c = car();
        if (c == null) {
            if (feed != null) { feed.quit(); feed = null; }
            long at = home.live.pulse();
            String s = home.live.diff(after, home.pf.up(), told);
            if (!s.isEmpty()) told = at;
            return s;
        }
        // 换了车、断过、页面重新打开，都重新要一份全的
        if (feed == null || feed.from != c || after <= 0 && feed.given || feed.over && feed.got.isEmpty()) {
            long now = System.nanoTime();
            if (feed != null && feed.from == c && now - retry < 500000000L) return "";
            retry = now;
            boolean same = feed != null && feed.from == c;
            if (feed != null) feed.quit();
            feed = new Feed(c, same ? Math.max(0, after) : 0);
        }
        feed.asked = System.nanoTime();
        String s = feed.got.poll();
        if (s == null) return "";
        feed.given = true;
        return s;
    }

    /** 手机应用不在前面了 */
    public synchronized void rest() { if (feed != null) { feed.quit(); feed = null; } }
}
