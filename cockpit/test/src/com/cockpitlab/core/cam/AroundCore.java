package com.cockpitlab.core.cam;

import com.cockpitlab.core.json.Json;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** 环视里不用联网就能核对的部分：拼包、开停、找原因、拉直。和它们放在一个包里，才看得到里面。 */
public final class AroundCore {
    public interface Body { void run() throws Exception; }
    public interface To { void test(String name, Body b); }
    public interface Dir { java.io.File make() throws Exception; }

    private AroundCore() { }

    private static void eq(Object want, Object got) { if (!String.valueOf(want).equals(String.valueOf(got))) throw new AssertionError("应为 <" + want + ">，实际 <" + got + ">"); }
    private static void yes(boolean b, String why) { if (!b) throw new AssertionError(why); }

    // ------------------------------------------------------------ 拼包

    /** 造包、喂进去、记下出来的东西 */
    private static final class Ear implements Rtp.Out {
        final Rtp rtp = new Rtp(this);
        final StringBuilder kinds = new StringBuilder();
        final List<byte[]> data = new ArrayList<>();
        final List<Long> times = new ArrayList<>();
        int seq = 65530, ts = -6000, id = 77;
        long us = 1000000;

        @Override public void frame(char kind, byte[] b, long t) { kinds.append(kind); data.add(b); times.add(t); }

        byte[] pack(byte[] body, boolean end) {
            byte[] o = new byte[12 + body.length];
            o[0] = (byte) 0x80;
            o[1] = (byte) (96 | (end ? 128 : 0));
            o[2] = (byte) (seq >> 8);
            o[3] = (byte) seq;
            for (int i = 0; i < 4; i++) { o[4 + i] = (byte) (ts >> 24 - i * 8); o[8 + i] = (byte) (id >> 24 - i * 8); }
            System.arraycopy(body, 0, o, 12, body.length);
            seq = seq + 1 & 0xffff;
            return o;
        }

        void in(byte[] p) {
            // 真的收包缓冲比包大，后面是上一个包剩下的
            byte[] b = new byte[2048];
            Arrays.fill(b, (byte) 0x77);
            System.arraycopy(p, 0, b, 0, p.length);
            rtp.feed(b, p.length, us);
            us += 200;
        }

        void next() { ts += 3000; us += 33333; }
        String got() { String s = kinds.toString(); kinds.setLength(0); return s; }
    }

    /** 一段画面数据。key 是完整的一张；top 是从最上面画起 */
    private static byte[] nal(boolean key, boolean top, int n, int seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        b[0] = (byte) (key ? 0x65 : 0x41);
        b[1] = (byte) (b[1] & 127 | (top ? 128 : 0));
        return b;
    }

    private static List<byte[]> split(byte[] nal, int part) {
        List<byte[]> l = new ArrayList<>();
        for (int at = 1; at < nal.length; at += part) {
            int n = Math.min(part, nal.length - at);
            byte[] o = new byte[n + 2];
            o[0] = (byte) (nal[0] & 0xE0 | 28);
            o[1] = (byte) (nal[0] & 31 | (at == 1 ? 128 : 0) | (at + n == nal.length ? 64 : 0));
            System.arraycopy(nal, at, o, 2, n);
            l.add(o);
        }
        return l;
    }

