package com.cockpitlab.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.net.Pocket;
import com.cockpitlab.droid.Pack;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** 主界面要办的事里，只有手机才管的那些：打开盖在上面的一页、更新、上报日志、存图片。整个应用一份 */
final class Home implements Pocket.Host, Link.Watcher {
    private final App app;
    private final Link link;
    final Report report;
    private Pocket pocket;
    /** 正开着的界面 */
    volatile MainActivity front;
    /** 下面两样从主线程抄过来，别的线程只看它们 */
    private volatile CarClient near;
    private volatile Map<String, Object> said = Json.map();

    Home(App app, Link link) {
        this.app = app;
        this.link = link;
        report = new Report(app, link);
        link.watch(this);
    }

    /** 第一次要用时才建，要读存储，别在主线程上叫 */
    synchronized Pocket pocket() {
        if (pocket == null) pocket = new Pocket(new Cockpit(new PhonePlatform(app)), this);
        return pocket;
    }

    /** 界面不在前面了，和车上的实时数据断开 */
    synchronized void rest() { if (pocket != null) pocket.rest(); }

    @Override public void changed() {
        near = link.mode == Link.ON ? link.client : null;
        String name = link.car == null ? "" : link.car.name;
        said = Json.map("name", name, "text", link.mode == Link.ON ? "已连接" : link.mode == Link.BUSY ? "正在连" + name : link.mode == Link.LOST ? "断开了，正在重连" : link.error.isEmpty() ? "没有连车机" : "没有连上车机");
    }

    @Override public CarClient car() { return near; }
    @Override public Map<String, Object> link() { return said; }

    @Override public Map<String, Object> facts() {
        Map<String, Object> m = app.updates.facts();
        m.put("tell", report.state());
        return m;
    }

    @Override public Object act(String act, final Map<String, Object> m) throws Exception {
        switch (act) {
            case "open": return ui(a -> { a.go(Json.str(m, "page", "")); return Json.map("ok", true); });
            case "update": return app.updates.act(m);
            case "tell": return report.act(m);
            case "savePic": return save(Json.str(m, "url", ""), Json.str(m, "name", ""));
            default: return null;
        }
    }

    interface Do<T> { T on(MainActivity a) throws Exception; }

    /** 到主线程上，对着正开着的界面做一件事 */
    <T> T ui(final Do<T> d) throws Exception {
        FutureTask<T> f = new FutureTask<>(() -> {
            MainActivity a = front;
            if (a == null) throw new IOException("应用不在前面");
            return d.on(a);
        });
        link.ui.post(f);
        try { return f.get(6, TimeUnit.SECONDS); }
        catch (java.util.concurrent.ExecutionException e) { throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e; }
    }

    /** 二维码存进相册，微信里“扫一扫”才选得到 */
    private Object save(String url, String name) throws Exception {
        int i = url.indexOf("/web/about/");
        if (i < 0 || url.contains("..")) throw new IOException("没有这张图");
        if (!ui(MainActivity::askStorage)) throw new IOException("允许存储以后，再点一次");
        Bitmap b;
        try (InputStream in = Pack.open(app, url.substring(i + 1))) { b = BitmapFactory.decodeStream(in); }
        if (b == null) throw new IOException("这张图打不开");
        app.transfers.album(b, "座舱工坊_" + name.replaceAll("[^\\w\\u4e00-\\u9fa5-]", "") + ".png");
        return Json.map("ok", true, "msg", "已存到相册");
    }
}
