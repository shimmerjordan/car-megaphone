package com.cockpitlab.core.sig;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 带时间的歌词。认 LRC（整行的时间，一个字一个字的时间去掉），也认酷我车机版放在会话里的那种。 */
public final class Lyrics {
    private Lyrics() { }

    private static final Pattern AT = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]"),
            SHIFT = Pattern.compile("\\[offset:\\s*([+-]?\\d{1,6})\\s*\\]", Pattern.CASE_INSENSITIVE),
            WORD = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>"),
            CREDIT = Pattern.compile("^(?:作?词|作?曲|编曲|制作人?|混音|母带|录音|和声|吉他|贝斯|鼓|键盘|监制|出品|发行|策划|统筹|OP|SP|Lyrics|Composed|Produced)[^，。]{0,6}\\s*[:：].*", Pattern.CASE_INSENSITIVE);
    private static final int LINES = 400;

    /** [[毫秒, 一句], …]，按时间排好。认不出两句以上就返回 null */
    public static List<Object> parse(String s) {
        if (s == null || s.length() > 300000) return null;
        if (s.indexOf('[') < 0 && s.indexOf('{') < 0) return null;
        String t = s.trim();
        if (t.startsWith("{")) return kuwo(t);
        Matcher m = SHIFT.matcher(s);
        // 正数是歌词要早一点出来
        long shift = m.find() ? Long.parseLong(m.group(1).replace("+", "")) : 0;
        List<long[]> at = new ArrayList<long[]>();
        List<String> text = new ArrayList<String>();
        for (String line : s.split("\r\n|\n|\r")) {
            m = AT.matcher(line);
            int end = 0, first = at.size();
            while (m.find() && line.substring(end, m.start()).trim().isEmpty()) {
                String f = m.group(3);
                long ms = f == null ? 0 : f.length() == 1 ? Long.parseLong(f) * 100 : f.length() == 2 ? Long.parseLong(f) * 10 : Long.parseLong(f);
                at.add(new long[]{Math.max(0, Long.parseLong(m.group(1)) * 60000 + Long.parseLong(m.group(2)) * 1000 + ms - shift), text.size()});
                end = m.end();
            }
            if (at.size() == first) continue;
            text.add(tidy(WORD.matcher(line.substring(end)).replaceAll("")));
        }
        return done(at, text);
    }

    private static List<Object> kuwo(String s) {
        try {
            Map<String, Object> m = Json.parseObj(s);
            List<Object> l = Json.arr(m.get("AUDIO_LYRIC"));
            List<long[]> at = new ArrayList<long[]>();
            List<String> text = new ArrayList<String>();
            for (Object o : l) {
                Map<String, Object> q = Json.obj(o);
                double ms = Json.num(q, "startTime", Json.num(q, "time", -1));
                if (ms < 0 || !(q.get("text") instanceof String)) continue;
                at.add(new long[]{(long) ms, text.size()});
                text.add(tidy((String) q.get("text")));
            }
            return done(at, text);
        } catch (Json.ParseError e) { return null; }
    }

    private static String tidy(String s) {
        String t = s.replaceAll("[\\u0000-\\u001f\\u200b-\\u200f\\ufeff]", " ").replaceAll("\\s+", " ").trim();
        return t.length() > 80 ? t.substring(0, 80) : t;
    }

    private static List<Object> done(List<long[]> at, List<String> text) {
        Collections.sort(at, new Comparator<long[]>() { @Override public int compare(long[] a, long[] b) { return a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]); } });
        List<Object> r = new ArrayList<Object>();
        long last = -1;
        int real = 0;
        for (long[] a : at) {
            String t = text.get((int) a[1]);
            // 同一个时间写了两遍的，第二遍是翻译
            if (a[0] == last || r.size() >= LINES) continue;
            // 开头几行多半是作词作曲
            if (a[0] < 30000 && CREDIT.matcher(t).matches()) t = "";
            if (t.isEmpty() && (r.isEmpty() || Json.arr(r.get(r.size() - 1)).get(1).equals(""))) continue;
            last = a[0];
            if (!t.isEmpty()) real++;
            r.add(Arrays.<Object>asList(a[0], t));
        }
        return real < 2 ? null : r;
    }

    private static final Pattern TAIL = Pattern.compile("\\s*[(（\\[【][^()（）\\[\\]【】]*[)）\\]】]\\s*$"), FEAT = Pattern.compile("\\s+(?:feat|ft)\\.?\\s.*$", Pattern.CASE_INSENSITIVE);

    /** 去掉歌名后面的 (Live)、（伴奏）、feat. 之类 */
    static String plain(String s) {
        String t = s == null ? "" : s.trim(), q = FEAT.matcher(t).replaceAll("");
        for (String was = ""; !was.equals(q); ) { was = q; q = TAIL.matcher(q).replaceAll(""); }
        return q.trim().isEmpty() ? t : q.trim();
    }

    /** 几个歌手只留第一个 */
    static String first(String s) {
        String t = s == null ? "" : s.trim(), q = t.split("[/、;；&,，]|\\s+(?:feat|ft)\\.?\\s")[0].trim();
        return q.isEmpty() ? t : q;
    }
}
