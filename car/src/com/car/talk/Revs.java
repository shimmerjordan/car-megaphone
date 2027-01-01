package com.car.talk;

/**
 * 油门踩多少，转速、车速、挡位怎么变。{@link Roar} 每算一小段声音就走一小步，仪表看到的也是这里的数。
 * 只做计算，不碰系统，可以单独测试。
 */
final class Revs {
    /** 空挡、自动、手动、跟着车速 */
    static final int NEUTRAL = 0, AUTO = 1, MANUAL = 2, FOLLOW = 3;
    /** 熄火、正在打火、着着 */
    static final int OFF = 0, CRANK = 1, ON = 2;

    private final Motor m;

    // ---- 人给的，随时会变
    /** 油门、刹车，0~1 */
    volatile double gas, brake;
    volatile int mode = NEUTRAL;
    /** 自动挡什么时候换：0 早，1 中，2 拉到红线 */
    volatile int eager = 1;
    /** 跟着车速时：真的车速，-1 = 现在读不到 */
    volatile double road = -1;
    /** 跟着车速时，车上还读得到的。挡杆：0 不知道，1 P，2 R，3 N，4 D；变速箱在第几挡，0 = 不知道；刹车踩没踩，-1 = 不知道 */
    volatile int lever, real, foot = -1;
    /** 踏板百分比。-1 表示没有实测值，foot 只表示刹车开关。 */
    volatile int throttle = -1, brakePct = -1;
    /** 跟随行车时实测的发动机转速（rpm），-1 = 没有新鲜实测值（退回按车速推算）。
     *  混动车型发动机停机时实测为 0：此时真转速模式下发动机处于停机状态，声音静下来，不再假造怠速。 */
    volatile double realRpm = -1;
    /** 跟随行车时实测的节气门开度（0~100%）与曲轴扭矩（Nm），用于在拿不到原厂涡轮压力广播的车型上推算真实涡轮建压；<0 表示未提供 */
    volatile double realThrottlePct = -1, realTorqueNm = -999;
    /** 记录本次加速过程中达到的实测增压峰值，用于收油时的真实泄压阀强度 */
    private double boostPeak;
    private long lastBoostFallMs;
    volatile boolean manual;
    private volatile int asked;
    private volatile boolean start, stop;

    // ---- 算出来的
    volatile int state = OFF;
    volatile double rpm, kmh;
    /** 0 = 空挡 */
    volatile int gear;
    /** 进气有多足 0~1；涡轮压力 0~1；正在断油 */
    volatile double load, boost;
    volatile boolean cutting, shifting, launching;
    /** 跟着车速时，照加速的快慢推出来的油门 */
    volatile double est;

    /** 刚发生的，Roar 取走就清掉：放炮有多厉害、泄气有多厉害、换挡的那一声 */
    double bang, sigh, clunk;
    /** 一共放过几炮，仪表上闪一下用 */
    volatile int shots;
    /** 这一刻点不点火 */
    boolean spark = true;

    private double t, crankAt, cutTo, shiftTo, blipTo, held, wave, waveAt, calm, last, sighAt, bangNext, lean = 0.12;
    private int next;
    /** 离合器咬死了，发动机和车轮一起转 */
    private boolean tied;
    private double sway, smooth = -1, seen;
    private long seed = 88172645463325252L;

    Revs(Motor m) { this.m = m; }

    // ---------------------------------------------------------------- 按钮

    void ignite() { start = true; }
    void kill() { stop = true; }
    /** 熄着火，也没有刚按下启动 */
    boolean off() { return state == OFF && !start; }
    /** 手动挡：+1 升，-1 降 */
    void paddle(int d) { asked += d; }

    /** 接着另一台的样子来：换了发动机，车还在跑 */
    void like(Revs r) {
        gas = r.gas;
        brake = r.brake;
        mode = r.mode;
        eager = r.eager;
        road = r.road;
        lever = r.lever;
        real = r.real;
        foot = r.foot;
        throttle = r.throttle;
        brakePct = r.brakePct;
        realRpm = r.realRpm;
        realThrottlePct = r.realThrottlePct;
        realTorqueNm = r.realTorqueNm;
        manual = r.manual;
        if (r.state != ON) return;
        state = ON;
        kmh = r.kmh;
        rpm = Math.max(m.idle, r.rpm / r.m.red * m.red);
        gear = along() ? r.gear : Math.min(r.gear, m.top.length);
        load = 0.2;
        tied = gear > 0 && wheels(gear) > m.idle * 1.05;
        smooth = r.smooth;
    }

    // ---------------------------------------------------------------- 走一步

