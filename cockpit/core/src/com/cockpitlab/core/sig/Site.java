package com.cockpitlab.core.sig;

import com.cockpitlab.core.Platform;
import com.cockpitlab.core.json.Json;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * 能按歌名找歌词的一个网站。怎么问、回答怎么读，各写各的；隔多久问一次、被叫停了等多久，都在这里。
 * 只用不登录、不要密钥就肯回答的接口，也不装成它自己的网页。哪天不让问了，歇一阵，到别处找。
 */
public abstract class Site {
    /** 找到了这首，说是纯音乐。别处不用再问 */
    static final String PURE = "纯音乐";

    public final String name;
    /** 测试时指向电脑上的假网站 */
    public volatile String site;
    /** 两次请求之间至少隔多少毫秒，问得太快那边会叫停 */
    public volatile long gap;
    /** 播放器的包名里有这几个字，放的就是它家的歌 */
    private final String own;
    private final Platform pf;
    private volatile long waitUntil;
    private String why = "";
    private long asked = Long.MIN_VALUE / 2;

    Site(Platform pf, String name, String site, long gap, String own) {
        this.pf = pf;
        this.name = name;
        this.site = site;
        this.gap = gap;
        this.own = own;
    }

    /** 没问成，为什么。能直接给人看 */
    static final class Said extends IOException { Said(String s, Throwable e) { super(s, e); } }

    boolean owns(String player) { return player.contains(own); }

    /** 找一首，只在找歌词的线程上叫。没有合适的返回空串；how 里写下每一步拿到几条、为什么不要 */
    final synchronized String find(Tune t, long ms, StringBuilder how) throws IOException, InterruptedException { return look(t, ms, how); }

    abstract String look(Tune t, long ms, StringBuilder how) throws IOException, InterruptedException;

    /** 回答里的每一条交给 p */
    abstract void list(Object answer, Pick p) throws IOException, InterruptedException;

    /** 按编号取歌词。找的时候就带着歌词的用不到 */
    String words(String id) throws IOException, InterruptedException { return ""; }

    /** 问一句，在回来的里面挑 */
    final String step(String as, String url, Tune t, long ms, StringBuilder how) throws IOException, InterruptedException {
        Object r = ask(url);
        Pick p = new Pick(t, ms);
        if (r != null) list(r, p);
        String s = "";
        // 歌词要另外取的，取来没有带时间的歌词，再取一条
        for (int i = 0; i < 2 && s.isEmpty(); i++) {
            Pick.One x = p.next();
            if (x == null) break;
            String w = x.words != null ? x.words : words(x.id);
            if (Lyrics.parse(w) == null) p.flat(x.sure, w); else { p.take(x); s = w; }
        }
        if (s.isEmpty() && p.pure()) s = PURE;
        how.append(how.length() == 0 || how.charAt(how.length() - 1) == '：' ? "" : "；").append(as).append(' ').append(p.all()).append(" 条").append(p).append(s.equals(PURE) ? "，说是纯音乐" : "");
        return s;
    }

    /** 有一个词沾边就给的网站：歌名加歌手问一句，没有合适的换个说法再问一句 */
    final String search(String url, Tune t, long ms, StringBuilder how) throws IOException, InterruptedException {
        String a = t.singer.isEmpty() ? t.full : t.name + " " + t.singer, b = t.words.equals(a) ? t.name : t.words, s = step("歌名加歌手", url + enc(a), t, ms, how);
        return s.isEmpty() && !b.equals(a) ? step("换个说法", url + enc(b), t, ms, how) : s;
    }

    static String enc(String s) throws IOException { return URLEncoder.encode(s, "UTF-8"); }

    /** 歇 sec 秒，这中间再来的都回这一句 */
    final Said rest(String s, long sec, Throwable e) {
        why = name + (name.charAt(name.length() - 1) < 128 ? " " : "") + s;
        waitUntil = pf.up() + sec * 1000;
        return new Said(why, e);
    }

    /** 没有这首、问法它不认，都返回 null */
    final Object ask(String url) throws IOException, InterruptedException {
        if (pf.up() < waitUntil) throw new Said(why, null);
        long wait = asked + gap - pf.up();
        if (wait > 0) Thread.sleep(wait);
        if (Thread.interrupted()) throw new InterruptedException();
        asked = pf.up();
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(6000);
            h.setReadTimeout(8000);
            h.setUseCaches(false);
            h.setRequestProperty("User-Agent", "car-lyrics/1.0");
            h.setRequestProperty("Accept", "application/json");
            int code = h.getResponseCode();
            if (code == 404 || code == 400) return null;
            if (code == 429 || code == 503) {
                long sec = 60;
                try { sec = Long.parseLong(String.valueOf(h.getHeaderField("Retry-After"))); } catch (NumberFormatException e) { /* 没说多久 */ }
                throw rest("让等一会儿再找", Math.max(30, Math.min(900, sec)), null);
            }
            if (code != 200) throw rest("不让找，回了 " + code, code < 500 ? 900 : 60, null);
            return Json.parse(new String(all(h.getInputStream(), 2 << 20), "UTF-8"));
        } catch (Json.ParseError e) { throw rest("的回答看不懂", 60, e); }
        catch (Said e) { throw e; }
        catch (IOException e) { throw rest("连不上", 60, e); }
        finally { h.disconnect(); }
    }

    static byte[] all(InputStream in, int max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > max) throw new IOException("内容太长"); }
        return o.toByteArray();
    }
}
