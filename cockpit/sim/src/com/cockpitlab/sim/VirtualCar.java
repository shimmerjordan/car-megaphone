package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.Pose;
import com.cockpitlab.core.sig.Sig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * 一台会动的虚拟坦克400。踩油门、打方向、开门、开灯都有反应，
 * 并照 2026-12-29 实车采集的写法、快慢往假 QNX 的日志里写，应用读到的和在真车上一样。
 *
 * 车的动力只求像，不求准：质量、阻力、功率取的是大概值。
 */
public final class VirtualCar {
    private static final double G = 9.81, MASS = 2750, BASE = 2.85, RATIO = 17.3;
    private static final String AVAS = "avasSvr.1757312", PRO = "PRO.1654907", CLST = "CLST.471108", HMI = "HMI.471110", GAUGE = "GAUGE.684106", HUD = "HUD.684108";

    private final FakeQnx log;
    private final Random rnd = new Random(7);
    /** 人能动的东西，名字就是页面上控件的名字 */
    private final Map<String, Double> in = new TreeMap<>();
    private String scene = "city";
    private double rpm, foot;
    /** 空调、低压电器、对外放电：开了电源以来各用了多少千瓦时。cold 是空调开了多久 */
    private final double[] spent = new double[3];
    private double cold;
    private double t, v, a, steer, yaw, x, y, heading = 90, odo = 12680.7, trip, kw, push, amps, volt = 368, fuelUse, used, temp = 14.5, blinkAt = -1;
    private int gear = 1, eng, blink, edges;
    private boolean on = true, logOff;

    /** 上一次写进日志的值，变了才写 */
    private final Map<String, Object> told = new HashMap<>();
    private final Map<String, Double> due = new HashMap<>();

    /** 旁边的车：横向米、纵向米、速度 m/s、是不是大车 */
    private static final class Other {
        double x, z, v; int kind, lane;
        Other(int lane, double z, double v, int kind) { this.lane = lane; this.x = lane * 3.6; this.z = z; this.v = v; this.kind = kind; }
    }

    private final List<Other> others = new ArrayList<>(List.of(new Other(0, 34, 12, 0), new Other(-1, -14, 15, 0), new Other(1, 58, 10, 1), new Other(-1, 70, 13, 1)));

    private static final String[] DOOR = {"DrvDoorSts", "PassengerDoorSts", "LRDoorSts", "RRDoorSts", "TrunkSts"};

    /** 路线的一段：多长、限速、走完往哪拐、停不停 */
    private record Leg(double len, double limit, int turn, double stop, String road) { }

    private static final Map<String, List<Leg>> ROUTES = Map.of(
            "city", List.of(new Leg(420, 60, 90, 0, "知春路"), new Leg(560, 60, 0, 5, "知春路"), new Leg(380, 60, -90, 0, "学院路"), new Leg(760, 70, 0, 4, "学院路"),
                    new Leg(300, 60, -90, 0, "北四环西路"), new Leg(900, 80, -90, 0, "中关村大街"), new Leg(700, 60, 0, 6, "中关村大街"), new Leg(460, 60, 90, 0, "知春路")),
            "highway", List.of(new Leg(5200, 120, 0, 0, "京藏高速"), new Leg(3800, 100, 0, 0, "京藏高速"), new Leg(6400, 120, 0, 0, "京藏高速")),
            "trail", List.of(new Leg(160, 22, 70, 0, "没有名字的路"), new Leg(220, 28, -80, 0, "没有名字的路"), new Leg(120, 16, 40, 3, "没有名字的路"), new Leg(260, 30, -30, 0, "没有名字的路")));
    private int leg;
    private double done, turned, waiting;

    public VirtualCar(FakeQnx q) {
        log = q;
        q.driven = true;
        Object[] d = {"throttle", 0, "brake", 0, "wheel", 0, "lever", 5, "dFL", 0, "dFR", 0, "dRL", 0, "dRR", 0, "dT", 0, "dH", 0, "pos", 1, "low", 1, "high", 0, "turn", 0,
                "lock", 1, "belt", 0, "mode", 0, "four", 2, "lockR", 0, "espOff", 0, "hyb", 2, "regen", 2, "hudSw", 1, "hudDrv", 1, "hudNavi", 1, "fuel", 63.4, "soc", 71,
                "tp0", 238, "tp1", 236, "tp2", 241, "tp3", 240, "acc", 0, "accSet", 80, "pitch", 0, "roll", 0, "traffic", 1, "lanes", 1, "nav", 1, "music", 1, "power", 1,
                // 下面两个单位是千瓦：plug 插着充电，v2l 对外放电
                "steerHeat", 0, "acOn", 0, "acFan", 2, "plug", 0, "v2l", 0,
                // 车窗开了多少，关严是 0，全开 26；车外几度
                "wFL", 0, "wFR", 0, "wRL", 0, "wRR", 0, "roof", 0, "outTemp", 12};
        for (int i = 0; i < d.length; i += 2) in.put((String) d[i], ((Number) d[i + 1]).doubleValue());
    }

    private static final double[] AT = {0, 5.288, 3.243, 2.252, 1.636, 1.211, 1, 0.867, 0.717, 0.598};