    private static byte[] stap(byte[]... nals) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0x78);
        for (byte[] n : nals) { o.write(n.length >> 8); o.write(n.length); o.write(n, 0, n.length); }
        return o.toByteArray();
    }

    private static byte[] coded(byte[]... nals) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] n : nals) { o.write(0); o.write(0); o.write(0); o.write(1); o.write(n, 0, n.length); }
        return o.toByteArray();
    }

    private static byte[] tail(byte[] b, int... more) {
        byte[] o = Arrays.copyOf(b, b.length + more.length);
        for (int i = 0; i < more.length; i++) o[b.length + i] = (byte) more[i];
        return o;
    }

    private static void frame(Ear e, byte[] nal, int... drop) {
        List<byte[]> l = split(nal, 1000);
        for (int i = 0; i < l.size(); i++) {
            byte[] p = e.pack(l.get(i), i == l.size() - 1);
            boolean gone = false;
            for (int d : drop) gone |= d == i;
            if (!gone) e.in(p);
        }
        e.next();
    }

    /** 另一种编码器（x264）写的参数，长短、内容都和车上的不同 */
    private static final byte[] SPS2 = {0x67, 0x42, (byte) 0xc0, 0x1f, (byte) 0xd9, 0x00, (byte) 0xa0, 0x3d, (byte) 0xa1, 0x00, 0x00, 0x03, 0x00, 0x01, 0x00, 0x00, 0x03, 0x00, 0x3c, 0x0f, 0x18, 0x31, (byte) 0x92}, PPS2 = {0x68, (byte) 0xcb, (byte) 0x83, (byte) 0xcb, 0x20};

    public static void packets(To g) {
        g.test("参数：后面跟着没用的字节也量得准长短", () -> {
            for (byte[][] x : new byte[][][]{{H264.SPS, H264.PPS}, {SPS2, PPS2}}) {
                for (int[] junk : new int[][]{{}, {0}, {0, 0, 0}, {0x5a, 0x7f, 0xa4, 0xc9, 0xee, 0x13}, {255, 255}, {0x80}}) {
                    eq(x[0].length, H264.sps(tail(x[0], junk), 0, x[0].length + junk.length));
                    eq(x[1].length, H264.pps(tail(x[1], junk), 0, x[1].length + junk.length));
                }
                for (int n = 1; n < x[0].length - 1; n++) eq(-1, H264.sps(x[0], 0, n));
            }
        });

        g.test("一个包一段、几段合在一个包、一段拆成几个包，都拼得回来", () -> {
            Ear e = new Ear();
            byte[] k = nal(true, true, 5000, 1), p = nal(false, true, 700, 2), q = nal(false, true, 3000, 3);
            e.in(e.pack(tail(H264.SPS, 1, 2), false));
            e.in(e.pack(tail(H264.PPS, 0x5a, 0x7f, 0xa4, 0xc9, 0xee, 0x13), false));
            eq("", e.got());
            frame(e, k);
            eq("CK", e.got());
            yes(Arrays.equals(coded(H264.SPS, H264.PPS), e.data.get(0)), "参数不对");
            yes(Arrays.equals(coded(k), e.data.get(1)), "完整的一张不对");
            e.in(e.pack(p, true));
            e.next();
            eq("P", e.got());
            yes(Arrays.equals(coded(p), e.data.get(2)), "一个包的不对");
            frame(e, q);
            eq("P", e.got());
            yes(Arrays.equals(coded(q), e.data.get(3)), "拆开的不对");
            // 参数和画面合在一个包里，参数换了要再说一次
            byte[] k2 = nal(true, true, 600, 4);
            e.in(e.pack(stap(SPS2, PPS2, k2), true));
            eq("CK", e.got());
            yes(Arrays.equals(coded(SPS2, PPS2), e.data.get(4)), "新参数不对");
            // 参数没换就不再说
            e.next();
            e.in(e.pack(stap(SPS2, PPS2, k2), true));
            eq("K", e.got());
            eq(0L, e.rtp.lost);
        });

        g.test("一直没发参数：用车上录像程序的那一份", () -> {
            Ear e = new Ear();
            frame(e, nal(true, true, 100, 1));
            eq("CK", e.got());
            yes(Arrays.equals(coded(H264.SPS, H264.PPS), e.data.get(0)), "参数不对");
        });

        g.test("半路进来的：从完整的一张开始，前面的不要", () -> {
            Ear e = new Ear();
            for (int i = 0; i < 5; i++) frame(e, nal(false, true, 1500, i));
            eq("", e.got());
            frame(e, nal(true, true, 1500, 9));
            frame(e, nal(false, true, 1500, 9));
            eq("CKP", e.got());
        });

        g.test("编号和时刻绕回 0：不断、不乱，每张隔三十三毫秒", () -> {
            Ear e = new Ear();
            frame(e, nal(true, true, 3000, 1));
            for (int i = 0; i < 9; i++) frame(e, nal(false, true, 3000, i));
            eq("CKPPPPPPPPP", e.got());
            for (int i = 2; i < e.times.size(); i++) yes(Math.abs(e.times.get(i) - e.times.get(i - 1) - 33333) < 400, "隔了 " + (e.times.get(i) - e.times.get(i - 1)));
        });

        g.test("丢了一块：这张和后面的都不要，等下一张完整的", () -> {
            Ear e = new Ear();
            frame(e, nal(true, true, 5000, 1));
            frame(e, nal(false, true, 3000, 2));
            for (int lose = 0; lose < 3; lose++) {
                frame(e, nal(false, true, 3000, 3), lose);
                for (int i = 0; i < 6; i++) frame(e, nal(false, true, 3000, i));
                String s = e.got();
                yes(s.equals("CKP") || s.equals("KP") || s.isEmpty(), "花的也给出来了：" + s);
                frame(e, nal(true, true, 5000, 4));
                frame(e, nal(false, true, 800, 5));
                eq("KP", e.got());
            }
            eq(3L, e.rtp.lost);
        });

        g.test("完整的那张自己缺了一块：也不要，再等下一张", () -> {
            for (int lose = 0; lose < 5; lose++) {
                Ear e = new Ear();
                frame(e, nal(true, true, 5000, 1), lose);
                for (int i = 0; i < 4; i++) frame(e, nal(false, true, 2000, i));
                eq("", e.got());
                frame(e, nal(true, true, 5000, 2));
                eq("CK", e.got());
            }
        });

        g.test("一张分成上下两段的：丢了上半张，剩下的不算一张", () -> {
            Ear e = new Ear();
            e.in(e.pack(nal(true, true, 900, 1), false));
            e.in(e.pack(nal(true, false, 900, 2), true));
            eq("CK", e.got());
            yes(e.data.get(1).length == 1808, "两段没有拼在一起");
            e.next();
            e.pack(nal(true, true, 900, 3), false);
            byte[] low = e.pack(nal(true, false, 900, 4), true);
            e.us += 40000;
            e.in(low);
            e.next();
            for (int i = 0; i < 3; i++) frame(e, nal(false, true, 900, i));
            eq("", e.got());
        });

        g.test("来的次序乱了：不算丢，照样拼好", () -> {
            Ear e = new Ear(), f = new Ear();
            List<byte[]> l = new ArrayList<>();
            for (int n = 0; n < 12; n++) {
                List<byte[]> s = split(nal(n % 6 == 0, true, 4000, n), 1000);
                for (int i = 0; i < s.size(); i++) l.add(e.pack(s.get(i), i == s.size() - 1));
                e.next();
            }
            for (byte[] x : l) f.in(x);
            for (int i = 0; i + 1 < l.size(); i += 3) { byte[] t = l.get(i); l.set(i, l.get(i + 1)); l.set(i + 1, t); }
            // 头两个就反着来的话，第一张认不全，等第二张完整的
            e.in(l.get(1));
            for (int i = 0; i < l.size(); i++) if (i != 1) e.in(l.get(i));
            eq("CKPPPPPKPPPPP", f.got());
            eq("CKPPPPPKPPPPP", e.got());
            eq(0L, e.rtp.lost);
            for (int i = 0; i < e.data.size(); i++) yes(Arrays.equals(e.data.get(i), f.data.get(i)), "第 " + i + " 段不一样");
        });

        g.test("少的那个一直不来：三十毫秒后不等了，不会越攒越多", () -> {
            Ear e = new Ear();
            frame(e, nal(true, true, 900, 1));
            e.pack(nal(false, true, 900, 2), true);
            long at = e.us;
            int n = 0;
            while (e.rtp.lost == 0 && n++ < 40) { e.next(); e.us -= 28000; e.in(e.pack(nal(false, true, 900, 3), true)); }
            yes(e.rtp.lost == 1 && e.us - at < 45000, "等了 " + (e.us - at) + " 微秒，丢 " + e.rtp.lost);
            frame(e, nal(true, true, 900, 1));
            eq("CKK", e.got());
            // 一下子少了几千个，也是接着往下
            e.seq = e.seq + 5000 & 0xffff;
            frame(e, nal(false, true, 900, 1));
            frame(e, nal(true, true, 900, 1));
            eq("K", e.got());
            eq(5001L, e.rtp.lost);
        });

        g.test("从来不打“一张结束”的记号：看时刻变了就知道，认熟以后不用多等一张", () -> {
            Ear e = new Ear();
            for (int n = 0; n < 8; n++) {
                for (byte[] x : split(nal(n == 0, true, 2500, n), 1000)) e.in(e.pack(x, false));
                e.next();
                if (n < 3) eq(n == 0 ? "" : n == 1 ? "CK" : "P", e.got());
            }
            eq("PPPPPP", e.got());
        });

        g.test("包头带着别的东西、尾巴垫过：都去掉", () -> {
            Ear e = new Ear();
            byte[] k = nal(true, true, 500, 1), p = e.pack(k, true), o = new byte[p.length + 8 + 12 + 5];
            // 两个来源、一段两个字的扩展、垫了 5 个
            System.arraycopy(p, 0, o, 0, 12);
            o[0] = (byte) (0x80 | 16 | 32 | 2);
            o[12 + 8 + 3] = 2;
            System.arraycopy(k, 0, o, 12 + 8 + 12, k.length);
            o[o.length - 1] = 5;
            e.in(o);
            eq("CK", e.got());
            yes(Arrays.equals(coded(k), e.data.get(1)), "没去干净");
        });

        g.test("录像程序换了一个：旧的停了半秒才认新的；不是画面的包不理", () -> {
            Ear e = new Ear();
            frame(e, nal(true, true, 900, 1));
            Ear n = new Ear();
            n.id = 78;
            n.seq = 3;
            n.ts = 12345;
            byte[] x = n.pack(nal(true, true, 900, 2), true);
            // 收没收下要说得准：外面靠它数认得几个、认准是谁发来的
            eq(false, e.rtp.feed(x, x.length, e.us));
            eq(false, e.rtp.feed(new byte[]{1, 2, 3}, 3, e.us));
            eq(false, e.rtp.feed(new byte[40], 40, e.us));
            yes(Rtp.like(x, x.length) && !Rtp.like(new byte[40], 40) && !Rtp.like(x, 11), "认错了");
            frame(e, nal(false, true, 900, 1));
            eq("CKP", e.got());
            long was = e.times.get(2);
            e.us += 600000;
            eq(true, e.rtp.feed(x, x.length, e.us));
            eq("K", e.got());
            yes(e.times.get(3) > was + 500000, "时刻没有接上");
        });

        g.test("那边的钟快一点慢一点：一直跟着，差得多了重新对", () -> {
            for (int per : new int[]{3010, 2990}) {
                Ear e = new Ear();
                for (int i = 0; i < 9000; i++) { e.in(e.pack(nal(i % 15 == 0, true, 50, i), true)); e.ts += per; e.us += 33133; }
                long off = e.times.get(e.times.size() - 1) - e.us;
                yes(Math.abs(off) < 45000, "差了 " + off + " 微秒");
                for (int i = 2; i < e.times.size(); i++) yes(e.times.get(i) > e.times.get(i - 1), "时刻倒着走");
                e.ts += 90000 * 60;
                e.in(e.pack(nal(false, true, 50, 1), true));
                yes(Math.abs(e.times.get(e.times.size() - 1) - e.us) < 1000, "没有重新对");
            }
        });
    }

    // ------------------------------------------------------------ 开和停

    /** 照着 next() 说的做，记下来。那边几路合用一头的脾气也有（见 FakeCamcorder.Trouble.real），犯了忌讳当场报错 */
    private static final class Hand {
        private static final long AGES = 1L << 60;
        final AroundPlan p = new AroundPlan();
        final StringBuilder did = new StringBuilder();
        /** 一次录多久；开了多久才有画面 */
        long t = 1000000, life = 10800000, delay = 800;
        /** 这几路：程序在跑就是没有画面；一开就崩；一声不响就退（都是半秒后看出来）；请它停不理 */
        int dumb, crash, hush, deaf;
        /** 登录不进去 */
        boolean shut;
        /** 在那边跑着的，先开的在前。最早开的没了以后，别的从 still 起停住 */
        final List<Integer> there = new ArrayList<>();
        final long[] at = new long[4], still = {AGES, AGES, AGES, AGES};
        /** 刚没了的，各是什么时候没的：十几秒里位子还占着，一共只有四个。一声不响就退的没占上 */
        final List<Long> ghosts = new ArrayList<>();

        /** 过 ms 毫秒，每 50 毫秒看一次。画面 33 毫秒一张 */
        Hand run(long ms) {
            for (long end = t + ms; t < end; t += 50) {
                for (int i : new ArrayList<>(there)) {
                    if (sends(i)) p.heard(i, t);
                    if (!p.on(i) || t - at[i] < 500 || ((crash | hush) >> i & 1) == 0) continue;
                    boolean fall = (crash >> i & 1) != 0;
                    out(i);
                    if (fall) ghosts.add(t);
                    p.gone(i, fall, "自己退出了", t);
                }
                AroundPlan.Job j = p.next(t);
                if (j == null) continue;
                if (shut) { did("敲门"); p.away(t); continue; }
                did(j.toString());
                if (j.what == AroundPlan.Job.LOOK) p.found(there, t);
                else if (j.what == AroundPlan.Job.STOP) stop(j.i);
                else start(j.i);
            }
            return this;
        }

        private boolean sends(int i) { return (dumb >> i & 1) == 0 && t - at[i] >= delay && t < still[i]; }

        private void start(int i) {
            yes(!there.contains(i), "旧的还在跑，就又开了第 " + i + " 路：" + did);
            for (int k : there) yes(still[k] == AGES && (p.on(k) || (deaf >> k & 1) != 0), "第 " + k + " 路停住了还在那边，就开了第 " + i + " 路，以后哪一路都开不成了：" + did);
            ghosts.removeIf(x -> t - x > 16300);
            yes(there.size() + ghosts.size() < 4, "在跑 " + there.size() + " 路，刚没的还占着 " + ghosts.size() + " 个位子，又去开第 " + i + " 路：" + did);
            yes(!there.isEmpty() || ghosts.isEmpty(), "那边一路都没有在跑，刚没的还占着位子，又去开第 " + i + " 路，整台车机会卡住：" + did);
            p.begun(i, t, life);
            at[i] = t;
            still[i] = AGES;
            there.add(i);
        }

        private void stop(int i) {
            boolean was = there.contains(i);
            if (was && (deaf >> i & 1) != 0) { p.stuck(i, t); return; }
            for (int k : there) yes(there.indexOf(i) != 0 || k == i || still[k] != AGES || (deaf >> k & 1) != 0, "别的还在录，就停了最早开的第 " + i + " 路：" + did);
            out(i);
            if (was) ghosts.add(t);
            p.stopped(i, t, was);
        }

        /** 这一路没了。最早开的那一路没了，别的过一秒都停住 */
        void out(int i) {
            if (there.indexOf(i) == 0 && at[i] + delay <= t) for (int k : there) still[k] = Math.min(still[k], t + 1000);
            there.remove((Integer) i);
        }

        /** 它自己退出了，应用看出来了 */
        void die(int i) { if (there.contains(i)) ghosts.add(t); out(i); p.gone(i, true, "退出了", t); }

        private void did(String s) { did.append(did.length() == 0 ? "" : " ").append(s).append('@').append((t - 1000000) / 100 / 10.0); }
        String did() { String s = did.toString(); did.setLength(0); return s; }
        /** 只要开和停，不要“看一眼” */
        String acts() { return did().replaceAll("看@[0-9.]+ ?", "").trim(); }
        /** 到现在开了几次、停了几次 */
        int count(String what) { return did.toString().split(what, -1).length - 1; }
    }

    public static void plan(To g) {
        g.test("没人看就什么也不做；有人看马上开，走了以后再留十分钟，这期间回来看不用重开", () -> {
            Hand h = new Hand();
            eq("", h.run(60000).did());
            h.p.join(2, h.t);
            h.run(50);
            eq("开2@60.0", h.did());
            h.run(60000);
            yes(h.p.alive(2, h.t), "没在播");
            h.p.leave(2, h.t);
            h.run(300000);
            h.p.join(2, h.t);
            h.run(5000);
            h.p.leave(2, h.t);
            h.run(599000);
            eq("", h.did());
            h.run(3000);
            eq("停2@1025.1", h.did());
            yes(!h.p.busy() && !h.p.dirty(), "停了还没放手");
        });

        g.test("四路一起要：从后面那一路开起，一次只开一路，隔两秒多；头一路不出画面就先换别的，后面的只等它四秒", () -> {
            Hand h = new Hand();
            // 差不多同时要的，不管谁先谁后
            for (int i = 3; i >= 0; i--) h.p.join(i, h.t + 3 - i);
            h.run(7000);
            eq("开3@0.0 开2@2.2 开1@4.4 开0@6.6", h.did());
            h = new Hand();
            h.dumb = 8;
            for (int i = 0; i < 4; i++) h.p.join(i, h.t + i);
            // 停掉以后那边一路也没有，等位子都空出来
            h.run(27000);
            eq("开3@0.0 停3@8.0 开2@25.5", h.did());
            yes(h.p.alive(2, h.t), "换了一路也没有画面");
            h = new Hand();
            h.dumb = 4;
            for (int i = 0; i < 4; i++) h.p.join(i, h.t + i);
            h.run(10000);
            eq("开3@0.0 开2@2.2 开1@6.2 开0@8.4", h.did());
        });

        g.test("已经开着几路，又有人要一路：新要的先开", () -> {
            Hand h = new Hand();
            h.p.join(2, h.t);
            h.p.join(3, h.t);
            h.run(1500);
            h.p.join(0, h.t);
            h.run(4000);
            eq("开3@0.0 开0@2.2 开2@4.4", h.did());
        });

        g.test("几路都开不成：轮着来，不会老是那两路占着", () -> {
            Hand h = new Hand();
            h.dumb = 15;
            for (int i = 0; i < 4; i++) h.p.join(i, h.t + i);
            h.run(280000);
            String s = h.did().replaceAll("停\\S+ ?", "");
            yes(s.matches("开3@\\S+ 开2@\\S+ .*"), s);
            // 每一路的第二次，都排在别的路第三次之前
            int[] n = new int[4];
            for (String x : s.split(" ")) if (x.startsWith("开")) {
                int i = x.charAt(1) - '0', least = Math.min(Math.min(n[0], n[1]), Math.min(n[2], n[3]));
                yes(n[i] <= least + 1, "第 " + i + " 路抢在前面：" + s);
                n[i]++;
            }
            yes(Math.min(Math.min(n[0], n[1]), Math.min(n[2], n[3])) >= 2, "有一路一直轮不上：" + s);
        });

        g.test("打转向要的那一路排到最前面，只是热着的让一让", () -> {
            Hand h = new Hand();
            h.p.warm(0, true, h.t);
            h.p.warm(1, true, h.t);
            h.p.join(3, h.t);
            h.run(100);
            h.p.join(1, h.t);
            h.run(5000);
            eq("开3@0.0 开1@2.2 开0@4.4", h.did());
        });

        g.test("一声不响就退：歇两秒半就再来，头几次快，后面越来越稀，一直不放弃", () -> {
            Hand h = new Hand();
            // 旁边有一路好好的，只有这一路开不成：不连累别的
            h.p.join(3, h.t);
            h.run(15000);
            h.did();
            h.hush = 1;
            h.p.join(0, h.t);
            h.run(100000);
            eq("开0@15.0 开0@18.0 开0@21.0 开0@24.5 开0@30.0 开0@38.5 开0@51.0 开0@71.5 开0@102.0", h.did());
            yes(!h.p.dead(h.t), "别的路好好的，不是要重启车机");
            yes(h.p.held(h.t) == null, "别的路好好的，不该全停手：" + h.p.held(h.t));
            h.run(1800000);
            yes(h.count("开0") >= 55, "放弃了，半小时只试了 " + h.count("开0") + " 次");
            h.did();
            h.hush = 0;
            h.run(31000);
            yes(h.p.alive(0, h.t), "好了也没有画面");
            eq(null, h.p.why(0));
            h.run(11000);
            eq(0, h.p.tries(0));
        });

        g.test("一开就崩，别的路好好的：位子没占满，歇两秒半就再开；加上它正好满四个，就等它的位子空出来，人点了也不提前", () -> {
            Hand h = new Hand();
            h.p.join(3, h.t);
            h.run(15000);
            h.did();
            h.crash = 1;
            h.p.join(0, h.t);
            h.run(1000);
            yes(!h.p.crowded(h.t), "还有空位子");
            h.crash = 0;
            h.run(5000);
            eq("开0@15.0 开0@18.0", h.did());
            yes(h.p.alive(0, h.t), "没开成");
            // 三路都站稳、早先崩的那个位子也空出来以后，第四路崩了
            h.p.join(1, h.t);
            h.run(15000);
            h.crash = 4;
            h.p.join(2, h.t);
            h.run(1000);
            yes(h.p.crowded(h.t), "占满了，说得出来");
            h.p.nudge(2, h.t);
            h.crash = 0;
            h.run(20000);
            eq("开1@21.0 开2@36.0 开2@54.0", h.did());
            for (int i = 0; i < 4; i++) yes(h.p.alive(i, h.t), "第 " + i + " 路没有画面");
            yes(!h.p.crowded(h.t), "都好了还说占满了");
        });

        g.test("连着崩几路：每一路的位子都要等，先空出来的先用", () -> {
            Hand h = new Hand();
            h.p.join(3, h.t);
            h.run(15000);
            h.did();
            h.crash = 7;
            h.p.join(2, h.t);
            h.p.join(1, h.t + 2000);
            h.p.join(0, h.t + 4000);
            h.run(9000);
            h.crash = 0;
            h.run(40000);
            // 一路在跑，崩了的最多占三个：第四次开要等头一个空出来
            eq("开0@15.0 开1@18.0 开2@21.0 开0@33.0 开1@36.0 开2@39.0", h.did());
            for (int i = 0; i < 4; i++) yes(h.p.alive(i, h.t), "第 " + i + " 路没有画面");
        });

        g.test("崩的时候别的一路也没在跑：哪一路都歇十七秒半再开，不然整台车机会卡住；没崩过的先开", () -> {
            Hand h = new Hand();
            h.crash = 8;
            for (int i = 0; i < 4; i++) h.p.join(i, h.t);
            h.run(2000);
            yes(h.p.crowded(h.t), "都得歇着");
            h.p.nudge(1, h.t);
            h.crash = 0;
            h.run(24500);
            eq("开3@0.0 开2@18.0 开1@20.2 开0@22.4 开3@24.6", h.did());
            for (int i = 0; i < 4; i++) yes(h.p.alive(i, h.t), "第 " + i + " 路没有画面");
        });

        g.test("哪一路都一声不响就退，过了半分钟还是这样：只有重启车机了，说得出来；也一直在试", () -> {
            Hand h = new Hand();
            h.hush = 15;
            h.p.join(0, h.t);
            h.p.join(2, h.t);
            h.run(28000);
            yes(!h.p.dead(h.t), "说早了");
            h.run(40000);
            yes(h.p.dead(h.t), "没说：" + h.did);
            h.did();
            h.run(1800000);
            yes(h.count("开") >= 20, "不试了，半小时只试了 " + h.count("开") + " 次");
            h.hush = 0;
            h.run(200000);
            yes(!h.p.dead(h.t) && h.p.alive(0, h.t) && h.p.alive(2, h.t), "好了还说不行");
        });

        g.test("只是热着的，没成的也一直会再试，只是更稀；有人要看就快起来", () -> {
            Hand h = new Hand();
            h.p.join(3, h.t);
            h.run(15000);
            h.did();
            h.hush = 4;
            h.p.warm(2, true, h.t);
            h.run(3600000);
            int n = h.count("开2");
            yes(n >= 30 && n <= 40, "一小时试了 " + n + " 次");
            h.did();
            // 刚没成过，本来要等两分钟
            h.p.join(2, h.t);
            h.run(5100);
            eq(1, h.count("开2"));
            // 开得成了
            h.hush = 0;
            h.run(31000);
            yes(h.p.alive(2, h.t), "好了也没有画面");
        });

        g.test("人点了、转向灯亮了：次数清零，马上再来", () -> {
            Hand h = new Hand();
            h.p.join(3, h.t);
            h.run(15000);
            h.hush = 1;
            h.p.warm(0, true, h.t);
            h.run(300000);
            yes(h.p.tries(0) >= 6, "没试够");
            h.did();
            h.run(1000);
            eq("", h.did());
            h.hush = 0;
            h.p.nudge(0, h.t);
            eq(0, h.p.tries(0));
            h.run(1500);
            yes(h.did().startsWith("开0") && h.p.alive(0, h.t), "没有马上开");
        });

        g.test("程序在跑就是没有画面：等八秒，轻轻停掉，歇一下再开", () -> {
            Hand h = new Hand();
            h.dumb = 1;
            h.p.join(0, h.t);
            h.run(26000);
            eq("开0@0.0 停0@8.0 开0@25.5", h.did());
            eq("请它录了，但没有画面过来", h.p.why(0));
            h.dumb = 0;
            h.run(1000);
            eq(null, h.p.why(0));
            // 别的路在跑，不用等那么久
            h.dumb = 2;
            h.p.join(1, h.t);
            h.run(12000);
            eq("开1@27.7 停1@35.8 开1@38.3", h.did());
        });

        g.test("播着播着停住了：一秒就不算有画面，三秒没好就停掉重开；没等到三秒自己又好了的，不动它", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.run(30000);
            h.did();
            h.dumb = 1;
            h.run(900);
            yes(h.p.alive(0, h.t), "才不到一秒");
            h.run(200);
            yes(!h.p.alive(0, h.t) && h.p.came(0), "一秒没有新的一张了，还当它有画面");
            h.run(1500);
            h.dumb = 0;
            yes(h.p.heard(0, h.t), "停住以后又来了，要说一声");
            h.run(5000);
            eq("", h.did());
            h.dumb = 1;
            h.run(3100);
            eq("停0@40.6", h.did());
            eq("画面断了", h.p.why(0));
            h.dumb = 0;
            h.run(20000);
            eq("开0@58.1", h.did());
            yes(h.p.alive(0, h.t), "没恢复");
        });

        g.test("播得好好的忽然崩了：别的路在跑，歇两秒半马上重开；只有它一路，等位子空出来", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.run(20000);
            h.die(0);
            yes(h.p.came(0) && !h.p.alive(0, h.t), "来过画面，现在没有");
            h.run(18000);
            eq("开0@0.0 开0@37.5", h.did());
            h.p.join(1, h.t);
            h.run(12000);
            h.die(1);
            h.run(2600);
            eq("开1@39.7 开1@52.5", h.did());
            // 没开着的说它没了，不算数
            h.p.gone(2, false, "乱说", h.t);
            eq(null, h.p.why(2));
        });

        g.test("停要一路一路来，中间隔开，后开的先停；有一路正在开的时候不停别的", () -> {
            Hand h = new Hand();
            for (int i = 0; i < 4; i++) h.p.join(i, h.t + i);
            h.run(20000);
            h.did();
            for (int i = 0; i < 4; i++) h.p.leave(i, h.t);
            h.run(599000);
            h.p.warm(3, true, h.t);
            h.run(12000);
            eq("停0@620.0 停1@622.5 停2@625.0", h.did());
            yes(h.p.alive(3, h.t), "热着的也停了");
            h = new Hand();
            h.p.join(1, h.t);
            h.run(3000);
            h.p.join(0, h.t);
            h.run(5000);
            h.dumb = 4;
            h.p.stay(false);
            h.p.leave(0, h.t);
            h.p.join(2, h.t);
            h.run(5000);
            // 第三路开着还没有画面，等它四秒
            eq("开1@0.0 开0@3.0 开2@8.0 停0@12.0", h.did());
        });

        g.test("最早开的那一路没人看了，别的还要用：不停它，等别的都停了才停", () -> {
            Hand h = new Hand();
            h.p.stay(false);
            h.p.join(2, h.t);
            h.run(3000);
            h.p.join(1, h.t);
            h.run(3000);
            h.p.join(0, h.t);
            h.run(10000);
            eq("开2@0.0 开1@3.0 开0@6.0", h.did());
            h.p.leave(2, h.t);
            h.run(600000);
            eq("", h.did());
            yes(h.p.alive(0, h.t) && h.p.alive(1, h.t) && h.p.alive(2, h.t) && h.p.easy(h.t), "别的跟着断了");
            h.p.leave(1, h.t);
            h.run(5000);
            eq("停1@619.0", h.did());
            h.p.leave(0, h.t);
            h.run(20000);
            eq("停0@624.0 停2@626.5", h.did());
            yes(!h.p.busy(), "还有事");
        });

        g.test("只有最早开的那一路停住了：没人看着就几路一起重开；有人正看着别的，忍二十秒，五分钟里只来一次", () -> {
            Hand h = new Hand();
            for (int i = 1; i < 4; i++) h.p.warm(i, true, h.t);
            h.run(20000);
            h.did();
            h.dumb = 8;
            h.run(9000);
            h.dumb = 0;
            h.run(40000);
            eq("停1@23.0 停2@25.5 停3@28.0 开2@45.5 开1@47.7 开3@49.9", h.did());
            for (int i = 1; i < 4; i++) yes(h.p.alive(i, h.t), "第 " + i + " 路没回来");
            h = new Hand();
            for (int i = 1; i < 4; i++) h.p.join(i, h.t);
            h.run(20000);
            h.did();
            h.dumb = 8;
            h.run(22000);
            eq("", h.did());
            yes(h.p.alive(1, h.t) && h.p.alive(2, h.t), "正看着的断了");
            h.run(40000);
            yes(h.did().startsWith("停1@43.0 停2@45.5 停3@48.0 开2@65.5"), "没有一起重开");
            // 那一路还是不行，别的路好好的：只管它自己
            h.run(600000);
            yes(h.count("开1") + h.count("开2") == 0 && h.count("停3") > 10 && h.p.alive(1, h.t) && h.p.alive(2, h.t), "连累了别的：" + h.did);
        });

        g.test("接连开不成、一路画面都没有：像是硬件被拖住了，停手 25 秒，再不行停得更久；说得出为什么", () -> {
            Hand h = new Hand();
            h.hush = 15;
            h.p.join(0, h.t);
            h.run(15600);
            eq(5, h.count("开"));
            yes(h.p.held(h.t) != null && h.p.held(h.t).contains("接连 5 次没开成"), "没停手：" + h.p.held(h.t));
            h.did();
            h.run(24000);
            eq("", h.did());
            h.run(60000);
            yes(h.p.held(h.t) != null && h.p.held(h.t).contains("先停手 50 秒"), "第二次没有停更久：" + h.p.held(h.t));
            // 有人来看，也不马上往上撞，但不超过 25 秒
            h.did();
            h.hush = 0;
            h.p.join(1, h.t);
            h.p.nudge(1, h.t);
            h.run(25000);
            yes(h.p.alive(1, h.t) && h.p.alive(0, h.t), "停手完没有接着来：" + h.did);
        });

        g.test("几路画面一起断了：也停手；一路一路断的不算", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.p.join(1, h.t);
            h.run(20000);
            h.did();
            h.die(0);
            h.run(500);
            h.die(1);
            yes(h.p.held(h.t) != null && h.p.held(h.t).contains("几路画面一起断了"), "没停手");
            h.run(24000);
            eq("", h.did());
            h.run(6000);
            eq("开1@45.5 开0@47.7", h.did());
            h.run(20000);
            h.die(0);
            h.run(10000);
            h.die(1);
            eq(null, h.p.held(h.t));
        });

        g.test("最早开的那一路自己没了，别的跟着都停住：先停手看它们回不回得来，再一路一路停干净，歇够了才开", () -> {
            Hand h = new Hand();
            for (int i = 0; i < 4; i++) h.p.join(i, h.t + i);
            h.run(20000);
            h.did();
            h.die(3);
            h.run(10000);
            yes(h.p.held(h.t) != null && h.p.held(h.t).contains("几路画面一起断了"), "没停手");
            h.run(25000);
            eq("停0@49.0 停1@51.5 停2@54.0", h.did());
            yes(h.p.anew(), "没说要一起重开");
            h.run(30000);
            eq("开3@71.5 开2@73.7 开1@75.9 开0@78.1", h.did());
            for (int i = 0; i < 4; i++) yes(h.p.alive(i, h.t), "第 " + i + " 路没回来");
            yes(!h.p.anew(), "都好了还说要重开");
            // 停手的时候自己都回来了：什么也不动
            h.dumb = 15;
            h.run(15000);
            h.dumb = 0;
            h.run(60000);
            eq("", h.did());
        });

        g.test("停不掉的：停手 25 秒再请一次，还不理就放着，别的路照常开；它比别的开得早，就等别的都停了再请", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.run(20000);
            h.did();
            h.deaf = 1;
            h.p.stay(false);
            h.p.leave(0, h.t);
            h.run(4000);
            eq("停0@23.0", h.did());
            yes(h.p.held(h.t).contains("停不掉"), "没停手");
            h.p.join(1, h.t);
            h.run(23000);
            eq("", h.did());
            h.deaf = 3;
            h.run(600000);
            // 放着的那一路，一分钟看一眼是不是自己没了
            yes(h.count("看") == 9, "看了 " + h.count("看") + " 次");
            eq("停0@48.0 开1@48.1", h.acts());
            yes(h.p.alive(1, h.t), "别的路也没有画面");
            h.deaf = 0;
            h.run(200000);
            eq("", h.acts());
            h.p.leave(1, h.t);
            h.run(10000);
            eq("停1@850.0 停0@852.5", h.acts());
            yes(!h.p.busy(), "还有事");
            // 后开的停不掉：隔 25 秒、1 分钟、2 分钟、5 分钟再请
            h = new Hand();
            h.p.join(1, h.t);
            h.p.join(0, h.t);
            h.run(20000);
            h.did();
            h.deaf = 1;
            h.dumb = 1;
            h.run(600000);
            eq("停0@23.0 停0@48.0 停0@108.0 停0@228.0 停0@528.0", h.did());
            yes(h.p.alive(1, h.t), "连累了别的路");
            h.deaf = 0;
            h.run(210000);
            h.dumb = 0;
            h.run(5000);
            eq("停0@828.0 开0@830.5", h.did());
            // 停不掉，可画面自己又回来了：接着用
            h.deaf = h.dumb = 1;
            h.run(5000);
            h.dumb = 0;
            h.run(600000);
            eq("停0@838.0", h.did());
            yes(h.p.alive(0, h.t) && h.p.alive(1, h.t), "没接着用");
        });

        g.test("停不掉，可画面还在来：有人要看就接着用，不重开", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.run(20000);
            h.did();
            h.deaf = 1;
            h.p.renew(0, h.t);
            h.run(500);
            eq("停0@20.0", h.did());
            yes(h.p.alive(0, h.t), "画面还在来，却说没有");
            h.run(31000);
            eq("停0@45.0", h.did());
            yes(h.p.alive(0, h.t) && h.p.held(h.t) == null, "又请了一次，不该让大家都跟着停手");
            h.deaf = 0;
            h.run(80000);
            eq("停0@105.0 开0@122.5", h.did());
        });

        g.test("原厂在用：不开、不停、不重试；用完一秒半重新来过，没成的次数不算", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.run(20000);
            h.did();
            yes(h.p.factory(true, h.t) && !h.p.factory(true, h.t), "变没变说得不对");
            // 它一用，画面就断了，程序也退了
            h.run(1000);
            h.die(0);
            h.p.join(1, h.t);
            h.run(120000);
            eq("", h.did());
            yes(h.p.held(h.t) == null && h.p.tries(0) == 0, "算到它头上了");
            h.p.factory(false, h.t);
            h.run(1400);
            eq("", h.did());
            h.run(5000);
            eq("开1@142.5 开0@144.7", h.did());
            yes(h.p.alive(0, h.t) && h.p.alive(1, h.t), "没恢复");
        });

        g.test("原厂用完，几路程序还在、画面都停着：等四秒，没接上就停干净、歇够了再开，不当成硬件坏了", () -> {
            Hand h = new Hand();
            h.p.warm(0, true, h.t);
            h.p.warm(1, true, h.t);
            h.run(20000);
            h.did();
            h.p.factory(true, h.t);
            h.dumb = 3;
            h.run(30000);
            h.p.factory(false, h.t);
            h.run(1000);
            eq("", h.did());
            h.dumb = 0;
            // 自己接上了，不动它
            h.run(10000);
            eq("", h.did());
            h.p.factory(true, h.t);
            h.dumb = 3;
            h.run(60000);
            h.p.factory(false, h.t);
            h.run(8000);
            h.dumb = 0;
            h.run(25000);
            eq("停0@125.0 停1@127.5 开1@145.0 开0@147.2", h.did());
            eq(null, h.p.held(h.t));
            yes(h.p.alive(0, h.t) && h.p.alive(1, h.t), "没恢复");
        });

        g.test("原厂用完，有一路停着还没接上：先不开别的。它接上了马上开，接不上就停干净、歇够了再开", () -> {
            for (boolean back : new boolean[]{true, false}) {
                Hand h = new Hand();
                h.p.join(3, h.t);
                h.run(20000);
                h.p.factory(true, h.t);
                h.still[3] = h.t;
                h.run(5000);
                h.p.join(2, h.t);
                h.did();
                h.p.factory(false, h.t);
                h.run(2500);
                eq("", h.did());
                if (back) h.still[3] = Hand.AGES;
                h.run(back ? 400 : 60000);
                eq(back ? "开2" : "停3 开2 开3", h.did().replaceAll("@[0-9.]+", ""));
                yes(h.run(5000).p.alive(2, h.t) && h.p.alive(3, h.t), "没有都好");
            }
        });
        g.test("准备开的那一会儿，别的哪一路没了声响、看的人走了、原厂用起来了：先不开", () -> {
            Hand h = new Hand();
            h.p.join(3, h.t);
            h.run(20000);
            h.p.join(2, h.t);
            yes(h.p.ready(2, h.t) && !h.p.ready(1, h.t), "没人看的也说能开，或者该开的不让开");
            yes(!h.p.ready(2, h.t + 400), "第 3 路 0.4 秒没有画面了，还去开第 2 路");
            h.p.factory(true, h.t);
            yes(!h.p.ready(2, h.t), "原厂用着，还去开");
        });
        g.test("一路崩了，另一路正好也没了：说不清谁先，也歇够了再开", () -> {
            Hand h = new Hand();
            h.p.join(3, h.t);
            h.run(20000);
            h.crash = 1 << 2;
            h.p.join(2, h.t);
            h.run(700);
            h.crash = 0;
            long from = h.t;
            h.did();
            h.die(3);
            h.run(16000);
            eq("", h.did());
            h.run(12000);
            yes(h.p.alive(2, h.t) && h.p.alive(3, h.t), "歇够了也没开：" + h.did());
        });
        g.test("停不掉的后来自己没了：看得出来，再开它就是新的，要停马上能停", () -> {
            Hand h = new Hand();
            h.p.join(3, h.t);
            h.run(5000);
            h.p.join(2, h.t);
            h.run(20000);
            h.deaf = 1 << 3;
            h.still[3] = h.still[2] = h.t;
            h.run(60000);
            yes(h.there.contains(3), "不该停得掉");
            h.there.remove((Integer) 3);
            h.deaf = 0;
            h.run(200000);
            yes(h.p.alive(2, h.t) && h.p.alive(3, h.t), "没有都好：" + h.did());
            h.p.leave(2, h.t);
            h.p.leave(3, h.t);
            h.p.stay(false);
            h.run(15000);
            yes(h.there.isEmpty() && !h.p.dirty(), "没停干净" + h.there);
        });
        g.test("原厂用了又用（低速打转向）：只是热着的等它消停十秒，有人等着看的一秒半就来", () -> {
            Hand h = new Hand();
            h.p.warm(3, true, h.t);
            h.p.warm(0, true, h.t);
            h.run(20000);
            h.did();
            for (int i = 0; i < 2; i++) {
                h.p.factory(true, h.t);
                h.die(0);
                h.run(5000);
                h.p.factory(false, h.t);
                if (i == 0) { h.run(1000); eq("", h.did()); }
            }
            h.p.join(2, h.t);
            h.run(1600);
            eq("开2@32.5", h.did());
            h.run(7000);
            eq("", h.did());
            h.run(2000);
            eq("开0@41.0", h.did());
            // 它一用，我们的全没了：那边一路也不剩，人等着看也要等位子空出来
            h.p.factory(true, h.t);
            for (int i : new int[]{0, 2, 3}) h.die(i);
            h.run(3000);
            h.p.factory(false, h.t);
            h.run(16000);
            eq("开2@59.1", h.did());
        });

        g.test("换新的接着录：停掉、歇一下再开，不算没成", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.run(20000);
            h.p.renew(0, h.t);
            h.run(19000);
            eq("开0@0.0 停0@20.0 开0@37.5", h.did());
            eq(null, h.p.why(0));
            eq(0, h.p.tries(0));
        });

        g.test("录满之前换新的：一次三小时。最早开的那一路快满了就几路一起换，没人看就早二十分钟，有人看着就到最后半分钟", () -> {
            Hand h = new Hand();
            h.p.warm(1, true, h.t);
            h.p.warm(2, true, h.t);
            h.run(10800000);
            eq("开2@0.0 开1@2.2 停1@9600.0 停2@9602.5 开2@9620.0 开1@9622.2", h.did());
            h = new Hand();
            h.p.warm(1, true, h.t);
            h.run(3000);
            h.p.join(0, h.t);
            h.run(10800000);
            eq("开1@0.0 开0@3.0 停0@10770.0 停1@10772.5 开0@10790.0 开1@10792.2", h.did());
            eq(null, h.p.why(0));
            yes(!h.p.anew(), "好好换的，不用说什么");
            // 画面文件会变大的，一次五分钟
            h = new Hand();
            h.life = 300000;
            h.p.join(0, h.t);
            h.run(300000);
            eq("开0@0.0 停0@270.0 开0@287.5", h.did());
        });

        g.test("不着急的事：有哪一路快要动了就不做", () -> {
            Hand h = new Hand();
            yes(h.p.free(h.t + 3000), "什么也没有，怎么不能做");
            h.dumb = 1;
            h.p.join(0, h.t);
            yes(!h.p.free(h.t + 3000), "正要开");
            h.run(1000);
            yes(h.p.free(h.t + 3000), "都开着");
            // 第二路要等上一路开了两秒多才开
            h.p.join(1, h.t);
            yes(!h.p.free(h.t + 3000) && h.p.free(h.t + 1000), "第二路在等");
            h.p.factory(true, h.t);
            yes(!h.p.free(h.t + 1000), "原厂用着，别去打扰");
        });

        g.test("登录不进去：哪一路都办不了，越试越慢；有人点就马上再试，登录上了接着办", () -> {
            Hand h = new Hand();
            h.shut = true;
            h.p.join(0, h.t);
            h.p.join(1, h.t);
            h.run(30000);
            eq("敲门@0.0 敲门@2.5 敲门@5.0 敲门@8.0 敲门@13.0 敲门@21.0", h.did());
            h.p.nudge(0, h.t);
            h.run(100);
            eq("敲门@30.0", h.did());
            h.shut = false;
            h.p.home();
            h.p.nudge(0, h.t);
            h.run(3000);
            eq("开1@30.1 开0@32.3", h.did());
        });

        g.test("登录断了，程序跟着没了：不算没成，歇一下再一路一路重开", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.p.join(2, h.t + 1);
            h.run(20000);
            h.did();
            h.there.clear();
            for (int i = 0; i < 4; i++) h.p.cut(i, "断开过", h.t);
            eq(0, h.p.tries(0));
            eq("断开过", h.p.why(0));
            h.run(21000);
            eq("开2@37.5 开0@39.7", h.did());
            yes(h.p.alive(0, h.t) && h.p.alive(2, h.t) && h.p.held(h.t) == null, "没都回来");
        });

        g.test("上次没来得及停的：过一会儿去看清谁先开的，一路一路停，最早开的最后停；有人先来看，也先停干净再开", () -> {
            Hand h = new Hand();
            h.there.addAll(Arrays.asList(2, 0, 3, 1));
            h.dumb = 15;
            h.p.leftover(h.t + 20000, h.t + 10860000, false);
            h.run(30000);
            eq("看@20.0 停1@20.0 停3@22.5 停0@25.0 停2@27.5", h.did());
            yes(!h.p.dirty(), "停了还没放手");
            h = new Hand();
            h.there.addAll(Arrays.asList(3, 1));
            h.dumb = 15;
            h.p.leftover(h.t + 20000, h.t + 10860000, false);
            h.run(2000);
            h.p.join(3, h.t);
            h.run(5000);
            h.dumb = 0;
            h.run(20000);
            // 本来就没在跑的，只删文件，不用歇
            eq("看@2.0 停1@2.0 停3@4.5 停0@7.0 停2@7.1 开3@22.0", h.did());
            // 一直登录不进去，录满的时候它们自己也停了，不用再管
            h = new Hand();
            h.shut = true;
            h.p.leftover(h.t + 20000, h.t + 1860000, false);
            h.run(1900000);
            yes(!h.p.dirty(), "早就自己停了，还惦记着");
            h.did();
            h.run(600000);
            eq("", h.did());
        });

        g.test("上一个进程刚走（换新版、崩了）：说不准它开的什么时候没的，都当刚没，等位子空出来再开；开机以前的不用等", () -> {
            for (boolean near : new boolean[]{true, false}) {
                Hand h = new Hand();
                h.p.leftover(h.t + 20000, h.t + 10860000, near);
                h.run(1000);
                h.p.join(0, h.t);
                h.run(25000);
                // 一路也没找着：删掉文件就能开
                eq(near ? "看@1.0 开0@18.5" : "看@1.0 开0@1.0", h.did().replaceAll("停\\S+ ?", "").trim());
            }
            // 知道是什么时候停的
            Hand h = new Hand();
            h.p.full(h.t - 10000);
            h.p.join(0, h.t);
            yes(h.p.crowded(h.t) && h.p.lastEnd() == h.t - 10000, "不知道位子还占着");
            h.run(9000);
            eq("开0@7.5", h.did());
            yes(h.p.running(), "在跑的没有数进去");
        });

        g.test("要开的时候发现那边有想不到的在跑：看清楚，都停掉再开", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.run(5000);
            h.did();
            // 鸣野以为只有一路，那边还有一路更早开的
            h.there.add(0, 2);
            h.p.doubt(h.t + 10860000);
            h.p.join(1, h.t);
            h.run(10000);
            eq("看@5.0 停0@5.0 停2@7.5 停3@10.0", h.did());
            h.run(20000);
            yes(h.p.alive(0, h.t) && h.p.alive(1, h.t), "没都回来");
        });

        g.test("车机睡了一觉：钟往前跳了，不当成画面断了", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.run(20000);
            h.did();
            h.t += 3600000;
            h.at[0] += 3600000;
            h.p.slept(3600000, h.t);
            h.dumb = 1;
            h.run(900);
            h.dumb = 0;
            h.run(5000);
            eq("", h.did());
        });

        g.test("功能关了：没人看的不再留着；正看着的等他走", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.p.warm(1, true, h.t);
            h.run(10000);
            h.did();
            h.p.warm(1, false, h.t);
            h.p.stay(false);
            h.run(10000);
            eq("停1@13.0", h.did());
            h.p.leave(0, h.t);
            h.run(4000);
            eq("停0@23.0", h.did());
        });

        g.test("乱来五百场：谁来看，哪一路崩、停住、停不掉，原厂什么时候用，登录断不断，都随便。实车上那几样忌讳一样不碰，闹完了自己都好，关了都停干净", () -> {
            for (long s = 1; s <= 500; s++) { String r = AroundStorm.run(s); yes(r == null, r); }
        });
        g.test("退出：不管谁在看，都停，一路一路来；停手的时候也停", () -> {
            Hand h = new Hand();
            h.p.join(0, h.t);
            h.p.warm(3, true, h.t);
            h.run(5000);
            h.did();
            h.p.factory(true, h.t);
            h.p.quit();
            h.run(1200);
            eq("停3@5.0 停0@6.0", h.did());
            yes(!h.p.busy(), "还有事");
            // 刚启动就退出，上次留下的也照先后停
            h = new Hand();
            h.there.addAll(Arrays.asList(1, 3, 0));
            h.p.leftover(h.t + 20000, h.t + 10860000, false);
            h.p.quit();
            h.run(2200);
            eq("看@0.0 停0@0.0 停3@1.0 停1@2.0 停2@3.0", h.did() + " " + h.run(1000).did());
            yes(!h.p.busy(), "还有事");
        });
    }

    // ------------------------------------------------------------ 没有画面时找原因

    private static List<String> text(String... l) { return Arrays.asList(l); }

    // ------------------------------------------------------------ 放视频的先等等

    /** 录像程序刚没的那十几秒，安卓这边先不开显卡里的解码器。dir 每次给一个空的目录 */
    public static void rest(To g, Dir dir) {
        final long all = AroundPlan.EMPTY;

        g.test("没看过摄像头的：什么也不用等；座舱开着、录像在跑也不用等，停了才等，等到收拾好为止", () -> {
            java.io.File d = dir.make();
            VideoRest r = new VideoRest(d, "n7", 50000, false);
            eq(0, VideoRest.left(d, "n7", 50000, 0));
            r.say(true, 0);
            eq(0, VideoRest.left(d, "n7", 60000, 0));
            r.say(true, 61000 + all);
            eq(all - 1000, VideoRest.left(d, "n7", 62000, 0));
            r.say(false, 70000 + all);
            eq(all, VideoRest.left(d, "n7", 70000, 0));
            eq(1, VideoRest.left(d, "n7", 69999 + all, 0));
            eq(0, VideoRest.left(d, "n7", 70000 + all, 0));
            // 说早了的不算
            r.say(false, 1000);
            eq(all, VideoRest.left(d, "n7", 70000, 0));
        });

        g.test("换了新版、座舱崩了又起来：上一个停掉了的接着等，没来得及说的当刚没", () -> {
            java.io.File d = dir.make();
            VideoRest r = new VideoRest(d, "n7", 50000, false);
            r.say(false, 60000 + all);
            r = new VideoRest(d, "n7", 64000, true);
            yes(r.near() && r.till() == 60000 + all, "停掉的时候没接上：" + r.till());
            r.say(true, r.till());
            r = new VideoRest(d, "n7", 100000, true);
            yes(r.near() && r.till() == 100000 + all, "还在跑就没了的，当刚没：" + r.till());
            eq(all, VideoRest.left(d, "n7", 100000, 0));
            r = new VideoRest(d, "n7", 200000, true);
            eq(0, VideoRest.left(d, "n7", 200000, 0));
        });

        g.test("上一版没有这个记录：看过摄像头的当刚停，没看过的不等", () -> {
            java.io.File d = dir.make();
            VideoRest r = new VideoRest(d, "n7", 30000, true);
            yes(r.near() && r.till() == 30000 + all, "应该等：" + r.till());
            eq(all, VideoRest.left(d, "n7", 30000, 0));
            eq(0L, new VideoRest(dir.make(), "n7", 30000, false).till());
        });

        g.test("重启过车机：以前记的都不算", () -> {
            java.io.File d = dir.make();
            new VideoRest(d, "n7", 900000, false).say(true, 905000 + all);
            eq(0, VideoRest.left(d, "n8", 9000, 0));
            VideoRest r = new VideoRest(d, "n8", 9000, true);
            yes(!r.near() && r.till() == 0, "把上次开机的当成现在的：" + r.till());
            eq(0, VideoRest.left(d, "n8", 9000, 0));
        });

        g.test("鸣野的主进程起得比座舱早：没有记录、记着还在跑的，从自己起来那时候算", () -> {
            java.io.File d = dir.make();
            eq(all - 2000, VideoRest.left(d, "n7", 42000, 40000));
            eq(0, VideoRest.left(d, "n7", 42000, 0));
            VideoRest r = new VideoRest(d, "n7", 20000, false);
            r.say(true, 0);
            eq(all - 2000, VideoRest.left(d, "n7", 42000, 40000));
            eq(0, VideoRest.left(d, "n7", 40000 + all, 40000));
            eq(0, VideoRest.left(d, "n8", 42000, 40000));
        });

        g.test("记录坏了、写不进去、钟对不上：不出错，也不会一直等下去", () -> {
            java.io.File d = dir.make();
            for (String s : new String[]{"", "1", "1 2", "x y z", "0 -5 n7", "0 99999999999999999999 n7", "\u0000\u0001"}) {
                java.nio.file.Files.write(new java.io.File(d, "video-rest").toPath(), s.getBytes("UTF-8"));
                eq(0, VideoRest.left(d, "n7", 50000, 0));
                yes(new VideoRest(d, "n7", 50000, false).till() <= 50000 + all, s);
                new java.io.File(d, "video-rest").delete();
            }
            java.nio.file.Files.write(new java.io.File(d, "video-rest").toPath(), "0 999999999 n7".getBytes("UTF-8"));
            eq(0, VideoRest.left(d, "n7", 50000, 0));
            eq(0L, new VideoRest(d, "n7", 50000, true).till());
            // 目录没了：这个进程自己还记得
            VideoRest r = new VideoRest(new java.io.File(d, "没有/这个目录"), "n7", 50000, true);
            eq(50000L + all, r.till());
        });
    }

    public static void clue(To g) {
        // 前几行照实车上 netstat -an 的写法，录像程序那几行没见过真的，两种可能都试
        final List<String> net = text("Active Internet connections (including servers)", "Proto Recv-Q Send-Q  Local Address          Foreign Address        State      ",
                "tcp        0     62  193.18.1.200.23        193.18.1.201.65207     ESTABLISHED", "udp        0      0  *.514                  *.*                               ", "udp        0      0  193.18.1.200.50001     *.*                               ");

        g.test("那边开着哪些 UDP 端口、录像程序从哪个端口发", () -> {
            eq("[514, 50001]", AroundClue.ports(net));
            List<String> now = new ArrayList<>(net);
            now.add("udp        0      0  *.65012                *.*                               ");
            eq("[65012]", AroundClue.from(now, "193.18.1.201", 46001, AroundClue.ports(net)));
            // 开录之前没看过，就认不出来，不乱猜
            eq("[]", AroundClue.from(now, "193.18.1.201", 46001, null));
            // 一下子冒出来好几个，多半是别的程序的
            List<String> many = new ArrayList<>(now);
            for (int i = 0; i < 4; i++) many.add("udp        0      0  *.6400" + i + "                *.*                               ");
            eq("[]", AroundClue.from(many, "193.18.1.201", 46001, AroundClue.ports(net)));
            // 表里写着发给谁的，只信它
            now.add("udp        0      0  193.18.1.200.65013     193.18.1.201.46001                ");
            eq("[65013]", AroundClue.from(now, "193.18.1.201", 46001, AroundClue.ports(net)));
            eq("[65012]", AroundClue.from(now, "193.18.1.201", 46002, AroundClue.ports(net)));
            eq("[]", AroundClue.from(net, "193.18.1.201", 46001, AroundClue.ports(net)));
        });

        g.test("文件多大：ls 的两种写法都认，没有是 -1", () -> {
            List<String> l = text("-rw-r--r--   1 root      root            352 Jan 01  1970 /tmp/ck_cam4.cfg", "nrw-rw-rw-   2 root      root        1056768 Jan 01  1970 ck_cam4.h264", "-rw-r--r--   1 root      root              0 Jan 01 00:02 /tmp/ck_cam5.h264");
            eq(352L, AroundClue.size(l, "/tmp/ck_cam4.cfg"));
            eq(1056768L, AroundClue.size(l, "/tmp/ck_cam4.h264"));
            eq(0L, AroundClue.size(l, "/tmp/ck_cam5.h264"));
            eq(-1L, AroundClue.size(l, "/tmp/ck_cam5.log"));
            eq(-1L, AroundClue.size(text("ls: No such file or directory (/tmp/ck_cam*)"), "/tmp/ck_cam4.h264"));
        });

        g.test("它说了一堆，挑出要紧的一句", () -> {
            eq("", AroundClue.words(""));
            eq("done", AroundClue.words("start\n\ndone\n"));
            eq("qcarcam_open failed 3", AroundClue.words("start\nqcarcam_open failed 3\nbye\n"));
            eq(61, AroundClue.words("error " + "x".repeat(90)).length());
        });

        g.test("系统日志：只认录像程序自己那一份的名字", () -> {
            eq("[camcorder]", AroundClue.logs(text("total 3", "nrw-rw-rw-   2 root      root        1056768 Jan 01  1970 AIS.49185", "nrw-rw-rw-   2 root      root        1056768 Jan 01  1970 camcorder.5304096", "nrw-rw-rw-   2 root      root        1056768 Jan 01  1970 camcorder.5308192")));
            eq("[]", AroundClue.logs(text("ls: No such file or directory (/dev/shmem/slogger2)", "nrw-rw-rw-   2 root      root        1056768 Jan 01  1970 vt_avm.380992")));
        });

        g.test("车机网口的计数：拦下了多少算得出来", () -> {
            String dev = "Inter-|   Receive                                                |  Transmit\n face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed\n  wlan0: 9 9 0 0 0 0 0 0 9 9 0 0 0 0 0 0\neth0.5:%d %d 0 7 0 0 0 0 9 9 0 0 0 0 0 0\n";
            String snmp = "Ip: Forwarding DefaultTTL InReceives InHdrErrors InAddrErrors ForwDatagrams InUnknownProtos InDiscards InDelivers OutRequests OutDiscards OutNoRoutes ReasmTimeout ReasmReqds ReasmOKs ReasmFails FragOKs FragFails FragCreates\nIp: 1 64 %d 0 0 20 0 0 %d 50 0 0 0 30 10 0 0 0 0\nIcmp: InMsgs\nIcmp: 3\nUdp: InDatagrams NoPorts InErrors OutDatagrams RcvbufErrors SndbufErrors InCsumErrors\nUdp: 5 6 7 8 9 0 0\n";
            Map<String, Long> a = AroundClue.net(String.format(dev, 1000, 10), String.format(snmp, 500, 400), "eth0.5"), b = AroundClue.net(String.format(dev, 91000, 110), String.format(snmp, 1500, 500), "eth0.5");
            eq("1000 10 7 500 9", a.get("bytes") + " " + a.get("packets") + " " + a.get("drop") + " " + a.get("Ip:InReceives") + " " + a.get("Udp:RcvbufErrors"));
            eq(90000L, AroundClue.more(a, b, "bytes"));
            eq(900L, AroundClue.stopped(a, b));
            // 读不到就是不知道，不能当成没有
            eq(-1L, AroundClue.stopped(a, AroundClue.net("", "", "eth0.5")));
            eq(0, AroundClue.net("", "", "eth0.5").size());
        });

        g.test("一句话说出卡在哪", () -> {
            eq("别的应用正在录环视，先关掉它。已经关了的，打开再退出一次", AroundClue.verdict(true, true, "", 0, 0, 0, 8000, false));
            eq("录像程序刚开就退了，自己会再试", AroundClue.verdict(false, false, "", 0, 0, 0, 8000, false));
            eq("车上的录像程序崩了，一般二十秒以内自己重开", AroundClue.verdict(false, false, AroundClue.words("Process 4993169 (camcorder) terminated SIGSEGV code=1 fltno=11 ip=0000000db468fb5c(/lib64/libslog2.so.1@vslog2f+0x000000000000000c) mapaddr=0000000000001b5c. ref=0000000547480fd0"), 2, 2, 0, 800, false));
            eq("录像程序自己退出了：open failed", AroundClue.verdict(false, false, "open failed", 0, 0, 0, 8000, false));
            eq("数据来了，但是拼不出画面", AroundClue.verdict(false, true, "", 900, 800, 0, 8000, true));
            eq("数据来了，但不是认得的画面格式", AroundClue.verdict(false, true, "", 900, 0, 0, 8000, true));
            eq("画面多半到了车机的网口，被系统的防火墙挡住了", AroundClue.verdict(false, true, "", 0, 0, 900, 8000, true));
            eq("录像程序录到了画面，但没有发过来", AroundClue.verdict(false, true, "", 0, 0, 30, 8000, true));
            eq("录像程序在跑，画面没有从仪表系统发出来", AroundClue.verdict(false, true, "", 0, 0, 30, 8000, false));
            eq("录像程序在跑，但没有画面过来", AroundClue.verdict(false, true, "", 0, 0, -1, 8000, false));
        });
    }

    // ------------------------------------------------------------ 拉直

    private static final String[] KEY = {"front", "back", "left", "right"};

    public static void lens(To g) {
        g.test("镜头：从画面到方向、从方向回画面，来回对得上", () -> {
            double[] d = new double[3], b = new double[2];
            for (int c = 0; c < 4; c++) for (double u = .02; u < 1; u += .06) for (double v = .02; v < 1; v += .06) {
                if (!Lens.CAR.ray(c, u, v, d)) continue;
                double left = Lens.CAR.look(c, d[0] * 5, d[1] * 5, d[2] * 5, b);
                yes(left > -.01 && Math.abs(b[0] - u) < 1e-5 && Math.abs(b[1] - v) < 1e-5, c + "：" + u + "," + v + " → " + b[0] + "," + b[1]);
            }
        });

        g.test("镜头装在哪、朝哪边：前后左右都对，左边镜头里车头在右、右边镜头里车头在左", () -> {
            double[][] to = {{0, 1}, {0, -1}, {-1, 0}, {1, 0}}, at = {{0, 2.39, .85}, {.05, -2.49, 1.06}, {-1.04, .71, 1.25}, {1.02, .71, 1.24}};
            double[] b = new double[2];
            for (int c = 0; c < 4; c++) {
                for (int i = 0; i < 3; i++) yes(Math.abs(Lens.CAR.place(c)[i] / 100 - at[c][i]) < .01, KEY[c] + " 的位置不对：" + Arrays.toString(Lens.CAR.place(c)));
                yes(Lens.CAR.look(c, to[c][0], to[c][1], -.3, b) > 0 && Math.abs(b[0] - .5) < .02 && b[1] > .3 && b[1] < .6, KEY[c] + " 的正前方不在中间：" + b[0] + "," + b[1]);
            }
            Lens.CAR.look(2, -1, 1, 0, b);
            yes(b[0] > .6, "左：" + b[0]);
            Lens.CAR.look(3, 1, 1, 0, b);
            yes(b[0] < .4, "右：" + b[0]);
        });

        g.test("标定：车上那种写法读得进来，存下去再读一样；不像真的不要", () -> {
            Map<String, Object> m = Lens.CAR.map();
            Lens l = Lens.of(Json.parseObj(Json.write(m)));
            yes(l != null, "自己写的都读不回来");
            double[] a = new double[2], b = new double[2];
            for (int c = 0; c < 4; c++) {
                for (int i = 0; i < 3; i++) yes(Math.abs(l.place(c)[i] - Lens.CAR.place(c)[i]) < .01, "位置变了");
                Lens.CAR.look(c, -.4 + c, .3, -.5, a);
                l.look(c, -.4 + c, .3, -.5, b);
                yes(Math.abs(a[0] - b[0]) < 1e-6 && Math.abs(a[1] - b[1]) < 1e-6, "方向变了");
            }
            eq(null, Lens.of(Json.map()));
            eq(null, Lens.of(Json.parseObj("{\"front\":{\"R_bev\":[1,2,3],\"t\":[]}}")));
            // 左右写反了、焦距离谱、转得不成样子
            Map<String, Object> x = Lens.CAR.map();
            x.put("left", m.get("right"));
            eq(null, Lens.of(x));
            x = Lens.CAR.map();
            x.put("intrinsic_dis", Arrays.<Object>asList(3, 0, 640, 0, 3, 480, 0, 0, 1));
            eq(null, Lens.of(x));
            x = Lens.CAR.map();
            x.put("front", Json.map("R_bev", Arrays.<Object>asList(1, 0, 0, 0, 1, 0, 0, 0, 2), "t", Arrays.<Object>asList(0, 0, 0)));
            eq(null, Lens.of(x));
        });
    }

    /** 给外面画图核对用：拉直以后每一点取原图哪里 */
    public static float[] mesh(int seat, boolean back, Eyes.Look look, float wider, int n, int m) { return Lens.CAR.mesh(seat, back, look.corners(wider), n, m); }

    /** 世界里的一个方向在那个镜头的画面上是哪一点，返回离画面边多少像素 */
    public static double look(int seat, double x, double y, double z, double[] to) { return Lens.CAR.look(seat, x, y, z, to); }
}
