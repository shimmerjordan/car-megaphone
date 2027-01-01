package com.car.talk;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;

import com.car.talk.link.Give;
import com.car.talk.link.Log;
import com.car.talk.link.Own;
import com.car.talk.link.Pack;
import com.car.talk.link.Trim;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Comparator;

/**
 * 手机传文件的那条连接，一次一件事：
 *   put  sound 音效 / voice 手机录的一句，存进行车语 / play 录好就播 / song 歌 / pic 悬浮球图片 / bg 界面背景 / file 放进车机的 Download
 *        update 手机替车机下好的新版，核对过就自己换上 / pack 音色包、声音包
 *   get  sound / song / file 取回手机，log 日志包，pack 打包导出：id 是音色编号、all 全部音色、mine 自己的声音
 *   list song / file，del song / file
 * Download 里只看得到这一层的文件，路径走不到别处去。
 *
 * 仪表盘打开以后还有两样：
 *   put、get disk  整个车机存储和 U 盘里的文件，头里用 root、path 说是哪个。只给正连着车机的那台手机。见 {@link PhoneDisk}
 *   get thumb      座舱主题、模板的缩略图，在安装包里，座舱没起来也能给
 */
final class PhoneFiles {
    private static final String TAG = "PhoneFiles";
    private static final long MB = 1024 * 1024;
    static final int PIECE = 64 * 1024;

    private PhoneFiles() { }

    static void serve(Context c, Wire w, PhoneDisk.Whose phone) throws Exception {
        w.timeout(60000);
        while (true) {
            Wire.Msg m;
            try { m = w.read(); } catch (EOFException e) { return; }
            JSONObject o = new JSONObject(m.text()), r;
            In body = null;
            TalkHost.moving.incrementAndGet();
            try {
                String op = o.optString("op"), kind = o.optString("kind"), name = o.optString("name");
                if ("put".equals(op)) {
                    long size = o.optLong("size");
                    check(kind, size);
                    if ("disk".equals(kind)) o = PhoneDisk.find(CockpitLink.get(c).hand, phone, o, size);
                    say(w, TalkHost.ok());
                    body = new In(w, size);
                    r = put(c, kind, name, body, size, o);
                } else if ("get".equals(op)) { get(c, w, kind, name, o, phone); continue; }
                else if ("list".equals(op)) r = list(c, kind);
                else if ("del".equals(op)) { del(c, kind, name); r = TalkHost.ok(); }
                else r = TalkHost.errObj("车机端太旧，不会这个");
            } catch (Exception e) {
                Log.w(TAG, "传文件出错: " + e);
                r = TalkHost.errObj(e.getMessage() == null ? "没传成功" : e.getMessage());
                if (body != null) body.drain();         // 手机还在发，读完它才听得见这句话
            } finally { TalkHost.moving.decrementAndGet(); }
            say(w, r);
        }
    }

    private static void say(Wire w, JSONObject o) throws IOException { w.send(Wire.JSON, o.toString()); }

    private static void check(String kind, long size) throws IOException {
        if (size <= 0) throw new IOException("文件是空的");
        if (("sound".equals(kind) || "voice".equals(kind) || "play".equals(kind)) && size > 40 * MB) throw new IOException("超过 40 MB，请作为歌曲传");
        if ("pic".equals(kind) && size > 30 * MB) throw new IOException("图片超过 30 MB");
        if ("bg".equals(kind) && size > 320 * MB) throw new IOException("视频太大，请剪短");
        if ("song".equals(kind) && size > 1024 * MB) throw new IOException("超过 1 GB");
        if ("update".equals(kind) && size > 200 * MB) throw new IOException("这不是「鸣野」的安装包");
        if ("pack".equals(kind) && size > Pack.ALL) throw new IOException("超过 " + Pack.ALL / MB + " MB");
    }