    /** 总线上的数，给 FakeBus 用，说的要和日志里一样。没有的是 NaN：编一个数会盖过日志里的 */
    synchronized double bus(String k) {
        int lever = (int) in("lever");
        switch (k) {
            case "off": return on ? 0 : 1;
            case "eng": return eng;
            // 发动机转着，转速就一直在轻轻地抖；怠速时节气门也不全关
            case "rpm": return !on ? 0 : rpm > 300 ? rpm + Math.random() * 8 - 4 : rpm;
            case "pedal": return foot;
            case "throttle": return eng == 2 ? 6.7 + foot * 0.8 : 6.7;
            case "torque": return eng == 2 ? 12 + foot * 0.7 : 0;
            case "steer": return steer;
            case "w0": case "w1": case "w2": case "w3": return Math.abs(v + yaw * 0.8 * (k.charAt(1) % 2 == 0 ? 1 : -1)) * 3.6;
            case "speed": return v * 3.6;
            case "accel": return a;
            case "volt": return volt;
            case "amp": return amps;
            case "cabin": return temp;
            case "brake": return in("brake") > 0 ? 1 : 0;
            case "soc": case "outTemp": case "dT": case "dFL": case "dH": return in(k);
            // 总线上挡杆是 P R N D M 排下来的；第几挡那里，倒挡写 8
            case "lever": return lever == 0 ? 0 : lever == 8 ? 4 : 8 - lever;
            case "gearNo": return lever == 7 ? 8 : lever == 5 || lever == 8 ? gear : 0;
            case "mode": return MODE_PRO[Math.max(0, Math.min(5, (int) in("mode")))];
            case "four": return in("four") == 4 ? 6 : in("four");
            default: return Double.NaN;
        }
    }

    private static final int[] MODE_KEY = {28, 29, 3, 5, 4, 12};

    /** 适配服务的回答，给 FakeKeys 用。写法和编号照实车。挡位只有 P 是 3 读到过，别的是随便写的 */
    synchronized String key(String k) {
        int lever = (int) in("lever"), mode = Math.max(0, Math.min(5, (int) in("mode")));
        switch (k) {
            case "car.basic.window_status": return "{" + glass("wFL") + "," + glass("wFR") + "," + glass("wRL") + "," + glass("wRR") + "}";
            case "car.basic.sunroof_status": return whole("roof");
            case "car.basic.door_status": return "{" + whole("dFL") + "," + whole("dFR") + "," + whole("dRL") + "," + whole("dRR") + ",-1,-1}";
            case "car.basic.door_lock_status": return in("lock") > 0 ? "1" : "3";
            case "car.drive_setting.drive_mode": return "" + MODE_KEY[mode];
            case "car.off_road_info.driving_mode.state": return "" + MODE_KNOB[mode];
            case "car.off_road_info.tod.systemoper_mode": return in("four") == 4 ? "6" : whole("four");
            case "car.off_road_info.four_low_mode_state": return in("four") == 4 ? "1" : "0";
            case "car.off_road_info.rear.edl.state": return whole("lockR");
            case "car.off_road_info.front.edl.state": case "car.off_road_info.cco.status": case "car.off_road_info.tab.state": return "0";
            case "car.basic.power_mode": return on ? "2" : "0";
            case "car.basic.driving_ready_state": return on ? "1" : "0";
            case "car.basic.gear_status": return lever == 0 ? "3" : lever == 7 ? "4" : lever == 6 ? "0" : lever == 5 ? "2" : "5";
            case "car.basic.current_gear": return lever == 5 || lever == 8 ? "" + gear : "0";
            case "car.basic.vehicle_speed": return "" + Math.round(v * 36) / 10.0;
            case "car.basic.hand_brake_status": return lever == 0 ? "1" : "0";
            case "car.basic.low_beam_light_status": return whole("low");
            case "car.basic.high_beam_light_status": return whole("high");
            case "car.basic.outside_temp": return "" + r2(in("outTemp"));
            case "car.basic.baropressure": return "1009";
            case "car.basic.remain_fuel_percentage": return whole("fuel");
            case "car.ev_info.cur_battery_power_percentage": return whole("soc");
            case "car.basic.remain_odometer": return "" + Math.round(in("fuel") * 8.4);
            case "car.basic.total_odometer": return "" + (long) odo;
            case "car.basic.avg_fuel_consumption": return "5.8";
            default: return "<null>";
        }
    }

    private String whole(String k) { return "" + Math.round(in(k)); }

    /** 关严是 1，开着是 2 到 26 */
    private int glass(String k) { return in(k) > 0 ? (int) Math.max(2, Math.min(26, Math.round(in(k)))) : 1; }

    private double in(String k) { return in.getOrDefault(k, 0.0); }

    private int heat;
    /** 按一下空调里的“方向盘加热” */
    synchronized void heat() { in.put("steerHeat", in("steerHeat") > 0 ? 0.0 : 1.0); }

    public synchronized void set(String k, double val) {
        if (!in.containsKey(k) || Double.isNaN(val)) return;
        in.put(k, val);
        // 自己动手开，就不再自动驾驶
        if (k.equals("throttle") || k.equals("brake") || k.equals("wheel") || k.equals("lever")) manual();
    }

    private void manual() { if (!scene.isEmpty()) { scene = ""; in.put("turn", 0.0); in.put("throttle", 0.0); in.put("brake", 0.0); } }

    /** 场景：city、highway、trail 自动开；park 停好；空串是自己开 */
    public synchronized void scene(String s) {
        scene = s;
        leg = 0;
        done = turned = waiting = 0;
        boolean trail = s.equals("trail");
        in.put("throttle", 0.0);
        in.put("brake", s.equals("park") ? 0.3 : 0);
        in.put("wheel", 0.0);
        in.put("turn", 0.0);
        in.put("lever", s.equals("park") ? 0.0 : 5.0);
        in.put("mode", trail ? 3.0 : 0.0);
        in.put("four", trail ? 3.0 : 2.0);
        in.put("lockR", trail ? 1.0 : 0.0);
        in.put("lanes", trail || s.equals("park") ? 0.0 : 1.0);
        in.put("traffic", trail || s.equals("park") ? 0.0 : 1.0);
        in.put("pitch", 0.0);
        in.put("roll", 0.0);
        if (s.equals("park")) v = 0;
    }

