package com.cockpitlab.droid;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import com.cockpitlab.core.up.Slots;

import java.io.File;

import dalvik.system.DelegateLastClassLoader;

/**
 * 系统造界面、服务这些部件之前都先来问这里，所以能决定用哪一份代码：装着的，还是自己下载来的新版。
 * 该用哪一份记在 Slots 里。新版闪退了、界面一直不出来，也由这里退回上一份。
 *
 * 安卓 9 起才有这个入口。更早的系统一直跑装着的，更新走系统的安装界面。
 *
 * 管事的永远是装着的那一版里的这个类，后来的新版都由它加载。所以这个类、Self、Relay、MainActivity 的名字和下面的 AT 以后都不能改，也别在这里做别的事。
 */
@TargetApi(28)
public final class Starter extends AppComponentFactory {
    /** 正在跑的是哪个安装包，新版靠它找到自己的文件 */
    static final String AT = "cockpitlab.apk";
    private static final int LOOK_MS = 3000, BLANK_MS = 45000;

    private ClassLoader code;
    private File dir;
    /** 跑的是下载来的哪一版，0 是装着的 */
    private int now;
    private Application app;
    private boolean watching;

    /** 这个进程用哪一份代码。头一次问的时候定下来，之后不变 */
    private synchronized ClassLoader code(ClassLoader mine) {
        if (code != null) return code;
        code = mine;
        String name = Application.getProcessName();
        int k = name.indexOf(':');
        if (name.endsWith(Relay.PROCESS)) return code;
        // 这时还没有 Context，路径只能自己拼，就是 getNoBackupFilesDir() 里的 run
        dir = new File("/data/user/" + Process.myUid() / 100000 + "/" + (k < 0 ? name : name.substring(0, k)) + "/no_backup/run");
        Slots s = new Slots(dir);
        // 画面进程跟着主进程，只看不改
        while (s.now() > 0) {
            int v = k < 0 ? s.pick(Ver.CODE, String.valueOf(mine.getResource("assets/shell"))) : s.peek(Ver.CODE);
            if (v == 0) break;
            try {
                String apk = s.apk(v).getPath();
                ClassLoader c = new DelegateLastClassLoader(apk, mine);
                if (c.loadClass(Self.class.getName()).getClassLoader() != c) throw new ClassNotFoundException("里面没有代码");
                System.setProperty(AT, apk);
                now = v;
                if (k < 0) guard();
                return code = c;
            } catch (Exception | LinkageError e) {
                if (k >= 0) break;
                s.fail(v, "代码读不出来（" + e + "）");
            }
        }
        return code;
    }

    /** 新版闪退了就退回去 */
    private void guard() {
        final long t0 = SystemClock.elapsedRealtime();
        final Thread.UncaughtExceptionHandler was = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            boolean back = false;
            try { back = new Slots(dir).fell(now, "闪退（" + brief(e) + "）", SystemClock.elapsedRealtime() - t0, System.currentTimeMillis()); }
            catch (RuntimeException x) { /* 记不下来就照常闪退 */ }
            if (back) reopen();
            if (was != null) was.uncaughtException(t, e);
        });
        new Handler(Looper.getMainLooper()).postDelayed(() -> new Slots(dir).alive(now), Slots.ALIVE_MS);
    }

    private static String brief(Throwable e) {
        while (e.getCause() != null && e.getCause() != e) e = e.getCause();
        StackTraceElement[] at = e.getStackTrace();
        return e + (at.length == 0 ? "" : " " + at[0]);
    }

    /** 界面打开了，可是一直没画出来，比如网页脚本坏了。不等用户反复打开，自己退回去 */
    private void watch() {
        if (watching) return;
        watching = true;
        final Handler ui = new Handler(Looper.getMainLooper());
        ui.postDelayed(new Runnable() {
            private int blank;
            @Override public void run() {
                Slots s = new Slots(dir);
                if (!s.waiting(now)) { watching = false; return; }
                blank = front() ? blank + LOOK_MS : 0;
                if (blank < BLANK_MS) { ui.postDelayed(this, LOOK_MS); return; }
                s.fail(now, "界面一直没有出来");
                reopen();
            }
        }, LOOK_MS);
    }

    /** 用户正看着我们的界面 */
    private static boolean front() {
        ActivityManager.RunningAppProcessInfo i = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(i);
        return i.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }

    /** 已经记下要退回去，重新启动就是上一份。用户正看着的话，把界面也重新打开 */
    private void reopen() {
        try { if (front()) Relay.go(app); } catch (RuntimeException e) { /* 打不开就等用户自己点 */ }
        Process.killProcess(Process.myPid());
    }

    @Override public Application instantiateApplication(ClassLoader cl, String name) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        ClassLoader c = code(cl);
        return app = dir == null ? new Application() : super.instantiateApplication(c, name);
    }

    @Override public Activity instantiateActivity(ClassLoader cl, String name, Intent i) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        ClassLoader c = code(cl);
        if (now > 0 && name.endsWith(".MainActivity")) { new Slots(dir).opened(now); watch(); }
        return super.instantiateActivity(c, name, i);
    }

    @Override public Service instantiateService(ClassLoader cl, String name, Intent i) throws InstantiationException, IllegalAccessException, ClassNotFoundException { return super.instantiateService(code(cl), name, i); }
    @Override public BroadcastReceiver instantiateReceiver(ClassLoader cl, String name, Intent i) throws InstantiationException, IllegalAccessException, ClassNotFoundException { return super.instantiateReceiver(code(cl), name, i); }
    @Override public ContentProvider instantiateProvider(ClassLoader cl, String name) throws InstantiationException, IllegalAccessException, ClassNotFoundException { return super.instantiateProvider(code(cl), name); }
}
