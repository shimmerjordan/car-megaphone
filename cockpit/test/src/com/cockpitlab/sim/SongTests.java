package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.Lyrics;
import com.cockpitlab.core.sig.Netease;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.QqMusic;
import com.cockpitlab.core.sig.Site;
import com.cockpitlab.core.sig.Song;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;

import static com.cockpitlab.sim.T.*;

/** 按歌名到网上找歌词。歌、歌手、专辑都是编的。 */
final class SongTests {
    /**
     * 一台打开了“联网找歌词”的车机，和三个假网站。都照真的来（2027-01-02 问过几句）：
     * lrclib.net 按整个词找，一串汉字就是一个词，问的每个词那一栏里都得有；繁体和简体不算一个词；一次最多二十条；时长写 0 秒回 400。
     * QQ 音乐、网易云音乐有一个词沾边就给，歌词要按编号另外取；QQ 音乐只给头四首，长短也要另外问。不让问的时候也回 200，里面的 code 不对。
     */
    static final class Desk implements AutoCloseable {
        final Sim s = UiTests.sim();
        final Cockpit c = s.app();
        final PageApi api = new PageApi(c);
        final QnxParser ears = new QnxParser(c.hub(), c.song);
        final List<String> asked = Collections.synchronizedList(new ArrayList<>());
        private final List<Map<String, Object>> has = Collections.synchronizedList(new ArrayList<>());
        /** 另外两家：问过什么，有哪些歌，code 不是 0 就是不让问 */
        final Shop qq = new Shop(), ne = new Shop();
        /** 大于 0 就说太忙 */
        volatile int busy;
        private final HttpServer web = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        Desk() throws Exception {
            web.setExecutor(Executors.newCachedThreadPool());
            web.createContext("/", x -> {
                Map<String, String> q = query(x);
                boolean search = x.getRequestURI().getPath().endsWith("/search");
                asked.add((search ? "search " : "get ") + q);
                Object a = busy > 0 ? null : search ? search(q) : get(q);
                int code = busy > 0 ? 429 : a instanceof Integer ? (Integer) a : 200;
                if (busy > 0) { busy--; x.getResponseHeaders().add("Retry-After", "40"); }
                answer(x, code, code == 200 ? a : Json.map("statusCode", code));
            });
            web.createContext("/qq/search", x -> {
                List<Object> r = new ArrayList<>();
                for (String[] m : qq.find(query(x).get("key"), 4)) r.add(Json.map("mid", m[0], "name", m[1], "singer", m[2]));
                answer(x, 200, Json.map("code", qq.code, "data", Json.map("song", Json.map("itemlist", r))));
            });
            web.createContext("/qq/words", x -> {
                Map<String, Object> r = Json.map("code", 0), q = Json.parseObj(query(x).get("data"));
                for (String k : q.keySet()) {
                    Map<String, Object> p = Json.obj(Json.obj(q.get(k)).get("param"));
                    boolean w = p.containsKey("songMID");
                    String[] m = qq.get(String.valueOf(p.get(w ? "songMID" : "song_mid")));
                    r.put(k, Json.map("code", 0, "data", w ? Json.map("crypt", 0, "lyric", Base64.getEncoder().encodeToString(m[4].getBytes(StandardCharsets.UTF_8)))
                            : Json.map("track_info", Json.map("title", m[1], "singer", names(m[2]), "album", Json.map("name", ""), "interval", Integer.parseInt(m[3])))));
                }
                qq.asked.add("取 " + q.size() / 2 + " 首");
                answer(x, 200, r);
            });
            web.createContext("/ne/search", x -> {
                List<Object> r = new ArrayList<>();
                for (String[] m : ne.find(query(x).get("s"), 10)) r.add(Json.map("name", m[1], "artists", names(m[2]), "album", Json.map("name", ""), "duration", Integer.parseInt(m[3]) * 1000 + 400, "id", Integer.parseInt(m[0])));
                answer(x, 200, ne.code == 0 ? Json.map("code", 200, "result", Json.map("songs", r)) : Json.map("code", ne.code, "msg", "操作频繁，请稍候再试"));
            });
            web.createContext("/ne/song", x -> {
                ne.asked.add("取 1 首");
                answer(x, 200, Json.map("code", 200, "lrc", Json.map("lyric", ne.get(query(x).get("id"))[4])));
            });
            web.start();
            String at = "http://127.0.0.1:" + web.getAddress().getPort();
            for (Site n : c.song.nets) {
                n.gap = 20;
                n.site = at + (n instanceof QqMusic ? "/qq/search" : n instanceof Netease ? "/ne" : "/api");
                if (n instanceof QqMusic) ((QqMusic) n).site2 = at + "/qq/words";
            }
            LiveTests.ask(api, "lrc", "on", true);
        }