    public synchronized String scene() { return scene; }
    public synchronized void cut(boolean off) { logOff = off; }

    /** 刚才放的是录下的日志，应用听到的不是这台车的。把现在的都再说一遍 */
    public synchronized void again() { told.clear(); }

    /** 断电再上电 */
    public synchronized void ignition(boolean up) {
        on = up;
        in.put("power", up ? 1.0 : 0.0);
        if (!logOff) log.log("vt_avm.380992..0", "slog", "[signalAdapter][1032]PEPS2_SysPowerMod value:" + (up ? 2 : 0));
        if (up) { told.clear(); due.clear(); Arrays.fill(spent, 0); } else { v = 0; eng = 0; in.put("lever", 0.0); }
    }

    // ------------------------------------------------------------ 动起来

    public synchronized void step(double dt) {
        t += dt;
        if (on != in("power") > 0) ignition(in("power") > 0);
        int lever = (int) in("lever");
        double thr = in("throttle"), brk = in("brake"), want = in("wheel");
        if (on && ROUTES.containsKey(scene)) {
            double[] c = drive(dt);
            thr = c[0];
            brk = c[1];
            want = c[2];
        } else if (on && in("acc") > 0 && lever == 5 && brk == 0) {
            double d = follow(in("accSet") / 3.6);
            thr = Math.max(0, d);
            brk = Math.max(0, -d);
        }
        double rate = 420 * dt;
        steer += Math.max(-rate, Math.min(rate, want - steer));
        boolean fwd = lever == 5 || lever == 8, rev = lever == 7;
        double pull = on && (fwd || rev) ? thr * Math.min(4.6, 210000 / MASS / Math.max(v, 4)) : 0;
        double drag = v > 0.02 ? (400 + 0.95 * v * v) / MASS + (fwd && thr == 0 && v > 2 ? 0.25 + 0.2 * in("regen") : 0) : 0;
        double creep = on && fwd && thr == 0 && brk == 0 && v < 1.6 && scene.isEmpty() ? 0.5 : 0;
        double hill = v > 0.02 || thr > 0 ? G * Math.sin(Math.toRadians(in("pitch"))) * (rev ? -1 : 1) : 0;
        a = pull + creep - drag - hill - (v > 0.01 ? brk * 9.2 : 0);
        if (lever == 0) a = v > 0 ? -6 : 0;
        double was = v;
        v = Math.max(0, Math.min(rev ? 5 : 52, v + a * dt));
        a = (v - was) / dt;
        double way = v * dt * (rev ? -1 : 1);
        yaw = v / BASE * Math.tan(Math.toRadians(steer / RATIO)) * (rev ? -1 : 1);
        heading = (heading + Math.toDegrees(yaw * dt) + 360) % 360;
        x += way * Math.sin(Math.toRadians(heading));
        y += way * Math.cos(Math.toRadians(heading));
        odo += Math.abs(way) / 1000;
        trip += Math.abs(way) / 1000;
        shift(thr);
        energy(dt, pull, brk);
        foot += (thr * 100 - foot) * Math.min(1, dt / 0.08);
        // 起步时变矩器在滑，转速不低于一千多
        rpm += ((eng == 0 ? 0 : Math.max(v < 1 ? 980 : 1150, v / 2.5186 * 60 * 4.1 * (gear > 0 ? AT[gear] : 0)) + thr * 260) - rpm) * Math.min(1, dt / 0.18);
        if (rpm < 1) rpm = 0;
        blinker();
        around(dt);
        if (!logOff) { if (on) write(); else if (every("off", 30)) avasOther(); }
    }

    private void shift(double thr) {
        if (v < 0.3) { gear = 1; return; }
        double k = v * 3.6 / (1 + thr * 0.9);
        double[] up = {13, 23, 34, 46, 58, 72, 88, 106};
        int g = 1;
        for (double u : up) if (k > u) g++;
        if (g > gear || k < (gear > 1 ? up[gear - 2] - 5 : 0)) gear = g;
    }

    private void energy(double dt, double pull, double brk) {
        double p = MASS * pull * v / 1000 / 0.88, soc = in("soc");
        int hyb = (int) in("hyb");
        boolean need = in("fuel") > 0 && (hyb == 0 || soc < 18 || hyb == 2 && (p > 62 || v > 22.5));
        if (need && eng == 0) { eng = 1; due.put("eng", t + 0.3); } else if (eng == 1 && t > due.getOrDefault("eng", 0.0)) eng = 2;
        else if (!need && eng == 2 && p < 30 && t > due.getOrDefault("engKeep", 0.0)) { eng = 8; due.put("eng", t + 0.3); } else if (eng == 8 && t > due.getOrDefault("eng", 0.0)) eng = 0;
        if (need) due.put("engKeep", t + 6);
        double back = brk > 0 || pull == 0 ? -Math.min(58, MASS * Math.max(0, Math.min(2.2, brk * 9.2 + (v > 3 ? 0.3 + 0.2 * in("regen") : 0))) * v / 1000 * 0.62) : 0;
        // 空调刚开时最费电，几分钟后降下来
        cold = in("acOn") > 0 ? cold + dt : 0;
        double[] use = {cold > 0 ? 0.8 + 2.2 * Math.exp(-cold / 200) : 0, 0.35, in("v2l")};
        for (int i = 0; i < use.length; i++) spent[i] += use[i] * dt / 3600;
        double batt = 0.1 + use[0] + use[1] + use[2] - (v == 0 && in("lever") == 0 ? in("plug") : 0) + (eng == 2 ? p * 0.35 - 4 : p) + back;
        kw += (batt - kw) * Math.min(1, dt / 0.25);
        push += (p + back - push) * Math.min(1, dt / 0.25);
        volt = 344 + soc * 0.27 - kw * 0.09;
        amps = kw * 1000 / volt;
        in.put("soc", Math.max(0, Math.min(100, soc - kw * dt / 3600 / 37.1 * 100)));
        fuelUse = eng == 2 ? 1.2 + p * 0.65 * 0.27 : 0;
        used += fuelUse * dt / 3600;
        in.put("fuel", Math.max(0, in("fuel") - fuelUse * dt / 3600 / 70 * 100));
        if (every("cabin", 40) && temp < 22) temp += 0.5;
    }

