package com.cockpitlab.car;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;

import com.cockpitlab.core.Cockpit;

/** “采集和调试”：核心自己画的那几页，这里只转交画布和触摸。平时用不到，从鸣野的座舱设置里点进来。 */
public final class ToolsActivity extends Activity {
    private Cockpit c;
    private CenterView view;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 底色只铺这一层：整屏多铺一遍，显卡就多画一遍
        getWindow().setBackgroundDrawable(new ColorDrawable(0xFF0F1215));
        fit();
    }

    /** 接上现在这一套核心。服务可能在后台自己退出过，所以每次回来都看一眼 */
    private void fit() {
        CockpitService.wake(this, null);
        Cockpit now = App.of(this).cockpit();
        if (now == c) return;
        c = now;
        c.ui.inside(this::finish, false);
        setContentView(view = new CenterView(this, c));
    }

    @Override protected void onStart() {
        super.onStart();
        fit();
        App.of(this).platform().activity = this;
        c.onForeground();
        // 正在采集：直接打开采集页，让车上的人看见到哪一步了
        if (c.cap.busy()) c.ui.go("capture");
        view.invalidate();
    }

    @Override protected void onStop() {
        super.onStop();
        AndroidPlatform p = App.of(this).platform();
        if (p != null && p.activity == this) p.activity = null;
        if (!isChangingConfigurations() && App.of(this).running()) App.of(this).cockpit().onBackground();
    }

    @Override public void onBackPressed() {
        if (c.ui.whole() && !c.ui.page().equals("project")) { c.ui.go("project"); view.invalidate(); } else finish();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        // 结果是空的，说明弹窗被打断了，没有真的回答
        if (App.of(this).running()) App.of(this).sources().permission(code, r.length > 0);
    }

    private static final class CenterView extends View {
        private final AGfx g = new AGfx();
        final Cockpit c;

        CenterView(Context ctx, Cockpit c) { super(ctx); this.c = c; }

        @Override protected void onDraw(Canvas canvas) {
            c.ui.draw(g.on(canvas), getWidth(), getHeight());
            // 采集时屏幕别自己灭
            if (getKeepScreenOn() != c.cap.busy()) setKeepScreenOn(c.cap.busy());
            long wait = c.ui.idle();
            if (wait <= 16) postInvalidateOnAnimation(); else postInvalidateDelayed(wait);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            int t = a == MotionEvent.ACTION_DOWN ? 0 : a == MotionEvent.ACTION_MOVE ? 1 : a == MotionEvent.ACTION_UP ? 2 : a == MotionEvent.ACTION_CANCEL ? 3 : -1;
            if (t < 0) return false;
            c.ui.touch(t, e.getX(), e.getY());
            invalidate();
            return true;
        }
    }
}
