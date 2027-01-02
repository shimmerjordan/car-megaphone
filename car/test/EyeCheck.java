package com.car.talk;

import com.car.talk.link.Pair;
import com.car.talk.link.Wire;
import com.car.talk.phone.EyePhone;
import com.cockpitlab.core.cam.CamWire;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 手机看摄像头的那条连接，从头走到尾：假座舱 → 主进程里的 PhoneEyes → 真的加密连接 → 手机端的 EyeLink。
 * 画面怎么丢旧的、怎么轮着送，在座舱的测试里（ShowTests）；这里管断开、收得慢、座舱没了、乱来的话。
 * EyeCheck measure 是量一量转画面要多少处理器，平时不跑。
 */
public class EyeCheck {
    private static void check(boolean ok, String what) { synchronized (EyeCheck.class) { PureCheck.check(ok, what); } }
    private static boolean wait(long ms, Callable<Boolean> c) throws Exception {
        for (long end = System.currentTimeMillis() + ms; System.currentTimeMillis() < end; Thread.sleep(10)) if (c.call()) return true;
        return c.call();
    }
    private static String json(Object... kv) throws Exception {
        JSONObject o = new JSONObject();
        for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
        return o.toString();
    }

    /** 假座舱。照手机要的几路一直出画面，写不动就停在写上，缓过来从完整的一张接着来 */
    private static final class Seat implements PhoneEyes.Deck {
        volatile String off = "", no;
        volatile boolean up = true, still;
        volatile int shows, size = 1200, fps = 50;
        volatile long wrote;
        volatile String who;
        final List<Pipe> live = new CopyOnWriteArrayList<Pipe>();
        final List<String> picks = new CopyOnWriteArrayList<String>();
        volatile String say = "";

        @Override public String off() { return off; }
        @Override public boolean up() { return up; }
        @Override public PhoneEyes.Tap show(String who, String[] ids, String[] why) {
            shows++;
            this.who = who;
            if (no != null) { why[0] = no; return null; }
            try { Pipe p = new Pipe(ids); live.add(p); up = true; return p; } catch (IOException e) { return null; }
        }

        final class Pipe implements PhoneEyes.Tap {
            final Socket near, far;
            volatile String[] ids;
            volatile boolean over;
            Pipe(String[] ids) throws IOException {
                this.ids = ids;
                ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                far = new Socket();
                far.setSendBufferSize(65536);
                near = new Socket();
                near.setReceiveBufferSize(65536);
                near.connect(s.getLocalSocketAddress());
                Socket x = s.accept();
                x.setSendBufferSize(65536);
                s.close();
                final Socket out = x;
                Thread t = new Thread("fake-show") { @Override public void run() { work(out); } };
                t.setDaemon(true);
                t.start();
            }
            @Override public InputStream in() { try { return near.getInputStream(); } catch (IOException e) { return new java.io.ByteArrayInputStream(new byte[0]); } }
            @Override public void pick(String[] l, boolean fresh) { ids = l; picks.add(Arrays.toString(l) + fresh); }
            @Override public void close() { over = true; try { near.close(); } catch (IOException ignore) { } }
            /** 座舱的进程突然没了 */
            void die() { over = true; }

            private void put(DataOutputStream o, int i, char kind, long us, byte[] b) throws IOException {
                o.writeInt(CamWire.HEAD + b.length);
                o.writeByte(i);
                o.writeByte(kind);
                o.writeLong(us);
                o.write(b);
                o.flush();
                wrote += b.length;
            }

