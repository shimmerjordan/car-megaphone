package com.cockpitlab.core.up;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Map;

/**
 * 查新版、下载、核对、换上。车机给自己用一份；手机用两份，一份管自己，一份把新版送去车机。
 *
 * 打开应用时查一次，不定时查。下载要用户点。任何线程都能调用，活在自己的线程上干。
 */
public final class Updater implements CarClient.Progress {
    /** 平台那一半 */
    public interface Host {
        /** 找哪个应用的安装包：car 或 phone */
        String app();
        /** 现在是哪一版。还不知道就是空的 */
        String version();
        /** 下载来的放哪里 */
        File dir();
        /** 记一个字，关掉应用也还在。没有记过就是空的 */
        String recall(String key);
        void keep(String key, String v);
        /** 核对下载来的包。能用返回 null，不能用返回给人看的原因 */
        String check(File apk, Release r) throws Exception;
        /** 现在能不能换上。能就返回 null，不能就返回要等什么 */
        String hold();
        /** 换上。返回给人看的话；马上要重启的返回空串 */
        String use(File apk, Release r, CarClient.Progress p) throws Exception;
        /** 上次换的那一版打不开、退回来了：{back, why}。没有就返回 null */
        Map<String, Object> story();
        void heard();
        void log(String s, boolean bad);
    }

    /** 自己查的，隔这么久才再查 */
    private static final long GAP_MS = 60 * 60000;

    private final Host h;
    private final Fetch net;
    /** 查到的最新一版；正在下载、换上的那一版 */
    private Release latest, what;
    private File file;
    private Map<String, Object> story;
    /** 空的是没在干活，find 在查，get 在下载，hold 下好了等着换，use 在换，told 换的办法有话要说，bad 没成 */
    private String step = "", why = "", did = "";
    private long done, total, askedAt;
    private boolean later, asked, retry;
    private volatile boolean stop;
    private Thread job;

    public Updater(Host h, Fetch net) {
        this.h = h;
        this.net = net;
        story = h.story();
        String now = h.version(), was = h.recall("ver");
        if (now.isEmpty() || now.equals(was)) return;
        // 退回来的不算更新
        if (!was.isEmpty() && story == null && Release.newer(now, was)) did = now;
        h.keep("ver", now);
    }

    private static long clock() { return System.nanoTime() / 1000000; }

    /** 比现在新的那一版，没有就是 null */
    private Release fresh() {
        String now = h.version();
        return latest != null && !now.isEmpty() && Release.newer(latest.version, now) ? latest : null;
    }

    /** 界面要显示的。skip 是有新版但用户说过忽略它；ago 是多少毫秒以前查到过，还没查到过就是 -1；size 是安装包多大，不知道就是 0 */
    public synchronized Map<String, Object> state() {
        String now = h.version();
        // 送去车机的新版，车机已经换上了
        if (step.equals("told") && what.version.equals(now)) { did = now; step = why = ""; }
        Release r = fresh(), about = step.isEmpty() || what == null ? r : what;
        Map<String, Object> m = Json.map("now", now, "step", step, "why", why, "did", did, "can", r != null,
                "ask", r != null && step.isEmpty() && did.isEmpty() && story == null && !later && !r.version.equals(h.recall("skip")),
                "skip", r != null && r.version.equals(h.recall("skip")), "ago", asked ? clock() - askedAt : -1);
        if (about != null) { m.put("ver", about.version); m.put("notes", about.notes); m.put("size", about.size); }
        if (step.equals("get") || step.equals("use")) { m.put("done", done); m.put("total", total); }
        if (story != null) { m.put("back", story.get("back")); m.put("fault", story.get("why")); }
        return m;
    }

    /** 正在下载或者换上，应用先别自己退出 */
    public synchronized boolean busy() { return job != null && !step.equals("find"); }

    private synchronized void set(String s, String w) { step = s; why = w; }

    private synchronized boolean begin(String s, Release r, final Runnable go) {
        if (job != null) return false;
        step = s;
        what = r;
        why = "";
        stop = false;
        done = total = 0;
        job = new Thread(new Runnable() {
            @Override public void run() {
                try { go.run(); } finally { synchronized (Updater.this) { job = null; } }
            }
        }, "update");
        job.setDaemon(true);
        job.start();
        return true;
    }

    private void failed(Throwable e, boolean tell, String doing) {
        if (stop) { set("", ""); return; }
        String s = Fetch.say(e);
        h.log(doing + "没成：" + (e.getMessage() == null || !s.equals(e.getMessage()) ? s + "，" + e : s), tell);
        set(tell ? "bad" : "", tell ? s : "");
    }

    // ------------------------------------------------------------ 查

