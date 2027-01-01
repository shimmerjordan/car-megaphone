package com.cockpitlab.core.sig;

import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 电耗：现在用多少，这次停车、这次行驶、这次充电一共多少。
 *
 * 总的用电池电压乘电流，一段一段加起来。空调、低压电器、对外放电，车自己记着千瓦时，看它隔多久跳一下，算出现在多少千瓦。
 * 没听着的时间不算，不知道的不写。
 */
public final class Energy {
    /** 这么久没听着，中间那段就不算 */
    private static final long GAP = 10000;
    /** 电流变了车才写一行。同一个程序还在写别的，就是没变，最多当它没变这么久 */
    private static final long SAME = 60000;
    /** 隔了这么久，就不是同一次停车、同一次行驶了 */
    private static final long LONG = 30 * 60000;
    /** 挡位、车速、电源每秒都会再报一遍，这么久没有就是不知道 */
    private static final long FRESH = 5000;
    /** 停着、发动机没转，电池连着进电这么久，就当在充电。车报了插着枪的，不用等这么久 */
    private static final long SURE = 10000, GUN = 3000;
    private static final double HOUR = 3600000;
    private static final int PARK = 1, DRIVE = 2;

    /** 一次停车、一次行驶或者一次充电 */
    private static final class Sum {
        /** 电池给出去的、充回来的，千瓦时；量了多少毫秒；开头的电量和总里程 */
        double out, back, km, soc = Double.NaN, odo = Double.NaN;
        long ms, seen;

        void add(double e, long dt) {
            if (e > 0) out += e; else back -= e;
            ms += dt;
        }

        /** b 以后到 a 的这一段也算进来 */
        void add(Sum a, Sum b) {
            out += a.out - b.out;
            back += a.back - b.back;
            ms += a.ms - b.ms;
        }

        Sum copy() {
            Sum s = new Sum();
            s.out = out;
            s.back = back;
            s.km = km;
            s.soc = soc;
            s.odo = odo;
            s.ms = ms;
            s.seen = seen;
            return s;
        }

        Map<String, Object> write(long now) {
            return Json.map("out", out, "back", back, "km", km, "soc", soc, "odo", odo, "ms", ms, "ago", now - seen);
        }

        static Sum read(Object o, long now) {
            if (!(o instanceof Map)) return null;
            Map<String, Object> m = Json.obj(o);
            Sum s = new Sum();
            s.out = Json.num(m, "out", 0);
            s.back = Json.num(m, "back", 0);
            s.km = Json.num(m, "km", 0);
            s.soc = Json.num(m, "soc", Double.NaN);
            s.odo = Json.num(m, "odo", Double.NaN);
            s.ms = (long) Json.num(m, "ms", 0);
            s.seen = now - (long) Json.num(m, "ago", 0);
            return s;
        }
    }

    /** 车自己记的一样用电，每 0.01 千瓦时写一次 */
    private static final class Meter {
        final String key;
        /** 最近几跳：[千瓦时, 时刻] */
        final List<double[]> steps = new ArrayList<double[]>();
        double last = Double.NaN;
        /** 从什么时候起一直听着 */
        long from;

        Meter(String key) { this.key = key; }

        void clear(long now) { steps.clear(); from = now; }

        /** 现在记到 v，at 是跳的时刻。比上次还小就返回 true：车熄过火，又从零记了 */
        boolean put(double v, long at) {
            boolean back = v < last - .005;
            if (back) steps.clear();
            if (back || !(v < last + .005)) steps.add(new double[]{v, at});
            if (steps.size() > 12) steps.remove(0);
            last = v;
            return back;
        }

        /** 从旧日志里看来的几跳，早的在前：[[千瓦时, 多少秒以前], …] */
        boolean past(List<Object> l, long now) {
            double newest = num(Json.arr(l.get(l.size() - 1)).get(0));
            boolean back = newest < last - .005;
            if (back || steps.isEmpty()) last = Double.NaN;
            for (Object o : l) {
                double v = num(Json.arr(o).get(0));
                if (!(v <= last)) put(v, now - Math.round(num(Json.arr(o).get(1)) * 1000));
            }
            return back;
        }