    private void blinker() {
        if ((int) in("turn") == 0) { blinkAt = -1; blink = 0; return; }
        if (blinkAt < 0) blinkAt = t;
        blink = (t - blinkAt) % 0.71 < 0.355 ? (int) in("turn") : 0;
    }

    /** 想跟到 to 这么快，前面有车就别撞上。正数是油门，负数是刹车 */
    private double follow(double to) {
        if (in("traffic") > 0) for (Other o : others) if (o.lane == 0 && o.z > 0 && o.z < 90) to = Math.min(to, Math.max(0, o.v + (o.z - 9 - v * 1.3) * 0.28));
        double e = to - v;
        return e > 0 ? Math.min(0.75, e * 0.16 + 0.08 + 0.95 * v * v / MASS / 4.6) : Math.max(-0.45, e * 0.055);
    }

    /** 沿路线开。返回油门、刹车、方向盘角度 */
    private double[] drive(double dt) {
        List<Leg> r = ROUTES.get(scene);
        Leg l = r.get(leg % r.size());
        boolean trail = scene.equals("trail");
        done += v * dt;
        double left = l.len - done, corner = trail ? 3.2 : 6.2;
        double to = l.limit / 3.6 * (trail ? 0.8 : 0.93);
        if (l.stop > 0) to = Math.min(to, Math.sqrt(Math.max(0, 2 * 1.7 * (left - 1))));
        else if (l.turn != 0) to = Math.min(to, Math.sqrt(corner * corner + 2 * 1.5 * Math.max(0, left)));
        double wheel = trail ? 26 * Math.sin(t / 1.7) + 14 * Math.sin(t / .9) : scene.equals("highway") ? 5 * Math.sin(t / 6.5) : 3 * Math.sin(t / 3.1);
        in.put("turn", l.turn != 0 && left < (trail ? 0 : 75) || turned != 0 && !trail ? l.turn > 0 ? 1.0 : 2.0 : 0.0);
        if (l.stop > 0 && v < 0.6 && (left < 1.6 || queued())) {
            waiting += dt;
            if (waiting < l.stop) return new double[]{0, 0.35, 0};
            next();
        } else if (left <= 0) {
            if (l.turn == 0) next();
            else {
                to = corner;
                wheel = Math.signum(l.turn) * (trail ? 210 : 235);
                turned += Math.toDegrees(yaw * dt);
                if (Math.abs(turned) >= Math.abs(l.turn) - 5) next();
            }
        }
        if (trail) {
            in.put("pitch", 9 * Math.sin(t / 3.4) + 4 * Math.sin(t / 1.3));
            in.put("roll", 7 * Math.sin(t / 2.7 + 1) + 3 * Math.sin(t / 1.1));
        }
        double d = follow(to);
        // 红灯前照剩下的距离刹，正好停在线上
        double need = l.stop > 0 && left > 0 ? v * v / 2 / Math.max(0.5, left - 1) : 0;
        if (need > 1.6) d = Math.min(d, -need / 9.2);
        return new double[]{Math.max(0, d), Math.max(0, -d), wheel};
    }

    private void next() { leg++; done = turned = waiting = 0; }

    /** 红灯前排在别人后面：前车停住了，到不了停车线，就在原地等 */
    private boolean queued() {
        if (in("traffic") > 0 && stopping()) for (Other o : others) if (o.lane == 0 && o.z < 12 && o.v < 0.6) return true;
        return false;
    }

    private void around(double dt) {
        List<Leg> r = ROUTES.get(scene);
        // 前车按限速开，忽快忽慢一点。跟着你的车速走的话，两辆车会越跟越慢
        double lead = r == null ? v * 0.98 + 0.4 * Math.sin(t / 5) : r.get(leg % r.size()).limit / 3.6 * (0.92 + 0.08 * Math.sin(t / 9));
        for (Other o : others) {
            double cruise = o.lane < 0 ? Math.max(9, v + 2.5) : o.lane > 0 ? Math.max(6, v - 3.5) : Math.max(7, lead);
            if (o.lane == 0 && stopping()) cruise = 0;
            o.v += (cruise - o.v) * Math.min(1, dt / 3);
            o.z += (o.v - v) * dt;
            if (o.lane == 0) { if (o.z < 7) o.z = 7; if (o.z > 75) o.z = 75; }
            else if (o.z > 95) { o.z = -28; o.v = v + 3; o.kind = rnd.nextInt(3) == 0 ? 1 : 0; } else if (o.z < -32) { o.z = 92; o.kind = rnd.nextInt(3) == 0 ? 1 : 0; }
        }
    }

    private boolean stopping() {
        List<Leg> r = ROUTES.get(scene);
        return r != null && r.get(leg % r.size()).stop > 0 && r.get(leg % r.size()).len - done < 40;
    }

    // ------------------------------------------------------------ 写日志

    private boolean every(String k, double sec) {
        if (t < due.getOrDefault("." + k, 0.0)) return false;
        due.put("." + k, t + sec);
        return true;
    }

    /** 和上次写的不一样才写 */
    private boolean fresh(String k, Object val) { return !val.equals(told.put(k, val)); }

