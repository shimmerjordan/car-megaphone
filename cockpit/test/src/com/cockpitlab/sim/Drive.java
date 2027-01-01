package com.cockpitlab.sim;

import java.util.Random;

/**
 * 一段假的行车：上坡下坡、走走停停、转弯，传感器歪着装、有震动，定位的海拔慢慢地飘。
 * 每一步算出车上各处会读到的数，和真正的坡度、侧倾，用来检验算得准不准。长度米，角度度。
 */
final class Drive {
    static final double G = 9.80665, STEP = 0.02;
    final Random r;
    /** 传感器坐标里的车头、右边、上方 */
    final double[] ahead, right, up;
    /** 坡度最多百分之几，路面往右斜百分之几，定位的海拔飘多少米 */
    double hills = 6, camber = 1.5, drift = 4, shake = 0.35;
    boolean stops = true, bends = true;

    double t, way, v, a, height, slope, lean, heading = 30, side, curve, steer;
    private double target = 14, next, wander, curveTo, curveEnd, bank;
    private final double[] late = new double[36];
    private int n;
    private final double p1, p2;

    /** back 是往后仰多少度，spin、turn 是另外两个方向再转多少度 */
    Drive(long seed, double back, double turn, double spin) {
        r = new Random(seed);
        // 屏幕坐标：x 往右，y 往上，z 朝着人（车尾）
        ahead = at(new double[]{0, 0, -1}, back, turn, spin);
        right = at(new double[]{1, 0, 0}, back, turn, spin);
        up = at(new double[]{0, 1, 0}, back, turn, spin);
        p1 = r.nextDouble() * 6;
        p2 = r.nextDouble() * 6;
    }

    private static double[] at(double[] q, double back, double turn, double spin) {
        q = spin(q, 1, turn);
        q = spin(q, 2, spin);
        return spin(q, 0, back);
    }

    private static double[] spin(double[] q, int axis, double deg) {
        double c = Math.cos(Math.toRadians(deg)), s = Math.sin(Math.toRadians(deg));
        int i = (axis + 1) % 3, j = (axis + 2) % 3;
        double[] o = q.clone();
        o[i] = c * q[i] - s * q[j];
        o[j] = s * q[i] + c * q[j];
        return o;
    }

    void step() {
        t += STEP;
        if (way > next) {
            boolean stop = stops && r.nextInt(3) == 0;
            target = stop ? 0 : 8 + r.nextDouble() * 16;
            next = way + 150 + r.nextDouble() * 900;
        }
        if (v < 0.1 && target == 0 && r.nextInt(400) == 0) target = 8 + r.nextDouble() * 16;
        double want = Math.max(-2.6, Math.min(1.8, (target - v) * 0.5));
        a += (want - a) * STEP / 0.4;
        double was = v;
        v = Math.max(0, v + a * STEP);
        a = (v - was) / STEP;
        way += v * STEP;
        // 转弯：拐几秒，弯里的加速度最多 2.2
        if (bends && t > curveEnd && r.nextInt(900) == 0) { curveEnd = t + 2 + r.nextDouble() * 5; curveTo = (r.nextBoolean() ? 1 : -1) * (0.5 + 1.7 * r.nextDouble()); }
        double most = t < curveEnd && v > 3 ? curveTo / v / v : 0;
        curve += (Math.max(-0.12, Math.min(0.12, most)) - curve) * STEP / 0.5;
        side = v * v * curve;
        heading = (heading + Math.toDegrees(curve * v * STEP) + 360) % 360;
        // 和 Nose 一样的车：往左为正
        steer = -Math.toDegrees(Math.atan(curve * (1 + 0.002 * v * v) * 2.85)) * 17.3;
        slope = Math.toDegrees(Math.atan(hills / 100 * (0.65 * Math.sin(way / 140 + p1) + 0.35 * Math.sin(way / 390 + p2))));
        height += v * STEP * Math.sin(Math.toRadians(slope));
        if (r.nextInt(800) == 0) bank = r.nextGaussian() * 1.2;
        lean += (Math.toDegrees((camber + bank) / 100) - lean) * STEP / 2;
        wander += -wander * STEP / 150 + drift * Math.sqrt(2 * STEP / 150) * r.nextGaussian();
        late[n++ % late.length] = height;
    }

    /** 加速度计读到的 */
    double[] sensor() { return read(slope, lean, a, side, shake); }

    /** 车头抬 p 度、右边低 q 度、加速度是 push 和 pull 时的读数。加速时车头还会抬一点，弯里车身往外倒一点 */
    double[] read(double p, double q, double push, double pull, double noise) {
        double sp = Math.sin(Math.toRadians(p + push * 0.15)), sq = Math.sin(Math.toRadians(q - pull * 0.3));
        double f = G * sp + push, s = -G * sq + pull, z = G * Math.sqrt(1 - sp * sp - sq * sq);
        double[] o = new double[3];
        for (int i = 0; i < 3; i++) o[i] = ahead[i] * f + right[i] * s + up[i] * z + r.nextGaussian() * noise + 0.03;
        return o;
    }

    /** 定位报的海拔：慢 0.7 秒，慢慢地飘 */
    double high() { return late[n % late.length] + wander + r.nextGaussian() * 0.15 + 50; }
}
