package com.car.talk;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.car.talk.link.Log;

/**
 * 开机后、换上新版后，在后台把悬浮球和场景音准备好，不打开界面。
 *
 * 场景音只要开着就会跟着开机启动，否则下车锁车那一下不会响；锁久了车机会断电，开门时才开机，
 * 解锁音要赶在人坐进来以前响，所以一刻也不等；配对过手机的也是，手机一连上就能用；打开了方向盘按键的，长按时要在；
 * 悬浮球要另外打开「开机自动显示」。
 * 有的车机会拦第三方软件自启，要在车机的「应用启动管理」里放行。
 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        String act = intent == null ? "" : String.valueOf(intent.getAction());
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(act);
        if (!boot && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(act)) return;
        Context app = ctx.getApplicationContext();
        Log.i("BootReceiver", boot ? "开机了" : "换上新版了");
        Log.did("软件", boot ? "车机开机了" : "换上新版了");
        if (boot ? Rescue.boot(app) : Rescue.away(app)) { Log.i("BootReceiver", "完全退出过，等人打开"); return; }
        /* 抢在前面登录车外：等服务起来再连，要多花好几秒，解锁音就晚了 */
        if (boot) CarState.ahead(app);
        TalkHost.get(app);          // 用过的安装包在这里清掉
        if (boot) TalkHost.link();
        /* 投仪表的不急，座舱自己会等车机稳定了再投 */
        CockpitLink.get(app).boot(boot, !boot);
        /* 有的系统每次重启都关掉 USB 调试，而方向盘键的「松开」要靠它 */
        AdbGuard.ensureAdbOn(app);
        if (!app.getSharedPreferences("cartalk", Context.MODE_PRIVATE).getBoolean("autostart", false)
                && !Scenes.get(app).anyOn() && !PhoneLink.known(app) && !VrKeyReceiver.isEnabled(app) && !CockpitLink.get(app).on()) return;
        try { app.startForegroundService(new Intent(app, FloatBallService.class).putExtra("boot", boot)); }
        catch (Exception e) { Log.w("BootReceiver", "开机启动失败: " + e); }
    }
}
