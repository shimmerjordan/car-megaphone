package com.cockpitlab.sim;

import com.cockpitlab.core.cam.CamWire;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static com.cockpitlab.sim.T.*;

/** 手机看摄像头：几路合在一条里往外送。录像程序的脾气、丢包、断线在 AroundLive，那里的手机用的也是这一条 */
final class ShowTests {
    private static String who(AroundLive.Car c) { return String.valueOf(c.cams().get("who")); }
    /** 几路有人在看。环视关着时一路也没有 */
    private static int users(AroundLive.Car c) { int n = 0; for (Object o : c.list()) n += (int) Json.num(Json.obj(Json.obj(o).get("run")), "users", 0); return n; }

    /** 开一台车、一部手机，用完都关掉 */
    private interface Use { void run(AroundLive.Car c, Watcher w) throws Exception; }
    private static void with(Use u) throws Exception {
        try (AroundLive.Car c = new AroundLive.Car().open()) {
            try (Watcher w = new Watcher(c.s.app(), "后排的手机")) { u.run(c, w); eq(null, w.bad); }
            await("手机走了就没人在看", 3000, () -> users(c) == 0);
        }
    }

    static void add() {
        T.SUITES.put("手机看摄像头", g -> {
            g.test("四路合在一条里：各是各的，头一张之前先说怎么摆；换着看不串、别的不断；车上看得见是谁在看，走了就停", () -> with((c, w) -> {
                AroundLive.Phone[] l = new AroundLive.Phone[4];
                for (int i = 0; i < 4; i++) l[i] = new AroundLive.Phone(c, w, 4 + i);
                for (AroundLive.Phone x : l) c.wait("四路都有画面", 20000, () -> x.seen() > 20);
                for (AroundLive.Phone x : l) {
                    yes(x.f.kinds.toString().startsWith("LCK"), x.f.kinds.toString());
                    eq(x.f.id, x.f.lay.get("id"));
                    near(1.333, Json.num(x.f.lay, "wide", 0), .001);
                    yes(x.whole() > 20, "少了");
                }
                await("车上有提示", 2000, () -> c.s.platform().eyes.panes().containsKey("note"));
                yes(c.s.platform().eyes.panes().get("note").title.contains("后排的手机"), "没写是谁");
                eq("[后排的手机]", who(c));
                String log = PhoneTests.log(c.s.app());
                yes(log.contains("手机开始远程看") && !log.contains("后排的手机"), "手机的名字进了日志：" + log);
                yes(!Json.write(c.s.app().report()).contains("后排的手机"), "手机的名字进了报告");

                // 不看其中一路
                w.drop(l[1].f);
                await("那一路没人看了", 2000, () -> users(c) == 3);
                for (AroundLive.Phone x : new AroundLive.Phone[]{l[0], l[2], l[3]}) { x.more(10); eq(1, x.f.lays); }
                // 空出来的位置换成另一路，再换回来
                w.drop(l[3].f);
                AroundLive.Phone d = new AroundLive.Phone(c, w, 7), b = new AroundLive.Phone(c, w, 5);
                d.more(20);
                b.more(20);
                eq("q7 q5", d.f.lay.get("id") + " " + b.f.lay.get("id"));
                for (AroundLive.Phone x : new AroundLive.Phone[]{l[0], l[2], d, b}) x.whole();
                eq(1, c.q.peak);
                for (AroundLive.Phone x : new AroundLive.Phone[]{l[0], l[2], d, b}) w.drop(x.f);
                await("一路都不看，就不算在看了", 2000, () -> users(c) == 0 && "[]".equals(who(c)));
                yes(!w.over, "连接不用断");
            }));

            g.test("车机上关掉远程看、关掉环视：画面马上停，说为什么；再打开自己接上，手机不用重连。没有的那一路不耽误别的", () -> with((c, w) -> {
                AroundLive.Phone a = new AroundLive.Phone(c, w, 4);
                Watcher.Feed no = w.add("q9");
                a.more(10);
                eq("没有这一路摄像头", no.said);
                eq(0, no.pictures());
                c.set("remote", false);
                await("停了", 2000, () -> users(c) == 0 && a.said().equals("车机上关掉了远程看"));
                eq("[]", who(c));
                int n = a.seen();
                Thread.sleep(700);
                eq(n, a.seen());
                c.set("remote", true);
                await("自己接上", 9000, () -> a.seen() > n + 5);
                eq(2, a.f.lays);
                c.set("ring", false);
                await("又停了", 2000, () -> a.f.all.contains("车机上关掉了环视摄像头"));
                await("说要在车机上打开", 9000, () -> a.said().equals("先在“影像”里打开“环视摄像头”"));
                int m = a.seen();
                c.open();
                c.wait("自己接上", 30000, () -> { if (a.seen() <= m + 5) c.pass(1000); return a.seen() > m + 5; });
                a.whole();
            }));

            g.test("手机收得慢：旧的丢掉，不越积越多；一直不收就掐断，车上跟着停", () -> with((c, w) -> {
                AroundLive.Phone a = new AroundLive.Phone(c, w, 4);
                a.more(10);
                w.asleep = true;
                Thread.sleep(2500);
                w.asleep = false;
                int n = a.seen();
                await("又来了", 3000, () -> a.seen() > n + 30);
                yes(a.whole() < c.q.recorder(4).frames - 20, "旧的没有丢：收到 " + a.seen() + " 张");
                w.asleep = true;
                for (int i = 0; i < 60 && !w.cut; i++) c.pass(1000);
                yes(w.cut, "写不动也没掐断");
                await("停了", 3000, () -> w.over && users(c) == 0);
            }));

            g.test("最多两部手机；座舱退出就都断开", () -> {
                try (AroundLive.Car c = new AroundLive.Car().open()) {
                    Watcher a = new Watcher(c.s.app(), "甲"), b = new Watcher(c.s.app(), "乙");
                    eq(409, fails(HttpServer.Halt.class, () -> new Watcher(c.s.app(), "丙")).code);
                    AroundLive.Phone x = new AroundLive.Phone(c, a, 4), y = new AroundLive.Phone(c, b, 4);
                    x.more(5);
                    y.more(5);
                    eq("[甲, 乙]", who(c));
                    a.close();
                    Watcher d = new Watcher(c.s.app(), "丙");
                    y.more(10);
                    var gone = c.s.app();
                    c.quit();
                    await("断开", 3000, () -> b.over && d.over);
                    eq(503, fails(HttpServer.Halt.class, () -> gone.cams.show("丁", () -> { })).code);
                    b.close();
                    d.close();
                }
            });

            g.test("合在一条里的格式：读出来一样；长度不对、半截的都认得出", () -> {
                var o = new ByteArrayOutputStream();
                var d = new DataOutputStream(o);
                byte[] big = NetTests.rnd(5000);
                CamWireTap.write(d, 3, new CamWire.Frame('K', 123456789012L, big));
                CamWireTap.write(d, 0, CamWire.text('N', "你好"));
                byte[] all = o.toByteArray();
                var in = new DataInputStream(new ByteArrayInputStream(all));
                int[] n = {0};
                byte[] b = CamWire.block(in, new byte[16], n);
                eq(CamWire.HEAD + 5000, n[0]);
                eq(3, b[0]);
                eq((byte) 'K', b[1]);
                yes(java.util.Arrays.equals(big, java.util.Arrays.copyOfRange(b, CamWire.HEAD, n[0])), "内容变了");
                // 放得下就接着用那一块，不另外要内存
                yes(CamWire.block(in, b, n) == b, "又要了一块");
                eq("你好", new String(b, CamWire.HEAD, n[0] - CamWire.HEAD, "UTF-8"));
                eq(null, CamWire.block(in, b, n));
                fails(IOException.class, () -> CamWire.block(new DataInputStream(new ByteArrayInputStream(all, 0, 400)), new byte[16], n));
                for (int bad : new int[]{0, 9, -1, 5 << 20}) {
                    var x = new ByteArrayOutputStream();
                    new DataOutputStream(x).writeInt(bad);
                    fails(IOException.class, () -> CamWire.block(new DataInputStream(new ByteArrayInputStream(x.toByteArray())), new byte[16], n));
                }
            });
        });
    }

    /** CamWire 里写的那一头只给核心用，这里借来测 */
    private static final class CamWireTap {
        static void write(DataOutputStream o, int i, CamWire.Frame f) throws Exception {
            var m = CamWire.class.getDeclaredMethod("write", DataOutputStream.class, int.class, CamWire.Frame.class);
            m.setAccessible(true);
            m.invoke(null, o, i, f);
        }
    }
}
