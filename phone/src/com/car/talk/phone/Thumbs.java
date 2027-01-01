package com.car.talk.phone;

import android.webkit.WebResourceResponse;

import com.car.talk.link.Log;
import com.car.talk.link.Own;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 座舱的主题、模板长什么样。小图在车机的安装包里，要看时取来放进缓存，手机的安装包里不带。
 * 按车机的版本分开放，车机换了新版就重新取。
 */
final class Thumbs {
    /** 又取到了，界面可以再来问一次 */
    interface Ear { void got(); }

    private static final String NAME = "[a-z0-9-]{1,40}";
    private static final int MOST = 60, BIG = 300 << 10;

    private final File dir;
    private final CarLink link;
    private final Ear ear;
    private final List<String> want = new ArrayList<String>();
    /** 车机说没有的，不再去要 */
    private final Set<String> none = new HashSet<String>();
    private boolean busy;

    Thumbs(File dir, CarLink link, Ear ear) {
        this.dir = dir;
        this.link = link;
        this.ear = ear;
    }

    private File at(String name) { return new File(new File(dir, link.version.replaceAll("[^\\w.-]", "_")), name + ".webp"); }

    /** 要用这几张：返回已经有的，没有的去车机取，不等。取到了会告诉 ear */
    synchronized JSONArray need(JSONArray names) {
        JSONArray have = new JSONArray();
        want.clear();
        for (int i = 0; names != null && i < names.length() && i < MOST; i++) {
            String n = names.optString(i);
            if (!n.matches(NAME)) continue;
            if (at(n).isFile()) have.put(n); else if (!none.contains(link.version + n)) want.add(n);
        }
        if (want.isEmpty() || busy || !link.on()) return have;
        busy = true;
        new Thread(new Runnable() { @Override public void run() { work(); } }, "thumbs").start();
        return have;
    }

    private synchronized String next() {
        if (want.isEmpty()) busy = false;
        return busy ? want.remove(0) : null;
    }

    private void work() {
        Wire w = null;
        int got = 0;
        try {
            w = link.second("file");
            w.timeout(15000);
            for (String n; (n = next()) != null; ) {
                File f = at(n), part = new File(f.getPath() + ".part");
                if (f.isFile()) continue;
                byte[] b;
                try { b = Files.small(w, new JSONObject().put("op", "get").put("kind", "thumb").put("name", n), BIG); }
                catch (Files.Said e) { synchronized (this) { none.add(link.version + n); } continue; }
                if (!f.getParentFile().isDirectory()) { sweep(); f.getParentFile().mkdirs(); }
                try (FileOutputStream o = new FileOutputStream(part)) { o.write(b); }
                if (!part.renameTo(f)) throw new IOException("存不进缓存");
                /* 一张一张冒出来太闪，几张一起 */
                if (++got % 6 == 0) ear.got();
            }
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w("Thumbs", "小图没取到: " + e);
            synchronized (this) { busy = false; }
        } finally { if (w != null) w.close(); }
        if (got > 0) ear.got();
    }

    /** 别的版本的都删掉 */
    private void sweep() {
        File[] old = dir.listFiles();
        for (File d : old == null ? new File[0] : old) {
            File[] all = d.listFiles();
            for (File f : all == null ? new File[0] : all) f.delete();
            d.delete();
        }
    }

    /** 网页要的图。不是要这里的返回 null；没有的是 404，不等车机 */
    WebResourceResponse serve(String url) {
        String base = Own.BASE + "thumb/";
        if (!url.startsWith(base)) return null;
        String n = url.substring(base.length()).replaceFirst("\\.webp([?#].*)?$", "");
        InputStream in = null;
        if (n.matches(NAME)) try { in = new FileInputStream(at(n)); } catch (IOException ignore) { }
        return new WebResourceResponse("image/webp", null, in == null ? 404 : 200, in == null ? "Not Found" : "OK", Collections.singletonMap("Cache-Control", "no-store"), in == null ? new ByteArrayInputStream(new byte[0]) : in);
    }
}