            private void work(Socket s) {
                String[] had = {"", "", "", ""};
                long n = 0;
                try (DataOutputStream o = new DataOutputStream(new java.io.BufferedOutputStream(s.getOutputStream(), 32768))) {
                    long next = System.nanoTime(), beat = 0;
                    boolean[] broken = new boolean[4];
                    while (!over) {
                        String[] w = ids;
                        n++;
                        boolean say1 = System.nanoTime() - beat > 1500000000L;
                        if (say1) beat = System.nanoTime();
                        for (int i = 0; i < 4; i++) {
                            if (w[i].length() == 0) { had[i] = ""; continue; }
                            if (say1 || still) put(o, i, 'N', 0, say.getBytes("UTF-8"));
                            if (still) continue;
                            long from = System.nanoTime();
                            if (!had[i].equals(w[i])) {
                                put(o, i, 'L', 0, json("id", w[i], "wide", 1.333, "n", 1, "m", 1, "at", new JSONArray(Arrays.asList(0, 0, 10000, 10000, 0, 10000, 0, 10000, 10000, 10000, 10000, 10000))).getBytes("UTF-8"));
                                had[i] = w[i];
                                broken[i] = true;
                            }
                            if (broken[i] || n % 15 == 0) { put(o, i, 'C', 0, new byte[]{0, 0, 0, 1, 103}); put(o, i, 'K', n * 1000, EyePhone.picture(Integer.parseInt(w[i].substring(1)), n, size * 3)); broken[i] = false; }
                            else put(o, i, 'P', n * 1000, EyePhone.picture(Integer.parseInt(w[i].substring(1)), n, size));
                            if (System.nanoTime() - from > 300000000L) Arrays.fill(broken, true);
                        }
                        next = Math.max(next + 1000000000L / fps, System.nanoTime() - 50000000L);
                        long left = next - System.nanoTime();
                        if (left > 0) Thread.sleep(left / 1000000, (int) (left % 1000000));
                    }
                } catch (Exception e) { /* 那一头断了 */ }
                over = true;
                live.remove(this);
                try { s.close(); } catch (IOException ignore) { }
            }
        }
    }

    /** 一台车：认人、听见 {"open":"eye"} 就交给 PhoneEyes，和 PhoneLink 里一样 */
    private static final class Car implements AutoCloseable {
        final Seat seat = new Seat();
        final ServerSocket door = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        final PureCheck.Side me = new PureCheck.Side(1, 0), ph = new PureCheck.Side(1, 0);
        final String id;
        final AtomicInteger talking = new AtomicInteger();
        volatile Wire wire;
        /** 手机那边打不通 */
        volatile String cut;
        Car(String id) throws Exception {
            this.id = id;
            byte[] key = new byte[32];
            Arrays.fill(key, (byte) 7);
            me.keys.put(id, key);
            ph.keys.put("car1", key);
            Thread t = new Thread("fake-car") { @Override public void run() {
                try {
                    while (true) {
                        final Socket s = door.accept();
                        new Thread("fake-car-eye") { @Override public void run() {
                            talking.incrementAndGet();
                            Wire w = null;
                            try {
                                wire = w = new Wire(s);
                                Pair.car(w, "car1", "坦克 400", me);
                                if ("eye".equals(new JSONObject(w.read().text()).optString("open"))) PhoneEyes.serve(seat, w, Car.this.id, "小米\n14\u202e");
                            } catch (Exception ignore) { }
                            finally { if (w != null) w.close(); talking.decrementAndGet(); }
                        } }.start();
                    }
                } catch (IOException ignore) { }
            } };
            t.setDaemon(true);
            t.start();
        }
        Wire dial() throws IOException {
            if (cut != null) throw new IOException(cut);
            Socket s = new Socket();
            s.setReceiveBufferSize(131072);
            s.connect(door.getLocalSocketAddress());
            Wire w = new Wire(s);
            Pair.phone(w, id, "小米 14", ph);
            w.send(Wire.JSON, "{\"open\":\"eye\"}");
            return w;
        }
        EyePhone phone() { return new EyePhone(new EyePhone.Road() { @Override public Wire open() throws IOException { return dial(); } }); }
        @Override public void close() throws IOException { door.close(); for (Seat.Pipe p : seat.live) p.close(); }
    }

    private static int bad(EyePhone p) { int n = 0; for (EyePhone.Feed f : p.at) n += f.bad; return n; }
    private static int sum(EyePhone p) { int n = 0; for (EyePhone.Feed f : p.at) n += f.pictures(); return n; }

