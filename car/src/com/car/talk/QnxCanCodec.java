package com.car.talk;

/**
 * QNX fdbus_can_service（193.18.1.200:60006）只读信号广播的值字节定位。
 * 纯 Java、零分配定位（给偏移和长度），供 CanSignalClient 与离线测试共用。
 *
 * 实车实测广播 body 有两种常见包裹：
 * 1. 直接是 bytes 值：0x0A <len> <value...>（例如机盖 0A 01 01，转速 0A 02 21 48）；
 * 2. 包了一层带 id 的子消息：0x0A <innerLen> 08 <varint id> 12 <valLen> <value...>。
 * 这里只做 protobuf length-delimited 字段定位，不发送任何写帧。
 */
final class QnxCanCodec {
    private QnxCanCodec() { }

    /**
     * 定位 body[off .. off+len) 中真正的原始信号值字节。
     * 成功时把起点写进 span[0]、长度写进 span[1]（偏移相对于 off 所在数组下标，绝对坐标）并返回 true；
     * body 为空或越界返回 false。
     */
    static boolean findValueSpan(byte[] body, int off, int len, int[] span) {
        if (body == null || span == null || span.length < 2 || len <= 0 || off < 0 || off + len > body.length) return false;
        if (len >= 3 && (body[off] & 255) == 0x0a) {
            int b1 = body[off + 1] & 255;
            // 内嵌子消息（varint innerLen < 128 且以 field1 varint 0x08 开头）
            if (b1 < 128 && 2 + b1 <= len && (body[off + 2] & 255) == 0x08) {
                int p = off + 3;
                while (p < off + 2 + b1 && (body[p] & 0x80) != 0) p++;
                p++;
                if (p + 1 < off + len && (body[p] & 255) == 0x12) {
                    int vl = body[p + 1] & 255;
                    if (vl >= 0 && vl <= 128 && p + 2 + vl <= off + len) {
                        span[0] = p + 2;
                        span[1] = vl;
                        return true;
                    }
                }
            }
            // 外层直接 length-delimited bytes
            int vl = b1, p = off + 2;
            if ((b1 & 0x80) != 0 && off + 3 <= off + len) {
                vl = (b1 & 0x7f) | ((body[off + 2] & 0x7f) << 7);
                p = off + 3;
            }
            if (vl >= 0 && p + vl <= off + len) {
                span[0] = p;
                span[1] = vl;
                return true;
            }
        }
        // 兜底：整段 body 当原始字节
        span[0] = off;
        span[1] = len;
        return true;
    }

    /** 测试辅助：把一段值字节包成外层 0x0A 广播 body（<128 字节时） */
    static byte[] wrapBody(byte[] val) {
        byte[] v = val == null ? new byte[0] : val;
        byte[] body = new byte[v.length + 2];
        body[0] = 0x0a;
        body[1] = (byte) v.length;
        System.arraycopy(v, 0, body, 2, v.length);
        return body;
    }
}
