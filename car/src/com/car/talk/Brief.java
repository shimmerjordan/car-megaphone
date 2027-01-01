package com.car.talk;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 「现在的情况」：问 AI 时跟着问题一起发出去的，也是「看看会发什么」里看到的。手机上的 AI 也来问这一份。
 * 只写查问题用得到的。手机的名字、自己录的声音叫什么、打过的字、文件名都不写；发出去之前 Mind 还会再抹一遍地址之类的。
 */
final class Brief {
    private Brief() { }

    /** 只要这几种记录：别的里面可能有名字。实时喊话每一片都记一行，看不过来，只留出错的 */
    private static final String LIKE = "(?:Scenes|CarState|LogTail|SignalLearn|ExtPlayer|ExtStream|LiveTalk|BallTalk|QnxClient|RecShout|Tune|Update|HardKeyBinder|VrKeyTalk|VrKeyUp|FloatBall|VehicleMonitor|TalkHost|CarTalkDsp|Ai|Mind|Book|Sing|Morph|Volc|闪退): "
            + "(?!(?:push|play)\\[\\d+\\] (?!失败)|片\\d|人声写入#|transact|scene action)";

    static String text(Context c) {
        StringBuilder s = new StringBuilder();
        SharedPreferences sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        TalkHost h = TalkHost.get(c);
        s.append("车机端 ").append(AppVersion.TEXT).append("，车机型号 ").append(Build.MODEL).append("，Android ").append(Build.VERSION.RELEASE).append("，现在是 ").append(day("yyyy-MM-dd HH:mm:ss", System.currentTimeMillis())).append('\n');
        CarFile f = Cars.now(c);
        s.append("车型配置：").append(f.name).append(Cars.built(f.id) ? "，自带的" : "，导入的").append(f.knows().isEmpty() ? "，里面没有信号，都要自己识别" : "，不用识别就认得 " + f.knows()).append('\n');
        String link = ExtPlayer.linkState;
        if (!ChannelConfig.ready()) s.append("车外喇叭：这款车还没适配，没有连上车外系统，所有声音只在车里响。演练模式不用管");
        else s.append("车外喇叭：").append(link.equals("ok") ? "已接通" : link.length() == 0 ? "这次打开还没用过" : "接不通，" + link).append("。演练模式").append(TalkHost.isSandbox() ? "开着，所有声音只在车里响" : "关着");
        s.append("。").append(Outside.wakeMs == 0 ? "喇叭没有预热" : "喇叭提前 " + Outside.wakeMs + " 毫秒预热").append(sp.contains("wake_said") ? "，测量过" : "，没有测量").append("。播放时长上限：")
                .append(UsbSpeaker.isUsbReady() ? "接了 USB 声卡，上限固定，循环播放、声浪和一直开着的麦克风 " + Fuse.span(Fuse.USB.loop()) + "，喊话和音效连续响 " + Fuse.span(Fuse.USB.most()) : "连续响 " + Fuse.span(Fuse.CAR.most()) + "，10 分钟内累计" + (Fuse.CAR.sum() == 0 ? "不限" : " " + Fuse.span(Fuse.CAR.sum()))).append('\n');
        String way = h.shoutMode();
        s.append("喊话方式：").append(way.equals("live") ? "实时喊话" : way.equals("rec") ? "录音试听" : "松手播出").append("。喊话音量 ").append(WavUtil.volumeLevel).append("，音效音量 ").append(WavUtil.sfxVolumeLevel).append("，都是满分 10\n");
        s.append("高清音质").append(on(ExtPlayer.hdWay > 0)).append("，喊话时降噪").append(on(sp.getBoolean("nr", false)))
                .append("，声音加厚").append(on(sp.getBoolean("vb", false))).append("，声音效果是").append(new String[]{"原声", "大喇叭", "对讲机", "低沉", "混响"}[Math.max(0, Math.min(4, WavUtil.voiceMode))]).append("。变声（松手播出时用火山引擎换声音）").append(Morph.get(c).about()).append('\n');
        s.append("权限：麦克风").append(has(c, Manifest.permission.RECORD_AUDIO)).append("，存储").append(has(c, Manifest.permission.READ_EXTERNAL_STORAGE)).append("，悬浮窗").append(FloatBallService.canDraw(c) ? "有" : "没有").append('\n');
        s.append("悬浮球").append(on(sp.getBoolean("ball", true))).append(FloatBallService.running ? "" : "，现在没显示").append("。开机自动显示").append(on(sp.getBoolean("autostart", false))).append("。方向盘语音键喊话").append(key(c, sp)).append('\n');
        PhoneLink p = PhoneLink.get(c);
        try { s.append("允许手机连接").append(on(PhoneLink.wanted(c))).append("，配对过 ").append(p.list().length()).append(" 台，").append(p.peer().length() > 0 ? "现在有一台连着" : "现在没有连着的").append('\n'); }
        catch (Exception ignore) { }
        s.append("放歌和唱歌：").append(h.musicOn() ? "在车外" : "在车里").append("。K 歌话筒连着 ").append(Sing.get(c).count()).append(" 部。更新：").append(update(h.update().json(AppVersion.NAME))).append('\n');
        s.append("自动播放：").append(AutoPlay.get(c).brief()).append('\n');
        s.append("仪表盘功能：").append(CockpitLink.get(c).about()).append('\n');
        scenes(Scenes.get(c), s);
        String log = Log.tail(25, LIKE);
        s.append("最近的提醒和错误：").append(log.length() == 0 ? "没有\n" : "\n" + log);
        return s.toString();
    }

