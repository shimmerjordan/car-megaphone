package com.cockpitlab.phone;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.cap.Tape;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.droid.Self;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 手机里那份核心要的东西。它只管记设置、存图片，没有仪表可投，也不读车，所以大多是空的 */
final class PhonePlatform implements Platform {
    private static final String NO = "手机上没有这个";
    private final Context app;
    private final File dir;
    private final Handler ui = new Handler(Looper.getMainLooper());

    PhonePlatform(Context app) {
        this.app = app;
        dir = new File(app.getFilesDir(), "cockpit");
        dir.mkdirs();
    }

    @Override public File dir() { return dir; }
    @Override public File inbox() { return new File(dir, "inbox"); }
    @Override public File shared() { return null; }

    @Override public List<Screen> screens() { return Collections.emptyList(); }
    @Override public String missing(Screen s, boolean overlay) { return NO; }
    @Override public void open(String out, Screen s, boolean overlay) throws IOException { throw new IOException(NO); }
    @Override public void close(String out) { }
    @Override public void clearDisplay(Screen s, boolean overlay) { }
    @Override public String trouble(String out) { return null; }
    @Override public byte[] render(int w, int h, boolean jpeg, Draw d) throws IOException { throw new IOException(NO); }

    @Override public void runUi(Runnable r) { ui.post(r); }

    @Override public Map<String, Object> facts() { return Json.map(); }
    @Override public String install(File apk) throws IOException { throw new IOException(NO); }
    @Override public void askText(String title, String initial, TextBack back) { }
    @Override public void carLink(boolean on) { }

    @Override public String qnx() { return ""; }
    @Override public int adbPort() { return 0; }
    @Override public void collect(Capture.Shelf shelf) throws IOException { throw new IOException(NO); }
    @Override public Closeable watch(Tape tape) throws IOException { throw new IOException(NO); }
    @Override public boolean extra(String line, Capture.Sheet s) { return false; }
    @Override public void panic(String why) { }

    @Override public String version() { return Self.name(); }
    @Override public long wall() { return System.currentTimeMillis(); }
    @Override public long up() { return SystemClock.elapsedRealtime(); }
    @Override public String bootId() { return String.valueOf(Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, 0)); }
    @Override public String installId() { return Self.name(); }
}