    private void pro(int id, String val) { log.log(PRO, "PRO", "broadcast " + id + ",0 " + val + " ;  "); }
    private void pro(int id, int val) { if (fresh("p" + id, val)) pro(id, String.valueOf(val)); }
    private static String f6(double d) { return String.format(Locale.US, "%.6f", d); }
    private void slog(int line, String text) { log.log(AVAS, "slog", "[signalAdapter][" + line + "]" + text); }

    private void avasOther() {
        log.log(AVAS, "slog", String.format(Locale.US, "[writeData][358][AVAS-OTHER]receive mode:2, gear:%d, speed:%.3f, speedValid:1, engineRuning:%d, power mode:%d, powermodValid:1",
                (int) in("lever"), v * 3.6, eng == 2 ? 3 : eng == 8 ? 6 : eng == 1 ? 2 : 1, on ? 2 : 0));
    }

    /** 报警灯那一行里有个一直在走的数 */
    private int ttAt;

    private static final int[] MODE_PRO = {28, 29, 2, 3, 4, 5}, MODE_KNOB = {10, 15, 12, 11, 13, 0}, MODE_CLST = {6, 8, 12, 5, 7, 9}, MODE_TT = {23, 24, 5, 6, 7, 8};
    static final List<String> MODES = List.of("std", "4h", "snow", "mud", "sand", "low");