    static void four() throws Exception {
        try (final Car c = new Car("a")) {
            final EyePhone p = c.phone();
            p.start("q4", "q5", "q6", "q7");
            check(wait(4000, new Callable<Boolean>() { public Boolean call() { for (EyePhone.Feed f : p.at) if (f.pictures() < 20) return false; return true; } }) && bad(p) == 0 && p.line.isEmpty(), "四路一起：各到各的位置，一张不坏、不串、不倒着来");
            boolean first = true;
            for (int i = 0; i < 4; i++) first &= p.at[i].lays == 1 && p.at[i].id.equals("q" + (4 + i)) && p.at[i].heads > 0 && Math.abs(p.at[i].wide - 1.333) < 0.001;
            check(first && c.seat.shows == 1 && p.opened == 1, "每一路先说怎么摆，再来画面；四路只开一条连接");
            check("小米14".equals(c.seat.who), "写在车机屏幕上的手机名字，换行和倒着写的字符去掉了");
            final int a = p.at[1].pictures();
            p.watch(false, "q4", "", "q6", "q7");
            check(wait(1500, new Callable<Boolean>() { public Boolean call() { return !c.seat.picks.isEmpty() && c.seat.picks.get(c.seat.picks.size() - 1).startsWith("[q4, , q6, q7]"); } }), "不看其中一路，车机马上知道");
            Thread.sleep(200);
            final int b = p.at[1].pictures(), d = p.at[0].pictures();
            Thread.sleep(300);
            check(p.at[1].pictures() == b && p.at[0].pictures() > d && p.opened == 1, "那一路停了，别的接着来，连接没断");
            /* 两个位置对调：路上还有上一路的几张，不能当成这一路的 */
            p.watch(false, "q7", "", "q6", "q4");
            check(wait(2000, new Callable<Boolean>() { public Boolean call() { return p.at[0].id.equals("q7") && p.at[3].id.equals("q4") && p.at[0].lays == 2; } }), "换了位置，先重新说怎么摆");
            Thread.sleep(300);
            check(bad(p) == 0, "换的时候还在路上的旧画面没有当成新的");
            p.close();
            check(wait(1500, new Callable<Boolean>() { public Boolean call() { return c.seat.live.isEmpty() && c.talking.get() == 0; } }), "手机不看了，座舱那头马上停");
        }
    }

    static void broken() throws Exception {
        try (final Car c = new Car("b")) {
            final EyePhone p = c.phone();
            p.start("q4", "q5", "", "");
            wait(3000, new Callable<Boolean>() { public Boolean call() { return sum(p) > 20; } });
            /* 车机那边突然断了（换了热点、主进程重启） */
            p.at[0].last = p.at[1].last = -1;
            c.wire.close();
            check(wait(3000, new Callable<Boolean>() { public Boolean call() { return p.lines.contains("画面断了，正在重连") && p.opened == 2 && p.line.isEmpty(); } }), "车机突然断开：手机说画面断了，自己重连上");
            final int n = sum(p);
            check(wait(2000, new Callable<Boolean>() { public Boolean call() { return sum(p) > n + 10; } }) && bad(p) == 0, "重连以后画面接着来");
            check(wait(1500, new Callable<Boolean>() { public Boolean call() { return c.seat.live.size() == 1 && c.talking.get() == 1; } }), "断掉的那一条，座舱那头也停了，没有剩两份");
            /* 连不上：越试越慢，主连接回来了马上再试 */
            c.cut = "没连上车机";
            c.wire.close();
            check(wait(3000, new Callable<Boolean>() { public Boolean call() { return p.line.equals("没连上车机") && p.opened >= 4; } }), "一时连不上：写明原因，隔一会儿再试");
            Thread.sleep(300);
            c.cut = null;
            final int was = p.opened;
            long from = System.currentTimeMillis();
            p.again();
            check(wait(1000, new Callable<Boolean>() { public Boolean call() { return p.line.isEmpty() && p.opened == was + 1; } }) && System.currentTimeMillis() - from < 900, "主连接一回来就重连，不用等到下一次");
            /* 同一部手机又开了一条（界面重建过），旧的要让开 */
            final EyePhone q = c.phone();
            q.start("q6", "", "", "");
            check(wait(2500, new Callable<Boolean>() { public Boolean call() { return q.at[0].pictures() > 5; } }), "同一部手机再开一条也能看");
            q.close();
            p.close();
            check(wait(2000, new Callable<Boolean>() { public Boolean call() { return c.seat.live.isEmpty() && c.talking.get() == 0; } }), "都走了，什么也不剩");
        }
    }

