package com.cockpitlab.props;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;

/** 前台服务要有一条通知 */
final class Note {
    static void on(Service s, int id) {
        s.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("a", "a", NotificationManager.IMPORTANCE_MIN));
        s.startForeground(id, new Notification.Builder(s, "a").setSmallIcon(android.R.drawable.ic_menu_view).build());
    }
}