        /** 网上有这一首。first 是头一句，null 是只有不带时间的 */
        void add(String title, String artist, String album, double sec, String first) {
            has.add(Json.map("trackName", title, "artistName", artist, "albumName", album, "duration", sec, "plainLyrics", "没有时间", "syncedLyrics", first == null ? null : "[00:01.00]" + first + "\n[00:05.00]第二句"));
        }

        private static List<Object> names(String s) {
            List<Object> l = new ArrayList<>();
            for (String x : s.split("/")) l.add(Json.map("name", x));
            return l;
        }

        /** 一家音乐网站 */
        static final class Shop {
            final List<String> asked = Collections.synchronizedList(new ArrayList<>());
            /** 编号、歌名、歌手、秒、歌词 */
            private final List<String[]> has = Collections.synchronizedList(new ArrayList<>());
            volatile int code;

            void add(String title, String artist, int sec, String words) { has.add(new String[]{"" + (100001 + has.size()), title, artist, "" + sec, words}); }

            List<String[]> find(String w, int most) {
                asked.add("找 " + w);
                List<String[]> l = new ArrayList<>();
                for (String[] m : new ArrayList<>(has)) for (String k : cut(w)) if (l.size() < most && (m[1] + "/" + m[2]).toLowerCase(Locale.ROOT).contains(k)) { l.add(m); break; }
                return l;
            }

            String[] get(String id) { for (String[] m : new ArrayList<>(has)) if (m[0].equals(id)) return m; throw new AssertionError("没有这个编号：" + id); }
        }

        private static void answer(HttpExchange x, int code, Object a) throws IOException {
            byte[] b = Json.write(a).getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(code, b.length);
            x.getResponseBody().write(b);
            x.close();
        }

        private static Map<String, String> query(HttpExchange x) throws IOException {
            Map<String, String> q = new LinkedHashMap<>();
            for (String p : x.getRequestURI().getRawQuery().split("&")) q.put(p.substring(0, p.indexOf('=')), URLDecoder.decode(p.substring(p.indexOf('=') + 1), "UTF-8"));
            return q;
        }

        private static List<String> cut(Object s) {
            List<String> l = new ArrayList<>();
            for (String w : String.valueOf(s).toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (!w.isEmpty()) l.add(w);
            return l;
        }

        private Object get(Map<String, String> q) {
            double d = Double.parseDouble(q.getOrDefault("duration", "1"));
            if (d < 1 || d > 3600) return 400;
            for (Map<String, Object> m : new ArrayList<>(has))
                if (cut(m.get("trackName")).equals(cut(q.get("track_name"))) && cut(m.get("artistName")).equals(cut(q.get("artist_name"))) && Math.abs(Json.num(m, "duration", 0) - d) <= 2) return m;
            return 404;
        }

        private Object search(Map<String, String> q) {
            List<Object> l = new ArrayList<>();
            for (Map<String, Object> m : new ArrayList<>(has)) {
                boolean ok = l.size() < 20 && !cut(q.getOrDefault("q", "") + " " + q.getOrDefault("track_name", "")).isEmpty();
                if (q.containsKey("q")) ok &= cut(m.get("trackName") + " " + m.get("artistName") + " " + m.get("albumName")).containsAll(cut(q.get("q")));
                if (q.containsKey("track_name")) ok &= cut(m.get("trackName")).containsAll(cut(q.get("track_name")));
                if (q.containsKey("artist_name")) ok &= cut(m.get("artistName")).containsAll(cut(q.get("artist_name")));
                if (ok) l.add(m);
            }
            return l;
        }

        /** 「设置 → 导航和音乐」里写的那一行 */
        String last() throws Exception { return String.valueOf(Json.obj(LiveTests.ask(api, "state").get("song")).get("last")); }

        static Song.Now now(String title, String artist, String album, long dur) {
            Song.Now n = new Song.Now();
            n.title = title;
            n.artist = artist;
            n.album = album;
            n.dur = dur;
            n.play = true;
            return n;
        }

        /** 现在显示的歌词，头一句。没有就是空的 */
        String words() { Object l = c.live.get("lyrics"); return l == null ? "" : String.valueOf(Json.arr(Json.arr(l).get(0)).get(1)); }

        /** 仪表日志里的一行，照实车的写，ago 是多少毫秒以前写的。歌名只在换歌的头一行里有，那一行的进度总写 0 */
        void dash(String title, String artist, int state, long all, long now, long ago) { ears.feed(media(1, title, artist, state, all, now), c.pf.up() - ago, false); }

        static String media(int type, String title, String artist, int state, long all, long now) {
            return "Nov 05 09:41:11.120                     HMI.471110..0                 slog      0  " + say(type, title, artist, state, all, now);
        }

        static String say(int type, String title, String artist, int state, long all, long now) {
            return "[multiMgr.cpp][327] MediaInfo type(" + type + ") live(2) main(" + title + ") sub(" + artist + ") id(" + (title.isEmpty() ? "" : "0123456789abcdef0123456789abcdef") + ") coversize(0) playstate(" + state + ") total(" + all + ") current(" + now + ") sourcesize(118528)";
        }

        String state() { return c.sources().get(Song.SRC).state; }

        /** 现在显示的歌名，和放到几秒了。没有就是空的 */
        String shown() { Object t = c.live.get("title"), p = c.live.get("mPos"); return (t == null ? "" : t) + (p == null ? "" : " " + Math.round(((Number) p).doubleValue() / 1000)); }

        /** 换成这一首，等到找完 */
        String play(String title, String artist, String album, long dur) throws Exception {
            return play(now(title, artist, album, dur));
        }

        String play(Song.Now n) throws Exception {
            asked.clear();
            qq.asked.clear();
            ne.asked.clear();
            c.song.none("换歌");
            c.song.now(n);
            T.await("找完“" + n.title + "”", 5000, () -> !last().startsWith("正在找"));
            return words();
        }

        /** 日志里这一组写的，最后一条 */
        String said() { String s = ""; for (var l : c.box.after(0, 2000)) if (l.tag.equals("歌词")) s = l.msg; return s; }

        File[] kept() { return new File(s.machine.dir, "app/lyrics").listFiles(); }

        @Override public void close() throws Exception { web.stop(0); s.quit(); }
    }

