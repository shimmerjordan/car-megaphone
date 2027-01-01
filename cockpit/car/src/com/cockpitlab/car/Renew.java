package com.cockpitlab.car;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.up.Release;
import com.cockpitlab.droid.Self;

import java.io.File;

/** 车机应用更新自己。新版从网上下载，或者由手机传来。 */
final class Renew extends Self {
    private final AndroidPlatform p;
    private final Cockpit c;

    Renew(App app, AndroidPlatform p, Cockpit c) {
        super(app);
        this.p = p;
        this.c = c;
    }

    @Override public String app() { return "car"; }
    @Override public String recall(String k) { return c.prefs.str("up." + k, ""); }
    @Override public void keep(String k, String v) { c.prefs.set("up." + k, v.isEmpty() ? null : v); }
    @Override public String hold() {
        // 在更新自己的线程上，等得起
        c.rouse();
        return c.holdUpdate();
    }
    @Override public void log(String s, boolean bad) { if (bad) c.box.warn("更新", s); else c.box.info("更新", s); }

    @Override public String use(final File f, Release r, CarClient.Progress pr) throws Exception {
        if (fits(f) == null) return c.onUi(() -> p.installer(f), 25);
        swap(f, r);
        c.box.step("更新", "从 " + version() + " 换到 " + r.version + "，重新启动");
        try {
            c.onUi(() -> { c.handOver(); return null; }, 25);
            // 副屏要刷干净再走，不然最后一帧会留在上面
            for (int i = 0; i < 60 && !c.onUi(p::quiet); i++) Thread.sleep(50);
        } catch (Exception e) { log("收画面没成：" + e, true); }
        relaunch(p.activity != null);
        return "";
    }
}
