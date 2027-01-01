package com.car.talk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台适配服务 getData 只读键值的映射状态（纯 Java，不碰 Android，可单独测试）。
 * 只保存最近一次 getData 返回的字符串与读取时刻，按 {@link CarFile.AdpRule} 解释成部位开合、踏板或展示数值。
 * 数据过期（长时间没读到或读取异常）返回 null，绝不拿陈旧值冒充当前状态。
 */
final class AdpState {
    private final List<CarFile.AdpRule> rules;
    /** key → {原始字符串, 读取单调毫秒} */
    private final Map<String, Object[]> raw = new LinkedHashMap<String, Object[]>();

    AdpState(List<CarFile.AdpRule> rules) {
        this.rules = rules == null ? new ArrayList<CarFile.AdpRule>() : new ArrayList<CarFile.AdpRule>(rules);
    }

    synchronized void put(String key, String value, long monoMs) {
        if (key == null || value == null) return;
        raw.put(key, new Object[]{value, monoMs});
    }

    boolean isEmpty() { return rules.isEmpty(); }

    List<CarFile.AdpRule> rules() { return rules; }

    /** 某条规则当前是否有效新鲜：过期上限取 max(3倍轮询周期, 6000ms)，上限 30s */
    private String validRaw(CarFile.AdpRule r, long monoMs) {
        Object[] o;
        synchronized (this) { o = raw.get(r.key); }
        if (o == null) return null;
        long dt = monoMs - (Long) o[1];
        long ttl = Math.max(r.periodMs * 3L, 6000L);
        if (ttl > 30000L) ttl = 30000L;
        if (dt < 0 || dt > ttl) return null;
        return (String) o[0];
    }

    /** 提取某规则当前的有效字符串（已按 index/范围过滤），不新鲜返回 null */
    String extract(CarFile.AdpRule r, long monoMs) {
        String raw = validRaw(r, monoMs);
        return raw == null ? null : r.extract(raw);
    }

    /** 布尔类规则判定（与 Sig.set 的开关/玻璃规则一致） */
    Boolean boolOf(CarFile.AdpRule r, long monoMs) {
        String tok = extract(r, monoMs);
        if (tok == null) return null;
        if (inSpec(r.on, tok)) return Boolean.TRUE;
        if (inSpec(r.off, tok)) return Boolean.FALSE;
        if (Topic.glass(r.what)) return Boolean.TRUE;   // 车窗/天窗不是全关（off）就算开着
        return null;
    }

    /** 部位（doorfl / winfl / roof ...）从适配映射读到的开合状态；多条规则按配置顺序取首个有效值 */
    Boolean openPart(String part, long monoMs) {
        for (CarFile.AdpRule r : rules) {
            if (part.equals(r.what)) {
                Boolean b = boolOf(r, monoMs);
                if (b != null) return b;
            }
        }
        return null;
    }

    /** 车门总开合（若 adp 声明了 what="door"） */
    Boolean doorOpen(long monoMs) { return openPart("door", monoMs); }

    /** 展示项：返回 {显示文本, 单位}（labels 命中时单位省略），不新鲜返回 null */
    String[] shown(CarFile.AdpRule r, long monoMs) {
        String tok = extract(r, monoMs);
        if (tok == null) return null;
        String label = r.labelOf(tok);
        if (label != null) return new String[]{label, ""};
        return new String[]{CarFile.neat(tok, 1), r.unit};
    }

    /** 首个 what="battery" 的电量百分比（0~100），不新鲜返回 -1 */
    int batteryPct(long monoMs) {
        for (CarFile.AdpRule r : rules) {
            if (!"battery".equals(r.what)) continue;
            String tok = extract(r, monoMs);
            if (tok == null) continue;
            double v = CarFile.value(tok);
            if (v >= 0 && v <= 100.5) return (int) Math.round(Math.min(100, v));
        }
        return -1;
    }

    /** 油门百分比（live="gas"），不新鲜返回 -1 */
    int gasPct(long monoMs) {
        for (CarFile.AdpRule r : rules) {
            if (!"gas".equals(r.live)) continue;
            String tok = extract(r, monoMs);
            if (tok == null) continue;
            double v = CarFile.value(tok);
            if (v >= 0 && v <= 100.5) return (int) Math.round(Math.min(100, v));
        }
        return -1;
    }

    private static boolean inSpec(String spec, String tok) {
        return CarFile.matchesSpec(spec, tok);
    }
}
