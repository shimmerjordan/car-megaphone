package com.car.talk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 车辆状态多源只读融合（纯 Java，不碰 Android，可单独测试）。
 *
 * 设计原则：
 *  - 作者原有日志规则（CarLog）与手动识别结果在锁车、防盗、转向、车门等关键场景拥有最高优先级，绝不打乱毫秒级时序；
 *  - 平台适配 getData（AdpState）与 QNX CAN 按需信号（CanSignalState）用来：
 *      1) 补齐日志里完全没有的部位（四车窗 win*、天窗 roof、机盖 hood）与缺失的车门位；
 *      2) 在日志值缺失/过期时给车速、挡位、电源、门锁、电量等提供冗余后备；
 *      3) 给展示项（now 外的 WANT 项，如油量、外温、水温、总里程、手刹、大灯）提供真实读数；
 *      4) 给声浪跟随提供真实发动机转速（rpm）与真实油门踏板开度（gasPct）。
 *  - 所有数据源都有新鲜度窗口，过期一律返回 null / -1，不拿陈旧值冒充当前状态。
 */
final class VehicleFusion {
    private final CarFile file;
    private final AdpState adp;
    private final CanSignalState can;
    /** 展示名 → AdpRule（仅 show 非空项） */
    private final Map<String, CarFile.AdpRule> adpShows = new LinkedHashMap<String, CarFile.AdpRule>();
    private final Map<String, CarFile.FcanRule> canShows = new LinkedHashMap<String, CarFile.FcanRule>();

    VehicleFusion(CarFile file, AdpState adp, CanSignalState can) {
        this.file = file == null ? emptyFile() : file;
        this.adp = adp == null ? new AdpState(new ArrayList<CarFile.AdpRule>()) : adp;
        this.can = can == null ? new CanSignalState(new ArrayList<CarFile.FcanRule>()) : can;
        for (CarFile.AdpRule r : this.file.adp) if (r.show.length() > 0) adpShows.put(r.show, r);
        for (CarFile.FcanRule r : this.file.fcan) if (r.show.length() > 0) canShows.put(r.show, r);
    }

