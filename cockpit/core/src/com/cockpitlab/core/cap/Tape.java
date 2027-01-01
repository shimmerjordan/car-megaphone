package com.cockpitlab.core.cap;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 时间线：QNX 日志、车辆属性、设置、广播、车速，还有“第几步开始做、什么时候做完”，全记在同一条时间轴上。
 * 每行是“类型 毫秒 内容”，毫秒从开始采集算起。直接写普通文本，每秒落一次文件、每五秒落一次盘，车机突然断电最多丢几秒。
 */
public final class Tape implements Closeable {
    /** Q=QNX 日志，C=总线报文，K=适配服务的回答，M=步骤，P=车辆属性，S=设置，B=广播，D=显示屏，G=定位等应用自己的数据，L=安卓日志，N=采集自己的话 */
    public static final char QNX = 'Q', FRAME = 'C', KEY = 'K', MARK = 'M', PROP = 'P', SET = 'S', CAST = 'B', DISPLAY = 'D', FEED = 'G', LOGCAT = 'L', NOTE = 'N';
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    /** 一条时间线最多这么大。行车一小时约五六十兆 */
    private static final long MAX = 220L << 20;

    public interface Clock { long up(); }

    private final Clock clock;
    private final long zero;
    private final FileOutputStream file;
    private final BufferedOutputStream out;
    private final Map<Character, Integer> count = new LinkedHashMap<Character, Integer>();
    private long size, flushed, synced;
    private String last = "", error;
    private boolean closed;

    Tape(File f, Clock clock) throws IOException {
        this.clock = clock;
        zero = clock.up();
        file = new FileOutputStream(f);
        out = new BufferedOutputStream(file, 65536);
    }

    /** 正常的文字，先涂掉个人信息 */
    public void put(char type, String text) { add(type, Qnx.raw(Mask.text(text))); }

    /** 从 QNX 按单字节读来的一行 */
    public void raw(char type, String line) { add(type, Mask.raw(line)); }

    /** 总线上的一条：“111 0a1b…”，编号和内容都是十六进制。up 是收到它的时刻。像车架号的字，读总线的那边已经涂掉了 */
    public void frame(long up, int at, byte[] b, int n) {
        StringBuilder s = new StringBuilder(4 + n * 2).append(Integer.toHexString(at)).append(' ');
        for (int i = 0; i < n; i++) s.append(HEX[b[i] >> 4 & 15]).append(HEX[b[i] & 15]);
        add(Math.max(0, up - zero), FRAME, s.toString());
    }

    private void add(char type, String raw) { add(ms(), type, raw); }

    private synchronized void add(long ms, char type, String raw) {
        if (closed || error != null) return;
        if (raw.length() > 4000) raw = raw.substring(0, 4000);
        byte[] b = (type + " " + ms + " " + raw.replace('\n', ' ').replace('\r', ' ') + "\n").getBytes(Qnx.LATIN);
        try {
            if (size + b.length > MAX) { error = "时间线太长，后面的没有记"; return; }
            out.write(b);
            size += b.length;
            Integer k = count.get(type);
            count.put(type, k == null ? 1 : k + 1);
            if (type == QNX) last = raw;
        } catch (IOException e) { error = "写不进存储：" + e.getMessage(); }
    }

    /** 由采集线程每秒叫一次 */
    synchronized void flush() {
        if (closed) return;
        long now = clock.up();
        try {
            if (now - flushed >= 1000) { flushed = now; out.flush(); }
            if (now - synced >= 5000) { synced = now; file.getFD().sync(); }
        } catch (IOException e) { error = "写不进存储：" + e.getMessage(); }
    }

    public long ms() { return clock.up() - zero; }
    public synchronized int count(char type) { Integer k = count.get(type); return k == null ? 0 : k; }
    public synchronized long size() { return size; }
    public synchronized String error() { return error; }
    /** 最近一行 QNX 日志，给人看的 */
    public synchronized String last() { return Qnx.human(last); }

    synchronized Map<String, Object> counts() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (Map.Entry<Character, Integer> e : count.entrySet()) m.put(String.valueOf(e.getKey()), e.getValue());
        return m;
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        try { out.flush(); file.getFD().sync(); } catch (IOException e) { if (error == null) error = "写不进存储：" + e.getMessage(); }
        try { out.close(); } catch (IOException e) { /* 上面已经记过 */ }
    }
}
