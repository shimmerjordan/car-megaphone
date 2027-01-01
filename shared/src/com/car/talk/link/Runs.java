package com.car.talk.link;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * 跑哪一份代码：装着的，还是自己下载来的新版。
 *
 * 系统不让普通软件自己装自己（安卓 9 的车机上每次都要人点确认，还常常锁着「未知来源」），
 * 所以新版下载、核对好以后放进这个目录，{@link Shell} 在软件启动时从这里挑一份来跑。起不来就退回前一份。
 *
 * 装着的那份 Shell 和 Runs 不会跟着换：很多版以后，还是用户第一次装的那份在读这里的文件。
 * 所以文件名、每一项的名字和意思定了就不能改，只能加新的。只碰文件，不碰安卓，自检里直接测。
 */
public final class Runs {
    /** 打开这么多次界面都没出来，就不用它了；换好以后又连着这么多次一启动就闪退，也一样 */
    private static final int GIVE_UP = 3;
    /** 界面出来以后再跑这么久没事，算换成功了 */
    static final long STEADY = 20000;
    /** 隔了这么久的两次闪退不算连着；刚换上的跑了这么久才闪退，也不算起不来 */
    private static final long APART = 600000;

    private final File dir;
    /*
     * now 该跑哪一版（0 = 装着的）   len 它的文件有多大
     * old 它不行时退到哪一版         oldLen
     * fresh 1 = 刚换上，还没站稳     tries 站稳之前打开过几次界面，界面都没出来
     * crash 连着几次一启动就闪退     crashAt 上一次是什么时候
     * bad 哪一版起不来               why 怎么起不来的
     * home 装在哪里。系统每装一次都换一个目录，变了就是用户又装过一次
     */
    private final Properties p = new Properties();

    public Runs(File dir) {
        this.dir = dir;
        try (FileInputStream in = new FileInputStream(new File(dir, "state"))) { p.load(in); }
        catch (IOException | IllegalArgumentException e) { p.clear(); }         // 还没有，或者写坏了：跑装着的
    }

    private long num(String k) {
        try { return Long.parseLong(p.getProperty(k, "0")); } catch (NumberFormatException e) { return 0; }
    }
    private Runs set(String k, long v) { p.setProperty(k, String.valueOf(v)); return this; }

