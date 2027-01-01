package com.gwm.app.hvac;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * 一块悬浮的空调画面。按“方向盘加热”就反过来，写一行日志，自检脚本看到了替车往 QNX 日志里报。
 * how 是毛病：rear 停在后排那一页；mute 按了没反应；finger 只认手指；name 按钮换了名字；stay 返回键关不掉
 */
public final class HvacService extends Service {
    private static boolean on;
    private String how = "";
    private FrameLayout panel;
    private boolean rear;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        NotificationManager m = getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("a", "a", NotificationManager.IMPORTANCE_MIN));
        startForeground(1, new Notification.Builder(this, "a").setSmallIcon(android.R.drawable.ic_menu_view).build());
        if (i != null && i.hasExtra("how")) { how = i.getStringExtra("how"); on = i.getBooleanExtra("on", on); hide(); }
        else if (panel == null) show(); else hide();
        return START_NOT_STICKY;
    }

    private void hide() {
        if (panel != null) getSystemService(WindowManager.class).removeView(panel);
        panel = null;
        Log.i("FakeHvac", "shown=0");
    }

    private void show() {
        rear = how.equals("rear");
        panel = new FrameLayout(this) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP && !how.equals("stay")) hide();
                return true;
            }
        };
        panel.setId(R.id.hvac_panel);
        panel.setClickable(true);
        panel.setBackgroundColor(Color.rgb(24, 30, 38));
        fill();
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(2736, 1080, 144, 0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        getSystemService(WindowManager.class).addView(panel, p);
        Log.i("FakeHvac", "shown=1");
    }

    private void fill() {
        panel.removeAllViews();
        put(R.id.ic_front_rear_controller, 289, 108, 300, 88, rear ? "后排" : "前排").setOnClickListener(v -> { rear = !rear; fill(); });
        put(R.id.driver_seat_comfort, 565, 918, 144, 144, "座椅").setOnClickListener(v -> Log.i("FakeHvac", "wrong=seat"));
        put(R.id.front_defrost, 741, 918, 144, 144, "除霜").setOnClickListener(v -> Log.i("FakeHvac", "wrong=defrost"));
        if (rear) return;
        TextView t = put(how.equals("name") ? R.id.btn_new_name : R.id.steel_heatView, 389, 918, 144, 144, "");
        t.setOnClickListener(v -> { if (!how.equals("finger")) press("click"); });
        if (how.equals("finger")) t.setOnTouchListener((v, e) -> { if (e.getAction() == MotionEvent.ACTION_UP) press("touch"); return true; });
        t.setBackgroundColor(on ? Color.rgb(230, 130, 40) : Color.rgb(60, 70, 80));
    }

    private void press(String by) {
        Log.i("FakeHvac", "press=" + by);
        if (how.equals("mute")) return;
        on = !on;
        Log.i("FakeHvac", "heat=" + (on ? 1 : 0));
        fill();
    }

    private TextView put(int id, int x, int y, int w, int h, String s) {
        TextView t = new TextView(this);
        t.setId(id);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundColor(Color.rgb(60, 70, 80));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.LEFT);
        p.leftMargin = x - 144;
        p.topMargin = y;
        panel.addView(t, p);
        return t;
    }
}
