package com.cockpitlab.core.sig;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 一首歌叫什么、谁唱的。播放器写法不一：歌名后面带着歌手、“（电视剧某某主题曲）”、“-Live”，几个歌手连成一串，歌手那一栏空着或者写的是专辑。
 * 拆开了才好去网上问，也才认得出网上的一条是不是这一首。
 */
final class Tune {
    /** 和另一份比：歌名不同；歌名一样，歌手是别人；歌名一样，歌手没法比；都对 */
    static final int NAME = 0, OTHER = 1, MAYBE = 2, SURE = 3;

    private static final String HAN = "\\u3040-\\u30ff\\u3400-\\u9fff", DASH = "[-–—―|｜_]+",
            /** 说的是哪个版本、做什么用的，不是歌名 */
            KIND = "(?:.{0,14}(?:版|主题曲|主题歌|片头曲|片尾曲|插曲|推广曲|原声|伴奏|现场|現場|纯音乐)|国语|粤语|(?:\\S+ )?(?:live|demo|cover|mv|dj|ost|acoustic|instrumental|remix|version|ver\\.?|mix))";
    /** 歌名里隔开几段的。“A-B”两边都是字母的不拆，那多半是一个词 */
    private static final Pattern PART = Pattern.compile("\\s+" + DASH + "\\s+|(?<=[" + HAN + "])" + DASH + "|" + DASH + "(?=[" + HAN + "])|[《》]"),
            /** 歌手之间的。中文名字前后空一格的也算 */
            AND = Pattern.compile("[/、;；,，&＆|｜+＋_•()（）\\[\\]【】]+|\\s+(?:feat|ft|with|and|vs|x)\\.?\\s+|(?<=[" + HAN + "])\\s+|\\s+(?=[" + HAN + "])", Pattern.CASE_INSENSITIVE),
            WHOLE = Pattern.compile(KIND, Pattern.CASE_INSENSITIVE),
            /** 歌名后面可以去掉的：括号、feat.、某剧的主题曲、版本 */
            TAIL = Pattern.compile("\\s*[(（\\[【][^()（）\\[\\]【】]*[)）\\]】]$| (?:feat|ft)\\.? .*$|[\\s\\-–—|]*(?:电影|电视剧|网剧|短剧|影视剧|动画片?|动漫|综艺|节目|游戏|纪录片)?《[^《》]*》[^《》]{0,8}(?:曲|歌|原声|原声带|OST)$| " + KIND + "$", Pattern.CASE_INSENSITIVE);
    /** 等于没写 */
    private static final List<String> NONE = Arrays.asList("", "未知", "未知歌手", "未知艺术家", "未知艺人", "未知专辑", "佚名", "群星", "华语群星", "网络歌手", "单曲", "single", "unknown", "unknownartist", "unknownalbum", "variousartists", "va", "null");

    /** 拿去问的歌名和歌手。歌手不知道就是空的 */
    final String name, singer;
    /** 要一字不差的时候，拿去问的歌名和歌手：歌名里夹着歌手的用拆开的，别的用原来的 */
    final String full, by;
    /** 不分歌名歌手，到处找的时候问的几个词 */
    final String words;
    /** 歌名里的每一段、每一个歌手、专辑，都是比的时候用的写法 */
    private final List<String> parts = new ArrayList<String>(), singers = new ArrayList<String>();
    private final String album;

    Tune(String title, String artist, String album) {
        title = half(title);
        artist = half(artist);
        List<String> who = people(artist), all = new ArrayList<String>(), l = new ArrayList<String>();
        for (String s : who) singers.add(key(s));
        for (String s : PART.split(plain(title))) if (!key(s).isEmpty()) all.add(plain(s));
        for (String s : all) if (!sung(s)) l.add(s);
        // 歌名就是歌手的名字，或者只有几个符号
        if (l.isEmpty()) l.add(all.isEmpty() ? title : all.get(0));
        for (int i = l.size() - 1; i >= 0 && l.size() > 1; i--) if (WHOLE.matcher(l.get(i)).matches()) l.remove(i);
        for (String s : l) parts.add(key(s));
        name = l.get(0);
        singer = !who.isEmpty() ? who.get(0) : l.size() > 1 ? l.get(1) : "";
        full = all.size() > 1 ? name : title;
        by = all.size() > 1 ? singer : artist;
        StringBuilder b = new StringBuilder(name);
        for (String s : l.subList(1, l.size())) b.append(' ').append(s);
        // 头一个歌手单独问过了，换一个
        if (l.size() == 1 && !who.isEmpty()) b.append(' ').append(who.get(who.size() > 1 ? 1 : 0));
        words = b.toString();
        this.album = NONE.contains(key(album)) ? "" : key(album);
    }