    /** byHand 是用户点的。不是的话，一小时内查过就算了，查不到也不吭声 */
    public void look(final boolean byHand) {
        synchronized (this) {
            if (job != null || step.equals("hold")) return;
            if (!byHand) {
                if (asked && clock() - askedAt < GAP_MS) return;
                later = false;
            }
        }
        begin("find", null, new Runnable() {
            @Override public void run() {
                try {
                    Release r = net.look(h.app(), byHand);
                    synchronized (Updater.this) {
                        if (latest == null || !latest.version.equals(r.version)) h.log("最新是 " + r.version, false);
                        latest = r;
                        asked = true;
                        askedAt = clock();
                        retry = false;
                        boolean news = fresh() != null;
                        if (byHand && news) { later = false; h.keep("skip", ""); }
                        set("", byHand && !news ? "已经是最新版" : "");
                    }
                } catch (Exception e) {
                    failed(e, byHand, "查新版");
                    if (!byHand) again();
                }
            }
        });
    }

    /** 车机刚开机时网络还没好，过一分钟再查一次，只多查这一次 */
    private void again() {
        synchronized (this) { if (retry) return; retry = true; }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(net.retryMs); } catch (InterruptedException e) { return; }
                look(false);
            }
        }, "update-again");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------ 下载、换上

    public void get() {
        final Release r;
        synchronized (this) { r = fresh(); }
        if (r != null) begin("get", r, new Runnable() {
            @Override public void run() {
                try {
                    File f = place(r.name);
                    if (!Fetch.whole(f, r)) { h.log("下载 " + r.name, false); net.load(r, f, Updater.this); }
                    ready(f, r);
                } catch (Exception e) { failed(e, true, "更新"); }
            }
        });
    }

    /** 别处拿来的安装包，比如手机传来的。先抄一份再核对，原来那份不动。正忙着就返回 false */
    public boolean take(final File src, String version) {
        final Release r = new Release(version, "", Release.file(h.app(), version), src.length(), "", new ArrayList<String>());
        return begin("get", r, new Runnable() {
            @Override public void run() {
                try {
                    File f = place(r.name);
                    InputStream in = new FileInputStream(src);
                    FileOutputStream o = new FileOutputStream(f);
                    try {
                        byte[] b = new byte[65536];
                        for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); at(done + n, r.size); }
                    } finally { o.close(); in.close(); }
                    ready(f, r);
                } catch (Exception e) { failed(e, true, "更新"); }
            }
        });
    }

    /** 下载来的放这里。别的版本剩下的顺手删掉 */
    private File place(String name) throws IOException {
        File d = h.dir();
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("建不了文件夹");
        File[] all = d.listFiles();
        if (all != null) for (File x : all) if (!x.getName().startsWith(name)) x.delete();
        return new File(d, name);
    }

    private void ready(File f, Release r) throws Exception {
        String bad = h.check(f, r);
        if (bad != null) { f.delete(); throw new IOException(bad); }
        synchronized (this) { file = f; }
        String w = h.hold();
        if (w != null) { h.log(r.version + " 下载好了，先不换：" + w, false); set("hold", w); return; }
        synchronized (this) { done = total = 0; }
        set("use", "");
        String s = h.use(f, r, this);
        set(s.isEmpty() ? "use" : "told", s);
    }

    /** 下好了等着的，现在换上 */
    public void go() {
        final File f;
        final Release r;
        synchronized (this) { if (!step.equals("hold")) return; f = file; r = what; }
        begin("use", r, new Runnable() {
            @Override public void run() {
                try { ready(f, r); } catch (Exception e) { failed(e, true, "更新"); }
            }
        });
    }

    // ------------------------------------------------------------ 用户的回答

    /** 这次先不更新，正在下载的也停下。下次打开应用再提醒 */
    public synchronized void later() {
        later = stop = true;
        if (job == null) step = why = "";
    }

    /** 这一版不要再提醒 */
    public synchronized void skip() {
        Release r = fresh();
        if (r != null) h.keep("skip", r.version);
        later();
    }

    /** 说的话看过了。打不开的那一版不再提醒，等下一版 */
    public synchronized void ok() {
        if (story != null) { h.keep("skip", Json.str(story, "back", "")); story = null; h.heard(); }
        if (did.isEmpty()) later();
        did = "";
    }

    /** 手机和中控页上的按钮都走这里。没有这个动作返回 false */
    public boolean act(String what) {
        if (what.equals("look")) look(true);
        else if (what.equals("get")) get();
        else if (what.equals("go")) go();
        else if (what.equals("later")) later();
        else if (what.equals("skip")) skip();
        else if (what.equals("ok")) ok();
        else return false;
        return true;
    }

    // ------------------------------------------------------------ 进度

    @Override public synchronized void at(long d, long t) { done = d; total = t; }
    @Override public boolean cancelled() { return stop; }
}
