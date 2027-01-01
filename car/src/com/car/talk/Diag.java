package com.car.talk;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.DisplayMetrics;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Mind;
import com.car.talk.link.Update;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** 诊断：把和车外喇叭有关的情况收在一起，存成文件给人看。全是读取，不改任何东西 */
final class Diag {
    private Diag() { }

    /** 检查一遍，顺便存一份到 Download */
    static JSONObject run(Context c) throws Exception {
        String text = text(c), file = "";
        try {
            File dir = PhoneFiles.downloads();
            dir.mkdirs();
            File f = new File(dir, "鸣野诊断_" + new SimpleDateFormat("MMdd_HHmm", Locale.US).format(new Date()) + ".txt");
            FileOutputStream o = new FileOutputStream(f);
            try { o.write(text.getBytes("UTF-8")); } finally { o.close(); }
            file = f.getPath();
        } catch (Exception ignore) { }
        return TalkHost.ok().put("text", text).put("file", file);
    }

    static String text(Context c) {
        StringBuilder s = new StringBuilder();
        Date now = new Date();
        s.append("鸣野 ").append(AppVersion.TEXT).append("（").append(AppVersion.CODE).append("） ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now)).append('\n');
        s.append("更新：").append(Update.about(c)).append('\n');
        s.append(CabinAudio.status()).append('\n');
        DisplayMetrics m = c.getResources().getDisplayMetrics();
        s.append("车机 ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append("，Android ").append(Build.VERSION.RELEASE)
                .append("（API ").append(Build.VERSION.SDK_INT).append("），").append(m.widthPixels).append('×').append(m.heightPixels).append("，密度 ").append(m.densityDpi).append('\n');
        try {
            PackageInfo w = android.webkit.WebView.getCurrentWebViewPackage();
            s.append("网页内核 ").append(w == null ? "没有" : w.versionName).append('\n');
        } catch (Throwable ignore) { }
        s.append("权限：麦克风").append(has(c, android.Manifest.permission.RECORD_AUDIO)).append(" 存储").append(has(c, android.Manifest.permission.WRITE_EXTERNAL_STORAGE))
                .append(" 悬浮窗").append(Settings.canDrawOverlays(c) ? "有" : "没有").append('\n');
        CockpitLink k = CockpitLink.get(c);
        String can = k.can();
        s.append("仪表盘：").append(!k.wanted() ? "关着" : can.isEmpty() ? k.up() ? "开着，正在运行" : "开着，没有运行" : can.equals("os") ? "系统太旧，用不了" : "要重新安装一次").append('\n');
        s.append("能解的音频：").append(AudioDecoder.knows()).append('\n');
        s.append("局域网地址：").append(UploadServer.nics()).append("，二维码用 ").append(UploadServer.ips(c)).append('\n');

        s.append("\n== 车外系统 ").append(ChannelConfig.host()).append(':').append(ChannelConfig.port()).append('\n');
        s.append("播放参数 ").append(ChannelConfig.waveArgs()).append("，高清方式 ").append(ExtPlayer.hdWay).append("，能自己取文件 ").append(ExtPlayer.get().canPull() ? "能" : "不能或没试过").append(ChannelConfig.ready() ? "" : "，这款车还没适配，声音只在车里放").append('\n');
        String d = ChannelConfig.shareDir();
        String[][] ask = {{"系统", "uname -a"}, {"播放程序", "ls -l /bin/wave"}, {"取文件程序", "which ftp"}, {"解码程序", "which awk stty dd cksum"}, {"声卡", "ls /dev/snd"},
                {"混音组", "mix_ctl -a 0 groups 2>&1 | awk 'NR<13'"}, {"共享目录空间", "df -k " + d}, {"共享目录", "ls -l " + d + " | tail -n 25"}, {"正在放声音的程序", "pidin -F '%a %A' 2>&1 | grep -i wave | tail -n 5"},
                {"日志里最近的车辆信号", "slog2info 2>/dev/null | grep -E '\\]\\w+ value:|AVAS-OTHER|seatWarn=|lock cur=' | grep -v VehLgtAccel | tail -n 50"},
                {"日志里和挡位、电量有关的", "slog2info 2>/dev/null | grep -iE 'gear|prnd|[^a-z]soc[^k]|battery' | grep -v AVAS-OTHER | tail -n 25"}, {"日志里和车外功放有关的", "slog2info 2>/dev/null | grep -iE 'AMPONOFF|A2B|amp_?(on|off|mute|power)' | tail -n 20"}};
        if (!ChannelConfig.canReachQnx()) {
            s.append("[系统] 跳过：本机未见车内有线网卡（eth*），避免非车机或 VPN 下超时\n");
        } else for (String[] a : ask) {
            if (ChannelConfig.needsAuth() || !ChannelConfig.ready()) break;
            String r;
            try { r = clean(ExtPlayer.get().ask(a[1], a[1].startsWith("slog2info") ? 9000 : 3000), a[1]); }      // 日志多的话要翻好几秒
            catch (Exception e) { r = "读不到：" + e.getMessage(); }
            s.append('[').append(a[0]).append("] ").append(r.length() == 0 ? "没有输出" : r).append('\n');
            if (r.startsWith("读不到")) break;          // 连不上就别一条条等了
        }

        s.append("连接记录（本次运行）").append(ChannelConfig.history()).append('\n');
        s.append("当前模板（不代表实际年款）").append(Cars.now(c).name).append('\n');
        s.append(HeadUnit.paths(c));
        s.append(CarProbe.summary(c));
        s.append("\n== 车辆信号\n");
        s.append(Scenes.get(c).car().about());
        int[] n = Brief.count(Scenes.get(c).book().json());
        s.append("信号记忆库：好的 ").append(n[0]).append(" 条，标成不对的 ").append(n[1]).append(" 条\nAI 助手：").append(TalkHost.get(c).mindAbout()).append('\n');
        Map<String, String> p = new TreeMap<String, String>(VehicleMonitor.readAll());
        for (Map.Entry<String, String> e : p.entrySet()) s.append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
        if (p.isEmpty()) s.append("标准车辆属性用不上\n");
        String boots = BootLog.recent(c);
        if (boots.length() > 0) s.append("最近几次开机：\n").append(boots);
        s.append("上次场景音：").append(Scenes.get(c).lastNote()).append("\n最近识别到的动作，新的在前：\n").append(Scenes.get(c).recent());

        s.append("\n== 常见的车辆属性，一项项问\n").append(VehicleMonitor.table());

        s.append("\n== 名字像车辆状态的系统设置\n");
        for (String t : new String[]{"system", "global", "secure"}) settings(c, t, s);

        s.append("\n== 本软件最近的记录\n").append(log());
        return Mind.noId(s.toString());
    }

    /** 有的车机把车辆状态写在系统设置里。只挑名字像的，账号、网络之类的不碰 */
    private static void settings(Context c, String table, StringBuilder s) {
        try (Cursor q = c.getContentResolver().query(Uri.parse("content://settings/" + table), new String[]{"name", "value"}, null, null, null)) {
            while (q != null && q.moveToNext()) {
                String n = q.getString(0), v = q.getString(1);
                if (n != null && v != null && v.length() <= 60 && VEHICLE.matcher(n).find() && !Mind.whose(n, v)) s.append(table).append('/').append(n).append(" = ").append(v).append('\n');
            }
        } catch (Exception e) { s.append(table).append(" 读不到：").append(e.getMessage()).append('\n'); }
    }
    private static final Pattern VEHICLE = Pattern.compile("belt|buckle|seat|soc|battery|charge|energy|range|fuel|gear|door|lock|light|lamp|vehicle|(?<![a-z])car(?![a-z])|gwm|avas", Pattern.CASE_INSENSITIVE);

    private static String has(Context c, String perm) {
        return c.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED ? "有" : "没有";
    }

    /** 去掉回显的命令行和提示符 */
    private static String clean(String r, String cmd) {
        StringBuilder o = new StringBuilder();
        for (String l : r.split("[\r\n]+")) {
            l = l.trim();
            if (l.length() == 0 || l.equals("#") || l.contains("CT\"\"DONE") || l.contains(cmd)) continue;
            if (o.length() > 0) o.append("\n    ");
            o.append(l.startsWith("# ") ? l.substring(2) : l);
        }
        return o.toString();
    }

    private static String log() {
        StringBuilder s = new StringBuilder();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-t", "400", "-v", "time", "--pid", String.valueOf(android.os.Process.myPid())});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            for (String l; (l = r.readLine()) != null; ) s.append(l).append('\n');
            r.close();
        } catch (Exception e) { s.append("读不到：").append(e.getMessage()); }
        return s.toString();
    }
}
