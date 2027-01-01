package com.cockpitlab.core.log;

import com.cockpitlab.core.json.Json;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 黑匣子日志。车机突然重启时普通日志会丢，所以关键步骤写完立刻落盘（fsync），重启后还能看到最后一步在做什么。
 * 普通记录只进内存排队，由后台线程每 0.1 秒写一次，不让界面等磁盘。
 */
public final class BlackBox {
    public static final int INFO = 0;
    public static final int WARN = 1;
    public static final int BAD = 2;
    private static final int RING = 1500;
    private static final long MAX_FILE = 1024 * 1024;
    private static final int MAX_FILES = 8;
    private static final int TAIL_LINES = 300;
    private static final int TAIL_BYTES = 96 * 1024;

    /** 局域网和虚拟局域网的地址。车机里面几台机器之间的 193.18 不算 */
    private static final Pattern LAN = Pattern.compile("(?<![\\d.])(10|100|172|192)(\\.\\d{1,3}){3}(?![\\d.])"), NAME = Pattern.compile("『[^』]*』"),
            // 0.4.0 及以前没有把文件名包起来，按当时的三句话认
            OLD = Pattern.compile(" (传来|删除了|请求安装) (?:[^\"\\\\\n]|\\\\[\"\\\\/])+"),
            PATH = Pattern.compile("(/storage|/sdcard|content:/)/(?:[^\"\\\\\n:：)]|\\\\[\"\\\\/])+");

    public interface Clock { long wall(); }

    public static final class Line {
        public final long seq, wall;
        public final int level;
        public final String tag, msg;

        Line(long seq, long wall, int level, String tag, String msg) {
            this.seq = seq;
            this.wall = wall;
            this.level = level;
            this.tag = tag;
            this.msg = msg;
        }

        public Map<String, Object> toMap() {
            return Json.map("seq", seq, "t", wall, "lv", level, "tag", tag, "msg", msg);
        }
    }

    private final File dir;
    private final Clock clock;
    private final Line[] ring = new Line[RING];
    private long seq;
    private List<Line> queue = new ArrayList<Line>();
    /** 以下由 disk 锁保护。拿着它的时候可以再拿 this，反过来不行 */
    private final Object disk = new Object();
    private FileOutputStream out;
    private File cur;
    private long size;
    private volatile String writeError;

    /** 用户自己起的名字，比如文件名。写进日志时都包上，交给别人之前认得出来 */
    public static String name(String s) { return "『" + s.replace("』", "") + "』"; }

    /** 交给别人之前：用户的文件名和局域网地址都去掉 */
    public static String clean(String s) {
        s = OLD.matcher(NAME.matcher(s).replaceAll("『…』")).replaceAll(" $1『…』");
        return LAN.matcher(PATH.matcher(s).replaceAll("$1/…")).replaceAll("局域网地址");
    }

    public BlackBox(File dir, Clock clock) {
        this.dir = dir;
        this.clock = clock;
        dir.mkdirs();
        loadTail();
    }

    /** 读回上次运行的最后几百条，重启后在“记录”页直接能看到出事前在做什么 */
    private void loadTail() {
        File[] f = files();
        List<Line> keep = new ArrayList<Line>();
        for (int i = f.length - 1; i >= 0 && i >= f.length - 3 && keep.size() < TAIL_LINES; i--) {
            List<Line> part = tail(f[i]);
            int from = Math.max(0, part.size() - (TAIL_LINES - keep.size()));
            keep.addAll(0, part.subList(from, part.size()));
        }
        for (Line l : keep) {
            seq++;
            ring[(int) (seq % RING)] = new Line(seq, l.wall, l.level, l.tag, l.msg);
        }
    }

    private static List<Line> tail(File f) {
        List<Line> a = new ArrayList<Line>();
        try {
            RandomAccessFile r = new RandomAccessFile(f, "r");
            try {
                long from = Math.max(0, r.length() - TAIL_BYTES);
                byte[] b = new byte[(int) (r.length() - from)];
                r.seek(from);
                r.readFully(b);
                String[] s = new String(b, "UTF-8").split("\n");
                // 从半截开始读的第一行、断电时没写完的最后一行都可能残缺，解析不了就跳过
                for (int i = from > 0 ? 1 : 0; i < s.length; i++) {
                    try {
                        Map<String, Object> m = Json.parseObj(s[i]);
                        a.add(new Line(0, (long) Json.num(m, "t", 0), (int) Json.num(m, "lv", 0), Json.str(m, "tag", ""), Json.str(m, "msg", "")));
                    } catch (Json.ParseError e) { /* 残缺的行 */ }
                }
            } finally { r.close(); }
        } catch (IOException e) { /* 读不出旧日志不影响这次运行 */ }
        return a;
    }

