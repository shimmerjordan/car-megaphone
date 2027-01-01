package com.cockpitlab.phone;

import android.content.Intent;
import android.content.res.Configuration;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.cockpitlab.core.cam.Cams;
import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 车上的摄像头：几路一起看，点一路看大图。转向小窗和悬浮窗也在这里开关。 */
final class CamPage extends Page {
    private final List<Tile> tiles = new ArrayList<>();
    private final List<Group> groups = new ArrayList<>();
    private LinearLayout grid, set;
    private Group around;
    private TextView why, tip, go, need;
    private String drawn = "";
    /** 点了开关、车机还没回话的这一会儿先按点的显示 */
    private String wishKey = "";
    private Object wish;
    private long until;

    CamPage(MainActivity a) { super(a); }

    @Override String title() { return "摄像头"; }

    /** 车机报来的几路，前后左右排在前面 */
    static List<Map<String, Object>> cams(Link link) {
        List<Map<String, Object>> out = new ArrayList<>(), rest = new ArrayList<>();
        List<Object> l = Json.arr(Json.obj(link.state.get("cams")).get("list"));
        for (String s : Cams.SEATS) for (Object o : l) if (Json.str(Json.obj(o), "seat", "").equals(s)) out.add(Json.obj(o));
        for (Object o : l) if (Json.str(Json.obj(o), "seat", "").isEmpty()) rest.add(Json.obj(o));
        out.addAll(rest);
        return out;
    }

    /** 是不是环视的那四路 */
    static boolean ring(Link link) { return Json.bool(Json.obj(Json.obj(link.state.get("cams")).get("ring")), "on", false); }

    private final class Tile {
        final CamView view = new CamView(a, link, 480);
        final FrameLayout box = new FrameLayout(a) {
            @Override protected void onMeasure(int w, int h) { super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(Math.round(View.MeasureSpec.getSize(w) * .75f), View.MeasureSpec.EXACTLY)); }
        };

