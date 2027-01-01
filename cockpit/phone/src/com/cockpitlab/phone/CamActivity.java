package com.cockpitlab.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.cockpitlab.core.cam.Cams;
import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 摄像头的大图。环视四路都开着：一张大的，别的排在旁边，点哪张哪张变大，不用重新打开。
 * 别的车机上每看一路就要多编码一路，所以只开大的那一张，用下面的名字换。
 */
public final class CamActivity extends Activity implements Link.Watcher {
    private static final String[] VIEWS = {Eyes.Look.RAW, Eyes.Look.FLAT, Eyes.Look.BACK}, SAY = {"原样", "平视", "后视"};

    private Link link;
    private Wall wall;
    private LinearLayout bar, picks, tools;
    private HorizontalScrollView left;
    private String cam = "", drawn = "", picked = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 竖着拿也能看
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
        link = App.of(this).link;
        cam = b != null ? b.getString("cam", "") : getIntent().getStringExtra("cam");
        if (cam == null) cam = "";
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        wall = new Wall(this);
        Kit.full(wall);

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xB3000000);
        bar.setPadding(Kit.dp(12), Kit.dp(8), Kit.dp(12), Kit.dp(8));
        left = new HorizontalScrollView(this);
        left.setHorizontalScrollBarEnabled(false);
        left.addView(picks = Kit.row(this));
        tools = Kit.row(this);
        tool("位置", v -> seat());
        tool("转 90°", v -> look("turn", (look().turn + 90) % 360));
        tool("左右翻", v -> look("flip", !look().flip));
        tool("关闭", v -> finish());
        bar.addView(left);
        bar.addView(tools);
        wall.addView(bar);
        setContentView(wall);
    }

    @Override public void onWindowFocusChanged(boolean on) { super.onWindowFocusChanged(on); if (on) Kit.full(getWindow().getDecorView()); }

    private void tool(String s, View.OnClickListener go) {
        TextView t = Kit.flat(this, s, go);
        t.setTextColor(Kit.INK);
        tools.addView(t);
    }

    /**
     * 横着拿：小的在右边排一列，几个按钮盖在大图下边，点一下大图收起来。
     * 竖着拿：大图在上，小的排在它下面，按钮在最下面，一直都在。
     */
    private final class Wall extends ViewGroup {
        final List<CamView> all = new ArrayList<>();
        CamView big;
        /** 按钮条现在是照哪种拿法排的 */
        private Boolean wide;

        Wall(Context c) { super(c); setBackgroundColor(0xFF000000); }

        private Rect at(CamView v, int w, int h) {
            int n = all.size() - 1, gap = Kit.dp(6), i = 0;
            for (CamView x : all) { if (x == v) break; if (x != big) i++; }
            if (w > h) {
                if (n < 1) return new Rect(0, 0, w, h);
                int sh = Math.min(w * 3 / 16, (h - gap * (n - 1)) / n), sw = sh * 4 / 3;
                return v == big ? new Rect(0, 0, w - sw - gap, h) : new Rect(w - sw, i * (sh + gap), w, i * (sh + gap) + sh);
            }
            int bh = w * 3 / 4, sw = n < 1 ? 0 : (w - gap * (n - 1)) / n, sh = sw * 3 / 4, top = Math.max(0, (h - bar.getMeasuredHeight() - bh - gap - sh) / 2);
            return v == big ? new Rect(0, top, w, top + bh) : new Rect(i * (sw + gap), top + bh + gap, i * (sw + gap) + sw, top + bh + gap + sh);
        }

        private int exactly(int v) { return MeasureSpec.makeMeasureSpec(v, MeasureSpec.EXACTLY); }

        @Override protected void onMeasure(int mw, int mh) {
            int w = MeasureSpec.getSize(mw), h = MeasureSpec.getSize(mh);
            if (wide == null || wide != w > h) {
                wide = w > h;
                bar.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
                left.setLayoutParams(wide ? Kit.share(0) : Kit.at(Kit.WRAP, Kit.WRAP, 0, 0, 0, 0, 6));
                Kit.show(bar, true);
            }
            bar.measure(exactly(wide && big != null ? at(big, w, h).width() : w), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST));
            for (CamView v : all) { Rect r = at(v, w, h); v.measure(exactly(r.width()), exactly(r.height())); }
            setMeasuredDimension(w, h);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l, h = b - t;
            for (CamView v : all) { Rect q = at(v, w, h); v.layout(q.left, q.top, q.right, q.bottom); }
            bar.layout(0, h - bar.getMeasuredHeight(), bar.getMeasuredWidth(), h);
        }

        void set(int n) {
            for (CamView v : all) { v.stop(); removeView(v); }
            all.clear();
            for (int i = 0; i < n; i++) {
                final CamView v = new CamView(CamActivity.this, link, 1280);
                v.setOnClickListener(x -> tap(v));
                all.add(v);
                addView(v, i);
            }
        }
    }

    private void tap(CamView v) {
        if (v != wall.big) { cam = v.cam(); changed(); }
        else if (!v.again() && wall.getWidth() > wall.getHeight()) Kit.show(bar, bar.getVisibility() != View.VISIBLE);
    }

    private Map<String, Object> now() {
        for (Map<String, Object> m : CamPage.cams(link)) if (Json.str(m, "id", "").equals(cam)) return m;
        return Json.map();
    }

    private Eyes.Look look() { return Eyes.Look.of(Json.obj(now().get("look"))); }

    private void look(String k, Object v) { link.act(null, "act", "camLook", "id", cam, "look", Json.map(k, v)); }

    private void seat() {
        String[] w = new String[Cams.NAMES.length + 1];
        int at = w.length - 1;
        for (int i = 0; i < Cams.NAMES.length; i++) {
            w[i] = Cams.NAMES[i];
            if (Json.str(now(), "seat", "").equals(Cams.SEATS[i])) at = i;
        }
        w[w.length - 1] = "都不是";
        new AlertDialog.Builder(this).setTitle("这一路是哪边的？").setSingleChoiceItems(w, at, (d, i) -> {
            d.dismiss();
            link.act(null, "act", "camSeat", "id", cam, "seat", i < Cams.SEATS.length ? Cams.SEATS[i] : "");
        }).setNegativeButton("取消", null).show();
    }

    @Override public void changed() {
        List<Map<String, Object>> l = CamPage.cams(link);
        if (l.isEmpty()) return;
        boolean here = false, ring = CamPage.ring(link);
        for (Map<String, Object> m : l) here |= Json.str(m, "id", "").equals(cam);
        if (!here) cam = Json.str(l.get(0), "id", "");
        int n = ring ? l.size() : 1;
        // 换成了另一种摄像头，或者路数变了
        String k = ring + " " + n;
        if (!k.equals(drawn)) { drawn = k; wall.set(n); }
        for (int i = 0; i < n; i++) {
            CamView v = wall.all.get(i);
            Map<String, Object> m = ring ? l.get(i) : now();
            v.of(m);
            if (Json.str(m, "id", "").equals(cam) && wall.big != v) { wall.big = v; wall.requestLayout(); }
            if (shown) v.start();
        }
        if (ring) views(); else names(l);
    }

    /** 环视的：怎么看 */
    private void views() {
        String seat = Json.str(now(), "seat", ""), v = look().view, k = seat + v;
        if (k.equals(picked)) return;
        picked = k;
        picks.removeAllViews();
        // 后视只有左右两路有
        for (int i = 0; i < (seat.equals("left") || seat.equals("right") ? 3 : 2); i++) { final String s = VIEWS[i]; pick(SAY[i], s.equals(v), x -> look("view", s)); }
    }

    /** 别的：看哪一路 */
    private void names(List<Map<String, Object>> l) {
        StringBuilder k = new StringBuilder(cam);
        for (Map<String, Object> m : l) k.append('|').append(Json.str(m, "id", "")).append(Json.str(m, "name", ""));
        if (k.toString().equals(picked)) return;
        picked = k.toString();
        picks.removeAllViews();
        for (Map<String, Object> m : l) { final String id = Json.str(m, "id", ""); pick(Json.str(m, "name", ""), id.equals(cam), v -> { cam = id; changed(); }); }
    }

    private void pick(String s, boolean on, View.OnClickListener go) {
        TextView t = Kit.text(this, s, 16, Kit.SUB, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Kit.dp(44));
        t.setPadding(Kit.dp(18), 0, Kit.dp(18), 0);
        Kit.chip(t, on);
        t.setOnClickListener(go);
        picks.addView(t, Kit.at(Kit.WRAP, Kit.WRAP, 0, picks.getChildCount() == 0 ? 0 : 8, 0, 0, 0));
    }

    private boolean shown;

    @Override protected void onStart() {
        super.onStart();
        shown = true;
        link.visible(true);
        link.watch(this);
    }

    @Override protected void onStop() {
        super.onStop();
        shown = false;
        for (CamView v : wall.all) v.stop();
        link.unwatch(this);
        link.visible(false);
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putString("cam", cam); }
}