        /** 现在多少千瓦：看最近两跳隔了多久，太密就多看几跳。该跳了还没跳，就是用得少了。还不知道是 NaN */
        double kw(long now) {
            int n = steps.size() - 1;
            double r = Double.NaN;
            for (int i = n - 1; i >= 0; i--) {
                double ms = steps.get(n)[1] - steps.get(i)[1];
                if (ms < 1000) continue;
                r = (steps.get(n)[0] - steps.get(i)[0]) / ms * HOUR;
                if (ms >= 10000) break;
            }
            return Double.isNaN(r) ? r : Math.min(r, .01 * HOUR / Math.max(1, now - steps.get(n)[1]));
        }

        List<Object> write(long now) {
            List<Object> l = new ArrayList<Object>();
            for (double[] s : steps) l.add(Arrays.<Object>asList(s[0], Math.round((now - s[1]) / 1000)));
            return l;
        }
    }

    private final Meter ac = new Meter("acKwh"), low = new Meter("lowKwh"), out = new Meter("outKwh");
    private final Meter[] meters = {ac, low, out};

    /** 停着还是开着，0 是还不知道 */
    private int k;
    /** mark 是这次停车里上一次重新听到时的数；parkWas、driveWas 是可能开始充电那一刻的数 */
    private Sum park, drive, charge, mark, parkWas, driveWas;
    /** plug 正在充电；gun 这次充电时车报过插着枪；fast 是快充，枪插没插只能看充电状态；off 电源关着；woke 刚开了电源；acWas 空调开着 */
    private boolean plug, gun, fast, off, woke, acWas, dirty;
    /** pace 是这一分钟充电的平均功率 */
    private double kw = Double.NaN, pace = Double.NaN, total, odo = Double.NaN;
    /** 电量 1% 合多少千瓦时，用车自己报的两个数除出来 */
    private double per = Double.NaN;
    /** heard 是算到哪一刻了，told 是最后一行电流的时刻 */
    private long heard = -LONG, told = -LONG, ticked = -LONG, begun, roll, took, way, kwhAt, pastAt, useAt;
    /** 最近几秒：[时刻, 到那时一共多少] */
    private final List<double[]> flow = new ArrayList<double[]>();
    private Map<String, Object> use;

    // ------------------------------------------------------------ 收

    /** 来了一次电功率。at 是电流那一行写下的时刻：隔一秒重报的、电压变了重算的，时刻都不变 */
    public synchronized void power(double v, long at) {
        reach(at);
        if (at > told || !Double.isNaN(kw)) kw = v;
        told = Math.max(told, at);
    }

    /** 上次到 at 之间一直是 kw */
    private void reach(long at) {
        long dt = at - heard;
        if (dt <= 0) return;
        heard = at;
        if (dt > GAP) kw = Double.NaN;
        if (Double.isNaN(kw)) { flow.clear(); return; }
        if (flow.isEmpty()) flow.add(new double[]{at - dt, total});
        total += kw * dt;
        flow.add(new double[]{at, total});
        while (flow.size() > 2 && flow.get(1)[0] <= at - 3000) flow.remove(0);
        double e = kw * dt / HOUR;
        dirty = true;
        // 插着没在充的时间不算进“充了多久”
        if (plug) { charge.add(e, e < 0 ? dt : 0); return; }
        if (k == PARK && park != null) park.add(e, dt);
        // 短短停一下还是同一次行驶，停着时用的也算
        if (k != 0 && drive != null) drive.add(e, dt);
    }

    /** 最近三秒平均 */
    private double mean() {
        if (flow.size() < 2) return kw;
        double[] a = flow.get(0), b = flow.get(flow.size() - 1);
        return (b[1] - a[1]) / (b[0] - a[0]);
    }

    // ------------------------------------------------------------ 每秒算一次

