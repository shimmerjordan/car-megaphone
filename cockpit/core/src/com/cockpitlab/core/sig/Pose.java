package com.cockpitlab.core.sig;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 车头朝哪、车身斜多少。拿定位、加速度计和日志里的车速、方向盘合在一起算：方向见 {@link Nose}，坡度和侧倾见 {@link Tilt}，
 * 没人记过水平时自己找，见 {@link Level}。人记的永远先用。
 */
public final class Pose {
    /** 数据页上写的来源。后两个是定位刚才没说、接着用或者推算的 */
    public static final String GPS = "定位", STILL = "定位，停车前的", GUESS = "定位，之后按方向盘推算";
    private static final String LABEL = "姿态";

    private final Cockpit c;
    private final Nose nose = new Nose();
    private final Tilt tilt = new Tilt();
    private final Level own = new Level();
    /** 人记的水平 */
    private double[] hand;
    private double pitch = Double.NaN, roll = Double.NaN;
    private double[] raw;
    private long toldAt, fedAt;

    public Pose(Cockpit c) {
        this.c = c;
        hand = Level.list(c.prefs.raw("level"));
        own.load(Json.obj(c.prefs.raw("levelAuto")));
        tune();
    }

    // ------------------------------------------------------------ 方向和海拔

    /** 定位来了一次：车速 km/h、往哪边走、海拔。没有的、不准的是 NaN */
    public void fix(double kmh, double to, double high) {
        long now = c.pf.up();
        if (!Double.isNaN(kmh)) c.feed(Sig.SPEED, kmh < 1.5 ? 0 : kmh, GPS, 5);
        nose.fix(kmh, to, c.truth.text(Sig.GEAR, now), now);
        heading(now);
        if (Double.isNaN(high)) return;
        c.feed(Sig.ALTITUDE, high, GPS, 5);
        synchronized (tilt) { if (own.high(high, c.truth.num(Sig.SPEED, now) / 3.6, now)) tune(); }
    }

    /** 有了新的车速 */
    public void moved(double kmh, long now) {
        Object s = c.live.get("steer");
        nose.move(kmh, s instanceof Number && c.live.holds("steer", now, 3000) ? ((Number) s).doubleValue() : Double.NaN, c.truth.text(Sig.GEAR, now), now);
    }

    /** 每秒一次。停着、刚好没有卫星的时候，方向和海拔接着给 */
    public void second(long now) {
        double v = c.truth.num(Sig.SPEED, now);
        nose.car(c.car().steer, c.car().base);
        moved(v, now);
        if (!c.needed(Needs.GPS)) return;
        if (nose.held(now)) heading(now);
        SignalStore.Val h = c.truth.get(Sig.ALTITUDE, now);
        if (v == 0 && h != null && now - h.at > 3000) c.feed(Sig.ALTITUDE, h.num, STILL, 5);
    }

    private void heading(long now) {
        double a = nose.now();
        if (!Double.isNaN(a)) c.feed(Sig.HEADING, a, !nose.held(now) ? GPS : c.truth.num(Sig.SPEED, now) == 0 ? STILL : GUESS, 5);
    }

    // ------------------------------------------------------------ 坡度和侧倾

    /** 加速度计的读数，单位 m/s²，安卓传感器坐标 */
    public void gravity(double x, double y, double z, String src) {
        long now = c.pf.up();
        SignalStore.Val s = c.truth.get(Sig.SPEED, now);
        double v = s == null ? Double.NaN : s.num / 3.6, side = nose.side(now);
        double[] g = {x, y, z};
        boolean log = s != null && s.prio > 5;
        synchronized (tilt) {
            if (own.feed(g, v, side, now)) tune();
            tilt.feed(g, "R".equals(c.truth.text(Sig.GEAR, now)) ? -v : v, side, log, now);
            if (tilt.ready() && !tilt.warming() && (!tilt.wild() || Double.isNaN(pitch))) { pitch = tilt.pitch(); roll = tilt.roll(); }
        }
        if (now - toldAt >= 1000) { toldAt = now; say(); }
        // 一秒十次够了。四舍五入到 0.1 度，没变的就不用再送给页面
        if (!tilt.ready() || Double.isNaN(pitch) || now - fedAt < 90) return;
        fedAt = now;
        c.feed(Sig.PITCH, Math.round(pitch * 10) / 10.0, src, 5);
        c.feed(Sig.ROLL, Math.round(roll * 10) / 10.0, src, 5);
    }

    /** 传感器关掉了，没有画面要用 */
    public void rest() {
        synchronized (tilt) { raw = tilt.current(); tilt.rest(); pitch = roll = Double.NaN; }
        c.source(LABEL, "没有画面要用，先歇着");
    }

    private void tune() {
        double[] u = hand != null ? hand : own.up();
        if (u != null) tilt.level(u, own.ahead());
    }

    private final Runnable level = new Runnable() { @Override public void run() { c.ui.toast(levelNow()); } };

    private void say() {
        int n = own.percent();
        String s = tilt.ready() ? hand != null ? "正常，按你记的水平" : "正常，水平是自动校的"
                : hand != null ? "记下水平了。再开一两公里，分清哪边是车头，就有数了"
                : (n == 0 ? "开两三公里就能自己校好" : "边开边校，到 " + n + "% 了") + "，也可以停在平地点“记一次水平”";
        c.source(LABEL, s, hand != null ? "重新记水平" : "记一次水平", level);
    }

    /** 把现在的姿态记成水平。返回给用户看的话 */
    public String levelNow() {
        if (Boolean.FALSE.equals(c.truth.parked(c.pf.up()))) return "先停在平地、挂 P 挡再点";
        if (c.waking()) return Cockpit.WAKING;
        synchronized (tilt) {
            double[] g = tilt.current();
            if (g == null) return c.needed(Needs.TILT) ? "姿态传感器还没有读数，过两秒再点。一直这样就是这台车机没有" : "姿态传感器歇着，投上用得到姿态的画面再点";
            if (!tilt.level(g, own.ahead())) return "传感器读数不正常，没有记下";
            List<Object> a = new ArrayList<Object>();
            for (double v : g) a.add(Math.round(v * 1000) / 1000.0);
            hand = g;
            c.prefs.set("level", a);
        }
        c.box.step(LABEL, "已记下水平位置");
        toldAt = 0;
        return tilt.ready() ? "已记下，现在算水平" : "记下了。再开一两公里，分清哪边是车头，坡度就出来";
    }

    // ------------------------------------------------------------ 自己找水平

    /** 水平、车头方向还没找准，想多看看传感器和海拔 */
    public boolean wants() { return hand != null ? own.ahead() == null : !own.done(); }

    /** 找到的存下来。在写盘的线程上，或者退出的时候 */
    public void save(boolean last) {
        Map<String, Object> m = own.save(last, c.pf.up());
        if (m != null) c.prefs.set("levelAuto", m);
    }

    /** 给日志包看：传感器的原始读数，和现在用的是哪个水平。没有位置 */
    public Map<String, Object> facts() {
        double[] g;
        synchronized (tilt) { g = tilt.current(); }
        return Json.map("raw", Level.show(g == null ? raw : g), "hand", Level.show(hand), "use", !tilt.ready() ? "" : hand != null ? "hand" : "auto", "auto", own.facts());
    }
}
