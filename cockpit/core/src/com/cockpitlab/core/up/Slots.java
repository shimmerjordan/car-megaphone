package com.cockpitlab.core.up;

import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 记着应用下次启动跑哪一份代码：系统里装着的，还是自己下载来的新版。
 *
 * 新版下载、核对好以后放进这个文件夹，启动时由安卓那边的 Starter 照这里记的去加载，不经过系统的安装界面。
 * 新版打不开就退回上一份；用户自己又装了一次的话，以装的为准。
 *
 * 读这份记录的可能是很多版以前装的那个 Starter，所以记录里的名字和意思只能加，不能改。
 * 只碰文件，不碰安卓，在电脑上直接测。每次都从文件重新读，几处各拿一个也不会互相盖掉旧的。
 *
 * now  现在该跑的：v 版本号、name 给人看的版本、size 文件大小、fresh 刚换上还没站稳、starts 起来过几次都没活过十秒、
 *      opens 打开过几次界面都没出来、falls 连着几次一启动就闪退、fellAt 上一次是什么时候
 * back 它不行时退到哪一份，没有就是装着的
 * bad  打不开的那一版：v、name、why、told 已经告诉过用户
 * home 装着的那一份在哪里。每装一次都换地方，变了就是用户又装过
 */
public final class Slots {
    private static final int TRIES = 3, STARTS = 6;
    /** 起来以后活过这么久，就不算起不来 */
    public static final long ALIVE_MS = 10000;
    /** 界面出来以后再过这么久没事，算换成功 */
    public static final long STEADY_MS = 20000;
    /** 刚换上的，这么久以内闪退就退回去；两次闪退隔得比这久，不算连着 */
    private static final long NEAR_MS = 10 * 60000;

    private final File dir, file;
    private Map<String, Object> m = new LinkedHashMap<String, Object>();

    public Slots(File dir) {
        this.dir = dir;
        file = new File(dir, "slots.json");
        if (!file.isFile()) return;
        // 读不出来就当没换过，跑装着的那一份，那一份总是好的
        try { m = Json.parseObj(Prefs.read(file)); } catch (IOException | RuntimeException e) { m = new LinkedHashMap<String, Object>(); }
    }

