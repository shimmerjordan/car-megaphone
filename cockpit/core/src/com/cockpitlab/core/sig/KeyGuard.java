package com.cockpitlab.core.sig;

import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Map;

/**
 * 问适配服务之前先记一笔，问了一阵没出事再划掉。下次启动时还没划掉的：
 * 车机重启过，就锁住，等人点“再试”；只是应用没了，就歇一会儿再问，一次比一次久，第三次也锁住。
 *
 * 单独一个小文件，不和设置放在一起。直接写、马上落盘：先写临时文件再改名的话，改名要过几秒才落盘，车机这时候重启就看不见了。
 * 写到一半断了电，内容读不懂，也当成没划掉。
 */
public final class KeyGuard {
    public static final String BOOT = "上次读的时候，车机重启了。自己熄火或者刚更新的话，点“再试”就行";
    public static final String GONE = "读着的时候应用连着退出了三次，先不读了。点“再试”接着读";
    /** 应用没了，第几次要歇多久再问。隔了半小时以上的不算“又” */
    private static final long[] REST = {30000, 120000};
    private static final long AGO = 1800000;

    private final File file;
    private final Guard.Clock clock;
    private boolean marked;
    private String lock = "", note;
    private int n;
    private long rest, at;

    public KeyGuard(File dir, Guard.Clock clock) {
        file = new File(dir, "keys.mark");
        this.clock = clock;
        if (!file.isFile()) return;
        Map<String, Object> m;
        try { m = Json.parseObj(Prefs.read(file)); }
        catch (IOException e) { m = Json.map("asking", true); }
        catch (Json.ParseError e) { m = Json.map("asking", true); }
        lock = Json.str(m, "lock", "");
        long now = clock.up();
        boolean same = clock.bootId().equals(Json.str(m, "boot", "")), asking = Json.bool(m, "asking", false);
        at = same ? (long) Json.num(m, "at", 0) : 0;
        n = same && now - at < AGO ? (int) Json.num(m, "n", 0) : 0;
        if (asking && !same) lock = BOOT;
        // 换版本时系统会先把正在跑的收掉，不算
        else if (asking && clock.installId().equals(Json.str(m, "app", ""))) {
            at = now;
            if (++n > REST.length) lock = GONE;
        }
        if (!lock.isEmpty()) n = 0;
        if (n > 0) rest = at + REST[n - 1];
        if (!asking) return;
        note = !lock.isEmpty() ? lock : n > 0 ? "上次读着的时候应用退出了" + (n > 1 ? "，连着第 " + n + " 次" : "") + "，" + REST[n - 1] / 1000 + " 秒后再读" : null;
        write(false);
    }

    /** 锁住的原因，没锁是空的 */
    public synchronized String lock() { return lock; }
    /** 到这时才接着问 */
    public synchronized long rest() { return rest; }
    /** 启动时看出了什么，要记进日志。没有是 null */
    public String note() { return note; }
    synchronized boolean marked() { return marked; }

    /** 要开始问了，先记一笔。没存进去返回 false，那就不能问 */
    public synchronized boolean begin() {
        if (!marked) marked = write(true);
        return marked;
    }

    /** 划掉。good 是问了一阵都没事，不是半路停下 */
    public synchronized void end(boolean good) {
        if (good) n = 0;
        if (!marked) return;
        marked = false;
        write(false);
    }

    /** 仿真器用它模拟断电和崩溃：那一笔留着 */
    synchronized void kill() { marked = false; }

    /** 人点了“再试”。还有一句没回来的话，那一笔留着 */
    public synchronized void again() {
        lock = "";
        rest = n = 0;
        write(marked);
    }

    private boolean write(boolean asking) {
        try {
            FileOutputStream o = new FileOutputStream(file);
            try {
                o.write(Json.write(Json.map("asking", asking, "boot", clock.bootId(), "app", clock.installId(), "n", n, "at", at, "lock", lock)).getBytes("UTF-8"));
                o.getFD().sync();
            } finally { o.close(); }
            return true;
        } catch (IOException e) { return false; }
    }
}
