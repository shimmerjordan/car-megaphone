package com.car.talk;

/**
 * 声浪在车内、车外一起放时对齐用：车外要过半秒左右才响，车内的先存着，晚同样久再放，两边就是同时响。
 * 晚多少是边放边量的，量到的数一直在小幅地跳，所以取平均；差得多了才挪，挪的时候旧的收小、新的放大，听不出断。
 * 只做计算，不碰系统，可以单独测试。
 */
final class Later {
    /** 一毫秒多少个采样：48 千赫 */
    private static final int MS = 48, SIZE = 1 << 17, MASK = SIZE - 1;
    /** 最多晚这么多毫秒 */
    static final int MOST = 2000;
    /** 量够多少次才信；平均多少次；差了多少毫秒、一直差这么多次才挪 */
    private static final int SURE = 100, LONG = 200, OFF = 10;
    /** 挪一次，新旧一起放多久（采样） */
    private static final int JOIN = 120 * MS;

    private final float[] l = new float[SIZE], r = new float[SIZE];
    private long at;
    /** 现在晚多少、挪之前晚多少、旧的还要放多久（采样） */
    private int lag, was, left;
    private double mean;
    private int n, off;

    /** 又量了一次：要晚多少毫秒才对得齐。每小段来一次 */
    void aim(double ms) {
        mean += (Math.max(0, ms) - mean) / Math.min(++n, LONG);
        off = Math.abs(mean * MS - lag) > OFF * MS ? off + 1 : 0;
        if (left == 0 && off > (n == SURE ? 0 : 2 * LONG)) shift((int) Math.round(mean * MS));          // 后来再差的，等平均数走稳了一次挪到位
    }

    /** 车外不放了，车内的不用再等。没挪完就再来叫 */
    void live() {
        n = 0;
        if (lag > 0 && left == 0) shift(0);
    }

    private void shift(int to) {
        was = lag;
        lag = (int) Math.min(to, Math.min(at, (long) MOST * MS));          // 还没存够的先少挪一点
        left = JOIN;
        off = 0;
    }

    /** 晚着放，或者还没挪完 */
    boolean on() { return lag > 0 || left > 0; }
    /** 现在晚多少毫秒 */
    int ms() { return lag / MS; }

    /** 存进去 k 个采样，换成现在该放的 */
    void pass(float[] a, float[] b, int k) {
        for (int i = 0; i < k; i++, at++) {
            int p = (int) at & MASK, q = p - lag & MASK;
            l[p] = a[i];
            r[p] = b[i];
            a[i] = l[q];
            b[i] = r[q];
            if (left <= 0) continue;
            float f = (float) left-- / JOIN;
            int o = p - was & MASK;
            a[i] += (l[o] - a[i]) * f;
            b[i] += (r[o] - b[i]) * f;
        }
    }
}