    static void slow() throws Exception {
        try (final Car c = new Car("c")) {
            c.seat.size = 9000;        // 四路合起来大约 18 Mbps
            c.seat.fps = 50;
            final EyePhone p = c.phone();
            p.start("q4", "q5", "q6", "q7");
            wait(3000, new Callable<Boolean>() { public Boolean call() { return sum(p) > 60; } });
            p.asleep = true;
            /* 各处的缓冲先填满。系统自己留的那几段有大有小（Windows Server 上一共要一秒），等到不动了再量 */
            final long from = c.seat.wrote;
            final long[] at = {from, System.currentTimeMillis()};
            boolean full = wait(8000, new Callable<Boolean>() { public Boolean call() {
                long w = c.seat.wrote, t = System.currentTimeMillis();
                if (w != at[0]) { at[0] = w; at[1] = t; }
                return t - at[1] > 600;
            } });
            check(full && at[0] - from < 4000000, "手机收不动，车机很快也停下来等（停之前收了 " + (at[0] - from) / 1024 + " KB）");
            long heap = used();
            Thread.sleep(2500);
            long more = c.seat.wrote - at[0], grown = used() - heap;
            check(more < 300000, "一直收不动，就一直等着，不再往里收（又收了 " + more / 1024 + " KB）");
            check(grown < 3000000, "主进程里没有越积越多（多了 " + grown / 1024 + " KB）");
            final int keys = p.at[0].keys;
            p.asleep = false;
            check(wait(3000, new Callable<Boolean>() { public Boolean call() { return p.at[0].keys > keys + 2; } }) && bad(p) == 0 && p.opened == 1, "缓过来接着看，不用重连，没有坏的");
            p.close();
        }
    }
    private static long used() { Runtime r = Runtime.getRuntime(); for (int i = 0; i < 3; i++) System.gc(); return r.totalMemory() - r.freeMemory(); }

    static void gone() throws Exception {
        try (final Car c = new Car("d")) {
            /* 没打开仪表盘 */
            c.seat.off = "仪表盘没有打开";
            final EyePhone p = c.phone();
            p.start("q4", "", "", "");
            check(wait(2000, new Callable<Boolean>() { public Boolean call() { return p.end && p.line.equals("仪表盘没有打开"); } }), "车机上没打开仪表盘：写明原因");
            Thread.sleep(1200);
            check(p.opened == 1 && c.seat.shows == 0, "不自己一遍遍再连");
            p.watch(true, "q4", "", "", "");
            check(wait(2000, new Callable<Boolean>() { public Boolean call() { return p.opened == 2 && p.lines.size() >= 2 && p.end; } }), "点一下就再试一次");
            c.seat.off = "";
            c.seat.up = false;
            p.watch(true, "q4", "", "", "");
            check(wait(3000, new Callable<Boolean>() { public Boolean call() { return p.at[0].pictures() > 5 && p.line.isEmpty(); } }) && p.lines.contains("正在启动座舱"), "打开以后，先说正在启动座舱，再来画面");
            /* 座舱半路没了：主进程重新叫它起来，手机不用重连 */
            p.at[0].last = -1;
            final int n = p.at[0].lays, was = p.opened;
            c.seat.live.get(0).die();
            check(wait(4500, new Callable<Boolean>() { public Boolean call() { return p.at[0].lays > n && p.line.isEmpty(); } }) && p.lines.contains("座舱断开了，正在重新接上") && p.opened == was, "座舱半路没了：说一声，起来以后自己接上，手机没有重连");
            /* 起不来、不让看 */
            c.seat.no = "看的手机太多了，等一会儿";
            p.at[0].last = -1;
            c.seat.live.get(0).die();
            check(wait(4000, new Callable<Boolean>() { public Boolean call() { return p.line.equals("看的手机太多了，等一会儿"); } }) && !p.end, "座舱不让看：把它说的原因给手机，接着等");
            c.seat.no = null;
            check(wait(4000, new Callable<Boolean>() { public Boolean call() { return p.line.isEmpty(); } }), "让看了就接着看");
            /* 一路为什么没有画面 */
            c.seat.say = "被别的程序占着";
            c.seat.still = true;
            check(wait(3000, new Callable<Boolean>() { public Boolean call() { return p.at[0].note.equals("被别的程序占着"); } }), "一路没有画面的原因送到了手机");
            p.close();
            /* 车机上断开这部手机 */
            final EyePhone q = c.phone();
            c.seat.still = false;
            q.start("q4", "", "", "");
            wait(3000, new Callable<Boolean>() { public Boolean call() { return q.at[0].pictures() > 2; } });
            PhoneEyes.drop("d", "车机上断开了");
            check(wait(2000, new Callable<Boolean>() { public Boolean call() { return q.end && q.line.equals("车机上断开了") && c.seat.live.isEmpty(); } }), "车机上断开手机，画面也停");
            q.close();
        }
    }

