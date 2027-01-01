package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.HttpServer.Halt;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 管车机上的文件：建文件夹、改名、复制、移动、删除。手机和中控都从这里走。
 * 一次只做一件。慢的在自己的线程上做，做到哪了写在状态里。从不覆盖已有的文件。
 */
public final class FileDesk {
    /** 快的活等一下就有结果，不用让人看进度 */
    public volatile long waitMs = 1200;
    private static final long SHOW_MS = 8000, COUNT_MS = 2500, QUIT_MS = 2000;

    private static final class Stopped extends IOException { }

    private static final class Job {
        final String what;
        final int id;
        volatile String name = "", bad = "";
        volatile long done, total, endAt;
        volatile int n;
        volatile boolean stop, over;
        Job(int id, String what) { this.id = id; this.what = what; }
    }

    /** 一共多少 */
    private static final class Sum { int files, dirs; long bytes; boolean more; }

    private final Cockpit c;
    private volatile Job job;
    private int ids;

    public FileDesk(Cockpit c) { this.c = c; }

    /** 正在做的，或者刚做完的那一件。没有就是 null */
    public Map<String, Object> state() {
        Job j = job;
        if (j == null || j.over && c.pf.up() - j.endAt > SHOW_MS) return null;
        return Json.map("id", j.id, "what", j.what, "name", j.name, "done", j.done, "total", j.total, "over", j.over, "bad", j.bad, "msg", said(j));
    }

    /** 正在做什么，没有就是空的 */
    public String doing() { Job j = job; return j == null || j.over ? "" : j.what; }

