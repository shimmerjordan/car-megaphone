package com.car.talk;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.Live;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

/** 声浪要的数从哪来：座舱、自己读的总线、日志。总线那一头真的连起来，在座舱的测试里（BusTests 的「声浪的数据」） */
public class DriveCheck {
    private static final String TANK = "noch sa8155_v35_p02";
    private static File cockpit;
    private static void check(boolean ok, String what) { PureCheck.check(ok, what); }

    private static final class Fake implements Drive.Car {
        final File home;
        volatile String model = "别的车机";
        volatile float road;
        volatile long age, link;
        volatile int lever = 1, cog = -1, foot = -1, gas = -1, ignition = 4, kmh;
        Fake() throws Exception { home = new File(Files.createTempDirectory("drive").toFile(), "cockpit"); }
        @Override public byte[] open(String n) { try { return Files.readAllBytes(new File(cockpit, n).toPath()); } catch (java.io.IOException e) { return null; } }
        @Override public String model() { return model; }
        @Override public long up() { return System.nanoTime() / 1000000; }
        @Override public String boot() { return "n1"; }
        @Override public String build() { return "1"; }
        @Override public File home() { return home; }
        @Override public List<String> at() { return Collections.singletonList("127.0.0.1:1"); }
        @Override public long link() { return link; }
        @Override public float road() { return road; }
        @Override public long roadAge() { return age; }
        @Override public int kmh() { return kmh; }
        @Override public int lever() { return lever; }
        @Override public int cog() { return cog; }
        @Override public boolean manual() { return false; }
        @Override public int foot() { return foot; }
        @Override public int pedal(boolean g) { return g ? gas : -1; }
        @Override public int ignition() { return ignition; }
    }

    /** 假的座舱 */
    private static final class Seat implements Drive.Link {
        final Live live = new Live("一");
        volatile boolean on;
        final AtomicInteger asked = new AtomicInteger(), pulled = new AtomicInteger();
        volatile String need = "";
        long told;
        @Override public boolean on() { return on; }
        @Override public synchronized String pull(long after) {
            pulled.incrementAndGet();
            long p = live.pulse();
            String s = live.diff(after, up(), told);
            if (!s.isEmpty()) told = p;
            return s;
        }
        @Override public void need(String names) { need = names; asked.incrementAndGet(); }
        static long up() { return System.nanoTime() / 1000000; }
    }

