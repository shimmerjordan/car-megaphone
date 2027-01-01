package com.car.talk;

import android.content.Context;
import android.os.SystemClock;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 座舱页面里的摄像头画面，垫在网页下面；网页在那几块地方是透明的。
 * 画面由座舱的进程直接画到这几块 Surface 上，一个字节都不经过主进程。只在界面线程上用。
 */
final class EyeLayer extends FrameLayout {
    private static final int MOST = 4;
    private final CockpitLink link;
    private final Map<String, Eye> eyes = new HashMap<String, Eye>();

    EyeLayer(Context c, CockpitLink link) {
        super(c);
        this.link = link;
    }

    /** 网页要哪几格：[{slot, seat, view, x, y, w, h}]，单位是这个窗口里的像素。空的是都不要 */
    void set(JSONArray want) {
        Set<String> keep = new HashSet<String>();
        for (int i = 0; i < want.length() && keep.size() < MOST; i++) {
            JSONObject o = want.optJSONObject(i);
            if (o == null || o.optString("slot").isEmpty() || o.optInt("w") < 16 || o.optInt("h") < 16) continue;
            String slot = o.optString("slot");
            keep.add(slot);
            Eye e = eyes.get(slot);
            if (e == null) {
                eyes.put(slot, e = new Eye(getContext(), slot));
                addView(e, new LayoutParams(1, 1));
            }
            e.put(o);
        }
        for (String s : new HashSet<String>(eyes.keySet())) if (!keep.contains(s)) removeView(eyes.remove(s));
    }

    void clear() { set(new JSONArray()); }

    /** 那一格的画布画不上去了（显卡重置过、画的那个线程卡死过），换一块新的。这边早就没有这一格了，就告诉那边别画了 */
    void anew(String slot) { Eye e = eyes.get(slot); if (e != null) e.anew(); else link.eye(slot, "", "", null, 0, 0); }

    /** 座舱重新起来了，那边不记得这几格，再说一遍 */
    void again() { for (Eye e : eyes.values()) e.tell(); }

    /** 现在有哪几格 */
    Set<String> slots() { return new HashSet<String>(eyes.keySet()); }

    private final class Eye extends SurfaceView implements SurfaceHolder.Callback {
        private final String slot;
        private String seat = "", view = "";
        private int w, h;
        private boolean ready;
        private long newAt = -60000;

        Eye(Context c, String slot) {
            super(c);
            this.slot = slot;
            getHolder().addCallback(this);
        }

        void put(JSONObject o) {
            LayoutParams p = (LayoutParams) getLayoutParams();
            int x = o.optInt("x"), y = o.optInt("y"), a = o.optInt("w"), b = o.optInt("h");
            if (p.leftMargin != x || p.topMargin != y || p.width != a || p.height != b) {
                p.leftMargin = x;
                p.topMargin = y;
                p.width = a;
                p.height = b;
                setLayoutParams(p);
            }
            String s = o.optString("seat"), v = o.optString("view");
            if (s.equals(seat) && v.equals(view)) return;
            seat = s;
            view = v;
            tell();
        }

        /** 藏一下再露出来，系统就会换一块新的画布。换得太勤也没用，隔五秒 */
        void anew() {
            long now = SystemClock.uptimeMillis();
            if (now - newAt < 5000) return;
            newAt = now;
            setVisibility(GONE);
            post(new Runnable() { @Override public void run() { setVisibility(VISIBLE); } });
        }

        void tell() { if (ready) link.eye(slot, seat, view, getHolder().getSurface(), w, h); }

        @Override public void surfaceCreated(SurfaceHolder s) { }
        @Override public void surfaceChanged(SurfaceHolder s, int format, int a, int b) { ready = true; w = a; h = b; tell(); }
        /** 先让那边别再画了。它画到没了的 Surface 上也只是画不成 */
        @Override public void surfaceDestroyed(SurfaceHolder s) { ready = false; link.eye(slot, seat, view, null, 0, 0); }
    }
}
