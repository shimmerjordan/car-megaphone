package com.car.talk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** 声浪：自带的发动机、转速怎么变、声音对不对、车外的样子 */
public class RoarCheck {
    static final int HZ = Roar.RATE, PART = 240;
    static synchronized void check(boolean ok, String what) { PureCheck.check(ok, what); }
    static String f(String s, Object... a) { return String.format(Locale.US, s, a); }

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("even")) { even(); return; }
        list();
        sound();
        cry();
        drive();
        again();
        follow();
        geared();
        lost();
        copied();
        later();
        horn();
        System.out.println(PureCheck.fails == 0 ? "全部通过" : PureCheck.fails + " 项失败");
        System.exit(PureCheck.fails == 0 ? 0 : 1);
    }

    /** 两边一起放：车内要晚多少是边放边量的，量到的数一直在跳；挪的时候不能断，也不能「哒」一声 */
    static void later() {
        System.out.println("---- 车内车外对齐 ----");
        Later x = new Later();
        float[] l = new float[PART], q = new float[PART];
        double[] late = new double[2400];
        double step = 0, was = 0;
        for (int k = 0; k < late.length; k++) {
            /* 头 0.5 秒还没接通；车外晚 437 毫秒，5 秒时网络慢了变成 470；每 48 毫秒来回跳一次；10 秒时车外停了 */
            double t = k * 0.005, real = t < 5 ? 437 : 470;
            for (int i = 0; i < PART; i++) { l[i] = k * PART + i; q[i] = (float) Math.sin(2 * Math.PI * 100 * (k * PART + i) / Roar.RATE); }
            if (t >= 0.5 && t < 10) x.aim(real + (k * 5 % 48) - 23.5 + k * 7 % 11 - 5); else x.live();
            x.pass(l, q, PART);
            late[k] = ((k + 1) * PART - 1 - l[PART - 1]) / 48;
            for (float v : q) { step = Math.max(step, Math.abs(v - was)); was = v; }
        }
        check(late[150] == 0 && Math.abs(late[300] - 437) < 6 && Math.abs(late[990] - 437) < 6, String.format("量够半秒就对齐，差不到 6 毫秒（%.0f、%.0f）", late[300], late[990]));
        check(Math.abs(late[1600] - 470) < 8, String.format("车外变慢了，等量稳了一次挪到位（%.0f）", late[1600]));
        check(late[2040] == 0 && !x.on(), "车外停了，车内 0.2 秒里回到不等");
        check(step < 2 * Math.PI * 100 / Roar.RATE + 0.001, String.format("挪的时候接得上，没有跳（相邻两个采样最多差 %.4f）", step));
        x = new Later();
        for (int k = 0; k < 800; k++) { for (int i = 0; i < PART; i++) l[i] = k * PART + i; x.aim(-40); x.pass(l, q, PART); }
        check(!x.on() && l[0] == 799 * PART, "车外反而早的（USB 声卡），车内不用等");
    }

    /** 边改油门边算，把声音和转速都记下来 */
    static final class Run {
        final Roar r;
        final float[] l = new float[PART], q = new float[PART];
        final List<float[]> out = new ArrayList<float[]>();
        final List<double[]> log = new ArrayList<double[]>();
        double t;
        Run(Motor m) { r = new Roar(m); }
        Run go(double sec, double gas, double brake) {
            r.revs.gas = gas;
            r.revs.brake = brake;
            for (int i = 0; i < Math.round(sec * HZ / PART); i++) step();
            return this;
        }
        void step() {
            r.render(l, q, PART);
            float[] b = new float[PART * 2];
            for (int i = 0; i < PART; i++) { b[i * 2] = l[i]; b[i * 2 + 1] = q[i]; }
            out.add(b);
            t += PART / (double) HZ;
            log.add(new double[]{t, r.revs.rpm, r.revs.kmh, r.revs.gear});
        }
        /** 从 a 秒到 b 秒的声音，两边合成一路 */
        double[] mono(double a, double b) {
            int i = (int) (a * HZ / PART), j = Math.min(out.size(), (int) (b * HZ / PART));
            double[] x = new double[(j - i) * PART];
            for (int k = i; k < j; k++) for (int n = 0; n < PART; n++) x[(k - i) * PART + n] = (out.get(k)[n * 2] + out.get(k)[n * 2 + 1]) * 0.5;
            return x;
        }
        double[] side(double a, double b, int c) {
            int i = (int) (a * HZ / PART), j = Math.min(out.size(), (int) (b * HZ / PART));
            double[] x = new double[(j - i) * PART];
            for (int k = i; k < j; k++) for (int n = 0; n < PART; n++) x[(k - i) * PART + n] = out.get(k)[n * 2 + c];
            return x;
        }
        double avg(double a, double b, int col) { double s = 0; int n = 0; for (double[] p : log) if (p[0] > a && p[0] <= b) { s += p[col]; n++; } return s / Math.max(1, n); }
        double max(double a, double b, int col) { double s = -1; for (double[] p : log) if (p[0] > a && p[0] <= b) s = Math.max(s, p[col]); return s; }
        double min(double a, double b, int col) { double s = 1e9; for (double[] p : log) if (p[0] > a && p[0] <= b) s = Math.min(s, p[col]); return s; }
    }

    static double rms(double[] x) { double s = 0; for (double v : x) s += v * v; return Math.sqrt(s / Math.max(1, x.length)); }
    /** 按 BS.1770 加权的响度，两边相加 */
    static double loud(Run r, double a, double b) {
        double s = 0;
        for (int c = 0; c < 2; c++) {
            double[] x = r.side(a, b, c), z = new double[2], y = new double[2];
            double[] hi = {1.53512485958697, -2.69169618940638, 1.19839281085285, -1.69065929318241, 0.73248077421585}, lo = {1, -2, 1, -1.99004745483398, 0.99007225036621};
            double e = 0;
            for (double v : x) { v = Loud.biquad(Loud.biquad(v, hi, z), lo, y); e += v * v; }
            s += e / x.length;
        }
        return -0.691 + 10 * Math.log10(s + 1e-12);
    }
    /** 隔这么多采样以后还像不像自己，1 = 一模一样 */
    static double like(double[] x, double lag) {
        double ab = 0, aa = 0, bb = 0;
        for (int i = 0; i + lag + 1 < x.length; i++) {
            int k = (int) lag;
            double g = lag - k, y = x[i + k] * (1 - g) + x[i + k + 1] * g;
            ab += x[i] * y; aa += x[i] * x[i]; bb += y * y;
        }
        return ab / Math.sqrt(aa * bb + 1e-12);
    }

    // ---------------------------------------------------------------- 名单

    static void list() {
        System.out.println("— 自带的发动机");
        Set<String> ids = new HashSet<String>(), names = new HashSet<String>(), groups = new HashSet<String>();
        StringBuilder bad = new StringBuilder();
        for (Motor m : Engines.ALL) {
            if (!ids.add(m.id) || !names.add(m.name)) bad.append(m.id).append(" 重名 ");
            groups.add(m.group);
            if (!m.id.matches("[a-z0-9]{2,12}") || m.name.length() > 16 || m.brief.length() == 0 || m.brief.length() > 16) bad.append(m.id).append(" 名字 ");
            if (m.idle >= m.red || m.red >= m.cut || m.cut > m.red * 1.09) bad.append(m.id).append(" 转速 ");
            for (int i = 1; i < m.top.length; i++) if (m.top[i] <= m.top[i - 1]) bad.append(m.id).append(" 挡位 ");
            if (m.hum == null) {
                if (m.at.length != m.side.length || m.at.length != m.far.length) bad.append(m.id).append(" 点火 ");
                for (int i = 0; i < m.at.length; i++) if (m.at[i] < 0 || m.at[i] >= m.cycle || i > 0 && m.at[i] <= m.at[i - 1]) bad.append(m.id).append(" 点火顺序 ");
            }
            if (m.trim == 0.4 && m.still == 1) bad.append(m.id).append(" 没量过响度 ");
        }
        check(bad.length() == 0, Engines.ALL.size() + " 台，名字、转速、挡位、点火顺序都写对了" + (bad.length() > 0 ? "：" + bad : ""));
        check(Engines.ALL.size() >= 20 && groups.size() >= 5, "至少 20 台，分成 " + groups);
        check(ids.containsAll(Arrays.asList("hellcat", "rx7", "r35", "r34")), "有地狱猫、转子、GT-R");
        check(Engines.of("没有这台").id.equals(Engines.FIRST), "认不得的用第一台");
    }

    // ---------------------------------------------------------------- 声音

    static void sound() throws Exception {
        System.out.println("— 每一台都响一遍");
        ExecutorService ex = Executors.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors() - 2));
        final List<Future<double[]>> all = new ArrayList<Future<double[]>>();
        for (final Motor m : Engines.ALL) all.add(ex.submit(new Callable<double[]>() { @Override public double[] call() { return one(m); } }));
        double lo = 1e9, hi = -1e9, ilo = 1e9, ihi = -1e9;
        for (int i = 0; i < all.size(); i++) {
            double[] v = all.get(i).get();
            lo = Math.min(lo, v[0]); hi = Math.max(hi, v[0]);
            if (Engines.ALL.get(i).hum == null) { ilo = Math.min(ilo, v[1]); ihi = Math.max(ihi, v[1]); }
        }
        ex.shutdown();
        check(hi - lo < 1.5, f("全油门时一样响：%.1f 到 %.1f LUFS", lo, hi));
        check(ihi - ilo < 3, f("怠速时一样响：%.1f 到 %.1f LUFS", ilo, ihi));
    }

    static double[] one(Motor m) {
        Run r = new Run(m);
        long at = System.nanoTime();
        r.r.revs.ignite();
        r.go(3, 0, 0);                              // 点火、怠速
        r.go(1.2 + m.up, 1, 0);                     // 空挡踩到底
        double t1 = r.t;
        r.go(3.5 + m.down, 0, 0);
        r.r.revs.mode = Revs.AUTO;
        r.r.revs.eager = 2;
        double t2 = r.t;
        r.go(9, 1, 0);
        double t3 = r.t;
        r.go(1.5, 0, 0);
        r.r.revs.kill();
        r.go(7, 0, 0);
        double ms = (System.nanoTime() - at) / 1e6 / r.t;
        StringBuilder bad = new StringBuilder();
        double peak = 0, dc = 0;
        for (double v : r.side(0, r.t, 0)) { if (Double.isNaN(v)) { bad.append("算出了 NaN "); break; } peak = Math.max(peak, Math.abs(v)); dc += v; }
        if (peak > 1) bad.append(f("爆音 %.2f ", peak));
        if (Math.abs(dc) / r.t / HZ > 0.01) bad.append("有直流 ");
        double idle = r.avg(2, 3, 1);
        if (m.hum == null && Math.abs(idle / m.idle - 1) > 0.08) bad.append(f("怠速 %.0f 不是 %d ", idle, m.idle));
        if (r.max(t1 - 0.5, t1, 1) < m.cut * 0.97 || r.max(0, r.t, 1) > m.cut * 1.04) bad.append(f("红线 %.0f ", r.max(t1 - 0.5, t1, 1)));
        if (r.min(t1 - 0.4, t1, 1) < m.cut * 0.8) bad.append(f("断油掉到 %.0f ", r.min(t1 - 0.4, t1, 1)));
        if (r.avg(t2 - 0.3, t2, 1) > Math.max(m.idle, 200) * 1.2) bad.append(f("松开没落回怠速 %.0f ", r.avg(t2 - 0.3, t2, 1)));
        if (r.max(t2, t3, 3) < 2 && m.top.length > 1) bad.append("没换挡 ");
        double end = rms(r.mono(r.t - 0.3, r.t));
        if (r.r.revs.rpm > 0 || end > 0.002) bad.append(f("熄火以后还有声音 %.4f ", end));
        /* 稳住转速：一个工作循环以后声音和自己像，音高才是跟着转速走的 */
        double sure = 1;
        if (m.hum == null) {
            double[] x = null;
            double lag = 0;
            Run s = new Run(m);
            s.r.revs.ignite();
            s.go(1, 0, 0);
            s.r.revs.mode = Revs.FOLLOW;
            s.r.revs.road = 60;
            s.go(4, 0, 0);
            x = s.mono(4, 4.8);
            double rpm = s.avg(4, 4.8, 1);
            sure = -1;
            for (double k = 0.985; k < 1.016; k += 0.001) { lag = m.cycle / 6 / (rpm * k) * HZ; sure = Math.max(sure, like(x, lag)); }
            if (sure < 0.55) bad.append(f("音高没跟着转速 %.2f ", sure));
        }
        if (ms > 400) bad.append(f("算得太慢 %.0f ", ms));
        double full = loud(r, t2 + 1, t3), low = loud(r, 1.8, 2.9);
        check(bad.length() == 0, f("%s：%.1f LUFS，怠速 %.1f，像自己 %.2f，算一秒用 %.0f 毫秒", m.name, full, low, sure, ms) + (bad.length() > 0 ? "　" + bad : ""));
        return new double[]{full, low};
    }

    /** 改了发动机以后用：量三轮，打印出调到一样响的表，贴进 Engines.EVEN */
    static void even() throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors() - 2));
        TreeMap<String, String> table = new TreeMap<String, String>();
        for (int turn = 0; turn < 4; turn++) {
            List<Future<double[]>> all = new ArrayList<Future<double[]>>();
            for (final Motor m : Engines.ALL) all.add(ex.submit(new Callable<double[]>() {
                @Override public double[] call() {
                    Run r = new Run(m);
                    r.r.revs.ignite();
                    r.go(3, 0, 0).go(1.2 + m.up, 1, 0).go(3.5 + m.down, 0, 0);
                    r.r.revs.mode = Revs.AUTO;
                    r.r.revs.eager = 2;
                    double t = r.t;
                    r.go(9, 1, 0);
                    return new double[]{loud(r, t + 1, r.t), loud(r, 1.8, 2.9)};
                }
            }));
            for (int i = 0; i < all.size(); i++) {
                Motor m = Engines.ALL.get(i);
                double[] v = all.get(i).get();
                if (turn == 3) { table.put(m.id, f("%s %.3f %.2f", m.id, m.trim, m.still)); continue; }
                double g = Math.pow(10, (-12 - v[0]) / 20);
                m.trim *= g;
                if (m.hum == null) m.still *= Math.pow(10, (-27.3 - v[1]) / 20) / g;
            }
        }
        ex.shutdown();
        StringBuilder s = new StringBuilder();
        for (String v : table.values()) s.append(s.length() > 0 ? "; " : "").append(v);
        System.out.println(s);
    }

    // ---------------------------------------------------------------- 高转速的叫声

    /** 稳在红线的几成、全油门，录 0.7 秒，看看各个频率有多少 */
    static double[] held(Motor m, double at, int turbo) {
        Roar r = new Roar(m);
        float[] l = new float[24], q = new float[24];
        double[] re = new double[32768], im = new double[32768], p = new double[16384];
        r.turbo = turbo;
        r.revs.ignite();
        for (int i = 0; i < 4000; i++) r.render(l, q, 24);
        for (int i = -24000; i < re.length; i += 24) {
            r.revs.own = at * m.red;
            r.revs.gas = r.revs.load = 1;
            r.revs.boost = m.turbo > 0 ? 1 : 0;
            r.revs.spark = true;
            r.render(l, q, 24);
            for (int k = 0; k < 24; k++) if (i + k >= 0 && i + k < re.length) re[i + k] = (l[k] + q[k]) * (0.5 - 0.5 * Math.cos(2 * Math.PI * (i + k) / re.length));
        }
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) { int b = n >> 1; for (; (j & b) != 0; b >>= 1) j ^= b; j ^= b; if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; } }
        for (int len = 2; len <= n; len <<= 1) for (int k = 0; k < len / 2; k++) {
            double c = Math.cos(-2 * Math.PI * k / len), s = Math.sin(-2 * Math.PI * k / len);
            for (int i = k; i < n; i += len) {
                int j = i + len / 2;
                double a = re[j] * c - im[j] * s, b = re[j] * s + im[j] * c;
                re[j] = re[i] - a; im[j] = im[i] - b; re[i] += a; im[i] += b;
            }
        }
        for (int i = 0; i < p.length; i++) p[i] = re[i] * re[i] + im[i] * im[i];
        return p;
    }
    /** 这一段频率占总的多少 dB */
    static double part(double[] p, double lo, double hi) {
        double s = 0, t = 1e-12;
        for (int i = 0; i < p.length; i++) { double hz = i * (double) HZ / p.length / 2; t += p[i]; if (hz >= lo && hz < hi) s += p[i]; }
        return 10 * Math.log10(s / t + 1e-12);
    }

    static void cry() {
        System.out.println("— 高转速的叫声");
        Motor m = Engines.of("hellcat");
        double hz = 0.9 * m.red / 60 * 5 * m.blowerGear;
        double[] off = held(m, 0.9, 0), on = held(m, 0.9, 1), more = held(m, 0.9, 2);
        double a = part(off, hz - 20, hz + 20), b = part(on, hz - 20, hz + 20), c = part(more, hz - 20, hz + 20), b2 = part(on, hz * 2 - 20, hz * 2 + 20);
        check(b > -10 && b2 > -14 && b > a + 10, f("%s：增压器在 %.0f Hz 叫，占 %.1f dB，高一倍的 %.1f dB，关掉只剩 %.1f dB", m.name, hz, b, b2, a));
        check(c > b + 1.5, f("　选加强更响：%.1f dB", c));
        check(part(held(m, 0.45, 1), 1000, 4000) < part(on, 1000, 4000) - 6, "　转速低的时候叫得轻");
        StringBuilder bad = new StringBuilder(), all = new StringBuilder();
        for (String id : new String[]{"hellcat", "mustang", "muscle", "c63", "viper", "sti", "r35", "harley"}) {
            Motor v = Engines.of(id);
            double low = part(held(v, 0.45, 0), 1000, 4000), high = part(held(v, 0.95, 0), 1000, 4000);
            all.append(f(" %s %.0f→%.0f", id, low, high));
            if (high < low + 5) bad.append(id).append(' ');
        }
        check(bad.length() == 0, "越接近红线声音越尖（一千到四千赫兹占多少 dB）：" + all + (bad.length() > 0 ? "　没有：" + bad : ""));
    }

    // ---------------------------------------------------------------- 开起来

    /** 熄火以后能再点着。刚按下启动、还没开始算，不能当成熄着火 */
    static void again() {
        Revs v;
        Run r = new Run(Engines.of("hellcat"));
        v = r.r.revs;
        boolean ok = v.off();
        for (int i = 0; i < 3; i++) {
            v.ignite();
            ok &= !v.off();
            r.go(3, 0, 0);
            ok &= v.state == Revs.ON && !v.off();
            v.kill();
            r.go(5, 0, 0);
            ok &= v.off() && v.rpm == 0;
        }
        v.ignite();
        v.kill();
        r.go(0.1, 0, 0);
        check(ok && v.off(), "熄火以后能再点着，来回三次");
    }

    static void drive() {
        System.out.println("— 油门、换挡");
        Motor m = Engines.of("f458");
        Run r = new Run(m);
        r.r.revs.ignite();
        r.r.revs.mode = Revs.AUTO;
        r.r.revs.eager = 2;
        r.go(2, 0, 0);
        double t = r.t;
        while (r.r.revs.kmh < 100 && r.t < t + 20) r.go(0.05, 1, 0);
        check(r.t - t > 1.4 && r.t - t < 2.6, f("全油门 %.1f 秒到 100 km/h", r.t - t));
        r.go(20, 1, 0);
        check(r.r.revs.kmh > m.top[m.top.length - 1] * 0.8 && r.r.revs.kmh <= m.top[m.top.length - 1] * 1.03, f("一直踩能到 %.0f km/h", r.r.revs.kmh));
        t = r.t;
        while (r.r.revs.kmh > 1 && r.t < t + 20) r.go(0.05, 0, 1);
        check(r.t - t < 12 && r.r.revs.gear == 1, f("踩死刹车 %.1f 秒停住，退回 1 挡", r.t - t));
        r.go(1, 0, 1);
        check(r.r.revs.kmh == 0 && Math.abs(r.r.revs.rpm / m.idle - 1) < 0.1, f("停着不自己往前走，怠速 %.0f", r.r.revs.rpm));

        /* 弹射：刹车油门一起踩，转速停在半截，松开刹车才走 */
        r.go(1.5, 1, 1);
        double held = r.avg(r.t - 0.5, r.t, 1);
        check(Math.abs(held / (m.red * m.launch) - 1) < 0.08 && r.r.revs.kmh < 1, f("刹车油门一起踩，停在 %.0f 转", held));
        r.go(1, 1, 0);
        check(r.r.revs.kmh > 30, f("松开刹车一秒到 %.0f km/h", r.r.revs.kmh));

        /* 半油门匀速：不来回跳挡 */
        r.r.revs.eager = 1;
        r.go(25, 0.3, 0);
        int jumps = 0;
        double g = -1;
        for (double[] p : r.log) if (p[0] > r.t - 12) { if (g >= 0 && p[3] != g) jumps++; g = p[3]; }
        check(jumps <= 3, "踩住三成油门 12 秒，换了 " + jumps + " 次挡");

        /* 手动 */
        r = new Run(m);
        r.r.revs.ignite();
        r.r.revs.mode = Revs.MANUAL;
        r.go(1.5, 0, 0);
        r.go(4, 1, 0);
        check(r.r.revs.gear == 1 && r.min(r.t - 1, r.t, 1) > m.red * 0.93, "手动挡不升挡就顶在红线，还是 1 挡");
        r.r.revs.paddle(1);
        r.go(1, 1, 0);
        check(r.r.revs.gear == 2, "点一下升到 2 挡");
        r.go(2, 1, 0);
        r.r.revs.paddle(-1);
        r.go(0.3, 1, 0);
        check(r.r.revs.gear == 2, "2 挡红线附近不让退 1 挡，免得超转");
        r.r.revs.paddle(1);
        r.go(8, 0, 0.35);
        check(r.r.revs.gear == 1, "慢下来带不动了自己退挡");
        check(r.r.revs.shots > 0, "收油时放过炮，仪表能跟着闪");

        /* 关掉回火、泄气 */
        Run on = new Run(Engines.of("evo")), off = new Run(Engines.of("evo"));
        on.r.pops = on.r.turbo = 2;
        off.r.pops = off.r.turbo = 0;
        for (Run x : new Run[]{on, off}) { x.r.revs.ignite(); x.go(1.5, 0, 0); x.go(1.5, 1, 0); x.go(0.6, 0, 0); }
        double a = rms(on.mono(3, 3.6)), b = rms(off.mono(3, 3.6));
        check(a > b * 1.15, f("收油时有回火、泄气的更响：%.3f 对 %.3f", a, b));

        /* 换一台，车还在跑 */
        Run x = new Run(Engines.of("m3"));
        x.r.revs.ignite();
        x.r.revs.mode = Revs.AUTO;
        x.go(1.5, 0, 0);
        x.go(5, 0.8, 0);
        Run y = new Run(Engines.of("superbike"));
        y.r.revs.like(x.r.revs);
        double v = x.r.revs.kmh;
        y.go(0.2, 0.8, 0);
        check(y.r.revs.state == Revs.ON && Math.abs(y.r.revs.kmh - v) < 12, f("换一台接着跑：%.0f → %.0f km/h", v, y.r.revs.kmh));
    }

    // ---------------------------------------------------------------- 跟着真的车速

    static void follow() {
        System.out.println("— 跟随车速");
        Motor m = Engines.of("hellcat");
        Run r = new Run(m);
        r.r.revs.mode = Revs.FOLLOW;
        r.r.revs.road = 0;
        r.r.revs.ignite();
        r.go(3, 0, 0);
        check(Math.abs(r.avg(2.5, 3, 1) / m.idle - 1) < 0.1, f("停着是怠速 %.0f", r.avg(2.5, 3, 1)));
        /* 车外十分之一秒报一次，一格 0.06 km/h：8 秒到 60，匀速 6 秒，6 秒停下 */
        double t0 = r.t;
        int gears = 0;
        double g = 0, rough = 0;
        for (int i = 0; i < 200; i++) {
            double t = i * 0.1, v = t < 8 ? t * 7.5 : t < 14 ? 60 : Math.max(0, 60 - (t - 14) * 10);
            r.r.revs.road = Math.round(v / 0.05625) * 0.05625;
            r.go(0.1, 0, 0);
            if (r.r.revs.gear > g) gears++;
            g = r.r.revs.gear;
        }
        check(r.max(t0, t0 + 8, 1) > m.red * 0.4, f("加速时最高 %.0f 转", r.max(t0, t0 + 8, 1)));
        check(gears >= 2 && gears <= 6, "到 60 km/h 升了 " + gears + " 次挡");
        for (int i = 1; i < r.log.size(); i++) { double[] p = r.log.get(i); if (p[0] > t0 + 11 && p[0] < t0 + 13.8) rough = Math.max(rough, Math.abs(p[1] - r.log.get(i - 1)[1])); }
        check(rough < m.red * 0.004, f("匀速时转速不抖，5 毫秒最多差 %.1f 转", rough));
        r.r.revs.road = 0;
        r.go(3, 0, 0);
        check(r.r.revs.kmh < 0.5 && Math.abs(r.r.revs.rpm / m.idle - 1) < 0.12, f("停下来回到怠速 %.0f", r.r.revs.rpm));
        r.r.revs.gas = 1;
        r.go(1, 1, 0);
        check(r.r.revs.rpm < m.idle * 1.2, "跟随车速时屏幕上的油门没用");
    }

    /** 车上读得到挡杆、刹车、变速箱在几挡的 */
    static void geared() {
        Motor m = Engines.of("hellcat");
        Run r = new Run(m);
        Revs v = r.r.revs;
        v.mode = Revs.FOLLOW;
        v.lever = 1;
        v.foot = 0;
        v.road = 0;
        v.ignite();
        r.go(3, 0, 0);
        check(v.gear == 0 && Math.abs(v.rpm / m.idle - 1) < 0.1, f("挂着 P 不挂挡，怠速 %.0f", v.rpm));
        v.lever = 2;
        v.road = 4;
        r.go(1, 0, 0);
        check(v.gear == 1 && v.kmh > 3, "倒车用 1 挡");
        /* 坦克 400 日志里的升挡车速 */
        v.lever = 4;
        v.road = 0;
        v.real = 1;
        r.go(2, 0, 0);
        double[] up = {17, 30, 39, 52};
        StringBuilder bad = new StringBuilder(), at = new StringBuilder();
        double before = 0, t0 = r.t;
        for (double k = 0; k <= 70; k += 0.5) {
            int g = 1;
            while (g <= up.length && k > up[g - 1]) g++;
            v.road = k;
            if (g != v.real) { before = v.rpm; v.real = g; r.go(0.35, 0, 0); if (v.gear != g) bad.append("没换到 ").append(g).append(' '); if (v.rpm > before * 0.92) bad.append(f("%d 挡转速没掉 %.0f→%.0f ", g, before, v.rpm)); at.append(f(" %.0f→%.0f", before, v.rpm)); }
            r.go(0.1, 0, 0);
        }
        check(bad.length() == 0 && v.gear == 5, "跟着实车的挡位换，转速：" + at + (bad.length() > 0 ? "　" + bad : ""));
        check(r.max(t0, r.t, 1) < m.red && r.max(t0, r.t, 1) > m.red * 0.45 && r.min(t0 + 3, r.t, 1) > m.idle, f("　转速在 %.0f 到 %.0f 之间", r.min(t0 + 3, r.t, 1), r.max(t0, r.t, 1)));
        r.go(2, 0, 0);
        double cruise = v.est;
        v.foot = 1;
        r.go(0.6, 0, 0);
        check(cruise > 0.1 && v.est < 0.02, f("匀速时油门算出来 %.0f%%，踩刹车就是 %.0f%%", cruise * 100, v.est * 100));
        v.foot = 0;
        v.throttle = 74;
        r.go(1, 0, 0);
        check(Math.abs(v.est - Math.pow(.74, .6)) < .01 && v.load > .78, "实测油门优先于车速估计，驱动引擎负荷");
        v.brakePct = 12;
        r.go(1, 0, 0);
        check(v.est < .01, "刹车踏板优先于油门");
        v.brakePct = -1;
        v.throttle = 0;
        r.go(0.5, 0, 0);
        double off = v.est;
        r.go(2, 0, 0);
        check(off < .02 && v.est > .1, f("松开踏板马上收油 %.0f%%；车还匀速走着，是定速巡航在开，慢慢换成照车速估 %.0f%%", off * 100, v.est * 100));
        v.throttle = -1;
        v.manual = true;
        for (int n = 1; n <= 9; n++) {
            v.real = n;
            v.road = new double[]{17, 30, 39, 52, 71, 95, 125, 165, 215}[n - 1] * .75;
            r.go(1.5, 0, 0);
            check(v.gear == n && v.rpm > m.idle && v.rpm < m.red, f("M%d 换算转速 %.0f 并合成", n, v.rpm));
        }
        v.manual = false;
        v.road = 70;
        v.lever = 3;
        r.go(3, 0, 0);
        check(v.gear == 0 && Math.abs(v.rpm / m.idle - 1) < 0.1, f("挂 N 滑行，转速回到怠速 %.0f", v.rpm));
        /* 变速箱突然读不到了：自己接着换 */
        v.lever = 0;
        v.real = 0;
        r.go(2, 0, 0);
        check(v.gear >= 2 && v.rpm > m.idle * 1.2, f("读不到挡位就自己换：%d 挡 %.0f 转", v.gear, v.rpm));
        /* 只有一个挡的不跟 */
        Run e = new Run(Engines.of("volt"));
        e.r.revs.mode = Revs.FOLLOW;
        e.r.revs.lever = 4;
        e.r.revs.real = 3;
        e.r.revs.road = 50;
        e.r.revs.ignite();
        e.go(4, 0, 0);
        check(e.r.revs.gear == 1, "电驱只有一个挡");
    }

    /** 相邻两次（隔 5 毫秒）转速最多差几成 */
    static double leap(Run r, double a, double b) {
        double x = 0;
        for (int i = 1; i < r.log.size(); i++) { double[] p = r.log.get(i), q = r.log.get(i - 1); if (q[0] > a && p[0] <= b) x = Math.max(x, Math.abs(p[1] / q[1] - 1)); }
        return x;
    }

    /** 挂着 D、跟着真车在跑 */
    static Run rolling(String id, double kmh, int gear) {
        Run r = new Run(Engines.of(id));
        Revs v = r.r.revs;
        v.mode = Revs.FOLLOW;
        v.lever = 4;
        v.real = gear;
        v.foot = 0;
        v.road = 0;
        v.ignite();
        r.go(1.5, 0, 0);
        for (double k = 0; k <= kmh; k += 1) { v.road = k; r.go(0.03, 0, 0); }
        return r.go(2, 0, 0);
    }

    /** 开着开着读不到了，又读到了 */
    static void lost() {
        System.out.println("— 行车数据断了");
        for (String id : new String[]{"hellcat", "volt"}) {
            Run r = rolling(id, 90, 6);
            Revs v = r.r.revs;
            v.throttle = 40;
            r.go(1, 0, 0);
            double t0 = r.t, full = v.rpm, up = 0;
            int g = v.gear;
            v.road = -1;
            v.throttle = -1;
            r.go(0.3, 0, 0);
            double soon = v.rpm;
            for (int i = 0; i < 74; i++) { double was = v.rpm; r.go(0.05, 0, 0); if (v.kmh > 5) up = Math.max(up, v.rpm - was); }
            check(soon > full * 0.5 && v.rpm < Math.max(r.r.m.idle * 1.1, 1) && v.est < 0.01, f("%s：%.0f 转，0.3 秒后 %.0f，四秒后 %.0f，落回怠速", id, full, soon, v.rpm));
            check(v.gear == g && up < r.r.m.red * 0.004, f("　一路往下，中间不换挡、不往上窜，最多窜 %.0f 转", up));
            r.go(3, 0, 0);
            double t1 = r.t;
            v.road = 90;
            double most = 0;
            for (int i = 0; i < 60; i++) { r.go(0.05, 0, 0); most = Math.max(most, v.est); }
            check(Math.abs(v.rpm / full - 1) < 0.05 && most < 0.4, f("　又有了，三秒内回到 %.0f 转；没有当成一脚油门到底，最大 %.0f%%", v.rpm, most * 100));
        }
    }

    /** 转速照真发动机的：转起来、停下去、换挡、断流 */
    static void copied() {
        System.out.println("— 转速照发动机的");
        Run r = rolling("hellcat", 60, 4);
        Revs v = r.r.revs;
        Motor m = r.r.m;
        v.throttle = 20;
        v.engine = 0;
        r.go(1, 0, 0);
        double car = v.rpm;
        v.copy = true;
        r.go(2, 0, 0);
        check(v.copied() == 0 && Math.abs(v.rpm / car - 1) < 0.02, f("发动机停着，照车速 %.0f 转", v.rpm));
        /* 实车录到的：打着以后 0.1 秒到 1140，再落到 1050 */
        double t0 = r.t;
        v.engine = -1;
        r.go(0.1, 0, 0);
        v.force = 0.3;
        for (double n : new double[]{1140, 1132, 1106, 1054, 1066, 1118, 1143, 1150}) { v.engine = n; r.go(0.1, 0, 0); }
        for (int i = 0; i < 100; i++) { v.engine = 1150 + i * 18; r.go(0.02, 0, 0); }
        double high = v.rpm;
        check(v.copied() == 1 && high > m.idle * 2.5 && high < m.red * 0.8, f("真的 %.0f 转，这台 %.0f 转", v.engine, high));
        check(leap(r, t0, r.t) < 0.012, f("换过去听不出跳：5 毫秒最多差 %.2f%%", leap(r, t0, r.t) * 100));
        for (int i = 0; i < 50; i++) { v.engine = 2950 - i * 20; r.go(0.02, 0, 0); }
        check(v.rpm < high * 0.85, f("真的掉到 %.0f，这台 %.0f", v.engine, v.rpm));
        v.road = 80;
        r.go(1, 0, 0);
        double same = v.rpm;
        check(Math.abs(same - r.avg(r.t - 0.2, r.t, 1)) < 5, "车速变了，转速还照发动机的");
        v.force = 1;
        r.go(0.5, 0, 0);
        double strong = v.load;
        v.force = 0;
        r.go(0.5, 0, 0);
        check(strong > 0.9 && v.load < 0.15, f("出的力大，进气就足：%.2f 对 %.2f", strong, v.load));
        /* 停下去：状态先变，转速还没掉，就从那时换回来 */
        v.force = -1;
        v.engine = 0;
        t0 = r.t;
        r.go(2.5, 0, 0);
        check(v.copied() == 0 && leap(r, t0, r.t) < 0.012, f("发动机停了，滑回照车速的 %.0f 转，5 毫秒最多差 %.2f%%", v.rpm, leap(r, t0, r.t) * 100));
        /* 正照着的时候全断了 */
        v.engine = 2400;
        v.force = 0.4;
        r.go(2, 0, 0);
        v.engine = v.force = v.road = v.throttle = -1;
        t0 = r.t;
        r.go(5, 0, 0);
        check(Math.abs(v.rpm / m.idle - 1) < 0.1 && leap(r, t0, r.t) < 0.02, f("数据全断了，也落回怠速 %.0f", v.rpm));
        /* 熄火从听到的转速往下掉 */
        v.road = 60;
        v.engine = 4000;
        r.go(3, 0, 0);
        double top = v.rpm;
        v.kill();
        r.go(0.05, 0, 0);
        check(v.rpm < top && v.rpm > top * 0.8, f("熄火：%.0f → %.0f，不跳", top, v.rpm));
        /* 换一台接着照 */
        v.ignite();
        r.go(4, 0, 0);
        Run y = new Run(Engines.of("superbike"));
        y.r.revs.like(v);
        y.go(0.05, 0, 0);
        double first = y.r.revs.rpm;
        y.go(1, 0, 0);
        check(y.r.revs.copied() == 1 && Math.abs(first / y.r.revs.rpm - 1) < 0.15, f("换一台接着照：%.0f → %.0f", first, y.r.revs.rpm));
        /* 挂着 P 踩真油门，这台跟着轰 */
        Run p = new Run(m);
        Revs w = p.r.revs;
        w.mode = Revs.FOLLOW;
        w.lever = 1;
        w.road = 0;
        w.foot = 0;
        w.throttle = 0;
        w.ignite();
        p.go(3, 0, 0);
        double still = w.rpm;
        w.throttle = 50;
        p.go(1, 0, 0);
        double rev = w.rpm;
        w.throttle = 0;
        p.go(2, 0, 0);
        check(Math.abs(still / m.idle - 1) < 0.1 && rev > m.idle * 2 && Math.abs(w.rpm / m.idle - 1) < 0.1, f("挂 P 踩真油门：%.0f → %.0f → %.0f", still, rev, w.rpm));
    }

    // ---------------------------------------------------------------- 车外的样子

    static void horn() {
        System.out.println("— 车外喇叭放的");
        for (String id : new String[]{"hellcat", "f458", "harley"}) {
            Motor m = Engines.of(id);
            Roar r = new Roar(m);
            Horn h = new Horn();
            r.revs.ignite();
            float[] l = new float[PART], q = new float[PART];
            byte[][] part = new byte[1600][];
            int n = 0;
            for (int i = 0; i < 1600; i++) {
                r.revs.gas = i > 700 && i < 1500 ? 1 : 0;
                r.render(l, q, PART);
                part[i] = h.feed(l, q, PART, 1);
                n += part[i].length / 2;
            }
            double[] low = zone(part, 400, 700), high = zone(part, 1000, 1480);
            check(Math.abs(n - 1600 * PART / 6) < 40, m.name + f("：8 kHz，%d 个采样", n));
            check(high[2] < 0.99 && high[0] > 0.17, f("　全油门 %.1f dB，最高 %.2f", 20 * Math.log10(high[0]), high[2]));
            check(high[1] < high[0] * 0.32, f("　喇叭放不出的低音只剩 %.0f%%", 100 * high[1] / high[0]));
            check(20 * Math.log10(high[0] / low[0]) < 13.5, f("　怠速轻 %.1f dB", 20 * Math.log10(high[0] / low[0])));
        }
    }
    /** 平均多响、200 赫兹以下多响、最高 */
    static double[] zone(byte[][] p, int a, int b) {
        double s = 0, w = 0, top = 0, z = 0, z2 = 0;
        int n = 0;
        for (int i = a; i < b; i++) for (int k = 0; k + 1 < p[i].length; k += 2) {
            double v = (short) (p[i][k] & 255 | p[i][k + 1] << 8) / 32768.0;
            z += 0.13 * (v - z);
            z2 += 0.13 * (z - z2);
            s += v * v; w += z2 * z2; n++;
            top = Math.max(top, Math.abs(v));
        }
        return new double[]{Math.sqrt(s / n), Math.sqrt(w / n), top};
    }
}
