package com.cockpitlab.sim;

import com.cockpitlab.core.cam.Tapes;

import java.util.ArrayList;
import java.util.List;

import static com.cockpitlab.sim.T.*;

/** 摄像头用哪种解码器、什么时候换。真的解码器停住是什么样，在模拟器上试，见 smoke.py 的 jam */
final class TapeTests {
    /** 每 0.2 秒问一次，问到要换为止，返回用了多久；ms 毫秒里一直不换就是 -1 */
    private static long wait(Tapes.Use u, long up, long ms, boolean born) {
        for (long t = 0; t <= ms; t += 200) if (u.mind(up + t, t, born, false, false) != null) return t;
        return -1;
    }

    private static List<Tapes.Use> open(Tapes t, int n, long up) {
        List<Tapes.Use> l = new ArrayList<>();
        for (int i = 0; i < n; i++) l.add(t.open(up));
        return l;
    }

    private static void shut(Tapes.Use u, long up) { u.close(up); u.ended(); }

    private static void ok(boolean b) { ok("不对", b); }
    private static void ok(String why, boolean b) { yes(b, why); }

    static void add() {
        T.SUITES.put("解码器", g -> {
            g.test("四路都先用处理器解，不碰显卡里的", () -> {
                Tapes t = new Tapes();
                for (Tapes.Use u : open(t, 4, 1000)) ok(u.soft());
            });

            g.test("处理器忙不过来：一次挪一路去显卡，隔 3 秒再看；十分钟以后重新都用处理器", () -> {
                Tapes t = new Tapes();
                List<Tapes.Use> l = open(t, 4, 1000);
                ok(l.get(0).mind(5000, 0, true, true, false) != null);
                // 刚挪走一路，别的先看看好了没有
                eq(null, l.get(1).mind(5100, 0, true, true, false));
                shut(l.get(0), 5100);
                Tapes.Use a = t.open(5100);
                ok(!a.soft());
                eq(null, l.get(1).mind(8200, 0, true, false, false));
                ok(l.get(1).mind(8300, 0, true, true, false) != null);
                shut(l.get(1), 8300);
                Tapes.Use b = t.open(8300);
                ok(!b.soft());
                shut(a, 9000);
                ok("还在十分钟里，多的那一路照样用显卡", !t.open(9000).soft());
                shut(b, 700000);
                ok(t.open(700000).soft());
            });

            g.test("只有一路也忙不过来，就整个交给显卡；显卡不能用就不挪", () -> {
                Tapes t = new Tapes();
                Tapes.Use a = t.open(1000);
                ok(a.mind(4000, 0, true, true, false) != null);
                shut(a, 4000);
                Tapes.Use b = t.open(4000);
                ok(!b.soft());
                b.failed(5000);
                shut(b, 5000);
                Tapes.Use c = t.open(5000);
                ok(c.soft());
                eq(null, c.mind(9000, 0, true, true, false));
            });

            g.test("显卡里的停住：不到一秒半就换回处理器，十分钟不再用；再停一次，一小时不用", () -> {
                Tapes t = new Tapes();
                Tapes.Use a = t.open(0);
                a.mind(0, 0, true, true, false);
                shut(a, 0);
                Tapes.Use b = t.open(0);
                ok(!b.soft());
                long w = wait(b, 10000, 5000, true);
                ok("用了 " + w, w > 800 && w <= 1500);
                // 它收不回来，也不耽误别的
                b.close(11000);
                Tapes.Use c = t.open(11000);
                ok(c.soft());
                b.ended();
                eq(null, c.mind(20000, 0, true, true, false));
                shut(c, 500000);
                // 十分钟过了，处理器又忙不过来，再试一次显卡
                c = t.open(700000);
                ok(c.soft());
                ok(c.mind(710000, 0, true, true, false) != null);
                shut(c, 710000);
                b = t.open(710000);
                ok(!b.soft());
                ok(wait(b, 720000, 5000, true) > 0);
                shut(b, 722000);
                c = t.open(722000);
                ok(c.soft());
                eq(null, c.mind(1300000, 0, true, true, false));
                ok(c.mind(1400000, 0, true, true, false) != null);
            });

            g.test("显卡里的收不回来：收完之前一直不用它", () -> {
                Tapes t = new Tapes();
                Tapes.Use a = t.open(0);
                a.mind(0, 0, true, true, false);
                shut(a, 0);
                Tapes.Use b = t.open(0);
                ok(!b.soft());
                b.close(1000);
                ok("刚叫它收，还不算卡着", !t.open(2000).soft());
                eq(1, t.stuck(4000));
                ok(t.open(4000).soft());
                b.ended();
                eq(0, t.stuck(4000));
                ok(!t.open(4000).soft());
            });

            g.test("整台车机停顿一下：不怪解码器；处理器解的多等一会儿，先原样重开一次", () -> {
                Tapes t = new Tapes();
                List<Tapes.Use> l = open(t, 4, 0);
                for (long up = 0; up < 20000; up += 200) for (Tapes.Use u : l) eq(null, u.mind(up, up, true, false, true));
                eq(-1L, wait(l.get(0), 30000, 2500, true)); // 停 2.5 秒以内自己好了的不算
                long w = wait(l.get(1), 40000, 9000, true);
                ok("用了 " + w, w > 2500 && w <= 3200);
                for (Tapes.Use u : l) { u.failed(43000); u.close(43000); }
                l = open(t, 4, 43000);
                for (Tapes.Use u : l) ok("四路一起坏只算一次，还是用处理器", u.soft());
            });

            g.test("处理器解的连着停住：换显卡试；显卡也停住就还用处理器", () -> {
                Tapes t = new Tapes();
                Tapes.Use a = t.open(0);
                ok(wait(a, 1000, 9000, true) > 0);
                shut(a, 4000);
                a = t.open(4000);
                ok(a.soft());
                ok("头一张多等一会儿", wait(a, 4000, 3900, false) < 0);
                ok(wait(a, 8000, 9000, false) > 0);
                shut(a, 12200);
                a = t.open(12200);
                ok(!a.soft());
                ok(wait(a, 12200, 9000, false) > 0);
                shut(a, 15100);
                ok(t.open(15100).soft());
            });

            g.test("解出来的画面这台车用不了：马上重开一次，还不行就换显卡，一分钟里都用显卡", () -> {
                Tapes t = new Tapes();
                List<Tapes.Use> l = open(t, 4, 0);
                for (int i = 0; i < 4; i++) { l.get(i).failed(100 + i); shut(l.get(i), 100 + i); }
                List<Tapes.Use> m = open(t, 4, 110);
                for (Tapes.Use u : m) ok(u.soft());
                for (int i = 0; i < 4; i++) { m.get(i).failed(200 + i); shut(m.get(i), 200 + i); }
                for (Tapes.Use u : open(t, 4, 210)) ok(!u.soft());
                ok(!t.open(50000).soft());
                ok(t.open(61000).soft());
            });

            g.test("系统管解码的程序重启了一下，两种都报错：过一会儿再开就好，不用等", () -> {
                Tapes t = new Tapes();
                Tapes.Use a = t.open(0);
                for (long up = 10; up < 60; up += 10) { a.failed(up); shut(a, up); a = t.open(up); ok(a != null); }
                shut(a, 700);
                ok(t.open(800).soft());
            });

            g.test("录像程序刚停的那十几秒：显卡里的一个也不开，处理器再忙、再坏也先用处理器；过了就能开", () -> {
                Tapes t = new Tapes();
                t.rest(20000);
                Tapes.Use a = t.open(5000);
                ok(a.soft());
                eq(null, a.mind(9000, 0, true, true, false));
                a.failed(10000);
                shut(a, 10000);
                a = t.open(10050);
                a.failed(10100);
                shut(a, 10100);
                // 处理器连着坏了两次，平常该换显卡了
                ok(t.open(10200).soft());
                ok(t.open(19900).soft());
                ok(!t.open(20000).soft());
            });

            g.test("哪一种都解不出来，已经二十秒了：是车机的视频解码停了。出过画面的、只试过一种的、隔很久才坏一次的都不算", () -> {
                Tapes t = new Tapes();
                long up = 0;
                int n = 0;
                for (; up < 90000 && !t.dead(up); up += 5000, n++) { Tapes.Use u = t.open(up); u.failed(up + 4000); shut(u, up + 4000); }
                ok("第 " + n + " 个，" + up, n >= 4 && up >= 20000 && up <= 30000);
                t.open(up).fine();
                ok(!t.dead(up));
                // 显卡里的正歇着，只有处理器解的在坏
                t = new Tapes();
                t.rest(1000000);
                for (up = 0; up < 60000; up += 5000) { Tapes.Use u = t.open(up); u.failed(up + 4000); shut(u, up + 4000); ok(!t.dead(up + 4000)); }
                t = new Tapes();
                for (up = 0; up < 2000000; up += 130000) { Tapes.Use u = t.open(up); u.failed(up + 100); shut(u, up + 100); ok(!t.dead(up + 200)); }
            });

            g.test("收不完的攒多了：不再开新的，收完了就能开", () -> {
                Tapes t = new Tapes();
                List<Tapes.Use> l = open(t, 4, 0);
                for (Tapes.Use u : l) { u.close(0); u.close(100); }
                l.addAll(open(t, 4, 0));
                for (Tapes.Use u : l) { ok(u.soft()); u.close(0); }
                ok(t.open(1000).soft());
                // 处理器的八个都卡着，显卡的还能试
                Tapes.Use a = t.open(5000);
                ok(!a.soft());
                a.close(5000);
                eq(null, t.open(9000));
                l.get(0).ended();
                ok(t.open(9000).soft());
            });
        });
    }
}
