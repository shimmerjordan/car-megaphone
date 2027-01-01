package com.cockpitlab.core.sig;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;

import java.util.Map;

/**
 * 方向盘加热：替人在车机屏幕上打开空调、按“方向盘加热”，再从车上的日志看它是不是真的变了。
 *
 * 只按屏幕上看得见的按钮，和人用手指按一样，不碰车厂的服务。车没有报上来新的状态，就不说成了。
 */
public final class SteerHeat {
    private static final String TAG = "方向盘加热";
    /** 日志里报上来的：加热开没开；空调有没有发出要求。都是变了才报一次 */
    private static final String HEAT = "steerHeat", ASKED = "steerHeatReq";
    /** 按下以后，实车 0.2 秒内就报新状态 */
    private static final long ANSWER = 3500, AGAIN = 700, QUIET = 6000;

    private final Cockpit c;
    private volatile boolean busy, ok = true;
    private volatile String msg = "";

    public SteerHeat(Cockpit c) { this.c = c; }

    /** 正在替人按，还要看日志里的反应 */
    public boolean busy() { return busy; }

    private boolean linked() { return !c.sig.isDemo() && c.live.link() > 0 && c.pf.up() - c.live.link() < QUIET; }

    /** 现在开没开。日志没连着，或者连上以后还没见过它变，就是 null */
    public Boolean now() {
        Object v = c.live.get(HEAT);
        return v instanceof Number && linked() ? ((Number) v).doubleValue() > 0.5 : null;
    }

    public Map<String, Object> state() {
        return Json.map("on", now(), "linked", linked(), "service", c.pf.steerHeatReady(), "busy", busy, "ok", ok, "msg", msg);
    }

    private Map<String, Object> done(boolean good, String s) {
        ok = good;
        msg = s;
        return Json.map("ok", good, "msg", s, "steerHeat", state());
    }

    private Guard.Refused no(String why, String s) {
        done(false, s);
        return new Guard.Refused(why, s);
    }

    public Map<String, Object> set(final boolean want, String who) throws Guard.Refused {
        if (busy) throw new Guard.Refused("busy", "上一次还没做完，等几秒");
        if (!linked()) throw no("link", "实车数据没连上，看不到车停没停好");
        if (!c.heatingParked()) throw no("moving", "先停好车，挂 P 挡");
        if (c.cap.busy()) throw no("busy", "正在采集，采完再开");
        if (is(want)) return done(true, want ? "本来就开着" : "本来就关着");
        if (!c.pf.steerHeatReady()) {
            throw no("a11y", c.pf.steerHeatOpenSettings() ? "先在车机上打开“座舱工坊”的无障碍，设置页已经替你打开" : "先到车机的系统设置里，打开“座舱工坊”的无障碍");
        }
        busy = true;
        c.box.step(TAG, who + (want ? "：打开" : "：关掉"));
        Thread t = new Thread(new Runnable() { @Override public void run() { work(want); } }, "steer-heat");
        t.setDaemon(true);
        t.start();
        return done(true, want ? "正在打开" : "正在关掉");
    }

    private boolean is(boolean want) {
        Boolean b = now();
        return b != null && b == want;
    }

    private void work(boolean want) {
        String why;
        try { why = press(want); }
        catch (RuntimeException e) {
            c.box.crash(TAG, e);
            why = "出错了，没有做完";
        }
        String left = null;
        try { left = c.pf.steerHeatFinish(); }
        catch (RuntimeException e) { c.box.crash(TAG, e); }
        final String s = (why == null ? want ? "已打开" : "已关掉" : why) + (left == null ? "" : "。" + left);
        done(why == null, s);
        busy = false;
        if (why == null) c.box.step(TAG, s); else c.box.warn(TAG, s);
        c.ui.toast(TAG + "：" + s);
    }

    /** 按到变成想要的样子为止。成了返回 null，不然是原因 */
    private String press(boolean want) {
        boolean finger = false, turned = false;
        while (!is(want)) {
            // 刚上车时日志里还没有它，不知道开没开。先按一下看它报什么，正好按反了就再按一下
            Boolean was = now();
            long at = c.live.at(HEAT), asked = c.live.at(ASKED);
            String why = c.pf.steerHeatPress(finger);
            if (why != null) return why;
            Boolean b = answer(want, was, at);
            if (b == null) {
                if (!linked()) return "按过了，但实车数据断了，不知道成没成";
                if (c.live.at(ASKED) != asked) return "空调收到了，加热没有变。启动车辆后再试";
                if (finger) return "按过了，车没有反应。在车上看一眼空调";
                // 有的按钮不认这种按法，换成像手指那样点一下
                finger = true;
            } else if (!b) {
                if (turned) return "按了两下，还是" + (want ? "关着" : "开着") + "。在车上看一眼空调";
                turned = true;
                rest(AGAIN);
            }
        }
        return null;
    }

    /** 等车报新的状态：是不是想要的那样。没等到返回 null */
    private Boolean answer(boolean want, Boolean was, long at) {
        for (long to = c.pf.up() + ANSWER; c.pf.up() < to; rest(60)) {
            if (is(want)) return true;
            if (was == null && now() != null && c.live.at(HEAT) != at) return false;
        }
        return null;
    }

    private static void rest(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    public Map<String, Object> settings() {
        return c.pf.steerHeatOpenSettings() ? done(true, "已在车机上打开无障碍设置") : done(false, "这台车机没有无障碍设置页");
    }

    /** 把现在看得见的空调按钮记进日志，找不到按钮时查原因用 */
    public Map<String, Object> dump() { return done(true, c.pf.steerHeatDump()); }
}
