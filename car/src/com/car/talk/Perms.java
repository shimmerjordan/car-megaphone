package com.car.talk;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 系统权限：只列打开了的功能要用的，没打开的功能不问。
 * 第一次打开、打开了新功能时查一遍，缺哪个说清楚是哪项功能要用。不给也能用，只是那一项用不了。
 */
final class Perms {
    private static final String NOTE = "enabled_notification_listeners", TOUCH = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;

    private Perms() { }

    /** 一项权限。must = 缺了它，开着的功能就不能用；不然只是少一点东西 */
    private static JSONObject one(String id, String name, String why, boolean ok, boolean must) throws JSONException {
        return new JSONObject().put("id", id).put("name", name).put("why", why).put("ok", ok).put("must", must);
    }

    static JSONArray list(Context c) throws JSONException {
        boolean deck = CockpitLink.get(c).on(), ball = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE).getBoolean("ball", true);
        JSONArray a = new JSONArray();
        a.put(one("mic", "麦克风", "喊话、录音", has(c, Manifest.permission.RECORD_AUDIO), true));
        a.put(one("store", "存储", "自己的音效、图片和歌" + (deck ? "，车模和背景" : ""), has(c, Manifest.permission.READ_EXTERNAL_STORAGE), true));
        if (deck || ball) a.put(one("overlay", "悬浮窗", deck ? "悬浮球，把画面投到仪表和 HUD" : "悬浮球", FloatBallService.canDraw(c), true));
        if (deck || AutoPlay.get(c).places()) a.put(one("place", "定位", deck ? "方向、海拔。位置只在车机里用" : "到达地点时自动播放", has(c, Manifest.permission.ACCESS_FINE_LOCATION), !deck));
        if (Scenes.get(c).wantsEnergy() || has(c, VehicleMonitor.ENERGY)) a.put(one("energy", "车辆电量", "「电量低」场景", has(c, VehicleMonitor.ENERGY), true));
        String p = VehicleMonitor.pedalAccess(c);
        if (p.equals("ask") || p.equals("ok")) a.put(one("pedals", "踏板", "声浪跟随行车", p.equals("ok"), false));
        if (deck) {
            a.put(one("song", "通知使用权", "显示正在放的歌。只读歌名，不看通知", said(c, NOTE, CockpitLink.SONG), false));
            a.put(one("heat", "无障碍", "在手机上打开方向盘加热", said(c, TOUCH, CockpitLink.HEAT), false));
        }
        return a;
    }

    private static boolean has(Context c, String p) { return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }
    private static boolean said(Context c, String where, String name) {
        String s = Settings.Secure.getString(c.getContentResolver(), where);
        return s != null && (s.contains(new ComponentName(c.getPackageName(), name).flattenToString()) || s.contains(new ComponentName(c.getPackageName(), name).flattenToShortString()));
    }

    /** 系统能弹窗问的几项 */
    static String[] ask(String id) {
        switch (id) {
            case "mic": return new String[]{Manifest.permission.RECORD_AUDIO};
            case "store": return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE};
            case "place": return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
            case "energy": return new String[]{VehicleMonitor.ENERGY};
            case "pedals": return new String[]{VehicleMonitor.PEDALS};
            default: return null;
        }
    }

    /** 要到系统设置里打开的几项：带用户去那一页。@return 去不了的原因，去得了是 null */
    static String page(Context c, String id) {
        List<Intent> l = new ArrayList<Intent>();
        Uri me = Uri.parse("package:" + c.getPackageName());
        if (id.equals("overlay")) l.add(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, me));
        if (id.equals("song") || id.equals("heat")) {
            CockpitLink.get(c).allow(id.equals("song") ? CockpitLink.SONG : CockpitLink.HEAT, true);      // 先让系统看得见它
            l.add(new Intent(id.equals("song") ? Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS : Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } else l.add(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me));
        for (Intent i : l) try {
            if (i.resolveActivity(c.getPackageManager()) == null) continue;
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return null;
        } catch (RuntimeException ignore) { }
        return "车机没有这一页设置，要用电脑授权";
    }
}
