package com.cockpitlab.phone;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** 传输队列。一次传一个，断了自动从断点接着传。 */
final class Transfers {
    static final int WAIT = 0, RUN = 1, DONE = 2, BAD = 3, ASK = 4;
    private static final int TRIES = 5;

    static final class Item implements CarClient.Progress {
        final boolean up;
        final String name, root, path;
        final Uri from;
        volatile long size, done, speed;
        volatile int state = WAIT;
        volatile String note = "";
        volatile boolean cancel, replace;
        /** 下载完以后在手机上的位置 */
        volatile Uri saved;
        private long markAt, markDone;

        Item(boolean up, String name, String root, String path, Uri from, long size) {
            this.up = up;
            this.name = name;
            this.root = root;
            this.path = path;
            this.from = from;
            this.size = size;
        }

        @Override public void at(long d, long total) {
            long now = System.nanoTime();
            if (markAt == 0) { markAt = now; markDone = d; }
            else if (now - markAt > 700000000L) {
                speed = Math.max(0, (d - markDone) * 1000000000L / (now - markAt));
                markAt = now;
                markDone = d;
            }
            done = d;
            size = total;
        }

        @Override public boolean cancelled() { return cancel; }
        int percent() { return size <= 0 ? 0 : (int) Math.min(100, done * 100 / size); }
        boolean live() { return state == WAIT || state == RUN; }
    }

    private final App app;
    private final Link link;
    private final List<Item> items = new ArrayList<>();
    private final Object lock = new Object();

    Transfers(App app, Link link) {
        this.app = app;
        this.link = link;
        Thread t = new Thread(this::work, "transfer");
        t.setDaemon(true);
        t.start();
    }

    List<Item> items() { synchronized (lock) { return new ArrayList<>(items); } }

    /** 正在传的那个，没有就返回排在最前面的 */
    Item current() {
        Item w = null;
        for (Item i : items()) { if (i.state == RUN) return i; if (i.state == WAIT && w == null) w = i; }
        return w;
    }

    private Item add(Item i) {
        synchronized (lock) { items.add(i); lock.notifyAll(); }
        TransferService.start(app, i.from);
        link.fire();
        return i;
    }

    void upload(List<Uri> from, String root, String dir) {
        for (Uri u : from) {
            String n = nameOf(u);
            add(new Item(true, n, root, dir.isEmpty() ? n : dir + "/" + n, u, -1));
        }
    }

    Item download(String root, String path, long size) {
        return add(new Item(false, path.substring(path.lastIndexOf('/') + 1), root, path, null, size));
    }

    void again(Item i, boolean replace) {
        i.replace = replace;
        i.cancel = false;
        i.note = "";
        i.markAt = 0;
        i.state = WAIT;
        synchronized (lock) { lock.notifyAll(); }
        TransferService.start(app, i.from);
        link.fire();
    }

    void cancel(Item i) {
        i.cancel = true;
        if (i.state == WAIT) { i.state = BAD; i.note = "已取消"; }
        link.fire();
    }

    void remove(Item i) { synchronized (lock) { items.remove(i); } link.fire(); }

    // ------------------------------------------------------------ 后台

    private void work() {
        while (true) {
            Item it = null;
            synchronized (lock) {
                while (it == null) {
                    for (Item i : items) if (i.state == WAIT) { it = i; break; }
                    if (it == null) try { lock.wait(); } catch (InterruptedException e) { return; }
                }
                it.state = RUN;
            }
            tell();
            for (int n = 1; it.state == RUN; n++) {
                try {
                    CarClient c = link.client;
                    if (c == null) throw new IOException("还没有连上车机");
                    if (it.up) up(it, c); else down(it, c);
                    it.note = "";
                    it.state = DONE;
                    trim();
                } catch (CarClient.ApiError e) {
                    if (Json.bool(e.body, "exists", false)) { it.note = "车上已有同名文件"; it.state = ASK; }
                    // 断点对不上时，下一轮会重新问车机现在收到了多少
                    else if (e.body.containsKey("have") && n < TRIES) pause(300);
                    else { it.note = e.getMessage(); it.state = BAD; }
                } catch (IOException | RuntimeException e) {
                    if (it.cancel) { it.note = "已取消"; it.state = BAD; }
                    else if (n >= TRIES || e instanceof SecurityException) {
                        it.note = e instanceof SecurityException ? "这个文件不让读了，重新选一次" : Link.say(e);
                        it.state = BAD;
                    } else { it.note = Link.say(e) + "，正在重试"; tell(); pause(1500L * n); it.markAt = 0; }
                }
            }
            tell();
        }
    }

