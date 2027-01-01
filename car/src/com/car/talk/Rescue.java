package com.car.talk;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Process;
import android.os.SystemClock;

import com.car.talk.link.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Set;

/**
 * 完全退出、紧急恢复原厂。平时用不到，软件自己乱了套的时候全靠它，所以它谁也不指望：
 *   自己开线程、自己登录车外，不等别处手里的锁；
 *   先把「不许自己起来」写进磁盘，再去收拾；
 *   收拾得顺不顺利，到点都结束自己。
 * 车外那边怎么收拾见 {@link Sweep}。
 */
final class Rescue {
    private static final String TAG = "Rescue";
    /** 退出以后歇到什么时候。once 到车机下次开机，always 到有人亲手打开 */
    private static final String KEY = "away", ONCE = "once", ALWAYS = "always";
    /** 等各处自己停下来 / 收拾车外 / 连同把原厂的文件换回去，最多各等这么久 */
    private static final int SOFT_MS = 4000, CAR_MS = 15000, BACK_MS = 60000;
    private static boolean going;

    private Rescue() { }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("cartalk", Context.MODE_PRIVATE); }

    /** 退出过，还没有人打开：什么都别自己跑起来 */
    static boolean away(Context c) { return prefs(c).getString(KEY, "").length() > 0; }
    /** 车机开机了。@return 还得歇着 */
    static boolean boot(Context c) {
        if (ONCE.equals(prefs(c).getString(KEY, ""))) back(c);
        return away(c);
    }
    /** 有人亲手打开了 */
    static void back(Context c) { if (away(c)) prefs(c).edit().remove(KEY).commit(); }

    /** 界面、手机上点的。factory 紧急恢复原厂；never 开机也不自己运行。马上返回，剩下的自己做完，做完这个进程就没了 */
    static JSONObject ask(Context c, JSONObject b) {
        boolean factory = b.optBoolean("factory");
        go(c, factory, factory || b.optBoolean("never"));
        try { return new JSONObject().put("ok", true); } catch (JSONException e) { return new JSONObject(); }
    }

    static void go(Context c, final boolean factory, final boolean never) {
        synchronized (Rescue.class) {
            if (going) return;
            going = true;
        }
        final Context app = c.getApplicationContext();
        /* 下面万一也卡住了，到点照样结束 */
        spawn("rescue-end", new Runnable() { @Override public void run() {
            sleep((factory ? BACK_MS : CAR_MS) + 6000);
            spawn("rescue-cut", new Runnable() { @Override public void run() { CockpitLink.cut(app); } });
            sleep(700);
            end();
        } });
        spawn("rescue", new Runnable() {
            @Override public void run() {
                try {
                    final String what = factory ? "紧急恢复原厂" : never ? "完全退出，开机也不自己运行" : "完全退出";
                    Log.w(TAG, what);
                    Log.did("软件", what);
                    mark(app, factory, never);
                    sleep(300);                 // 手机上点的，先让那句「好」发出去
                    long from = SystemClock.elapsedRealtime();
                    Thread deck = spawn("rescue-deck", new Runnable() { @Override public void run() { CockpitLink.get(app).off(what); } });
                    final Thread soft = spawn("rescue-soft", new Runnable() { @Override public void run() { soft(app); } });
                    await(spawn("rescue-car", new Runnable() { @Override public void run() { car(app, factory, soft); } }), factory ? BACK_MS : CAR_MS);
                    /* 座舱卡住了，要等到最后才动手结束它。这边先走了，就没有人收它的画面 */
                    await(deck, Math.max(SOFT_MS, CockpitLink.GONE_MS - (SystemClock.elapsedRealtime() - from)));
                    mark(app, factory, never);  // 收拾的时候别处可能又写了设置
                    leave(app);
                } catch (Throwable t) { Log.w(TAG, "没收拾完: " + t); }
                end();
            }
        });
    }

    /** 紧急恢复时设置也回到刚装好的样子，但自动响的、自己出来的全关着。录音、配对过的手机这些照旧留着 */
    private static void mark(Context c, boolean factory, boolean never) {
        SharedPreferences sp = prefs(c);
        SharedPreferences.Editor e = sp.edit();
        if (factory) {
            Set<String> keep = TalkHost.kept();
            for (String k : sp.getAll().keySet()) if (!keep.contains(k)) e.remove(k);
            for (String k : Scenes.KEYS) e.putBoolean("scene_on_" + k, false);
            e.putBoolean("cockpit", false);
            e.putBoolean("scene_v2", true).putBoolean("scene_v3", true).putBoolean("scene_v4", true).putBoolean("scene_v5", true).putBoolean("ball", false);
        }
        e.putString(KEY, never ? ALWAYS : ONCE).commit();
    }

    /** 各处自己停下来，借的还回去。哪一处卡住了，外面不等它 */
    private static void soft(Context c) {
        LogTail.shut();
        TalkHost.get(c).stopAll();
        HardKeyBinderMonitor.stop();
        while (LogTail.left() > 0) sleep(50);
    }

    /** 车外：先让它安静，再把我们留下的收走 */
    private static void car(Context c, boolean factory, Thread soft) {
        QnxClient q = new QnxClient();
        try {
            boolean in = login(q);
            if (in) Sweep.quiet(q);
            await(soft, SOFT_MS);
            QnxClient.only(q);                  // 别处的连接全断开，也不许再连：不会再有新的声音放出来
            if (!in && (!q.reached() || !login(q))) { Log.w(TAG, "车外连不上，只退出这一边"); return; }
            Sweep.all(q, CarState.hears(c));
            if (factory) {
                String s = new FactorySound(c, prefs(c)).now(q);
                if (s.length() > 0) Log.w(TAG, s);
            }
        } catch (IOException e) {
            Log.w(TAG, "车外没收拾完: " + e.getMessage());
        } finally {
            q.close();
        }
    }

    private static boolean login(QnxClient q) {
        try {
            q.connect();
            q.drainInput();
            return true;
        } catch (IOException e) {
            Log.w(TAG, "登录不进车外: " + e.getMessage());
            return false;
        }
    }

    /** 服务要先停掉再结束进程，不然系统当它是闪退，过一会儿又拉起来；界面从最近任务里拿掉 */
    private static void leave(Context c) {
        c.stopService(new Intent(c, FloatBallService.class));
        CockpitLink.cut(c);
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.AppTask t : am.getAppTasks()) t.finishAndRemoveTask();
        sleep(700);
    }

    private static void end() {
        Log.flush(500);
        Process.killProcess(Process.myPid());
    }

    private static Thread spawn(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
        return t;
    }
    private static void await(Thread t, long ms) {
        try { t.join(ms); } catch (InterruptedException ignore) { }
        if (t.isAlive()) Log.w(TAG, t.getName() + " 等不到，不等了");
    }
    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignore) { } }
}
