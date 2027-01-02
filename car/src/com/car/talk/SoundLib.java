package com.car.talk;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import com.car.talk.link.Clean;
import com.car.talk.link.Log;
import com.car.talk.link.Pack;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * 音效库，不限个数。
 *
 * 每个音效存两份：软件目录 files/lib/编号.pcm（16 位单声道，采样率记在 index.json 里），
 * 以及存储卡 CarTalk/sounds/ 里的标准 WAV。重装软件后从存储卡那份自动找回来。
 * 声音内容用到才读进内存，最多留 24 条。
 */
public class SoundLib {
    private static final String TAG = "SoundLib";
    private static final int MAX_SEC = 300, CACHE = 24;
    private static final long MAX_FILE = 64L << 20;
    /** 存储卡上的文件名：名字__编号.wav；自己放进去的文件没有编号。编号 v 开头的是说话声，s 开头的是音效 */
    private static final Pattern MIRROR = Pattern.compile("(?i)(.+?)(?:__([sv]\\d{6,}_\\d+))?\\.(?:" + Formats.AUDIO + "|" + Formats.VIDEO + ")");

    public static class Sound {
        public String id, name;
        public double dur;
        /** 老版本存的都是 8 kHz */
        public int rate = 8000;
        /** 64 段音量包络，画波形用，跟索引存在一起，不用为了画图去读声音 */
        public JSONArray wave;

        boolean voice() { return id.startsWith("v"); }
    }

