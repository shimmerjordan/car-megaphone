package com.cockpitlab.core.cam;

import com.cockpitlab.core.guard.Prefs;

import java.io.File;
import java.io.IOException;

/**
 * 录像程序刚停、刚崩的那十几秒，安卓这边先别开显卡里的解码器、编码器。
 *
 * 那边的程序没了，它用过的视频硬件十五秒以后才有人收拾（见 AroundPlan）。实车上有一次正好在这期间开了解码器：
 * 视频硬件当场坏了，仪表卡了十几秒，安卓从此解不出任何视频，要重启车机才好。
 *
 * 座舱把录像程序在不在跑、最近一次什么时候没的，记在应用目录里的一个小文件里。仪表、HUD 的画面和鸣野自己都是别的进程，放视频以前来问一声。
 * 换新版正好撞在这十几秒里：旧的刚停掉录像，新的马上就起来。所以上一个进程记下的也算数。
 */
public final class VideoRest {
    private static final String NAME = "video-rest", RUNS = "1";

    private final File at;
    private final String boot;
    private final boolean near;
    /** 到这时候就收拾好了，开机后多少毫秒 */
    private volatile long till;
    private boolean runs;

    /** 座舱刚起来。now 是开机后多少毫秒；used 是这台车看过摄像头：没有记录的话，当上一版刚刚才停掉 */
    VideoRest(File dir, String boot, long now, boolean used) {
        at = new File(dir, NAME);
        this.boot = boot;
        String[] a = read(dir);
        near = a == null || a[2].equals(boot);
        // 上一个进程没来得及说停了没有的，当它们刚没
        if (a == null ? used : near && a[0].equals(RUNS)) till = now + AroundPlan.EMPTY;
        else if (a != null && near) till = sane(a[1], now);
        save();
    }

    /** 上一个进程是这次开机以来的。说不准的也算 */
    boolean near() { return near; }

    long till() { return till; }

    /** 现在有没有录像程序在跑；最近一次没了的，到 till 才收拾好 */
    void say(boolean runs, long till) {
        if (runs == this.runs && till <= this.till) return;
        this.runs = runs;
        this.till = Math.max(this.till, till);
        save();
    }

    private void save() {
        try { Prefs.writeAtomic(at, ((runs ? RUNS : "0") + " " + till + " " + boot).getBytes("UTF-8")); }
        catch (IOException e) { /* 存储满了。这个进程自己还记得 */ }
    }

    /**
     * 还要等多久才能开，毫秒，0 是现在就能开。哪个进程都能问，dir 是座舱的目录，now 是开机后多少毫秒。
     * born 是来问的进程什么时候起来的：它可能比座舱起得早，那时没有记录、记着还在跑的，都当是刚没。座舱起来以后才有的进程给 0
     */
    public static long left(File dir, String boot, long now, long born) {
        String[] a = read(dir);
        boolean here = a != null && a[2].equals(boot);
        long t = here ? sane(a[1], now) : 0;
        if (born > 0 && (a == null || here && a[0].equals(RUNS))) t = Math.max(t, born + AroundPlan.EMPTY);
        return Math.max(0, t - now);
    }

    /** 最多也就是刚没。再往后的是钟对不上，不算 */
    private static long sane(String till, long now) { long t = Long.parseLong(till); return t - now > AroundPlan.EMPTY ? 0 : t; }

    /** 在不在跑、到什么时候、哪一次开机。没有记录、读不懂是 null */
    private static String[] read(File dir) {
        File f = new File(dir, NAME);
        try {
            String[] a = f.isFile() ? Prefs.read(f).split(" ", 3) : new String[0];
            return a.length == 3 && a[1].matches("\\d{1,15}") ? a : null;
        } catch (IOException e) { return null; }
    }
}