    private void write() {
        // 车速：总线精度 0.05625 km/h
        double kmh = Math.round(v * 3.6 / 0.05625) * 0.05625;
        int shown = kmh < 0.3 ? 0 : (int) Math.floor(kmh * 1.03 + 1.25);
        if (every("esp", 0.04) && fresh("esp", kmh)) slog(222, "ESP_FD2_VehSpd value:" + f6(kmh));
        if (every("wheel", 0.5)) for (int i = 0; i < 4; i++) {
            // 转弯时外侧的轮子跑得快；轮距 1.6 米
            double w = Math.round(Math.abs(v + yaw * 0.8 * (i % 2 == 0 ? 1 : -1)) * 3.6 / 0.05625) * 0.05625;
            if (fresh("wheel" + i, w)) log.log(PRO, "PRO", "broadcast " + (65544 + i) + ",133 " + f6(w) + " 133 0 ;  ");
        }
        if (every("spd", 0.06) && fresh("spd", kmh)) { pro(3342356, f6(kmh)); log.log(PRO, "PRO", "broadcast 65537,0 " + f6(kmh) + " 0 1 ;  "); }
        if (fresh("shown", shown)) pro(7012371, f6(shown));
        if (v > 0 && every("gauge", 0.2)) {
            int c = (int) ((kmh * 1.03 + 1.25) * 10);
            log.log(GAUGE, "GAUGE", "ProcessSpeedo speedo.VehSpdCalculated " + c + " speedo.VehSpdMax 2600 speedo.VehSpdUnit 0 speedo.VehRunningSts 0 speedo.RedDispaly 0 speedo.VehSpdReal "
                    + (int) (kmh * 100) + " speedo.VehSpdAnalog " + c + " speedo.VehSpdCalculatedMetric " + c + " ");
        }
        if (v > 0 && every("edge", 0.041)) {
            edges = (edges + (int) (v * 1.9) + 1) % 256;
            String[] w = {"ABS1_WssFL", "ABS1_WssFR", "ABS2_WssRL", "ABS2_WssRR"};
            for (int i = 0; i < 4; i++) slog(1522 + i * 14, w[i] + "EdgesSum value:" + (edges + i * 3) % 256);
        }
        // 方向盘：大小和方向分两条写，1 是右
        double ang = Math.round(Math.abs(steer) * 10) / 10.0;
        int right = steer > 0 ? 1 : 0;
        if (ang > 0.2 && fresh("sign", right)) {
            slog(243, "CSA2_SteerWheelAngSign value:" + right);
            log.log(CLST, "CLST", "[ADASCANSignalLogHandle][5427]ADAS CAN signale name: SteerWheelAngSign, value: " + right);
        }
        if (every("ang", 0.5) && fresh("ang", ang)) pro(4194329, f6(ang));
        if (every("acc", 0.5)) log.log(PRO, "PRO", "broadcast 3276821,133 " + f6(a + rnd.nextGaussian() * 0.05) + " ;  ");

        // 挡位
        int lever = (int) in("lever");
        if (fresh("lever", lever)) {
            pro(4259857, String.valueOf(lever));
            int sh = lever == 0 ? 0 : lever == 7 ? 1 : lever == 6 ? 2 : lever == 5 ? 3 : 4;
            pro(4259850, String.valueOf(sh));
            log.log("vt_avm.380992..2", "vt_avm", "[signalAdapter][82]DCT5_TGS_LEVER value:" + lever);
            log.log("WHUD.692302", "WHUD", "[whudkanziStruct.h][244] tt_gear=" + sh + " 1 255 0");
        }
        if (lever == 5 || lever == 8) pro(4259841, gear);
        if (lever == 7 && every("rear", 0.1)) {
            int cm = in("traffic") > 0 || scene.isEmpty() ? (int) (60 + 190 * Math.abs(Math.sin(odo * 400))) : 255;
            if (fresh("rear", cm)) pro(7798788, String.valueOf(cm));
        }

        // 灯
        if (fresh("blink", blink)) {
            int l = blink >> 1, r = blink & 1;
            log.log(CLST, "CLST", "[onTurnLampBroadcast][196]TurnLamp left:" + l + ", right:" + r);
            if (fresh("blinkL", l)) slog(75, "R_PBOX1_LTurnLmpSts_R_PBox value:" + l);
            if (fresh("blinkR", r)) slog(75, "R_PBOX1_RTurnLmpSts_R_PBox value:" + r);
        }
        int stop = in("brake") > 0 || ROUTES.containsKey(scene) && a < -0.9 || stopping() && v < 0.5 ? 1 : 0;
        if (fresh("stop", stop)) {
            log.log(CLST, "CLST", "[ADASCANSignalLogHandle][5427]ADAS CAN signale name: BrkPedalSts_BCM, value: " + stop);
            pro(7536642, String.valueOf(stop));
            pro(7536644, String.valueOf(stop));
            slog(1655, "BCM1_BrkPedalSts_BCM value:" + stop);
        }
        pro(3866745, (int) in("pos"));
        pro(3866778, (int) in("low"));
        pro(3866777, (int) in("high"));

        // 门、锁、安全带
        int[] d = {(int) in("dFL"), (int) in("dFR"), (int) in("dRL"), (int) in("dRR"), (int) in("dT")};
        if (fresh("doors", Arrays.toString(d))) log.log("vt_avm.380992..0", "slog", "[VTHMI_SetVehclDoorSts][3178]DriverDoorSts:" + d[0] + ",LHRDoorSts:" + d[2] + ",PsngrDoorSts:" + d[1] + ",RHRDoorSts:" + d[3] + ",TrunkDoorSts:" + d[4]);
        if (fresh("doors4", Arrays.toString(Arrays.copyOf(d, 4)))) log.log(PRO, "PRO", "broadcast 65578,0 " + d[0] + " 0 " + d[1] + " 0 " + d[2] + " 0 " + d[3] + " 0 -1 ;  ");
        for (int i = 0; i < 5; i++) if (fresh("door" + i, d[i])) slog(89, "BCM1_" + DOOR[i] + " value:" + d[i]);
        if (fresh("lock", in("lock"))) {
            log.log(HMI, "HMI", "[PowerManager.cpp][102] lock cur=" + (1 - (int) in("lock")) + ",pre=" + (int) in("lock"));
            pro(3866645, in("lock") > 0 ? "1" : "3");
        }
        if (fresh("belt", in("belt"))) log.log(PRO, "PRO", "broadcast 65575,0 " + (int) in("belt") + " 0 0 0 0 0 0 0 0 ;  ");

        // 动力、模式
        pro(4915229, eng);
        int evL = eng == 2 ? 0 : 1;
        if (fresh("evLamp", evL)) log.log("SAFETY.340023", "SAFETY", "[setTTStatus][3460]SafetyApplication::setTTStatus, TT id = 62, StatusPre = " + (1 - evL) + ", StatusCurr = " + evL);
        pro(6422537, (int) in("hyb"));
        pro(6488086, (int) in("regen"));
        pro(8323082, in("four") == 4 ? 6 : (int) in("four"));
        pro(5177346, (int) in("lockR"));
        if (fresh("esc", in("espOff"))) log.log(PRO, "PRO", "broadcast 65538,0 " + (int) in("espOff") + " 0 0 ;  ");
        pro(5242882, lever == 0 ? 1 : 0);
        int m = Math.max(0, Math.min(5, (int) in("mode")));
        // 安全报警灯：有一盏变了，就把亮着的全写一遍，一盏一个位置；后面是驾驶模式和动力模式
        int[] tt = new int[43];
        if (in("belt") > 0) tt[0] = 48;
        if (blink >> 1 == 1) tt[2] = 38;
        if ((blink & 1) == 1) tt[3] = 39;
        if (in("pos") > 0) { tt[4] = 41; tt[5] = 40; }
        if (in("high") > 0) tt[8] = 37;
        if (lever == 0) tt[10] = 22;
        if (in("espOff") > 0) tt[17] = 20;
        if (evL > 0) tt[22] = 62;
        tt[28] = 113;
        tt[33] = 61;
        String lit = Arrays.toString(tt).replaceAll("[\\[\\],]", "") + " + 0 0 0 0 0 + " + (lever == 7 ? 94 : 93) + " 0 0 0 0 0 + 0 0 + ", last = " + 0 32 " + MODE_TT[m] + " " + new int[]{4, 5, 8}[Math.max(0, Math.min(2, (int) in("hyb")))] + " 0 + 255 0 0 0 + 0 0 0 0 0 0 0 0 0 + 0 ";
        if (fresh("tt", lit + last)) log.log("SAFETY.340023", "SAFETY", "[debug_tt_display][5098]TT Display: " + lit + (ttAt = (ttAt + 2) % 78) + last);
        if (fresh("mode", m)) {
            pro(3866646, String.valueOf(MODE_KNOB[m]));
            log.log(CLST, "CLST", "[BroadcastDriveMode4L][378]ClusterBaseServer: nDriveMode = " + MODE_CLST[m]);
            pro(5505045, String.valueOf(MODE_PRO[m]));
            log.log(HUD, "HUD", "Drive mode received. DriveMode, before:" + MODE_TT[m] + ", current:" + MODE_TT[m]);
            log.log("safteTT.426046", "safteTT", "(onBroadcast:102) tt_drive_mode = " + MODE_TT[m]);
        }
        // 方向盘加热只在变了的时候报一次，刚连上时日志里没有它（2026-12-30 实车）
        if (heat != (int) in("steerHeat")) {
            heat = (int) in("steerHeat");
            log.log(PRO, "PRO", "onRecvSetREQ 6619681," + (heat + 1) + " ; ");
            pro(4194331, String.valueOf(heat));
            pro(6619681, String.valueOf(heat + 1));
        }
        int acOn = (int) in("acOn");
        pro(3407893, acOn);
        pro(3407887, acOn > 0 ? Math.max(1, (int) in("acFan")) : 0);
        // 车自己记的用电：满 0.01 千瓦时才写一行
        for (int i = 0; i < spent.length; i++) {
            double e = Math.round(spent[i] * 100) / 100.0;
            if (e > 0 && fresh("spent" + i, e)) pro(9306201 + i, f6(e));
        }
        double amp = Math.round(amps * 5) / 5.0, vol = Math.round(volt * 4) / 4.0;
        if (every("amp", 0.5) && fresh("amp", amp)) pro(3997716, f6(amp));
        if (every("volt", 0.5) && fresh("volt", vol)) pro(7340033, f6(vol));
        // 发动机一停，车上马上写一行 0
        double now = eng != 2 ? 0 : v < 1 ? fuelUse : Math.min(99, fuelUse / (v * 3.6) * 100);
        boolean burnt = false;
        if (eng != 2 || every("cons", 1)) {
            pro(7012367, v < 1 ? 1 : 0);
            if (burnt = fresh("fuelNow", f6(now))) pro(7012366, f6(now));
        }
        double kwh = Math.round(in("soc") / 100 * 32.9 * 10) / 10.0;
        if (every("kwh", 5) && fresh("kwh", kwh)) pro(3997774, f6(kwh));
        if (fresh("cabin", temp)) pro(3407913, f6(temp));

        // 电量、油量、里程、胎压
        long soc = Math.round(in("soc"));
        int ptr = (int) Math.max(0, Math.min(200, Math.round(100 + (push > 0 ? push / 2.4 : push / 0.58))));
        if (fresh("soc", soc) | (every("ptr", 0.22) && fresh("ptr", ptr))) log.log(GAUGE, "GAUGE", "ProcessNewEnergy energyPre.PowerPointer " + ptr + " energyPre.AvailPower 0 energyPre.PowerBattery_Status 1 energyPre.PowerBattery_Percent "
                + soc + " energyPre.DriveHabit 100 energyPre.ChrgTime_Hour 254 ");
        // 停着：没开发动机什么也不画，开着是在充电。走着：发动机在带车、回收、电池在驱动
        int flow = v < 1 ? eng == 2 ? 10 : 0 : eng == 2 ? 3 : push < 0 ? 23 : 15;
        if (fresh("flow", flow)) log.log(GAUGE, "GAUGE", "ProcessNewEnergy energyPre.ChrgTime_Min 254 energyPre.ChargeCurrent 61438 energyPre.ChargePower 61438 energyPre.ChargeStatus 255 energyPre.EnergyFlow_Data "
                + flow + " energyPre.EStabilizerBar_Status 255 ");
        int fuel = (int) Math.round(in("fuel") * 10);
        if (fresh("fuel", fuel)) log.log(CLST, "CLST", "[dealSingleTankFuelData][850]single tank Fuel data : " + fuel + ", 0, 0, 124, 174");
        // 油耗一变，行程也跟着写一行；不变时九秒一行
        if (every("tc", 9) | burnt) {
            int far = (int) (trip * 10), min = (int) (t / 60);
            boolean some = trip > 0.3;
            log.log(CLST, "CLST", "[BroadcastTripComputer][769]TC data: " + far + ", " + (77056 + far) + ", " + (some ? Math.min(299, Math.round(used / trip * 1000)) : 65535) + ", 58, " + Math.round(now * 10) + ", " + (v < 1 ? 1 : 0)
                    + ", " + (some ? Math.round(trip / t * 3600) : 65535) + ", 44, " + Math.round(in("fuel") * 8.4) + ", " + min / 60 + ", " + min % 60 + ", 74, 8, " + Math.round(in("soc") * 1.05) + ", 65535, 65535");
        }
        double o1 = Math.floor(odo * 10) / 10;
        if (fresh("odo", o1)) pro(7012373, f6(o1));
        if (fresh("odoKm", (long) odo)) log.log(CLST, "CLST", "[BroadcastODO][443]ClusterBaseServer: ODO value = " + (long) odo + ", uints = 0, valid = 0, hev_value = 10824");
        String tyre = (int) in("tp0") + "," + (int) in("tp1") + "," + (int) in("tp2") + "," + (int) in("tp3") + "," + (int) (17 + Math.min(20, trip * 1.4));
        if (fresh("tyre", tyre)) {
            String[] w = {"FL", "FR", "RL", "RR"};
            for (int i = 0; i < 4; i++)
                log.log(CLST, "CLST", "[BroadcastTPMS][" + (667 + i * 4) + "]ClusterBaseServer: " + w[i] + ": 1, 0, " + (int) in("tp" + i) + ", 1, 0, " + (int) (67 + Math.min(20, trip * 1.4)) + ", 0");
        }

        // HUD 开关、辅助驾驶
        String hud = (int) in("hudSw") + "," + (int) in("hudDrv") + "," + (int) in("hudNavi");
        if (fresh("hud", hud)) {
            String s = ", NaviDisplaySwitch:" + (int) in("hudNavi") + ", PhoneDisplaySwitch:0, RotationLevel:9, HeightLevel:7, BrightnessLevel:8, DisplayTheme:1, Framework:" + (in("hudDrv") + in("hudNavi") == 0 ? 1 : 0) + ", ActualDisplayMode:1, OffRoadInfoSwitch:0, ExhibitionModSts:0";
            log.log(HUD, "HUD", "Broadcast settings to HMI. DisplaySwitch:" + (int) in("hudSw") + ", DriverDisplaySwitch:" + (int) in("hudDrv") + s);
            // 实车发给 IVI 的这一行，Framework 总是 0
            log.log(HUD, "HUD", "Broadcast settings to IVI. DriverDisplaySwitch:" + (int) in("hudDrv") + s.replace("Framework:1", "Framework:0"));
            pro(6553607, (int) in("hudSw"));
        }
        boolean[] b = bsd();
        String adas = "AccStatus:" + (in("acc") > 0 ? 2 : v > 0 ? 1 : 0) + ", AccSpeedStatus:1, AccSpeed:" + (int) in("accSet") + ", TjaIcaStatus:0, TjaIcaAngle:0, Tjaicaicu3state:0, BSDRightRearWarning:" + (b[1] ? 1 : 0) + ", BSDLeftRearWarning:" + (b[0] ? 1 : 0);
        if (fresh("adas", adas)) log.log(HUD, "HUD", "ADAS pilot data received. LeftColor:0, RightColor:0, " + adas);
        if (every("avas", 30)) avasOther();
        // 实车上话最多的就是它，一秒五六百行，没有一行用得上
        if (every("noise", 0.02)) for (int i = 0; i < (v > 0 ? 9 : 3); i++) log.log(AVAS, "slog", "[onBroadcast][507]onBroadcast msg_code:" + (10555376 + rnd.nextInt(90) * 16) + ".");
    }

