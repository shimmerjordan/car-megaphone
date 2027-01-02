package com.car.talk;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.webkit.WebResourceResponse;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 座舱面板上的快捷方式：车机里能从桌面打开的软件。图标用到哪个才取哪个 */
final class AppList {
    private static final int PX = 128;
    /** 高德地图车机版（公版），面板的导航卡片认的就是它 */
    private static final String MAP = "com.autonavi.amapauto";

    private AppList() { }

    /** [{id 包名, name, icon 图标的地址}]，按名字排 */
    static JSONArray list(Context c) throws JSONException {
        PackageManager pm = c.getPackageManager();
        Map<String, String> by = new TreeMap<String, String>(java.text.Collator.getInstance(java.util.Locale.CHINA));
        Set<String> seen = new HashSet<String>(Collections.singleton(c.getPackageName()));
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0))
            if (seen.add(r.activityInfo.packageName)) by.put(r.loadLabel(pm) + "\n" + r.activityInfo.packageName, r.activityInfo.packageName);
        JSONArray a = new JSONArray();
        for (Map.Entry<String, String> e : by.entrySet())
            a.put(new JSONObject().put("id", e.getValue()).put("name", e.getKey().substring(0, e.getKey().lastIndexOf('\n'))).put("icon", "/icon/" + e.getValue()));
        return a;
    }

    static WebResourceResponse icon(Context c, String pkg) {
        try {
            Drawable d = c.getPackageManager().getApplicationIcon(pkg);
            Bitmap b = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, PX, PX);
            d.draw(new Canvas(b));
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
            b.recycle();
            return new WebResourceResponse("image/png", null, new ByteArrayInputStream(o.toByteArray()));
        } catch (PackageManager.NameNotFoundException | RuntimeException e) { return null; }
    }

    /** @return 打不开的原因，打开了是 null */
    static String open(Context c, String pkg) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return "这个软件已经不在了";
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return null; }
        catch (RuntimeException e) { return "打不开这个软件"; }
    }

    /**
     * 开始导航。回家、去公司发的是它自己的桌面小部件用的那两条广播：地址设过就直接走，没设过它会打开设置页。
     * @param to home 回家，work 去公司，别的只是打开
     * @return 办不了的原因
     */
    static String map(Context c, String to) {
        if (c.getPackageManager().getLaunchIntentForPackage(MAP) == null) return "没有装高德地图车机版";
        if (!to.equals("home") && !to.equals("work")) return open(c, MAP);
        c.sendBroadcast(new Intent(MAP + (to.equals("home") ? ".AUTO_WIDGET_GO_HOME" : ".AUTO_WIDGET_GO_COMPANY")).setPackage(MAP).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES));
        return null;
    }
}
