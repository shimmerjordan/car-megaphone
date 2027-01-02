package com.cockpitlab.core.sig;

import com.cockpitlab.core.car.Line;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.SongLine;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一行车外日志里有没有要的数。哪个程序的哪一行是什么，全写在车型配置里，这里只管照着找，找到的交给 {@link Hub}。
 *
 * 说正在放哪首歌的那一行交给 {@link Song}。
 *
 * 一秒有五百多行，所以先看是哪个程序写的；PRO 那种“broadcast 编号,”的，再按编号直接找到规则，别的看是哪一种行（{@link LineKinds}）。
 *
 * 还记着每个程序最后听到的一行。断开再接上，旧日志里又见到这一行，断开时写的就都在它后面，一行没漏；见不到，就是已经被冲掉了。
 */
public final class QnxParser {
    public static final String SRC = Hub.LOG;
    public static final int PRIO = 12;
    private static final String CAST = "broadcast ";

    /** 一个程序的规则：带编号的按编号放，别的放在 rest 里 */
    private static final class Prog {
        final Map<Integer, List<Rule>> casts = new HashMap<Integer, List<Rule>>();
        final LineKinds rest = new LineKinds();
        SongLine song;
        final List<Tape> tapes = new ArrayList<Tape>();
    }

    /** 一个程序能写好几份日志，重启过也算另一份。head 是程序、进程号和第几份，像“vt_avm.380992..0 ” */
    private static final class Tape {
        final String head;
        /** 最后听到的一行；这次旧日志里的最后一行 */
        String last, seen;
        boolean found;

        Tape(String head) { this.head = head; }
    }

    private final Hub hub;
    private final Song song;
    private final Map<String, Prog> progs = new HashMap<String, Prog>();
    private final double[] x = new double[4];
    private final Set<What> got = EnumSet.noneOf(What.class);

    public QnxParser(Hub hub) { this(hub, null); }

    /** song 是 null 就不看放的什么歌 */
    public QnxParser(Hub hub, Song song) {
        this.hub = hub;
        this.song = song;
        List<Rule> all = hub.car().lines;
        List<Object> texts = Json.arr(hub.car().json().get("lines"));
        for (int i = 0; i < all.size(); i++) {
            Rule r = all.get(i);
            Prog g = progs.get(r.prog);
            if (g == null) progs.put(r.prog, g = new Prog());
            int id = r.line.cast;
            if (id < 0) { g.rest.add(r, Json.str(Json.obj(texts.get(i)), "line", "")); continue; }
            if (!g.casts.containsKey(id)) g.casts.put(id, new ArrayList<Rule>());
            g.casts.get(id).add(r);
        }
        SongLine l = song == null ? null : hub.car().song;
        if (l == null) return;
        if (!progs.containsKey(l.prog)) progs.put(l.prog, new Prog());
        progs.get(l.prog).song = l;
    }

    /**
     * 看一行。old 是刚接上时看的旧日志：先攒着，看完了 {@link #caughtUp} 一起定。返回有没有认得的。
     * 同一样东西有几条规则对得上，用排在前面的。
     */
    public synchronized boolean feed(String s, long now, boolean old) {
        if (s == null) return false;
        if (!old) hub.beat(s, now);
        int p = proc(s), e = end(s, p);
        if (p < 0) return false;
        Prog g = progs.get(s.substring(p, e));
        if (g == null) return false;
        note(g, s, p, old);
        long stamp = old ? LogClock.stamp(s) : -1;
        // 开机头几秒那边的钟还没对好，写的时刻不作数，当成最早的
        if (LogClock.unset(stamp)) stamp = -1;
        got.clear();
        SongLine.Said x = g.song == null ? null : g.song.read(s, e);
        if (x != null) { song.heard(x, now, old); return true; }
        boolean any = false;
        int k = g.casts.isEmpty() ? -1 : s.indexOf(CAST, e);
        if (k >= 0) {
            List<Rule> l = g.casts.get(Line.cast(s, k));
            if (l != null) any = look(l, s, k, stamp, now, old);
        }
        return look(g.rest.of(s, e), s, e, stamp, now, old) || any;
    }

    /** 这一行是不是有规则要看的程序写的 */
    boolean knows(String s) { int p = proc(s); return p >= 0 && progs.containsKey(s.substring(p, end(s, p))); }

    /** 程序名到哪里为止，后面是点和进程号 */
    private static int end(String s, int p) {
        while (p >= 0 && p < s.length() && s.charAt(p) != '.' && s.charAt(p) != ' ') p++;
        return p;
    }

    private boolean look(List<Rule> l, String s, int at, long stamp, long now, boolean old) {
        boolean any = false;
        for (Rule r : l) {
            // 没核对过的只记一笔，和别的互不相干
            if (!r.guess && got.contains(r.what) || !r.line.read(s, at, x) || !hub.log(r, x, stamp, now, old)) continue;
            if (!r.guess) got.add(r.what);
            any = true;
        }
        return any;
    }

    // ------------------------------------------------------------ 断开时漏没漏

    private static void note(Prog g, String s, int p, boolean old) {
        Tape t = null;
        for (Tape x : g.tapes) if (s.startsWith(x.head, p)) { t = x; break; }
        int i = t == null ? s.indexOf(' ', p) : 0;
        // 断在名字里的半行，不算
        if (i < 0) return;
        if (t == null) g.tapes.add(t = new Tape(s.substring(p, i + 1)));
        if (!old) { t.last = s; return; }
        t.found |= t.last != null && same(s, t.last);
        t.seen = s;
    }

    /** 每一份的头一行，名字后面的空格写成星号，不算两样 */
    private static boolean same(String a, String b) {
        int n = a.length();
        if (n != b.length()) return false;
        for (int i = 0; i < n; i++) {
            char x = a.charAt(i), y = b.charAt(i);
            if (x != y && (x != '*' || y != ' ') && (x != ' ' || y != '*')) return false;
        }
        return true;
    }

    /** 日志重新接，要看旧的了 */
    public synchronized void fresh() {
        for (Prog g : progs.values()) for (Tape t : g.tapes) { t.seen = null; t.found = false; }
        hub.fresh();
        if (song != null) song.heardAgain();
    }

    /** 旧日志看完了。newest 是见过的最新一行写下的时刻 */
    public synchronized void caughtUp(long newest, long now) {
        Set<String> whole = new HashSet<String>();
        for (Map.Entry<String, Prog> e : progs.entrySet()) {
            boolean all = !e.getValue().tapes.isEmpty();
            for (Iterator<Tape> i = e.getValue().tapes.iterator(); i.hasNext(); ) {
                Tape t = i.next();
                all &= t.found;
                t.last = t.seen;
                if (t.last == null) i.remove();
            }
            if (all) whole.add(e.getKey());
        }
        hub.caughtUp(newest, now, whole);
    }

    /** 第四段是程序名：月 日 时刻 程序。前三段总是占 19 格，像“Dec 29 18:31:07.260”，不用一格格数 */
    static int proc(String s) {
        int i = 0, n = s.length();
        boolean usual = n > 19 && s.charAt(3) == ' ' && s.charAt(6) == ' ' && s.charAt(19) == ' ' && s.charAt(9) == ':';
        if (usual) i = 19;
        for (int k = usual ? 2 : 0; k < 3; k++) {
            while (i < n && s.charAt(i) != ' ') i++;
            while (i < n && s.charAt(i) == ' ') i++;
        }
        return i < n ? i : -1;
    }
}
