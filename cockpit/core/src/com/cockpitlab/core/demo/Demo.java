package com.cockpitlab.core.demo;

import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.sig.SignalStore;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** 演示数据。只在演示模式里用，屏幕上会一直带“演示数据”标记。 */
public final class Demo {
    public static final String[] IDS = {"city", "highway", "trail", "manual"};
    public static final String[] NAMES = {"城市", "高速", "越野", "手动"};

    private final SignalStore store;
    private String scene = "city";
    private long t0;
    private final Map<Sig, Object> manual = new EnumMap<Sig, Object>(Sig.class);
    private final Set<Sig> cut = EnumSet.noneOf(Sig.class);

    public Demo(SignalStore store) { this.store = store; }

    public synchronized String scene() { return scene; }

    public synchronized boolean scene(String id, long now) {
        for (String s : IDS) if (s.equals(id)) {
            if (id.equals("manual") && !scene.equals(id)) hold(now);
            scene = id;
            t0 = now;
            return true;
        }
        return false;
    }

    /** 切到手动时，眼下的值全部接过来定住，之后改哪个动哪个 */
    private void hold(long now) {
        manual.clear();
        for (Sig s : Sig.values()) {
            SignalStore.Val v = store.get(s, now);
            if (v != null && v.src.equals(SignalStore.DEMO)) manual.put(s, s.textual() ? v.text : (Object) v.num);
        }
    }

    /** 手动改一个值。还在别的场景就先切到手动 */
    public synchronized void manual(Sig s, Object v, long now) {
        if (!scene.equals("manual")) scene("manual", now);
        if (v == null) manual.remove(s); else manual.put(s, v);
    }

    /** 模拟某个信号断流，用来检查过期处理 */
    public synchronized void cut(Sig s, boolean on) { if (on) cut.add(s); else cut.remove(s); }

    public synchronized void step(long now) {
        if (!store.isDemo()) return;
        if (t0 == 0 || t0 > now) t0 = now;
        double t = (now - t0) / 1000.0;
        if (scene.equals("manual")) {
            for (Map.Entry<Sig, Object> e : manual.entrySet()) raw(e.getKey(), e.getValue(), now);
            return;
        }
        boolean hw = scene.equals("highway"), tr = scene.equals("trail");
        double v = hw ? 104 + 12 * Math.sin(t / 9) + 3 * Math.sin(t / 2.3)
                : tr ? Math.max(0, 11 + 8 * Math.sin(t / 5) + 2 * Math.sin(t * 1.3))
                : Math.max(0, 34 * Math.sin(t / 7) + 26);
        boolean stop = v < 0.8;
        n(Sig.SPEED, v, now);
        x(Sig.GEAR, "D", now);
        n(Sig.POWER, hw ? 38 + 26 * Math.sin(t / 3) : stop ? 1.2 : 55 * Math.cos(t / 7) + 9, now);
        n(Sig.OUTPUT, hw ? 13 + 9 * Math.sin(t / 3) : stop ? 0 : 24 * Math.cos(t / 7) + 3, now);
        n(Sig.RPM, stop ? 0 : 1350 + v * 14, now);
        n(Sig.SOC, 68 - (t / 90) % 40, now);
        n(Sig.FUEL, 54 - (t / 200) % 30, now);
        n(Sig.RANGE, 612 - (t / 20) % 300, now);
        n(Sig.COOLANT, 88, now);
        n(Sig.OUT_TEMP, tr ? -6 : 4, now);
        n(Sig.ODO, 18236 + t / 60, now);
        n(Sig.PITCH, tr ? 16 * Math.sin(t / 4) + 3 * Math.sin(t * 1.7) : 1.6 * Math.sin(t / 6), now);
        n(Sig.ROLL, tr ? 13 * Math.sin(t / 3.1 + 1) + 2 * Math.sin(t * 2.1) : 1.2 * Math.sin(t / 5), now);
        n(Sig.HEADING, ((tr ? 40 + t * 3 : 312 + 18 * Math.sin(t / 12)) % 360 + 360) % 360, now);
        n(Sig.ALTITUDE, tr ? 2860 + 40 * Math.sin(t / 11) : 46, now);
        n(Sig.SATS, 17, now);
        if (!tr) {
            double leg = hw ? 3200 : 640, left = leg - (t * v / 3.6) % leg;
            int k = (int) ((t * v / 3.6) / leg);
            int[] icons = hw ? new int[]{5, 9, 14, 4} : new int[]{2, 3, 9, 8, 11, 15};
            String[] roads = hw ? new String[]{"京藏高速 G6 出口", "居庸关隧道", "康庄收费站", "延庆方向"}
                    : new String[]{"中关村大街", "知春路", "北四环西路", "学院路", "五道口环岛", "目的地"};
            n(Sig.NAV_ICON, icons[k % icons.length], now);
            n(Sig.NAV_DIST, left, now);
            x(Sig.NAV_ROAD, roads[k % roads.length], now);
            n(Sig.NAV_LEFT_M, hw ? 46200 : 5300, now);
            n(Sig.LIMIT, hw ? 120 : 60, now);
        }
        x(Sig.TITLE, tr ? "平凡之路" : "夜空中最亮的星", now);
        x(Sig.ARTIST, tr ? "朴树" : "逃跑计划", now);
    }

    private void raw(Sig s, Object v, long now) {
        if (v instanceof Number) n(s, ((Number) v).doubleValue(), now);
        else x(s, String.valueOf(v), now);
    }

    private void n(Sig s, double v, long now) { if (!cut.contains(s)) store.put(s, v, SignalStore.DEMO, 1, now); }
    private void x(Sig s, String v, long now) { if (!cut.contains(s)) store.putText(s, v, SignalStore.DEMO, 1, now); }
}
