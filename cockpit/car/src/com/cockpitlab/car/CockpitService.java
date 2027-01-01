package com.cockpitlab.car;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.cockpitlab.core.Cockpit;

/** 前台服务：切到别的应用后，投出去的画面和手机调试还能继续。没事可做就自己退出。 */
public final class CockpitService extends Service {
    static final String AUTO = "auto", SWAP = "swap", QUIT = "quit";
    private static final String CH = "run";
    private static final long SWAP_DELAY = 4000;

    private final Handler h = new Handler(Looper.getMainLooper());
    private Cockpit c;
    private int idle;
    private boolean autoPending;
    private String shown = "";

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "运行状态", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ch);
        startForeground(1, note("已启动"));
        c = App.of(this).cockpit();
        h.postDelayed(check, 5000);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if (QUIT.equals(a)) { finish(); return START_NOT_STICKY; }
        // 没有带话的，是系统把被收走的服务重新拉了起来，画面也要跟着回来
        boolean back = i == null && c.autoEnabled(), swap = SWAP.equals(a);
        if ((AUTO.equals(a) || swap || back) && !autoPending) {
            autoPending = true;
            // 等系统和仪表都稳定了再投
            long wait = swap ? SWAP_DELAY : c.autoWait();
            c.box.step("自动投屏", (back ? "应用被系统重新拉起，" : swap ? "刚换好新版，" : "车机刚开机，") + wait / 1000 + " 秒后投");
            h.postDelayed(() -> { autoPending = false; c.autoProject(); }, wait);
        }
        return START_STICKY;
    }

    private Notification note(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent quit = PendingIntent.getService(this, 1, new Intent(this, CockpitService.class).setAction(QUIT), PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_note).setContentTitle("座舱工坊").setContentText(text)
                .setContentIntent(open).setOngoing(true).setShowWhen(false)
                .addAction(new Notification.Action.Builder(null, "停止并退出", quit).build()).build();
    }

    private final Runnable check = new Runnable() {
        @Override public void run() {
            AndroidPlatform p = App.of(CockpitService.this).platform();
            boolean live = c.anyLive(), dbg = c.debugOn(), eyes = c.cams.busy(), front = p.activity != null || p.updates().busy(), cap = c.cap.busy();
            // 没给悬浮窗权限时，车上只有这里看得见有人在远程看
            String who = c.cams.watching();
            String t = cap ? "正在采集" : !who.isEmpty() ? who + " 正在看摄像头" : live && dbg ? "正在投屏，手机调试开着" : live ? "正在投屏" : dbg ? "手机调试开着" : eyes ? "小窗开着" : "待机";
            if (!t.equals(shown)) { shown = t; getSystemService(NotificationManager.class).notify(1, note(t)); }
            idle = live || dbg || eyes || front || autoPending || cap ? 0 : idle + 1;
            if (idle >= 6) finish(); else h.postDelayed(this, 5000);
        }
    };

    private void finish() {
        h.removeCallbacksAndMessages(null);
        MainActivity a = App.of(this).running() ? (MainActivity) App.of(this).platform().activity : null;
        if (a != null) a.finish();
        App.of(this).shutdown();
        stopForeground(true);
        stopSelf();
    }
}