    public void info(String tag, String msg) { add(INFO, tag, msg, false); }
    public void warn(String tag, String msg) { add(WARN, tag, msg, false); }
    public void bad(String tag, String msg) { add(BAD, tag, msg, true); }
    /** 关键步骤：级别普通，但立刻落盘 */
    public void step(String tag, String msg) { add(INFO, tag, msg, true); }

    public void crash(String where, Throwable t) { add(BAD, "崩溃", where + "\n" + stack(t), true); }

    /** 一个线程此刻停在哪里 */
    public static String frames(Thread t) {
        if (t == null) return "";
        StringBuilder b = new StringBuilder();
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length && i < 25; i++) b.append("  at ").append(st[i]).append('\n');
        return b.toString();
    }

    public static String stack(Throwable t) {
        StringBuilder b = new StringBuilder();
        for (int depth = 0; t != null && depth < 5; depth++, t = t.getCause()) {
            b.append(depth == 0 ? "" : "原因：").append(t.getClass().getName()).append(": ").append(t.getMessage()).append('\n');
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < st.length && i < 25; i++) b.append("  at ").append(st[i]).append('\n');
        }
        return b.toString();
    }

    private void add(int level, String tag, String msg, boolean now) {
        if (msg == null) msg = "null";
        if (msg.length() > 8000) msg = msg.substring(0, 8000) + "…";
        synchronized (this) {
            Line l = new Line(++seq, clock.wall(), level, tag, msg);
            ring[(int) (l.seq % RING)] = l;
            queue.add(l);
        }
        if (now) flush(true);
    }

    /** 把排队的记录写进文件。有警告或错误时一并落盘 */
    public void flush() { flush(false); }

    private void flush(boolean sync) {
        synchronized (disk) {
            List<Line> q;
            synchronized (this) {
                if (queue.isEmpty()) return;
                q = queue;
                queue = new ArrayList<Line>();
            }
            try {
                if (out == null || size > MAX_FILE) roll();
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                for (Line l : q) {
                    b.write((Json.write(l.toMap()) + "\n").getBytes("UTF-8"));
                    sync |= l.level > INFO;
                }
                b.writeTo(out);
                size += b.size();
                if (sync) out.getFD().sync();
            } catch (IOException e) {
                // 存储满了也不能影响仪表显示，只记下原因
                writeError = e.toString();
                closeQuietly();
            }
        }
    }

    private void roll() throws IOException {
        closeQuietly();
        File[] old = files();
        for (int i = 0; i <= old.length - MAX_FILES; i++) old[i].delete();
        // 用序号命名：车机刚开机时间常常不准，按时间命名会排错先后
        int n = old.length == 0 ? 1 : number(old[old.length - 1]) + 1;
        cur = new File(dir, String.format("box-%08d.jsonl", n));
        out = new FileOutputStream(cur, true);
        size = cur.length();
    }

    private static int number(File f) {
        try { return Integer.parseInt(f.getName().substring(4, 12)); } catch (RuntimeException e) { return 0; }
    }

    private void closeQuietly() {
        try { if (out != null) out.close(); } catch (IOException e) { writeError = e.toString(); }
        out = null;
    }

    public File[] files() {
        File[] f = dir.listFiles();
        if (f == null) return new File[0];
        List<File> keep = new ArrayList<File>();
        for (File x : f) if (x.getName().startsWith("box-") && x.getName().endsWith(".jsonl")) keep.add(x);
        File[] r = keep.toArray(new File[0]);
        Arrays.sort(r);
        return r;
    }

    /** 序号大于 after 的记录，最多 limit 条，时间从早到晚 */
    public synchronized List<Line> after(long after, int limit) {
        List<Line> a = new ArrayList<Line>();
        long from = Math.max(after + 1, Math.max(1, seq - RING + 1));
        if (seq - from + 1 > limit) from = seq - limit + 1;
        for (long s = from; s <= seq; s++) {
            Line l = ring[(int) (s % RING)];
            if (l != null && l.seq == s) a.add(l);
        }
        return a;
    }

    public synchronized long lastSeq() { return seq; }
    public String writeError() { return writeError; }

    public void close() {
        flush();
        synchronized (disk) { closeQuietly(); }
    }
}
