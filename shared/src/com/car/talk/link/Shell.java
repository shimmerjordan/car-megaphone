package com.car.talk.link;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import java.io.File;

import dalvik.system.DelegateLastClassLoader;

/**
 * 外壳。系统要造界面、服务、广播接收器时都先来问它，它按 {@link Runs} 说的，从装着的或者下载来的那份代码里造。
 * 所以换新版不用经过系统的安装器，也不用允许「未知来源」。两个 App 的清单里都写了 appComponentFactory。
 *
 * 安卓 9 起才有这个机制；安卓 8 不认清单里那一行，永远跑装着的，更新时走系统安装器。
 * 清单、图标、权限都还是装着的那一份的：新版动了清单，就得走系统安装器，见 tools/pack.py。
 *
 * 用户装的是哪一版，就一直是那一版的 Shell 在管后来的所有新版，所以这里越少越好，别依赖别的类。
 */
public final class Shell extends AppComponentFactory {
    private static ClassLoader code;
    private static File dir;
    /** 跑着下载来的哪一版，0 = 装着的 */
    private static int running;
    private static boolean side, waiting;
    private static Application app;

    private static synchronized ClassLoader pick(ClassLoader mine) {
        if (code != null) return code;
        code = mine;
        String name = Application.getProcessName();
        int at = name.indexOf(':');
        side = at >= 0;
        if (name.endsWith(":again")) return mine;       // 换版本时接力的那个进程，见 Again
        /* 这时还没有 Context，目录只能自己拼。就是 getNoBackupFilesDir() 里的 run */
        dir = new File("/data/user/" + Process.myUid() / 100000 + "/" + (side ? name.substring(0, at) : name) + "/no_backup/run");
        Runs r = new Runs(dir);
        if (side) {
            /* 座舱的几个进程：主进程跑哪一版就跟着跑哪一版。只看，不记账，闪退了也不算在新版头上 */
            int v = r.on();
            if (v > AppVersion.CODE) try { code = load(r.apk(v), mine); } catch (Throwable e) { code = mine; }
            return code;
        }
        String home = r.now() == 0 ? "" : Own.path(mine);
        for (int v; (v = r.pick(AppVersion.CODE, home)) > 0; ) {
            try {
                ClassLoader c = load(r.apk(v), mine);
                watch(v);
                running = v;
                code = c;
                break;
            } catch (Throwable e) { r.fail(v, "代码读不出来：" + e); }
        }
        r.on(running);
        return code;
    }

    private static ClassLoader load(File apk, ClassLoader mine) throws ClassNotFoundException {
        ClassLoader c = new DelegateLastClassLoader(apk.getPath(), mine);
        if (c.loadClass(Own.class.getName()).getClassLoader() != c) throw new ClassNotFoundException("里面没有代码");
        return c;
    }

    /** 刚换上的闪退了，就退回去 */
    private static void watch(final int v) {
        final long t0 = SystemClock.elapsedRealtime();
        final Thread.UncaughtExceptionHandler was = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    Throwable c = e;
                    while (c.getCause() != null && c.getCause() != c) c = c.getCause();
                    StackTraceElement[] at = c.getStackTrace();
                    if (new Runs(dir).crashed(v, "闪退：" + c + (at.length == 0 ? "" : " @ " + at[0]), SystemClock.elapsedRealtime() - t0, System.currentTimeMillis())) back();
                } catch (Throwable ignore) { }
                if (was != null) was.uncaughtException(t, e);
            }
        });
    }

    /** 界面打开了，30 秒还没画出来（比如网页脚本坏了）：不等用户再开两次，自己退回去 */
    private static void expect(final int v) {
        if (waiting) return;
        waiting = true;
        final Handler main = new Handler(Looper.getMainLooper());
        main.postDelayed(new Runnable() {
            private int n;
            @Override public void run() {
                Runs r = new Runs(dir);
                if (!r.waiting(v)) { waiting = false; return; }
                n = front() ? n + 1 : 0;
                if (n < 6) { main.postDelayed(this, 5000); return; }
                r.fail(v, "界面一直没出来");
                back();
            }
        }, 5000);
    }

    /** 界面在最前面 */
    private static boolean front() {
        ActivityManager.RunningAppProcessInfo i = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(i);
        return i.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }

    /** 已经记下要退回去了，重新启动就是前一份。用户正看着界面的话把界面也开回来，不让系统弹「已停止运行」 */
    private static void back() {
        Context c = app == null ? null : app.getBaseContext();
        try {
            if (c != null && front()) {
                c.startActivity(new Intent(c, Again.class).putExtra("pid", Process.myPid())
                        .putExtra("ui", c.getPackageManager().getLaunchIntentForPackage(c.getPackageName()).getComponent())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
                Thread.sleep(5000);             // 等 Again 来结束这个进程
            }
        } catch (Throwable ignore) { }
        Process.killProcess(Process.myPid());   // 后台服务系统会自己拉起来
    }

    @Override public Application instantiateApplication(ClassLoader cl, String name) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        ClassLoader c = pick(cl);
        /* 接力的那个进程用不着鸣野的东西，越轻越快 */
        return app = Application.getProcessName().endsWith(":again") ? new Application() : super.instantiateApplication(c, name);
    }

    @Override public Activity instantiateActivity(ClassLoader cl, String name, Intent i) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        ClassLoader c = pick(cl);
        if (running > 0) {
            new Runs(dir).opened(running);
            expect(running);
        }
        return super.instantiateActivity(c, name, i);
    }

    @Override public BroadcastReceiver instantiateReceiver(ClassLoader cl, String name, Intent i) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return super.instantiateReceiver(pick(cl), name, i);
    }

    @Override public Service instantiateService(ClassLoader cl, String name, Intent i) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return super.instantiateService(pick(cl), name, i);
    }

    @Override public ContentProvider instantiateProvider(ClassLoader cl, String name) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return super.instantiateProvider(pick(cl), name);
    }
}
