package com.cockpitlab.props;

import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/** 左侧栏上打开空调的按钮，名字和位置照实车 */
public final class DockService extends Service {
    private FrameLayout bar;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        Note.on(this, 1);
        if (bar != null) return START_NOT_STICKY;
        bar = new FrameLayout(this);
        TextView t = new TextView(this);
        t.setId(R.id.gwm_fan_speed);
        t.setText("空调");
        t.setGravity(Gravity.CENTER);
        t.setTextColor(Color.WHITE);
        t.setBackgroundColor(Color.rgb(50, 60, 70));
        t.setOnClickListener(v -> startForegroundService(new Intent().setClassName("com.gwm.app.hvac", "com.gwm.app.hvac.HvacService")));
        FrameLayout.LayoutParams q = new FrameLayout.LayoutParams(144, 86);
        q.topMargin = 425;
        bar.addView(t, q);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(144, 1080, 0, 0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        getSystemService(WindowManager.class).addView(bar, p);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (bar != null) getSystemService(WindowManager.class).removeView(bar);
        super.onDestroy();
    }
}
