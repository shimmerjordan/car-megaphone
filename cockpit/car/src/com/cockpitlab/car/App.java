package com.cockpitlab.car;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.webkit.WebView;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.droid.Pack;

import java.util.concurrent.TimeoutException;

/**
 * 座舱这一块在自己进程里唯一的一套：界面、服务都从这里拿。
 *
 * 它和鸣野装在同一个安装包里，但从来不在鸣野的主进程里跑：核心在 :cockpit，两块副屏的画面在 :cluster 和 :hud。
 * 这样座舱卡死、崩了、自己结束自己，都碍不着喊话。
 */
public final class App extends ContextWrapper {
    private static App one;
    private static volatile Host host;

    private Cockpit cockpit;
    private AndroidPlatform platform;
    private Sources sources;
    private Slim slim;
    /** 收拾过了，进程马上就走，别再建一份 */
    boolean gone;
    /** 车机正常关机会先说一声。没听到就没了的，是突然断的 */
    private final BroadcastReceiver off = new BroadcastReceiver() {
        @Override public void onReceive(Context x, Intent i) { if (cockpit != null) cockpit.past.bye("随车机关机"); }
    };

    private App(Context c) { super(c); }

    static synchronized App of(Context c) {
        if (one == null) one = new App(c.getApplicationContext());
        return one;
    }

    static Host host() { return host; }

    /** 座舱的进程一起来就调一次，比任何界面、服务都早。proc 是进程名冒号后面那一截 */
    public static void enter(Context app, String proc, final Host h) {
        host = h;
        Pack.from(new Pack.Source() { @Override public java.io.InputStream open(String path) throws java.io.IOException { return h.open(path); } });
        // 几个进程都用网页内核，各存各的，不能共用一个文件夹
        if (Build.VERSION.SDK_INT >= 28) WebView.setDataDirectorySuffix(proc);
        final App a = of(app);
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            // 显卡停住的时候，系统回收一个关掉的窗口超过 10 秒，就会把进程结束掉。东西没坏，缓过来就好了，接着用
            if (e instanceof TimeoutException && t.getName().equals("FinalizerWatchdogDaemon")) {
                if (a.cockpit != null) a.cockpit.box.warn("系统", "回收得太慢，接着用：" + e.getMessage());
                return;
            }
            try {
                Cockpit c = a.cockpit;
                if (c != null) { c.box.crash("线程 " + t.getName(), e); c.past.bye("崩溃了：" + e.getClass().getSimpleName()); }
            } finally { old.uncaughtException(t, e); }
        });
    }

    /**
     * 读歌名、方向盘加热这两个服务一被系统拉起来就叫。仪表盘关掉以后，系统还会为它们起进程：什么都不做，马上走。
     * 系统会再试，一次比一次隔得久（1 秒、4 秒、16 秒……），每次都这样走掉。CockpitService 也在的话，由它自己收拾。
     */
    static void spare() {
        if (host.wanted()) return;
        new Handler(Looper.getMainLooper()).postDelayed(() -> { if (!host.wanted() && (one == null || one.cockpit == null)) Process.killProcess(Process.myPid()); }, 500);
    }

    /** 主线程调用 */
    Cockpit cockpit() {
        if (cockpit == null) {
            AGfx.init(this);
            platform = new AndroidPlatform(this);
            cockpit = new Cockpit(platform);
            platform.attach(cockpit);
            AGfx.images(cockpit.themes.images());
            // 开机自己起来的，也先当作没人打开。打开界面的话，鸣野马上会说
            cockpit.behind();
            cockpit.start();
            sources = new Sources(this, cockpit);
            sources.start();
            slim = new Slim(cockpit);
            slim.start();
            registerReceiver(off, new IntentFilter(Intent.ACTION_SHUTDOWN));
        }
        return cockpit;
    }

    boolean running() { return cockpit != null; }
    AndroidPlatform platform() { return platform; }
    Sources sources() { return sources; }
    Slim slim() { return slim; }

    void shutdown() {
        if (cockpit == null) return;
        unregisterReceiver(off);
        slim.stop();
        sources.stop();
        cockpit.stop();
        platform.release();
        cockpit = null;
        platform = null;
        sources = null;
        slim = null;
    }
}
