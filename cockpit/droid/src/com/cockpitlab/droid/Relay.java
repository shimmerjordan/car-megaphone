package com.cockpitlab.droid;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;

import java.io.File;

/**
 * 换了版本以后重新打开应用。单独一个进程，等旧进程没了再开界面，不然系统会把界面交给旧进程。
 * 跑的永远是装着的那一版里的代码，类名写在清单里，以后不能改。
 */
public final class Relay extends Activity {
    static final String PROCESS = ":relay";

    /** 从旧进程里调用。返回以后很快会被结束掉，最多等五秒 */
    static void go(Context c) {
        c.startActivity(new Intent(c, Relay.class).putExtra("pid", Process.myPid()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        SystemClock.sleep(5000);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final int old = getIntent().getIntExtra("pid", 0);
        new Thread(() -> {
            if (old > 0 && old != Process.myPid()) {
                Process.killProcess(old);
                for (int i = 0; i < 60 && new File("/proc/" + old).exists(); i++) SystemClock.sleep(50);
            }
            startActivity(Intent.makeRestartActivityTask(getPackageManager().getLaunchIntentForPackage(getPackageName()).getComponent()));
            SystemClock.sleep(1500);
            Process.killProcess(Process.myPid());
        }, "relay").start();
    }
}
