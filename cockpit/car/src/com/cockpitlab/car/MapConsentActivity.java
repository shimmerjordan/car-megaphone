package com.cockpitlab.car;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.cockpitlab.core.Cockpit;

/**
 * 透明的一页：向系统要一次“截取屏幕”，拿到结果就关。
 * 有的车机把确认框开在别的任务里，框还没点就先回一个“取消”。遇到这种，等框关了再要一次。
 */
public final class MapConsentActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private long at;
    private int tries;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!App.of(this).running()) { finish(); return; }
        if (state == null) { ask(); return; }
        at = state.getLong("at");
        tries = state.getInt("tries");
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putLong("at", at);
        b.putInt("tries", tries);
    }

    private void ask() {
        MapCast cast = App.of(this).platform().cast;
        at = SystemClock.elapsedRealtime();
        tries++;
        try { startActivityForResult(cast.consent(), MapCast.ASK); }
        catch (RuntimeException e) { cast.failed(Cockpit.NO_MAP, e); finish(); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != MapCast.ASK) return;
        if (!App.of(this).running() || App.of(this).platform().cast.answer(result, data, SystemClock.elapsedRealtime() - at, tries)) { finish(); return; }
        h.postDelayed(again, 1500);
    }

    /** 系统的框关了，焦点才会回到这一页。等两分钟还没回来就算了 */
    private final Runnable again = new Runnable() {
        private int seen;
        @Override public void run() {
            if (isFinishing() || isDestroyed()) return;
            seen = hasWindowFocus() ? seen + 1 : 0;
            if (seen >= 2) { seen = 0; if (App.of(MapConsentActivity.this).running()) ask(); else finish(); }
            else if (SystemClock.elapsedRealtime() - at > 120000) finish();
            else h.postDelayed(this, 400);
        }
    };

    @Override protected void onDestroy() {
        super.onDestroy();
        h.removeCallbacksAndMessages(null);
    }
}