    /** 传完的只留最近两条，不然会把文件列表挤到屏幕外 */
    private void trim() {
        synchronized (lock) {
            int n = 0;
            for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).state == DONE && ++n > 2) items.remove(i);
        }
    }

    private static void pause(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    private void tell() { link.ui.post(link::fire); }

    private String nameOf(Uri u) {
        String n = null;
        try (Cursor c = app.getContentResolver().query(u, null, null, null, null)) {
            // 安卓 9 的媒体库对普通文件不给文件名，只给完整路径
            if (c != null && c.moveToFirst()) for (String k : new String[]{OpenableColumns.DISPLAY_NAME, "_data"}) {
                int i = c.getColumnIndex(k);
                if (n == null && i >= 0) n = c.getString(i);
            }
        } catch (RuntimeException e) { n = null; }
        if (n == null) n = u.getLastPathSegment();
        if (n == null) n = "文件";
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        return n.isEmpty() || n.startsWith(".") ? "文件" + n : n;
    }

    private void up(final Item it, CarClient c) throws IOException {
        final ContentResolver r = app.getContentResolver();
        long n = -1;
        try (AssetFileDescriptor d = r.openAssetFileDescriptor(it.from, "r")) { if (d != null) n = d.getLength(); }
        catch (java.io.FileNotFoundException | IllegalArgumentException e) { n = -1; }
        File copy = null;
        // 有的应用给的是数据流，说不清多大。先存一份再传
        if (n < 0) {
            copy = File.createTempFile("up", null, app.getCacheDir());
            try (InputStream in = open(r, it.from); OutputStream o = new FileOutputStream(copy)) { pipe(in, o); }
            n = copy.length();
        }
        final long size = n;
        final File f = copy;
        it.size = n;
        try {
            c.upload(it.root, it.path, new CarClient.Source() {
                @Override public String name() { return it.name; }
                @Override public long size() { return size; }
                @Override public InputStream open() throws IOException { return f != null ? new FileInputStream(f) : Transfers.open(r, it.from); }
            }, it.replace, it);
        } finally { if (copy != null) copy.delete(); }
    }

    static InputStream open(ContentResolver r, Uri u) throws IOException {
        InputStream in = r.openInputStream(u);
        if (in == null) throw new IOException("这个文件打不开");
        return in;
    }

    static void pipe(InputStream in, OutputStream o) throws IOException {
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
    }

    private void down(Item it, CarClient c) throws IOException {
        File d = new File(app.getCacheDir(), "down");
        d.mkdirs();
        // 半截文件按“哪个目录的哪个文件、多大”区分，同名的不会接到一起
        File f = new File(d, Integer.toHexString((it.root + "/" + it.path + "|" + it.size).hashCode()) + "_" + it.name);
        c.download("/api/file?root=" + CarClient.enc(it.root) + "&path=" + CarClient.enc(it.path), f, it.size, it);
        it.saved = publish(f, it.name);
        f.delete();
    }

    /** 存到手机相册 */
    void album(Bitmap b, String name) throws IOException {
        File f = File.createTempFile("pic", null, app.getCacheDir());
        try {
            try (OutputStream o = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
            put(f, name, true);
        } finally { f.delete(); }
    }

    /** 放进手机的“下载/座舱助手” */
    Uri publish(File f, String name) throws IOException { return put(f, name, false); }

    private Uri put(File f, String name, boolean album) throws IOException {
        String into = album ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_DOWNLOADS;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver r = app.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, ShareProvider.mime(name));
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, into + "/座舱助手");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri u = r.insert(album ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI : MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new IOException("手机存储不让写");
            try (InputStream in = new FileInputStream(f); OutputStream o = r.openOutputStream(u)) { pipe(in, o); }
            catch (IOException | RuntimeException e) { r.delete(u, null, null); throw e; }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            r.update(u, v, null, null);
            return u;
        }
        File d = new File(Environment.getExternalStoragePublicDirectory(into), "座舱助手");
        // 没给存储权限时，退到应用自己的目录，照样能分享出去
        if (!d.isDirectory() && !d.mkdirs() || !d.canWrite()) d = app.getExternalFilesDir("down");
        int dot = name.lastIndexOf('.');
        File to = new File(d, name);
        for (int i = 1; to.exists(); i++) to = new File(d, dot > 0 ? name.substring(0, dot) + "(" + i + ")" + name.substring(dot) : name + "(" + i + ")");
        try (InputStream in = new FileInputStream(f); OutputStream o = new FileOutputStream(to)) { pipe(in, o); }
        // 登记一下，别的应用的“最近文件”里才看得到
        MediaScannerConnection.scanFile(app, new String[]{to.getPath()}, null, null);
        return ShareProvider.uri(to);
    }
}