    private static CarFile emptyFile() {
        try { return CarFile.read("{\"format\":1,\"id\":\"stock\",\"name\":\"其他\"}"); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    // ---------------------------------------------------------------- 部位开合（「没关好」11 处）

    /**
     * 判断某一处在当前时刻的开合：
     *  @param logOpen 原有日志 CarLog 或用户手动识别已经给出的值（非 null 时优先信任）
     */
    Boolean openPart(String part, Boolean logOpen, long monoMs) {
        if (logOpen != null) return logOpen;
        Boolean a = adp.openPart(part, monoMs);
        if (a != null) return a;
        return can.openPart(part, monoMs);
    }

    /**
     * 把日志与 CAN/ADP 的开合合成开放位置列表（逻辑同 CarState.open(t)，但支持非日志源）：
     *  - 只要 door* 中至少一个能分辨（有日志/有映射/已识别），就不再把笼统的 door 塞进去（与原作者一致）；
     *  - 一个具体门位都读不到时，若总门警告 doorOpen 为 true 则补入 "door"。
     */
    List<String> openList(long monoMs, String[] parts, PartReader reader, Boolean logDoor) {
        List<String> l = new ArrayList<String>();
        boolean each = false;
        for (String k : parts) {
            Boolean v = reader.open(k);
            if (k.startsWith("door") && v != null) each = true;
            if (Boolean.TRUE.equals(v)) l.add(k);
        }
        if (!each && Boolean.TRUE.equals(logDoor)) l.add(0, "door");
        return l;
    }

    interface PartReader { Boolean open(String part); }

    /** 该部位是否有任一来路支持读取（用于 places() 的 is=open/shut/wait/'' 判定） */
    boolean supported(String part) {
        return file.has(part) || hasMappedPart(part);
    }

    private boolean hasMappedPart(String part) {
        for (CarFile.AdpRule r : file.adp) if (part.equals(r.what)) return true;
        for (CarFile.FcanRule r : file.fcan) if (part.equals(r.what)) return true;
        return false;
    }

    // ---------------------------------------------------------------- 行车信号（车速、转速、油门、刹车、电源、电量、门锁、挡位）

    /** 发动机转速：优先 QNX CAN 按需订阅，再 FdbusClient MCU 转速，再 AdapterSignals 缓存。 */
    int rpm(long monoMs, int fdbusMcuRpm, int adpCoreRpm) {
        int r = can.rpm(monoMs);
        if (r >= 0) return r;
        if (fdbusMcuRpm >= 0) return fdbusMcuRpm;
        return adpCoreRpm;
    }

    /** 油门开度 0～100：优先 CAN（新鲜度 1.5s 内最准），再 adp gas 规则，再 -1 表示读不到 */
    int gasPct(long monoMs) {
        int g = can.gasPct(monoMs);
        if (g >= 0) return g;
        return adp.gasPct(monoMs);
    }

    /** 车速（km/h）：优先日志实时车速，其次 CAN 车速，再次 AdapterSignals */
    float speedKmh(boolean logLiveFresh, float logKmh, long monoMs, float adpCoreKmh) {
        float c = can.speedKmh(monoMs);
        if (logLiveFresh && logKmh >= 0) return logKmh;
        if (c >= 0) return c;
        if (logKmh >= 0 && logLiveFresh) return logKmh;
        return adpCoreKmh;
    }

    /** 实测增压压力（表压 bar），未接入或失效返回 Double.NaN */
    double boostBar(long monoMs) { return can.boostBar(monoMs); }

    /** 从 adp 取电量（若日志还没读到过电量） */
    int batteryPct(long monoMs, int fallbackCoreBattery) {
        int b = adp.batteryPct(monoMs);
        if (b >= 0) return b;
        return fallbackCoreBattery;
    }

    /** 车门总开合（日志没有有效门开关时，用 adp 的 door 规则兜底） */
    Boolean door(Boolean logDoor, long monoMs) {
        if (logDoor != null) return logDoor;
        return adp.doorOpen(monoMs);
    }

    // ---------------------------------------------------------------- 展示项（now 之外的 WANT 项）

    /** 获取指定展示名的 {数值文本(不含单位), 单位}，CAN 展示优先于 adp 展示（物理直采更实时），都没有返回 null */
    String[] show(String name, long monoMs) {
        CarFile.FcanRule fc = canShows.get(name);
        if (fc != null) {
            String[] s = can.shown(fc, monoMs);
            if (s != null) return s;
        }
        CarFile.AdpRule ad = adpShows.get(name);
        if (ad != null) {
            String[] s = adp.shown(ad, monoMs);
            if (s != null) return s;
        }
        return null;
    }

    /**
     * 「车辆信号 → 现在」菜单的补充卡片（只放已验证读数；读不到的返回空列表不显示卡片）：
     * 返回每项 {标题, 当前值文字}，供 CarState.now() 追加。轮胎压以 bar 显示两位小数（国内车主习惯），温度以 ℃ 显示。
     */
    List<String[]> nowExtra(long monoMs, int rpmValue) {
        List<String[]> out = new ArrayList<String[]>();
        if (rpmValue >= 0) out.add(new String[]{"发动机转速", rpmValue + " rpm"});
        int gas = gasPct(monoMs);
        if (gas >= 0) out.add(new String[]{"油门踏板", gas + "%"});
        int plate = can.throttlePlatePct(monoMs);
        if (plate >= 0) out.add(new String[]{"节气门开度", plate + "%"});
        double tq = can.torqueNm(monoMs);
        if (tq > -900) {
            int ti = (int) Math.round(tq);
            out.add(new String[]{"发动机扭矩", ti + " N·m"});
        }
        addCard(out, "左前胎压", "胎压 左前", monoMs, 100.0, 2, " bar");
        addCard(out, "右前胎压", "胎压 右前", monoMs, 100.0, 2, " bar");
        addCard(out, "左后胎压", "胎压 左后", monoMs, 100.0, 2, " bar");
        addCard(out, "右后胎压", "胎压 右后", monoMs, 100.0, 2, " bar");
        addCard(out, "左前胎温", "胎温 左前", monoMs, 1.0, 0, " ℃");
        addCard(out, "右前胎温", "胎温 右前", monoMs, 1.0, 0, " ℃");
        addCard(out, "左后胎温", "胎温 左后", monoMs, 1.0, 0, " ℃");
        addCard(out, "右后胎温", "胎温 右后", monoMs, 1.0, 0, " ℃");
        addCard(out, "水温", "水温", monoMs, 1.0, 0, " ℃");
        addCard(out, "变速箱油温", "变速箱油温", monoMs, 1.0, 0, " ℃");
        addCard(out, "车外温度", "车外温度", monoMs, 1.0, 0, " ℃");
        addCard(out, "大气压力", "大气压力", monoMs, 1.0, 0, " hPa");
        addCard(out, "油量", "油量", monoMs, 1.0, 0, "%");
        addCard(out, "续航", "续航", monoMs, 1.0, 0, " km");
        addCard(out, "总里程", "总里程", monoMs, 1.0, 0, " km");
        addCard(out, "能耗", "平均能耗", monoMs, 1.0, 1, " L/100km");
        addCard(out, "驾驶模式", "驾驶模式", monoMs, 1.0, 0, "");
        addCard(out, "驻车制动", "驻车制动", monoMs, 1.0, 0, "");
        addCard(out, "大灯", "大灯", monoMs, 1.0, 0, "");
        addCard(out, "远光", "远光", monoMs, 1.0, 0, "");
        return out;
    }

    private void addCard(List<String[]> out, String showName, String cardTitle, long monoMs, double div, int digits, String unit) {
        String[] s = show(showName, monoMs);
        if (s == null || s[0] == null || s[0].length() == 0) return;
        double d;
        try { d = Double.parseDouble(s[0].trim()) / div; } catch (NumberFormatException e) { out.add(new String[]{cardTitle, s[0]}); return; }
        String num;
        if (digits <= 0) {
            num = Math.abs(d - Math.round(d)) < 0.05 ? String.valueOf(Math.round(d)) : java.math.BigDecimal.valueOf(d).setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }
        else num = java.math.BigDecimal.valueOf(d).setScale(digits, java.math.RoundingMode.HALF_UP).toPlainString();
        out.add(new String[]{cardTitle, num + unit});
    }

    /** 把一组展示项渲染成状态报告用的字符串列表 [{名字, 值+单位}]（供 CarState.parts() 去重合并） */
    List<String[]> extraShown(long monoMs) {
        List<String[]> out = new ArrayList<String[]>();
        for (Map.Entry<String, CarFile.FcanRule> e : canShows.entrySet()) {
            String[] s = can.shown(e.getValue(), monoMs);
            if (s != null) out.add(new String[]{e.getKey(), s[0] + (s[1].length() > 0 ? " " + s[1] : "")});
        }
        for (Map.Entry<String, CarFile.AdpRule> e : adpShows.entrySet()) {
            String[] s = adp.shown(e.getValue(), monoMs);
            if (s != null) {
                String line = s[1].length() > 0 ? s[0] + " " + s[1] : s[0];
                // 若 CAN 已展示同名项，不重复
                boolean dup = false;
                for (String[] row : out) if (row[0].equals(e.getKey())) { dup = true; break; }
                if (!dup) out.add(new String[]{e.getKey(), line});
            }
        }
        return out;
    }
}
