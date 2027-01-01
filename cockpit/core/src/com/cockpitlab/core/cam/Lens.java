package com.cockpitlab.core.cam;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 环视镜头是怎么弯的、装在车上哪里、朝着哪边。把弯的画面拉直全靠它。
 *
 * 数字是车自己标定的，开环视时从车上读一次；读不到用下面这份坦克 400（P02）的。
 * 世界的方向：x 朝右，y 朝前，z 朝上。画面上的点从左上角量，0 到 1。
 */
public final class Lens {
    /** 画面多大，标定时用的也是这个 */
    static final int W = 1280, H = 960;
    private static final String[] KEYS = {"front", "back", "left", "right"};
    /** 离镜头正中这么多度以外没有画面 */
    private static final double EDGE = Math.toRadians(98);

    /** 焦距、画面正中；镜头怎么弯的四个数 */
    private final double f, cx, cy;
    private final double[] k;
    /** 每个镜头朝着哪边：世界 → 镜头的 3×3，一行一行排。位置单位是厘米，从车正中的地面量 */
    private final double[][] turn, at;

    private Lens(double f, double cx, double cy, double[] k, double[][] turn, double[][] shift) {
        this.f = f;
        this.cx = cx;
        this.cy = cy;
        this.k = k;
        this.turn = turn;
        at = new double[4][3];
        for (int c = 0; c < 4; c++) for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) at[c][i] -= turn[c][j * 3 + i] * shift[c][j];
    }

    /** 坦克 400（P02）出厂标定。四个镜头都往下低着头：前 18°、后 27°、两边 35° */
    public static final Lens CAR = new Lens(950 / 3.0, 640, 480, new double[]{0.11573197, -0.02459478, 0.00570041, -0.00117086}, new double[][]{
            down(0, 18), down(180, 27), down(-90, 35), down(90, 35)}, new double[][]{
            {0, 154.67, -201.33}, {5.3, 207.34, -173.83}, {-71.42, 161.60, -13.44}, {70.97, 160.25, -12.11}});

    /** 朝着 side（0 前、90 右）、低头 low 度的镜头。画面里 x 朝右、y 朝下、z 朝前 */
    private static double[] down(double side, double low) {
        double a = Math.toRadians(side), b = Math.toRadians(low), s = Math.sin(a), c = Math.cos(a), p = Math.sin(b), q = Math.cos(b);
        return new double[]{c, -s, 0, -s * p, -c * p, -q, s * q, c * q, -p};
    }

    // ------------------------------------------------------------ 读车上的标定

    /** camera_info.json 里的内容。对不上、不像真的，返回 null */
    static Lens of(Map<String, Object> m) {
        double[] k = nums(Json.obj(m.get("fisheye_model_coeff")).get("undis2fish_params"), 4), in = nums(m.get("intrinsic_dis"), 9);
        if (k == null || in == null) return null;
        double[][] r = new double[4][], t = new double[4][];
        for (int i = 0; i < 4; i++) {
            Map<String, Object> c = Json.obj(m.get(KEYS[i]));
            r[i] = nums(c.get("R_bev"), 9);
            t[i] = nums(c.get("t"), 3);
            if (r[i] == null || t[i] == null || !straight(r[i])) return null;
        }
        Lens l = new Lens(in[0], in[2], in[5], k, r, t);
        return l.sane() ? l : null;
    }

    /** 拍平了读，一层还是几层括号都行 */
    private static double[] nums(Object o, int n) {
        List<Double> l = new ArrayList<Double>();
        flat(o, l);
        if (l.size() != n) return null;
        double[] r = new double[n];
        for (int i = 0; i < n; i++) r[i] = l.get(i);
        return r;
    }

    private static void flat(Object o, List<Double> to) {
        if (o instanceof Number) to.add(((Number) o).doubleValue());
        else for (Object x : Json.arr(o)) flat(x, to);
    }

    /** 三行互相垂直、长度都是 1，才是一个朝向 */
    private static boolean straight(double[] r) {
        for (int i = 0; i < 3; i++) for (int j = i; j < 3; j++) {
            double d = r[i * 3] * r[j * 3] + r[i * 3 + 1] * r[j * 3 + 1] + r[i * 3 + 2] * r[j * 3 + 2];
            if (!(Math.abs(d - (i == j ? 1 : 0)) < 0.01)) return false;
        }
        return true;
    }

    /** 和这台车的大概样子对得上：离画面正中越远看得越偏，四个镜头各朝各的方向 */
    private boolean sane() {
        if (!(f > 100 && f < 2000 && Math.abs(cx - W / 2.0) < 100 && Math.abs(cy - H / 2.0) < 100)) return false;
        for (double a = 0.05, was = 0; a < EDGE; a += 0.05) { double r = bend(a); if (!(r > was)) return false; was = r; }
        double[][] to = {{0, 1}, {0, -1}, {-1, 0}, {1, 0}};
        for (int c = 0; c < 4; c++) {
            if (turn[c][6] * to[c][0] + turn[c][7] * to[c][1] < 0.6) return false;
            for (double v : at[c]) if (!(Math.abs(v) < 400)) return false;
        }
        return true;
    }

    /** 存进设置里的样子，和 camera_info.json 一样，只留用得到的 */
    Map<String, Object> map() {
        Map<String, Object> m = Json.map("fisheye_model_coeff", Json.map("undis2fish_params", list(k)), "intrinsic_dis", list(f, 0, cx, 0, f, cy, 0, 0, 1));
        for (int c = 0; c < 4; c++) {
            double[] t = new double[3];
            for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) t[i] -= turn[c][i * 3 + j] * at[c][j];
            m.put(KEYS[c], Json.map("R_bev", list(turn[c]), "t", list(t)));
        }
        return m;
    }

    private static List<Object> list(double... v) {
        List<Object> l = new ArrayList<Object>();
        for (double x : v) l.add(Math.round(x * 1e8) / 1e8);
        return l;
    }

    // ------------------------------------------------------------ 从世界到画面

    /** 偏离正中 a 弧度的东西，落在离画面正中多少像素 */
    private double bend(double a) {
        double b = a * a;
        return f * a * (1 + b * (k[0] + b * (k[1] + b * (k[2] + b * k[3]))));
    }

    /** 镜头 c 看世界里 (x, y, z) 那个方向，落在画面哪一点。返回离画面边还有多少像素，小于 0 是看不到 */
    double look(int c, double x, double y, double z, double[] to) {
        double[] r = turn[c];
        double a = r[0] * x + r[1] * y + r[2] * z, b = r[3] * x + r[4] * y + r[5] * z, d = r[6] * x + r[7] * y + r[8] * z, n = Math.sqrt(a * a + b * b), t = Math.atan2(n, d);
        double far = bend(Math.min(t, EDGE + 0.3)), u = cx + (n == 0 ? 0 : a / n * far), v = cy + (n == 0 ? 0 : b / n * far);
        to[0] = u / W;
        to[1] = v / H;
        return Math.min(bend(EDGE) - far, Math.min(Math.min(u, W - u), Math.min(v, H - v)));
    }

    /** 画面上的一点是从世界的哪个方向来的，给假画面用。返回 false 是那里没有画面 */
    public boolean ray(int c, double u, double v, double[] to) {
        double px = u * W - cx, py = v * H - cy, n = Math.sqrt(px * px + py * py), lo = 0, hi = EDGE;
        if (n > bend(EDGE)) return false;
        for (int i = 0; i < 30; i++) { double a = (lo + hi) / 2; if (bend(a) < n) lo = a; else hi = a; }
        double s = n == 0 ? 0 : Math.sin(lo) / n, a = px * s, b = py * s, d = Math.cos(lo);
        for (int i = 0; i < 3; i++) to[i] = turn[c][i] * a + turn[c][3 + i] * b + turn[c][6 + i] * d;
        return true;
    }

    /** 镜头 c 在哪，厘米 */
    public double[] place(int c) { return at[c].clone(); }

    // ------------------------------------------------------------ 拉直

    /**
     * 平视和后视各朝哪边（0 前、90 右）、低头几度、左右一共看多宽；1 是左右翻过来。
     * 两边的后视：再往里转、再抬头，靠车的那个上角就空了；再往外转，里侧就看不到车身，不知道自己在哪。
     */
    private static final double[][] FLAT = {{0, 10, 100, 0}, {180, 18, 100, 0}, {-90, 24, 100, 0}, {90, 24, 100, 0}},
            BACK = {{0, 10, 100, 0}, {180, 14, 80, 1}, {-150, 14, 66, 1}, {150, 14, 66, 1}};

    /**
     * 拉直以后的画面上 (n+1)×(m+1) 个点，一行一行排，每个点三个数：取原图的哪一点（x、y），留多少（0 是那里没有画面）。
     * 只转方向、不挪地方，所以远近都是准的。corner 是要拉直画面里的哪一块，见 Look.corners。
     */
    float[] mesh(int c, boolean back, float[] corner, int n, int m) {
        double[] v = (back ? BACK : FLAT)[c], to = new double[2], r = down(v[0], v[1]);
        double wide = Math.tan(Math.toRadians(v[2] / 2)), high = wide * H / W;
        float[] o = new float[(n + 1) * (m + 1) * 3];
        for (int j = 0, i = 0; j <= m; j++) for (int g = 0; g <= n; g++) {
            double a = g / (double) n, b = j / (double) m, x = mix(corner, 0, a, b), y = mix(corner, 1, a, b);
            double p = (v[3] == 1 ? 1 - 2 * x : 2 * x - 1) * wide, q = (2 * y - 1) * high;
            double left = look(c, r[0] * p + r[3] * q + r[6], r[1] * p + r[4] * q + r[7], r[2] * p + r[5] * q + r[8], to);
            o[i++] = (float) to[0];
            o[i++] = (float) to[1];
            // 到边上十几个像素里淡下去，不留一道生硬的边
            o[i++] = (float) Math.max(0, Math.min(1, left / 12));
        }
        return o;
    }

    private static double mix(float[] c, int k, double a, double b) { return (c[k] * (1 - a) + c[2 + k] * a) * (1 - b) + (c[4 + k] * (1 - a) + c[6 + k] * a) * b; }

    @Override public String toString() { return "焦距 " + Math.round(f) + "，弯曲 " + Arrays.toString(k); }
}