        Tile() {
            box.addView(view, new FrameLayout.LayoutParams(Kit.FULL, Kit.FULL));
            view.setOnClickListener(v -> a.startActivity(new Intent(a, CamActivity.class).putExtra("cam", view.cam())));
        }
    }

    /** 一排选项，选中的那个就是现在的样子 */
    private final class Group {
        final String key;
        final Object[] values;
        final TextView[] chips;
        final LinearLayout row;

        Group(String key, String name, Object... kv) {
            this.key = key;
            LinearLayout r = row = Kit.row(a);
            TextView t = Kit.text(a, name, 15, Kit.SUB, false);
            r.addView(t, Kit.at(92, Kit.WRAP, 0, 0, 0, 0, 0));
            values = new Object[kv.length / 2];
            chips = new TextView[values.length];
            for (int i = 0; i < values.length; i++) {
                final Object v = kv[i * 2];
                values[i] = v;
                TextView c = chips[i] = Kit.text(a, String.valueOf(kv[i * 2 + 1]), 15, Kit.SUB, true);
                c.setGravity(Gravity.CENTER);
                c.setMinHeight(Kit.dp(44));
                c.setContentDescription(name + "：" + kv[i * 2 + 1]);
                Kit.chip(c, false);
                c.setOnClickListener(x -> send(Group.this.key, v));
                r.addView(c, Kit.share(i == 0 ? 0 : 6));
            }
            set.addView(r, Kit.wide(8));
            groups.add(this);
        }

        void update(Map<String, Object> now) {
            Object v = wishKey.equals(key) && System.nanoTime() < until ? wish : now.get(key);
            for (int i = 0; i < chips.length; i++) Kit.chip(chips[i], v instanceof Number && values[i] instanceof Number ? ((Number) v).intValue() == ((Number) values[i]).intValue() : values[i].equals(v));
        }
    }

    private void send(String key, Object v) {
        wishKey = key;
        wish = v;
        until = System.nanoTime() + 4000000000L;
        link.act(e -> { wishKey = ""; link.toast(Link.say(e)); a.changed(); }, "act", "camSet", "set", Json.map(key, v));
        a.changed();
    }

    @Override View build() {
        ScrollView s = new ScrollView(a);
        LinearLayout p = Kit.page(s);
        why = Kit.text(a, "", 16, Kit.INK, false);
        p.addView(why, Kit.wide(8));
        go = Kit.button(a, "", Kit.MAIN, v -> {
            Object act = v.getTag();
            if (act != null) link.act(null, "act", act);
        });
        p.addView(go, Kit.wide(10));
        grid = Kit.col(a);
        p.addView(grid, Kit.wide(0));
        tip = Kit.text(a, "点一下看大图。画面只在车机和这部手机之间传，不存也不上传。有人在看的时候，车机屏幕上会写着是谁。", 13, Kit.SUB, false);
        p.addView(tip, Kit.wide(8));

        set = Kit.col(a);
        set.addView(Kit.title(a, "打转向时弹出那一侧"), Kit.wide(26));
        need = Kit.text(a, "", 14, Kit.SUB, false);
        set.addView(need, Kit.wide(4));
        new Group("turn", "开关", false, "关", true, "开");
        new Group("turnAt", "弹在哪里", "center", "中控", "cluster", "仪表", "both", "都弹");
        new Group("turnPos", "位置", "side", "打哪边在哪边", "mid", "中间");
        around = new Group("turnView", "看哪里", "back", "后视", "flat", "平视", "raw", "原样");
        new Group("turnSize", "大小", 0, "小", 1, "中", 2, "大");
        new Group("turnKeep", "回正以后", 0, "马上收", 2, "留 2 秒", 5, "留 5 秒");
        set.addView(Kit.title(a, "中控上的悬浮窗"), Kit.wide(26));
        set.addView(Kit.text(a, "切到别的应用也一直在。在车机上按住能拖，点一下出关闭按钮。", 14, Kit.SUB, false), Kit.wide(4));
        new Group("float", "开关", false, "关", true, "开");
        new Group("floatWhat", "放什么", "gauge", "仪表", "front", "前", "rear", "后", "left", "左", "right", "右");
        new Group("floatSize", "大小", 0, "小", 1, "中", 2, "大");
        p.addView(set, Kit.wide(0));
        return s;
    }

    @Override void update() {
        Map<String, Object> c = Json.obj(link.state.get("cams")), now = Json.obj(c.get("set"));
        List<Map<String, Object>> l = cams(link);
        String trouble = Json.str(c, "trouble", ""), hold = Json.str(c, "hold", ""), say, act = "", word = "";
        Map<String, Object> ring = Json.obj(c.get("ring"));
        boolean remote = Json.bool(now, "remote", true), see = false, four = Json.bool(ring, "on", false);
        if (link.state.isEmpty()) say = "正在问车机…";
        else if (c.isEmpty()) say = "车机上的座舱工坊还是旧版，更新以后才能看摄像头。";
        else if (Json.bool(c, "locked", false)) { say = trouble; act = "camAgain"; word = "再试"; }
        else if (trouble.contains("允许")) { say = "车机上还没有允许座舱工坊用摄像头。要有人在车里点一下允许。"; act = "camAsk"; word = "在车机上弹出授权"; }
        else if (!trouble.isEmpty()) say = trouble + "。";
        else if (!hold.isEmpty()) say = hold + "。";
        else if (!remote) say = "车机上关掉了远程看。要到车机的“影像”页打开。";
        else if (four && !Json.bool(ring, "sure", false)) { say = "看一遍四路标的位置对不对。不对的点开大图，在“位置”里改。"; act = "camSure"; word = "都对"; see = true; }
        else { say = !ring.isEmpty() && !four ? "要看车身四周的四个镜头，先在车机的“影像”页打开“环视摄像头”。" : ""; see = true; }
        Kit.set(why, say);
        Kit.show(why, !say.isEmpty());
        go.setTag(act.isEmpty() ? null : act);
        Kit.set(go, word);
        Kit.show(go, !act.isEmpty());
        Kit.show(tip, see);
        Kit.show(set, !l.isEmpty() || !c.isEmpty() && trouble.isEmpty());
        tiles(see ? l : new ArrayList<>());

        boolean left = false, right = false;
        for (Map<String, Object> m : l) { left |= Json.str(m, "seat", "").equals("left"); right |= Json.str(m, "seat", "").equals("right"); }
        String n = left && right ? "" : "先认出左右两路：点开画面，在下面选它是哪一边。", miss = Json.str(c, "need", "");
        if (!miss.isEmpty()) n += (n.isEmpty() ? "" : "\n") + "车机" + miss + "，打开时会带你去允许。";
        for (Map.Entry<String, Object> e : Json.obj(c.get("bad")).entrySet()) n += (n.isEmpty() ? "" : "\n") + e.getValue();
        Kit.set(need, n);
        Kit.show(need, !n.isEmpty());
        Kit.show(around.row, four);
        for (Group g : groups) g.update(now);
    }

    private void tiles(List<Map<String, Object>> l) {
        // 横着拿时四路排成一排，不用上下翻
        int cols = a.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? Math.max(2, Math.min(4, l.size())) : 2;
        StringBuilder k = new StringBuilder(cols + " ");
        for (Map<String, Object> m : l) k.append(Json.str(m, "id", "")).append(' ');
        if (!k.toString().equals(drawn)) {
            drawn = k.toString();
            for (Tile t : tiles) t.view.stop();
            tiles.clear();
            grid.removeAllViews();
            LinearLayout row = null;
            for (int i = 0; i < l.size(); i++) {
                Tile t = new Tile();
                tiles.add(t);
                if (i % cols == 0) grid.addView(row = Kit.row(a), Kit.wide(8));
                row.addView(t.box, Kit.share(i % cols == 0 ? 0 : 8));
            }
            // 最后一排没排满时占住空位，画面大小才一样
            for (int i = l.size(); i % cols != 0; i++) row.addView(new View(a), Kit.at(0, 1, 1, 8, 0, 0, 0));
        }
        for (int i = 0; i < tiles.size(); i++) {
            Tile t = tiles.get(i);
            t.view.of(l.get(i));
            if (shown) t.view.start();
        }
    }

    @Override void show() { for (Tile t : tiles) t.view.start(); }

    @Override void hide() { for (Tile t : tiles) t.view.stop(); }
}
