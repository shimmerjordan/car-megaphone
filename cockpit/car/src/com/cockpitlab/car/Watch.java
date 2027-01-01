package com.cockpitlab.car;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Display;

import com.cockpitlab.core.cap.Mask;
import com.cockpitlab.core.cap.Tape;

import java.io.Closeable;
import java.io.IOException;
import java.lang.reflect.Array;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

/** 采集期间盯着安卓这边会变的东西：系统设置、显示屏、标准广播、车辆属性。只听，不发。 */
final class Watch implements Closeable {
    private static final String AMAP = "AUTONAVI_STANDARD_BROADCAST_SEND";
    private static final String[] ACTIONS = {Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_DREAMING_STARTED, Intent.ACTION_DREAMING_STOPPED,
            Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED, Intent.ACTION_SHUTDOWN, Intent.ACTION_CONFIGURATION_CHANGED, "android.media.VOLUME_CHANGED_ACTION",
            "android.app.action.ENTER_CAR_MODE", "android.app.action.EXIT_CAR_MODE", AMAP};

    private final Context app;
    private final Tape tape;
    private final HandlerThread thread = new HandlerThread("cap-watch");
    private final DisplayManager dm;
    private final Map<String, Map<String, String>> known = new HashMap<>();
    private ContentObserver obs;

    Watch(Context app, Tape tape) {
        this.app = app;
        this.tape = tape;
        dm = app.getSystemService(DisplayManager.class);
        thread.start();
        Handler h = new Handler(thread.getLooper());
        // 先记下现在的样子，之后才知道是哪一项从什么变成了什么
        h.post(() -> { for (String t : new String[]{"system", "global", "secure"}) known.put(t, Collect.table(app, t)); });
        obs = new ContentObserver(h) {
            @Override public void onChange(boolean self, Uri u) { setting(u); }
        };
        for (String t : new String[]{"system", "global", "secure"}) app.getContentResolver().registerContentObserver(Uri.parse("content://settings/" + t), true, obs);
        dm.registerDisplayListener(display, h);
        IntentFilter f = new IntentFilter();
        for (String a : ACTIONS) f.addAction(a);
        app.registerReceiver(cast, f, null, h);
    }

    /** 有的系统只说“这张表变了”，那就整张比一遍 */
    private void setting(Uri u) {
        if (u == null || u.getPathSegments().isEmpty()) return;
        String t = u.getPathSegments().get(0);
        Map<String, String> old = known.get(t), now = Collect.table(app, t);
        if (now == null) return;
        known.put(t, now);
        if (old == null) return;
        TreeSet<String> all = new TreeSet<>(now.keySet());
        all.addAll(old.keySet());
        for (String k : all) {
            String a = old.get(k), b = now.get(k);
            if (a == null ? b != null : !a.equals(b)) tape.put(Tape.SET, t + "/" + k + " " + Mask.value(k, a) + " -> " + Mask.value(k, b));
        }
    }

    private final DisplayManager.DisplayListener display = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { say("接入", id); }
        @Override public void onDisplayRemoved(int id) { say("断开", id); }
        @Override public void onDisplayChanged(int id) { say("变化", id); }

        private void say(String what, int id) {
            Display d = dm.getDisplay(id);
            tape.put(Tape.DISPLAY, what + " " + id + " " + d);
        }
    };

    private final BroadcastReceiver cast = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            StringBuilder b = new StringBuilder(String.valueOf(i.getAction()));
            try {
                Bundle x = i.getExtras();
                if (x != null) for (String k : new TreeSet<>(x.keySet())) b.append(' ').append(k).append('=').append(show(k, x.get(k)));
            } catch (RuntimeException e) { b.append(" 内容看不懂"); }
            tape.put(Tape.CAST, b.toString());
        }
    };

    /** 路名、地名能看出人在哪里，只记有几个字 */
    private static String show(String k, Object v) {
        String s = flat(v);
        boolean plain = true;
        for (int i = 0; i < s.length() && plain; i++) plain = s.charAt(i) < 128;
        return plain ? Mask.value(k, s) : "<" + s.length() + " 个字>";
    }

    private static String flat(Object v) {
        if (v == null || !v.getClass().isArray()) return String.valueOf(v);
        StringBuilder b = new StringBuilder("[");
        int n = Array.getLength(v);
        for (int i = 0; i < n && i < 256; i++) b.append(i > 0 ? ", " : "").append(flat(Array.get(v, i)));
        return b.append(n > 256 ? ", …共 " + n + " 个]" : "]").toString();
    }

    @Override public void close() throws IOException {
        app.getContentResolver().unregisterContentObserver(obs);
        dm.unregisterDisplayListener(display);
        app.unregisterReceiver(cast);
        thread.quitSafely();
    }
}
