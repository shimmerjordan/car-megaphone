package com.car.talk.phone;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Give;
import com.car.talk.link.Log;
import com.car.talk.link.Pack;
import com.car.talk.link.Tell;
import com.car.talk.link.Update;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 和车机互传文件：一个一个传，走单独的连接，不影响喊话。另一头是车机端的 PhoneFiles.java */
final class Files {
    private static final String TAG = "Files";
    private static final int PIECE = 64 * 1024;

    interface Ear { void changed(); }

    /** 排着队的一个文件 */
    static final class Job {
        int id;
        boolean up;
        String kind = "", name = "", soundId = "", state = "wait", why = "";
        /** 车机收下以后说的 */
        String say = "";
        Uri uri;
        long size = -1, done;
        volatile boolean quit;
        /** 新版传过去了，但车机自己换不了，要人在车机上点安装 */
        boolean tap;
        /** 跟文件一起带过去的话：背景怎么取景，上报问题时写的哪里不对 */
        JSONObject more;
        /** 日志：包打好了没有，哪里不对写进去了没有；上报的编号；没发出去是为什么 */
        boolean packed, noted;
        String no = "", fail = "";
        /** 正在上报时用来掐断上传；取消的时候拿它停 */
        volatile Tell.Cancel telling;
        /** 音色包、声音包在手机上的那一份，传到车机就删 */
        File pack;
    }

    private final Context app;
    private final CarLink link;
    private final Ear ear;
    private final List<Job> jobs = new ArrayList<Job>();
    private final List<Job> picked = new ArrayList<Job>();
    private Thread worker;
    /** 正在传的那条连接 */
    private volatile Wire wire;
    private int no;

    /** 没连着车机时，音色包、声音包先放这里，连上了自动传。软件关掉再打开也还在 */
    private final File packs;

    Files(Context c, CarLink link, Ear ear) {
        app = c;
        this.link = link;
        this.ear = ear;
        packs = new File(c.getFilesDir(), "packs");
        File[] all = packs.listFiles();
        for (File f : all == null ? new File[0] : all) if (f.getName().endsWith(".zip")) hold(f, null).state = "hold"; else f.delete();
    }

    // ---------------------------------------------------------------- 挑文件