    /**
     * 车机说了“不看了”，手机那边正好又发来一声“还在”。马上就关的话，手机还没读的会被系统一起扔掉，原因就到不了。
     * 再就是不挂断的手机：画面停了，再来两句话就关，不能一直占着。
     */
    static void last() throws Exception {
        try (final Car c = new Car("g")) {
            final Wire w = c.dial();
            w.send(Wire.JSON, json("t", "watch", "list", new JSONArray(Arrays.asList("q4", "", "", "")), "fresh", true));
            wait(3000, new Callable<Boolean>() { public Boolean call() { return !c.seat.live.isEmpty(); } });
            Thread.sleep(200);
            PhoneEyes.drop("g", "车机已移除这台手机，请重新配对");
            check(wait(2000, new Callable<Boolean>() { public Boolean call() { return c.seat.live.isEmpty(); } }), "车机移除了这部手机：画面马上停");
            Thread.sleep(200);
            w.send(Wire.JSON, "{\"t\":\"ping\"}");
            Thread.sleep(200);
            w.timeout(2000);
            String why = "";
            int after = 0;
            try { while (true) { Wire.Msg m = w.read(); if (m.type == Wire.JSON) why = m.text(); else if (why.length() > 0) after++; } } catch (IOException e) { if (why.isEmpty()) why = "断了：" + e; }
            check(why.contains("end") && why.contains("车机已移除这台手机") && after == 0, "手机正好也在说话，原因照样收得到，后面没有画面了 " + why);
            boolean shut = false;
            try { for (int i = 0; i < 4; i++) { w.send(Wire.JSON, "{\"t\":\"ping\"}"); Thread.sleep(300); } } catch (IOException e) { shut = true; }
            check((shut || c.talking.get() == 0) && wait(1000, new Callable<Boolean>() { public Boolean call() { return c.talking.get() == 0; } }), "不挂断的手机，再说两句就关");
            w.close();
        }
    }

    /** 手机走远了，连接没断干净：九秒没有声音就当它走了，不能让车机一直录着 */
    static void quiet() throws Exception {
        try (final Car c = new Car("e")) {
            Wire w = c.dial();
            w.send(Wire.JSON, json("t", "watch", "list", new JSONArray(Arrays.asList("q4", "", "", "")), "fresh", true));
            wait(3000, new Callable<Boolean>() { public Boolean call() { return !c.seat.live.isEmpty(); } });
            final Wire x = w;
            Thread eat = new Thread() { @Override public void run() { try { while (true) x.read(); } catch (IOException ignore) { } } };
            eat.start();
            long from = System.currentTimeMillis();
            boolean ok = wait(12000, new Callable<Boolean>() { public Boolean call() { return c.seat.live.isEmpty(); } });
            long ms = System.currentTimeMillis() - from;
            check(ok && ms > 6000, "手机没了声音：" + ms / 1000 + " 秒后停");
            w.close();
        }
    }