    private static int threads(String name) {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().equals(name) && t.isAlive()) n++;
        return n;
    }
    private static boolean wait(int ms, Callable<Boolean> c) throws Exception {
        for (long end = System.nanoTime() + ms * 1000000L; System.nanoTime() < end; Thread.sleep(10)) if (c.call()) return true;
        return c.call();
    }
    private static boolean kept(Fake c, String part) throws Exception { return new String(Files.readAllBytes(new File(c.home, "settings.json").toPath()), StandardCharsets.UTF_8).replace(" ", "").contains(part); }
    private static Revs fill() { Revs v = new Revs(Engines.of("hellcat")); Drive.now().fill(v); return v; }

    /** 日志里的车速：开着开着没有新的了，两秒就算断；停着不写是正常的；匀速时本来就不写的车多等一会儿 */
    private static void gap() throws Exception {
        System.out.println("— 日志里的车速断了没有");
        CarLog l = new CarLog(CarFile.read(new String(Files.readAllBytes(new File(cockpit, "../cars/tank400-hi4t-2024.json").toPath()), StandardCharsets.UTF_8)));
        String one = "Dec 31 11:10:40.776 avasSvr.1749122..0 slog 0 [signalAdapter][1662]_VehSpd value:";
        long t = 1000000;
        check(!l.cut(t), "还没说过：当停着");
        for (int i = 0; i <= 60; i++) l.line(one + i, t += 50);
        check(l.pace == 60 && !l.cut(t + 3900) && l.cut(t + 4100), "60 公里时四秒没有新的，断了");
        l.line(one + "40", t += 5000);
        check(!l.cut(t + 3900) && l.cut(t + 4100), "又来了，数也变了：是真断过，还是四秒");
        for (int i = 40; i >= 0; i--) l.line(one + i, t += 50);
        check(!l.cut(t + 600000), "停着十分钟不写，不算断");
        for (int i = 0; i <= 50; i++) l.line(one + i, t += 50);
        l.line(one + "50.1", t += 9000);
        l.line(one + "50.2", t += 9000);
        check(!l.cut(t + 30000) && l.cut(t + 46000), "断了两次，回来都还是原来的车速：这款车匀速时不写，等 45 秒");
        l.lost();
        check(l.cut(t + 10), "日志的连接断了，马上算断");
        l.line(one + "0", t += 100);
        check(!l.cut(t + 5000), "接上了，停着");
    }

    public static void main(String[] a) throws Exception {
        cockpit = new File(a[0]);
        final Fake c = new Fake();
        final Seat seat = new Seat();
        gap();

        System.out.println("— 没有总线可读的车，照日志里的");
        check(Drive.now() == null && threads("drive") == 0, "没有跟随行车：一条线程都没有");
        Drive.follow(c);
        Drive d = Drive.now();
        Drive.follow(c);
        check(Drive.now() == d && wait(1000, () -> threads("drive") == 1) && threads("drive") == 1, "说两遍也只有一份");
        c.road = 42.5f;
        c.lever = 4;
        c.cog = 3;
        c.foot = 0;
        Revs v = fill();
        check(v.road == 42.5 && v.lever == 4 && v.real == 3 && v.foot == 0 && v.throttle == -1 && v.engine == -1 && v.force == -1, "车速、挡位、刹车照日志的，油门、转速不知道");
        Thread.sleep(400);
        check(threads("bus") == 0 && !d.json().getBoolean("bus") && d.json().getString("why").isEmpty(), "座舱不认得这款车，总线不连，也不提它");
        c.road = -1;
        c.cog = -1;
        v.real = 3;
        d.fill(v);
        check(v.road == -1 && v.real == 3 && v.lever == 4, "车速断了：说没有，挡位留着刚才的");

        System.out.println("— 座舱开着，拿它的");
        c.road = 50;
        c.cog = 3;
        long t = Seat.up();
        seat.live.alive(t);
        seat.live.put("speed", 51.2, t);
        seat.live.text("gear", "D4", t);
        seat.live.give("pedal", 23.4, t, true);
        seat.live.give("brake", 0.0, t, true);
        seat.live.give("rpm", 1730.0, t, true);
        seat.live.give("torque", 165.0, t, true);
        seat.live.give("eng", 2.0, t, true);
        seat.on = true;
        Drive.cockpit = seat;
        check(wait(2000, () -> fill().engine == 1730), "读到了");
        v = fill();
        check(v.road == 51.2 && v.lever == 4 && v.real == 4 && v.throttle == 23 && v.foot == 0 && v.force == 0.5, "车速 " + v.road + "，" + v.real + " 挡，踏板 " + v.throttle + "%，出力 " + v.force);
        check(seat.need.equals("rpm pedal throttle torque") && seat.asked.get() == 1 && threads("bus") == 0 && d.json().getBoolean("bus"), "告诉座舱要哪几样；这边不另外连");
        seat.live.text("gear", "M5", Seat.up());
        check(wait(1000, () -> fill().real == 5) && fill().manual && fill().lever == 4, "M 挡");
        seat.live.give("eng", 8.0, Seat.up(), true);
        check(wait(1000, () -> fill().engine == 0) && fill().force == -1, "发动机正停下来：转速还没掉，就当它停了");
        /* 它的车速一秒没有新的，日志里的更新，就用日志的；日志更旧就还用它的 */
        c.age = 100;
        Thread.sleep(700);
        check(fill().road == 50, "座舱的车速不新了，日志的更新，用日志的");
        c.age = 60000;
        check(fill().road == 51.2 && Drive.now().within(1000), "日志的更旧，还用座舱的");
        c.road = -1;
        check(wait(2500, () -> fill().road == -1), "两边都没有新的了，就是断了");
        c.road = 30;
        int n = seat.pulled.get();
        Thread.sleep(500);
        n = seat.pulled.get() - n;
        check(n >= 5 && n <= 14, "半秒问了座舱 " + n + " 次");

        System.out.println("— 座舱关了、又开了");
        seat.on = false;
        check(wait(1500, () -> fill().engine == -1) && fill().road == 30 && fill().lever == 4 && fill().real == 3, "座舱没了，马上照日志的，旧的转速不留");
        seat.on = true;
        check(wait(1500, () -> fill().engine == 0) && seat.asked.get() == 2, "又开了，接着拿");
        Drive.follow(null);
        check(Drive.now() == null && wait(1000, () -> threads("drive") == 0), "不跟了，线程没了");
        n = seat.pulled.get();
        Thread.sleep(200);
        check(seat.pulled.get() == n, "也不再问座舱");
        seat.on = false;

        System.out.println("— 自己连总线");
        c.model = TANK;
        c.link = 0;
        check(Drive.rules(c) != null, "座舱认得坦克 400");
        Drive.follow(c);
        check(wait(3000, () -> Drive.now().json().getString("why").equals("等实车数据")) && Drive.now().waits() && Drive.now().ignition() == 4, "一行日志都没有的车，要等一分钟：" + Drive.now().json());
        c.link = Seat.up();
        c.lever = 4;
        check(wait(3000, () -> { c.link = Seat.up(); return Drive.now().json().getString("why").contains("挂 P 挡"); }) && !Drive.now().waits(), "没连过的，开着车不连：" + Drive.now().json());
        c.lever = 1;
        check(wait(4000, () -> { c.link = Seat.up(); return Drive.now().json().getString("why").contains("没读到"); }) && Drive.now().json().getBoolean("again"), "停好了才去连；连不上说得出来，能点再试：" + Drive.now().json());
        check(fill().road == 30, "这期间照日志的");
        Drive.follow(null);
        check(wait(1500, () -> threads("bus") == 0 && threads("drive") == 0), "不跟了，总线的线程也没了");
        Files.write(new File(c.home, "settings.json").toPath(), "{\"bus\":false,\"other\":7}".getBytes(StandardCharsets.UTF_8));
        Drive.follow(c);
        check(wait(2000, () -> Drive.now().json().getInt("sw") == 1) && Drive.now().json().getString("why").isEmpty() && !Drive.now().waits() && threads("bus") == 0, "在座舱里关掉了总线，这边也不连：" + Drive.now().json());
        check(fill().road == 30, "关着也照日志的跟车速");
        Drive.now().allow(true);
        check(wait(3000, () -> { c.link = Seat.up(); return Drive.now().json().getInt("sw") == 2 && !Drive.now().json().getString("why").isEmpty(); }) && kept(c, "\"bus\":true") && kept(c, "\"other\":7"), "这边打开，马上接着连，别的设置不动：" + Drive.now().json());
        Drive.now().allow(false);
        check(wait(3000, () -> threads("bus") == 0 && Drive.now().json().getInt("sw") == 1 && Drive.now().json().getString("why").isEmpty()) && kept(c, "\"bus\":false"), "这边关掉，马上断开，下次也不连：" + Drive.now().json());
        seat.on = true;
        check(wait(1500, () -> Drive.now().json().getInt("sw") == 0), "座舱开着的时候，归座舱的开关管");
        Drive.now().allow(true);
        check(kept(c, "\"bus\":false"), "这时候这边不写它的设置");
        seat.on = false;
        Drive.follow(null);
        Drive.cockpit = null;
        check(wait(1000, () -> threads("drive") == 0), "收尾");
        System.out.println(PureCheck.fails == 0 ? "全部通过" : PureCheck.fails + " 项失败");
        System.exit(PureCheck.fails == 0 ? 0 : 1);
    }
}
