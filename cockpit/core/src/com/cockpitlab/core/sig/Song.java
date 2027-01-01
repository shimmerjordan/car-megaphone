package com.cockpitlab.core.sig;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 正在放的歌。平台把播放器的状态交进来，这里找歌词：播放器自己给的 → 存好的 .lrc 文件 → 找过的 → 联网找。
 * 联网要车主打开“联网找歌词”，会把歌名、歌手、时长发给 lrclib.net。歌名不写进日志。
 */
public final class Song {
    public static final String SRC = "音乐";
    /** 测试时指向电脑上的假网站 */
    public volatile String site = "https://lrclib.net/api";
    private static final long AGAIN = 7 * 24 * 3600 * 1000L, STEP = 4000;

    private final Cockpit c;
    private final File kept, art;
    private String key = "", id = "", title = "", artist = "", album = "";
    private long dur, told, waitUntil, changed;
    /** after：前面还放过别的歌 */
    private boolean play, after;
    private Thread look;
    private byte[] pic;
    private String picId = "";

    public Song(Cockpit c, File dir) { this.c = c; kept = new File(dir, "lyrics"); art = coverFile(dir); }

    /** 画面在别的进程里，封面要存成文件它才拿得到 */
    public static File coverFile(File dir) { return new File(dir, "cover.jpg"); }

    /** 播放器报的一份状况 */
    public static final class Now {
        /** 播放器给这首歌的编号，没有就空着 */
        public String id = "", title = "", artist = "", album = "", words = "";
        /** 毫秒；pos 小于 0 表示不知道 */
        public long dur, pos = -1;
        /** pos 是多久以前测的 */
        public long age;
        public float speed = 1;
        public boolean play;
    }

    public boolean online() { return c.prefs.bool("lrclib", false); }
    /** 问过车主没有 */
    public boolean asked() { return c.prefs.raw("lrclib") != null; }

    public synchronized void online(boolean on) {
        c.prefs.set("lrclib", on);
        c.box.step("歌词", on ? "打开联网找歌词" : "关掉联网找歌词");
        if (on && !key.isEmpty() && c.live.get("lyrics") == null) seek("");
    }

    /** 任何线程可调用。同一首歌反复来没关系 */
    public synchronized void now(Now n) {
        long up = c.pf.up();
        String t = n.title.trim(), a = n.artist.trim();
        if (t.isEmpty()) { none("没有在播放"); return; }
        // 有的播放器把正在唱的这一句塞进歌名里：编号没变、歌名变了
        boolean same = !n.id.isEmpty() && n.id.equals(id) && !title.isEmpty() && Math.abs(n.dur - dur) < 1500;
        if (same && !t.equals(title)) { c.live.text("lyric", t, up); t = title; a = artist; }
        String k = t + "\n" + a;
        boolean fresh = !k.equals(key);
        if (fresh) {
            after = !key.isEmpty();
            key = k;
            id = n.id;
            title = t;
            artist = a;
            album = n.album.trim();
            changed = up;
            told = 0;
            for (String x : new String[]{"lyrics", "lyric", "mPos", "mDur"}) c.live.drop(x);
            c.feedText(Sig.TITLE, t, SRC, 5);
            c.feedText(Sig.ARTIST, a, SRC, 5);
        }
        if (n.dur > 0 && n.dur < 24 * 3600 * 1000L && (n.dur != dur || fresh)) c.live.put("mDur", n.dur, up);
        dur = n.dur;
        if (n.play != play || fresh) told = 0;
        play = n.play;
        c.live.put("mPlay", play ? 1 : 0, up);
        if (n.pos >= 0 && up - told >= STEP) {
            // 换歌以后位置还是上一首的，先从头算
            boolean stale = after && n.age > up - changed + 1500;
            double p = stale ? up - changed : n.pos + (n.play ? n.age * (double) n.speed : 0);
            if (n.dur > 0) p = Math.min(p, n.dur);
            c.live.put("mPos", Math.max(0, p), up);
            told = stale ? 0 : up;
        }
        c.source(SRC, play ? "正在播放" : "暂停了");
        if (fresh) seek(n.words);
        else if (!n.words.isEmpty() && c.live.get("lyrics") == null) mine(n.words);
    }

