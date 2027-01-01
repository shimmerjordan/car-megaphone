package com.cockpitlab.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** 传文件时的前台服务：切到别的应用、锁屏也不会断。传完自己退出。 */
public final class TransferService extends Service {
    private static final String CH = "transfer";
    private final Handler h = new Handler(Looper.getMainLooper());
    private int last;

    static void start(Context c, Uri from) {
        Intent i = new Intent(c, TransferService.class);
        if (from != null) {
            // 读文件的许可跟着服务走，界面关掉后还读得到
            i.setClipData(ClipData.newRawUri("", from));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        try {
            try { c.startForegroundService(i); }
            // 有的应用给的许可不能转交，那就只靠界面自己的许可
            catch (SecurityException e) { c.startForegroundService(new Intent(c, TransferService.class)); }
        } catch (IllegalStateException e) { /* 应用已经在后台，系统不让开服务。照样传，只是可能被系统停掉 */ }
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CH, "传文件", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        last = id;
        h.removeCallbacks(tick);
        h.postDelayed(tick, 800);
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(1, note());
        return START_NOT_STICKY;
    }

    private Notification note() {
        Transfers.Item t = App.of(this).transfers.current();
        Notification.Builder b = new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_note).setOnlyAlertOnce(true).setShowWhen(false)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (t == null) return b.setContentTitle("传完了").build();
        return b.setContentTitle((t.up ? "传到车机：" : "传到手机：") + t.name).setProgress(100, t.percent(), t.size <= 0)
                .setContentText(t.speed > 0 ? Kit.size(t.speed) + "/秒" : "准备中").build();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            // 带上编号：正好又来了新任务时系统不会真的停，否则会被当成崩溃
            if (App.of(TransferService.this).transfers.current() == null && stopSelfResult(last)) return;
            getSystemService(NotificationManager.class).notify(1, note());
            h.postDelayed(this, 800);
        }
    };

    @Override public void onDestroy() { h.removeCallbacksAndMessages(null); super.onDestroy(); }
}
