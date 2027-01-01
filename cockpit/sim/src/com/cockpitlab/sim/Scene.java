package com.cockpitlab.sim;

import com.cockpitlab.core.cam.Lens;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.stream.IntStream;

/**
 * 假的环视画面：一条画了线的路、几辆别的车、自己的车身，照真的镜头弯成鱼眼。
 *
 * 从哪个位置、往哪个方向看是什么颜色，都算得出来，所以也拿来核对“拉直”做得对不对。每个镜头的天空颜色不一样，一看就知道是哪一路。
 * 长度单位是米，x 朝右，y 朝前，z 朝上，原点在车正中的地面。
 */
public final class Scene {
    /** 一圈多少张，30 张是一秒。走完一圈正好回到开头 */
    static final int LOOP = 60;
    static final String[] NAME = {"前", "后", "左", "右"};
    static final int[] SKY = {0x7fb4ff, 0xffb060, 0x79d98a, 0xc79bff};
    /** 自己的车身，和旁边几辆：x、y、z 从哪到哪，颜色 */
    private static final double[][] BOX = {{-.96, .96, -2.42, 2.30, .35, 1.15}, {-.86, .86, -2.3, .9, 1.15, 1.8}, {-4.6, -2.8, -9.5, -5.2, .3, 1.6}, {2.7, 4.5, -7, -2.6, .3, 1.9}, {-1, 1, 7, 11, .3, 1.6}, {-6.6, -6.2, 3, 3.4, 0, 3}, {6.2, 6.6, 1, 1.4, 0, 3}};
    private static final int[] PAINT = {0x3c444c, 0x20262c, 0xc8382e, 0x2f6fd0, 0xf0f0ea, 0xf2c230, 0xf2c230};

    private Scene() { }

    /** 从 (x, y, z) 往 d 看到的颜色 */
    static int color(double x, double y, double z, double[] d, int seat, double t) {
        double near = d[2] < -1e-6 ? -z / d[2] : Double.MAX_VALUE;
        int c = d[2] < -1e-6 ? ground(x + d[0] * near, y + d[1] * near, near, t) : sky(d, seat);
        for (int i = 0; i < BOX.length; i++) {
            double go = i == 2 ? 1.6 * Math.sin(t * Math.PI) : i == 3 ? .8 * Math.cos(t * Math.PI) : 0;
            double[] b = BOX[i];
            double lo = 0, hi = near;
            int face = 0;
            for (int k = 0; k < 3; k++) {
                double o = k == 0 ? x : k == 1 ? y - go : z;
                double a = (b[k * 2] - o) / d[k], e = (b[k * 2 + 1] - o) / d[k];
                if (a > e) { double s = a; a = e; e = s; }
                if (a > lo) { lo = a; face = k; }
                hi = Math.min(hi, e);
            }
            if (lo > 1e-6 && lo < hi) { near = lo; c = shade(PAINT[i], face == 2 ? 1.1 : face == 0 ? .8 : .95); }
        }
        return c;
    }

    private static int sky(double[] d, int seat) {
        double up = d[2] / Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        // 地平线上每 15 度一根柱子，好认方向
        double a = Math.toDegrees(Math.atan2(d[0], d[1])) + 360;
        if (up < .12 && Math.abs(a / 15 - Math.rint(a / 15)) < .06) return 0x4a5560;
        return shade(SKY[seat], 1.15 - .45 * up);
    }

    private static int ground(double x, double y, double far, double t) {
        if (far > 80) return 0x70767a;
        double w = Math.abs(x), go = y - 6 * t, fog = Math.min(1, far / 80);
        boolean dash = go - 3 * Math.floor(go / 3) < 1.6;
        int c = Math.abs(w - 1.75) < .08 && dash || Math.abs(w - 5.25) < .08 ? 0xf4f2e8 : w > 5.6 ? 0x5f7a50 : ((long) Math.floor(x) + (long) Math.floor(go) & 1) == 0 ? 0x54585c : 0x5f6368;
        return mix(c, 0x70767a, fog);
    }

    private static int shade(int c, double k) { return part(c >> 16, k) << 16 | part(c >> 8, k) << 8 | part(c, k); }
    private static int part(int c, double k) { return (int) Math.min(255, (c & 255) * k); }
    private static int mix(int a, int b, double k) {
        int r = 0;
        for (int s = 0; s < 24; s += 8) r |= (int) Math.round((a >> s & 255) * (1 - k) + (b >> s & 255) * k) << s;
        return r;
    }

    /** 一个镜头拍到的一张张，w 宽，4:3。每个点往哪边看先算好，拍起来才快 */
    static final class Film {
        final int seat, w, h, more;
        private final float[] way;

        /** smooth 是每个点取四次，边不毛 */
        Film(int seat, int w, boolean smooth) {
            this.seat = seat;
            this.w = w;
            h = w * 3 / 4;
            more = smooth ? 2 : 1;
            int each = more * more;
            way = new float[w * h * each * 3];
            IntStream.range(0, h).parallel().forEach(j -> {
                double[] d = new double[3];
                for (int i = 0; i < w; i++) for (int k = 0; k < each; k++)
                    if (Lens.CAR.ray(seat, (i + (k % more + .5) / more) / w, (j + (k / more + .5) / more) / h, d))
                        for (int q = 0; q < 3; q++) way[((j * w + i) * each + k) * 3 + q] = (float) d[q];
            });
        }

