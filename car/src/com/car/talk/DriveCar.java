package com.car.talk;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import com.car.talk.link.Log;
import com.car.talk.link.Own;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;

/** {@link Drive} 在车机上要的那几样：系统给的，和车外日志里听到的（{@link CarState}） */
final class DriveCar implements Drive.Car {
    /** 模拟器上的总线在电脑里，和座舱一样 */
    private static final boolean FAKE = Build.HARDWARE.matches("ranchu|goldfish");
    private final Context app;
    private final CarState c;

    DriveCar(Context app, CarState c) {
        this.app = app;
        this.c = c;
    }

    /** 座舱认得这台车的总线。要看一遍车型配置，别在主线程上问 */
    static boolean known(Context app, CarState c) {
        try { return Drive.rules(new DriveCar(app, c)) != null; }
        catch (RuntimeException e) { Log.w("Drive", "座舱的车型配置读不出来: " + e); return false; }
    }

    @Override public byte[] open(String name) { try { return Own.text("cockpit/" + name).getBytes("UTF-8"); } catch (IOException e) { return null; } }
    @Override public String model() { return Build.MODEL; }
    @Override public String build() { return Build.DISPLAY; }
    @Override public long up() { return SystemClock.elapsedRealtime(); }
    @Override public File home() { return new File(app.getFilesDir(), "cockpit"); }
    @Override public List<String> at() { return FAKE ? Collections.singletonList("10.0.2.2:18401") : null; }
    /** 和座舱的 AndroidPlatform 写得一样：连总线的保险两边合用，认的是哪一次开机 */
    @Override public String boot() {
        int n = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        return n >= 0 ? "n" + n : "t" + (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 600000;
    }

    @Override public long link() { return c.heardAt(); }
    @Override public float road() { return c.road(); }
    @Override public long roadAge() { return c.roadAge(); }
    @Override public int kmh() { return c.kmh(); }
    @Override public int lever() { return c.prnd(); }
    @Override public int cog() { return c.cog(); }
    @Override public boolean manual() { return c.manual(); }
    @Override public int foot() { return c.foot(); }
    @Override public int pedal(boolean gas) { return c.pedal(gas); }
    @Override public int ignition() { return c.ignition(); }
}
