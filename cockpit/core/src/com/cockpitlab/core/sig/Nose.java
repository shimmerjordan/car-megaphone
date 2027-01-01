package com.cockpitlab.core.sig;

/**
 * 车头朝哪边。定位说的是车往哪边走：开起来才准，停下就没有，倒车时正好反着。
 *
 * 所以以准的定位为准，两次之间是推算的：方向盘的角度加走过的路。离上次准的超过 300 米就不推了，当作不知道；停着不动就一直是原来的。
 * 前轮角度 = 方向盘 ÷ ratio，前后轮隔 base 米，两个数都写在车型文件里，见 {@link #car}。
 * 坦克 400 的 17.3 是从行车采集里拿左右后轮的速度差算的，方向盘 500 度以内都对得上。
 * 开得越快，同样的角度转得越少（STIFF）。采集里最快才 23 公里每小时，量不出来，用的是同类车常见的数。
 * 不用车机的陀螺仪：它写着量程 4000，像是用“度每秒”报的，安卓按“弧度每秒”合成的朝向就不能信。
 */
public final class Nose {
    private static final double STIFF = 0.002;
    private double ratio = 17.3, base = 2.85;
    /** 时速过了这么多，定位的方向才算数。不知道挡位时分不出是不是在倒车，要更快 */
    private static final double FAST = 5, SURE = 20;
    /** 离上次准的方向走了这么多米，就不知道朝哪边了。不知道方向盘角度时，挪一点就不算 */
    private static final double FAR = 300, NEAR = 8;
    /** 隔了这么久没有准的，就是停着、在挪，或者没有卫星；不知道车速这么久，就当挪过了 */
    private static final long OLD = 3000, LOST = 5000, NEXT = 1600;

    /** nose 车头，course 定位上次说的，swing 定位的方向一秒变多少 */
    private double nose = Double.NaN, course = Double.NaN, swing = Double.NaN;
    /** 车速，米每秒；每走一米按方向盘转多少度，往右为正 */
    private double v = Double.NaN, bend = Double.NaN;
    /** 方向盘摆正时不正好是零，每走一米差出多少度。开快时拿定位校 */
    private double skew;
    /** 离上次准的定位走了多少米，按方向盘转了多少度 */
    private double crept, turned;
    /** 上次准的、上次走一步的、上次知道车速的时刻 */
    private long good = -LOST, last, known;
    /** 连着几次和记着的差得太远 */
    private int odd;
    /** 最近两秒多里，按方向盘一共转到了多少度。定位说的是 LATE 以前的方向，要把后来转的补上 */
    private static final int LATE = 900;
    private final long[] when = new long[64];
    private final double[] spun = new double[64];
    private double spin;
    private int n;

    /** 这款车方向盘转多少度，前轮转一度；前后轮隔几米 */
    public synchronized void car(double ratio, double base) { this.ratio = ratio; this.base = base; }

    /** 定位说车正往 to 走，没有就是 NaN。gear 是挡位，不知道就是 null */
    public synchronized void fix(double kmh, double to, String gear, long now) {
        if (Double.isNaN(to) || !(kmh > FAST) || gear == null && kmh < SURE) return;
        if ("R".equals(gear)) to += 180;
        double went = turn(to, course);
        course = to;
        to += spin - before(now - LATE);
        double d = turn(to, nose);
        // 刚换了方向、车还在往回溜，会差出半圈。真的变了，后面几次还会这么说
        if (Math.abs(d) > 120 && ++odd < 4) return;
        boolean next = now - good < NEXT;
        swing = next && now > good ? went * 1000 / (now - good) : Double.NaN;
        if (next && kmh > 30 && !Double.isNaN(turned)) skew = Math.max(-0.1, Math.min(0.1, skew + (went - turned) / 2000));
        // 开得慢，定位的方向抖得厉害，少信一点。没有方向盘就只有它
        double k = !(Math.abs(d) <= 120) || Double.isNaN(bend) ? 1 : Math.min(0.5, kmh / 40);
        nose = round(Double.isNaN(nose) ? to : nose + d * k);
        odd = 0;
        crept = turned = 0;
        good = now;
    }

    private double before(long t) {
        for (int i = 1; i < when.length && i <= n; i++) if (when[(n - i) % when.length] <= t) return spun[(n - i) % when.length];
        return n > 0 ? spun[n < when.length ? 0 : n % when.length] : 0;
    }

    /** 现在的车速和方向盘角度（往左为正），不知道就是 NaN。一秒至少说一次 */
    public synchronized void move(double kmh, double steer, String gear, long now) {
        double m = kmh / 3.6 * Math.max(0, Math.min(now - last, 1500)) / 1000;
        last = Math.max(last, now);
        v = kmh / 3.6;
        bend = -Math.toDegrees(Math.tan(Math.toRadians(steer / ratio)) / base) / (1 + STIFF * v * v) + skew;
        if (!Double.isNaN(v)) known = last;
        if (last - known > LOST) nose = Double.NaN;
        if (!(m > 0)) return;
        boolean blind = Double.isNaN(bend) || gear == null;
        turned += bend * m;
        if (!blind) {
            double d = ("R".equals(gear) ? -m : m) * bend;
            spin += d;
            nose = round(nose + d);
        }
        when[n % when.length] = now;
        spun[n++ % when.length] = spin;
        crept += blind ? m * FAR / NEAR : m;
        if (crept > FAR) nose = Double.NaN;
    }

    /** 车头朝哪边，正北是 0，往右转变大。不知道就是 NaN */
    public synchronized double now() { return nose; }

    /** 这是停下以前的、推算的，不是定位刚说的 */
    public synchronized boolean held(long now) { return now - good > OLD; }

    /** 转弯时往里拉的那一份加速度，米每二次方秒，往右为正。有方向盘看方向盘，没有就看定位的方向；不知道就是 NaN */
    public synchronized double side(long now) { return v * Math.toRadians(!Double.isNaN(bend) ? bend * v : now - good < NEXT ? swing : Double.NaN); }

    private static double round(double a) { return (a % 360 + 360) % 360; }
    /** 从 b 转到 a 要转多少，-180 到 180 */
    private static double turn(double a, double b) { double d = round(a - b); return d > 180 ? d - 360 : d; }
}
