package com.cockpitlab.droid;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import com.cockpitlab.core.up.Fetch;
import com.cockpitlab.core.up.Release;
import com.cockpitlab.core.up.Slots;
import com.cockpitlab.core.up.Updater;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

/** 应用更新自己：正在跑哪一版，新版对不对，能不能不经过安装界面换上，换上后重新启动。车机和手机共用。类名不能改，见 Starter。 */
public abstract class Self implements Updater.Host {
    protected final Context app;

    protected Self(final Context app) {
        this.app = app;
        Thread t = new Thread(() -> slots(app).tidy(), "update-tidy");
        t.setDaemon(true);
        t.start();
    }

    private static Slots slots(Context c) { return new Slots(new File(c.getNoBackupFilesDir(), "run")); }

    /** 去哪里查。两处要查的话用同一个，只问一次 */
    public static Fetch net() { return new Fetch(Ver.API, Ver.WEB, Ver.CDN); }

    /** 正在跑的这一版，不一定是装着的那一版 */
    public static String name() { return Ver.NAME; }
    public static int code() { return Ver.CODE; }

    @Override public String version() { return Ver.NAME; }
    @Override public File dir() { return new File(app.getCacheDir(), "update"); }
    @Override public Map<String, Object> story() { return slots(app).story(); }
    @Override public void heard() { slots(app).heard(); }

    // ------------------------------------------------------------ 跑得好不好

    /** 界面画出来了。再过一会儿没事，新版就算换成功 */
    public static void shown(Context c) {
        final Context a = c.getApplicationContext();
        slots(a).shown(Ver.CODE);
        new Handler(Looper.getMainLooper()).postDelayed(() -> slots(a).steady(Ver.CODE), Slots.STEADY_MS);
    }

    /** 界面卡死，马上要自己结束。刚换上的新版这样就退回去 */
    public static void stuck(Context c, String why) {
        slots(c).fell(Ver.CODE, why, SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime(), System.currentTimeMillis());
    }

    /** 给诊断报告看的 */
    public static String story(Context c) { return Ver.CODE + "，" + slots(c); }

    // ------------------------------------------------------------ 新版对不对

    private PackageInfo look(String apk) {
        // 安卓 9 上只写后一个的话，不会去读签名
        int f = PackageManager.GET_SIGNATURES | (Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : 0);
        try { return apk != null ? app.getPackageManager().getPackageArchiveInfo(apk, f) : app.getPackageManager().getPackageInfo(app.getPackageName(), f); }
        catch (PackageManager.NameNotFoundException e) { return null; }
    }

    private static Set<Signature> signers(PackageInfo p) {
        Signature[] s = p == null ? null : Build.VERSION.SDK_INT >= 28 && p.signingInfo != null ? p.signingInfo.getApkContentsSigners() : p.signatures;
        return new HashSet<>(Arrays.asList(s == null ? new Signature[0] : s));
    }

    @Override public String check(File f, Release r) {
        PackageInfo p = look(f.getPath());
        if (p == null) return "安装包打不开";
        if (!app.getPackageName().equals(p.packageName)) return "不是这个应用的安装包";
        if (!r.version.equals(p.versionName) || p.versionCode <= Ver.CODE) return "安装包的版本不对";
        Set<Signature> s = signers(p);
        return s.isEmpty() || !s.equals(signers(look(null))) ? "安装包的签名不对" : null;
    }

    /** 清单、图标这些东西换代码换不掉。和装着的那一份一样，才能不经过安装界面换上 */
    private static String shell(String apk) {
        try (ZipFile z = new ZipFile(apk); InputStream in = z.getInputStream(z.getEntry("assets/shell"))) {
            byte[] b = new byte[64];
            return new String(b, 0, Math.max(0, in.read(b)), "UTF-8");
        } catch (IOException | RuntimeException e) { return ""; }
    }

    /** 是比现在新的本应用，而且能自己换上，就返回它的版本；不是就返回 null */
    public String fits(File f) {
        if (Build.VERSION.SDK_INT < 28) return null;
        PackageInfo p = app.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
        if (p == null || !app.getPackageName().equals(p.packageName) || p.versionCode <= Ver.CODE) return null;
        String s = shell(f.getPath());
        return !s.isEmpty() && s.equals(shell(app.getApplicationInfo().sourceDir)) ? p.versionName : null;
    }

    // ------------------------------------------------------------ 换上

    /** 放好新版，下次启动就是它。f 会被挪走 */
    protected void swap(File f, Release r) throws IOException {
        slots(app).put(app.getPackageManager().getPackageArchiveInfo(f.getPath(), 0).versionCode, r.version, f, Ver.CODE);
    }

    /** 重新启动，不会返回。seen 是用户正看着界面，起来以后再把界面打开；没在看的话，后台服务由系统拉起来 */
    protected void relaunch(boolean seen) {
        try { if (seen) Relay.go(app); } finally { Process.killProcess(Process.myPid()); }
    }
}