    /** 这个挡、这个车速，该是多少转 */
    private double wheels(int g) { return m.red * (along() ? alike(g) : kmh / speed(g)); }
    /** 这个挡拉到红线是多少车速。跟着真车跑时挡要排得密，城里的车速也换得起来，拖拉机也跟得上高速 */
    private double speed(int g) {
        int n = m.top.length, i = Math.max(1, Math.min(n, g)) - 1;
        return mode != FOLLOW ? m.top[i] : n == 1 ? 170 : 28 + 142.0 * i / (n - 1);
    }
    /** 实车真的在几挡读得到，就照它的换。电车只有一个挡，不跟 */
    private boolean along() { return mode == FOLLOW && real > 0 && real <= 9 && lever != 2 && m.top.length > 1; }
    /** 实车平常开，各挡到多少车速升挡。2～5 挡是坦克 400 行车日志里看出来的，别的按比例推 */
    private static final double[] RISE = {17, 30, 39.5, 52, 71, 95, 125, 165, 215};
    /** 照实车的挡位和车速，该是红线的几成。实车一两千转就升挡，照搬没意思，抬高一些；越接近红线涨得越慢，不会顶在断油上 */
    private double alike(int g) {
        double u = (eager == 0 ? 0.5 : eager == 1 ? 0.66 : 0.9) * Math.pow(kmh / RISE[Math.min(g, RISE.length) - 1], 0.85), k = u * u;
        return 0.97 * u / Math.sqrt(Math.sqrt(1 + k * k));
    }
    /** 再快轮胎也抓不住了，米每二次方秒 */
    private static final double GRIP = 18;
    /** 油门踩过一半，劲越来越大，踩到底是两三倍。车速越高帮得越多，不然高挡要磨很久 */
    private double urge(double gas) { return 1 + most(gas) * (0.9 + 1.5 * kmh / m.top[m.top.length - 1]); }
    private static double most(double gas) { double x = Math.max(0, Math.min(1, gas * 2 - 1)); return x * x * (3 - 2 * x); }

    /** @param dt 秒，一两毫秒一步 */
    void step(double dt) {
        t += dt;
        if (stop) { stop = start = false; if (state != OFF) { state = OFF; spark = false; bang = 0; } }
        if (start) {
            start = false;
            if (state == OFF) { state = CRANK; crankAt = t; gear = 0; kmh = mode == FOLLOW ? kmh : 0; }
        }
        if (state == OFF) { off(dt); return; }
        if (state == CRANK) { crank(dt); return; }

        double gasNow = Math.max(0, Math.min(1, gas)), brakeNow = Math.max(0, Math.min(1, brake));
        if (mode == FOLLOW && realRpm >= 0) { stepReal(dt); return; }
        if (mode == FOLLOW) { follow(dt); gasNow = est; brakeNow = 0; }
        box(gasNow, brakeNow);
        cutter();

        /* 换挡时断开动力；降挡补一脚油 */
        shifting = t < shiftTo;
        boolean blip = t < blipTo;
        double want = shifting && !blip ? 0.04 : blip ? 0.75 : gasNow;
        double idle = idling(dt);
        double air = Math.max(idle, want);
        load += (air - load) * Math.min(1, dt / (air > load ? 0.022 : 0.045));
        turbine(dt, want);

        double r = rpm, red = m.red, k = red / m.up, drag = red / m.down;
        double most = m.pull(r) * (m.turbo > 0 ? 0.6 + 0.4 * boost : 1), fire = spark ? load * most : 0;
        /* 空挡：踩到底约 up 秒到红线，松开约 down 秒掉回来 */
        double free = fire * k * 1.25 * (gear == 0 ? 1 + 0.4 * most(gasNow) : 1) - drag * (0.1 + 1.28 * r / red) * (1 - 0.8 * Math.min(1, (spark ? load : 0) * 1.4));

        if (gear == 0) {
            tied = false;
            rpm = r + free * dt;
            roll(dt, 0, brakeNow, 1);
        } else {
            double w = wheels(gear), much = urge(gasNow), g = m.push * speed(1) / speed(gear);
            if (shifting) {
                /* 动力断开，转速去找新的挡 */
                rpm = r + (Math.max(m.idle, w) - r) * Math.min(1, dt / (m.shift / 3500.0));
                tied = w > m.idle;
                sway = 0;
                roll(dt, 0, brakeNow, 1);
            } else {
                if (tied && w < m.idle * 1.02) tied = false;
                if (!tied && !launching && w > m.idle * 1.05 && r <= w * 1.01) { tied = true; sway = 0; }
                if (tied) {
                    /* 一起转。传动轴像弹簧：给油往前一窜，断油往回一缩 */
                    double torque = fire - 0.16 * r / red * (1 - load), aim = w + torque * 0.014 * red;
                    sway += ((aim - r) * 1900 - 42 * sway) * dt;
                    rpm = r + sway * dt;
                    roll(dt, g * torque, brakeNow, much);
                } else {
                    /* 起步，离合器在打滑：转得越高咬得越紧，油门越大停在越高的转速上 */
                    double low = m.idle * 1.05, hold = low + Math.max(low * 0.2, m.red * m.launch - low) * Math.min(1, gasNow * 1.1);
                    double bite = launching || gasNow < 0.02 ? 0 : Math.max(0, Math.min(1.25, (r - low) / (hold - low)));
                    double torque = bite * bite * most;
                    rpm = r + (free - torque * k * 1.25) * dt;
                    roll(dt, g * torque, brakeNow, much);
                }
            }
        }
        if (rpm < m.idle * 0.55) rpm += (m.idle * 0.55 - rpm) * Math.min(1, dt / 0.05);
        rpm = Math.max(0, Math.min(rpm, m.cut * 1.03));
        overrun(gasNow);
        last = gasNow;
    }

