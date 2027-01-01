package com.cockpitlab.phone;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.provider.Settings;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.up.Fetch;
import com.cockpitlab.core.up.Release;
import com.cockpitlab.core.up.Updater;
import com.cockpitlab.droid.Self;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/** 更新：手机应用自己的，和车机应用的。车机没有外网，或者还是不会自己更新的旧版，就由手机下载好传过去。 */
final class Updates implements Runnable {
    private static final String CAR = "com.cockpitlab.car";

    private final App app;
    private final Link link;
    private final Transfers transfers;
    private final SharedPreferences sp;
    final Updater me, car;
    /** 车机的状况，从主线程抄过来。没连着时版本是空的 */
    private volatile String theirs = "", wait;
    private volatile boolean front;

    Updates(App app, Link link, Transfers transfers) {
        this.app = app;
        this.link = link;
        this.transfers = transfers;
        sp = app.getSharedPreferences("update", Context.MODE_PRIVATE);
        Fetch net = Self.net();
        me = new Updater(new Mine(app), net);
        car = new Updater(new Theirs(), net);
    }

    private final class Mine extends Self {
        Mine(Context c) { super(c); }
        @Override public String app() { return "phone"; }
        @Override public String recall(String k) { return sp.getString(k, ""); }
        @Override public void keep(String k, String v) { sp.edit().putString(k, v).commit(); }
        @Override public void log(String s, boolean bad) { }

        @Override public String hold() {
            return car.busy() ? "正在给车机传新版，传完再换" : transfers.current() != null ? "正在传文件，传完再换" : "采集".equals(wait) ? "正在采集，采完再换" : null;
        }

        @Override public String use(File f, Release r, CarClient.Progress p) throws IOException {
            if (fits(f) == null) return installer(f);
            swap(f, r);
            relaunch(front);
            return "";
        }
    }

    /** 车机的新版：手机下载，传到收件夹，再请车机装上 */
    private final class Theirs implements Updater.Host {
        @Override public String app() { return "car"; }
        @Override public String version() { return theirs; }
        @Override public File dir() { return new File(app.getCacheDir(), "update-car"); }
        @Override public String recall(String k) { return sp.getString("car." + k, ""); }
        @Override public void keep(String k, String v) { sp.edit().putString("car." + k, v).commit(); }
        @Override public Map<String, Object> story() { return null; }
        @Override public void heard() { }
        @Override public void log(String s, boolean bad) { }

        @Override public String check(File f, Release r) {
            PackageInfo p = app.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
            return p != null && CAR.equals(p.packageName) && r.version.equals(p.versionName) ? null : "安装包不对";
        }

        @Override public String hold() {
            return theirs.isEmpty() ? "连上车机以后再传" : "行驶".equals(wait) ? "车停好、挂 P 挡以后再换" : "采集".equals(wait) ? "正在采集，采完再换" : null;
        }

        @Override public String use(final File f, Release r, CarClient.Progress p) throws IOException {
            CarClient c = link.client;
            if (c == null) throw new IOException("和车机断开了");
            try {
                // 上次已经传过去的，不用再传
                if ((long) Json.num(c.get("/api/stat?root=inbox&path=" + CarClient.enc(r.name)), "size", 0) != f.length()) c.upload("inbox", r.name, new CarClient.Source() {
                    @Override public String name() { return f.getName(); }
                    @Override public long size() { return f.length(); }
                    @Override public InputStream open() throws IOException { return new FileInputStream(f); }
                }, true, p);
                String s = Json.str(c.post("/api/do", Json.map("act", "install", "path", r.name)), "msg", "");
                return s.isEmpty() ? "已经传到车机" : s;
            } catch (IOException e) { throw new IOException(Link.say(e)); }
        }
    }

    /** 清单变了，或者是安卓 8：打开系统的安装界面 */
    private String installer(File f) throws IOException {
        if (!app.getPackageManager().canRequestPackageInstalls() && open(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.getPackageName()))))
            return "先在打开的页面里允许安装应用，再回来点“再试一次”";
        if (!open(new Intent(Intent.ACTION_VIEW).setDataAndType(ShareProvider.uri(f), "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)))
            throw new IOException("手机打不开安装界面");
        return "已打开系统的安装界面，点“更新”就行";
    }

    private boolean open(Intent i) {
        try { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; }
        catch (ActivityNotFoundException | SecurityException e) { return false; }
    }

    // ------------------------------------------------------------ 状况。弹窗在网页里

    private static String s(Map<String, Object> m, String k) { return Json.str(m, k, ""); }

    /** 应用在前面时才查新版、看车机的状况 */
    void visible(boolean on) {
        front = on;
        link.ui.removeCallbacks(this);
        if (!on) return;
        me.look(false);
        car.look(false);
        run();
    }

    @Override public void run() {
        tick();
        link.ui.postDelayed(this, 400);
    }

    private void tick() {
        boolean live = link.mode == Link.ON;
        theirs = live ? s(link.state, "version") : "";
        wait = !live ? null : Boolean.FALSE.equals(link.state.get("parked")) ? "行驶" : !Json.str(link.state, "capture", "idle").equals("idle") ? "采集" : null;
        final String did = s(car.state(), "did");
        if (did.isEmpty()) return;
        car.act("ok");
        link.toast("车机应用已更新到 " + did);
        // 传过去的包用完了，别留在车机的收件夹里
        link.ask(c -> c.delete("/api/file?root=inbox&path=" + CarClient.enc(Release.file("car", did))), null, e -> { });
    }

    /** up 是手机应用的，carUp 是车机应用的。没连着、也没有做到一半的，就没有后一样 */
    Map<String, Object> facts() {
        Map<String, Object> m = Json.map("up", me.state()), c = car.state();
        if (!theirs.isEmpty() || !s(c, "step").isEmpty() && !s(c, "step").equals("find")) m.put("carUp", c);
        return m;
    }

    /** 弹窗上的按钮 */
    Object act(Map<String, Object> m) throws IOException {
        boolean his = s(m, "who").equals("car");
        if (!(his ? car : me).act(s(m, "do"))) throw new IOException("没有这个动作");
        return Json.map("ok", true, his ? "carUp" : "up", (his ? car : me).state());
    }
}
