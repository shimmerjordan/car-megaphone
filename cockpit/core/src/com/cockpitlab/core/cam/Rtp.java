package com.cockpitlab.core.cam;

import java.util.Arrays;

/**
 * 把一路 RTP 包拼回一张一张的 H.264。只在收包的那个线程上用。
 *
 * 丢了东西就等下一张完整的，中间的都不要：缺一块的画面解出来是花的，还会一直花到下一张完整的。
 * 收包用的缓冲是外面反复用的那一块，这里只在凑成一张时才新开一段内存。
 */
final class Rtp {
    interface Out {
        /** kind 和 Eyes.Sink 的一样：C 解码要用的参数，K 完整的一张，P 只有变化的一张 */
        void frame(char kind, byte[] data, long us);
    }

    /** 包来早了最多替它存这么多个、等这么久（微秒）。车里是一根线直连，几乎用不上 */
    private static final int AHEAD = 32;
    private static final long PATIENT = 30000, JUMP = 500000;
    private static final int BIG = 2 << 20;

    private final Out out;
    private final byte[][] kept = new byte[AHEAD][];
    private final int[] size = new int[AHEAD];
    private int waiting;
    private long since;

    private boolean on, key, vcl, broken, inside, wait = true;
    private int next, ssrc, marks, alone;
    private long heard;

    private byte[] buf = new byte[1 << 16];
    private int len;
    private int stamp;
    /** 把 90 千赫的时刻换成本机的微秒：ticks 是展开以后的，base 是差多少 */
    private long ticks, base, last;
    private boolean timed;
    private byte[] sps = H264.SPS, pps = H264.PPS;
    private boolean told;

    /** 收到几个包、少了几个、扔掉几张、送出去几张 */
    long packets, lost, dropped, frames;

    Rtp(Out out) { this.out = out; }

    /** 看着像不像一个 RTP 包 */
    static boolean like(byte[] b, int n) { return n >= 13 && (b[0] & 0xC0) == 0x80; }

    /** b 里从头开始的 n 个字节是一个包。us 是本机现在的微秒。返回收下了没有：不是 RTP 的、上一个录像程序发的不收 */
    boolean feed(byte[] b, int n, long us) {
        if (!like(b, n)) return false;
        int id = (b[8] & 255) << 24 | (b[9] & 255) << 16 | (b[10] & 255) << 8 | b[11] & 255, seq = (b[2] & 255) << 8 | b[3] & 255;
        if (on && id != ssrc) {
            // 上一个录像程序还没停干净时，两边会混着来
            if (us - heard < JUMP) return false;
            on = false;
        }
        if (!on) { on = true; ssrc = id; next = seq; timed = false; cut(); forget(); }
        heard = us;
        packets++;
        int d = (short) (seq - next);
        if (d < 0) return true;
        if (d == 0) { take(b, n, us); next = next + 1 & 0xffff; drain(us); return true; }
        if (d < AHEAD) {
            if (waiting == 0) since = us;
            keep(seq, b, n);
            if (us - since < PATIENT) return true;
        } else forget();
        // 等不来了：从手上最早的那个接着往下
        int to = seq;
        for (int i = 1; waiting > 0 && i < AHEAD; i++) if (size[next + i & AHEAD - 1] > 0) { to = next + i & 0xffff; break; }
        lost += to - next & 0xffff;
        next = to;
        cut();
        if (waiting == 0) { take(b, n, us); next = next + 1 & 0xffff; } else drain(us);
        return true;
    }

    private void keep(int seq, byte[] b, int n) {
        int i = seq & AHEAD - 1;
        if (size[i] > 0) return;
        if (kept[i] == null || kept[i].length < n) kept[i] = new byte[Math.max(n, 1600)];
        System.arraycopy(b, 0, kept[i], 0, n);
        size[i] = n;
        waiting++;
    }

    private void drain(long us) {
        for (int i; waiting > 0 && size[i = next & AHEAD - 1] > 0; next = next + 1 & 0xffff) {
            int n = size[i];
            size[i] = 0;
            waiting--;
            take(kept[i], n, us);
        }
        since = us;
    }

    private void forget() { Arrays.fill(size, 0); waiting = 0; }

    /** 中间缺了：手上这张不能要，后面的也要等到一张完整的 */
    private void cut() {
        if (len > 0 || inside) dropped++;
        len = 0;
        vcl = key = inside = false;
        broken = false;
        wait = true;
    }