    private void off(double dt) {
        load = 0;
        cutting = shifting = launching = false;
        boost *= Math.exp(-dt / 0.5);
        rpm = Math.max(0, rpm - (rpm * 2.2 + 260) * dt);
        if (rpm < 5) rpm = 0;
        gear = 0;
        roll(dt, 0, 2, 1);
    }

    /** 起动机带着转，过一会儿着了，先冲上去一下再落回怠速 */
    private void crank(double dt) {
        double at = t - crankAt, spin = m.hum != null ? 0 : m.idle * 0.3;
        spark = false;
        load = 0.3;
        rpm += (spin * (1 + 0.22 * Math.sin(t * 2 * Math.PI * 7)) - rpm) * Math.min(1, dt / 0.07);
        if (at < (m.hum != null ? 0.15 : 0.62)) return;
        state = ON;
        spark = true;
        load = 0.8;
        calm = t + 0.3;
    }

    /** 怠速：低了多给一点气，高了就关。大凸轮的车自己会一抖一抖 */
    private double idling(double dt) {
        if (m.hum != null) return 0;
        if (t > waveAt) { waveAt = t + 0.09 + 0.2 * random(); wave = (random() * 2 - 1) * m.lope; }
        double aim = m.idle * (1 + 0.05 * wave) * (t < calm ? 1.75 : 1), off = (aim - rpm) / m.idle;
        /* 差一点点就慢慢补上，免得一直停在偏低的地方 */
        if (Math.abs(off) < 0.3) lean = Math.max(0, Math.min(0.62, lean + off * dt * 2.6));
        return Math.max(t < calm ? 0.4 : 0.02, Math.min(0.75, lean + off * 1.2 + 0.1 * wave));
    }

    /** 断油：到了就停一小会儿不点火，掉下来再点着，嗒嗒嗒地顶着 */
    private void cutter() {
        launching = gear == 1 && mode != FOLLOW && brake > 0.5 && gas > 0.7 && kmh < 3;
        double top = launching ? m.red * m.launch : m.cut;
        if (rpm >= top && t >= cutTo) { cutTo = t + (m.red > 11000 ? 0.034 : 0.062); if (gas > 0.5) { bang += launching ? 0.8 : 0.35; if (launching) shots++; } }
        cutting = t < cutTo;
        spark = !cutting && !(shifting && t < shiftTo - 0.02 && t >= blipTo);
    }

    /** 车往前走。风阻算成最高挡刚好能拉到红线附近。much 是劲放大几倍，风阻跟着放大，最高车速不变 */
    private void roll(double dt, double push, double brake, double much) {
        if (mode == FOLLOW) return;
        double top = m.top[m.top.length - 1], v = kmh / 3.6, wind = 0.62 * m.push * m.top[0] / top * 12.96 / (top * top);
        double a = Math.min(GRIP, much * (push - wind * v * v)) - (v > 0.05 ? 0.1 : 0) - brake * 9.8;
        kmh = Math.max(0, v + a * dt) * 3.6;
        if (kmh < 0.05 && push < 0.05) kmh = 0;
    }

    // ---------------------------------------------------------------- 换挡

