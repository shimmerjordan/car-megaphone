package com.cockpitlab.core.sig;

/**
 * 用加速度计算车身姿态。停着时它读到的正好是重力；开着时还混着车自己的加减速和转弯，所以拿车速、方向盘算出那两份减掉。
 * 传感器怎么装的各车不同，要先知道水平时的读数（人记的，或者 {@link Level} 找到的）和车头在哪边，才给数，免得把安装角当成坡度。
 */
public final class Tilt {
    /** 滤掉颠簸用的时间，毫秒。再短的话，开起来数字会抖半度 */
    private static final double SLOW = 900;
    /** 加速度超过这么多（米每二次方秒），减不准，先不换数。车速只有定位给的，慢一拍，更减不准 */
    private static final double WILD = 2.5, LOOSE = 1;

    private double[] up, fwd, right, smooth;
    private double was = Double.NaN, push, lean;
    private boolean exact;
    private long last, since;
    /** 刚开始读的时候，不知道前面几秒车是不是在加减速，等这么久再信。停着就不用等 */
    private static final long WARM = 2000;

    /**
     * g 是水平时的读数（安卓约定：指向天空，约 9.8），ahead 是车头方向，都用传感器坐标。读数不正常返回 false。
     * 不知道车头方向就是 null：先假定屏幕朝向车内。屏幕平躺着的话这样分不出前后，要等知道了才给数。
     */
    public boolean level(double[] g, double[] ahead) {
        double n = len(g);
        if (g.length != 3 || !(n >= 7 && n <= 12.5)) return false;
        double[] u = {g[0] / n, g[1] / n, g[2] / n}, f = ahead == null ? new double[]{0, 0, -1} : ahead.clone();
        double d = dot(f, u);
        for (int i = 0; i < 3; i++) f[i] -= d * u[i];
        double m = len(f);
        up = u;
        fwd = right = null;
        if (m < 0.25) return true;
        for (int i = 0; i < 3; i++) f[i] /= m;
        fwd = f;
        right = new double[]{f[1] * u[2] - f[2] * u[1], f[2] * u[0] - f[0] * u[2], f[0] * u[1] - f[1] * u[0]};
        return true;
    }

    public boolean ready() { return fwd != null; }

    /** v 是车速，米每秒，倒车为负；side 是转弯的加速度，往右为正。不知道就是 NaN。exact 是车速来自日志，跟得上 */
    public void feed(double[] g, double v, double side, boolean exact, long now) {
        double dt = smooth == null ? 0 : Math.max(0, Math.min(1000, now - last)), k = 1 - Math.exp(-dt / SLOW);
        last = now;
        if (smooth == null) { smooth = g.clone(); push = lean = 0; since = now; }
        for (int i = 0; i < 3; i++) smooth[i] += (g[i] - smooth[i]) * k;
        // 两边用一样的滤波，减的时候才对得上
        double a = dt > 0 ? (v - was) * 1000 / dt : 0;
        push += ((Double.isNaN(a) ? 0 : a) - push) * k;
        lean += ((Double.isNaN(side) ? 0 : side) - lean) * k;
        was = v;
        this.exact = exact;
    }

    /** 刚开始读，车又在动：头几个读数里混着加减速，还分不出来 */
    public boolean warming() { return last - since < WARM && !(Math.abs(was) < .1); }

    /** 正在急加速、急刹、急转，这会儿的数信不过 */
    public boolean wild() { double most = exact ? WILD : LOOSE; return Math.abs(push) > most || Math.abs(lean) > most; }

    /** 传感器停了。再开的时候从头滤，停之前的读数不能拿来记水平 */
    public void rest() { smooth = null; was = Double.NaN; }

    /** 滤掉颠簸后的读数 */
    public double[] current() { return smooth == null ? null : smooth.clone(); }

    /** 抬头为正 */
    public double pitch() { return Math.toDegrees(Math.atan2(dot(smooth, fwd) - (exact ? push : 0), dot(smooth, up))); }
    /** 右侧低为正 */
    public double roll() { return Math.toDegrees(Math.atan2((exact ? lean : 0) - dot(smooth, right), dot(smooth, up))); }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    private static double len(double[] a) { return Math.sqrt(dot(a, a)); }
}