    /** 按顺序来的一个包 */
    private void take(byte[] b, int n, long us) {
        int at = 12 + (b[0] & 15) * 4;
        if ((b[0] & 16) != 0) at += at + 4 <= n ? 4 + 4 * ((b[at + 2] & 255) << 8 | b[at + 3] & 255) : n;
        if ((b[0] & 32) != 0) n -= b[n - 1] & 255;
        if (at >= n) return;
        int ts = (b[4] & 255) << 24 | (b[5] & 255) << 16 | (b[6] & 255) << 8 | b[7] & 255;
        if (!timed) { timed = true; stamp = ts; ticks = 0; base = us; }
        else if (ts != stamp) {
            // 时刻变了就是下一张，哪怕上一张没打结束记号
            if (vcl && marks == 0) alone++;
            if (vcl || broken) flush(us);
            ticks += ts - stamp;
            stamp = ts;
        }
        int type = b[at] & 31;
        if (type > 0 && type < 24) whole(b, at, n, us);
        else if (type == 24) for (int i = at + 1; i + 2 < n; ) {
            int k = (b[i] & 255) << 8 | b[i + 1] & 255;
            i += 2;
            if (k == 0 || i + k > n) { broken = true; break; }
            whole(b, i, i + k, us);
            i += k;
        }
        else if (type == 28 && at + 2 < n) piece(b, at, n, us);
        else broken = true;
        if ((b[1] & 128) != 0) { marks = 1; if (vcl || broken) flush(us); }
    }

    private static boolean slice(int type) { return type == 1 || type == 5; }

    /** 一个包里正好一段 */
    private void whole(byte[] b, int at, int to, long us) {
        int type = b[at] & 31;
        if (type == 7 || type == 8) { params(b, at, to); return; }
        if (!slice(type)) return;
        begin(b[at], b[at + 1 < to ? at + 1 : at], us);
        add(b, at + 1, to - at - 1);
        done(us);
    }

    /** 一段拆成了几个包 */
    private void piece(byte[] b, int at, int n, long us) {
        int h = b[at + 1], type = h & 31;
        if ((h & 128) != 0) {
            if (inside) broken = true;
            inside = false;
            if (!slice(type)) return;
            begin((byte) (b[at] & 0xE0 | type), b[at + 2], us);
            inside = true;
        } else if (!inside) { if (slice(type)) broken = true; return; }
        add(b, at + 2, n - at - 2);
        if ((h & 64) != 0) { inside = false; done(us); }
    }

    private void begin(byte head, byte first, long us) {
        // 从第 0 块画起的，是新的一张。那一位是 1 就是从第 0 块画起
        boolean top = (first & 128) != 0;
        if (vcl && top) flush(us);
        else if (vcl) alone = Integer.MIN_VALUE;
        // 上面的几块丢了，剩下的凑不成一张
        else if (!top) broken = true;
        if ((head & 31) == 5) key = true;
        vcl = true;
        room(5);
        buf[len] = buf[len + 1] = buf[len + 2] = 0;
        buf[len + 3] = 1;
        buf[len + 4] = head;
        len += 5;
    }

    /** 一段收齐了。发送的一头从不打结束记号、又总是一段就是一张时，不必多等下一张才知道 */
    private void done(long us) { if (marks == 0 && alone >= 3) flush(us); }

    private void add(byte[] b, int at, int n) {
        if (len + n > BIG) { broken = true; return; }
        room(n);
        System.arraycopy(b, at, buf, len, n);
        len += n;
    }

    private void room(int n) { if (len + n > buf.length) buf = Arrays.copyOf(buf, Math.max(len + n, buf.length * 2)); }

    private void flush(long us) {
        boolean good = vcl && !broken && !inside && (key || !wait);
        if (good) {
            if (key && !told) { told = true; out.frame('C', head(), 0); }
            frames++;
            long t = base + ticks * 100 / 9;
            // 两头的钟慢慢走开，就慢慢跟；差得多是那边重新计时了
            if (Math.abs(t - us) > JUMP) { base += us - t; t = us; } else base += (us - t) / 64;
            last = Math.max(t, last + 1);
            wait = false;
            out.frame(key ? 'K' : 'P', Arrays.copyOf(buf, len), last);
        } else { dropped++; wait = true; }
        len = 0;
        vcl = key = broken = inside = false;
    }

    private byte[] head() {
        byte[] h = new byte[8 + sps.length + pps.length];
        h[3] = h[7 + sps.length] = 1;
        System.arraycopy(sps, 0, h, 4, sps.length);
        System.arraycopy(pps, 0, h, 8 + sps.length, pps.length);
        return h;
    }

    /** 解码要用的参数。后面可能跟着另一段，也可能跟着没用的字节 */
    private void params(byte[] b, int at, int to) {
        while (at >= 0 && at < to) {
            int type = b[at] & 31, end = type == 7 ? H264.sps(b, at, to) : type == 8 ? H264.pps(b, at, to) : -1;
            if (end > 0) {
                byte[] now = Arrays.copyOfRange(b, at, end);
                if (type == 7 && !Arrays.equals(now, sps)) { sps = now; told = false; }
                if (type == 8 && !Arrays.equals(now, pps)) { pps = now; told = false; }
            }
            at = H264.next(b, end > 0 ? end : at + 1, to);
        }
    }
}
