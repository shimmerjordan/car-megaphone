package com.cockpitlab.car;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.Garage;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.panel.PanelBox;
import com.cockpitlab.core.theme.MediaBox;
import com.cockpitlab.droid.Pics;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/** 鸣野那边的座舱界面要办的事，都从这里进来。一句 JSON 进，一句 JSON 出，在 Binder 线程上。 */
final class Front {
    private static final int W = 1920, H = 720, MEDIA_W = 1920, MEDIA_H = 1080;

    private final App app;
    private final Cockpit c;
    private final PageApi api;
    private final Garage garage;
    private final PanelBox panel;
    /** 正在导入的那个文件到百分之几，没在导入是 -1 */
    private volatile int done = -1;

    Front(App app, Cockpit c) {
        this.app = app;
        this.c = c;
        api = new PageApi(c);
        garage = new Garage(c, this::small);
        panel = new PanelBox(c.pf.dir());
        api.extra((act, m) -> { Object o = own(act, m); return o != null ? o : garage.act(act, m); });
    }

    String call(String json) { return api.call(json); }

    // ------------------------------------------------------------ 只有车机上才有的动作

    private Object own(String act, Map<String, Object> m) throws Exception {
        switch (act) {
            // 正在退出时还会有人来问，那时已经收掉了
            case "facts": { Slim s = app.slim(); return Json.map("importing", done, "slim", s == null ? null : s.state()); }
            case "takePhoto": take(garage.pick(m, false), Json.bool(m, "wrap", false)); return Json.map("ok", true);
            case "takeMedia":
                done = 0;
                try { media(garage.pick(m, true)); } finally { done = -1; }
                return Json.map("ok", true, "media", c.media.list());
            case "tools": c.pf.tools(true); return Json.map("ok", true);
            // 系统权限可能刚在鸣野那边给过
            case "perms": return c.onUi(() -> { app.sources().permissions(); return Json.map("ok", true); });
            // 鸣野打包日志时要的：报告和日志，个人信息已经去掉
            case "report": {
                File f = new File(app.getCacheDir(), "cockpit-report.zip");
                c.reports.zip(f);
                return Json.map("path", f.getPath());
            }
            // 现在能不能换新版：在开车、在采集就先不换
            case "hold": return c.onUi(() -> Json.map("why", c.holdUpdate()));
            // 中控面板：存取排法，切歌，照片有哪些
            case "panel": return panel.act(m);
            case "music": {
                String no = c.onUi(() -> app.sources().player().press(Json.str(m, "do", "")));
                return no.isEmpty() ? Json.map("ok", true) : Json.map("error", no);
            }
            case "photos": return c.onUi(() -> Json.map("list", c.media.list(), "ver", Json.str(c.web(), "mediaVer", "")));
            default: return null;
        }
    }

    /** 挑图片时看的小图 */
    private byte[] small(File f, int w, int h) throws IOException {
        Bitmap b = Pics.open(app.getContentResolver(), Uri.fromFile(f), w, h);
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream(w * h / 8);
            b.compress(Bitmap.CompressFormat.JPEG, 78, o);
            return o.toByteArray();
        } finally { b.recycle(); }
    }

    /** 换自选背景或者车衣。背景缩到仪表那么大、铺满裁掉多余的；车衣整张留着，透明的地方也留着 */
    private void take(File from, boolean wrap) throws Exception {
        Bitmap z = Pics.open(app.getContentResolver(), Uri.fromFile(from), wrap ? 2048 : W * 3 / 2, wrap ? 2048 : W * 3 / 2);
        if (!wrap) {
            Bitmap b = z;
            z = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            float k = Math.max(W / (float) b.getWidth(), H / (float) b.getHeight()), w = b.getWidth() * k, h = b.getHeight() * k;
            new Canvas(z).drawBitmap(b, null, new RectF((W - w) / 2, (H - h) / 2, (W + w) / 2, (H + h) / 2), new Paint(Paint.FILTER_BITMAP_FLAG));
        }
        String name = wrap ? "wrap" : "photo";
        File f = new File(Garage.dir(c), name), part = new File(f.getPath() + ".part");
        if (!f.getParentFile().isDirectory() && !f.getParentFile().mkdirs()) throw new IOException("建不了文件夹");
        try (FileOutputStream s = new FileOutputStream(part)) { z.compress(wrap ? Bitmap.CompressFormat.WEBP : Bitmap.CompressFormat.JPEG, 90, s); s.getFD().sync(); }
        if (f.exists() && !f.delete() || !part.renameTo(f)) throw new IOException("图片存不进去");
        c.web(Json.map(name, Long.toString(System.currentTimeMillis())));
    }

    /** 收进来：图片缩到 1920×1080 以内（要铺满整块仪表，再小就糊了），动图和视频原样存 */
    private void media(File from) throws Exception {
        String hint = from.getName(), ext = MediaBox.extOf(hint, null);
        long length = from.length();
        String no = c.media.full("a." + ext, Math.max(0, length));
        if (no != null) throw new HttpServer.Halt(400, no);
        boolean staticImg = ext.equals("jpg") || ext.equals("jpeg") || ext.equals("png") || ext.equals("webp");
        String saveExt = staticImg ? (ext.equals("png") || ext.equals("webp") ? "png" : "jpg") : ext;
        String name = c.media.uniqueName(hint, saveExt);
        File dst = new File(c.media.dir(), name), part = new File(dst.getPath() + ".part");
        if (!dst.getParentFile().isDirectory() && !dst.getParentFile().mkdirs()) throw new IOException("建不了文件夹");
        if (staticImg) {
            Bitmap out = Pics.open(app.getContentResolver(), Uri.fromFile(from), MEDIA_W, MEDIA_H);
            try (FileOutputStream s = new FileOutputStream(part)) {
                boolean png = saveExt.equals("png") && out.hasAlpha();
                if (!png && saveExt.equals("png")) {
                    name = c.media.uniqueName(hint, "jpg");
                    dst = new File(c.media.dir(), name);
                }
                out.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 86, s);
                s.getFD().sync();
            } finally { out.recycle(); }
        } else {
            long total = 0;
            try (InputStream in = new FileInputStream(from); FileOutputStream s = new FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > MediaBox.MAX_BYTES) { part.delete(); throw new HttpServer.Halt(413, c.media.full("a.mp4", total)); }
                    s.write(buf, 0, n);
                    done = length > 0 ? (int) Math.min(99, total * 100 / length) : -1;
                }
                s.getFD().sync();
            }
            if (total <= 0) { part.delete(); throw new HttpServer.Halt(400, "这个文件是空的"); }
        }
        if (dst.exists() && !dst.delete() || !part.renameTo(dst)) throw new IOException("存不进去");
        c.onUi(() -> { c.touchMedia(); app.slim().soon(); return null; });
        c.box.step("图片和视频", "收进来" + BlackBox.name(name));
    }

}