        BufferedImage shot(int n) {
            double[] at = Lens.CAR.place(seat);
            double t = n % LOOP / 30.0;
            int each = more * more;
            int[] px = new int[w * h];
            IntStream.range(0, h).parallel().forEach(j -> {
                double[] d = new double[3];
                for (int i = 0; i < w; i++) {
                    int r = 0, g = 0, b = 0;
                    for (int k = 0; k < each; k++) {
                        int o = ((j * w + i) * each + k) * 3;
                        for (int q = 0; q < 3; q++) d[q] = way[o + q];
                        if (d[0] == 0 && d[1] == 0 && d[2] == 0) continue;
                        int c = color(at[0] / 100, at[1] / 100, at[2] / 100, d, seat, t);
                        r += c >> 16 & 255;
                        g += c >> 8 & 255;
                        b += c & 255;
                    }
                    px[j * w + i] = r / each << 16 | g / each << 8 | b / each;
                }
            });
            BufferedImage m = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            m.setRGB(0, 0, w, h, px, 0, w);
            return m;
        }
    }

    /** 照格子把 m 摆成 w×h：和车机上显卡做的一样，每格拆成两个三角形，格子里面按比例取。mesh 见 Eyes.Back.mesh */
    static BufferedImage warp(BufferedImage m, float[] mesh, int nx, int ny, int w, int h) {
        BufferedImage o = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int mw = m.getWidth(), mh = m.getHeight();
        int[] from = m.getRGB(0, 0, mw, mh, null, 0, mw), px = new int[w * h];
        double[] p = new double[3];
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            pick(mesh, nx, ny, (i + .5) / w, (j + .5) / h, p);
            px[j * w + i] = p[2] <= 0 ? 0 : shade(take(from, mw, mh, p[0] * mw - .5, p[1] * mh - .5), p[2]);
        }
        o.setRGB(0, 0, w, h, px, 0, w);
        return o;
    }

    /** 画面上 (u, v) 这一点取原图哪里 */
    static void pick(float[] mesh, int nx, int ny, double u, double v, double[] to) {
        int i = (int) Math.min(nx - 1, u * nx), j = (int) Math.min(ny - 1, v * ny), a = (j * (nx + 1) + i) * 3, b = a + 3, c = a + (nx + 1) * 3, d = c + 3;
        double x = u * nx - i, y = v * ny - j;
        for (int k = 0; k < 3; k++) to[k] = x + y <= 1 ? mesh[a + k] + x * (mesh[b + k] - mesh[a + k]) + y * (mesh[c + k] - mesh[a + k])
                : mesh[d + k] + (1 - x) * (mesh[c + k] - mesh[d + k]) + (1 - y) * (mesh[b + k] - mesh[d + k]);
    }

    private static int take(int[] px, int w, int h, double x, double y) {
        x = Math.max(0, Math.min(w - 1.001, x));
        y = Math.max(0, Math.min(h - 1.001, y));
        int i = (int) x, j = (int) y, a = j * w + i;
        return mix(mix(px[a], px[a + 1], x - i), mix(px[a + w], px[a + w + 1], x - i), y - j);
    }

    /** 左上角写上是哪一路、第几张；正中一排格子是同一个数，黑 0 白 1，给程序读 */
    static BufferedImage mark(BufferedImage m, int seat, int n) {
        Graphics2D g = m.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        double k = m.getWidth() / 1280.0;
        g.scale(k, k);
        g.setColor(new Color(0x101418));
        g.fillRect(500, 30, 280, 76);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 54));
        g.drawString(NAME[seat] + " " + (n < 10 ? "0" : "") + n, 556, 88);
        for (int i = 0; i < 8; i++) {
            g.setColor(((seat << 6 | n) >> 7 - i & 1) == 1 ? Color.WHITE : Color.BLACK);
            g.fillRect(480 + i * 40, 460, 40, 40);
        }
        g.dispose();
        return m;
    }

    /**
     * 做 sim/cam 里那四段录像用的：把一个镜头的一圈画面原样写出来，交给 ffmpeg 去压。
     * java -cp dist/cockpit-sim.jar com.cockpitlab.sim.Scene 0 | ffmpeg -f rawvideo -pix_fmt bgr24 -s 1280x960 -r 30 -i - -pix_fmt yuv420p -c:v libx264 -preset veryslow
     *   -profile:v baseline -level 3.2 -crf 33 -x264-params keyint=15:min-keyint=15:scenecut=0:ref=1:slices=1:aud=0:repeat-headers=1 -f h264 sim/cam/0.h264
     */
    public static void main(String[] a) throws java.io.IOException {
        int seat = Integer.parseInt(a[0]);
        Film f = new Film(seat, 1280, true);
        java.io.OutputStream o = new java.io.BufferedOutputStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), 1 << 20);
        byte[] b = new byte[1280 * 960 * 3];
        for (int n = 0; n < LOOP; n++) {
            int[] px = mark(f.shot(n), seat, n).getRGB(0, 0, 1280, 960, null, 0, 1280);
            for (int i = 0, k = 0; i < px.length; i++) { b[k++] = (byte) px[i]; b[k++] = (byte) (px[i] >> 8); b[k++] = (byte) (px[i] >> 16); }
            o.write(b);
        }
        o.flush();
    }
}
