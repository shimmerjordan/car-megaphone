package com.cockpitlab.core.sig;

import com.cockpitlab.core.json.Json;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 开着车自己找出“水平”和“车头在哪边”，用不着停到平地去记，也用不着知道传感器是怎么装的。
 *
 * 一段路里，传感器读数的平均 = 水平时的读数 + 车头方向 ×（坡度 + 加速度 ÷ g）。坡度是这段路海拔差了多少，加速度是车速变了多少，
 * 都按路程平均，正好不用管中间怎么变。攒许多段，读数跟着“坡度 + 加速度”变的那个方向就是车头，剩下不变的就是水平。
 * 没有海拔的时候当作路是平的，要开得久一些，差错才抹得平。转弯的路段不要。
 */
public final class Level {
    static final double G = 9.80665;
    /** 一段最少、最好多少米；旧的慢慢不算数，开这么多米剩三分之一多一点 */
    private static final double SHORT = 50, LONG = 150, FADE = 100000;
    /** 攒够这么多米才给数；攒够这么多就不用专门开着传感器找了。没有海拔的一米只算 FLAT 米 */
    private static final double NEED = 2000, DONE = 10000, FLAT = 0.3;
    /** 车头方向可能差多少才算知道了，弧度。坡道、加减速越多，定得越快 */
    private static final double SURE = 0.16;
    /** 路面为了排水都往右斜一点，规范是 1%～2%。不算上它，真停在平地时会显示左边低一度 */
    private static final double CROWN = 0.015;
    /** 海拔断了这么久就不接着算；刚有卫星时海拔还在跳，等一会儿 */
    private static final long GAP = 3000, CALM = 10000;

    /** 一共多少米，其中有海拔的多少米。下面是按米加起来的：q 是坡度加加速度，m 是读数，单位都是 g */
    private double w, high, q, qq, mm;
    private final double[] m = new double[3], qm = new double[3];
    private double gain, blur = 9;
    private double[] up, ahead;
    private boolean dirty;
    private long savedAt;

    /** 正在攒的一段：{走了多少米, 现在的车速, 现在的海拔, 读数的和 ×3}，和开头的车速、海拔。mark 是上次有海拔时的样子 */
    private double[] part, mark;
    private double v0, h0;
    private long last, fixAt = -1, from;

    /** 传感器的一个读数，单位 m/s²；车速，米每秒；转弯的加速度，不知道就是 NaN。返回 true 是找到的变了 */
    public synchronized boolean feed(double[] g, double v, double side, long now) {
        double s = (now - last) / 1000.0;
        last = now;
        if (!(s > 0 && s < 0.5 && v > 5.5) || Math.abs(side) > 0.7 + v * v * 0.0005) return end();
        if (part == null) {
            // 有海拔的，从有海拔的那一刻开始，见 high
            if (fixAt >= 0 || high > NEED) return false;
            begin(v, Double.NaN);
        }
        part[0] += v * s;
        part[1] = v;
        for (int i = 0; i < 3; i++) part[3 + i] += g[i] * v * s;
        if (!Double.isNaN(h0) || part[0] < LONG) return false;
        mark = part;
        boolean r = end();
        begin(v, Double.NaN);
        return r;
    }

    /** 定位说的海拔 */
    public synchronized boolean high(double h, double v, long now) {
        boolean r = false, gap = fixAt < 0 || now - fixAt > GAP;
        fixAt = now;
        if (gap) { r = end(); from = now + CALM; }
        if (now < from || Double.isNaN(v)) return r;
        if (part != null) {
            part[2] = h;
            if (part[0] >= SHORT) mark = part.clone();
            if (part[0] < LONG) return r;
            r = end();
        }
        begin(v, h);
        return r;
    }

    private void begin(double v, double h) { part = new double[]{0, v, h, 0, 0, 0}; mark = null; v0 = v; h0 = h; }

    /** 这一段到上次有海拔的地方为止 */
    private boolean end() {
        double[] p = mark;
        part = mark = null;
        return p != null && add(p[0], Double.isNaN(h0) ? Double.NaN : (p[2] - h0) / p[0], (p[1] * p[1] - v0 * v0) / 2 / p[0], new double[]{p[3] / p[0] / G, p[4] / p[0] / G, p[5] / p[0] / G});
    }

    private boolean add(double way, double slope, double push, double[] a) {
        double n = dot(a, a), flat = Double.isNaN(slope) ? FLAT : 1, k = way * flat, x = (flat < 1 ? 0 : slope) + push / G, old = Math.exp(-way / FADE);
        if (!(n > 0.8 && n < 1.2) || Math.abs(x) > 0.3) return false;
        w = w * old + k;
        high = high * old + (flat < 1 ? 0 : k);
        q = q * old + k * x;
        qq = qq * old + k * x * x;
        mm = mm * old + k * n;
        for (int i = 0; i < 3; i++) { m[i] = m[i] * old + k * a[i]; qm[i] = qm[i] * old + k * x * a[i]; }
        dirty = true;
        return solve();
    }

