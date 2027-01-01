package com.cockpitlab.car;

import android.app.Presentation;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

/** 副屏上的透明窗口。样子都写在代码里，不用资源文件：自己换过新版以后，系统认得的资源还是装着的那一份。 */
final class Glass {
    static Presentation on(Context c, Display d) {
        Presentation p = new Presentation(c, d, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        Window w = p.getWindow();
        w.requestFeature(Window.FEATURE_NO_TITLE);
        w.setFormat(PixelFormat.TRANSLUCENT);
        // 不能给 null：那样会用回主题里的底色，整块屏都是黑的
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        p.setCancelable(false);
        return p;
    }

    /** 进出动画要等系统把窗口定好样子再去掉，早了会被主题里写的盖掉 */
    static void show(Presentation p) {
        p.getWindow().getDecorView();
        p.getWindow().setWindowAnimations(0);
        p.show();
    }

    private Glass() { }
}
