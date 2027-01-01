package com.cockpitlab.core.sig;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 信号总表。两条硬规矩：
 * 1. 过了保质期的值一律当作没有，屏幕上显示“--”，绝不让旧车速停在屏幕上。
 * 2. 演示数据和实车数据不能混用：同一时刻只收其中一种，切换时全部清空。
 */
public final class SignalStore {
    public static final String DEMO = "演示";

    public static final class Val {
        public final double num;
        public final String text;
        public final String src;
        public final int prio;
        public final long at;

        Val(double num, String text, String src, int prio, long at) {
            this.num = num;
            this.text = text;
            this.src = src;
            this.prio = prio;
            this.at = at;
        }
    }

    private final Map<Sig, Val> vals = new EnumMap<Sig, Val>(Sig.class);
    private boolean demo;
    private long rejected;

    public synchronized boolean isDemo() { return demo; }

    public synchronized void setDemo(boolean on) {
        if (demo == on) return;
        demo = on;
        vals.clear();
    }

    /** 收到一个数值。返回 false 表示没有采用。 */
    public boolean put(Sig s, double num, String src, int prio, long now) {
        return put(s, num, null, src, prio, now);
    }

    public boolean putText(Sig s, String text, String src, int prio, long now) {
        return put(s, Double.NaN, text, src, prio, now);
    }

    private synchronized boolean put(Sig s, double num, String text, String src, int prio, long now) {
        if (DEMO.equals(src) != demo) { rejected++; return false; }
        if (s.textual()) {
            if (text == null) return false;
            if (text.length() > 60) text = text.substring(0, 60);
        } else if (Double.isNaN(num) || num < s.min || num > s.max) {
            rejected++;
            return false;
        }
        Val old = vals.get(s);
        // 有更可靠的来源且它还新鲜时，低优先级的不能覆盖
        if (old != null && old.prio > prio && now - old.at <= s.maxAge) return false;
        // 日志积压时送来的是几秒前的值，不能盖掉现在的
        if (old != null && now < old.at - 500) return false;
        vals.put(s, new Val(num, text, src, prio, now));
        return true;
    }

    public synchronized void drop(Sig s) { vals.remove(s); }

    /** 只清掉某个来源的值，例如导航退出时。返回清掉了哪些 */
    public synchronized List<Sig> dropFrom(String src) {
        List<Sig> gone = new ArrayList<Sig>();
        for (Map.Entry<Sig, Val> e : vals.entrySet()) if (e.getValue().src.equals(src)) gone.add(e.getKey());
        for (Sig s : gone) vals.remove(s);
        return gone;
    }

    /** 新鲜的值；没有或过期返回 null */
    public synchronized Val get(Sig s, long now) {
        Val v = vals.get(s);
        if (v == null) return null;
        long age = now - v.at;
        return age > s.maxAge || age < -1000 ? null : v;
    }

    /** 不管过没过期，给“数据”页看最后一次的值 */
    public synchronized Val last(Sig s) { return vals.get(s); }

    public double num(Sig s, long now) {
        Val v = get(s, now);
        return v == null ? Double.NaN : v.num;
    }

    public String text(Sig s, long now) {
        Val v = get(s, now);
        return v == null ? null : v.text;
    }

    public synchronized long rejected() { return rejected; }

    /** TRUE=确定停着，FALSE=确定在走，null=判断不了 */
    public Boolean parked(long now) {
        double v = num(Sig.SPEED, now);
        String g = text(Sig.GEAR, now);
        if (!Double.isNaN(v) && v > 3) return Boolean.FALSE;
        if ("P".equals(g)) return Boolean.TRUE;
        if (!Double.isNaN(v) && v < 1 && g == null) return Boolean.TRUE;
        if (g != null) return Boolean.FALSE;
        return null;
    }
}
