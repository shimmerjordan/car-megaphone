package com.cockpitlab.car;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.sig.Amap;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.sig.Pose;
import com.cockpitlab.core.sig.Sig;

import java.util.HashMap;
import java.util.Map;

/** 不依赖车辆接口的数据：卫星定位、姿态传感器、高德导航、正在播放的歌。 */
final class Sources implements LocationListener, SensorEventListener {
    static final int ASK_LOCATION = 1, ASK_STORAGE = 2;
    private static final String GPS = Pose.GPS, AMAP = Amap.SRC, FILES = "存储", REST = "没有画面要用，先歇着";

    private final App app;
    private final Cockpit c;
    private final LocationManager lm;
    private final SensorManager sm;
    private final Player player;
    private boolean gpsOn, amapOn, tiltOn, wantGps, wantTilt, started, asked;

    Sources(App app, Cockpit c) {
        this.app = app;
        this.c = c;
        lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        sm = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        player = new Player(app, c);
    }

    Player player() { return player; }

    void start() {
        started = true;
        wantGps = c.needed(Needs.GPS);
        wantTilt = c.needed(Needs.TILT);
        gps();
        tilt();
        app.registerReceiver(amap, new IntentFilter(Amap.ACTION));
        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addDataScheme("package");
        app.registerReceiver(apps, f);
        amapOn = true;
        map();
        player.start();
        files();
    }

    /** 画面上用不到的就关掉。界面线程上每秒说一次 */
    void sense(boolean gps, boolean tilt) {
        if (!started) return;
        if (gps != wantGps) { wantGps = gps; gps(); }
        if (tilt != wantTilt) { wantTilt = tilt; tilt(); }
        if (gps && !gpsOn && !asked && c.shows(Needs.GPS)) askOnce();
    }

    /** 投着的画面要方向、海拔，还没给过定位权限：趁应用开在前面、车没在走，问一次。以后要到“数据来源”里点 */
    private void askOnce() {
        if (app.platform().activity == null || Boolean.FALSE.equals(c.truth.parked(c.pf.up()))) return;
        asked = true;
        if (!c.prefs.bool("gpsAsked", false) && !app.platform().granted(Manifest.permission.ACCESS_FINE_LOCATION)) ask(Manifest.permission.ACCESS_FINE_LOCATION, ASK_LOCATION).run();
    }

    void stop() {
        started = false;
        player.stop();
        gpsOff();
        sm.unregisterListener(this);
        tiltOn = false;
        if (amapOn) { app.unregisterReceiver(amap); app.unregisterReceiver(apps); }
        amapOn = false;
    }

    private Runnable ask(final String perm, final int code) {
        return () -> {
            ToolsActivity a = app.platform().activity;
            if (a != null) a.requestPermissions(new String[]{perm}, code);
        };
    }

    private static final String SILENT = "没有权限，系统也不再询问。到系统设置里允许，或者卸载重装";

    /** 权限可能在别处给了、收回了，都重新看一遍 */
    void permissions() {
        if (!started) return;
        gps();
        c.refreshShared();
        files();
    }

    /** 权限弹窗有了结果 */
    void permission(int code, boolean answered) {
        if (answered) app.platform().answered(code == ASK_LOCATION ? Manifest.permission.ACCESS_FINE_LOCATION : Manifest.permission.WRITE_EXTERNAL_STORAGE);
        if (code == ASK_LOCATION) { if (answered) c.prefs.set("gpsAsked", true); gps(); }
        if (code == ASK_STORAGE) { c.refreshShared(); files(); }
    }

