package com.car.talk;

import android.app.Application;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Log;
import com.car.talk.link.Update;
import com.cockpitlab.core.log.LastRun;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/** 不管是界面、悬浮球服务还是开机广播把软件拉起来的，都先把运行记录打开 */
public final class App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        /* 座舱在另外几个进程里跑（:cockpit、:cluster、:hud），鸣野的东西一样都不在那边起来 */
        String name = Build.VERSION.SDK_INT < 28 ? "" : getProcessName();
        if (name.indexOf(':') > 0) { com.cockpitlab.car.App.enter(this, name.substring(name.indexOf(':') + 1), new CockpitHost(this)); return; }
        /* 车机睡着的时候也要走：睡了一夜，昨晚响过多久就不该再算 */
        Fuse.clock = new Fuse.Clock() { @Override public long ms() { return SystemClock.elapsedRealtime(); } };
        Log.open(new File(getFilesDir(), "log"), "==== 车机端 " + AppVersion.TEXT + " 启动，" + Build.MANUFACTURER + " " + Build.MODEL + "，Android " + Build.VERSION.RELEASE + "，系统 " + Build.DISPLAY
                + "，车机开了 " + SystemClock.elapsedRealtime() / 60000 + " 分钟");
        Log.i("更新", Update.about(this));
        new Thread(Log.safe("看上次怎么没的", new Runnable() { @Override public void run() { fell(); } }), "fell").start();
    }

    /**
     * 上次要是崩了，系统另外记着一份，抄进运行记录：不是 Java 出的错（显卡、解码器那些）只有那里有，车机一重启就没了。
     * 不用权限，只看得到自己的；座舱那几个进程的也在里面。
     */
    private void fell() {
        SystemClock.sleep(4000);            // 系统可能正在写；也别和刚启动的活抢
        SharedPreferences sp = getSharedPreferences("cartalk", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        List<String> all = new ArrayList<String>();
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-b", "crash", "-v", "threadtime", "-t", "600").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"))) { for (String l; (l = r.readLine()) != null; ) all.add(l); }
        } catch (IOException e) { Log.w("闪退", "系统的崩溃记录读不到: " + e); return; }
        StringBuilder b = new StringBuilder();
        for (String l : LastRun.crashes(all, Math.max(now - SystemClock.elapsedRealtime(), sp.getLong("fell_at", 0)), now)) b.append('\n').append(l);
        sp.edit().putLong("fell_at", now).apply();
        if (b.length() > 0) Log.e("闪退", "上次系统记下的" + b);
    }
}
