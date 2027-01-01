package com.cockpitlab.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.DisplayMetrics;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.net.Reports;
import com.cockpitlab.core.net.Tell;
import com.cockpitlab.droid.Mail;
import com.cockpitlab.droid.Self;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipOutputStream;

/** 上报日志：把用户写的话连同车机和手机的日志发给作者，换回一个编号；或者打成包，发给别人。 */
final class Report {
    private final App app;
    private final Link link;
    private final SharedPreferences sp;
    private final Deque<String> errors = new ArrayDeque<>();
    private volatile boolean busy;
    private volatile String id, why = "";

    Report(App app, Link link) {
        this.app = app;
        this.link = link;
        sp = app.getSharedPreferences("report", Context.MODE_PRIVATE);
        id = sp.getString("id", "");
    }

    /** 主界面自己报的错，留最近几条，上报时带上 */
    void error(String s) {
        synchronized (errors) {
            errors.add(new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date()) + "　" + (s.length() > 300 ? s.substring(0, 300) : s));
            if (errors.size() > 30) errors.poll();
        }
    }

    Map<String, Object> state() { return Json.map("on", Mail.of(app) != null, "busy", busy, "id", id, "why", why); }

    /** 在后台线程上调用 */
    Object act(Map<String, Object> m) throws Exception {
        final String say = Reports.said(Json.str(m, "what", ""), Json.str(m, "text", ""));
        if (Json.str(m, "do", "").equals("save")) {
            File d = new File(app.getCacheDir(), "share");
            d.mkdirs();
            final File f = new File(d, "座舱诊断_" + new SimpleDateFormat("MMdd_HHmm", Locale.CHINA).format(new Date()) + ".zip");
            byte[] b = pack(say);
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); }
            return app.home.ui(a -> { ShareProvider.share(a, ShareProvider.uri(f), f.getName()); return Json.map("ok", true); });
        }
        final Tell t = Mail.of(app);
        if (t == null) throw new IOException("这个安装包不能直接上报");
        synchronized (this) {
            if (busy) throw new IOException("正在发");
            busy = true;
        }
        id = why = "";
        link.io.execute(() -> {
            try {
                String got = t.send(pack(say));
                sp.edit().putString("id", got).apply();
                id = got;
            } catch (IOException | RuntimeException e) { why = e instanceof IOException ? Link.say(e) : "日志包没有打好"; }
            finally { busy = false; }
        });
        return Json.map("ok", true, "tell", state());
    }

    private byte[] pack(String say) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ZipOutputStream z = new ZipOutputStream(b);
        Reports.entry(z, Reports.SAY, say.getBytes("UTF-8"));
        Reports.entry(z, Reports.PHONE, phone().getBytes("UTF-8"));
        File crash = App.crash(app);
        if (crash.isFile()) try (InputStream in = new FileInputStream(crash)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            Transfers.pipe(in, o);
            Reports.entry(z, "手机/闪退.txt", BlackBox.clean(o.toString("UTF-8")).getBytes("UTF-8"));
        }
        CarClient c = app.home.car();
        if (c != null) try { Reports.pass(c.bytes("/api/report.zip"), z); }
        catch (IOException e) { Reports.entry(z, "车机/没有取到.txt", Link.say(e).getBytes("UTF-8")); }
        z.close();
        return b.toByteArray();
    }

    /** 手机这边的情况。不写地址和文件名 */
    private String phone() {
        DisplayMetrics d = app.getResources().getDisplayMetrics();
        StringBuilder s = new StringBuilder("座舱助手 " + Self.name() + "，安卓 " + Build.VERSION.RELEASE + "，" + Build.MANUFACTURER + " " + Build.MODEL + "\n");
        s.append("系统 ").append(Build.DISPLAY).append("，屏幕 ").append(d.widthPixels).append('×').append(d.heightPixels).append("，").append(d.densityDpi).append(" dpi\n");
        s.append("网页内核 ").append(Studio.kernel(app)).append('\n');
        s.append("连接：").append(new String[]{"没有连车机", "正在连", "已连上", "断开了"}[link.mode]).append(link.error.isEmpty() ? "" : "，" + link.error);
        if (link.mode >= Link.ON) s.append("，车机应用 ").append(Json.str(link.state, "version", "没有报版本"));
        s.append("\n配过对的车机 ").append(link.cars.size()).append(" 台\n版本文件：").append(Self.story(app)).append('\n');
        for (Transfers.Item i : app.transfers.items())
            s.append(i.up ? "上传到 " : "下载自 ").append(i.root).append("：").append(new String[]{"排队", "正在传", "完成", "没成", "等着问"}[i.state]).append("，").append(i.done).append(" / ").append(i.size).append("，").append(i.note).append('\n');
        for (Map<String, Object> u : new Map[]{app.updates.me.state(), app.updates.car.state()}) s.append("更新：").append(Json.write(u)).append('\n');
        synchronized (errors) { for (String e : errors) s.append("主界面：").append(e).append('\n'); }
        return BlackBox.clean(s.toString());
    }
}