    private void save() throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("建不了文件夹 " + dir);
        Prefs.writeAtomic(file, Json.pretty(m).getBytes("UTF-8"));
    }

    private void keep() { try { save(); } catch (IOException e) { /* 存不下就下次启动再判断一遍 */ } }

    private Map<String, Object> slot(String k) { return Json.obj(m.get(k)); }
    private static int v(Map<String, Object> s) { return (int) Json.num(s, "v", 0); }
    private boolean fresh() { return Json.bool(slot("now"), "fresh", false); }
    private int count(String k) { return (int) Json.num(slot("now"), k, 0); }

    private void edit(String k, Object... kv) {
        Map<String, Object> s = new LinkedHashMap<String, Object>(slot(k));
        s.putAll(Json.map(kv));
        m.put(k, s);
    }

    /** 下次启动跑哪一版，0 是装着的 */
    public int now() { return v(slot("now")); }
    public File apk(int v) { return new File(dir, v + ".apk"); }

    // ------------------------------------------------------------ 启动时

    /**
     * 主进程启动时问：跑哪一版，0 是装着的。
     * installed 是装着的那一份的版本号，home 是它在哪里。
     */
    public int pick(int installed, String home) {
        if (now() == 0) return 0;
        String was = Json.str(m, "home", "");
        if (was.isEmpty()) { m.put("home", home); keep(); }
        else if (!was.equals(home)) {
            m.remove("now");
            m.remove("back");
            m.remove("home");
            keep();
            return 0;
        }
        while (now() > installed) {
            int v = now();
            if (!good(v)) fail(v, "文件不完整");
            else if (!fresh()) return v;
            else if (count("opens") >= TRIES || count("starts") >= STARTS) fail(v, "试了几次都没有打开");
            else { edit("now", "starts", count("starts") + 1); keep(); return v; }
        }
        return 0;
    }

    /** 画面进程启动时问。跟着主进程走，只看不改 */
    public int peek(int installed) {
        int v = now();
        return v > installed && good(v) ? v : 0;
    }

    private boolean good(int v) { File f = apk(v); return f.isFile() && f.length() == (long) Json.num(slot("now"), "size", -1); }

    /** 这一版不行，退回上一份 */
    public void fail(int v, String why) {
        if (now() != v) return;
        // 连着退两次时，告诉用户的是他刚点了更新的那一版
        if (v >= v(slot("bad"))) m.put("bad", Json.map("v", v, "name", Json.str(slot("now"), "name", ""), "why", why));
        if (v(slot("back")) > 0) m.put("now", slot("back")); else m.remove("now");
        m.remove("back");
        keep();
    }

    // ------------------------------------------------------------ 跑起来以后。v 是现在跑着的这一版

    /** 起来有一会儿了，没有马上没掉 */
    public void alive(int v) {
        if (now() == v && fresh() && count("starts") > 0) { edit("now", "starts", 0); keep(); }
    }

    /** 界面正要打开 */
    public void opened(int v) {
        if (now() == v && fresh()) { edit("now", "opens", count("opens") + 1); keep(); }
    }

    /** 界面打开了，还没有画出来 */
    public boolean waiting(int v) { return now() == v && fresh() && count("opens") > 0; }

    /** 界面画出来了 */
    public void shown(int v) {
        if (waiting(v)) { edit("now", "opens", 0); keep(); }
    }

    /** 站稳了，不用再留着退路 */
    public void steady(int v) {
        if (now() != v || !fresh()) return;
        edit("now", "fresh", false, "starts", 0, "opens", 0, "falls", 0);
        m.remove("back");
        keep();
    }

    /** 闪退了。up 是启动了多久，at 是现在的时间。返回 true 表示已经退回去，重新启动就是上一份 */
    public boolean fell(int v, String why, long up, long at) {
        if (now() != v || up > (fresh() ? NEAR_MS : STEADY_MS)) return false;
        Map<String, Object> s = slot("now");
        int n = Math.abs(at - Json.num(s, "fellAt", 0)) > NEAR_MS ? 1 : count("falls") + 1;
        if (fresh() || n >= TRIES) fail(v, why);
        else { edit("now", "falls", n, "fellAt", at); keep(); }
        return now() != v;
    }

    // ------------------------------------------------------------ 换版本

    /** 把核对好的安装包放进来，下次启动就跑它。from 会被挪走，running 是现在跑着的这一版 */
    public void put(int v, String name, File from, int running) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("建不了文件夹 " + dir);
        // 上次放好了没来得及重启，又来一个更新的：退路还是现在跑着的这一份
        Map<String, Object> mine = now() == running ? slot("now") : v(slot("back")) == running ? slot("back") : Json.map();
        drop(apk(v));
        Files.move(from.toPath(), apk(v).toPath());
        // 安卓 14 起，还能改的文件不让当代码跑
        if (!apk(v).setReadOnly()) throw new IOException("改不成只读");
        if (v(mine) > 0) { m.put("back", mine); edit("back", "fresh", false, "starts", 0, "opens", 0); } else { m.remove("back"); m.remove("home"); }
        m.put("now", Json.map("v", v, "name", name, "size", apk(v).length(), "fresh", true, "opens", 0));
        m.remove("bad");
        save();
    }

    /** 清掉用不着的安装包 */
    public void tidy() {
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) if (f.getName().endsWith(".apk") && !f.equals(apk(now())) && !f.equals(apk(v(slot("back"))))) drop(f);
    }

    /** 连同系统给它编译好的那几个文件 */
    private void drop(File f) {
        f.setWritable(true);
        f.delete();
        String stem = f.getName().substring(0, f.getName().length() - 3);
        File[] isa = new File(dir, "oat").listFiles();
        if (isa != null) for (File d : isa) {
            File[] all = d.listFiles();
            if (all != null) for (File x : all) if (x.getName().startsWith(stem)) x.delete();
        }
    }

    // ------------------------------------------------------------ 告诉用户

    /** 有一版打不开、已经退回来，还没告诉过用户：{back: 版本, why: 原因}。没有就返回 null */
    public Map<String, Object> story() {
        Map<String, Object> b = slot("bad");
        return v(b) == 0 || Json.bool(b, "told", false) ? null : Json.map("back", Json.str(b, "name", ""), "why", Json.str(b, "why", ""));
    }

    public void heard() { if (v(slot("bad")) > 0) { edit("bad", "told", true); keep(); } }

    @Override public String toString() { return m.isEmpty() ? "没有换过" : Json.write(m); }
}