    private void box(double gas, double brake) {
        int ask = asked;
        asked = 0;
        if (mode == NEUTRAL || mode == FOLLOW && (lever == 1 || lever == 3)) { gear = 0; return; }
        if (gear == 0) { gear = along() ? real : mode == FOLLOW && lever != 2 ? Math.max(1, best()) : 1; return; }
        if (t < shiftTo + 0.02) return;
        if (along()) { if (gear != real) change(real, gas); return; }
        gear = mode == FOLLOW && lever == 2 ? 1 : Math.min(gear, m.top.length);
        if (mode == MANUAL) {
            if (ask > 0 && gear < m.top.length) change(gear + 1, gas);
            else if (ask < 0 && gear > 1 && kmh < speed(gear - 1) * 1.02) change(gear - 1, gas);
            else if (gear > 1 && wheels(gear) < m.idle * 0.95 && t - held > 0.3) change(gear - 1, gas);   // 慢得带不动了，自己退一挡
            return;
        }
        double w = wheels(gear) / m.red, late = eager == 0 ? 0.36 : eager == 1 ? 0.56 : 0.93, hi = late + (0.985 - late) * Math.pow(gas, 1.6);
        if (mode == FOLLOW) hi = Math.min(hi, late + 0.3);
        if (w > hi && gear < m.top.length && t - held > 0.35) { change(gear + 1, gas); return; }
        if (gear > 1 && t - held > 0.4) {
            double lower = kmh / speed(gear - 1);
            /* 降下去以后离该升挡的地方还远，才降 */
            if (lower < hi * 0.82 && (w < hi * 0.42 || gas > 0.75 && lower < 0.86 && w < 0.62 && mode != FOLLOW)) change(gear - 1, gas);
        }
    }
    private int best() {
        for (int g = 1; g < m.top.length; g++) if (kmh / speed(g) < 0.55) return g;
        return m.top.length;
    }

    private void change(int to, double gas) {
        boolean up = to > gear;
        shiftTo = t + m.shift / 1000.0;
        blipTo = up ? 0 : shiftTo;
        held = shiftTo;
        gear = to;
        clunk = 1;
        /* 双离合、序列式变速箱升挡时断一下油，再接上就是「砰」的一声 */
        if (up && gas > 0.45 && m.shift < 200) { bang += m.pops * (0.6 + gas); shots++; }
    }

    // ---------------------------------------------------------------- 涡轮、放炮

    private void turbine(double dt, double want) {
        if (m.turbo <= 0) { boost = 0; return; }
        double aim = want * Math.min(1, Math.max(0, (rpm / m.red - 0.12) / 0.34)), lag = aim > boost ? 0.42 / m.spool : 0.22;
        if (m.antilag && rpm > m.red * 0.3) aim = Math.max(aim, 0.55);
        double was = boost;
        boost += (aim - boost) * Math.min(1, dt / lag);
        /* 收油时憋着的压力放出来 */
        if (want < 0.15 && last >= 0.15 && was > 0.35 && t > sighAt) { sigh = was; sighAt = t + 0.25; }
    }

    /** 高转收油：没烧完的油在排气管里炸 */
    private void overrun(double gas) {
        if (gas < 0.12 && last >= 0.12) next = rpm > m.red * 0.45 ? (int) (3 + 9 * m.pops * rpm / m.red) : 0;
        if (m.antilag && gas < 0.12 && rpm > m.red * 0.32 && next < 2) next = 2;
        if (gas > 0.3) next = 0;
        if (next > 0 && t > bangNext && rpm > m.red * 0.3) {
            bangNext = t + 0.03 + 0.16 * random() * random() + (m.antilag ? 0.02 : 0);
            bang += (0.35 + 0.65 * random()) * m.pops;
            shots++;
            next--;
        }
    }

    // ---------------------------------------------------------------- 跟着车速

