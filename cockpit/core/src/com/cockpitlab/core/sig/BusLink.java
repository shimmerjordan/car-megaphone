package com.cockpitlab.core.sig;

import com.cockpitlab.core.cap.Fdb;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 到总线上一个服务的一条连接：收下来，认出说的是车型配置里的哪一条，交给 {@link Ear}；顺便数一数，写进报告。
 *
 * 信号服务：先报名字，一个编号订一次，马上回现在的数，以后变了才说。只来订了的，一秒几条。
 * 原始报文：总线上变了的报文全来，一秒两百来条，数自己从里面取；刚连上时不说现在是多少。
 *
 * 收和看都在一条线程上，只有 {@link #facts} 是别的线程来叫的，所以只在记数的时候上锁，交出去的时候不锁。
 */
final class BusLink implements Fdb.Sink, BusBody.Each {
    private static final String NAME = "cockpitlab";
    /** 原始报文的事件号 */
    private static final int FRAME = 0x0100;
    /** 订这么多个就歇 10 毫秒，别让对面一下子忙不过来 */
    private static final int BATCH = 20;
    /** 订了以后最多等这么久，还没回答的就不等了 */
    private static final long ANSWER = 1000;
    /** 一下一下差不多一样久，又比 QUICK 慢，是对面限了次数；比 LAZY 还久就是数没变 */
    private static final long QUICK = 300, LAZY = 2500, EVEN = 250;
    /** 没动静多久算断：实车上原始报文从没停过一秒；信号服务有一直在变的那个，几秒就知道，没有就得等很久 */
    private static final long STILL = 2000, BEAT = 4000, LONG = 20000, ASK = 15000, GIVE_UP = 8000;

    interface Ear {
        /** 来了一个数。bits 是旁边说它有没有效的那几位，-1 是没有写 */
        void got(Rule r, long raw, long bits, long now);
        void frame(int id, byte[] b, int off, int n, long now);
    }

    /** 一个报文编号，或者信号服务的一个编号 */
    private static final class Id {
        final List<Rule> rules = new ArrayList<Rule>();
        long n, gap, last, was;
        /** slow 是连着几下都差不多一样慢 */
        int len, slow;
        /** 订过；对面说不行 */
        boolean asked, refused;
    }

    final boolean raw;
    final long from;
    private final String place;
    private final BusHost h;
    private final Ear ear;
    private final Fdb f;
    private final Map<Integer, Id> ids = new TreeMap<Integer, Id>();
    private final Map<Integer, Id> sent = new LinkedHashMap<Integer, Id>();
    private final List<String> odd = new ArrayList<String>();
    private final Map<String, Integer> others = new TreeMap<String, Integer>();
    /** 一直在变的那一个：停着车也在抖，用来看总线有没有动静 */
    private Id beat;
    private long now, last, gap, askedAt;
    private int known;
    /** 收了多少条 */
    long n;
    /** 对面说不行的原因 */
    String why;

    BusLink(BusHost h, String host, int port, boolean raw, List<Rule> rules, Ear ear) throws IOException {
        this.h = h;
        this.raw = raw;
        this.ear = ear;
        place = host + ":" + port;
        for (Rule r : rules) {
            Id i = id(raw ? r.at : r.sid());
            i.rules.add(r);
            if (!raw && r.what == What.accel && !r.guess) beat = i;
        }
        f = Fdb.open(host, port, 1500);
        from = h.up();
        try { if (raw) f.ask(FRAME); else f.hello(NAME); }
        catch (IOException e) { f.close(); throw e; }
    }

    private Id id(int k) {
        Id i = ids.get(k);
        if (i == null) ids.put(k, i = new Id());
        return i;
    }

    void close() { f.close(); }

    /** 订还没订的。不要了的不退订，用不到了整个断开。有新订的返回 true */
    boolean ask(List<Rule> want) throws IOException {
        boolean more = false;
        for (Rule r : want) {
            Id i = ids.get(r.sid());
            if (i.asked) continue;
            i.asked = more = true;
            askedAt = h.up();
            int sn = f.ask(r.sid());
            synchronized (this) { sent.put(sn, i); }
            if (sent.size() % BATCH == 0) BusFeed.nap(10);
        }
        return more;
    }

    /** 收一次，没有就等一小会儿。返回来没来东西 */
    boolean read() throws IOException {
        long had = n;
        if (!f.read(this)) throw new IOException("对面断开了");
        return n != had;
    }

    // ------------------------------------------------------------ 收

    @Override public void refused(int sn, String why) {
        Id i = sent.get(sn);
        if (i != null) i.refused = true; else if (raw) this.why = why;
    }

    @Override public void event(int code, byte[] b, int off, int len) {
        now = h.up();
        if (n++ > 0) gap = Math.max(gap, now - last);
        last = now;
        if (raw ? code == FRAME && BusBody.frames(b, off, off + len, this) : signal(code, b, off, len)) return;
        synchronized (this) { if (odd.size() < 6) odd.add(code + ":" + BusBody.hex(b, off, Math.min(len, 48))); }
    }

    private boolean signal(int code, byte[] b, int off, int len) {
        Id i = ids.get(code);
        long x = i == null ? -1 : BusBody.signal(b, off, len, code);
        if (x < 0 || x >> i.rules.get(0).len != 0) return false;
        count(i, len);
        for (Rule r : i.rules) ear.got(r, x, -1, now);
        return true;
    }

    @Override public void frame(int id, byte[] b, int off, int n) {
        Id i;
        synchronized (this) { i = id(id); }
        count(i, n);
        for (Rule r : i.rules) {
            long x = r.raw(b, off, n);
            if (x >= 0) ear.got(r, x, r.flag == null ? -1 : r.flag.raw(b, off, n), now);
        }
        ear.frame(id, b, off, n, now);
    }

    @Override public synchronized void other(String what) {
        Integer k = others.get(what);
        if (k != null || others.size() < 80) others.put(what, k == null ? 1 : k + 1);
    }

    private void count(Id i, int len) {
        long d = now - i.last;
        if (i.n++ == 0) known++;
        else {
            i.gap = Math.max(i.gap, d);
            i.slow = d > QUICK && d < LAZY && Math.abs(d - i.was) < EVEN ? i.slow + 1 : 0;
            i.was = d;
        }
        i.last = now;
        i.len = len;
    }

    // ------------------------------------------------------------ 看它好不好用

    /** 认得出说的是什么了 */
    boolean good() { return known > (raw ? 4 : 0); }

    /** 订的都有了下文，或者不用再等了 */
    boolean settled(long now) {
        if (now - askedAt > ANSWER) return true;
        for (Id i : sent.values()) if (i.n == 0 && !i.refused) return false;
        return true;
    }

    /** 转速、油门隔好一会儿才来一次，是车上限了安卓这边的次数，指针没法看。转速转着就一直在变，慢两下就是；油门可能是脚没怎么动 */
    boolean lazy() {
        for (Id i : sent.values()) for (Rule r : i.rules) if (r.what == What.rpm && i.slow >= 2 || r.what == What.pedal && i.slow >= 4) return true;
        return false;
    }

    private long most() { return raw ? STILL : beat != null && beat.n > 3 ? BEAT : LONG; }

    private long quiet(long now) { return now - Math.max(last, from); }

    /** 总线还有没有动静。刚换过来、还没来得及说话的也算有 */
    boolean alive(long now) { return quiet(now) < most(); }

    /** 这条连接不要了 */
    boolean dead(long now) { return quiet(now) > most() + GIVE_UP; }

    /** 好久没有动静，又没有一直在变的可以看：再订一次已经订过的，它会回现在的数 */
    void poke(long now) throws IOException {
        if (raw || beat != null && beat.n > 3 || now - Math.max(last, askedAt) < ASK) return;
        askedAt = now;
        for (Id i : sent.values()) if (i.n > 0) { f.ask(i.rules.get(0).sid()); return; }
    }

    /** 给报告：ids 里是条数/最长隔多久/几个字节 */
    synchronized Map<String, Object> facts() {
        long sec = Math.max(1, (last > 0 ? last : h.up()) - from) / 1000;
        Map<String, Object> m = Json.map("at", place, "way", raw ? "原始报文" : "信号服务", "sec", sec, "count", n, "gap", gap, "why", why), d = new LinkedHashMap<String, Object>();
        List<String> mute = new ArrayList<String>(), no = new ArrayList<String>();
        for (Map.Entry<Integer, Id> e : ids.entrySet()) {
            Id i = e.getValue();
            if (i.n > 0) d.put(raw ? "0x" + Integer.toHexString(e.getKey()) : i.rules.get(0).what.name(), i.n + "/" + i.gap + "/" + i.len);
            else if (i.asked) (i.refused ? no : mute).add(i.rules.get(0).what.name());
        }
        m.put("ids", d);
        if (!raw) { m.put("asked", sent.size()); m.put("mute", mute); m.put("refused", no); }
        if (!others.isEmpty()) m.put("others", new LinkedHashMap<String, Object>(others));
        if (!odd.isEmpty()) m.put("odd", new ArrayList<String>(odd));
        return m;
    }
}
