package com.cockpitlab.car;

import android.service.notification.NotificationListenerService;

/** 空壳：安卓规定有了它，应用才能查询正在播放的歌。它不读取任何通知内容。 */
public final class MediaListener extends NotificationListenerService {
    @Override public void onCreate() { super.onCreate(); App.spare(); }
}
