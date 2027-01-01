package com.car.talk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * QNX fdbus_can_service 按需订阅信号的值状态与映射（纯 Java，不碰 Android，可单独测试）。
 * 只处理 {@link CarFile#fcan} 里明确列出的信号 ID；值字节按无符号大端乘以系数、加偏移后解释。
 *
 * 电源分层：非安防类信号（keepOff=false）在车辆断电休眠（awake=false）时不对外提供读数，
 * 避免拿熄火前最后的心跳转速/油门去触发行车逻辑；安防类信号（keepOff=true）只要流还在更新就可用。
 */
final class CanSignalState {
    private final CarFile.FcanRule[] rules;
    /** 信号 ID → 该信号在 rules 中的下标列表（同一信号可映射多个用途，例如既做数值又展示） */
    private final Map<Integer, int[]> byId = new HashMap<Integer, int[]>();
    private final byte[][] lastBytes;
    private final double[] lastVal;
    private final long[] lastRxMono;
    private final boolean[] valid;
    private volatile boolean awake = true;
    /** 值变化通知（由外部回调，节流由外部做） */
    interface Sink { void onCanSignalChange(); }
    private volatile Sink sink;
    private volatile long rxTotal;
    private volatile long rxMatched;

    CanSignalState(List<CarFile.FcanRule> list) {
        rules = list.toArray(new CarFile.FcanRule[0]);
        lastBytes = new byte[rules.length][];
        lastVal = new double[rules.length];
        lastRxMono = new long[rules.length];
        valid = new boolean[rules.length];
        Map<Integer, List<Integer>> tmp = new HashMap<Integer, List<Integer>>();
        for (int i = 0; i < rules.length; i++) {
            Integer id = rules[i].id;
            List<Integer> l = tmp.get(id);
            if (l == null) { l = new ArrayList<Integer>(); tmp.put(id, l); }
            l.add(i);
        }
        for (Map.Entry<Integer, List<Integer>> e : tmp.entrySet()) {
            List<Integer> l = e.getValue();
            int[] a = new int[l.size()];
            for (int i = 0; i < l.size(); i++) a[i] = l.get(i);
            byId.put(e.getKey(), a);
        }
    }

    void setSink(Sink s) { sink = s; }
    void setAwake(boolean on) { awake = on; }
    boolean isAwake() { return awake; }
    long rxTotal() { return rxTotal; }
    long rxMatched() { return rxMatched; }
    int signalCount() { return byId.size(); }
    boolean isEmpty() { return rules.length == 0; }

    List<Integer> ids() {
        List<Integer> out = new ArrayList<Integer>();
        for (CarFile.FcanRule r : rules) out.add(r.id);
        return out;
    }

    boolean hasKeepOffRule() {
        for (CarFile.FcanRule r : rules) if (r.keepOff) return true;
        return false;
    }

    /** 本次连接前清空，断线重连后重新收基线（清状态由外部在重连前调 clearValues） */
    synchronized void clearValues() {
        for (int i = 0; i < rules.length; i++) { valid[i] = false; lastBytes[i] = null; lastRxMono[i] = 0; }
    }

    /**
     * 收到一条 MT_BROADCAST：code 是信号 ID，body 为广播载荷。
     * @param monoMs 单调时钟毫秒（SystemClock.elapsedRealtime() 或 System.nanoTime()/1e6）
     * @return 这次广播是否对应已订阅信号且值发生了变化（供外部判断要不要通知 UI/状态机）
     */
    boolean onBroadcast(int code, byte[] body, long monoMs) {
        rxTotal++;
        int[] slots = byId.get(code);
        if (slots == null) return false;
        rxMatched++;
        int[] span = new int[2];
        if (!QnxCanCodec.findValueSpan(body, 0, body == null ? 0 : body.length, span)) return false;
        int off = span[0], len = span[1];
        boolean notifyState = false, anyChanged = false;
        synchronized (this) {
            for (int slot : slots) {
                byte[] prev = lastBytes[slot];
                boolean same = prev != null && prev.length == len;
                if (same) {
                    for (int k = 0; k < len; k++) if (prev[k] != body[off + k]) { same = false; break; }
                }
                // 每次收到都刷新“还在流”的时间（CAN 周期帧值不变也在广播），值变了才更新数值和字节缓存
                lastRxMono[slot] = monoMs;
                valid[slot] = true;
                if (!same) {
                    byte[] copy = new byte[len];
                    System.arraycopy(body, off, copy, 0, len);
                    lastBytes[slot] = copy;
                    lastVal[slot] = physicalOfBytes(rules[slot], copy);
                    anyChanged = true;
                    // 只有部位开合/开关状态变化才通知状态机重算；纯转速/油门数值由声浪音频线程直接读取缓存，避免频繁重算全表
                    if (rules[slot].what.length() > 0 && !"rpm".equals(rules[slot].what)) notifyState = true;
                }
            }
        }
        // 重要：监听器回调必须在 synchronized 块外执行，避免与 CarState 锁形成 AB-BA 死锁
        if (notifyState) {
            Sink s = sink;
            if (s != null) s.onCanSignalChange();
        }
        return anyChanged;
    }

    private static double physicalOfBytes(CarFile.FcanRule r, byte[] b) {
        long raw = CarFile.unsignedBe(b);
        if (raw < 0) return Double.NaN;
        return raw * r.scale + r.offset;
    }

    private volatile boolean online;

    void setOnline(boolean on) { online = on; }

    private boolean usable(int slot, long monoMs) {
        CarFile.FcanRule r = rules[slot];
        if (!valid[slot] || Double.isNaN(lastVal[slot])) return false;
        if (!online) return false;                       // 连接未建立或断线：没有初始快照，一律无效
        if (!r.keepOff && !awake) return false;          // 断电过渡后非安防信号不再使用
        if (r.staleMs > 0) {                             // 显式要求心跳时限的信号才按窗口判新鲜度
            long dt = monoMs - lastRxMono[slot];
            if (dt < 0 || dt > r.staleMs) return false;
        }
        return true;
    }

    /** 取某信号当前新鲜物理值，过期或断电不可用返回 null */
    synchronized Double number(CarFile.FcanRule r, long monoMs) {
        for (int i = 0; i < rules.length; i++) {
            if (rules[i] == r && usable(i, monoMs)) return lastVal[i];
        }
        return null;
    }

    /** 开关/档位类：把物理值按规则 on/off 解释成布尔；认不出的值返回 null（保持未知，不乱判） */
    Boolean boolOf(CarFile.FcanRule r, long monoMs) {
        Double v = number(r, monoMs);
        if (v == null) return null;
        String tok = r.token(v);
        if (tok == null) return null;
        if (matches(r.on, tok)) return Boolean.TRUE;
        if (matches(r.off, tok)) return Boolean.FALSE;
        if (Topic.glass(r.what)) return Boolean.TRUE;
        return null;
    }

    /** 某个部位（如 hood）若配置了 CAN 映射，读它的开合；没配置或数据不新鲜返回 null */
    Boolean openPart(String part, long monoMs) {
        for (int i = 0; i < rules.length; i++) {
            if (part.equals(rules[i].what)) {
                Boolean b = boolOf(rules[i], monoMs);
                if (b != null) return b;
            }
        }
        return null;
    }

    /** 展示项：返回 {数值字符串, 单位} 或 null（供状态报告 WANT 补全用） */
    String[] shown(CarFile.FcanRule r, long monoMs) {
        if ("节气门开度".equals(r.show)) {
            int p = throttlePlatePct(monoMs);
            return p >= 0 ? new String[]{String.valueOf(p), r.unit} : null;
        }
        Double v = number(r, monoMs);
        if (v == null) return null;
        return new String[]{r.token(v), r.unit};
    }

    /** 第一个 live="speed" 的车速信号（km/h），不新鲜返回 -1 */
    float speedKmh(long monoMs) { return speedKmh(monoMs, Long.MAX_VALUE); }

    /** 指定最大陈旧度 maxAgeMs 以内的车速（声浪与安全判断传 1200ms，普通显示传默认 staleMs） */
    synchronized float speedKmh(long monoMs, long maxAgeMs) {
        for (int i = 0; i < rules.length; i++) {
            if ("speed".equals(rules[i].live) && usable(i, monoMs)) {
                if (rules[i].staleMs == 0 || monoMs - lastRxMono[i] <= maxAgeMs) return (float) lastVal[i];
            }
        }
        return -1f;
    }

    /** 第一个 live="gas" 的油门百分比（0～100），不新鲜返回 -1 */
    int gasPct(long monoMs) {
        for (int i = 0; i < rules.length; i++) {
            if ("gas".equals(rules[i].live) && usable(i, monoMs)) return percent(lastVal[i]);
        }
        return -1;
    }

    /** 增压压力（表压 bar）：读取配置中 show="增压压力" 的信号值；不新鲜返回 Double.NaN */
    double boostBar(long monoMs) {
        for (int i = 0; i < rules.length; i++) {
            if ("增压压力".equals(rules[i].show) && usable(i, monoMs)) return lastVal[i];
        }
        return Double.NaN;
    }

    /** 节气门开度百分比（show="节气门开度"，物理值 = 原始值 × scale 为 0~100%；0xFF 无效值剔除），不可用返回 -1 */
    int throttlePlatePct(long monoMs) {
        for (int i = 0; i < rules.length; i++) {
            if ("节气门开度".equals(rules[i].show) && usable(i, monoMs)) {
                return percent(lastVal[i]);
            }
        }
        return -1;
    }

    /** 曲轴扭矩 N·m（show="发动机扭矩"），不可用返回 -999 */
    double torqueNm(long monoMs) {
        for (int i = 0; i < rules.length; i++) {
            if ("发动机扭矩".equals(rules[i].show) && usable(i, monoMs)) return lastVal[i];
        }
        return -999;
    }

    /** 第一个 live="brake" 的刹车开关（0 松开、1 踩下），不新鲜或未连上返回 -1 */
    int brakeSwitch(long monoMs) {
        for (int i = 0; i < rules.length; i++) {
            if ("brake".equals(rules[i].live) && usable(i, monoMs)) {
                double v = lastVal[i];
                if (v == 0) return 0;
                if (v == 1) return 1;
            }
        }
        return -1;
    }

    /** 第一个 what="rpm" 的发动机转速（rpm），不新鲜返回 -1 */
    int rpm(long monoMs) {
        for (int i = 0; i < rules.length; i++) {
            if ("rpm".equals(rules[i].what) && usable(i, monoMs)) {
                int n = (int) Math.round(lastVal[i]);
                return n >= 0 && n <= 8000 ? n : -1;
            }
        }
        return -1;
    }

    private static int percent(double v) {
        // 原厂 8 位百分比信号系数 0.3937：raw 254 换算为 99.9998%（满量程 100%），raw 255 (0xFF) 为 100.3935% 属 SNA 无效值
        if (v < 0 || v > 100.05 || Double.isNaN(v)) return -1;
        return (int) Math.round(Math.min(100, v));
    }

    private static boolean matches(String spec, String tok) {
        return CarFile.matchesSpec(spec, tok);
    }

}
