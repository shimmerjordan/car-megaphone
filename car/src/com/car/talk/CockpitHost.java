package com.car.talk;

import android.content.Context;
import android.content.Intent;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Own;
import com.car.talk.link.Tell;
import com.car.talk.link.Update;
import com.cockpitlab.car.Host;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** 座舱的几个进程要向鸣野要的东西。这个类在座舱的进程里用，不在主进程里，别碰 TalkHost、Log 这些 */
final class CockpitHost implements Host {
    private final Context c;
    private boolean told;

    CockpitHost(Context c) { this.c = c; }

    /** 座舱自己结束以前留的一句话，主进程看见它没了就来读，见 CockpitLink */
    static File last(Context c) { return new File(c.getNoBackupFilesDir(), "cockpit-last"); }

    /** 仪表盘关掉了、完全退出了，就放着这个文件，见 wanted。不去读主进程的设置：那边正写着的时候来读，会把它刚写的弄丢 */
    private static File off(Context c) { return new File(c.getNoBackupFilesDir(), "cockpit-off"); }
    static void rest(Context c, boolean yes) {
        if (yes) try { off(c).createNewFile(); } catch (IOException ignore) { }
        else off(c).delete();
    }
    @Override public boolean wanted() { return !off(c).exists(); }

    @Override public InputStream open(String path) throws IOException { return Own.open("cockpit/" + path); }
    @Override public int icon(Context x) { return Own.icon(x); }
    @Override public String version() { return AppVersion.TEXT; }
    @Override public int code() { return AppVersion.CODE; }
    @Override public String repo(String path) throws IOException { return Update.repo(path); }
    @Override public Intent home(Context x) { return BoardActivity.cockpit(x); }
    /** 收件的地址主进程取过，这个进程里要自己取一次 */
    @Override public synchronized boolean tells() {
        if (!told) { Tell.load(c); told = true; }
        return Tell.on();
    }
    @Override public String tell(File zip) throws IOException { tells(); return Tell.send(zip); }

    @Override public void stuck(String why) {
        try (FileOutputStream o = new FileOutputStream(last(c))) { o.write(why.getBytes("UTF-8")); o.getFD().sync(); }
        catch (IOException ignore) { }
    }
}