    /** 读数跟着坡度和加速度变的方向是车头。变得太少、对不上，就还不算知道 */
    private boolean solve() {
        double n = w / LONG, x = q / w, xx = qq / w - x * x, aa = mm / w;
        double[] a = new double[3], f = new double[3];
        for (int i = 0; i < 3; i++) { a[i] = m[i] / w; f[i] = qm[i] / w - x * a[i]; aa -= a[i] * a[i]; }
        gain = Math.sqrt(dot(f, f)) / xx;
        blur = n > 4 && xx > 1e-7 ? Math.sqrt(Math.max(0, aa / xx - gain * gain) / (n - 3)) / gain : 9;
        if (!(blur < SURE && gain > 0.6 && gain < 1.5)) return false;
        double d = dot(f, a) / dot(a, a);
        for (int i = 0; i < 3; i++) f[i] -= d * a[i];
        ahead = f = scale(f, 1);
        if (w < NEED) return true;
        double[] r = {f[1] * a[2] - f[2] * a[1], f[2] * a[0] - f[0] * a[2], f[0] * a[1] - f[1] * a[0]};
        for (int i = 0; i < 3; i++) a[i] += r[i] * CROWN - f[i] * x;
        up = scale(a, G);
        return true;
    }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    private static double[] scale(double[] a, double to) { double k = to / Math.sqrt(dot(a, a)); return new double[]{a[0] * k, a[1] * k, a[2] * k}; }

    /** 水平时的读数，传感器坐标，单位 m/s²。还没找到就是 null */
    public synchronized double[] up() { return up; }
    /** 车头方向，传感器坐标，长度 1。还没找到就是 null */
    public synchronized double[] ahead() { return ahead; }
    /** 找到百分之几了 */
    public synchronized int percent() { return up != null ? 100 : (int) Math.min(99, 100 * w / NEED); }
    /** 已经很准，不用专门为它开着传感器 */
    public synchronized boolean done() { return up != null && w >= DONE; }

    // ------------------------------------------------------------ 存下、读回

    /** 一分钟最多存一次，last 是要退出了。没变过就是 null */
    public synchronized Map<String, Object> save(boolean last, long now) {
        if (!dirty || !last && now - savedAt < 60000) return null;
        dirty = false;
        savedAt = now;
        return Json.map("w", (double) Math.round(w), "high", (double) Math.round(high), "q", fine(q / w), "qq", fine(qq / w), "mm", fine(mm / w), "m", list(m), "qm", list(qm));
    }

    public synchronized void load(Map<String, Object> o) {
        double k = Json.num(o, "w", 0);
        double[] a = list(o.get("m")), b = list(o.get("qm"));
        if (!(k > 0) || a == null || b == null || !(dot(a, a) > 0.8 && dot(a, a) < 1.2)) return;
        w = k;
        high = Math.min(k, Json.num(o, "high", 0));
        q = k * Json.num(o, "q", 0);
        qq = k * Json.num(o, "qq", 0);
        mm = k * Json.num(o, "mm", 0);
        for (int i = 0; i < 3; i++) { m[i] = k * a[i]; qm[i] = k * b[i]; }
        solve();
    }

    private static double fine(double v) { return Math.round(v * 1e9) / 1e9; }
    private List<Object> list(double[] a) { return Arrays.<Object>asList(fine(a[0] / w), fine(a[1] / w), fine(a[2] / w)); }

    static double[] list(Object o) {
        List<Object> l = Json.arr(o);
        if (l.size() != 3) return null;
        double[] r = new double[3];
        for (int i = 0; i < 3; i++) { if (!(l.get(i) instanceof Number)) return null; r[i] = ((Number) l.get(i)).doubleValue(); }
        return r;
    }

    /** 给日志包看 */
    public synchronized Map<String, Object> facts() {
        return Json.map("km", Math.round(w / 100) / 10.0, "highKm", Math.round(high / 100) / 10.0, "gain", Math.round(gain * 100) / 100.0, "blur", Math.round(blur * 1000) / 1000.0, "up", show(up), "ahead", show(ahead));
    }

    static List<Object> show(double[] a) { return a == null ? null : Arrays.<Object>asList(Math.round(a[0] * 1000) / 1000.0, Math.round(a[1] * 1000) / 1000.0, Math.round(a[2] * 1000) / 1000.0); }
}
