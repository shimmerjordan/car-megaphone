package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.HttpServer.Halt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** 诊断包，和车机这边的“上报日志”。 */
public final class Reports {
    /** 作者先看这一份 */
    public static final String SAY = "哪里不对.txt", CAR = "车机/检查结果.txt", PHONE = "手机/手机情况.txt", PACK = "采集/";

    private final Cockpit c;
    private volatile boolean busy;
    private volatile String id = "", why = "";

    public Reports(Cockpit c) { this.c = c; }

    /** 用户写的话。前面写明是哪个应用，作者一眼认得出来 */
    public static String said(String what, String text) {
        String t = text == null ? "" : text.trim();
        return "【座舱工坊】" + (what.isEmpty() ? "没选" : what) + (t.isEmpty() ? "" : "：" + (t.length() > 1000 ? t.substring(0, 1000) : t)) + "\n";
    }

    public static void entry(ZipOutputStream z, String name, byte[] b) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(b);
        z.closeEntry();
    }

    public byte[] zip(String say) throws Exception { return zip(say, null); }

    /** 诊断包：报告加全部黑匣子日志，去掉文件名和地址。say 是用户写的话，pack 是一起发的采集包，没有就是 null */
    private byte[] zip(String say, File pack) throws Exception {
        Map<String, Object> m = c.onUi(new Callable<Map<String, Object>>() { @Override public Map<String, Object> call() { return c.report(); } });
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ZipOutputStream z = new ZipOutputStream(b);
        if (say != null) entry(z, SAY, say.getBytes("UTF-8"));
        entry(z, CAR, brief(m).getBytes("UTF-8"));
        entry(z, "report.json", BlackBox.clean(Json.pretty(m)).getBytes("UTF-8"));
        c.box.flush();
        for (File f : c.box.files()) entry(z, "logs/" + f.getName(), BlackBox.clean(read(f)).getBytes("UTF-8"));
        // 包里的个人信息录的时候就涂掉了，已经压过，原样放进去
        if (pack != null) {
            z.setLevel(0);
            InputStream in = new FileInputStream(pack);
            try {
                z.putNextEntry(new ZipEntry(PACK + pack.getName()));
                byte[] k = new byte[65536];
                for (int n; (n = in.read(k)) > 0; ) z.write(k, 0, n);
                z.closeEntry();
            } finally { in.close(); }
        }
        z.close();
        return b.toByteArray();
    }

    private static String read(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try { return text(in); } finally { in.close(); }
    }

    private static String text(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toString("UTF-8");
    }

    /** 报告里和车况无关的：路名、航向和海拔看得出人在哪里，总里程；听什么歌；自己的图片视频叫什么；正在看的是哪部手机。只留“有没有” */
    public static void hide(Map<String, Object> m) {
        for (Object o : Json.arr(m.get("signals"))) if (Json.str(Json.obj(o), "key", "").matches("nav.*|heading|altitude|odo|title|artist")) Json.obj(o).put("v", "已隐藏");
        m.remove("roots");
        m.remove("job");
        if (m.get("media") instanceof List) m.put("media", Json.arr(m.get("media")).size());
        Map<String, Object> w = new LinkedHashMap<String, Object>(Json.obj(m.get("web")));
        w.remove("mediaList");
        m.put("web", w);
        Json.obj(m.get("cams")).remove("who");
    }

    /** 手机转交车机的诊断包。车机还是旧版时不会自己去掉文件名和地址，所以再去一遍 */
    public static void pass(byte[] zip, ZipOutputStream z) throws IOException {
        ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip));
        for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
            String s = text(in);
            if (e.getName().equals("report.json")) {
                try {
                    Map<String, Object> m = Json.parseObj(s);
                    hide(m);
                    s = Json.pretty(m);
                } catch (Json.ParseError x) { s = "这份报告读不懂"; }
            }
            entry(z, e.getName(), BlackBox.clean(s).getBytes("UTF-8"));
        }
    }

    /** 不用翻 JSON 就能看的几行 */
    private static String brief(Map<String, Object> m) {
        Map<String, Object> e = Json.obj(m.get("environment"));
        StringBuilder s = new StringBuilder("座舱工坊 " + Json.str(m, "version", "") + "，安卓 " + e.get("android") + "，" + e.get("maker") + " " + e.get("model") + "\n");
        for (Object o : Json.arr(m.get("outs"))) {
            Map<String, Object> x = Json.obj(o);
            s.append(x.get("name")).append("：").append(x.get("state")).append(" ").append(Json.str(x, "lock", "")).append('\n');
        }
        for (Map.Entry<String, Object> x : Json.obj(m.get("sources")).entrySet()) s.append(x.getKey()).append("：").append(x.getValue()).append('\n');
        for (Object o : Json.arr(m.get("findings"))) s.append(o).append('\n');
        String how = Json.str(Json.obj(m.get("last")), "how", "");
        if (!how.isEmpty()) s.append(how).append('\n');
        List<Object> l = Json.arr(m.get("smooth"));
        if (!l.isEmpty()) s.append(Json.str(Json.obj(l.get(l.size() - 1)), "say", "")).append('\n');
        return s.toString();
    }

    // ------------------------------------------------------------ 车机上直接发

    /** on 是这个安装包能不能直接发给作者 */
    public Map<String, Object> state() { return Json.map("on", c.pf.tell() != null, "busy", busy, "id", id, "why", why); }

    /** 一起发的采集包，没说要带就是 null。日志自己还要占一点地方 */
    private File pack(String name) throws Halt {
        if (name.isEmpty()) return null;
        for (File f : c.cap.packs()) if (f.getName().equals(name)) {
            if (f.length() > Tell.MOST - (1 << 20)) throw new Halt(409, "这个包有 " + DebugApi.size(f.length()) + "，太大了发不出去。存到下载目录，用 U 盘拷走");
            return f;
        }
        throw new Halt(409, "没有这个包");
    }

    /** 在后台线程上调用 */
    public Object act(Map<String, Object> m) throws Exception {
        final File pack = pack(Json.str(m, "pack", ""));
        final String say = said(Json.str(m, "what", ""), Json.str(m, "text", ""));
        if (Json.str(m, "do", "").equals("save")) {
            File d = c.pf.shared() == null ? c.pf.inbox() : c.pf.shared();
            File f = FileDesk.free(d, "座舱诊断_" + new SimpleDateFormat("MMdd_HHmm", Locale.CHINA).format(new Date(c.pf.wall())) + ".zip");
            byte[] b = zip(say);
            if (!d.isDirectory() && !d.mkdirs()) throw new Halt(500, "建不了文件夹");
            FileOutputStream o = new FileOutputStream(f);
            try { o.write(b); o.getFD().sync(); } finally { o.close(); }
            c.box.step("上报", "日志包存到了 " + f.getName());
            return Json.map("ok", true, "msg", "已存到“" + (c.pf.shared() == null ? "收到的文件" : "车机下载目录") + "”：" + f.getName());
        }
        final Tell t = c.pf.tell();
        if (t == null) throw new Halt(409, "这个安装包不能直接上报");
        synchronized (this) {
            if (busy) throw new Halt(409, "正在发");
            busy = true;
        }
        id = why = "";
        Thread x = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    id = t.send(zip(say, pack));
                    c.box.step("上报", "已发给作者，编号 " + id);
                } catch (Exception e) {
                    why = e instanceof IOException || e instanceof Halt ? e.getMessage() : "日志包没有打好";
                    c.box.warn("上报", why);
                } finally { busy = false; }
            }
        }, "tell");
        x.setDaemon(true);
        x.start();
        return Json.map("ok", true, "tell", state());
    }
}