    /** 带时间的歌词，后面接头一句 */
    private static final String TIMED = "[00:09.00]第三句\n[00:05.00]第二句\n[00:01.00]";
    private static final String T1 = "小城灯火", A1 = "陈小雨", B1 = "旧站台";

    static void run(T.Group g) {
        g.test("找：时长和位置报的是秒，也当毫秒报的一样用", () -> {
            try (Desk d = new Desk()) {
                d.add(T1, A1, B1, 223, "灯一盏一盏亮");
                Song.Now n = Desk.now(T1, A1, "", 223);
                n.pos = 61;
                d.c.song.now(n);
                T.await("歌词", 4000, () -> !d.words().isEmpty());
                eq("get {track_name=小城灯火, artist_name=陈小雨, duration=223}", d.asked.get(0));
                eq(223000, d.c.live.get("mDur"));
                near(61000, ((Number) d.c.live.get("mPos")).doubleValue(), 1);
                // 总长是秒、位置是毫秒的也有
                n = Desk.now("另一首", A1, "", 223);
                n.pos = 61000;
                d.c.song.now(n);
                near(61000, ((Number) d.c.live.get("mPos")).doubleValue(), 1);
                n = Desk.now("再一首", A1, "", 223000);
                n.pos = 400;
                d.c.song.now(n);
                near(400, ((Number) d.c.live.get("mPos")).doubleValue(), 1);
            }
        });
        g.test("找：歌名里带着歌手、括号、版本，歌手那一栏空着或者写的是专辑", () -> {
            try (Desk d = new Desk()) {
                d.add("别的歌", A1, B1, 223, "不是这首");
                d.add(T1, A1, B1, 223, "灯一盏一盏亮");
                String[][] l = {{T1 + " - " + A1, A1}, {T1 + " - " + A1, ""}, {A1 + " - " + T1, ""}, {A1 + "-" + T1, A1}, {T1 + " - " + A1, B1}, {T1 + "（电视剧《那座城》主题曲）", A1}, {T1 + " (Live)", A1}, {T1 + "-Live", A1},
                        {T1 + " - 电视剧《那座城》片尾曲", A1}, {T1 + " DJ版", A1}, {"《" + T1 + "》", A1}, {T1 + "【伴奏】(2024 重制版)", A1}, {T1 + " feat. 阿树", A1}, {T1, B1}, {T1, ""}};
                for (String[] x : l) {
                    eq(x[0] + " / " + x[1] + "：灯一盏一盏亮", x[0] + " / " + x[1] + "：" + d.play(x[0], x[1], "", 224000));
                    yes(d.asked.size() <= 5, x[0] + " 问得太多：" + d.asked);
                }
            }
        });
        g.test("找：几个歌手怎么连都行，繁体简体、全角半角、大小写都算一样", () -> {
            try (Desk d = new Desk()) {
                d.add(T1, A1, B1, 223, "灯一盏一盏亮");
                for (String a : new String[]{"陈小雨/阿树", "陈小雨、阿树", "陈小雨&阿树", "陈小雨 & 阿树", "陈小雨,阿树", "陈小雨|阿树", "陈小雨+阿树", "陈小雨_阿树", "陈小雨 阿树", "阿树/陈小雨", "阿树 feat. 陈小雨", "陈小雨(Rain Chen)", "Rain Chen 陈小雨", "陳小雨"})
                    eq(a + "：灯一盏一盏亮", a + "：" + d.play(T1, a, "", 224000));
                d.add("後來的夢", "陳小雨", "", 200, "網上是繁體");
                eq("網上是繁體", d.play("后来的梦", A1, "", 201000));
                yes(d.asked.size() <= 5, "问得太多：" + d.asked);
                d.add("Night Light", "Rain Chen", "", 180, "英文的");
                eq("英文的", d.play("ＮＩＧＨＴ　light", "RAIN CHEN", "", 181000));
            }
        });
        g.test("找：歌名歌手都对，差八秒以内的挑最近的；歌手对不上写法，只许差三秒", () -> {
            try (Desk d = new Desk()) {
                d.add(T1, A1, "", 216, "差七秒");
                d.add(T1, A1, "", 0, "没写多长");
                d.add(T1, A1, "", 228, "差五秒");
                d.add(T1, A1, "", 300, "现场的");
                eq("差五秒", d.play(T1, A1, "", 223000));
                eq("差七秒", d.play(T1, A1, "", 212000));
                eq("现场的", d.play(T1, A1, "", 299000));
                eq("没写多长", d.play(T1, A1, "", 260000));
                d.add("晚风小站", "Rain Chen", "", 200, "只有歌名对");
                eq("只有歌名对", d.play("晚风小站", A1, "", 202000));
                eq("只有歌名对", d.play("晚风小站", "", "", 198000));
                eq("", d.play("晚风小站", A1, "", 205000));
                // 不知道多长，只有歌名对的不敢要
                eq("", d.play("晚风小站", "", "", 0));
                eq("差七秒", d.play(T1, A1, "", 0));
            }
        });
        g.test("找：别人唱的同名歌、名字不一样的、没有时间轴的都不要", () -> {
            try (Desk d = new Desk()) {
                d.add(T1, "李大河", "", 223, "别人的同名歌");
                d.add("夜里", A1, T1, 223, "专辑叫这个名字");
                d.add(T1 + " 第二章", A1, "", 223, "续篇");
                d.add(T1, A1, "", 223, null);
                eq("", d.play(T1, A1, "", 223000));
                String s = d.said();
                yes(s.contains(T1 + " / " + A1 + "（3:43）") && s.contains("没有") && s.contains("没有时间轴 1") && s.contains("歌名不同 2") && s.contains("歌手不同 1") && s.contains("李大河"), s);
                eq("没找到：小城灯火 / 陈小雨（3:43）", d.last());
            }
        });
        g.test("找：以前记成“没有”的不算数；这一版没找到的，七天里不再问", () -> {
            try (Desk d = new Desk()) {
                eq("", d.play(T1, A1, "", 223000));
                yes(d.asked.size() > 1, "没有去问");
                eq("", d.play(T1, A1, "", 223000));
                eq(0, d.asked.size());
                eq("没找到：小城灯火 / 陈小雨（3:43）", d.last());
                d.add(T1, A1, "", 223, "后来有了");
                eq(1, d.kept().length);
                // 从前的“没有”是个空文件
                Files.write(d.kept()[0].toPath(), new byte[0]);
                eq("后来有了", d.play(T1, A1, "", 223000));
                eq("后来有了", d.play(T1, A1, "", 223000));
                eq(0, d.asked.size());
                // 别的版本记的“没有”也不算：找法可能改过
                eq("", d.play("晚风小站", A1, "", 223000));
                d.add("晚风小站", A1, "", 223, "新版找得到");
                for (File f : d.kept()) if (!Files.readString(f.toPath()).contains("[")) Files.writeString(f.toPath(), "0.0.1");
                eq("新版找得到", d.play("晚风小站", A1, "", 223000));
                for (File f : d.kept()) if (Files.readString(f.toPath()).contains("新版")) yes(f.delete(), "删不掉");
            }
        });
        g.test("找：那边说太忙就等着，不记成没有；连着切歌只找最后一首", () -> {
            try (Desk d = new Desk()) {
                d.add(T1, A1, "", 223, "灯一盏一盏亮");
                d.busy = 1;
                eq("", d.play(T1, A1, "", 223000));
                eq(1, d.asked.size());
                eq("没找到：小城灯火 / 陈小雨（3:43）", d.last());
                yes(d.said().contains("lrclib.net 让等一会儿再找"), d.said());
                eq("", d.play("晚风小站", A1, "", 223000));
                eq(0, d.asked.size());
                yes(d.kept() == null || d.kept().length == 0, "记成没有了");
            }
            try (Desk d = new Desk()) {
                for (Site n : d.c.song.nets) n.gap = 400;
                for (String x : new String[]{"甲", "乙", "丙", T1}) { d.c.song.now(Desk.now(x, A1, "", 223000)); Thread.sleep(50); }
                T.await("找完", 5000, () -> d.last().startsWith("没找到"));
                for (String x : new ArrayList<>(d.asked)) yes(x.contains("小城"), "切过去的也问了：" + d.asked);
            }
        });
        g.test("找：日志一首一行，写着问到第几步、拿到几条；设置页写着找的是什么", () -> {
            try (Desk d = new Desk()) {
                eq("", d.last());
                d.add(T1, A1, B1, 220, "灯一盏一盏亮");
                long from = d.c.box.lastSeq();
                eq("灯一盏一盏亮", d.play(T1 + " - " + A1, B1, "", 223000));
                List<String> l = new ArrayList<>();
                for (var x : d.c.box.after(from, 500)) if (x.tag.equals("歌词")) l.add(x.msg);
                eq(1, l.size());
                yes(l.get(0).startsWith("小城灯火 - 陈小雨 / 旧站台（3:43）") && l.get(0).contains("找到了") && l.get(0).contains("差 3 秒") && l.get(0).contains("1 条"), l.get(0));
                eq("找到了：小城灯火 / 旧站台（3:43），lrclib.net", d.last());
                LiveTests.ask(d.api, "lrc", "on", false);
                eq("", d.last());
            }
        });
        g.test("找：先问 QQ 音乐，找到了别处就不问；它没有的问 lrclib.net，最后问网易云音乐", () -> {
            try (Desk d = new Desk()) {
                d.qq.add("别的歌", A1, 223, TIMED + "不是这首");
                d.qq.add(T1, "李大河", 223, TIMED + "别人唱的");
                d.qq.add(T1, A1 + "/阿树", 260, TIMED + "现场的");
                d.qq.add(T1, A1 + "/阿树", 224, TIMED + "从 QQ 音乐来");
                eq("从 QQ 音乐来", d.play(T1, A1, "", 223000));
                eq(Arrays.asList("找 小城灯火 陈小雨", "取 4 首"), d.qq.asked);
                eq(0, d.asked.size() + d.ne.asked.size());
                eq("找到了：小城灯火 / 陈小雨（3:43），QQ 音乐", d.last());
                yes(d.said().contains("找到了。QQ 音乐：") && d.said().contains("4 条"), d.said());
                d.add("晚风小站", A1, "", 223, "从 lrclib 来");
                eq("从 lrclib 来", d.play("晚风小站", A1, "", 223000));
                eq(0, d.ne.asked.size());
                d.ne.add("第三首", A1, 223, TIMED + "从网易云来");
                eq("从网易云来", d.play("第三首", A1, "", 223000));
                yes(d.qq.asked.size() > 0 && d.asked.size() > 0, "没有按先后问");
                // 找过的不再问
                eq("从网易云来", d.play("第三首", A1, "", 223000));
                eq(0, d.asked.size() + d.qq.asked.size() + d.ne.asked.size());
            }
        });
        g.test("找：用网易云音乐放的，先问网易云音乐", () -> {
            try (Desk d = new Desk()) {
                d.qq.add(T1, A1, 223, TIMED + "从 QQ 音乐来");
                d.ne.add(T1, A1, 223, TIMED + "从网易云来");
                Song.Now n = Desk.now(T1, A1, "", 223000);
                n.player = "com.netease.cloudmusic.iot";
                eq("从网易云来", d.play(n));
                eq(0, d.qq.asked.size());
            }
        });
        g.test("找：挑中的没有带时间的歌词，再看一条；都说是纯音乐，别处就不问了", () -> {
            try (Desk d = new Desk()) {
                for (Desk.Shop x : Arrays.asList(d.ne, d.qq)) {
                    x.add(T1, A1, 223, "没有时间\n第二句");
                    x.add(T1, A1, 225, TIMED + "另一张专辑里的");
                    eq("另一张专辑里的", d.play(T1, A1, "", 223000));
                    for (File f : d.kept()) yes(f.delete(), "删不掉");
                }
                d.qq.add("月下独奏", A1, 180, "[00:00:00]此歌曲为没有填词的纯音乐，请您欣赏");
                eq("", d.play("月下独奏", A1, "", 180000));
                eq(0, d.asked.size() + d.ne.asked.size());
                eq("没有歌词：月下独奏 / 陈小雨（3:00），是纯音乐", d.last());
                eq("", d.play("月下独奏", A1, "", 180000));
                eq(0, d.qq.asked.size());
                eq("没有歌词：月下独奏 / 陈小雨（3:00），是纯音乐", d.last());
            }
        });
        g.test("找：有一处不让问、连不上，就换下一处，歇一阵再去；没问全的不记成没有", () -> {
            try (Desk d = new Desk()) {
                d.qq.code = 500003;
                d.ne.code = 405;
                eq("", d.play(T1, A1, "", 223000));
                eq(1, d.qq.asked.size());
                eq(1, d.ne.asked.size());
                eq("没找到：小城灯火 / 陈小雨（3:43）", d.last());
                yes(d.said().contains("QQ 音乐") && d.said().contains("500003") && d.said().contains("网易云音乐") && d.said().contains("让等"), d.said());
                yes(d.kept() == null || d.kept().length == 0, "记成没有了");
                d.qq.code = d.ne.code = 0;
                eq("", d.play("晚风小站", A1, "", 223000));
                eq(0, d.qq.asked.size() + d.ne.asked.size());
                yes(d.asked.size() > 0, "lrclib.net 也没问");
            }
            try (Desk d = new Desk()) {
                for (Site n : d.c.song.nets) { n.site = "http://127.0.0.1:9/"; if (n instanceof QqMusic) ((QqMusic) n).site2 = n.site; }
                eq("", d.play(T1, A1, "", 223000));
                eq("没问成：小城灯火 / 陈小雨（3:43），QQ 音乐连不上", d.last());
                yes(d.said().contains("lrclib.net 连不上") && d.said().contains("网易云音乐连不上"), d.said());
            }
        });
        g.test("找：从前只答应过问 lrclib.net 的，别处不问，再问车主一次", () -> {
            try (Desk d = new Desk()) {
                d.qq.add(T1, A1, 223, TIMED + "从 QQ 音乐来");
                d.c.prefs.set("lyricSites", null);
                eq(false, Json.obj(LiveTests.ask(d.api, "state").get("song")).get("asked"));
                eq("", d.play(T1, A1, "", 223000));
                eq(0, d.qq.asked.size() + d.ne.asked.size());
                yes(d.asked.size() > 0, "lrclib.net 也没问");
                eq("lrclib.net", Json.obj(LiveTests.ask(d.api, "state").get("song")).get("at"));
                // 说了不用：还是只问它，也不再来问
                LiveTests.ask(d.api, "lrc", "on", true, "every", false);
                eq("lrclib.net true", Json.obj(LiveTests.ask(d.api, "state").get("song")).get("at") + " " + Json.obj(LiveTests.ask(d.api, "state").get("song")).get("asked"));
                // 点了“打开”，正在放的这首马上再找一遍
                LiveTests.ask(d.api, "lrc", "on", true);
                T.await("再找", 5000, () -> d.words().equals("从 QQ 音乐来"));
                eq("QQ 音乐、lrclib.net、网易云音乐", Json.obj(LiveTests.ask(d.api, "state").get("song")).get("at"));
                eq(true, Json.obj(LiveTests.ask(d.api, "state").get("song")).get("asked"));
                // 从前说了不用的，不再问
                LiveTests.ask(d.api, "lrc", "on", false);
                d.c.prefs.set("lyricSites", null);
                eq(true, Json.obj(LiveTests.ask(d.api, "state").get("song")).get("asked"));
            }
        });
        g.test("仪表日志：没允许“读取通知”，歌名、歌手、进度从那里来，照样找歌词", () -> {
            try (Desk d = new Desk()) {
                d.add(T1, A1, "", 223, "灯一盏一盏亮");
                d.c.song.shut(() -> { });
                yes(d.state().contains("要允许“读取通知”"), d.state());
                // 括号是歌名里的
                String t = T1 + "（Live）(现场)";
                d.dash(t, A1, 2, 223384, 0, 0);
                eq(t, d.shown());
                d.dash("", A1, 1, 223384, 61000, 0);
                eq(t + " 61", d.shown());
                eq(A1, d.c.live.get("artist"));
                eq(223384, d.c.live.get("mDur"));
                eq(1, d.c.live.get("mPlay"));
                eq("正在播放。封面和切歌要允许“读取通知”", d.state());
                eq("去允许", d.c.sources().get(Song.SRC).action);
                T.await("歌词", 5000, () -> d.words().equals("灯一盏一盏亮"));
                d.dash("", A1, 2, 223384, 65000, 0);
                eq(t + " 65", d.shown());
                eq(0, d.c.live.get("mPlay"));
                // 关掉了
                d.ears.feed(Desk.media(99, "", "", 6, 0, 0), d.c.pf.up(), false);
                eq("", d.shown() + d.words());
                yes(d.state().startsWith("要允许“读取通知”"), d.state());
            }
        });
        g.test("仪表日志：歌名没听到就不猜，换了歌不留着上一首的", () -> {
            try (Desk d = new Desk()) {
                d.c.song.none("没有在放歌");
                d.dash("", A1, 1, 223384, 61000, 0);
                eq("", d.shown());
                eq("正在播放，换一首就有歌名", d.state());
                d.dash("晚风小站", A1, 2, 200100, 0, 0);
                d.dash("", A1, 1, 200100, 1000, 0);
                eq("晚风小站 1 正在播放", d.shown() + " " + d.state());
                // 头一行没收到：总长变了就是换了歌
                d.dash("", A1, 1, 180500, 2000, 0);
                eq("", d.shown());
                d.dash("", A1, 1, 200100, 9000, 0);
                eq("", d.shown());
            }
        });
        g.test("仪表日志：刚接上时的旧日志只记歌名，不拿来显示；断了、停久了就收掉", () -> {
            try (Desk d = new Desk()) {
                d.c.song.none("没有在放歌");
                for (String x : new String[]{Desk.media(1, T1, A1, 2, 223384, 0), Desk.media(1, "", A1, 1, 223384, 61000)}) d.ears.feed(x, d.c.pf.up(), true);
                d.ears.caughtUp(-1, d.c.pf.up());
                d.c.song.tick();
                eq(" 没有在放歌", d.shown() + " " + d.state());
                d.dash("", A1, 1, 223384, 93000, 0);
                eq(T1 + " 93", d.shown());
                // 隔了六秒没有新的
                d.dash("", A1, 1, 223384, 94000, 6000);
                d.c.song.tick();
                eq(" 没有在放歌", d.shown() + " " + d.state());
                // 停着的时候本来就不写
                d.dash("", A1, 2, 223384, 95000, 60000);
                d.c.song.tick();
                eq(T1 + " 95 暂停了", d.shown() + " " + d.state());
                d.dash("", A1, 2, 223384, 95000, 301000);
                d.c.song.tick();
                eq("", d.shown());
                // 日志重新接过，停着的那首说不准还在不在
                d.dash("", A1, 2, 223384, 95000, 0);
                eq(T1 + " 95", d.shown());
                d.ears.fresh();
                d.c.song.tick();
                eq("", d.shown());
            }
        });
        g.test("仪表日志：播放器报了就用播放器的，同一首的总长、位置对不上才听日志的", () -> {
            try (Desk d = new Desk()) {
                d.dash(T1, A1, 2, 223384, 0, 300);
                d.dash("", A1, 1, 223384, 61000, 300);
                // 没说多长、放到哪了
                Song.Now n = Desk.now(T1, A1, B1, 0);
                n.player = "com.demo.music";
                n.pos = -1;
                d.c.song.now(n);
                eq(T1 + " 61", d.shown());
                eq(223384, d.c.live.get("mDur"));
                // 一直停在开头没更新
                n = Desk.now(T1, A1, B1, 223000);
                n.pos = 0;
                n.age = 9000;
                d.c.song.now(n);
                eq(T1 + " 61", d.shown());
                n.age = -1;
                d.c.song.now(n);
                eq(T1 + " 61", d.shown());
                // 刚拖过进度条：播放器说的更新
                n.pos = 120000;
                n.age = 10;
                d.c.song.now(n);
                eq(T1 + " 120", d.shown());
                // 差一点的听播放器的
                d.dash("", A1, 1, 223384, 122500, 0);
                n.age = 500;
                d.c.song.now(n);
                d.c.song.moved();
                d.c.song.now(n);
                near(120500, ((Number) d.c.live.get("mPos")).doubleValue(), 30);
                // 别的歌不掺
                n = Desk.now("晚风小站", A1, "", 0);
                n.pos = -1;
                d.c.song.now(n);
                eq("晚风小站", d.shown());
                eq(null, d.c.live.get("mDur"));
                int k = 0;
                for (var l : d.c.box.after(0, 2000)) if (l.msg.contains("仪表日志也说了这一首") && l.msg.contains("223384")) k++;
                eq(1, k);
                // 播放器不报了，日志里还在放
                d.c.song.none("没有在放歌");
                eq(T1 + " 正在播放", d.shown().replaceAll(" \\d+$", "") + " " + d.state());
            }
        });
        g.test("仪表日志：接在核心上，旧的不显示，接着放的马上就有", () -> {
            try (FakeQnx f = new FakeQnx(0, false)) {
                f.log("HMI.471110..0", "slog", Desk.say(1, T1, A1, 2, 223384, 0));
                f.log("HMI.471110..0", "slog", Desk.say(1, "", A1, 1, 223384, 61000));
                Sim s = LiveTests.linked(f);
                Cockpit c = s.app();
                await("跟着读日志", 8000, () -> f.ran.stream().anyMatch(x -> x.endsWith(" -W")));
                eq(null, c.live.get("title"));
                f.log("HMI.471110..0", "slog", Desk.say(1, "", A1, 1, 223384, 93000));
                await("歌名", 5000, () -> T1.equals(c.live.get("title")));
                near(93000, ((Number) c.live.get("mPos")).doubleValue(), 1000);
                f.log("HMI.471110..0", "slog", Desk.say(99, "", "", 2, 0, 0));
                await("收掉", 5000, () -> c.live.get("title") == null);
                s.quit();
            }
        });
        g.test("换歌那一下，播放器说已经放到头了：从头算", () -> {
            try (Desk d = new Desk()) {
                Song.Now n = Desk.now(T1, A1, "", 223000);
                n.pos = 50000;
                d.c.song.now(n);
                n = Desk.now("晚风小站", A1, "", 200000);
                n.pos = 200000;
                d.c.song.now(n);
                eq("晚风小站 0", d.shown());
                n.pos = 5000;
                d.c.song.now(n);
                eq("晚风小站 5", d.shown());
            }
        });
        g.test("找：英文歌名多一个词就是别的歌", () -> {
            try (Desk d = new Desk()) {
                d.qq.add("Night Light Town", "Rain Chen", 223, TIMED + "另一首");
                d.add("Night Light Town", "Rain Chen", "", 223, "另一首");
                eq("", d.play("Night Light", "Rain Chen", "", 223000));
            }
        });
        g.test("隐私说明、常见问题、致谢里写全了会问哪几处", () -> {
            try (Desk d = new Desk()) {
                for (String f : new String[]{"README.md", "car/assets/ui/guide.js", "car/assets/ui/credit.js", "docs/cockpit/依据和来源.md"}) {
                    String s = Files.readString(Path.of("..", f));
                    for (Site n : d.c.song.nets) yes(s.contains(n.name), f + " 没写 " + n.name);
                }
            }
        });
        g.test("歌词：开头的词曲、乐手、公司名单不当歌词，唱的话照留", () -> {
            String head = "[00:00.00]小城灯火 - 陈小雨\n[00:01.00]词Lyrics by：甲\n[00:02.00]曲：乙\n[00:03.00]合声Backing Vocals：丙\n[00:04.00]电吉他Guitar：丁\n[00:05.00]母带后期混音师Mastering engineer：戊\n[00:06.00]曲版权管理方：某公司\n[00:07.00]OP/SP：某公司\n";
            eq("[[0, 小城灯火 - 陈小雨], [1000, ], [20000, 男：灯一盏一盏亮], [25000, 她轻声说：不急]]", String.valueOf(Lyrics.parse(head + "[00:20.00]男：灯一盏一盏亮\n[00:25.00]她轻声说：不急")));
        });
        g.test("每个播放器记一次：给了哪几样，原来的时长和位置，带没带歌词", () -> {
            try (Desk d = new Desk()) {
                Song.Now n = Desk.now(T1, A1, "", 223);
                n.player = "com.demo.music";
                n.keys = "TITLE ARTIST DURATION";
                n.pos = 0;
                d.c.song.now(n);
                n.pos = 12;
                d.c.song.now(n);
                d.c.song.now(n);
                List<String> l = new ArrayList<>();
                for (var x : d.c.box.after(0, 500)) if (x.msg.contains("com.demo.music")) l.add(x.msg);
                eq(1, l.size());
                for (String x : Arrays.asList("TITLE ARTIST DURATION", "223", "12", "没有带歌词")) yes(l.get(0).contains(x), l.get(0));
            }
        });
    }

    private SongTests() { }
}
