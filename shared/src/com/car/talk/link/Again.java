package com.car.talk.link;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import java.io.File;

/**
 * 重启自己，换上新版。界面开着时要接力：这个界面在另一个进程里，它让旧的进程退出，再把界面打开，打开的就是新版。
 * 清单里要写 android:process=":again"。
 */
public final class Again extends Activity {
    /** 重启之前要问的 */
    public interface Host {
        /** 正在出声、录音、传东西 */
        boolean busy();
        /** 正在前面的界面，没有就是 null */
        Activity ui();
        /** 就要重启了，先收拾一下。不在主线程上，可以等 */
        default void before() { }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable job;

    /** 等闲下来就重启。界面不在前面时只结束自己：后台服务系统会重新拉起来，拉起来的就是新版 */
    public static synchronized void soon(final Host h) {
        if (job != null) return;
        job = new Runnable() {
            @Override public void run() { if (h.busy()) MAIN.postDelayed(this, 1500); else now(h); }
        };
        MAIN.postDelayed(job, 900);
    }

    public static void now(final Host h) {
        new Thread(new Runnable() { @Override public void run() { h.before(); go(h); } }, "again").start();
    }
    private static void go(final Host h) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                Activity a = h.ui();
                Log.i("Again", a == null ? "界面不在前面，结束自己换上新版" : "重启，换上新版");
                Log.flush(500);
                if (a == null) Process.killProcess(Process.myPid());
                else a.startActivity(new Intent(a, Again.class).putExtra("pid", Process.myPid()).putExtra("ui", a.getComponentName()).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
            }
        });
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pid = getIntent().getIntExtra("pid", 0);
        ComponentName ui = getIntent().getParcelableExtra("ui");
        if (pid > 0 && pid != Process.myPid()) {
            Process.killProcess(pid);
            /* 等它真的没了再开，不然系统会把界面派给正在退出的那个 */
            for (int i = 0; i < 60 && new File("/proc/" + pid).exists(); i++) try { Thread.sleep(25); } catch (InterruptedException ignore) { }
        }
        if (ui != null) startActivity(Intent.makeRestartActivityTask(ui).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
        finish();
        overridePendingTransition(0, 0);
        Runtime.getRuntime().exit(0);
    }
}