    /** 用户挑好了，等他说放到哪 */
    synchronized JSONArray pick(List<Uri> uris) {
        picked.clear();
        JSONArray r = new JSONArray();
        ContentResolver cr = app.getContentResolver();
        for (Uri u : uris) {
            Job j = new Job();
            j.id = ++no;
            j.up = true;
            j.uri = u;
            String type = cr.getType(u);
            try (Cursor c = cr.query(u, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int a = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), b = c.getColumnIndex(OpenableColumns.SIZE);
                    if (a >= 0 && !c.isNull(a)) j.name = c.getString(a);
                    if (b >= 0 && !c.isNull(b)) j.size = c.getLong(b);
                }
            } catch (Exception e) { Log.w(TAG, "看不到文件信息: " + e); }
            if (j.name.length() == 0) j.name = u.getLastPathSegment() == null ? "文件" : u.getLastPathSegment().replaceAll(".*/", "");
            if (j.name.lastIndexOf('.') < 0 && type != null) {
                String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
                if (ext != null) j.name += "." + ext;
            }
            picked.add(j);
            try { r.put(new JSONObject().put("id", j.id).put("name", j.name).put("size", j.size).put("type", type == null ? "" : type)); } catch (JSONException ignore) { }
        }
        return r;
    }

    /** 挑好的都放到 kind 那里去。disk 是整个车机存储里的一个文件夹：root 哪个盘，path 哪个文件夹，空的是最外面一层 */
    synchronized void send(String kind, String root, String path) {
        for (Job j : picked) {
            j.kind = kind;
            if ("disk".equals(kind)) j.more = spot(root, (path.length() == 0 ? "" : path + "/") + j.name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_"));
            jobs.add(j);
        }
        picked.clear();
        run();
    }

    /** 车机存储、U 盘里的一个文件。路径由车机核对 */
    private static JSONObject spot(String root, String path) {
        try { return new JSONObject().put("root", root).put("path", path); } catch (JSONException e) { return new JSONObject(); }
    }

    /** 刚挑好的第一个，留在手机上自己用。没有返回空 */
    synchronized Job first() { return picked.isEmpty() ? null : picked.get(0); }

    /** 收拾好、取好景的背景传给车机 */
    synchronized void back(File f, String name, JSONObject geo) {
        Job j = new Job();
        j.id = ++no;
        j.up = true;
        j.kind = "bg";
        j.name = name.replaceFirst("\\.[^.]*$", "") + f.getName().substring(f.getName().lastIndexOf('.'));
        j.uri = Uri.fromFile(f);
        j.size = f.length();
        j.more = geo;
        jobs.add(j);
        run();
    }

    // ---------------------------------------------------------------- 音色包、声音包

    private synchronized Job hold(File f, JSONObject more) {
        Job j = new Job();
        j.id = ++no;
        j.up = true;
        j.kind = "pack";
        j.pack = f;
        j.uri = Uri.fromFile(f);
        j.size = f.length();
        j.name = Pack.look(f).text();
        j.more = more;
        jobs.add(j);
        return j;
    }

    /** 替车机下好了一个，传过去。@param use 传到以后换成哪个音色，空 = 不换 */
    synchronized void hand(File zip, String use) throws IOException {
        packs.mkdirs();
        File f = new File(packs, System.currentTimeMillis() + ".zip");
        if (!zip.renameTo(f)) throw new IOException("保存失败，请检查存储空间");
        try { hold(f, use.length() == 0 ? null : new JSONObject().put("use", use)); } catch (JSONException e) { throw new IOException(e); }
        run();
    }

    /** 刚连上车机：等着的都传过去 */
    synchronized void met() {
        boolean any = false;
        for (Job j : jobs) if (j.pack != null && j.state.matches("hold|bad")) { j.state = "wait"; j.why = ""; any = true; }
        if (any) run();
    }

    /** 挑来的先存一份、看看是不是。@return 现在能传；不能就等连上车机 */
    private boolean stow(Job j) throws IOException {
        if (j.pack == null) {
            packs.mkdirs();
            File part = new File(packs, j.id + ".part"), f = new File(packs, System.currentTimeMillis() + ".zip");
            try {
                try (InputStream in = open(j); OutputStream o = new FileOutputStream(part)) { Pack.copy(in, o, Pack.ALL); }
                String text = Pack.look(part).text();
                if (text.length() == 0) throw new Said("这不是音色包或声音包");
                if (!part.renameTo(f)) throw new Said("保存失败，请检查存储空间");
                j.pack = f;
                j.name = text;
                j.uri = Uri.fromFile(f);
                j.size = f.length();
            } finally { part.delete(); }
        }
        if (!link.on()) return false;
        if (Update.newer("1.10.5", link.version)) throw new Said("车机端 " + AppVersion.show(link.version) + " 不支持，请先更新车机端");
        return true;
    }

    /** root、path 只有 disk 用得着：整个车机存储、U 盘里的哪个文件 */
    synchronized void get(String kind, String name, String soundId, long size, String root, String path) {
        Job j = new Job();
        if ("disk".equals(kind)) j.more = spot(root, path);
        j.id = ++no;
        j.kind = kind;
        j.name = name;
        j.soundId = soundId;
        j.size = size;
        jobs.add(j);
        run();
    }

    /** 车机端从 1.5.0 起才会发日志、收安装包 */
    private boolean oldCar() { return Update.newer("1.5.0", link.version); }

    /** 替车机下好的新版传过去。车机端太旧、不认识安装包的，放进它的 Download */
    synchronized void push(File apk) {
        for (Job j : jobs) if (j.up && j.name.equals(apk.getName()) && ("wait".equals(j.state) || "run".equals(j.state))) return;
        Job j = new Job();
        j.id = ++no;
        j.up = true;
        j.kind = oldCar() ? "file" : "update";
        j.name = apk.getName();
        j.uri = Give.uri(app, apk);
        j.size = apk.length();
        jobs.add(j);
        run();
    }

    /** 导出日志。上一次的从清单里拿掉，正在弄的不重复弄 */
    synchronized void logs() { logs(null, false); }
    /** @param say 上报问题时写的哪里不对：放进包里，打好包就发给作者。have = 就发刚导出的那一包，不再收集一遍 */
    synchronized void logs(JSONObject say, boolean have) {
        if (have) for (Job j : jobs) if ("log".equals(j.kind) && j.packed && "ok".equals(j.state) && pack() != null) {
            j.more = say;
            j.noted = false;
            j.no = j.fail = "";
            j.state = "wait";
            run();
            return;
        }
        for (int i = jobs.size() - 1; i >= 0; i--) {
            Job j = jobs.get(i);
            if (!"log".equals(j.kind)) continue;
            if ("wait".equals(j.state) || "run".equals(j.state)) {
                if (say == null || j.packed) return;
                j.more = say;               // 正在打的这一包就拿来上报
                return;
            }
            jobs.remove(i);
        }
        Job j = new Job();
        j.id = ++no;
        j.kind = "log";
        j.more = say;
        j.name = (say == null ? "鸣野日志_" : "鸣野问题_") + new SimpleDateFormat("MMdd_HHmmss", Locale.US).format(new Date()) + ".zip";
        jobs.add(j);
        run();
    }

    /** 包打好了没发出去：再发一次 */
    synchronized void again() {
        for (Job j : jobs) if (j.packed && j.fail.length() > 0 && "ok".equals(j.state)) { j.state = "wait"; j.fail = ""; run(); return; }
    }

    /** 正在传的停下来，排队的、传完的拿掉 */
    synchronized void cancel(int id) {
        for (int i = jobs.size() - 1; i >= 0; i--) {
            Job j = jobs.get(i);
            if (j.id != id) continue;
            if (!"run".equals(j.state)) { jobs.remove(i); if (j.pack != null) j.pack.delete(); continue; }
            j.quit = true;
            Wire w = wire;
            if (w != null) w.close();           // 可能正卡在发送或者等车机答话上，断开才停得下来
            Tell.Cancel c = j.telling;
            if (c != null) c.cancel();          // 正在上报：掐断上传，别再把包发出去
        }
        ear.changed();
    }

    synchronized boolean busy() { return worker != null; }

    synchronized JSONArray json() throws JSONException {
        JSONArray r = new JSONArray();
        for (Job j : jobs) r.put(new JSONObject().put("id", j.id).put("up", j.up).put("kind", j.kind).put("name", j.name).put("size", j.size).put("done", j.done)
                .put("state", j.state).put("why", j.why).put("say", j.say).put("tap", j.tap).put("packed", j.packed).put("told", j.more != null && "log".equals(j.kind)).put("no", j.no).put("fail", j.fail).put("kept", j.uri != null).put("open", j.uri != null && !j.up && !"log".equals(j.kind) && Build.VERSION.SDK_INT >= 29));
        return r;
    }

    // ---------------------------------------------------------------- 传

    private void run() {
        ear.changed();
        if (worker != null) return;
        worker = new Thread(new Runnable() { @Override public void run() { work(); } }, "files");
        worker.start();
        MicService.files(app, true);
    }

    private synchronized Job next() {
        for (Job j : jobs) if ("wait".equals(j.state)) { j.state = "run"; return j; }
        worker = null;
        return null;
    }

    private void work() {
        Wire w = null;
        for (Job j, was = null; (j = next()) != null; was = j) {
            if (was != null && was.quit && w != null) { w.close(); w = null; }      // 上一个刚好传完时被取消，连接已经断了
            ear.changed();
            try {
                if ("log".equals(j.kind)) {
                    if (w != null) { w.close(); w = null; }
                    if (j.quit) throw new Said("已取消");
                    if (!j.packed) pack(j);
                    if (j.quit) throw new Said("已取消");
                    if (j.more != null && !j.noted) { Report.note(app, pack(), j.more); j.noted = true; }
                    if (j.more != null && Tell.on()) tell(j);
                } else if (j.up && "pack".equals(j.kind) && !stow(j)) {
                    j.state = "hold";
                    continue;
                } else {
                    if (w == null) { wire = w = link.second("file"); w.timeout(60000); }
                    if (j.up) put(w, j); else fetch(w, j);
                }
                j.state = "ok";
                j.done = j.size;
                if (j.pack != null) j.pack.delete();
            } catch (Exception e) {
                Log.w(TAG, "传「" + j.name + "」: " + e);
                j.state = "bad";
                if (j.quit && j.pack != null) { j.pack.delete(); j.pack = null; }          // 不要了，连上车机时也不再传
                j.why = j.quit ? "已取消" : e instanceof Said ? e.getMessage() : link.on() ? e instanceof IOException && e.getMessage() != null && e.getMessage().matches(".*[\\u4e00-\\u9fa5].*") ? e.getMessage() : "传输中断，请重试" : "没连上车机";
                if (!(e instanceof Said) && w != null) { w.close(); w = null; }      // 传到一半的连接不能接着用
            }
            ear.changed();
        }
        if (w != null) w.close();
        wire = null;
        MicService.files(app, false);
        ear.changed();
    }

    /** 车机那边说的原因，连接还是好的 */
    static final class Said extends IOException { Said(String s) { super(s); } }

    private static JSONObject reply(Wire w) throws IOException, JSONException {
        Wire.Msg m = w.read();
        JSONObject o = new JSONObject(m.text());
        if (!o.optBoolean("ok")) throw new Said(o.optString("error", "车机拒绝接收"));
        return o;
    }

    private void put(Wire w, Job j) throws IOException, JSONException {
        File copy = null;
        try (InputStream in = open(j)) {
            if (j.size > 0) {
                JSONObject r = push(w, j.kind, j.name, in, j.size, j, j.more);
                j.tap = r.optBoolean("tap", true);
                j.say = "disk".equals(j.kind) ? where(j.more.optString("path")) : r.optString("text");
                return;
            }
            copy = new File(app.getCacheDir(), "send-" + j.id + ".tmp");        // 有的来源不说多大，先存一份量一量
            try (OutputStream o = new FileOutputStream(copy)) { byte[] b = new byte[PIECE]; for (int k; !j.quit && (k = in.read(b)) > 0; ) o.write(b, 0, k); }
            catch (IOException e) { throw new Said("文件读取失败，也可能是手机存储已满"); }
            if (j.quit) throw new Said("已取消");
            j.size = copy.length();
            if (j.size == 0) throw new Said("文件是空的");
            try (InputStream c = new FileInputStream(copy)) { push(w, j.kind, j.name, c, j.size, j, j.more); }
        } finally { if (copy != null) copy.delete(); }
    }

    /** 放进哪个文件夹了，说给人听 */
    private static String where(String path) {
        String[] s = path.split("/");
        return s.length < 2 ? "已放进车机" : "已放进车机的「" + s[s.length - 2] + "」";
    }

    /** 打开要传的文件，顺便量准大小：有的来源报的数不对，照着传会少一截 */
    private InputStream open(Job j) throws Said {
        try {
            AssetFileDescriptor f = app.getContentResolver().openAssetFileDescriptor(j.uri, "r");
            if (f == null) throw new IOException();
            if (f.getLength() >= 0) j.size = f.getLength();
            return f.createInputStream();
        } catch (IOException | RuntimeException e) { Log.w(TAG, "打不开「" + j.name + "」: " + e); throw new Said("文件读取失败，请重新选择"); }
    }

    private JSONObject push(Wire w, String kind, String name, InputStream in, long size, Job j, JSONObject more) throws IOException, JSONException {
        w.send(Wire.JSON, (more == null ? new JSONObject() : new JSONObject(more.toString())).put("op", "put").put("kind", kind).put("name", name).put("size", size).toString());
        reply(w);
        byte[] b = new byte[PIECE];
        long told = 0;
        for (long left = size; left > 0; ) {
            int k;
            try { k = in.read(b, 0, (int) Math.min(b.length, left)); } catch (IOException e) { k = -1; }
            if (k < 0) throw new IOException("文件读取中断");
            w.send(Wire.FILE, b, k);
            left -= k;
            if (j == null) continue;
            if (j.quit) throw new IOException("已取消");
            j.done = size - left;
            if (System.currentTimeMillis() - told > 200) { told = System.currentTimeMillis(); ear.changed(); }
        }
        return reply(w);
    }

    private void fetch(Wire w, Job j) throws IOException, JSONException {
        j.name = want(w, j).optString("name", j.name);
        Saver s = new Saver(app, j.name);
        boolean ok = false;
        try { take(w, j, s.out); ok = true; } finally { s.done(ok); }
        j.uri = s.uri;
    }

    /** 跟车机要一个文件，它先说有多大 */
    private static JSONObject want(Wire w, Job j) throws IOException, JSONException {
        w.send(Wire.JSON, ("disk".equals(j.kind) ? new JSONObject(j.more.toString()) : new JSONObject()).put("op", "get").put("kind", j.kind).put("name", j.name).put("id", j.soundId).toString());
        JSONObject o = reply(w);
        j.size = o.optLong("size");
        return o;
    }

    /** 跟车机要一样小东西，整个放在内存里 */
    static byte[] small(Wire w, JSONObject ask, int most) throws IOException, JSONException {
        w.send(Wire.JSON, ask.toString());
        long size = reply(w).optLong("size");
        if (size <= 0 || size > most) throw new IOException("大小不对");
        byte[] b = new byte[(int) size];
        for (int n = 0; n < b.length; ) {
            Wire.Msg m = w.read();
            if (m.type != Wire.FILE || m.data.length == 0 || m.data.length > b.length - n) throw new IOException("车机已停止传输");
            System.arraycopy(m.data, 0, b, n, m.data.length);
            n += m.data.length;
        }
        return b;
    }

    private void take(Wire w, Job j, OutputStream out) throws IOException {
        long told = 0;
        for (long left = j.size; left > 0; ) {
            Wire.Msg m = w.read();
            if (m.type != Wire.FILE || m.data.length == 0 || m.data.length > left) throw new IOException("车机已停止传输");
            out.write(m.data);
            left -= m.data.length;
            if (j.quit) throw new IOException("已取消");
            j.done = j.size - left;
            if (System.currentTimeMillis() - told > 200) { told = System.currentTimeMillis(); ear.changed(); }
        }
    }

    /** 车机那一包加上手机自己的，存进「下载」。车机的取不到也照样导出，j.why 写明原因 */
    private void pack(Job j) throws IOException, JSONException {
        File car = new File(app.getCacheDir(), "car-logs.zip");
        try {
            j.why = !link.on() ? "没连上车机" : oldCar() ? "车机端 " + link.version + " 不支持，请先更新" : "";
            if (j.why.length() == 0) {
                Wire w = null;
                try {
                    wire = w = link.second("file");
                    w.timeout(90000);               // 车机要先检查一遍，十来秒
                    want(w, j);
                    try (OutputStream o = new FileOutputStream(car)) { take(w, j, o); }
                } catch (IOException e) {
                    if (j.quit) throw new Said("已取消");
                    Log.w(TAG, "车机的日志没取到: " + e);
                    j.why = e instanceof Said ? e.getMessage() : "和车机的连接断开了";
                } finally { if (w != null) w.close(); }
            }
            JSONObject say = j.more;
            File out = Report.make(app, link, j.name, j.why.length() == 0 ? car : null, j.why, say);
            j.noted = say != null && say == j.more;
            j.size = out.length();
            try { j.uri = keep(out, j.name); }
            catch (IOException e) { Log.w(TAG, "日志没存进「下载」: " + e); }          // 做好的那一份还在，照样能发给别人
            j.packed = true;
            Log.i(TAG, "日志导出好了 " + j.name + (j.why.length() == 0 ? "" : "，没有车机的：" + j.why));
        } finally { car.delete(); }
    }

    /** 把打好的包发给作者，换回编号。没发出去，包也还在；用户取消就马上停 */
    private void tell(Job j) throws IOException {
        ear.changed();
        Tell.Cancel c = new Tell.Cancel();
        j.telling = c;
        try {
            if (j.quit) throw new Said("已取消");
            j.no = Tell.send(pack(), c);
            Log.i(TAG, "问题上报好了 " + j.no);
        } catch (IOException e) {
            if (j.quit) throw new Said("已取消");
            j.fail = e.getMessage() == null || !e.getMessage().matches(".*[\\u4e00-\\u9fa5].*") ? "网络中断" : e.getMessage();
            Log.w(TAG, "问题没报上去: " + e);
        } finally { j.telling = null; }
    }

    private Uri keep(File f, String name) throws IOException {
        Saver s = new Saver(app, name);
        boolean ok = false;
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[PIECE];
            for (int n; (n = in.read(b)) > 0; ) s.out.write(b, 0, n);
            ok = true;
        } finally { s.done(ok); }
        return s.uri;
    }

    /** 最近导出的日志包 */
    File pack() {
        File[] all = Give.dir(app).listFiles();
        for (File f : all == null ? new File[0] : all) if (f.getName().endsWith(".zip")) return f;
        return null;
    }

    /** 刚挑的那个文件里的字：车型配置 */
    String text() throws IOException {
        Job j = first();
        if (j == null) throw new Said("请重新选择");
        byte[] b = new byte[65537];
        int n = 0;
        try (InputStream in = app.getContentResolver().openInputStream(j.uri)) { for (int k; in != null && n < b.length && (k = in.read(b, n, b.length - n)) > 0; ) n += k; }
        catch (RuntimeException e) { throw new Said("打不开这个文件"); }
        if (n == b.length) throw new Said("文件太大，不是车型配置");
        return new String(b, 0, n, "UTF-8");
    }
    /** 写成一个文件，等着发给别人。上一次的不留 */
    File write(String text, String name) throws IOException {
        File dir = Give.dir(app), f = new File(dir, name.replaceAll("[\\\\/:*?\"<>|]+", " ").replaceFirst("^[. ]+", ""));
        File[] old = dir.listFiles();
        for (File x : old == null ? new File[0] : old) if (x.getName().endsWith(".json")) x.delete();
        try (OutputStream o = new FileOutputStream(f)) { o.write(text.getBytes("UTF-8")); }
        return f;
    }
    void keep(String text, String name) throws IOException { keep(write(text, name), name); }

    /** 把一个文件发给别人：微信、邮件之类。没有这个文件返回空 */
    Intent share(File f, String type) {
        if (f == null) return null;
        Uri u = Give.uri(app, f);
        Intent i = new Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("", u));           // 读这个文件的许可跟着它走
        return Intent.createChooser(i, "发送到").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{new ComponentName(app, MainActivity.class)});
    }

    /** 传完的文件用手机上的软件打开 */
    synchronized Intent view(int id) {
        for (Job j : jobs) if (j.id == id && j.uri != null) {
            String type = app.getContentResolver().getType(j.uri);
            return new Intent(Intent.ACTION_VIEW).setDataAndType(j.uri, type == null ? "*/*" : type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        return null;
    }

    // ---------------------------------------------------------------- 一问一答

    /** 看车机里有什么、删一个 */
    JSONObject ask(JSONObject o) {
        Wire w = null;
        try {
            w = link.second("file");
            w.timeout(15000);
            w.send(Wire.JSON, o.toString());
            return reply(w);
        } catch (Exception e) { return CarLink.err(e instanceof Said ? e.getMessage() : "没连上车机"); }
        finally { if (w != null) w.close(); }
    }

    /** 一小段声音，马上传过去：kind = play 直接播 / voice 存进行车语。rec = 是人说的，不是打字念出来的 */
    JSONObject blob(String kind, String name, byte[] wav, boolean rec) {
        Wire w = null;
        try {
            w = link.second("file");
            w.timeout(30000);
            return push(w, kind, name, new java.io.ByteArrayInputStream(wav), wav.length, null, new JSONObject().put("rec", rec));
        } catch (Exception e) { return CarLink.err(e instanceof Said ? e.getMessage() : "传输失败，请检查和车机的连接"); }
        finally { if (w != null) w.close(); }
    }

    /** 存进相册：收款码（自己的屏幕自己扫不了，要到微信里从相册选）、看摄像头时截的图 */
    void album(InputStream pic, String name) throws IOException {
        ContentResolver cr = app.getContentResolver();
        byte[] b = new byte[PIECE];
        if (Build.VERSION.SDK_INT < 29) {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), f = new File(dir, name);
            dir.mkdirs();
            try (OutputStream o = new FileOutputStream(f)) { for (int n; (n = pic.read(b)) > 0; ) o.write(b, 0, n); }
            android.media.MediaScannerConnection.scanFile(app, new String[]{f.getPath()}, null, null);
            return;
        }
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Images.Media.MIME_TYPE, name.endsWith(".png") ? "image/png" : "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/鸣野");
        Uri u = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        try (OutputStream o = u == null ? null : cr.openOutputStream(u)) {
            if (o == null) throw new IOException("无法保存图片");
            for (int n; (n = pic.read(b)) > 0; ) o.write(b, 0, n);
        }
    }

    /** 存进手机的「下载」 */
    private static final class Saver {
        final OutputStream out;
        final Uri uri;
        private final Context c;
        private final File part, file;

        Saver(Context c, String name) throws IOException {
            this.c = c;
            int dot = name.lastIndexOf('.');
            String mime = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase());
            if (Build.VERSION.SDK_INT >= 29) {
                part = file = null;
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime == null ? "application/octet-stream" : mime);
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                OutputStream o = uri == null ? null : c.getContentResolver().openOutputStream(uri);
                if (o == null) throw new Said("无法保存文件");
                out = o;
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                dir.mkdirs();
                String ext = dot > 0 ? name.substring(dot) : "", base = name.substring(0, name.length() - ext.length());
                File f = new File(dir, name);
                for (int i = 2; f.exists(); i++) f = new File(dir, base + " " + i + ext);
                file = f;
                part = new File(dir, "." + System.nanoTime() + ".part");
                try { out = new FileOutputStream(part); } catch (IOException e) { throw new Said("没有存储权限"); }
                uri = Uri.fromFile(f);
            }
        }

        void done(boolean ok) throws IOException {
            out.close();
            if (Build.VERSION.SDK_INT >= 29) {
                if (ok) { ContentValues v = new ContentValues(); v.put(MediaStore.Downloads.IS_PENDING, 0); c.getContentResolver().update(uri, v, null, null); }
                else c.getContentResolver().delete(uri, null, null);
            } else if (!ok || !part.renameTo(file)) {
                part.delete();
                if (ok) throw new Said("保存失败");
            }
        }
    }
}
