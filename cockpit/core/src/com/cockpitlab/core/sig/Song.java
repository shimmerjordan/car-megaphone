package com.cockpitlab.core.sig;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.car.SongLine;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 正在放的歌。平台把播放器的状态交进来；播放器没报、报的数不对，就听仪表日志的（{@link Heard}）。
 * 这里找歌词：播放器自己给的 → 存好的 .lrc 文件 → 找过的 → 联网找。
 * 联网要车主打开“联网找歌词”，会把歌名、歌手发给 {@link #nets} 里的网站，一处一处问，找到就停；lrclib.net 还要时长。
 * 歌名写进日志：找不到的时候，要知道问的是什么。
 */
public final class Song {
    public static final String SRC = "音乐";
    /** 没找到的隔多久再问；位置最多隔多久报一次；没有这么短的歌，时长比它还小的是拿秒报的 */
    private static final long AGAIN = 7 * 24 * 3600 * 1000L, STEP = 4000, SHORT = 20000;

    /** 到哪几处找，排在前面的先问：先是问得准的，再是别处。播放器自己那一家提到最前 */
    public final List<Site> nets;
    private final Site open;
    private final Cockpit c;
    private final File kept, art;
    private final Set<String> players = new HashSet<String>();
    private String key = "", id = "", title = "", artist = "", album = "", player = "";
    /** 总长，播放器自己说的总长，上次报的位置和什么时候报的，什么时候换的歌 */
    private long dur, given, told, changed;
    private double toldAt;
    /** after：前面还放过别的歌 */
    private boolean play, after;
    private final Heard heard = new Heard();
    /** own：播放器报着歌。dash：现在显示的是仪表日志里的 */
    private boolean own, dash;
    /** 播放器为什么没报。车主没让看播放器的话，ask 是去打开那个设置 */
    private String why = "没有在放歌";
    private Runnable ask;
    private Thread look;
    /** 上次到网上找的是什么、找到没有，给人看的 */
    private String last = "";
    private byte[] pic;
    private String picId = "";

    public Song(Cockpit c, File dir) {
        this.c = c;
        open = new Lrclib(c.pf);
        nets = Collections.unmodifiableList(Arrays.asList(new QqMusic(c.pf), open, new Netease(c.pf)));
        kept = new File(dir, "lyrics");
        art = coverFile(dir);
    }

    /** 画面在别的进程里，封面要存成文件它才拿得到 */
    public static File coverFile(File dir) { return new File(dir, "cover.jpg"); }

    /** 播放器报的一份状况 */
    public static final class Now {
        /** 播放器给这首歌的编号，没有就空着 */
        public String id = "", title = "", artist = "", album = "", words = "";
        /** 哪个播放器，给了哪几样。keys 只用来记日志 */
        public String player = "", keys = "";
        /** 毫秒，有的播放器报的是秒；pos 小于 0 表示不知道 */
        public long dur, pos = -1;
        /** pos 是多久以前测的，小于 0 是不知道 */
        public long age;
        public float speed = 1;
        public boolean play;
    }

    public boolean online() { return c.prefs.bool("lrclib", false); }
    /** 问过车主没有。从前只说了会问 lrclib.net，答应过那一次的再问一次，这之前只问它 */
    public boolean asked() { return c.prefs.raw("lrclib") != null && (!online() || c.prefs.raw("lyricSites") != null); }
    private boolean every() { return c.prefs.bool("lyricSites", false); }
    public synchronized String last() { return last; }

    /** 会问哪几处，写在开关旁边 */
    public String at() {
        StringBuilder b = new StringBuilder();
        for (Site s : nets) if (!online() || every() || s == open) b.append(b.length() == 0 ? "" : "、").append(s.name);
        return b.toString();
    }

    /** every 是几处都问，不然只问 lrclib.net */
    public synchronized void online(boolean on, boolean every) {
        c.prefs.set("lrclib", on, "lyricSites", on ? every : null);
        c.box.step("歌词", on ? "打开联网找歌词" : "关掉联网找歌词");
        hush();
        if (on && !key.isEmpty() && c.live.get("lyrics") == null) seek("");
    }

    /** 播放器报的。任何线程可调用。同一首歌反复来没关系 */
    public synchronized void now(Now n) {
        if (n.title.trim().isEmpty()) { none("没有在播放"); return; }
        own = true;
        dash = false;
        show(n);
        c.source(SRC, play ? "正在播放" : "暂停了");
    }

    /** 播放器没有报歌，why 是为什么 */
    public synchronized void none(String why) {
        this.why = why;
        ask = null;
        own = false;
        listen();
    }

    /** 车主没允许“读取通知”，看不到播放器。go 去打开那个设置 */
    public synchronized void shut(Runnable go) {
        ask = go;
        own = false;
        listen();
    }

    /** 仪表日志里的一行。播放器报着歌的时候只拿来核对 */
    synchronized void heard(SongLine.Said x, long at, boolean old) {
        heard.line(x, at, old);
        if (!own && !old) listen();
    }

    synchronized void heardAgain() { heard.again(); }

    /** 每秒来一次：日志断了、停了很久的收掉 */
    public synchronized void tick() { if (dash) listen(); }

    /** 播放器没报歌：仪表日志里有就显示它，没有就收掉 */
    private void listen() {
        Now n = heard.now(c.pf.up());
        dash = n != null;
        if (!dash || n.title.isEmpty()) clear();
        else {
            if (!key.equals(n.title + "\n" + n.artist)) cover(null);
            show(n);
        }
        String s = !dash ? ask == null ? why : "要允许“读取通知”，不然只读得到自带播放器的歌名" : n.title.isEmpty() ? "正在播放，换一首就有歌名" : n.play ? "正在播放" : "暂停了";
        if (ask == null) c.source(SRC, s); else c.source(SRC, dash ? s + "。封面和切歌要允许“读取通知”" : s, "去允许", ask);
    }

    private void show(Now n) {
        long up = c.pf.up();
        String t = n.title.trim(), a = n.artist.trim();
        boolean sec = n.dur > 0 && n.dur < SHORT;
        // 时长拿秒报的，位置多半也是；比时长还大就是毫秒
        long all = sec ? n.dur * 1000 : n.dur, pos = sec && n.pos <= n.dur ? n.pos * 1000 : n.pos;
        // 有的播放器把正在唱的这一句塞进歌名里：编号没变、歌名变了
        boolean same = !n.id.isEmpty() && n.id.equals(id) && !title.isEmpty() && Math.abs(all - given) < 1500;
        given = all;
        if (same && !t.equals(title)) { c.live.text("lyric", t, up); t = title; a = artist; }
        String k = t + "\n" + a;
        boolean fresh = !k.equals(key);
        if (fresh) {
            after = !key.isEmpty();
            key = k;
            id = n.id;
            player = n.player;
            title = t;
            artist = a;
            album = n.album.trim();
            changed = up;
            told = 0;
            for (String x : new String[]{"lyrics", "lyric", "mPos", "mDur"}) c.live.drop(x);
            c.feedText(Sig.TITLE, t, SRC, 5);
            c.feedText(Sig.ARTIST, a, SRC, 5);
        }
        meet(n, up);
        double p = pos < 0 ? -1 : pos + (n.play ? Math.max(0, n.age) * (double) n.speed : 0);
        // 刚换歌，位置还是上一首的，或者说已经放到头了：先从头算
        boolean stale = after && pos >= 0 && (n.age > up - changed + 1500 || all > 0 && pos >= all && up - changed < 3000);
        if (stale) p = up - changed;
        Now h = own ? heard.now(up) : null;
        if (h != null && !h.title.isEmpty() && new Tune(h.title, h.artist, "").fits(new Tune(t, a, n.album)) > Tune.OTHER) {
            double q = h.pos < 0 ? -1 : h.pos + (h.play ? h.age : 0);
            if (q >= 0 && !n.player.isEmpty() && players.add(n.player + " 仪表"))
                c.box.info("歌词", "仪表日志也说了这一首：时长 " + h.dur + "，位置 " + Math.round(q) + "；" + n.player + " 说时长 " + n.dur + "，位置 " + Math.round(p));
            if (h.dur > 0 && Math.abs(h.dur - all) > 1500) all = h.dur;
            // 差得多，日志的这一行又比播放器报的新，就是播放器没有更新
            if (q >= 0 && h.play == n.play && (p < 0 || stale || n.play && (n.age < 0 || n.age > h.age) && Math.abs(q - p) > 3000)) { p = q; stale = false; }
        }
        if (all > 0 && all < 24 * 3600 * 1000L && (all != dur || fresh)) c.live.put("mDur", all, up);
        dur = all;
        if (n.play != play || fresh) told = 0;
        play = n.play;
        c.live.put("mPlay", play ? 1 : 0, up);
        if (all > 0) p = Math.min(p, all);
        // 画面自己往下走，隔一会儿对一次；差出一秒马上对
        if (p >= 0 && (up - told >= STEP || Math.abs(p - toldAt - (play ? up - told : 0)) > 1000)) {
            c.live.put("mPos", p, up);
            told = stale ? 0 : up;
            toldAt = p;
        }
        if (fresh) seek(n.words);
        else if (!n.words.isEmpty() && c.live.get("lyrics") == null) mine(n.words);
    }

    /** 每个播放器记一次它给了什么：时长用的是秒还是毫秒、带没带歌词，各家不一样。刚开头的位置是 0，看不出来，等一会儿 */
    private void meet(Now n, long up) {
        if (n.player.isEmpty() || n.pos == 0 && up - changed < 5000 || !players.add(n.player)) return;
        c.box.info("歌词", "播放器 " + n.player + "：给了 " + n.keys + "；时长 " + n.dur + "，位置 " + n.pos + "，" + (n.words.isEmpty() ? "没有带歌词" : "带着歌词"));
    }

    /** 播放器说位置变了（拖了进度条），下一次马上报 */
    public synchronized void moved() { told = 0; }

    private void clear() {
        if (key.isEmpty()) return;
        key = id = title = artist = album = "";
        for (String x : new String[]{"lyrics", "lyric", "mPos", "mDur", "mPlay", "mPic"}) c.live.drop(x);
        c.dropSource(SRC);
        pic = null;
        art.delete();
    }

    // ------------------------------------------------------------ 封面

    /** 封面，JPEG。没有就传 null */
    public synchronized void cover(byte[] jpeg) {
        if (jpeg == null || key.isEmpty()) { if (pic != null) { pic = null; art.delete(); c.live.drop("mPic"); } return; }
        if (Arrays.equals(pic, jpeg)) return;
        pic = jpeg;
        File t = new File(art.getPath() + ".new");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(jpeg); } catch (IOException e) { return; }
        art.delete();
        if (!t.renameTo(art)) return;
        picId = Integer.toString(Arrays.hashCode(jpeg), 36).replace("-", "n");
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

    /** 正在找的不找了 */
    private void hush() {
        if (look != null) look.interrupt();
        look = null;
        last = "";
    }

    private void seek(String words) {
        hush();
        if (mine(words)) { c.box.info("歌词", line(title, artist, dur) + "播放器带着歌词"); return; }
        final String k = key, t = title, a = artist;
        if (online()) last = "正在找：" + what(new Tune(t, a, album), dur);
        look = new Thread("cockpit-lyrics") {
            @Override public void run() {
                try {
                    // 连着切歌时不要每一首都去找；时长也常常比歌名晚到一点
                    Thread.sleep(Math.min(700, open.gap));
                    String b, p;
                    long d;
                    synchronized (Song.this) { b = album; d = dur; p = player; }
                    List<Object> l = find(t, a, b, d, p);
                    synchronized (Song.this) { if (l != null && k.equals(key)) c.live.json("lyrics", l, c.pf.up()); }
                } catch (InterruptedException e) {
                    // 换歌了
                } catch (RuntimeException e) { c.box.crash("歌词", e); }
            }
        };
        look.setDaemon(true);
        look.start();
    }

    /** 先问谁 */
    private List<Site> order(String player) {
        List<Site> l = new ArrayList<Site>(every() ? nets : Collections.singletonList(open));
        for (Site s : nets) if (s.owns(player) && l.remove(s)) l.add(0, s);
        return l;
    }

    private List<Object> find(String t, String a, String b, long d, String by) throws InterruptedException {
        Tune q = new Tune(t, a, b);
        List<Object> l = file(q);
        if (l != null) { say("", line(t, a, d) + "车机里有歌词文件"); return l; }
        File f = new File(kept, name(t + "\n" + a + "\n" + d / 5000) + ".lrc");
        String was = f.isFile() ? read(f) : "", what = what(q, d), line = line(t, a, d);
        l = Lyrics.parse(was);
        if (!online()) { say("", null); return l; }
        if (l != null) { say("找到了：" + what, line + "以前找到过"); return l; }
        // 没找到的也存一份，写着是哪个版本找的。换了版本，找法可能改过，重新问；从前存的是空文件，也不算。只问过一处的另写一种，别处能问了就再找
        String none = c.pf.version() + (every() ? "" : " " + open.name), pure = none + " " + Site.PURE;
        if ((was.equals(none) || was.equals(pure)) && c.pf.wall() - f.lastModified() < AGAIN) { say(was.equals(pure) ? pure(what) : "没找到：" + what, line + "没有，七天内找过"); return null; }
        if (!q.name.equals(t)) line += "按“" + what(q, 0) + "”找，";
        StringBuilder how = new StringBuilder();
        String got = "", from = "", bad = "";
        boolean some = false;
        for (Site s : order(by)) {
            how.append(how.length() == 0 ? "" : "。").append(s.name).append("：");
            try {
                got = s.find(q, d, how);
                some = true;
                from = s.name;
                if (!got.isEmpty()) break;
            } catch (IOException e) {
                if (bad.isEmpty()) bad = e.getMessage();
                how.append(how.charAt(how.length() - 1) == '：' ? "" : "；").append(e.getMessage()).append(e.getCause() == null ? "" : "，" + e.getCause());
            }
        }
        l = Lyrics.parse(got);
        boolean still = got.equals(Site.PURE);
        // 有一处没问成的不记，下回放到这首再问
        if (l != null || still || bad.isEmpty()) save(f, l != null ? got : still ? pure : none);
        say(l != null ? "找到了：" + what + "，" + from : still ? pure(what) : some ? "没找到：" + what : "没问成：" + what + "，" + bad, line + (l != null ? "找到了。" : "没有。") + how);
        return l;
    }

    private static String pure(String what) { return "没有歌词：" + what + "，是" + Site.PURE; }

    /** 拿去问的是什么 */
    private static String what(Tune q, long d) { return q.name + (q.singer.isEmpty() ? "" : " / " + q.singer) + length(d); }

    /** 日志里一首一行，开头写播放器给的是什么 */
    private static String line(String t, String a, long d) { return t + " / " + (a.isEmpty() ? "没写歌手" : a) + (d <= 0 ? "（没写时长）" : length(d)) + "："; }

    private static String length(long d) { long s = Math.round(d / 1000.0); return d <= 0 ? "" : String.format(Locale.ROOT, "（%d:%02d）", s / 60, s % 60); }

    /** 这一首找完了：见人的一句，日志里的一行。又开了新的一轮，这一轮就不说了 */
    private synchronized void say(String s, String log) throws InterruptedException {
        if (look != Thread.currentThread()) throw new InterruptedException();
        last = s;
        if (log != null) c.box.info("歌词", log);
    }

    /** 车主自己放的：手机传来的文件夹、下载目录里，“歌手 - 歌名.lrc”或者“歌名.lrc” */
    private List<Object> file(Tune q) {
        for (File dir : new File[]{c.pf.inbox(), c.pf.shared(), c.pf.shared() == null ? null : new File(c.pf.shared(), "lyrics"), c.pf.shared() == null ? null : new File(c.pf.shared(), "歌词")}) {
            String[] all = dir == null ? null : dir.list();
            if (all == null) continue;
            String one = null;
            int best = Tune.OTHER;
            for (String s : all) {
                if (!s.toLowerCase(Locale.ROOT).endsWith(".lrc")) continue;
                int k = q.fits(new Tune(s.substring(0, s.length() - 4), "", ""));
                if (k > best) { best = k; one = s; }
            }
            List<Object> l = one == null ? null : Lyrics.parse(read(new File(dir, one)));
            if (l != null) return l;
        }
        return null;
    }

    /** 中文的歌词文件不少是 GBK 的 */
    private static String read(File f) {
        if (f.length() > 300000) return "";
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] b;
            try { b = Site.all(in, 300000); } finally { in.close(); }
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

    private static String name(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 10; i++) b.append(String.format("%02x", h[i] & 255));
            return b.toString();
        } catch (java.security.GeneralSecurityException e) { return Integer.toHexString(s.hashCode()); }
        catch (IOException e) { return Integer.toHexString(s.hashCode()); }
    }
}