    static void junk() throws Exception {
        String[] l = PhoneEyes.ids(new JSONArray(Arrays.asList("q4", "q4", "../etc", "q7", "q5")));
        check(Arrays.toString(l).equals("[q4, , , q7]"), "手机要的几路：重复的、不像编号的、超过四个的都不算");
        check(Arrays.toString(PhoneEyes.ids(new JSONArray("[\"q4\",null,null,\"q7\"]"))).equals("[q4, , , q7]"), "写着 null 的是不看，不是叫 null 的那一路");
        check(Arrays.toString(PhoneEyes.ids(null)).equals("[, , , ]") && PhoneEyes.tidy("").equals("手机") && PhoneEyes.tidy(new String(new char[99]).replace('\0', '长')).length() == 20, "没说要哪几路、名字空着或太长，都不出错");
        String at = "[0,0,10000,10000,0,10000,0,10000,10000,10000,10000,10000]";
        check(EyePhone.lay("{\"id\":\"q4\",\"wide\":1.5,\"n\":1,\"m\":1,\"at\":" + at + "}") == 1.5f, "摆法的表认得");
        boolean no = true;
        for (String s : new String[]{"", "{}", "[]", "{\"id\":\"q4\",\"wide\":1.5,\"n\":2,\"m\":1,\"at\":" + at + "}", "{\"id\":\"q4\",\"wide\":1.5,\"n\":1000000,\"m\":1000000,\"at\":" + at + "}", "{\"id\":\"q4\",\"wide\":0,\"n\":1,\"m\":1,\"at\":" + at + "}",
                "{\"id\":\"q4\",\"wide\":1.5,\"n\":-1,\"m\":-1,\"at\":[]}", "{\"wide\":1.5,\"n\":1,\"m\":1,\"at\":" + at + "}", "{\"id\":\"q4\",\"wide\":1.5,\"n\":1,\"m\":1,\"at\":[1,2,\"x\",4,5,6,7,8,9,10,11,12]}"}) no &= EyePhone.lay(s) < 0;
        check(no, "个数不对、大得离谱、缺东西的表都不收");
        /* 乱来的车机：位置越界、太短、没见过的种类、没说怎么摆就来画面 */
        final ServerSocket ss = new ServerSocket(0, 2, InetAddress.getLoopbackAddress());
        final byte[] key = new byte[32];
        Thread car = new Thread() { @Override public void run() {
            try {
                Wire w = new Wire(ss.accept());
                PureCheck.Side me = new PureCheck.Side(1, 0);
                me.keys.put("f", key);
                Pair.car(w, "car1", "车", me);
                w.read();
                byte[] good = EyePhone.picture(4, 1, 20);
                for (byte[] b : new byte[][]{{}, {1}, {9, 'K', 0, 0, 0, 0, 0, 0, 0, 0, 1}, {-3, 'K', 0, 0, 0, 0, 0, 0, 0, 0, 1}, {0, 'Z', 0, 0, 0, 0, 0, 0, 0, 0, 1}, {0, 'L', 0, 0, 0, 0, 0, 0, 0, 0, '{'}, {0, 'K', 0, 0, 0, 0, 0, 0, 0, 0, 1}})
                    w.send(PhoneEyes.VIDEO, b, b.length);
                w.send('?', "以后才有的种类");
                w.send(Wire.JSON, "{\"t\":\"later\"}");
                w.send(Wire.JSON, "{\"t\":\"wait\",\"why\":null}");
                byte[] lay = json("id", "q4", "wide", 1.333, "n", 1, "m", 1, "at", new JSONArray(Arrays.asList(0, 0, 10000, 10000, 0, 10000, 0, 10000, 10000, 10000, 10000, 10000))).getBytes("UTF-8");
                for (Object[] x : new Object[][]{{'L', 0L, lay}, {'K', 1000L, good}}) {
                    byte[] d = (byte[]) x[2], b = new byte[10 + d.length];
                    b[1] = (byte) (char) (Character) x[0];
                    for (int k = 0; k < 8; k++) b[2 + k] = (byte) ((Long) x[1] >> 56 - 8 * k);
                    System.arraycopy(d, 0, b, 10, d.length);
                    w.send(PhoneEyes.VIDEO, b, b.length);
                }
                w.read();
                w.send(Wire.JSON, "{\"t\":\"end\",\"why\":null}");
                w.read();
            } catch (Exception ignore) { }
        } };
        car.start();
        final PureCheck.Side ph = new PureCheck.Side(1, 0);
        ph.keys.put("car1", key);
        final EyePhone p = new EyePhone(new EyePhone.Road() { @Override public Wire open() throws IOException {
            Wire w = new Wire(new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort()));
            Pair.phone(w, "f", "机", ph);
            w.send(Wire.JSON, "{\"open\":\"eye\"}");
            return w;
        } });
        p.start("q4", "", "", "");
        check(wait(3000, new Callable<Boolean>() { public Boolean call() { return p.at[0].keys == 1; } }) && sum(p) == 1 && bad(p) == 0 && p.opened == 1, "车机说了听不懂的话：手机不理，好的照收");
        check(wait(8000, new Callable<Boolean>() { public Boolean call() { return p.end; } }) && p.lines.toString().equals("[, 等车机送画面, , end 车机不送画面了]"), "车机没说原因：手机上不会冒出 null " + p.lines);
        p.close();
        ss.close();
    }

    /**
     * 转画面，主进程要花多久：一段段加密、交给系统。四路每路 30 帧，一秒 120 段。从管道里读那一下不算。
     * 量的是每段用了多久，不看线程的处理器时间：Windows 上它一格 15.6 毫秒，几十微秒一段的活多半数不到，会少算好多倍。
     */
    private static void measure() throws Exception {
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long me = Thread.currentThread().getId();
        try (Car c = new Car("m")) {
            final Wire w = c.dial();
            Thread t = new Thread("fake-phone") { @Override public void run() { try { while (true) w.read(); } catch (Exception ignore) { } } };
            t.setDaemon(true);
            t.start();
            for (int mbps : new int[]{0, 15, 8, 2, 15}) {
                // 头一轮不歇着发，把代码跑热，不算
                boolean warm = mbps == 0;
                byte[] b = new byte[(int) ((warm ? 15 : mbps) * 1e6 / 8 / 120)];
                new java.util.Random(1).nextBytes(b);
                long[] used = new long[warm ? 20000 : 120 * 8];
                long made = mx.getThreadAllocatedBytes(me), from = System.nanoTime();
                for (int i = 0; i < used.length; i++) {
                    long left = from + i * 1000000000L / 120 - System.nanoTime();
                    if (left > 0 && !warm) Thread.sleep(left / 1000000, (int) (left % 1000000));
                    if (i % 240 == 0) w.send(Wire.JSON, "{\"t\":\"ping\"}");
                    long at = System.nanoTime();
                    c.wire.send(PhoneEyes.VIDEO, b, b.length);
                    used[i] = System.nanoTime() - at;
                }
                double s = (System.nanoTime() - from) / 1e9, fresh = (mx.getThreadAllocatedBytes(me) - made) / s / 1e6;
                // 取中间那个：别的程序插进来占掉的不算在它头上
                Arrays.sort(used);
                double mid = used[used.length / 2] / 1e3;
                if (!warm) System.out.println(String.format("  %2d Mbps：一段 %.1f KB，加密和发送 %.0f 微秒，合起来 %.2f%% 的一个核；一秒新分配 %.1f MB", mbps, b.length / 1024.0, mid, mid * 120 / 1e4, fresh));
            }
            w.close();
        }
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("measure")) { measure(); return; }
        System.out.println("== 手机看摄像头的那条连接");
        final Throwable[] bad = {null};
        Thread q = new Thread() { @Override public void run() { try { quiet(); } catch (Throwable e) { bad[0] = e; } } };
        q.start();          // 要等九秒，和别的一起跑
        four();
        broken();
        gone();
        last();
        junk();
        q.join();
        slow();             // 要看内存，单独跑
        if (bad[0] != null) throw new Exception(bad[0]);
        check(wait(2000, new Callable<Boolean>() { public Boolean call() { return PhoneEyes.count() == 0; } }), "最后一条也没有剩下");
        if (PureCheck.fails > 0) throw new AssertionError(PureCheck.fails + " 项没过");
    }
}