    /** 要退出了：停下来，等它把复制到一半的那个删掉。盘太慢就不等了 */
    public void quit() {
        Job j = job;
        if (j == null || j.over) return;
        j.stop = true;
        long end = System.nanoTime() + QUIT_MS * 1000000;
        try { while (!j.over && System.nanoTime() < end) Thread.sleep(10); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static String said(Job j) {
        String did = j.what + "了 " + j.n + " 个文件";
        return !j.over ? "" : j.bad.isEmpty() ? did : j.n > 0 ? did + "，后面的没做成：" + j.bad : j.bad;
    }

    /** 在后台线程上调用 */
    public Map<String, Object> act(Map<String, Object> m, String who) throws Exception {
        String d = Json.str(m, "do", ""), root = Json.str(m, "root", ""), path = Json.str(m, "path", "");
        if (d.equals("list")) c.lookDisks();
        if (d.equals("list")) return Json.map("items", c.files.list(root, path), "roots", c.files.roots());
        if (d.equals("stop")) { Job j = job; if (j != null) j.stop = true; return Json.map("ok", true); }
        if (d.equals("count")) {
            Sum s = new Sum();
            long end = System.nanoTime() + COUNT_MS * 1000000;
            for (String p : paths(m)) count(c.files.resolve(root, p, false), s, end);
            return Json.map("files", s.files, "dirs", s.dirs, "bytes", s.bytes, "more", s.more);
        }
        // 主题、图片、轮播按文件名认，不能乱改
        boolean kept = root.equals("themes") || root.equals("images") || root.equals("media");
        if (kept && (d.equals("mkdir") || d.equals("rename"))) throw new Halt(409, "“" + c.files.label(root) + "”里不能" + (d.equals("mkdir") ? "建文件夹" : "改名"));
        if (d.equals("mkdir")) {
            File f = c.files.resolve(root, path, true);
            if (f.exists()) throw new Halt(409, "已经有“" + f.getName() + "”了");
            if (!f.mkdirs()) throw new Halt(500, "建不了文件夹");
            c.box.info("文件", who + " 新建文件夹" + BlackBox.name(path));
            return Json.map("ok", true);
        }
        if (d.equals("rename")) {
            File f = c.files.movable(root, path);
            String to = Json.str(m, "name", "").trim();
            if (to.isEmpty() || to.contains("/")) throw new Halt(400, "名字里不能有斜杠，也不能空着");
            int i = path.lastIndexOf('/');
            File t = c.files.resolve(root, (i < 0 ? "" : path.substring(0, i + 1)) + to, true);
            if (!f.exists()) throw new Halt(404, "没有这个文件");
            // 只改大小写时，Windows 上会说已经有了，车机上没有这回事
            if (t.exists() && !t.getPath().equalsIgnoreCase(f.getPath())) throw new Halt(409, "已经有“" + to + "”了");
            if (!f.renameTo(t)) throw new Halt(500, "改不了名字");
            c.box.info("文件", who + " 把" + BlackBox.name(path) + "改名为" + BlackBox.name(to));
            DebugApi.reload(c, root);
            return Json.map("ok", true);
        }
        if (d.equals("delete")) return start("删除", m, root, null, null, who);
        if (d.equals("copy") || d.equals("move")) {
            String to = Json.str(m, "toRoot", ""), at = Json.str(m, "toPath", "");
            // 这几个文件夹对内容有要求，要从“传文件”那条路进，会检查
            if (to.equals("themes") || to.equals("images") || to.equals("media")) throw new Halt(409, "放进“" + c.files.label(to) + "”要用传文件，会先检查合不合用");
            return start(d.equals("copy") ? "复制" : "移动", m, root, to, at, who);
        }
        throw new Halt(400, "没有这个动作");
    }

    private static List<String> paths(Map<String, Object> m) throws Halt {
        List<String> l = new ArrayList<String>();
        for (Object o : Json.arr(m.get("paths"))) l.add(String.valueOf(o));
        if (l.isEmpty()) throw new Halt(400, "没有选文件");
        return l;
    }

    // ------------------------------------------------------------ 一件要做一会儿的事

    private Map<String, Object> start(final String what, Map<String, Object> m, final String root, final String toRoot, String toPath, final String who) throws Exception {
        final List<String> paths = paths(m);
        final List<File> from = new ArrayList<File>();
        final boolean copy = what.equals("复制"), drop = toRoot == null;
        for (String p : paths) {
            File f = copy ? c.files.resolve(root, p, false) : c.files.movable(root, p);
            if (!f.exists() && !FileBox.part(f).isFile()) throw new Halt(404, "没有“" + f.getName() + "”了，刷新一下再选");
            from.add(f);
        }
        final File to = drop ? null : toPath.isEmpty() ? c.files.resolve(toRoot, "", false) : c.files.resolve(toRoot, toPath, true);
        if (to != null) {
            // 根目录本身不算“写”，要另外问一次能不能写
            c.files.resolve(toRoot, (toPath.isEmpty() ? "" : toPath + "/") + "x", true);
            if (!to.isDirectory()) throw new Halt(404, "要放进去的文件夹不在了");
            for (File f : from) {
                if (inside(to, f)) throw new Halt(409, "不能放进它自己里面");
                if (!copy && f.getParentFile().equals(to)) throw new Halt(409, "本来就在这里");
            }
        }
        final Job j;
        synchronized (this) {
            if (job != null && !job.over) throw new Halt(409, "正在" + job.what + "，做完再来");
            job = j = new Job(++ids, what);
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Sum s = new Sum();
                    for (File f : from) count(f, s, Long.MAX_VALUE);
                    j.total = drop ? s.files + s.dirs : s.bytes;
                    if (copy) c.files.room(toRoot, s.bytes);
                    for (File f : from) if (drop) remove(f, j); else if (copy) copy(f, free(to, f.getName()), j); else move(f, free(to, f.getName()), j, toRoot);
                } catch (Stopped e) { j.bad = "已停下"; }
                catch (Halt e) { j.bad = e.getMessage(); }
                catch (Exception e) { j.bad = why(e); }
                finally {
                    j.endAt = c.pf.up();
                    j.over = true;
                    c.box.step("文件", who + "：" + said(j) + "（" + c.files.label(root) + BlackBox.name(paths.get(0)) + (paths.size() > 1 ? " 等" : "") + "）");
                    try { DebugApi.reload(c, root); } catch (Exception e) { c.box.crash("文件", e); }
                }
            }
        }, "files");
        t.setDaemon(true);
        t.start();
        if (waitMs > 0) t.join(waitMs);
        return Json.map("ok", true, "job", state());
    }

    private static String why(Exception e) {
        String s = String.valueOf(e.getMessage());
        return s.contains("ENOSPC") ? "空间不够" : s.contains("EROFS") || s.contains("EACCES") || s.contains("Permission") ? "系统不让动这个文件" : !(e instanceof IOException) ? e.getClass().getSimpleName() : s.indexOf('/') >= 0 ? "文件读不出来，或者存不进去" : s;
    }

    private static boolean inside(File x, File dir) { return x.equals(dir) || x.getPath().startsWith(dir.getPath() + File.separator); }

    /** 链接指向哪里都不跟过去，只当它是一个文件 */
    private static File[] children(File f) {
        if (!f.isDirectory() || Files.isSymbolicLink(f.toPath())) return null;
        File[] l = f.listFiles();
        return l == null ? new File[0] : l;
    }

    private static void count(File f, Sum s, long end) {
        if (System.nanoTime() > end) { s.more = true; return; }
        File[] l = children(f);
        if (l == null) { s.files++; s.bytes += f.length(); return; }
        s.dirs++;
        for (File x : l) count(x, s, end);
    }

    private static void go(File f, Job j) throws Stopped {
        if (j.stop) throw new Stopped();
        j.name = f.getName();
    }

    private void remove(File f, Job j) throws IOException {
        go(f, j);
        File[] l = children(f);
        if (l != null) for (File x : l) remove(x, j);
        // 没传完的那半截跟着一起走
        if (l == null) FileBox.part(f).delete();
        if (f.exists() && !f.delete() && f.exists()) throw new IOException("删不掉" + BlackBox.name(f.getName()));
        j.done++;
        if (l == null) j.n++;
    }

    private void copy(File f, File to, Job j) throws IOException {
        go(f, j);
        File[] l = children(f);
        if (l != null) {
            if (!to.isDirectory() && !to.mkdirs()) throw new IOException("建不了文件夹" + BlackBox.name(to.getName()));
            for (File x : l) copy(x, new File(to, x.getName()), j);
            return;
        }
        File part = free(to.getParentFile(), to.getName() + ".part");
        boolean ok = false;
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                FileOutputStream o = new FileOutputStream(part);
                try {
                    byte[] b = new byte[131072];
                    for (int n; (n = in.read(b)) > 0; ) {
                        if (j.stop) throw new Stopped();
                        o.write(b, 0, n);
                        j.done += n;
                    }
                    o.getFD().sync();
                } finally { o.close(); }
            } finally { in.close(); }
            if (part.length() != f.length() || !part.renameTo(to)) throw new IOException("存不进去");
            to.setLastModified(f.lastModified());
            ok = true;
        } finally { if (!ok) part.delete(); }
        j.n++;
    }

    /** 同一块存储里改个名字就行，换到别的存储要先复制，全部到了再删原来的 */
    private void move(File f, File to, Job j, String toRoot) throws IOException, Halt {
        go(f, j);
        Sum s = new Sum();
        count(f, s, Long.MAX_VALUE);
        if (f.renameTo(to)) { j.done += s.bytes; j.n += s.files; return; }
        c.files.room(toRoot, s.bytes);
        copy(f, to, j);
        Sum t = new Sum();
        count(f, t, Long.MAX_VALUE);
        if (t.files != s.files || t.bytes != s.bytes) throw new IOException("复制的时候里面的文件变了，原来的先留着");
        int n = j.n;
        long done = j.done;
        remove(f, j);
        j.n = n;
        j.done = done;
    }

    /** 已经有同名的，就叫“名字 (2)” */
    static File free(File dir, String name) {
        File f = new File(dir, name);
        int dot = name.lastIndexOf('.');
        String a = dot > 0 ? name.substring(0, dot) : name, b = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; f.exists(); i++) f = new File(dir, a + " (" + i + ")" + b);
        return f;
    }
}
