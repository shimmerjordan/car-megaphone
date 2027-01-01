package com.cockpitlab.car;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.cockpitlab.core.cam.Cams;
import com.cockpitlab.core.guard.Prefs;

import java.io.File;

/** 开机、换好新版以后：打开了“开机自动投屏”、转向小窗或者悬浮窗才启动，其余情况什么都不做。 */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent i) {
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(i.getAction());
        if (!boot && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) return;
        Prefs p = new Prefs(new File(ctx.getFilesDir(), "cockpit/settings.json"));
        if (p.bool("auto", true) && (p.raw("trust.cluster") != null || p.raw("trust.hud") != null)) App.of(ctx).wake(boot ? CockpitService.AUTO : CockpitService.SWAP);
        else if (Cams.wanted(p)) App.of(ctx).wake(null);
    }
}
