package com.cockpitlab.car;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.webkit.WebView;

import com.cockpitlab.core.Cockpit;

/** 进程里唯一的一套座舱：界面、服务、开机启动都从这里拿。 */
public final class App extends Application {
    private Cockpit cockpit;
    private AndroidPlatform platform;
    private Sources sources;
    /** 车机正常关机会先说一声。没听到就没了的，是突然断的 */
    private final BroadcastReceiver off = new BroadcastReceiver() {
        @Override public void onReceive(Context x, Intent i) { if (cockpit != null) cockpit.past.bye("随车机关机"); }
    };

    static App of(Context c) { return (App) c.getApplicationContext(); }

    @Override public void onCreate() {
        super.onCreate();
        // 几个进程都用网页内核，各存各的，不能共用一个文件夹
        if (Build.VERSION.SDK_INT >= 28) {
            String p = getProcessName();
            int k = p.indexOf(':');
            if (k > 0) WebView.setDataDirectorySuffix(p.substring(k + 1));
        }
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                Cockpit c = cockpit;
                if (c != null) { c.box.crash("线程 " + t.getName(), e); c.past.bye("崩溃了：" + e.getClass().getSimpleName()); }
            } finally { old.uncaughtException(t, e); }
        });
    }

    /** 主线程调用 */
    Cockpit cockpit() {
        if (cockpit == null) {
            AGfx.init(this);
            platform = new AndroidPlatform(this);
            cockpit = new Cockpit(platform);
            platform.attach(cockpit);
            AGfx.images(cockpit.themes.images());
            // 开机自己起来的，也先当作没人打开。打开应用的话，界面马上会说
            cockpit.behind();
            cockpit.start();
            sources = new Sources(this, cockpit);
            sources.start();
            registerReceiver(off, new IntentFilter(Intent.ACTION_SHUTDOWN));
        }
        return cockpit;
    }

    boolean running() { return cockpit != null; }
    AndroidPlatform platform() { return platform; }
    Sources sources() { return sources; }

    void wake(String action) {
        startForegroundService(new Intent(this, CockpitService.class).setAction(action));
    }

    void shutdown() {
        if (cockpit == null) return;
        unregisterReceiver(off);
        sources.stop();
        cockpit.stop();
        platform.release();
        cockpit = null;
        platform = null;
        sources = null;
    }
}
