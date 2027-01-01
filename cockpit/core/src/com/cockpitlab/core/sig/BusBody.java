package com.cockpitlab.core.sig;

import java.util.Arrays;

/** 总线消息里的数怎么取。信号服务和原始报文各是一种写法；这里只管拆开，不管是什么意思 */
final class BusBody {
    private BusBody() { }

    interface Each {
        /** 一条报文。b 只在这次调用里有效 */
        void frame(int id, byte[] b, int off, int n);
        /** 用不上的，数一数写进报告：不带数据的短记录，说的可能是“这个报文停了、又来了”；别的通道来的 */
        void other(String what);
    }

    /** 原始报文，一条消息里可能有好几份：0a、长度，然后是通道、?、数据长度、?、编号三个字节、数据。返回认不认得出 */
    static boolean frames(byte[] b, int p, int end, Each to) {
        boolean any = false;
        while (p + 1 < end && b[p] == 0x0a) {
            int len = 0, s = 0;
            p++;
            do { len |= (b[p] & 127) << s; s += 7; } while (b[p++] < 0 && p < end && s < 21);
            if (p + len > end) return any;
            if (len == 6) { to.other("0x" + Integer.toHexString(id(b, p + 2)) + ":" + (b[p + 5] & 255)); any = true; }
            // 长得不像的跳过，后面的照样看
            else if (len > 7 && (b[p + 2] & 255) == len - 7) {
                // 别的通道是另一条线，同一个编号说的不是一回事
                if (b[p] == 0) to.frame(id(b, p + 4), b, p + 7, len - 7); else to.other("通道 " + b[p]);
                any = true;
            }
            p += len;
        }
        return any;
    }

    private static int id(byte[] b, int p) { return (b[p] & 255) << 16 | (b[p + 1] & 255) << 8 | b[p + 2] & 255; }

    /**
     * 信号服务的一条：0a、长度、数（大的在前）；或者 0a、长度，里面是 08 编号、12、长度、数。认不出返回 -1。
     * 数自己也可能是 08 打头，所以后一种要编号对得上、长度正好到头才算。
     */
    static long signal(byte[] b, int off, int len, int code) {
        if (len < 3 || b[off] != 0x0a) return -1;
        int p = off + 2, n = b[off + 1] & 255, end = p + n;
        if (n > len - 2) return -1;
        if (n > 4 && b[p] == 0x08) {
            long id = 0;
            int q = p + 1, s = 0;
            do { id |= (long) (b[q] & 127) << s; s += 7; } while (b[q++] < 0 && q < end && s < 35);
            if (id == code && q + 2 < end && b[q] == 0x12 && (b[q + 1] & 255) == end - q - 2) return big(b, q + 2, end);
        }
        return big(b, p, end);
    }

    private static long big(byte[] b, int p, int end) {
        if (end - p < 1 || end - p > 7) return -1;
        long v = 0;
        for (; p < end; p++) v = v << 8 | b[p] & 255;
        return v;
    }

    // ------------------------------------------------------------ 留样子

    /** 从 p 起连着几个大写字母和数字。六个以上的可能是车架号 */
    private static int text(byte[] b, int p, int end) {
        int k = p;
        while (k < end && (b[k] >= '0' && b[k] <= '9' || b[k] >= 'A' && b[k] <= 'Z')) k++;
        return k - p;
    }

    private static final int LONG = 6;

    /** 可能是车架号的，换成 * */
    static void hide(byte[] b) {
        for (int i = 0, k; i < b.length; i += Math.max(k, 1)) { k = text(b, i, b.length); if (k >= LONG) Arrays.fill(b, i, i + k, (byte) '*'); }
    }

    /** 写成十六进制，可能是车架号的写 ** */
    static String hex(byte[] b, int off, int len) {
        StringBuilder s = new StringBuilder();
        for (int i = off, end = off + len; i < end; ) {
            int k = text(b, i, end);
            for (int to = i + Math.max(k, 1); i < to; i++) if (k >= LONG) s.append("**"); else s.append(Character.forDigit(b[i] >> 4 & 15, 16)).append(Character.forDigit(b[i] & 15, 16));
        }
        return s.toString();
    }
}