    private final Context ctx;
    private final File dir;
    private final List<Sound> list = new ArrayList<Sound>();
    private final Map<String, Clip> cache = new LinkedHashMap<String, Clip>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Clip> e) { return size() > CACHE; }
    };
    private int seq = 0;

    public SoundLib(Context c) {
        ctx = c.getApplicationContext();
        dir = new File(c.getFilesDir(), "lib");
        dir.mkdirs();
        load();
        adoptSlots();
    }

    // ---------------------------------------------------------------- 读

    public synchronized List<Sound> all() { return new ArrayList<Sound>(list); }

    public synchronized Sound byId(String id) {
        for (Sound s : list) if (s.id.equals(id)) return s;
        return null;
    }

    public synchronized Sound findByName(String name) {
        String n = cleanName(name);
        for (Sound s : list) if (n.equals(s.name)) return s;
        return null;
    }

    synchronized Clip clip(Sound s) {
        if (s == null) return null;
        Clip c = cache.get(s.id);
        if (c != null) return c;
        try {
            c = new Clip(readAll(new File(dir, s.id + ".pcm")), s.rate, s.voice());
            cache.put(s.id, c);
            return c;
        } catch (IOException e) {
            Log.w(TAG, "读不出 " + Clean.name(s.name) + ": " + e);
            return null;
        }
    }

    // ---------------------------------------------------------------- 改

    /** 导入一个音频文件，认哪些见 {@link Formats}。解码可能要几秒，不占着锁 */
    public Sound add(String name, byte[] raw) throws Exception {
        String no = Formats.locked(name);
        if (no.length() > 0) throw new Exception(no);
        return add(name, AudioDecoder.decode(ctx, name, raw, false));
    }

    synchronized Sound add(String name, Clip c) throws Exception {
        Sound s = insert(name, c, null);
        writeMirror(s, c);
        return s;
    }

    private Sound insert(String name, Clip c, String id) throws Exception {
        double dur = c.pcm.length / 2.0 / c.rate;
        if (dur < 0.15) throw new Exception("声音太短");
        if (dur > MAX_SEC) throw new Exception("音效最长 " + MAX_SEC / 60 + " 分钟");
        Sound s = new Sound();
        s.id = id != null && byId(id) == null ? id : (c.voice ? "v" : "s") + System.currentTimeMillis() + "_" + seq++;
        s.name = cleanName(name);
        s.dur = dur;
        s.rate = c.rate;
        s.wave = envelope(c.pcm, 64);
        write(new File(dir, s.id + ".pcm"), c.pcm);
        cache.put(s.id, c.voice == s.voice() ? c : new Clip(c.pcm, c.rate, s.voice()));
        list.add(s);
        saveIndex();
        Log.w(TAG, "存入音效 " + Clean.name(s.name) + String.format(Locale.US, " %.2f 秒，共 %d 个", dur, list.size()));
        return s;
    }

    /** 收下一个声音包（{@link Pack}）。名字、长度都一样的算已经有了。@return 收了几段 */
    int take(File zip) throws IOException {
        int n = 0;
        String bad = "";
        try (ZipFile z = new ZipFile(zip)) {
            JSONArray a = Pack.sounds(z);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                String name = cleanName(o.optString("name"));
                try {
                    Clip c = AudioDecoder.decode(ctx, o.optString("file"), Pack.bytes(z, Pack.find(z, o.optString("file")), Pack.CLIP), o.optBoolean("voice"));
                    synchronized (this) {
                        boolean had = false;
                        for (Sound s : list) had |= s.name.equals(name) && s.voice() == c.voice && Math.abs(s.dur - c.ms() / 1000.0) < 0.05;
                        if (had) continue;
                        add(name, c);
                        n++;
                    }
                } catch (Exception e) { Log.w(TAG, "声音包里的 " + Clean.name(name) + " 没收进来: " + e); bad = "「" + name + "」" + e.getMessage(); }
            }
        }
        if (n == 0 && bad.length() > 0) throw new IOException(bad);
        return n;
    }

    /** 全部打成一个声音包。一段一段从文件里读，不留在内存里 */
    void give(File zip) throws IOException {
        final List<Sound> a = all();
        Pack.sounds(new Pack.Tape() {
            @Override public int count() { return a.size(); }
            @Override public JSONObject about(int i) throws JSONException { return new JSONObject().put("name", a.get(i).name).put("voice", a.get(i).voice()); }
            @Override public byte[] wav(int i) {
                try { return WavUtil.pcmToWav(readAll(new File(dir, a.get(i).id + ".pcm")), a.get(i).rate); }
                catch (IOException e) { Log.w(TAG, "读不出 " + Clean.name(a.get(i).name) + ": " + e); return null; }
            }
        }, zip);
    }

    public synchronized boolean delete(String id) {
        Sound s = byId(id);
        if (s == null) return false;
        list.remove(s);
        cache.remove(id);
        saveIndex();
        new File(dir, id + ".pcm").delete();
        deleteMirror(id);
        return true;
    }

    public synchronized boolean rename(String id, String name) {
        Sound s = byId(id);
        if (s == null) return false;
        Clip c = clip(s);
        s.name = cleanName(name);
        saveIndex();
        if (c != null) {
            deleteMirror(id);
            writeMirror(s, c);
        }
        return true;
    }

    // ---------------------------------------------------------------- 索引

    private void load() {
        File f = new File(dir, "index.json");
        if (!f.exists()) return;
        try {
            JSONArray a = new JSONArray(new String(readAll(f), "UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Sound s = new Sound();
                s.id = o.optString("id");
                File p = new File(dir, s.id + ".pcm");
                if (s.id.length() == 0 || p.length() < 2 || p.length() > MAX_FILE) continue;
                s.name = o.optString("name", "未命名");
                s.rate = o.optInt("rate", 8000);
                s.dur = o.optDouble("dur", p.length() / 2.0 / s.rate);
                s.wave = o.optJSONArray("wave");
                if (s.wave == null || s.wave.length() == 0) s.wave = envelope(readAll(p), 64);
                list.add(s);
            }
        } catch (Exception e) {
            Log.w(TAG, "索引读不出来，改从存储卡找回: " + e);
        }
    }

    /** 先写临时文件再改名：车机随时可能断电，索引写坏了整个库就丢了 */
    private void saveIndex() {
        try {
            JSONArray a = new JSONArray();
            for (Sound s : list) {
                a.put(new JSONObject().put("id", s.id).put("name", s.name)
                        .put("dur", Math.round(s.dur * 1000) / 1000.0).put("rate", s.rate).put("wave", s.wave));
            }
            File tmp = new File(dir, "index.tmp");
            write(tmp, a.toString().getBytes("UTF-8"));
            if (!tmp.renameTo(new File(dir, "index.json"))) throw new IOException("改名失败");
        } catch (Exception e) {
            Log.w(TAG, "索引没存上: " + e);
        }
    }

    /** 1.2.26 的九格快捷：当时放在格子里的音效排到最前面，只做一次 */
    private void adoptSlots() {
        SharedPreferences sp = ctx.getSharedPreferences("slots", Context.MODE_PRIVATE);
        String raw = sp.getString("profiles", "");
        if (raw.length() == 0 || sp.getBoolean("adopted", false)) return;
        sp.edit().putBoolean("adopted", true).apply();
        try {
            JSONArray a = new JSONArray(raw);
            JSONObject use = a.optJSONObject(0);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optString("id").equals(sp.getString("active_profile", ""))) use = o;
            }
            JSONArray slots = use == null ? null : use.optJSONArray("slots");
            List<Sound> front = new ArrayList<Sound>();
            for (int i = 0; slots != null && i < slots.length(); i++) {
                Sound s = byId(slots.optString(i));
                if (s != null && !front.contains(s)) front.add(s);
            }
            if (front.isEmpty()) return;
            list.removeAll(front);
            list.addAll(0, front);
            saveIndex();
        } catch (JSONException e) {
            Log.w(TAG, "旧的九格读不出来: " + e);
        }
    }

    // ---------------------------------------------------------------- 存储卡上的那份

    private File mirrorDir() {
        File[] dirs = {new File(Environment.getExternalStorageDirectory(), "CarTalk/sounds"), ctx.getExternalFilesDir("sounds")};
        for (File d : dirs) if (d != null && (d.isDirectory() || d.mkdirs()) && d.canWrite()) return d;
        return null;
    }

    private void writeMirror(Sound s, Clip c) {
        File d = mirrorDir();
        if (d == null) return;
        String n = s.name.replaceAll("[\\\\/:*?\"<>|]", "_");
        try { write(new File(d, n + "__" + s.id + ".wav"), WavUtil.pcmToWav(c.pcm, c.rate)); }
        catch (IOException e) { Log.w(TAG, "存储卡那份没写上: " + e); }
    }

    private void deleteMirror(String id) {
        File d = mirrorDir();
        File[] kids = d == null ? null : d.listFiles();
        if (kids != null) for (File k : kids) if (k.getName().endsWith("__" + id + ".wav")) k.delete();
    }

    /** 把存储卡目录里、库里还没有的音频收进来：重装后找回，也可以自己往那个目录里放文件。要解码，别在主线程调 */
    void recover() {
        File d = mirrorDir();
        File[] kids = d == null ? null : d.listFiles();
        if (kids == null) return;
        Arrays.sort(kids, new Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
        });
        for (File f : kids) {
            Matcher m = MIRROR.matcher(f.getName());
            if (!m.matches() || f.length() < 44 || !f.isFile()) continue;
            String name = m.group(1), id = m.group(2);
            if (id != null ? byId(id) != null : findByName(name) != null) continue;
            try {
                Clip c = AudioDecoder.decode(ctx, f.getName(), readAll(f), id != null && id.startsWith("v"));
                synchronized (this) {
                    Sound same = findByName(name);      // 自带音效重装后编号会变，内容一样就不重复收
                    if (same == null || Math.abs(same.dur - c.ms() / 1000.0) > 0.02) insert(name, c, id);
                }
            } catch (Exception e) {
                Log.w(TAG, "没能找回 " + Clean.name(f.getName()) + ": " + e.getMessage());
            }
        }
    }

    // ---------------------------------------------------------------- 小工具

    private static String cleanName(String raw) {
        String n = raw == null ? "" : raw.trim();
        n = n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\')) + 1);
        n = Formats.bare(n).replaceAll("\\s+", " ").trim();
        if (n.length() == 0) return "未命名";
        return n.length() > 24 ? n.substring(0, 24) : n;
    }

    private static void write(File f, byte[] b) throws IOException {
        FileOutputStream o = new FileOutputStream(f);
        try {
            o.write(b);
            o.getFD().sync();
        } finally {
            o.close();
        }
    }

    private static byte[] readAll(File f) throws IOException {
        if (f.length() <= 0 || f.length() > MAX_FILE) throw new IOException("文件大小不对: " + f.length());
        byte[] b = new byte[(int) f.length()];
        DataInputStream in = new DataInputStream(new FileInputStream(f));
        try { in.readFully(b); } finally { in.close(); }
        return b;
    }

    /** 每段取最响的一点，整体拉到 0~1 */
    static JSONArray envelope(byte[] pcm, int bars) {
        JSONArray a = new JSONArray();
        int n = pcm.length / 2, max = 1;
        int[] peak = new int[bars];
        for (int i = 0; i < n; i++) {
            int b = (int) ((long) i * bars / n);
            peak[b] = Math.max(peak[b], Math.abs((short) ((pcm[i * 2] & 0xFF) | (pcm[i * 2 + 1] << 8))));
        }
        for (int p : peak) max = Math.max(max, p);
        for (int p : peak) a.put((Object) (Math.round(p * 100.0 / max) / 100.0));
        return a;
    }
}
