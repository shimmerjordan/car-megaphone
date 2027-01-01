package com.cockpitlab.car;

import android.graphics.SurfaceTexture;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;
import android.widget.FrameLayout;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 网页画面里的摄像头。网页说哪几块地方要哪一边的，就在网页底下铺几块画布，交给主进程去画；网页自己把那几块留成透明的。
 *
 * 没有画面时画布是全透明的。主进程那边卡住了，这里过一会儿也会把它藏起来：停住的画面会骗人。
 */
final class CamSlots {
    interface Door {
        /** 请主进程往 s 里画。s 是 null 就只先热着，等会儿打开得快 */
        void put(String slot, String seat, String view, Surface s, int w, int h);
        void drop(String slot);
        /** 告诉网页。空的就是有画面 */
        void say(String slot, String text);
    }

    private static final int MOST = 4;
    /** 画布这么久没动就藏起来；换过一次画布，隔这么久才再换 */
    private static final long STILL_MS = 1200, ANEW_MS = 5000;

    private final FrameLayout root;
    /** 网页有几个点宽 */
    private final int width;
    private final Door door;
    private final Map<String, Place> places = new LinkedHashMap<String, Place>();

    CamSlots(FrameLayout root, int width, Door door) {
        this.root = root;
        this.width = width;
        this.door = door;
    }

    /**
     * 现在一共要哪几块，不在里面的就收掉，空的就是都不要。每块：slot 名字、seat 哪一边、x、y、w、h（网页的点），
     * 可以有 opacity、feather、sides、z（见 ZoneLayer）和 view（raw、flat、back）。w 或 h 是 0 的不显示，只先热着。
     */
    void show(String json) {
        List<Object> a;
        try { a = json == null || json.isEmpty() ? new ArrayList<Object>() : Json.arr(Json.parse(json)); } catch (Json.ParseError e) { return; }
        Map<String, Place> old = new LinkedHashMap<String, Place>(places);
        places.clear();
        float k = root.getWidth() / (float) width;
        for (Object o : a) {
            Map<String, Object> m = Json.obj(o);
            String slot = Json.str(m, "slot", "");
            if (slot.isEmpty() || slot.length() > 24 || places.containsKey(slot)) continue;
            if (places.size() == MOST) { door.say(slot, "一次最多放 " + MOST + " 块摄像头"); continue; }
            Place p = new Place(slot, m, k), was = old.get(slot);
            if (p.same(was)) { old.remove(slot); p = was; } else { if (was != null) old.remove(slot).close(); p.open(); }
            p.move(m, k);
            places.put(slot, p);
        }
        for (Place p : old.values()) p.close();
        // 网页每说一次，每一块都答一次：上次答的它可能已经忘了
        for (Place p : places.values()) { p.said = null; p.tell(); }
        root.removeCallbacks(look);
        root.post(look);
    }

    /** 主进程说的：这一块为什么没有画面，空的就是有 */
    void said(String slot, String why) {
        Place p = places.get(slot);
        if (p == null || why.equals(CamPane.ANEW) && p.anew()) return;
        p.why = why;
        p.tell();
    }

    void close() {
        root.removeCallbacks(look);
        for (Place p : places.values()) p.close();
        places.clear();
    }

    private final Runnable look = new Runnable() {
        @Override public void run() {
            boolean any = false;
            for (Place p : places.values()) if (p.layer != null) { any = true; p.check(); }
            if (any) root.postDelayed(this, 500);
        }
    };

    private final class Place implements TextureView.SurfaceTextureListener {
        private final String slot, seat, view;
        private final int w, h;
        ZoneLayer layer;
        private TextureView tex;
        private Surface s;
        /** 主进程说的：为什么没有画面，空的就是有，null 是还没说过 */
        String why;
        private String said;
        /** 画布最近动过 */
        private boolean on;
        private long last, newAt;
        /** 上次摆在哪，见 move */
        private Map<String, Object> at;
        private float scale;

        Place(String slot, Map<String, Object> m, float k) {
            this.slot = slot;
            seat = Json.str(m, "seat", "");
            view = Json.str(m, "view", "");
            int a = size(m, "w", k, root.getWidth()), b = size(m, "h", k, root.getHeight());
            w = a < 16 || b < 16 ? 0 : a;
            h = w == 0 ? 0 : b;
        }

        /** HUD 的画面能整个放大，一块可以比屏大一些 */
        private int size(Map<String, Object> m, String key, float k, int most) { return Math.min(most * 2, Math.round((float) Json.num(m, key, 0) * k)); }

        boolean same(Place p) { return p != null && seat.equals(p.seat) && view.equals(p.view) && w == p.w && h == p.h; }

        void open() {
            if (w == 0) { door.put(slot, seat, view, null, 0, 0); return; }
            layer = new ZoneLayer(root.getContext());
            tex = new TextureView(root.getContext());
            tex.setOpaque(false);
            tex.setSurfaceTextureListener(this);
            layer.addView(tex, new FrameLayout.LayoutParams(-1, -1));
            why = "";
        }

        /** 主进程画不上去了，多半是坏掉的那一套还占着这块画布：原地换一块新的。刚换过就先不换 */
        boolean anew() {
            long now = SystemClock.uptimeMillis();
            if (layer == null || now - newAt < ANEW_MS) return false;
            newAt = now;
            close();
            on = false;
            last = 0;
            open();
            move(at, scale);
            tell();
            return true;
        }

        void move(Map<String, Object> m, float k) {
            if (layer == null) return;
            at = m;
            scale = k;
            layer.look((float) Json.num(m, "opacity", 100), (float) Json.num(m, "feather", 0), Json.str(m, "sides", ""));
            ZoneLayer.put(root, layer, (int) Json.num(m, "z", 0), Math.round((float) Json.num(m, "x", 0) * k), Math.round((float) Json.num(m, "y", 0) * k), w, h);
        }

        void close() {
            if (layer == null) door.drop(slot); else root.removeView(layer);
        }

        void tell() {
            String t = layer == null || !why.isEmpty() || on ? why : last > 0 ? "画面停了" : "正在打开";
            if (t != null && !t.equals(said)) door.say(slot, said = t);
        }

        void check() {
            if (!on || SystemClock.uptimeMillis() - last < STILL_MS) return;
            on = false;
            tex.setAlpha(0);
            tell();
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int vw, int vh) {
            t.setDefaultBufferSize(w, h);
            door.put(slot, seat, view, s = new Surface(t), w, h);
        }

        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int vw, int vh) { t.setDefaultBufferSize(w, h); }

        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
            door.drop(slot);
            if (s != null) s.release();
            s = null;
            return true;
        }

        @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {
            last = SystemClock.uptimeMillis();
            if (on) return;
            on = true;
            tex.setAlpha(1);
            tell();
        }
    }
}
