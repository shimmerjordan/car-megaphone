package com.cockpitlab.core.net;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.HttpServer.Halt;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 诊断包，和“采集”里把录好的包发给作者 */
public final class Reports {
    /** 作者先看这一份 */
    public static final String SAY = "哪里不对.txt", CAR = "车机/检查结果.txt", PACK = "采集/";
    /** 收件那头一份最多 8 MB，日志自己还要占一点 */
    static final long MOST = 7 << 20;

    private final Cockpit c;
    private volatile boolean busy;
    private volatile String id = "", why = "";

    public Reports(Cockpit c) { this.c = c; }

    private static void entry(ZipOutputStream z, String name, String s) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(s.getBytes("UTF-8"));
        z.closeEntry();
    }

    /** 诊断包：报告加全部黑匣子日志，去掉文件名和地址 */
    public byte[] zip() throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        zip(b, null, null);
        return b.toByteArray();
    }

    public void zip(File to) throws Exception { zip(new BufferedOutputStream(new FileOutputStream(to), 65536), null, null); }

    /** say 是写在最前面的一句话，pack 是一起发的采集包，没有就是 null。写完把 out 关上 */
    private void zip(OutputStream out, String say, File pack) throws Exception {
        ZipOutputStream z = new ZipOutputStream(out);
        try {
            Map<String, Object> m = c.onUi(new Callable<Map<String, Object>>() { @Override public Map<String, Object> call() { return c.report(); } });
            if (say != null) entry(z, SAY, say);
            entry(z, CAR, brief(m));
            entry(z, "report.json", BlackBox.clean(Json.pretty(m)));
            c.box.flush();
            for (File f : c.box.files()) entry(z, "logs/" + f.getName(), BlackBox.clean(read(f)));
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
        } finally { z.close(); }
    }

    private static String read(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toString("UTF-8");
        } finally { in.close(); }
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

    /** 不用翻 JSON 就能看的几行 */
    private static String brief(Map<String, Object> m) {
        Map<String, Object> e = Json.obj(m.get("environment"));
        StringBuilder s = new StringBuilder("鸣野 " + Json.str(m, "version", "") + "，安卓 " + e.get("android") + "，" + e.get("maker") + " " + e.get("model") + "\n");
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

    // ------------------------------------------------------------ 把采集包发给作者

    /** on 是这个安装包能不能直接发给作者 */
    public Map<String, Object> state() { return Json.map("on", c.pf.tells(), "busy", busy, "id", id, "why", why); }

    /** name 是采集包的文件名。马上返回，发得怎么样看 {@link #state} */
    public void send(String name) throws Halt {
        final File pack = pack(name);
        if (!c.pf.tells()) throw new Halt(409, "这个安装包不能直接上报");
        synchronized (this) {
            if (busy) throw new Halt(409, "正在发");
            busy = true;
        }
        id = why = "";
        Thread x = new Thread(new Runnable() {
            @Override public void run() {
                // 名字固定，半路断了电也只留下一份，下次盖掉
                File f = new File(c.pf.dir(), "tell.zip");
                try {
                    try { zip(new BufferedOutputStream(new FileOutputStream(f), 65536), "【座舱】采集\n", pack); }
                    catch (Exception e) {
                        c.box.warn("上报", "日志包没有打好：" + e);
                        throw new IOException("日志包没有打好，看看车机的存储满了没有");
                    }
                    id = c.pf.tell(f);
                    c.box.step("上报", "已发给作者，编号 " + id);
                } catch (IOException e) {
                    why = e.getMessage();
                    c.box.warn("上报", "没有发出去：" + why);
                } finally { f.delete(); busy = false; }
            }
        }, "tell");
        x.setDaemon(true);
        x.start();
    }

    private File pack(String name) throws Halt {
        for (File f : c.cap.packs()) if (f.getName().equals(name)) {
            if (f.length() > MOST) throw new Halt(409, "这个包有 " + DebugApi.size(f.length()) + "，太大了发不出去。存到下载目录，用 U 盘拷走");
            return f;
        }
        throw new Halt(409, "没有这个包");
    }
}