    /** 日志在走的时候每秒叫一次。还不知道停着还是开着就返回 null */
    public synchronized Map<String, Object> tick(Live l, long now) {
        if (now - ticked > GAP) resume(now);
        ticked = now;
        reach(Math.min(Math.max(l.at("accel"), l.at("volt")), told + SAME));
        where(l, now);
        if (k == 0) return null;
        double soc = num(l, "soc"), eng = num(l, "eng");
        way(num(l, "odo"));
        meters(l, now);
        plug(l, eng, now);
        Sum s = sum();
        if (Double.isNaN(s.soc) && s.ms < 120000) s.soc = soc;
        if (l.at("kwh") > kwhAt && soc >= 5 && num(l, "kwh") > 0) { kwhAt = l.at("kwh"); per = num(l, "kwh") / soc; }
        use = Json.map("k", plug ? "charge" : k == DRIVE ? "drive" : "park");
        if (now - heard < GAP && !Double.isNaN(kw)) use.put("kw", r(mean(), 100));
        part(l, now);
        sums(s, soc * per, eng == 0);
        if (plug) full(l, soc, now);
        useAt = now;
        return use;
    }

    private Sum sum() { return plug ? charge : k == DRIVE ? drive : park; }

    /** 刚开始听，或者断过一阵：上次跳是什么时候不作数了，里程重新对，隔太久的不接着算 */
    private void resume(long now) {
        for (Meter m : meters) m.clear(now);
        if (park != null && now - park.seen > LONG) { park = charge = null; plug = false; }
        mark = park == null ? null : park.copy();
        parkWas = null;
        odo = Double.NaN;
        roll = 0;
        begun = now;
    }

    /** 挂进 P 就是停了；不在 P、快过 3 km/h 有三秒，才是开走了。只换换挡还算停着，开着时等红灯还算开着 */
    private void where(Live l, long now) {
        Object g = now - l.at("gear") < FRESH ? l.get("gear") : null;
        double v = now - l.at("speed") < FRESH ? num(l, "speed") : Double.NaN, ign = now - l.at("ignition") < FRESH ? num(l, "ignition") : 0;
        if (ign > 2 && off) woke = true;
        if (ign > 0) off = ign <= 2;
        boolean p = "P".equals(g);
        if (p || !(v > 3)) roll = 0; else if (roll == 0) roll = now;
        boolean gone = roll > 0 && now - roll >= 3000;
        // 一直没听到挡位，又没动，也当停着
        if (p ? k != PARK || woke : k == 0 && g == null && !gone && now - begun > 45000) { k = PARK; stop(new Sum()); }
        else if (gone || k == 0 && g != null && !p) { k = DRIVE; plug = false; woke = false; }
        if (k == PARK && park == null) stop(new Sum());
        if (k == DRIVE && (drive == null || now - drive.seen > LONG)) drive = new Sum();
        if (k != 0) (k == DRIVE ? drive : park).seen = now;
    }

    /** 换成新的一次停车 */
    private void stop(Sum s) {
        park = s;
        charge = mark = parkWas = null;
        plug = woke = false;
    }

    /** 没听着的时候熄过火、挪过车：是另一次停车了，从重新听到的时候算起 */
    private void again() {
        Sum s = new Sum();
        if (mark != null) s.add(park, mark);
        s.seen = park.seen;
        stop(s);
    }

    /** 里程只在也量着电的时候加，百公里电耗才对得上。一秒里跑不出 0.35 公里，多出来的是没听着的时候开的 */
    private void way(double o) {
        double d = o - odo;
        if (drive != null && drive.ms > way && d > 0 && d < .35) drive.km += d;
        odo = o;
        way = drive == null ? 0 : drive.ms;
        if (k != PARK) return;
        if (Double.isNaN(park.odo)) park.odo = o; else if (o - park.odo > .25) { again(); park.odo = o; }
    }

