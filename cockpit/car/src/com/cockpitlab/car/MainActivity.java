package com.cockpitlab.car;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebView;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.droid.Self;

/** 中控界面。平时是网页画的中控页；“采集和调试”由核心自己画，这里只转交画布和触摸。 */
public final class MainActivity extends Activity {
    private Cockpit c;
    private CenterPage page;
    private volatile CenterView tools;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 底色只铺这一层：整屏多铺一遍，显卡就多画一遍
        getWindow().setBackgroundDrawable(new ColorDrawable(0xFF0F1215));
        fit();
        App.of(this).wake(null);
    }

    /** 接上现在这一套核心。服务可能在后台自己退出过，所以每次回来都看一眼 */
    private void fit() {
        Cockpit now = App.of(this).cockpit();
        if (now == c) return;
        c = now;
        if (page != null) page.end();
        page = null;
        tools = null;
        tools(WebView.getCurrentWebViewPackage() == null);
    }

    /** 在中控页和“采集和调试”之间换 */
    void tools(boolean on) {
        if (on ? tools != null : page != null && page.getParent() != null || WebView.getCurrentWebViewPackage() == null) return;
        if (on) {
            if (tools == null) tools = new CenterView(this, c);
            boolean web = WebView.getCurrentWebViewPackage() != null;
            c.ui.inside(web ? () -> tools(false) : null, !web || App.of(this).platform().draw().equals("old"));
            if (page != null) page.show(false);
            setContentView(tools);
        } else {
            if (page == null) page = new CenterPage(this, c);
            tools = null;
            setContentView(page);
            page.show(true);
        }
    }

    /** 屏上是网页中控页 */
    boolean onPage() { return tools == null; }

    /** 手机上点了中控画面，和手指点的一样 */
    void tap(float fx, float fy) {
        View v = getWindow().getDecorView();
        final long t = SystemClock.uptimeMillis();
        final float x = fx * v.getWidth(), y = fy * v.getHeight();
        touch(t, MotionEvent.ACTION_DOWN, x, y);
        v.postDelayed(() -> touch(t, MotionEvent.ACTION_UP, x, y), 50);
    }

    private void touch(long down, int what, float x, float y) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), what, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        dispatchTouchEvent(e);
        e.recycle();
    }

    @Override protected void onStart() {
        super.onStart();
        fit();
        App.of(this).wake(null);
        App.of(this).platform().activity = this;
        App.of(this).platform().updates().look(false);
        if (App.of(this).running()) c.onForeground();
        // 正在采集：直接打开采集页，让车上的人看见到哪一步了
        if (tools == null && c.cap.busy()) { c.ui.go("capture"); tools(true); }
        if (tools != null) tools.invalidate(); else page.show(true);
    }

    @Override protected void onStop() {
        super.onStop();
        if (page != null) page.show(false);
        AndroidPlatform p = App.of(this).platform();
        if (p != null && p.activity == this) p.activity = null;
        if (!isChangingConfigurations() && App.of(this).running()) App.of(this).cockpit().onBackground();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (page != null) page.end();
        page = null;
        if (isFinishing() && App.of(this).running()) App.of(this).cockpit().onBackground();
    }

    @Override public void onBackPressed() {
        if (tools != null && c.ui.whole() && !c.ui.page().equals("project")) { c.ui.go("project"); tools.invalidate(); }
        else if (tools != null && WebView.getCurrentWebViewPackage() != null) tools(false);
        else {
            c.onBackground();
            moveTaskToBack(true);
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (!App.of(this).running()) return;
        if ((code == CenterPage.PHOTO || code == CenterPage.WRAP) && page != null) page.picked(result, data, code == CenterPage.WRAP);
        else if (code == CenterPage.MEDIA && page != null) page.pickedMedia(result, data);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        // 结果是空的，说明弹窗被打断了，没有真的回答
        if (App.of(this).running()) App.of(this).sources().permission(code, r.length > 0);
    }

    private static final class CenterView extends View {
        private final AGfx g = new AGfx();
        final Cockpit c;
        private boolean drawn;

        CenterView(Context ctx, Cockpit c) { super(ctx); this.c = c; }

        @Override protected void onDraw(Canvas canvas) {
            c.ui.draw(g.on(canvas), getWidth(), getHeight());
            if (!drawn) { drawn = true; Self.shown(getContext()); }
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
