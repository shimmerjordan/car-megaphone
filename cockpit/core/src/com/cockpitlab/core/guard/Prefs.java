package com.cockpitlab.core.guard;

import com.cockpitlab.core.json.Json;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 设置和投屏标记的存储。每次改动都先写临时文件、落盘、再改名，
 * 所以车机在任何一刻断电，留下的都是完整的旧内容或完整的新内容。
 *
 * 内存和磁盘分两把锁：界面每一帧都要读设置，读取绝不能等别的线程写盘。
 */
public final class Prefs {
    private final File file;
    private final Object disk = new Object();
    private Map<String, Object> data = new LinkedHashMap<String, Object>();
    private String error;
    private long version, saved;
    private volatile long slowest;
    private volatile boolean closed;

    public Prefs(File file) {
        this.file = file;
        File dir = file.getParentFile();
        if (dir != null) dir.mkdirs();
        if (!file.exists()) return;
        try { data = Json.parseObj(patient(file)); }
        catch (Exception e) {
            // 读坏了就当全新安装：默认什么都不投屏，这是安全的一侧
            error = "设置文件读不出来，已恢复默认：" + e.getMessage();
            data = new LinkedHashMap<String, Object>();
        }
    }

    /** Windows 上文件正被换掉的那一瞬间打不开，等一下再读 */
    private static String patient(File f) throws IOException {
        for (int i = 0; ; i++) {
            try { return read(f); }
            catch (IOException e) {
                if (i == 5) throw e;
                try { Thread.sleep(20); } catch (InterruptedException x) { Thread.currentThread().interrupt(); throw e; }
            }
        }
    }

    public static String read(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toString("UTF-8");
        } finally { in.close(); }
    }

    /** 先写临时文件再改名 */
    public static void writeAtomic(File f, byte[] body) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        FileOutputStream o = new FileOutputStream(tmp);
        try {
            o.write(body);
            o.getFD().sync();
        } finally { o.close(); }
        if (tmp.renameTo(f)) return;
        // Windows 上目标存在时上面那句会失败。不能先删再改名：中间有一段没有文件，别人这时来读会当成全新安装
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    public synchronized String error() { return error; }
    public synchronized String str(String k, String def) { return Json.str(data, k, def); }
    public synchronized double num(String k, double def) { return Json.num(data, k, def); }
    public synchronized boolean bool(String k, boolean def) { return Json.bool(data, k, def); }
    public synchronized Object raw(String k) { return data.get(k); }

    /** 只改内存，不碰磁盘。放进来的 Map 和 List 之后不能再改。返回值交给 flush */
    public synchronized long put(Object... kv) {
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] == null) data.remove(String.valueOf(kv[i]));
            else data.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return ++version;
    }

    /** 等到 want 这一版落盘。返回 false 表示没写进存储 */
    public boolean flush(long want) {
        synchronized (disk) {
            if (closed) return false;
            byte[] body;
            long v;
            synchronized (this) {
                // 排队的时候别的线程已经把更新的内容一起写了
                if (saved >= want) return true;
                body = utf8(Json.pretty(data));
                v = version;
            }
            long t = System.nanoTime();
            try {
                writeAtomic(file, body);
                synchronized (this) { saved = v; }
                return true;
            } catch (IOException e) {
                synchronized (this) { error = "设置没有存进去：" + e.getMessage(); }
                return false;
            } finally { slowest = Math.max(slowest, (System.nanoTime() - t) / 1000000); }
        }
    }

    /** 一次改多个键，只落盘一次。值为 null 表示删除。返回 false 表示没写进存储。 */
    public boolean set(Object... kv) { return flush(put(kv)); }

    /** 不再写盘。仿真器里应用“退出”后线程还在，不能让它们改下一次启动用的文件 */
    public void close() { closed = true; }

    /** 最慢的一次写盘花了多少毫秒，诊断用 */
    public long slowest() { return slowest; }

    private static byte[] utf8(String s) {
        try { return s.getBytes("UTF-8"); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }
}