    /**
     * 跟随实测发动机转速（坦克 400 Hi4-T 从 QNX 信号总线 ECM1 17915648 读到 raw*0.125 rpm）：
     *  - 实测转速 > 150：发动机运转中，转速平滑跟实测值走；挡位与车速跟车（供仪表显示与声浪齿比音效参考）；
     *  - 实测转速 ≈ 0（<150 持续超过 0.6 秒，排除换挡/启停瞬间抖动）：混动发动机停机，转速平滑回落到 0，
     *    Roar 在 rpm < 20 时自动把点火/燃烧幅值降为 0，只留极轻的电机/电流底噪；
     *  - 油门负荷直接取实测油门踏板百分比（throttle 由 CarState 从 CAN 6317952 喂入，0~100%）。
     */
    private void stepReal(double dt) {
        double target = Math.max(0, Math.min(realRpm, m.cut * 1.02));
        follow(dt);     // 复用道路车速平滑、实测油门估算与刹车/挡位处理（会更新 kmh 与 est）
        int realGear = (real >= 1 && real <= m.top.length && lever != 2) ? real : 0;
        if (lever == 2) gear = realGear > 0 ? realGear : 1;
        else gear = realGear;

        if (target > 150) {
            state = ON;
            spark = true;
            // 一阶低通平滑（时间常数约 45ms），消除 CAN 量化抖动，同时保留急加速的跟脚感
            rpm += (target - rpm) * Math.min(1, dt / 0.045);
            double loadTarget = Math.max(0.08, est);
            load += (loadTarget - load) * Math.min(1, dt / 0.08);
        } else {
            // 发动机停机：慢慢收掉转速，1 秒内平滑静音，避免阶跃爆音
            rpm = Math.max(0, rpm - Math.max(420, rpm * 2.2) * dt);
            if (rpm < 5) rpm = 0;
            load += (0.02 - load) * Math.min(1, dt / 0.2);
            spark = rpm > 120;
        }
        cutter();
        if (realThrottlePct >= 0) turbineByPlate(dt, target > 150);
        else turbine(dt, target > 150 ? est : 0);
        if (target > 150) overrun(est);
        last = est;
        // 真转速模式下不需要按虚拟挡位重算转速，这里只做纯展示挡位保持，不调 box() 以免触发模拟换挡
        shifting = false;
        launching = false;
    }

    /**
     * 用实测进气/增压表压驱动涡轮转速惯性（Roar 用它合成涡轮哨音）与收油泄压阀声（sigh）。
     * 实测增压比油门推算更真实：带涡轮迟滞、深踩建压快、收油瞬间高压差触发泄压阀。
     */
    private void turbineByPlate(double dt, boolean engineOn) {
        // 真实节气门开度与扭矩比油门踏板更贴近涡轮进气：混动下电机加速时节气门仍关闭，涡轮不会误叫；
        // 发动机大负荷时节气门全开 + 大扭矩，涡轮才开始建压；收油节气门一关立即泄压。
        double plate = engineOn ? Math.max(0, Math.min(1, realThrottlePct / 100.0)) : 0;
        double torqueBoost = realTorqueNm > -200 ? Math.max(0, Math.min(1, (realTorqueNm - 60) / 260.0)) : plate;
        double want = Math.min(1.0, Math.pow(plate, 1.3) * (0.45 + 0.55 * torqueBoost));
        double lag = want > boost ? 0.32 / Math.max(0.5, m.spool) : 0.16;
        double was = boost;
        boost += (want - boost) * Math.min(1, dt / lag);
        if (plate > boostPeak) boostPeak = plate;
        // 收油泄压：刚才节气门开度较高（>0.35），瞬间收小到接近怠速（<0.15）
        if (boostPeak >= 0.35 && plate < 0.16 && t - lastBoostFallMs > 0.9) {
            sigh = Math.min(1.1, 0.35 + boostPeak * 0.65);
            lastBoostFallMs = (long) (t * 1000);
            boostPeak = 0;
        }
        if (est > 0.35 && plate < 0.2) boostPeak = Math.max(boostPeak, plate * 2);
        // 混合功率里电机驱动时不让涡轮无负荷空啸
        if (!engineOn) boost *= Math.max(0, 1 - dt * 4);
        if (was > 0 && boost < 0) boost = 0;
    }

    /** 车外几十毫秒报一次车速，报的是一格一格的：先抹平，再看是在加速还是在滑行，倒推出油门 */
    private void follow(double dt) {
        double v = road;
        if (v < 0) v = 0;
        if (smooth < 0) smooth = v;
        double was = smooth;
        smooth += (v - smooth) * Math.min(1, dt / 0.13);
        kmh = Math.max(0, smooth);
        double a = (smooth - was) / 3.6 / dt;
        seen += (a - seen) * Math.min(1, dt / 0.22);
        double cruise = kmh < 2 ? 0 : 0.13 + kmh * 0.0011, need = cruise + seen / 3.2;
        if (throttle >= 0 && throttle <= 100) need = throttle / 100.0;
        else if (seen < -0.35) need = 0;
        if ((brakePct >= 0 ? brakePct > 0 : foot == 1) || lever == 1 || lever == 3) need = 0;
        est += (Math.max(0, Math.min(1, need)) - est) * Math.min(1, dt / 0.12);
    }

    private double random() {
        seed ^= seed << 13;
        seed ^= seed >>> 7;
        seed ^= seed << 17;
        return (seed >>> 11) / (double) (1L << 53);
    }
}