    private boolean[] bsd() {
        boolean l = false, r = false;
        if (in("traffic") > 0) for (Other o : others) if (o.z < 0 && o.z > -9) { if (o.lane < 0) l = true; if (o.lane > 0) r = true; }
        return new boolean[]{l, r};
    }

    // ------------------------------------------------------------ 安卓那边的数据：定位、姿态、导航、音乐

    static final String[] PHONE = {Pose.GPS, Pose.STILL, Pose.GUESS, "加速度传感器", "高德", "音乐"};

    /** 和真机一样由应用自己的来源送进去，不经过 QNX。画面用不到的就不送 */
    public synchronized void android(Cockpit c) {
        SimPlatform p0 = c.pf instanceof SimPlatform ? (SimPlatform) c.pf : null;
        if ((p0 == null || p0.gps) && every("gps", 0.5)) {
            // 定位说的是往哪边走，倒车时和车头正好相反
            c.pose.fix(v * 3.6, v < 0.3 ? Double.NaN : (heading + ((int) in("lever") == 7 ? 180 : 0)) % 360, scene.equals("trail") ? 2846 + 30 * Math.sin(odo * 9) : 46);
            c.feed(Sig.SATS, 17, Pose.GPS, 5);
        }
        if ((p0 == null || p0.tilt) && every("tilt", 0.06)) {
            double p = in("pitch") + rnd.nextGaussian() * 0.1, r = in("roll") + rnd.nextGaussian() * 0.1;
            c.feed(Sig.PITCH, p, "加速度传感器", 5);
            c.feed(Sig.ROLL, r, "加速度传感器", 5);
        }
        if (every("nav", 1)) {
            List<Leg> r = ROUTES.get(scene);
            if (in("nav") > 0 && r != null && !scene.equals("trail")) {
                double d = -done;
                Leg n = null;
                for (int i = leg; n == null && i < leg + r.size(); i++) { Leg l = r.get(i % r.size()); d += l.len; if (l.turn != 0) n = l; if (n == null && i == leg + r.size() - 1) n = l; }
                c.feed(Sig.NAV_ICON, n.turn == 0 ? 9 : n.turn > 0 ? 3 : 2, "高德", 5);
                c.feed(Sig.NAV_DIST, Math.max(0, d), "高德", 5);
                c.feedText(Sig.NAV_ROAD, r.get((r.indexOf(n) + 1) % r.size()).road, "高德", 5);
                c.feedText(Sig.NAV_CUR, r.get(leg % r.size()).road, "高德", 5);
                c.feed(Sig.NAV_LEFT_M, Math.max(300, 12400 - trip * 1000 % 12000), "高德", 5);
                c.feed(Sig.NAV_LEFT_S, Math.max(60, (12400 - trip * 1000 % 12000) / 9), "高德", 5);
                c.feed(Sig.LIMIT, r.get(leg % r.size()).limit, "高德", 5);
                told.put("nav", 1);
            } else if (told.remove("nav") != null) c.dropSource("高德");
            if (in("music") > 0) { c.feedText(Sig.TITLE, "夜空中最亮的星", "音乐", 5); c.feedText(Sig.ARTIST, "逃跑计划", "音乐", 5); told.put("song", 1); }
            else if (told.remove("song") != null) c.dropSource("音乐");
        }
    }