    private static JSONObject put(Context c, String kind, String name, In in, long size, JSONObject more) throws Exception {
        TalkHost h = TalkHost.get(c);
        switch (kind) {
            case "sound": {
                SoundLib.Sound s = h.lib().add(name, in.all((int) size));
                return TalkHost.ok().put("name", s.name).put("ref", "lib:" + s.id);
            }
            case "voice": {
                Clip v = AudioDecoder.decode(c, "phone.wav", in.all((int) size), true);
                SoundLib.Sound s = h.lib().add(name, new Clip(Trim.orAll(v.pcm, v.rate), v.rate, true));
                return TalkHost.ok().put("name", s.name).put("ref", "lib:" + s.id);
            }
            case "play": {
                Clip v = AudioDecoder.decode(c, "phone.wav", in.all((int) size), true);
                v = new Clip(Trim.orAll(v.pcm, v.rate), v.rate, true);
                h.playOnce(v, name, false);
                if (more.optBoolean("rec")) Takes.get(c).add(v, PhoneLink.get(c).peer());      // 打字念出来的不算
                return TalkHost.ok();
            }
            case "song": {
                File f = MusicLib.receive(c, name, in, size);
                MusicEngine.get(c).lib.scanAsync();
                return TalkHost.ok().put("name", f.getName());
            }
            case "pic":
                BallPic.set(c, in.all((int) size));
                return TalkHost.ok();
            case "bg": {
                File part = new File(Give.dir(c), "phone.bg");
                try {
                    PhoneDisk.save(in, size, part);
                    h.back.take(Uri.fromFile(part), name);
                    h.back.set(more.put("fresh", true));
                    return TalkHost.ok();
                } finally { part.delete(); }
            }
            case "file":
                return TalkHost.ok().put("name", keep(name, in, size).getName());
            case "disk":
                return TalkHost.ok().put("name", PhoneDisk.take(more, in, size));
            case "update": {
                File part = new File(Give.dir(c), "phone.part");
                try { PhoneDisk.save(in, size, part); return h.gotUpdate(part); } finally { part.delete(); }
            }
            case "pack": {
                File part = File.createTempFile("phone", ".zip", c.getCacheDir());
                try { PhoneDisk.save(in, size, part); return h.packed(part, more.optString("use")); } finally { part.delete(); }
            }
            default:
                throw new IOException("车机端版本太低，不支持");
        }
    }

    // ---------------------------------------------------------------- 车机的 Download