    private void meters(Live l, long now) {
        boolean back = false, on = num(l, "acOn") > 0 || num(l, "acRearOn") > 0;
        // 刚开、刚关：前面几跳说的是另一回事
        if (on != acWas) ac.clear(now);
        acWas = on;
        long p = l.at("steps");
        for (Meter m : meters) {
            List<Object> old = p > pastAt ? Json.arr(Json.obj(l.get("steps")).get(m.key)) : new ArrayList<Object>();
            if (!old.isEmpty()) back |= m.past(old, p);
            double v = num(l, m.key);
            if (!Double.isNaN(v)) back |= m.put(v, l.at(m.key));
        }
        pastAt = Math.max(p, pastAt);
        if (back && k == PARK && mark != null) again();
    }

    /**
     * 停着、发动机没转，电池一直在进电，就是插着充电。宁可不认：发动机转着往回充的、对外放电的都不算。
     * 车报插着枪的认得快，充满了、还没开始充也算插着；拔了马上结束。没报过这个，就只看电往哪边走。
     * plug 只管慢充，快充时一直是 0。快充看 chgState：1 正在充，3 充完了或者停了，拔了就没有这个数。光说在充不够，电得真在往里进
     */
    private void plug(Live l, double eng, long now) {
        double g = num(l, "plug"), st = num(l, "chgState");
        boolean tied = st == 1 || st == 3, still = k == PARK && (eng == 0 || Double.isNaN(eng) && (g > 0 || st == 1)) && !(now - l.at("rpm") < FRESH && num(l, "rpm") > 300),
            heard = now - this.heard < GAP, in = still && heard && mean() < -.5,
            held = still && (g > 0 || plug && fast && tied) && !(heard && mean() > .5) && !(out.kw(now) >= .05);
        if (plug) {
            if (in || held) took = now;
            if (!still || gun && (fast ? !tied : g == 0) || now - took > 60000) plug = gun = fast = false;
            else if (g > 0) { gun = true; fast = false; }
            else if (in && st == 1) gun = fast = true;
            if (in) pace = Double.isNaN(pace) ? -mean() : pace + (-mean() - pace) / 60;
        } else if (!in && !held) parkWas = null;
        else if (parkWas == null) {
            parkWas = park.copy();
            driveWas = drive == null ? null : drive.copy();
            took = now;
            pace = Double.NaN;
        } else if (now - took >= (held || st == 1 ? GUN : SURE)) {
            // 这几秒先算进停车里了，挪过来
            if (charge == null) charge = new Sum();
            charge.add(park, parkWas);
            parkWas.seen = park.seen;
            park = parkWas;
            drive = driveWas;
            parkWas = null;
            plug = true;
            gun = g > 0 || st == 1;
            fast = gun && !(g > 0);
            took = now;
        }
    }

    /**
     * 充电时还要多少分钟。车报了就照它的；没报就按最近的功率和还差多少电算，about 说明是算出来的。
     * 快充到八成以后会慢很多，不能照现在的功率往后推，所以八成以前只说到八成
     */
    private void full(Live l, double soc, long now) {
        if (gun) use.put("gun", 1);
        long at = Math.min(l.at("chgHour"), l.at("chgMin")), ago = now - Math.max(l.at("chgHour"), l.at("chgMin"));
        double m = at > 0 && ago < LONG ? num(l, "chgHour") * 60 + num(l, "chgMin") - ago / 60000 : Double.NaN, kwh = per;
        if (m >= 1) { use.put("full", Math.round(m)); return; }
        // 车没报过一格电多少千瓦时，就看这次充进去的涨了几格
        if (Double.isNaN(kwh) && charge != null && soc - charge.soc >= 2) kwh = charge.back / (soc - charge.soc);
        int to = pace > 15 && soc < 80 ? 80 : 100;
        m = (to - soc) * kwh / pace * 60;
        if (!(m > 0) || !(pace > .3) || now - heard >= GAP || mean() > -.3) return;
        use.put("full", Math.max(1, Math.round(m)));
        use.put("about", 1);
        if (to < 100) use.put("to", to);
    }

    // ------------------------------------------------------------ 说