    // ------------------------------------------------------------ 给仿真页面看的真实状态：原厂那几层靠它画

    public synchronized Map<String, Object> truth() {
        Map<String, Object> m = Json.map("t", r2(t), "scene", scene, "on", on, "speed", r2(v * 3.6), "shown", v < 0.08 ? 0 : (int) Math.floor(v * 3.6 * 1.03 + 1.25), "steer", r2(steer), "gear", gear,
                "kw", r2(kw), "eng", eng, "blink", blink, "x", r2(x), "y", r2(y), "heading", r2(heading), "odo", r2(odo), "trip", r2(trip), "accel", r2(a), "logOff", logOff);
        Map<String, Object> i = new TreeMap<>();
        in.forEach((k, w) -> i.put(k, r2(w)));
        m.put("in", i);
        List<Leg> r = ROUTES.get(scene);
        if (r != null) m.put("limit", (int) r.get(leg % r.size()).limit);
        List<Object> o = new ArrayList<>();
        if (in("traffic") > 0) for (Other q : others) o.add(Arrays.asList(r2(q.x), r2(q.z), q.kind));
        m.put("others", o);
        return m;
    }

    private static double r2(double d) { return Math.round(d * 100) / 100.0; }

    /** 路线的折线，给假地图画路用：每段的长度和拐角 */
    static List<Object> route(String scene) {
        List<Object> l = new ArrayList<>();
        for (Leg q : ROUTES.getOrDefault(scene, List.of())) l.add(Arrays.asList(q.len, q.turn, q.road));
        return l;
    }
}
