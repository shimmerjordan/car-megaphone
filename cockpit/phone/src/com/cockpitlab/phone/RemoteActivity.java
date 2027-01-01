package com.cockpitlab.phone;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.cockpitlab.core.net.CarClient;

/** 全屏看车机上的座舱工坊，点哪里车机就点哪里。 */
public final class RemoteActivity extends Activity {
    private Link link;
    private ImageView img;
    private TextView note;
    private volatile Thread puller;
    private final Object lock = new Object();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        link = App.of(this).link;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout f = new FrameLayout(this);
        Kit.full(f);
        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setContentDescription("车机上的座舱工坊界面");
        img.setOnTouchListener((v, e) -> { if (e.getActionMasked() == MotionEvent.ACTION_UP) tap(e.getX(), e.getY()); return true; });
        f.addView(img, new FrameLayout.LayoutParams(Kit.FULL, Kit.FULL));
        note = Kit.text(this, "正在取画面…", 15, Kit.SUB, false);
        f.addView(note, new FrameLayout.LayoutParams(Kit.WRAP, Kit.WRAP, Gravity.CENTER));
        setContentView(f);
    }

    @Override public void onWindowFocusChanged(boolean on) { super.onWindowFocusChanged(on); if (on) Kit.full(getWindow().getDecorView()); }

    /** 图是按比例居中放的，两边的黑边不算 */
    private void tap(float x, float y) {
        if (img.getDrawable() == null) return;
        float iw = img.getDrawable().getIntrinsicWidth(), ih = img.getDrawable().getIntrinsicHeight();
        float k = Math.min(img.getWidth() / iw, img.getHeight() / ih);
        float fx = (x - (img.getWidth() - iw * k) / 2) / (iw * k), fy = (y - (img.getHeight() - ih * k) / 2) / (ih * k);
        if (fx < 0 || fx > 1 || fy < 0 || fy > 1) return;
        link.act(null, "act", "tap", "x", fx, "y", fy);
        img.postDelayed(() -> { synchronized (lock) { lock.notifyAll(); } }, 60);
    }

    @Override protected void onStart() {
        super.onStart();
        Thread t = new Thread(this::pull, "remote");
        puller = t;
        t.setDaemon(true);
        t.start();
    }

    @Override protected void onStop() { super.onStop(); puller = null; }

    private void pull() {
        final Thread me = Thread.currentThread();
        int w = Math.min(1600, Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels));
        while (puller == me) {
            CarClient c = link.client;
            String bad = c == null ? "没有连上车机" : null;
            if (c != null) try {
                byte[] b = c.bytes("/api/shot?screen=center&w=" + w + "&type=jpg");
                final Bitmap m = BitmapFactory.decodeByteArray(b, 0, b.length);
                if (m != null) link.ui.post(() -> { if (puller == me) { img.setImageBitmap(m); Kit.show(note, false); } });
            } catch (java.io.IOException | RuntimeException e) { bad = Link.say(e); }
            final String s = bad;
            if (s != null) link.ui.post(() -> { if (puller == me) { note.setText(s); Kit.show(note, true); } });
            // 平时一秒三张；刚点过就马上再取
            synchronized (lock) { try { lock.wait(s == null ? 300 : 1500); } catch (InterruptedException e) { return; } }
        }
    }
}