    static File downloads() { return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); }

    private static File keep(String name, In in, long size) throws IOException {
        String n = name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").replaceAll("^[. ]+", "").trim();
        if (n.length() == 0) n = "来自手机";
        int dot = n.lastIndexOf('.');
        String ext = dot > 0 && n.length() - dot < 12 ? n.substring(dot) : "", base = n.substring(0, n.length() - ext.length());
        if (base.length() > 80) base = base.substring(0, 80);
        File dir = downloads();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("车机端没有存储权限，请在车机上打开「鸣野」并允许");
        if (dir.getUsableSpace() < size + 200 * MB) throw new IOException("车机存储空间不足");
        File part = new File(dir, "." + System.nanoTime() + ".part"), f = new File(dir, base + ext);
        for (int i = 2; f.exists(); i++) f = new File(dir, base + " " + i + ext);     // 同名的不覆盖
        try {
            PhoneDisk.save(in, size, part);
            if (!part.renameTo(f)) throw new IOException("保存失败");
            return f;
        } finally {
            part.delete();
        }
    }

    /** 只认清单里真有的名字，带路径的一律找不到 */
    private static File find(Context c, String kind, String name) throws IOException {
        for (File f : files(c, kind)) if (f.getName().equals(name)) return f;
        throw new IOException("文件不存在");
    }

    private static File[] files(Context c, String kind) {
        File[] a = ("song".equals(kind) ? MusicLib.uploadDir(c) : downloads()).listFiles();
        if (a == null) return new File[0];
        int n = 0;
        for (File f : a) if (f.isFile() && !f.getName().startsWith(".") && !("song".equals(kind) && MusicLib.words(f.getName()))) a[n++] = f;
        a = Arrays.copyOf(a, n);
        Arrays.sort(a, new Comparator<File>() {
            @Override public int compare(File x, File y) { return Long.compare(y.lastModified(), x.lastModified()); }
        });
        return a;
    }

    private static JSONObject list(Context c, String kind) throws Exception {
        JSONArray r = new JSONArray();
        for (File f : files(c, kind)) {
            if (r.length() >= 500) break;
            r.put(new JSONObject().put("name", f.getName()).put("size", f.length()).put("at", f.lastModified()));
        }
        return TalkHost.ok().put("list", r).put("free", downloads().getUsableSpace());
    }

    private static void del(Context c, String kind, String name) throws IOException {
        File f = find(c, kind, name);
        if (!("song".equals(kind) ? MusicLib.delete(f) : f.delete())) throw new IOException("删除失败");
        if ("song".equals(kind)) MusicEngine.get(c).lib.scanAsync();
    }

    private static void get(Context c, Wire w, String kind, String name, JSONObject o, PhoneDisk.Whose phone) throws Exception {
        String id = o.optString("id");
        InputStream in;
        long size;
        File made = null;
        try {
            if ("sound".equals(kind)) {
                SoundLib lib = TalkHost.get(c).lib();
                SoundLib.Sound s = lib.byId(id);
                Clip p = s == null ? null : lib.clip(s);
                if (p == null) throw new IOException("这段声音不存在");
                byte[] wav = WavUtil.pcmToWav(p.pcm, p.rate);
                in = new java.io.ByteArrayInputStream(wav);
                size = wav.length;
                name = s.name + ".wav";
            } else if ("pack".equals(kind)) {
                made = Voices.get(c).give(id, TalkHost.get(c).lib(), new File(c.getCacheDir(), "give"));
                in = new FileInputStream(made);
                size = made.length();
                name = made.getName();
            } else if ("log".equals(kind)) {
                made = LogPack.make(c, "");
                in = new FileInputStream(made);
                size = made.length();
                name = "logs.zip";
            } else if ("disk".equals(kind)) {
                JSONObject at = PhoneDisk.find(CockpitLink.get(c).hand, phone, o, -1);
                in = PhoneDisk.open(at);
                size = at.getLong("size");
                name = at.getString("name");
            } else if ("thumb".equals(kind)) {
                String at = PhoneDisk.thumb(name);
                size = Own.size(at);
                if (size == 0) throw new IOException("没有这张图");
                in = Own.open(at);
            } else {
                File f = find(c, kind, name);
                in = new FileInputStream(f);
                size = f.length();
            }
        } catch (IOException e) {
            say(w, TalkHost.errObj(e.getMessage()));
            return;
        }
        try {
            say(w, TalkHost.ok().put("name", name).put("size", size));
            byte[] b = new byte[PIECE];
            for (long left = size; left > 0; ) {
                int k = in.read(b, 0, (int) Math.min(b.length, left));
                if (k < 0) throw new IOException("文件读取中断");
                w.send(Wire.FILE, b, k);
                left -= k;
            }
        } finally {
            try { in.close(); }
            finally { if (made != null) made.delete(); }
        }
    }

    /** 把一帧帧文件内容接成一条流 */
    private static final class In extends InputStream {
        private final Wire w;
        private long left;
        private byte[] cur = new byte[0];
        private int at;
        In(Wire w, long size) { this.w = w; left = size; }

        @Override public int read() throws IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) < 0 ? -1 : b[0] & 255;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (at >= cur.length) {
                if (left <= 0) return -1;
                Wire.Msg m = w.read();
                if (m.type != Wire.FILE || m.data.length == 0 || m.data.length > left) throw new IOException("手机已停止传输");
                cur = m.data;
                at = 0;
                left -= cur.length;
            }
            int n = Math.min(len, cur.length - at);
            System.arraycopy(cur, at, b, off, n);
            at += n;
            return n;
        }

        byte[] all(int size) throws IOException {
            byte[] b = new byte[size];
            for (int n = 0; n < size; ) {
                int k = read(b, n, size - n);
                if (k < 0) throw new IOException("传输中断，请重试");
                n += k;
            }
            return b;
        }

        void drain() throws IOException {
            byte[] b = new byte[PIECE];
            while (read(b, 0, b.length) >= 0) { }
        }
    }
}
