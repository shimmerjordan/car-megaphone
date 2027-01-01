package com.cockpitlab.phone;

import android.app.Application;
import android.content.Context;

import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.droid.Self;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Date;

public final class App extends Application {
    Link link;
    Transfers transfers;
    Updates updates;
    Home home;

    static App of(Context c) { return (App) c.getApplicationContext(); }

    /** 上次闪退的原因，只留最近一次，上报日志时带上 */
    static File crash(Context c) { return new File(c.getFilesDir(), "crash.txt"); }

    private void note(Throwable e) {
        StringWriter w = new StringWriter();
        e.printStackTrace(new PrintWriter(w, true));
        String s = Self.name() + "　" + new Date() + "\n" + BlackBox.clean(w.toString());
        try (OutputStream o = new FileOutputStream(crash(this))) { o.write(s.getBytes("UTF-8")); } catch (IOException x) { /* 记不下来就照常闪退 */ }
    }

    @Override public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler was = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try { note(e); } finally { if (was != null) was.uncaughtException(t, e); }
        });
        Kit.init(this);
        link = new Link(this);
        transfers = new Transfers(this, link);
        updates = new Updates(this, link, transfers);
        home = new Home(this, link);
    }
}
