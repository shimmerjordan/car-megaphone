package com.cockpitlab.core.sig;

import java.util.ArrayList;
import java.util.List;

/** 网上回来的几条里挑一条：歌手对得上的在前，再看谁的时长近。歌名、歌手、时长对不上的不要，放成别的歌比没有还糟；为什么不要，记下来写进日志。 */
final class Pick {
    /** 时长最多差几秒：歌名歌手都对的；只有歌名对、歌手没法比的 */
    private static final int WIDE = 8, TIGHT = 3;

    /** 可以要的一条。words 是一起带来的歌词，没有就是 null，按 id 去取 */
    static final class One {
        final boolean sure;
        final String id, words;
        private final double off;
        private final String as;

        private One(boolean sure, double off, String id, String words, String as) {
            this.sure = sure;
            this.off = off;
            this.id = id;
            this.words = words;
            this.as = as;
        }
    }

    private final Tune t;
    private final double sec;
    private final List<One> ok = new ArrayList<One>();
    private int all, name, who, flat, length;
    private boolean pure;
    private double near = Double.MAX_VALUE;
    private String as = "", likeName = "", likeWho = "";

    Pick(Tune t, long ms) { this.t = t; sec = ms / 1000.0; }

    int all() { return all; }
    /** 有一条是这首，说是纯音乐 */
    boolean pure() { return pure; }

    /** d 是这一条有多少秒 */
    void see(String title, String artist, String album, double d, String id, String words) {
        all++;
        Tune o = new Tune(title, artist, album);
        int f = t.fits(o);
        if (f == Tune.NAME) { if (name++ == 0) likeName = title; return; }
        if (f == Tune.OTHER) { if (who++ == 0) likeWho = artist; return; }
        // 有一边没写多长：歌名歌手都对的，排在写了的后面
        boolean sure = f == Tune.SURE, unknown = sec <= 0 || d <= 0;
        d = unknown ? WIDE : Math.abs(d - sec);
        if (d > (sure ? WIDE : TIGHT)) { length++; if (!unknown) near = Math.min(near, d); return; }
        if (words != null && Lyrics.parse(words) == null) { flat(sure, words); return; }
        // 一样长的里面，歌名一字不差的在前：伴奏、现场版常常和原来的一样长
        ok.add(new One(sure, d + (o.full.equals(t.full) ? 0 : .5), id, words, (unknown ? "，挑的那条没法比时长" : "，挑了差 " + Math.round(d) + " 秒的") + (sure ? "" : "，歌手写的是“" + cut(artist) + "”")));
    }

    /** 剩下的里面最好的，拿走。没有了返回 null */
    One next() {
        One b = null;
        for (One x : ok) if (b == null || (x.sure == b.sure ? x.off < b.off : x.sure)) b = x;
        ok.remove(b);
        return b;
    }

    void take(One x) { as = x.as; }

    /** 是这一首，没有带时间的歌词 */
    void flat(boolean sure, String words) {
        flat++;
        pure |= sure && words.length() < 300 && words.contains(Site.PURE);
    }

    @Override public String toString() {
        if (!as.isEmpty()) return as;
        String s = (name == 0 ? "" : "、歌名不同 " + name + "，像“" + cut(likeName) + "”") + (who == 0 ? "" : "、歌手不同 " + who + "，像“" + cut(likeWho) + "”") + (flat == 0 ? "" : "、没有时间轴 " + flat)
                + (length == 0 ? "" : "、长短不合 " + length + (near > 1e6 ? "" : "，最近的差 " + Math.round(near) + " 秒"));
        return s.isEmpty() ? "" : "（" + s.substring(1) + "）";
    }

    private static String cut(String s) { return s.length() > 24 ? s.substring(0, 24) + "…" : s; }
}