    private void part(Live l, long now) {
        double a = ac.kw(now), d = low.kw(now), o = out.kw(now);
        boolean none = l.at("acOn") > 0 && !acWas;
        // 不知道开没开，可别的一直在跳、它十几分钟没跳，就是没用
        if (none && !(a >= .05) || Double.isNaN(a) && !Double.isNaN(d) && now - Math.max(ac.from, last(ac)) > 12 * 60000) a = 0;
        if (!Double.isNaN(a)) use.put("ac", r(a, 100));
        if (!Double.isNaN(d)) use.put("low", r(d, 100));
        if (o >= .05) use.put("out", r(o, 100));
    }

    private static long last(Meter m) { return m.steps.isEmpty() ? 0 : (long) m.steps.get(m.steps.size() - 1)[1]; }

    private void sums(Sum s, double left, boolean still) {
        double net = plug ? s.back : s.out - s.back, avg = net / s.ms * HOUR;
        if (s.ms > 0) use.put("kwh", r(plug ? s.back : s.out, 100));
        if (s.ms > 0 && !plug) use.put("back", r(s.back, 100));
        use.put("min", s.ms / 60000);
        // 刚开始那几秒跳得厉害，满一分钟才算平均
        if (s.ms >= 60000) {
            use.put("avg", r(avg, 100));
            if (k == PARK && !plug && still && avg > .1 && left > 0) use.put("left", r(left / avg, 10));
        }
        if (!Double.isNaN(s.soc)) use.put("soc", r(s.soc, 10));
        if (k == DRIVE && s.km >= 1) { use.put("km", r(s.km, 10)); use.put("per", r(net / s.km * 100, 10)); }
    }

    /** 给日志包：最后一次算出来的是多少、多久以前，车自己记的三样现在多少、最近几跳各在多少秒以前 */
    public synchronized Map<String, Object> facts(long now) {
        Map<String, Object> m = Json.map("use", use, "ago", use == null ? null : (Object) ((now - useAt) / 1000), "per", per);
        for (Meter x : meters) if (!Double.isNaN(x.last)) { m.put(x.key, x.last); m.put(x.key + "Steps", x.write(now)); }
        return m;
    }

    // ------------------------------------------------------------ 存

    /** 应用会自己更新、会被关掉，这一次的数要留着。有变化才写 */
    public void save(File f, long now, long wall) throws IOException {
        byte[] b;
        synchronized (this) {
            if (!dirty) return;
            dirty = false;
            Map<String, Object> m = Json.map("wall", wall, "k", k, "per", per);
            if (park != null) m.put("park", park.write(now));
            if (drive != null) m.put("drive", drive.write(now));
            if (charge != null) m.put("charge", charge.write(now));
            for (Meter x : meters) m.put(x.key, x.last);
            b = Json.write(m).getBytes("UTF-8");
        }
        Prefs.writeAtomic(f, b);
    }

    /** 接着上次的算。隔太久的用不上，等真要用时会扔掉 */
    public synchronized void load(File f, long now, long wall) {
        if (!f.isFile() || f.length() > 65536) return;
        try {
            Map<String, Object> m = Json.parseObj(Prefs.read(f));
            per = Json.num(m, "per", Double.NaN);
            long gone = wall - (long) Json.num(m, "wall", 0);
            // 钟往回拨过，说不清隔了多久
            if (gone < -60000 || gone > LONG) return;
            long then = now - Math.max(0, gone);
            k = (int) Json.num(m, "k", 0);
            park = Sum.read(m.get("park"), then);
            drive = Sum.read(m.get("drive"), then);
            charge = Sum.read(m.get("charge"), then);
            for (Meter x : meters) x.last = Json.num(m, x.key, Double.NaN);
        } catch (IOException e) {
            // 读不到就从头算
        } catch (Json.ParseError e) {
            // 内容坏了也从头算
        }
    }

    // ------------------------------------------------------------ 取数

    /** 这次开机收到过的数，没有是 NaN。时刻是 0 的是上次记下的，不算 */
    private static double num(Live l, String k) { return l.at(k) > 0 ? num(l.get(k)) : Double.NaN; }

    private static double num(Object o) { return o instanceof Number ? ((Number) o).doubleValue() : Double.NaN; }

    private static double r(double v, double n) { return Math.round(v * n) / n; }
}