    /** 播放器说位置变了（拖了进度条），下一次马上报 */
    public synchronized void moved() { told = 0; }

    public synchronized void none(String why) {
        if (!key.isEmpty()) {
            key = id = title = artist = album = "";
            for (String x : new String[]{"lyrics", "lyric", "mPos", "mDur", "mPlay", "mPic"}) c.live.drop(x);
            c.dropSource(SRC);
            pic = null;
            art.delete();
        }
        c.source(SRC, why);
    }

    // ------------------------------------------------------------ 封面

    /** 封面，JPEG。没有就传 null */
    public synchronized void cover(byte[] jpeg) {
        if (jpeg == null || key.isEmpty()) { if (pic != null) { pic = null; art.delete(); c.live.drop("mPic"); } return; }
        if (java.util.Arrays.equals(pic, jpeg)) return;
        pic = jpeg;
        File t = new File(art.getPath() + ".new");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(jpeg); } catch (IOException e) { return; }
        art.delete();
        if (!t.renameTo(art)) return;
        picId = Integer.toString(java.util.Arrays.hashCode(jpeg), 36).replace("-", "n");
        c.live.text("mPic", picId, c.pf.up());
    }

    public synchronized byte[] cover() { return pic; }

    // ------------------------------------------------------------ 找歌词

    private boolean mine(String words) {
        List<Object> l = Lyrics.parse(words);
        if (l == null) return false;
        c.live.json("lyrics", l, c.pf.up());
        return true;
    }

    private void seek(String words) {
        if (mine(words)) return;
        final String k = key, t = title, a = artist, b = album;
        final long d = dur;
        if (look != null) look.interrupt();
        look = new Thread("cockpit-lyrics") {
            @Override public void run() {
                try {
                    // 连着切歌时不要每一首都去找
                    Thread.sleep(700);
                    List<Object> l = find(t, a, b, d);
                    synchronized (Song.this) { if (l != null && k.equals(key)) c.live.json("lyrics", l, c.pf.up()); }
                } catch (InterruptedException e) {
                    // 换歌了
                } catch (RuntimeException e) { c.box.crash("歌词", e); }
            }
        };
        look.setDaemon(true);
        look.start();
    }

    private List<Object> find(String t, String a, String b, long d) throws InterruptedException {
        List<Object> l = file(t, a);
        if (l != null) return l;
        File f = new File(kept, name(t + "\n" + a + "\n" + d / 5000) + ".lrc");
        if (f.isFile() && (f.length() > 0 || c.pf.wall() - f.lastModified() < AGAIN)) return f.length() == 0 ? null : Lyrics.parse(read(f));
        synchronized (this) {
            // 又开了新的一轮，这一轮就不去问了
            if (look != Thread.currentThread()) throw new InterruptedException();
            if (!online() || c.pf.up() < waitUntil) return null;
        }
        try {
            String got = ask(t, a, b, d);
            save(f, got);
            c.box.info("歌词", got.isEmpty() ? "网上没有这首歌的歌词" : "网上找到了歌词");
            return Lyrics.parse(got);
        } catch (IOException e) {
            c.box.info("歌词", "联网找歌词没有成功：" + e.getMessage());
            return null;
        }
    }

    /** 车主自己放的：手机传来的文件夹、下载目录里，“歌手 - 歌名.lrc”或者“歌名.lrc” */
    private List<Object> file(String t, String a) {
        String one = norm(t), two = norm(first(a) + t), three = norm(t + first(a));
        for (File dir : new File[]{c.pf.inbox(), c.pf.shared(), c.pf.shared() == null ? null : new File(c.pf.shared(), "lyrics"), c.pf.shared() == null ? null : new File(c.pf.shared(), "歌词")}) {
            String[] all = dir == null ? null : dir.list();
            if (all == null) continue;
            String only = null;
            for (String s : all) {
                if (!s.toLowerCase(java.util.Locale.ROOT).endsWith(".lrc")) continue;
                String n = norm(s.substring(0, s.length() - 4));
                if (n.equals(two) || n.equals(three)) { only = s; break; }
                if (n.equals(one)) only = s;
            }
            List<Object> l = only == null ? null : Lyrics.parse(read(new File(dir, only)));
            if (l != null) return l;
        }
        return null;
    }

    private static String first(String a) { return Lyrics.first(a); }
    private static String norm(String s) { return Lyrics.plain(s).toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s\\p{Punct}，。、；：！？（）【】《》“”‘’·—–～]+", ""); }

    /** 中文的歌词文件不少是 GBK 的 */
    private static String read(File f) {
        if (f.length() > 300000) return "";
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] b;
            try { b = all(in, 300000); } finally { in.close(); }
            try { return Charset.forName("UTF-8").newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString(); }
            catch (CharacterCodingException e) { return new String(b, "GB18030"); }
        } catch (IOException e) { return ""; }
    }

    private void save(File f, String s) {
        if (!kept.isDirectory() && !kept.mkdirs()) return;
        File[] old = kept.listFiles();
        // 最多留四百首，满了就全清掉重来
        if (old != null && old.length > 400) for (File x : old) x.delete();
        try {
            FileOutputStream o = new FileOutputStream(f);
            try { o.write(s.getBytes("UTF-8")); } finally { o.close(); }
        } catch (IOException e) { c.box.info("歌词", "没有存下：" + e.getMessage()); }
    }

    private static byte[] all(InputStream in, int max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > max) throw new IOException("内容太长"); }
        return o.toByteArray();
    }

    private static String name(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 10; i++) b.append(String.format("%02x", h[i] & 255));
            return b.toString();
        } catch (java.security.GeneralSecurityException e) { return Integer.toHexString(s.hashCode()); }
        catch (IOException e) { return Integer.toHexString(s.hashCode()); }
    }

    /** 到 LRCLIB 找。没有返回空串 */
    private String ask(String t, String a, String b, long d) throws IOException, InterruptedException {
        Object r = d > 0 && !a.isEmpty() ? get("/get?track_name=" + enc(t) + "&artist_name=" + enc(a) + (b.isEmpty() ? "" : "&album_name=" + enc(b)) + "&duration=" + Math.round(d / 1000.0)) : null;
        String s = r == null ? "" : words(r, d);
        if (!s.isEmpty()) return s;
        if (Thread.interrupted()) throw new InterruptedException();
        r = get("/search?track_name=" + enc(Lyrics.plain(t)) + (a.isEmpty() ? "" : "&artist_name=" + enc(first(a))));
        for (Object o : r == null ? Collections.emptyList() : Json.arr(r)) if (!(s = words(o, d)).isEmpty()) return s;
        return "";
    }

    /** 时长差三秒以上的，多半是另一个版本 */
    private static String words(Object o, long d) {
        Map<String, Object> m = Json.obj(o);
        double sec = Json.num(m, "duration", 0);
        if (d > 0 && sec > 0 && Math.abs(sec - d / 1000.0) > 3) return "";
        String s = Json.str(m, "syncedLyrics", "");
        return Lyrics.parse(s) == null ? "" : s;
    }

    private static String enc(String s) throws IOException { return URLEncoder.encode(s.length() > 80 ? s.substring(0, 80) : s, "UTF-8"); }

    private Object get(String q) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(site + q).openConnection();
        try {
            h.setConnectTimeout(6000);
            h.setReadTimeout(8000);
            h.setUseCaches(false);
            h.setRequestProperty("User-Agent", "car-lyrics/1.0");
            h.setRequestProperty("Accept", "application/json");
            int code = h.getResponseCode();
            if (code == 404) return null;
            if (code == 429 || code == 503) {
                long sec = 60;
                try { sec = Long.parseLong(String.valueOf(h.getHeaderField("Retry-After"))); } catch (NumberFormatException e) { /* 没说多久 */ }
                waitUntil = c.pf.up() + Math.max(30, Math.min(900, sec)) * 1000;
                throw new IOException("那边让等一会儿");
            }
            if (code != 200) throw new IOException("那边回了 " + code);
            return Json.parse(new String(all(h.getInputStream(), 2 << 20), "UTF-8"));
        } catch (Json.ParseError e) { throw new IOException("回答看不懂"); }
        finally { h.disconnect(); }
    }
}