    /** 先写到旁边再换过去，写到一半断电也不会坏 */
    private void save() throws IOException {
        File t = new File(dir, "state.new");
        try (FileOutputStream o = new FileOutputStream(t)) { p.store(o, null); o.getFD().sync(); }
        Files.move(t.toPath(), new File(dir, "state").toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
    private void keep() { try { save(); } catch (IOException ignore) { } }

    public int now() { return (int) num("now"); }
    /** 起不来的那一版，没有就是 0 */
    public int bad() { return (int) num("bad"); }
    public String why() { return p.getProperty("why", ""); }
    public File apk(int v) { return new File(dir, v + ".apk"); }

    // ---------------------------------------------------------------- 启动时

    /**
     * 该跑哪一版，0 = 装着的。用户又装了一次的话，不管装的哪一版，都以装的为准：换来的新版出了怪事，重装一次就能回去。
     * @param mine 装着的是哪一版 @param home 装在哪里
     */
    public int pick(int mine, String home) {
        if (now() == 0) return 0;
        String was = p.getProperty("home");
        if (was == null) { p.setProperty("home", home); keep(); }
        else if (!was.equals(home)) { p.clear(); keep(); }
        while (now() > mine) {
            int v = now();
            File f = apk(v);
            if (!f.isFile() || f.length() != num("len")) fail(v, "文件不完整");
            else if (num("fresh") == 1 && num("tries") >= GIVE_UP) fail(v, "打开了 " + GIVE_UP + " 次，界面都没出来");
            else return v;
        }
        return 0;
    }

    /** 这一版不行，退回前一份 */
    public void fail(int v, String why) {
        if (now() != v) return;
        if (v > bad()) { set("bad", v); p.setProperty("why", why); }
        set("now", num("old")).set("len", num("oldLen")).set("old", 0).set("oldLen", 0).set("fresh", 0).set("tries", 0).set("crash", 0).keep();
    }

    /**
     * 主进程这次跑的是哪一版，0 = 装着的。座舱在另外几个进程里，跟着主进程跑同一版，只看这一句，见 {@link Shell}。
     * 单独一个文件：state 里的 now 会先改成下载好的新版，主进程却还没重启。
     */
    public void on(int v) {
        if (!dir.isDirectory() || on() == v) return;
        File t = new File(dir, "on.new");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(String.valueOf(v).getBytes("US-ASCII")); o.getFD().sync(); }
        catch (IOException e) { return; }
        try { Files.move(t.toPath(), new File(dir, "on").toPath(), StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignore) { }
    }
    public int on() {
        byte[] b = new byte[16];
        try (FileInputStream in = new FileInputStream(new File(dir, "on"))) { int n = in.read(b); return n <= 0 ? 0 : Integer.parseInt(new String(b, 0, n, "US-ASCII").trim()); }
        catch (IOException | NumberFormatException e) { return 0; }
    }

    // ---------------------------------------------------------------- 跑起来以后。v 都是现在跑着的那一版

    /** 界面正要打开 */
    public void opened(int v) {
        if (now() == v && num("fresh") == 1) set("tries", num("tries") + 1).keep();
    }

    /** 界面打开了，还没画出来 */
    public boolean waiting(int v) { return now() == v && num("fresh") == 1 && num("tries") > 0; }

    /** 界面出来了 */
    public void shown(int v) {
        if (now() == v && num("tries") > 0) set("tries", 0).keep();
    }

    /** 站稳了，前一份用不着了 */
    public void steady(int v) {
        if (now() == v && num("fresh") == 1) set("fresh", 0).set("tries", 0).set("old", 0).set("oldLen", 0).keep();
    }

    /** 闪退了。@param up 启动了多久 @param at 现在的时间 @return 退回去了，重新启动就是前一份 */
    public boolean crashed(int v, String why, long up, long at) {
        if (now() != v) return false;           // 在等着换别的版本，和那一版没关系
        boolean fresh = num("fresh") == 1;
        if (up >= (fresh ? APART : STEADY)) return false;
        long n = Math.abs(at - num("crashAt")) > APART ? 1 : num("crash") + 1;
        if (fresh || n >= GIVE_UP) fail(v, fresh ? why : "连着 " + n + " 次一启动就闪退：" + why);
        else set("crash", n).set("crashAt", at).keep();
        return now() != v;
    }

    // ---------------------------------------------------------------- 换版本

    /** 核对好的安装包放进来，下次启动就跑它。@param from 会被挪走 @param running 现在跑着的是哪一版 */
    public void put(int v, File from, int running) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("建不了 " + dir);
        int was = now();
        File to = apk(v);
        drop(to);
        Files.move(from.toPath(), to.toPath());
        to.setReadOnly();                       // 安卓 14 起，还能改的文件不让当代码跑
        /* 上次放好了还没重启，又来了更新的：要退回的还是现在跑着的那一份 */
        if (was == running) set("old", was).set("oldLen", num("len"));
        if (was == 0) p.remove("home");
        set("now", v).set("len", to.length()).set("fresh", 1).set("tries", 0).set("crash", 0).set("bad", 0);
        p.setProperty("why", "");
        save();
    }

    /** 清掉用不着的安装包。@param mine 装着的是哪一版：装了更新的，下载来的就都不要了 */
    public void tidy(int mine) {
        if (now() != 0 && now() <= mine) set("now", 0).set("len", 0).set("old", 0).set("oldLen", 0).set("fresh", 0).set("tries", 0).set("crash", 0).keep();
        if (bad() != 0 && bad() <= mine) { set("bad", 0); p.setProperty("why", ""); keep(); }
        File[] all = dir.listFiles();
        for (File f : all == null ? new File[0] : all) {
            if (f.getName().endsWith(".apk") && !f.equals(apk(now())) && !f.equals(apk((int) num("old")))) drop(f);
        }
    }

    /** 连同系统给它编译好的那份 */
    private void drop(File f) {
        f.setWritable(true);
        f.delete();
        File[] isa = new File(dir, "oat").listFiles();
        for (File d : isa == null ? new File[0] : isa) {
            File[] all = d.listFiles();
            for (File o : all == null ? new File[0] : all) if (o.getName().startsWith(f.getName().replace("apk", ""))) o.delete();
        }
    }

    /** 写进日志用 */
    @Override public String toString() {
        return p.isEmpty() ? "跑着装着的那一版，没有换过" : "now " + now() + (num("fresh") == 1 ? "（刚换上，打开过 " + num("tries") + " 次）" : "") + "，old " + num("old")
                + (bad() == 0 ? "" : "，" + bad() + " 起不来：" + why());
    }
}
