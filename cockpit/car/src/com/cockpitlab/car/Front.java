package com.cockpitlab.car;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.Garage;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.theme.MediaBox;
import com.cockpitlab.droid.Pics;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 鸣野那边的座舱界面要办的事，都从这里进来。一句 JSON 进，一句 JSON 出，在 Binder 线程上。 */
final class Front {
    private static final int W = 1920, H = 720, MEDIA_W = 1920, MEDIA_H = 1080;

    private final App app;
    private final Cockpit c;
    private final PageApi api;
    /** 正在导入的那个文件到百分之几，没在导入是 -1 */
    private volatile int done = -1;

    Front(App app, Cockpit c) {
        this.app = app;
        this.c = c;
        api = new PageApi(c);
        final Garage g = new Garage(c);
        api.extra((act, m) -> { Object o = own(act, m); return o != null ? o : g.act(act, m); });
    }

    String call(String json) { return api.call(json); }

    // ------------------------------------------------------------ 只有车机上才有的动作

    private Object own(String act, Map<String, Object> m) throws Exception {
        switch (act) {
            case "facts": return Json.map("importing", done);
            // 能挑来当背景、车衣、轮播的图片和视频
            case "pickable": return Json.map("files", pickable(Json.bool(m, "video", false)));
            case "takePhoto": take(pick(m, false), Json.bool(m, "wrap", false)); return Json.map("ok", true);
            case "takeMedia":
                done = 0;
                try { media(pick(m, true)); } finally { done = -1; }
                return Json.map("ok", true, "media", c.media.list());
            case "tools": c.pf.tools(true); return Json.map("ok", true);
            // 系统权限可能刚在鸣野那边给过
            case "perms": return c.onUi(() -> { app.sources().permissions(); return Json.map("ok", true); });
            // 鸣野打包日志时要的：报告和日志，个人信息已经去掉
            case "report": {
                File f = new File(app.getCacheDir(), "cockpit-report.zip");
                try (FileOutputStream s = new FileOutputStream(f)) { s.write(c.reports.zip(null)); }
                return Json.map("path", f.getPath());
            }
            // 现在能不能换新版：在开车、在采集就先不换
            case "hold": return c.onUi(() -> Json.map("why", c.holdUpdate()));
            default: return null;
        }
    }

    private File pick(Map<String, Object> m, boolean video) throws HttpServer.Halt {
        String f = Json.str(m, "path", "");
        for (Object o : pickable(video)) if (f.equals(Json.str(Json.obj(o), "path", ""))) return new File(f);
        throw new HttpServer.Halt(404, "没有这个文件");
    }

    /** Download、收件箱，和插着的 U 盘最外面一层 */
    private List<Object> pickable(boolean video) {
        List<File> at = new ArrayList<File>();
        at.add(c.pf.shared());
        at.add(c.pf.inbox());
        for (Platform.Disk d : c.pf.disks()) if (!d.id.equals("disk")) at.add(d.dir);
        List<Object> l = new ArrayList<Object>();
        for (File d : at) {
            File[] f = d == null ? null : d.listFiles();
            if (f == null) continue;
            for (File x : f) {
                String n = x.getName().toLowerCase(Locale.ROOT);
                boolean pic = n.matches(".*\\.(jpe?g|png|webp)");
                if (x.isFile() && x.length() > 0 && !n.startsWith(".") && (pic || video && MediaBox.okName(x.getName())))
                    l.add(Json.map("name", x.getName(), "path", x.getPath(), "size", x.length(), "pic", pic, "big", x.length() > MediaBox.MAX_BYTES));
            }
        }
        return l;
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
        if (!dst.getParentFile().isDirectory() && !dst.getParentFile().mkdirs()) throw new IOException("建不了媒体目录");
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
            if (total <= 0) { part.delete(); throw new HttpServer.Halt(400, "文件为空"); }
        }
        if (dst.exists() && !dst.delete() || !part.renameTo(dst)) throw new IOException("媒体文件保存失败");
        c.onUi(() -> { c.touchMedia(); return null; });
        c.box.step("轮播媒体", "车机导入" + BlackBox.name(name));
    }

}
