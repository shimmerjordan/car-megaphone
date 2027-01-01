package com.cockpitlab.car;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.Garage;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.theme.MediaBox;
import com.cockpitlab.droid.Pics;
import com.cockpitlab.droid.Self;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 中控页：网页画界面，要办的事交给核心。 */
final class CenterPage extends FrameLayout {
    static final int PHOTO = 5, MEDIA = 6, WRAP = 7;
    private static final int W = 1920, H = 720, MEDIA_W = 1920, MEDIA_H = 1080;

    private final MainActivity a;
    private final Cockpit c;
    private final PageApi api;
    private final ExecutorService hands = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "center-ask"); t.setDaemon(true); return t; });
    private WebView web;
    private long told, madeAt;
    private int remade;

    CenterPage(MainActivity a, Cockpit c) {
        super(a);
        this.a = a;
        this.c = c;
        api = new PageApi(c);
        final Garage g = new Garage(c);
        api.extra((act, m) -> { Object o = own(act, m); return o != null ? o : g.act(act, m); });
        make();
    }

    private void make() {
        madeAt = SystemClock.uptimeMillis();
        web = Pages.make(a, new Bridge(), new Pages.Host() {
            @Override public void log(String t) { c.box.warn("画面", "中控：" + t); }
            @Override public void gone(boolean crashed) {
                c.box.warn("画面", "中控页的网页内核" + (crashed ? "崩了" : "被系统收走了"));
                if (web == null) return;
                removeAllViews();
                web.destroy();
                web = null;
                // 刚开就反复崩的，换成旧界面，不再试
                if (SystemClock.uptimeMillis() - madeAt < 20000 && ++remade > 2) a.tools(true); else post(CenterPage.this::make);
            }
        });
        addView(web, new LayoutParams(-1, -1));
        web.loadUrl(Pages.AT + "web/center.html" + (App.of(a).platform().draw().equals("soft") ? "?soft=23" : ""));
    }

    void show(boolean on) { if (web != null) { if (on) web.onResume(); else web.onPause(); } }

    void end() {
        hands.shutdownNow();
        if (getParent() != null) ((ViewGroup) getParent()).removeView(this);
        if (web != null) { removeAllViews(); web.destroy(); web = null; }
    }

    private final class Bridge {
        @JavascriptInterface public String pull(double after) {
            long at = c.live.pulse();
            String s = c.live.diff((long) after, SystemClock.elapsedRealtime(), told);
            if (!s.isEmpty()) told = at;
            return s;
        }
        @JavascriptInterface public void ready() { post(() -> Self.shown(a)); }
        @JavascriptInterface public void probe() {
            post(() -> { if (web != null) Probe.run(a.getWindow(), web, (two, three, seen) -> { if (web != null) web.evaluateJavascript("probed(" + two + "," + three + ",'" + seen + "')", null); }); });
        }
        @JavascriptInterface public void stat(String s) { }
        @JavascriptInterface public void log(String s) { c.box.warn("画面", "中控：" + s); }
        @JavascriptInterface public void ask(final int n, final String json) {
            hands.execute(() -> {
                // 这两个字符在 JSON 里合法，在老内核的脚本里是换行
                final String r = api.call(json).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
                post(() -> { if (web != null) web.evaluateJavascript("got(" + n + "," + r + ")", null); });
            });
        }
    }

    // ------------------------------------------------------------ 只有车机上才有的动作，在 hands 线程上

    private Object own(String act, final Map<String, Object> m) throws Exception {
        final AndroidPlatform p = App.of(a).platform();
        if (p == null) return null;
        switch (act) {
            case "facts": return Json.map("pick", true);
            case "mapAsk": return c.onUi(() -> {
                if (p.mapNone()) throw new HttpServer.Halt(409, Cockpit.NO_MAP);
                try { p.cast.ask(a); }
                catch (ActivityNotFoundException | SecurityException e) {
                    p.cast.failed(Cockpit.NO_MAP, e);
                    throw new HttpServer.Halt(409, Cockpit.NO_MAP);
                }
                return Json.map("ok", true);
            });
            case "pickPhoto": return c.onUi(() -> {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
                try { if (i.resolveActivity(a.getPackageManager()) != null) { a.startActivityForResult(i, Json.bool(m, "wrap", false) ? WRAP : PHOTO); return Json.map("ok", true); } }
                catch (ActivityNotFoundException | SecurityException e) { /* 和没有一样 */ }
                return Json.map("files", photos());
            });
            case "takePhoto": {
                String f = Json.str(m, "path", "");
                for (Object o : photos()) if (f.equals(Json.str(Json.obj(o), "path", ""))) { take(Uri.fromFile(new File(f)), Json.bool(m, "wrap", false)); return Json.map("ok", true); }
                throw new HttpServer.Halt(404, "没有这张图片");
            }
            case "pickMedia": return c.onUi(() -> {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"})
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        .addCategory(Intent.CATEGORY_OPENABLE);
                try { if (i.resolveActivity(a.getPackageManager()) != null) { a.startActivityForResult(i, MEDIA); return Json.map("ok", true); } }
                catch (ActivityNotFoundException | SecurityException e) { /* 没有系统选择器就退回扫描本地目录 */ }
                return Json.map("files", mediaCandidates());
            });
            case "takeMedia": {
                String f = Json.str(m, "path", "");
                for (Object o : mediaCandidates()) if (f.equals(Json.str(Json.obj(o), "path", ""))) {
                    File src = new File(f);
                    try { importMedia(Uri.fromFile(src), src.getName(), ""); }
                    catch (Exception e) { mediaProgress("导入失败", null); throw e; }
                    mediaProgress("已保存 · 100%", 100);
                    return Json.map("ok", true, "media", c.media.list());
                }
                throw new HttpServer.Halt(404, "没有这个媒体文件");
            }
            default: return null;
        }
    }

    /** 车机没有选图的界面时，从 Download 和收件箱里挑 */
    private List<Object> photos() {
        List<Object> l = new ArrayList<Object>();
        for (File d : new File[]{c.pf.shared(), c.pf.inbox()}) {
            File[] f = d == null ? null : d.listFiles();
            if (f != null) for (File x : f) if (x.isFile() && x.getName().toLowerCase(java.util.Locale.ROOT).matches(".*\\.(jpe?g|png|webp)")) l.add(Json.map("name", x.getName(), "path", x.getPath()));
        }
        return l;
    }

    void picked(int result, Intent data, boolean wrap) {
        final Uri u = result == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (u == null) return;
        hands.execute(() -> {
            try { take(u, wrap); }
            catch (Exception e) { c.box.crash(wrap ? "车衣" : "自选背景", e); post(() -> { if (web != null) web.evaluateJavascript("say('这张图片打不开')", null); }); }
        });
    }

    /** 换自选背景或者车衣。背景缩到仪表那么大、铺满裁掉多余的；车衣整张留着，透明的地方也留着 */
    private void take(Uri u, boolean wrap) throws Exception {
        Bitmap z = Pics.open(a.getContentResolver(), u, wrap ? 2048 : W * 3 / 2, wrap ? 2048 : W * 3 / 2);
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

    /** 车机没有选图/选视频界面时，从 Download 和收件箱里列出候选静态图片和短视频 */
    private List<Object> mediaCandidates() {
        List<Object> l = new ArrayList<Object>();
        for (File d : new File[]{c.pf.shared(), c.pf.inbox()}) {
            File[] f = d == null ? null : d.listFiles();
            if (f != null) for (File x : f) if (x.isFile() && x.length() > 0 && x.length() <= MediaBox.MAX_BYTES && MediaBox.okName(x.getName()))
                l.add(Json.map("name", x.getName(), "path", x.getPath(), "size", x.length()));
        }
        return l;
    }

    void pickedMedia(int result, Intent data) {
        if (result != Activity.RESULT_OK || data == null) return;
        final List<Uri> list = new ArrayList<Uri>();
        ClipData clip = data.getClipData();
        if (clip != null) { for (int i = 0; i < clip.getItemCount(); i++) if (clip.getItemAt(i).getUri() != null) list.add(clip.getItemAt(i).getUri()); }
        else if (data.getData() != null) list.add(data.getData());
        if (list.isEmpty()) return;
        hands.execute(() -> {
            int ok = 0;
            String err = null;
            int idx = 0;
            for (Uri u : list) {
                try { importMedia(u, displayName(u), (++idx) + " / " + list.size() + " · "); ok++; }
                catch (Exception e) { err = e.getMessage() == null ? "媒体文件导入失败" : e.getMessage(); c.box.warn("轮播媒体", err); }
            }
            final String msg = ok > 0 ? "已添加 " + ok + " 个轮播媒体" + (err != null ? "（部分失败：" + err + "）" : "") : (err == null ? "未导入媒体" : err);
            mediaProgress(msg + (ok == list.size() ? " · 100%" : ""), 100 * ok / list.size());
            post(() -> { if (web != null) web.evaluateJavascript("say(" + Json.write(msg) + ");poll()", null); });
        });
    }

    private String displayName(Uri u) {
        if ("file".equals(u.getScheme())) return new File(u.getPath()).getName();
        try (Cursor cur = a.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) { String n = cur.getString(0); if (n != null && !n.isEmpty()) return n; }
        } catch (RuntimeException ignore) { }
        String seg = u.getLastPathSegment();
        return seg == null ? "media" : seg;
    }

    private void mediaProgress(String msg, Integer pct) {
        post(() -> { if (web != null) web.evaluateJavascript("mediaProgress(" + Json.write(msg) + "," + pct + ")", null); });
    }

    private long lengthOf(Uri u) {
        if ("file".equals(u.getScheme())) return new File(u.getPath()).length();
        try (Cursor cur = a.getContentResolver().query(u, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) return cur.getLong(0);
        } catch (RuntimeException ignore) { }
        return -1;
    }

    /** 收进来：图片缩到 1920×1080 以内（要铺满整块仪表，再小就糊了），动图和视频原样存 */
    private void importMedia(Uri u, String hint, String prefix) throws Exception {
        mediaProgress(prefix + "正在准备导入", -1);
        String ext = MediaBox.extOf(hint, "file".equals(u.getScheme()) ? null : a.getContentResolver().getType(u));
        long length = lengthOf(u);
        String no = c.media.full("a." + ext, Math.max(0, length));
        if (no != null) throw new HttpServer.Halt(400, no);
        boolean staticImg = ext.equals("jpg") || ext.equals("jpeg") || ext.equals("png") || ext.equals("webp");
        String saveExt = staticImg ? (ext.equals("png") || ext.equals("webp") ? "png" : "jpg") : ext;
        String name = c.media.uniqueName(hint, saveExt);
        File dst = new File(c.media.dir(), name), part = new File(dst.getPath() + ".part");
        if (!dst.getParentFile().isDirectory() && !dst.getParentFile().mkdirs()) throw new IOException("建不了媒体目录");
        if (staticImg) {
            Bitmap out = Pics.open(a.getContentResolver(), u, MEDIA_W, MEDIA_H);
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
            long total = 0, next = 0;
            try (InputStream in = open(u); FileOutputStream s = new FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > MediaBox.MAX_BYTES) { part.delete(); throw new HttpServer.Halt(413, c.media.full("a.mp4", total)); }
                    s.write(buf, 0, n);
                    if (total >= next) {
                        int pct = length > 0 ? (int) Math.min(99, total * 100 / length) : -1;
                        mediaProgress(prefix + (pct >= 0 ? pct + "%" : (total >> 20) + " MB"), pct);
                        next = total + Math.max(1 << 20, length / 50);
                    }
                }
                mediaProgress(prefix + "正在保存", 99);
                s.getFD().sync();
            }
            if (total <= 0) { part.delete(); throw new HttpServer.Halt(400, "文件为空"); }
        }
        if (dst.exists() && !dst.delete() || !part.renameTo(dst)) throw new IOException("媒体文件保存失败");
        c.onUi(() -> { c.touchMedia(); return null; });
        c.box.step("轮播媒体", "车机导入" + BlackBox.name(name));
    }

    private InputStream open(Uri u) throws IOException { return "file".equals(u.getScheme()) ? new FileInputStream(u.getPath()) : a.getContentResolver().openInputStream(u); }
}