    private void files() {
        boolean ok = app.platform().granted(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        c.source(FILES, ok ? "能管理车机里的文件" : app.platform().silent(Manifest.permission.WRITE_EXTERNAL_STORAGE) ? SILENT
                : "没有权限，手机只能传到应用自己的文件夹", ok ? null : "允许",
                ok ? null : ask(Manifest.permission.WRITE_EXTERNAL_STORAGE, ASK_STORAGE));
    }

    // ------------------------------------------------------------ 定位

    private void gpsOff() {
        if (gpsOn) { lm.removeUpdates(this); lm.unregisterGnssStatusCallback(gnss); }
        gpsOn = false;
    }

    private void gps() {
        if (!wantGps) {
            if (!gpsOn) return;
            gpsOff();
            c.source(GPS, REST);
            return;
        }
        if (gpsOn) return;
        if (!app.platform().granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            c.source(GPS, app.platform().silent(Manifest.permission.ACCESS_FINE_LOCATION) ? SILENT : "没有权限。有了它才有方向、海拔和备用车速，水平也校得快", "允许", ask(Manifest.permission.ACCESS_FINE_LOCATION, ASK_LOCATION));
            return;
        }
        if (!lm.getAllProviders().contains(LocationManager.GPS_PROVIDER)) { c.source(GPS, "这台设备没有卫星定位"); return; }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0, this);
            lm.registerGnssStatusCallback(gnss);
            gpsOn = true;
            c.source(GPS, lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? "等卫星" : "系统定位开关是关的");
        } catch (SecurityException e) { c.source(GPS, "系统不让用"); c.box.warn(GPS, e.toString()); }
    }

    private final GnssStatus.Callback gnss = new GnssStatus.Callback() {
        @Override public void onSatelliteStatusChanged(GnssStatus s) {
            int n = 0;
            for (int i = 0; i < s.getSatelliteCount(); i++) if (s.usedInFix(i)) n++;
            c.feed(Sig.SATS, n, GPS, 5);
        }
    };

    @Override public void onLocationChanged(Location l) {
        c.source(GPS, "正常");
        double v = l.hasSpeed() ? l.getSpeed() * 3.6 : Double.NaN;
        boolean sure = l.hasBearing() && !(l.hasAccuracy() && l.getAccuracy() > 40) && !(l.hasBearingAccuracy() && l.getBearingAccuracyDegrees() > 25);
        c.pose.fix(v, sure ? l.getBearing() : Double.NaN, l.hasAltitude() ? l.getAltitude() : Double.NaN);
    }

    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { c.source(GPS, "等卫星"); }
    @Override public void onProviderDisabled(String p) { c.source(GPS, "系统定位开关是关的"); }

    // ------------------------------------------------------------ 姿态

    private void tilt() {
        if (!wantTilt) {
            if (!tiltOn) return;
            sm.unregisterListener(this);
            tiltOn = false;
            c.pose.rest();
            return;
        }
        if (tiltOn) return;
        // 不用系统合成好的“重力传感器”：它要靠陀螺仪，这台车机的陀螺仪单位像是报错了，见 Nose
        Sensor s = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (s == null || !sm.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)) { c.source("姿态", "这台车机没有姿态传感器"); return; }
        tiltOn = true;
    }

    @Override public void onSensorChanged(SensorEvent e) { c.pose.gravity(e.values[0], e.values[1], e.values[2], "加速度传感器"); }
    @Override public void onAccuracyChanged(Sensor s, int a) { }

    // ------------------------------------------------------------ 高德车机版的标准广播

    /** 装没装高德地图车机版。车上自带的那个不算，它不往外发 */
    private void map() { c.amap.installed(app.getPackageManager().getLaunchIntentForPackage(Amap.APP) != null); }

    /** 别的应用装上了、卸掉了 */
    private final BroadcastReceiver apps = new BroadcastReceiver() {
        @Override public void onReceive(Context x, Intent i) { if (i.getData() != null && Amap.APP.equals(i.getData().getSchemeSpecificPart())) map(); }
    };

    private final BroadcastReceiver amap = new BroadcastReceiver() {
        @Override public void onReceive(Context x, Intent i) {
            try {
                Bundle b = i.getExtras();
                if (b == null) return;
                Map<String, Object> m = new HashMap<String, Object>();
                for (String k : b.keySet()) {
                    Object o = b.get(k);
                    if (o instanceof Number || o instanceof Boolean) m.put(k, o);
                    else if (o instanceof CharSequence && ((CharSequence) o).length() <= 65536) m.put(k, o.toString());
                }
                c.amap.got(m, c.pf.up());
            } catch (RuntimeException e) {
                // 任何应用都能发这个广播，内容不可信，坏的直接丢
                c.source(AMAP, "收到看不懂的内容");
            }
        }
    };
}
