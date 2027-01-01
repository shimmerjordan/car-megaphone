package com.cockpitlab.core.cam;

/**
 * H.264 里解码要用的两段参数（SPS、PPS）：量出它们到底有几个字节。
 *
 * 车上的录像程序在 PPS 后面跟着一截没用的字节，整段交给解码器，后面的画面全是花的。所以按格式一位一位读到结束记号，后面的不要。
 */
final class H264 {
    /** 这台车的录像程序现在用的参数，来自 tank400-surround-dashcam。流里带的读不懂时用它 */
    static final byte[] SPS = {0x67, 0x42, (byte) 0x80, 0x20, (byte) 0xda, 0x01, 0x40, 0x1e, 0x68, 0x06, (byte) 0xd0, (byte) 0xa1, 0x35}, PPS = {0x68, (byte) 0xce, 0x06, (byte) 0xfa};

    private final byte[] b;
    private final int end;
    /** 读到哪个字节的第几位，前面连着几个 0 */
    private int at, bit, zeros;
    private boolean bad;

    private H264(byte[] b, int from, int to) {
        this.b = b;
        at = from;
        end = to;
    }

    private int u1() {
        if (at >= end) { bad = true; return 0; }
        // 连着两个 0 后面的 3 是垫进去的，不算内容
        if (bit == 0 && zeros >= 2 && b[at] == 3) { at++; zeros = 0; if (at >= end) { bad = true; return 0; } }
        int v = b[at] >> 7 - bit & 1;
        if (++bit == 8) { zeros = b[at] == 0 ? zeros + 1 : 0; bit = 0; at++; }
        return v;
    }

    private int u(int n) {
        int v = 0;
        while (n-- > 0) v = v << 1 | u1();
        return v;
    }

    private int ue() {
        int z = 0;
        while (u1() == 0) if (++z > 31 || bad) { bad = true; return 0; }
        return (int) ((1L << z) - 1 + (z == 0 ? 0 : u(z) & 0xffffffffL));
    }

    /** 结束记号：一个 1，再用 0 补满这个字节。返回结束在哪，不对返回 -1 */
    private int stop() {
        if (u1() != 1) return -1;
        while (bit != 0) if (u1() != 0) return -1;
        return bad ? -1 : at;
    }

    private void scaling(int n) {
        for (int i = 0; i < n && !bad; i++) if (u1() == 1) {
            int last = 8, next = 8;
            for (int k = 0; k < (i < 6 ? 16 : 64) && !bad; k++) {
                if (next != 0) { int d = ue(); next = last + ((d & 1) == 1 ? d + 1 >> 1 : -(d >> 1)) + 256 & 255; }
                if (next != 0) last = next;
            }
        }
    }

    private void hrd() {
        int n = ue();
        u(8);
        for (int i = 0; i <= n && i < 32 && !bad; i++) { ue(); ue(); u1(); }
        u(20);
    }

    /** b[from] 是 SPS 的第一个字节（7 打头）。返回它结束在哪，读不懂返回 -1 */
    static int sps(byte[] b, int from, int to) {
        H264 r = new H264(b, from + 1, to);
        int profile = r.u(8);
        r.u(16);
        r.ue();
        if (profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44 || profile == 83 || profile == 86 || profile == 118 || profile == 128) {
            int chroma = r.ue();
            if (chroma == 3) r.u1();
            r.ue();
            r.ue();
            r.u1();
            if (r.u1() == 1) r.scaling(chroma == 3 ? 12 : 8);
        }
        r.ue();
        int poc = r.ue();
        if (poc == 0) r.ue();
        else if (poc == 1) {
            r.u1();
            r.ue();
            r.ue();
            for (int n = r.ue(); n > 0 && !r.bad; n--) r.ue();
        }
        r.ue();
        r.u1();
        r.ue();
        r.ue();
        if (r.u1() == 0) r.u1();
        r.u1();
        if (r.u1() == 1) for (int i = 0; i < 4; i++) r.ue();
        if (r.u1() == 1) r.vui();
        return r.stop();
    }

    private void vui() {
        if (u1() == 1 && u(8) == 255) u(32);
        if (u1() == 1) u1();
        if (u1() == 1) { u(4); if (u1() == 1) u(24); }
        if (u1() == 1) { ue(); ue(); }
        if (u1() == 1) { u(32); u(32); u1(); }
        boolean a = u1() == 1;
        if (a) hrd();
        boolean c = u1() == 1;
        if (c) hrd();
        if (a || c) u1();
        u1();
        if (u1() == 1) { u1(); for (int i = 0; i < 6; i++) ue(); }
    }

    /** b[from] 是 PPS 的第一个字节（8 打头）。返回它结束在哪，读不懂返回 -1。带扩展的（High 档）没法和后面的垃圾分开，也算读不懂 */
    static int pps(byte[] b, int from, int to) {
        H264 r = new H264(b, from + 1, to);
        r.ue();
        r.ue();
        r.u(2);
        if (r.ue() != 0) return -1;
        r.ue();
        r.ue();
        r.u(3);
        r.ue();
        r.ue();
        r.ue();
        r.u(3);
        return r.stop();
    }

    /** 从 from 起找下一个起始码（00 00 01），返回它后面那个字节的位置，没有返回 -1 */
    static int next(byte[] b, int from, int to) {
        for (int i = from; i + 3 < to; i++) if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) return i + 3;
        return -1;
    }
}
