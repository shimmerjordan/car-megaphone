package com.cockpitlab.core.theme;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 原厂 HUD 现在显示什么：全部，还是只在中间显示车速和限速。后一种我们能用的地方大得多。
 * 判断只在这里做，结果是设置里的 hudMid，页面都看它。
 *
 * 实车 2026-12-29：HUD 设置里的辅助驾驶显示和导航显示都关掉，日志里的 Framework 是 1，开着一个就是 0。
 */
public final class OemHud {
    /** 原厂那组字占的框，中心和宽高，HUD 屏上的坐标。默认值照 2027-01-01 的实拍；那时停着，三位数的宽度是推算的，所以还能调。范围和 factory.js 里一样 */
    private static final List<String> BOX = Arrays.asList("hudBoxX", "hudBoxY", "hudBoxW", "hudBoxH");
    private static final int[] MIN = {190, 70, 80, 60}, MAX = {290, 175, 180, 150};
    /** 框在 HUD 上最多画这么久，忘了关也会自己收掉 */
    private static final long AIM_MS = 2 * 60 * 1000;

    private long aimEnd;
    private boolean mid, aim;

    /** 收一项改动，写进 set。不归这里管的返回 false */
    public synchronized boolean take(Map<String, Object> set, String k, Object v, long up) {
        int i = BOX.indexOf(k);
        if (k.equals("hudAim")) aimEnd = Boolean.TRUE.equals(v) ? up + AIM_MS : 0;
        else if (i < 0 && !k.equals("hudOem")) return false;
        else if (v == null) set.remove(k);
        else if (i < 0) { if ("auto".equals(v) || "all".equals(v) || "mid".equals(v)) set.put(k, v); }
        else if (v instanceof Number) set.put(k, Math.max(MIN[i], Math.min(MAX[i], (int) Math.round(((Number) v).doubleValue()))));
        return true;
    }

    /** 把 hudMid、hudAim 算好放进设置。framework 是最后一次读到的，没读到过是 null */
    public synchronized void fill(Map<String, Object> set, Object framework, long up) {
        set.put("hudMid", mid(set, framework));
        set.put("hudAim", up < aimEnd);
    }

    /** 一秒问一次：上面两项和上一秒比变了没有 */
    public synchronized boolean turned(Map<String, Object> set, Object framework, long up) {
        boolean m = mid(set, framework), a = up < aimEnd, r = m != mid || a != aim;
        mid = m;
        aim = a;
        return r;
    }

    /** 手机读不到 Framework，用连着车时抄下来的 hudMid；车上没有存过它，就是 false */
    private static boolean mid(Map<String, Object> set, Object framework) {
        Object how = set.get("hudOem");
        if ("mid".equals(how) || "all".equals(how)) return "mid".equals(how);
        return framework instanceof Number ? ((Number) framework).intValue() == 1 : Boolean.TRUE.equals(set.get("hudMid"));
    }
}
