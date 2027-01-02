package com.cockpitlab.core.car;

import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志里说正在放哪首歌的那一行。{@link Line} 只取数，这里要取字：{title} {artist} 是歌名、歌手，{all} {now} 是总长和放到哪了（毫秒），
 * {type} {state} 是放的是不是歌、在不在走，* 随便什么。每一格到后面那串固定的字为止，所以歌名里有括号也不会断错。
 */
public final class SongLine {
    private static final List<String> NAMES = Arrays.asList("type", "title", "artist", "state", "all", "now");
    private static final Pattern GAP = Pattern.compile("\\*|\\{(\\w*)\\}");

    public final String prog;
    private final String line, note;
    /** 哪几种 type 是歌，哪几种 state 是正在走。没写的都算 */
    private final Some type, play;
    /** 固定的字，和它们中间的每一格是什么，-1 是不要的 */
    private final List<String> words = new ArrayList<String>();
    private final List<Integer> gaps = new ArrayList<Integer>();

    /** 一行说的。歌名没写就是空的，总长不知道是 0，位置不知道是 -1 */
    public static final class Said {
        public final String title, artist;
        public final long all, now;
        public final boolean song, play;

        private Said(SongLine l, String[] got) {
            title = got[1].trim();
            artist = got[2].trim();
            all = Math.max(0, number(got[4], 0));
            now = Math.max(-1, number(got[5], -1));
            song = l.type == null || l.type.has(number(got[0], Long.MIN_VALUE));
            play = song && (l.play == null || l.play.has(number(got[3], Long.MIN_VALUE)));
        }

        private static long number(String s, long none) { return s.matches("-?\\d{1,12}") ? Long.parseLong(s) : none; }
    }

    SongLine(Map<String, Object> o) throws IOException {
        prog = Rule.text(o, "prog", "[A-Za-z0-9_]{2,40}", "程序名 prog");
        line = Rule.text(o, "line", "[^\\p{Cntrl}]{5,300}", "那一行的样子 line");
        note = CarFile.words(o, "note", 120);
        type = o.containsKey("type") ? new Some(o.get("type")) : null;
        play = o.containsKey("play") ? new Some(o.get("play")) : null;
        Matcher m = GAP.matcher(line);
        int p = 0;
        for (; m.find(); p = m.end()) {
            if (m.start() - p < (p == 0 ? 4 : 1)) throw new IOException(p == 0 ? "line 要用固定的字打头" : "line 里两格不能挨着");
            int n = m.group(1) == null ? -1 : NAMES.indexOf(m.group(1));
            if (m.group(1) != null && (n < 0 || gaps.contains(n))) throw new IOException("大括号里只能是 type title artist state all now，各写一次");
            words.add(line.substring(p, m.start()));
            gaps.add(n);
        }
        if (!gaps.contains(1)) throw new IOException("line 里要用 {title} 标出歌名");
        if (p == line.length()) throw new IOException("line 要用固定的字收尾");
        words.add(line.substring(p));
    }

    Map<String, Object> json() {
        Map<String, Object> o = Json.map("prog", prog, "line", line);
        if (type != null) o.put("type", type.text);
        if (play != null) o.put("play", play.text);
        if (!note.isEmpty()) o.put("note", note);
        return o;
    }

    /** 从 at 起对一遍，只往前走。不是这种行返回 null */
    public Said read(String s, int at) {
        String[] got = {"", "", "", "", "", ""};
        int from = -1;
        for (int i = 0; i < words.size(); i++) {
            int k = s.indexOf(words.get(i), at);
            if (k < 0) return null;
            if (i > 0 && gaps.get(i - 1) >= 0) got[gaps.get(i - 1)] = s.substring(from, k);
            at = from = k + words.get(i).length();
        }
        return new Said(this, got);
    }
}