    private static List<String> people(String s) {
        List<String> l = new ArrayList<String>();
        for (String x : AND.split(s)) if (!NONE.contains(key(x))) l.add(x.trim());
        return l;
    }

    /** 歌名里的这一段写的是歌手 */
    private boolean sung(String part) {
        for (String s : people(part)) if (singers.contains(key(s))) return true;
        return false;
    }

    /** 网上的一条是不是这一首 */
    int fits(Tune o) {
        boolean same = false;
        for (String s : parts) same |= o.parts.contains(s);
        // 网上有歌名和歌手填反了的
        if (!same && !(near(parts.get(0), o.singers) && near(o.parts.get(0), singers))) return NAME;
        int who = same ? who(o) : SURE;
        // 还多着一段，像“歌名 - 第二章”，不敢说就是同一首
        return who == SURE && (more(o) || o.more(this)) ? MAYBE : who;
    }

    private int who(Tune o) {
        // 歌名里拆出来的别的几段，也可能是歌手
        List<String> mine = rest(o), his = o.rest(this);
        for (String s : mine) if (near(s, his)) return SURE;
        // 歌手那一栏写的是专辑，或者是同一张专辑里的。专辑和歌同名的说明不了什么
        if (!o.album.isEmpty() && !parts.contains(o.album)) for (String s : mine) if (near(s, Arrays.asList(o.album))) return SURE;
        if (!o.album.isEmpty() && !parts.contains(o.album) && o.album.equals(album)) return SURE;
        // 一边没写，或者一边是中文名、一边是英文名，没法比
        return (script(mine) & script(his)) == 0 ? MAYBE : OTHER;
    }

    private List<String> rest(Tune o) {
        List<String> l = new ArrayList<String>(singers);
        for (String s : parts) if (!o.parts.contains(s)) l.add(s);
        return l;
    }

    /** 歌名里有一段，对方的歌名、歌手、专辑里都没有 */
    private boolean more(Tune o) {
        for (String s : parts) if (!o.parts.contains(s) && !near(s, o.singers) && !near(s, Arrays.asList(o.album))) return true;
        return false;
    }

    /** 一样，或者一个包着另一个，像“某某”和“某某乐队” */
    private static boolean near(String a, List<String> l) {
        for (String b : l) if (a.equals(b) || Math.min(a.length(), b.length()) >= (script(Arrays.asList(a, b)) == 1 ? 4 : 2) && (a.contains(b) || b.contains(a))) return true;
        return false;
    }

    /** 用了哪几种字：1 字母，2 汉字，4 假名，8 韩文 */
    private static int script(List<String> l) {
        int r = 0;
        for (String s : l) for (char c : s.toCharArray()) r |= c < 0x0530 ? Character.isLetter(c) ? 1 : 0 : c >= 0x3400 && c < 0xa000 ? 2 : c >= 0x3040 && c < 0x3100 ? 4 : c >= 0x1100 && c < 0x1200 ? 8 : 0;
        return r;
    }

    /** 全角的字母、数字、空格和括号换成半角的。长得不像歌名的截短 */
    private static String half(String s) { return Normalizer.normalize(s.length() > 80 ? s.substring(0, 80) : s, Normalizer.Form.NFKC).replaceAll("\\s+", " ").trim(); }

    private static String plain(String s) {
        String t = s.trim(), q = t;
        for (String was = ""; !was.equals(q); ) { was = q; q = TAIL.matcher(q).replaceAll("").replaceAll("[\\s\\-–—]+$", ""); }
        return q.isEmpty() ? t : q;
    }

    /** 比的时候用的写法：全角半角、大小写、繁体简体、空格和标点都不算数 */
    private static String key(String s) {
        return Han.simple(Normalizer.normalize(s, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)).replaceAll("[^\\p{L}\\p{N}]+", "");
    }
}
