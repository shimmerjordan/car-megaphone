package com.cockpitlab.core.car;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 一行日志的样子。比正则简单，写得再怪也不会卡住：
 *   {v} 要的那个数，{a} {b} {c} 是旁边的几个；# 随便一个数；* 随便什么；最后的 $ 是这一行到此为止。
 * 其余的字照原样出现才算，从一行的哪里开始都行。数的前面可以多几个空格。
 */
public final class Line {
    /** 格子的名字，也是 read 交出来的顺序 */
    static final String NAMES = "vabc";
    final String text;
    /** 用 * 隔开的几段。每段里是字，或者数：要记到哪一格，-1 不记 */
    private final Object[][] parts;
    private final boolean end;
    /** 最长的那串字，一行里没有它就不用细看 */
    private final String key;
    /** PRO 的那种行，“broadcast 编号,”打头：是哪个编号。别的是 -1 */
    public final int cast;

    Line(String s, boolean bare) throws IOException {
        text = s;
        if (s.length() < 5 || s.length() > 200) throw new IOException("line 要写 5 到 200 个字");
        for (char c : s.toCharArray()) if (c < ' ') throw new IOException("line 里有控制字符");
        end = s.endsWith("$");
        if (end) s = s.substring(0, s.length() - 1);
        List<Object[]> all = new ArrayList<Object[]>();
        List<Object> seg = new ArrayList<Object>();
        StringBuilder b = new StringBuilder();
        String best = "", seen = "";
        for (int i = 0; i <= s.length(); i++) {
            char c = i < s.length() ? s.charAt(i) : '*';
            if (c != '*' && c != '#' && c != '{') { b.append(c); continue; }
            if (b.length() > 0) {
                if (b.length() > best.length()) best = b.toString();
                seg.add(b.toString());
                b.setLength(0);
            }
            if (c == '*') {
                if (!seg.isEmpty()) all.add(seg.toArray());
                seg.clear();
                continue;
            }
            if (!seg.isEmpty() && seg.get(seg.size() - 1) instanceof Integer) throw new IOException("两个数不能挨着");
            if (c == '#') { seg.add(-1); continue; }
            int n = i + 2 < s.length() && s.charAt(i + 2) == '}' ? NAMES.indexOf(s.charAt(i + 1)) : -1;
            if (n < 0 || seen.indexOf(s.charAt(i + 1)) >= 0) throw new IOException("大括号里只能是 v a b c，各写一次");
            seen += s.charAt(i + 1);
            seg.add(n);
            i += 2;
        }
        if (seen.indexOf('v') < 0 != bare) throw new IOException(bare ? "写了 is 就不用再写 {v}" : "line 里要用 {v} 标出是哪个数");
        if (best.trim().length() < 4) throw new IOException("line 里固定的文字太少");
        if (all.size() > 8) throw new IOException("* 太多");
        parts = all.toArray(new Object[0][]);
        key = best;
        cast = cast(s, 0);
    }

    /** s 从 at 起是不是“broadcast 编号,”，是就返回编号，不是返回 -1 */
    public static int cast(String s, int at) {
        if (!s.startsWith("broadcast ", at)) return -1;
        int id = 0, i = at + 10, from = i;
        for (; i < s.length() && i - from < 10 && digit(s, i); i++) id = id * 10 + s.charAt(i) - '0';
        return i > from && i < s.length() && s.charAt(i) == ',' ? id : -1;
    }

    boolean has(String name) { return name.length() == 1 && NAMES.contains(name) && text.contains("{" + name + "}"); }

    /** 从 at 起对一遍，数放进 out 的四格，没写的是 NaN。对不上返回 false */
    public boolean read(String s, int at, double[] out) {
        if (s.indexOf(key, at) < 0) return false;
        int stop = s.length();
        while (stop > at && s.charAt(stop - 1) <= ' ') stop--;
        for (int i = 0; i < out.length; i++) out[i] = Double.NaN;
        for (int i = 0; i < parts.length && at >= 0; i++) at = find(parts[i], s, at, stop, end && i == parts.length - 1, out);
        return at >= 0;
    }

    /** 从 at 往后找头一处对得上的，返回到哪里为止，没有是 -1 */
    private static int find(Object[] p, String s, int at, int stop, boolean last, double[] out) {
        for (int i = at; i < stop; i++) {
            if (p[0] instanceof String) {
                i = s.indexOf((String) p[0], i);
                if (i < 0) return -1;
            } else if (i > 0 && digit(s, i - 1)) continue;
            int to = match(p, s, i, stop, out);
            if (to >= 0 && (!last || to == stop)) return to;
        }
        return -1;
    }

    private static int match(Object[] p, String s, int at, int stop, double[] out) {
        for (Object x : p) {
            if (x instanceof String) {
                if (!s.startsWith((String) x, at)) return -1;
                at += ((String) x).length();
                if (at > stop) return -1;
                continue;
            }
            while (at < stop && s.charAt(at) == ' ') at++;
            int from = at;
            if (at < stop && s.charAt(at) == '-') at++;
            if (at >= stop || !digit(s, at)) return -1;
            while (at < stop && digit(s, at)) at++;
            if (at + 1 < stop && s.charAt(at) == '.' && digit(s, at + 1)) { at++; while (at < stop && digit(s, at)) at++; }
            if (at - from > 24) return -1;
            int to = (Integer) x;
            if (to >= 0) out[to] = Double.parseDouble(s.substring(from, at));
        }
        return at;
    }

    private static boolean digit(String s, int i) { return s.charAt(i) >= '0' && s.charAt(i) <= '9'; }
}