    private static void scenes(Scenes all, StringBuilder s) {
        JSONObject o = all.json();
        s.append("场景音量 ").append(o.optInt("level")).append('\n');
        JSONArray a = o.optJSONArray("list"), now = o.optJSONArray("now"), past = o.optJSONArray("past");
        StringBuilder off = new StringBuilder();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (!x.optBoolean("on")) { off.append(off.length() == 0 ? "" : "、").append(x.optString("name")); continue; }
            String v = x.optString("sound");
            s.append("场景 ").append(x.optString("name")).append("：已打开，").append(v.startsWith("lib:") ? "用自己的声音" : v.startsWith("say:") ? "用行车语" : v.startsWith("chime:") ? "用自带提示音" : "用默认提示音")
                    .append(x.isNull("out") ? "" : x.optBoolean("out") ? "，在车外响" : "，在车里响").append("。").append(x.optString("sig_text")).append('\n');
        }
        s.append("未打开的场景：").append(off.length() == 0 ? "没有" : off).append('\n');
        s.append("当前读数：");
        for (int i = 0; now != null && i < now.length(); i++) s.append(i == 0 ? "" : "，").append(now.optJSONArray(i).optString(0)).append(' ').append(now.optJSONArray(i).optString(1));
        s.append('\n');
        JSONObject l = o.optJSONObject("learn");
        if (l != null && !l.optString("state").equals("idle")) {
            int n = l.optJSONArray("items") == null ? 0 : l.optJSONArray("items").length();
            s.append("识别").append(Topic.of(l.optString("topic")).name).append("信号：").append(l.optString("state").equals("run") ? "正在识别" : l.optInt("used") >= 0 ? "识别成功，已启用" : n > 0 ? "有 " + n + " 条接近的，还没选" : "没有识别到")
                    .append("，期间看到 ").append(l.optInt("count")).append(" 次变化\n");
        }
        if (o.optJSONObject("trial") != null && o.optJSONObject("trial").optBoolean("on")) s.append("正在试车\n");
        int[] n = count(all.book().json());
        s.append("信号记忆库：好的 ").append(n[0]).append(" 条，标成不对的 ").append(n[1]).append(" 条\n");
        s.append("最近识别到的动作，新的在前：").append(past == null || past.length() == 0 ? "没有\n" : "\n");
        for (int i = 0; past != null && i < Math.min(12, past.length()); i++) s.append("  ").append(day("MM-dd HH:mm:ss", past.optJSONObject(i).optLong("at"))).append(' ').append(past.optJSONObject(i).optString("name")).append("：").append(past.optJSONObject(i).optString("did")).append('\n');
    }

    /** {好的, 标成不对的} */
    static int[] count(JSONArray a) {
        int[] n = new int[2];
        for (int i = 0; i < a.length(); i++) {
            String st = a.optJSONObject(i).optString("state");
            if (st.length() == 0) n[0]++; else if (st.equals("bad")) n[1]++;
        }
        return n;
    }

    private static String key(Context c, SharedPreferences sp) {
        if (Cars.now(c).wheel == 0) return "这款车没有接";
        if (!sp.getBoolean(VrKeyReceiver.PREF_KEY, false)) return "关着";
        String w = HardKeyBinderMonitor.status();
        return "开着，" + (w.equals("direct") || w.equals("online") ? "已接上" : w.equals("wait") ? "正在接" : w.equals("auth") ? "车机屏幕上有一个允许 USB 调试要点一下" : "收不到松手信号，说完停一会儿自动结束") + (Iccoa.isEnabled(c) && !w.matches("direct|wait") ? "，长按时 Carlink 也会弹出" : "");
    }

    private static String update(JSONObject u) {
        String v = u.optString("ver"), why = u.optString("why");
        return (v.length() == 0 ? u.optLong("at") == 0 ? "未检查" : "已是最新" : "有新版 " + v + (u.optBoolean("fell") ? "，更新失败，已退回" : "")) + (why.length() == 0 ? "" : "，" + why);
    }

    private static String on(boolean b) { return b ? "开着" : "关着"; }
    private static String has(Context c, String perm) { return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED ? "有" : "没有"; }
    private static String day(String f, long t) { return new SimpleDateFormat(f, Locale.US).format(new Date(t)); }
}
