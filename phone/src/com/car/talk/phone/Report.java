package com.car.talk.phone;

import android.Manifest;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Clean;
import com.car.talk.link.Give;
import com.car.talk.link.Log;
import com.car.talk.link.Mind;
import com.car.talk.link.Update;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 导出日志：车机给的那一包（车机端的 LogPack），加上手机自己的情况和运行记录，合成一个 zip。
 * 只在手机上做，发不发出去由用户自己点。配对钥匙不写进去；通话短信、账号密码、位置坐标、车架号由 {@link Clean} 去掉。
 */
final class Report {
    private static final String SAY = "哪里不对.txt";
    /** 收件那头一份最多 8 MB。车机那一包里黑匣子排在最后，放不下的是它们 */
    private static final long ROOM = 7600 << 10;

    private Report() { }

    /** @param car 车机给的那一包，没有就是 null；why 写明为什么没有。say 上报问题时用户写的，没有就是 null */
    static File make(Context c, CarLink link, String name, File car, String why, JSONObject say) throws IOException {
        File dir = Give.dir(c);
        File[] old = dir.listFiles();
        for (File f : old == null ? new File[0] : old) if (f.getName().endsWith(".zip")) f.delete();       // 只留最近一份，「下载」里的不动
        File out = new File(dir, name);
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            if (say != null) put(z, SAY, said(say));
            put(z, "手机/手机情况.txt", about(c, link, why));
            ByteArrayOutputStream acts = new ByteArrayOutputStream(), log = new ByteArrayOutputStream();
            Log.copyActs(acts);
            put(z, "手机/操作记录.txt", acts.toString("UTF-8"));
            Log.copy(log);
            put(z, "手机/运行记录.txt", log.toString("UTF-8"));
            /* 车机端可能还是旧版，到这里再过一遍 */
            if (car != null) try (ZipInputStream in = new ZipInputStream(new FileInputStream(car))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null && out.length() < ROOM; ) if (e.getName().matches("(?:车机|座舱)/.*") && !e.getName().contains("..")) { put(z, e.getName(), text(in)); z.closeEntry(); }
            }
        }
        return out;
    }

    private static String said(JSONObject say) { return say.optString("what") + "\n" + say.optString("text") + "\n\n联系方式：" + say.optString("reach") + "\n"; }

    /** 已经打好的包，补上哪里不对 */
    static void note(Context c, File zip, JSONObject say) throws IOException {
        if (zip == null) throw new IOException("日志包不存在，请重新打包");
        File to = new File(c.getCacheDir(), "note.zip");
        try {
            try (ZipInputStream in = new ZipInputStream(new FileInputStream(zip)); ZipOutputStream z = new ZipOutputStream(new FileOutputStream(to))) {
                put(z, SAY, said(say));
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) if (!e.getName().equals(SAY)) put(z, e.getName(), text(in));
            }
            if (!to.renameTo(zip)) throw new IOException("日志包没有写好，请重新打包");
        } finally { to.delete(); }
    }

    private static void put(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(Clean.file(name, text).getBytes("UTF-8"));
    }

    private static String text(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toString("UTF-8");
    }

    private static String about(Context c, CarLink link, String why) {
        StringBuilder s = new StringBuilder();
        s.append("鸣野手机端 ").append(AppVersion.TEXT).append("，导出时间 ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())).append('\n');
        s.append("更新：").append(Update.about(c)).append('\n');
        s.append("手机 ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append("，Android ").append(Build.VERSION.RELEASE).append("（API ").append(Build.VERSION.SDK_INT).append("），系统 ").append(Build.DISPLAY).append('\n');
        PackageInfo w = Build.VERSION.SDK_INT >= 26 ? android.webkit.WebView.getCurrentWebViewPackage() : null;
        s.append("网页内核 ").append(w == null ? "没有" : w.packageName + " " + w.versionName).append('\n');
        s.append("权限：麦克风").append(has(c, Manifest.permission.RECORD_AUDIO)).append(Build.VERSION.SDK_INT < 33 ? "" : "，通知" + has(c, Manifest.permission.POST_NOTIFICATIONS))
                .append("，安装未知应用").append(c.getPackageManager().canRequestPackageInstalls() ? "有" : "没有").append('\n');
        PowerManager p = c.getSystemService(PowerManager.class);
        s.append("省电：").append(p.isPowerSaveMode() ? "省电模式开着" : "没开省电模式").append(p.isIgnoringBatteryOptimizations(c.getPackageName()) ? "，后台不受限" : "，后台按系统默认的来").append('\n');
        SharedPreferences sp = c.getSharedPreferences("phone", Context.MODE_PRIVATE);
        s.append("设置：");
        for (String k : new String[]{"mode", "defer", "sense", "nr", "awake"}) s.append(k).append('=').append(sp.contains(k) ? sp.getAll().get(k) : "默认").append(' ');
        Finder.Car car = link.car;
        s.append("\n车机：").append(link.on() ? "连着" : "没连着（" + link.phase + " " + link.why + "）").append(car == null ? "" : " " + car.host).append("，车机端 ").append(link.version.length() == 0 ? "没见过" : AppVersion.show(link.version)).append('\n');
        s.append("AI 助手：").append(Hub.get(c).mind.about()).append('\n');
        s.append("车机的记录：").append(why.length() == 0 ? "在「车机」文件夹里" : "没有，" + why).append('\n');

        s.append("\n== 网络\n");
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                s.append(n.getName());
                for (InterfaceAddress a : n.getInterfaceAddresses()) if (a.getAddress().isSiteLocalAddress()) s.append(' ').append(a.getAddress().getHostAddress()).append('/').append(a.getNetworkPrefixLength()).append(car == null ? "" : near(a, car.host) ? "（和车机同一个网段）" : "（和车机不在一个网段）");
                s.append('\n');
            }
        } catch (Exception e) { s.append("读不到：").append(e).append('\n'); }

        if (Build.VERSION.SDK_INT >= 30) { s.append("\n== 前几次是怎么退出的\n"); exits(c, s); }

        s.append("\n== 系统日志里和本软件有关的\n");
        try {
            java.lang.Process l = new ProcessBuilder("logcat", "-d", "-t", "600", "-v", "time", "--pid", String.valueOf(Process.myPid())).redirectErrorStream(true).start();
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            try (InputStream in = l.getInputStream()) { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); }
            s.append(o.toString("UTF-8"));
        } catch (IOException e) { s.append("读不到：").append(e).append('\n'); }
        return Mind.noId(s.toString());
    }

    /** 连不上车机，多半是两边不在一个网里 */
    private static boolean near(InterfaceAddress a, String host) {
        if (!host.matches("\\d+(?:\\.\\d+){3}")) return false;
        try {
            byte[] x = a.getAddress().getAddress(), y = InetAddress.getByName(host).getAddress();
            for (int i = 0; i < a.getNetworkPrefixLength(); i++) if (x.length != y.length || ((x[i / 8] ^ y[i / 8]) >> 7 - i % 8 & 1) != 0) return false;
            return true;
        } catch (IOException e) { return false; }
    }

    private static String has(Context c, String perm) { return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED ? "有" : "没有"; }

    /** 闪退、卡死、被系统清掉，安卓 11 起系统都记着 */
    @android.annotation.TargetApi(30)
    private static void exits(Context c, StringBuilder s) {
        for (ApplicationExitInfo x : c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 8)) s.append(x).append('\n');
    }
}
