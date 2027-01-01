package com.cockpitlab.phone;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.net.Reports;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipOutputStream;

/** 车机的黑匣子记录，实时滚动；导出诊断包。 */
final class LogPage extends Page {
    private final List<Map<String, Object>> all = new ArrayList<>(), seen = new ArrayList<>();
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.CHINA);
    private boolean bad;
    private TextView filter, pack;
    private ListView list;
    private Thread puller;
    private volatile long after;
    private volatile String run = "", carId = "";

    LogPage(MainActivity a) { super(a); }

    @Override String title() { return "车机记录"; }

    private final BaseAdapter rows = new BaseAdapter() {
        @Override public int getCount() { return seen.size(); }
        @Override public Object getItem(int i) { return seen.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup g) {
            TextView[] t;
            if (v == null) {
                LinearLayout l = Kit.col(a);
                l.setPadding(Kit.dp(18), Kit.dp(8), Kit.dp(18), Kit.dp(8));
                t = new TextView[]{Kit.text(a, "", 13, Kit.SUB, false), Kit.text(a, "", 15, Kit.INK, false)};
                l.addView(t[0]);
                l.addView(t[1]);
                l.setTag(t);
                v = l;
            } else t = (TextView[]) v.getTag();
            Map<String, Object> m = seen.get(i);
            int lv = (int) Json.num(m, "lv", 0);
            t[0].setText(clock.format(new Date((long) Json.num(m, "t", 0))) + "　" + Json.str(m, "tag", ""));
            t[1].setText(Json.str(m, "msg", ""));
            t[1].setTextColor(lv == 2 ? Kit.RED : lv == 1 ? Kit.LIVE : Kit.INK);
            return v;
        }
    };

    @Override View build() {
        LinearLayout p = Kit.col(a), h = Kit.row(a);
        filter = Kit.button(a, "只看警告", Kit.PLAIN, v -> { bad = !bad; again(); });
        pack = Kit.button(a, "导出诊断包", Kit.PLAIN, v -> export());
        h.addView(filter, Kit.share(0));
        h.addView(pack, Kit.share(10));
        p.addView(h, Kit.at(Kit.FULL, Kit.WRAP, 0, 18, 16, 18, 8));
        list = new ListView(a);
        list.setDivider(null);
        list.setAdapter(rows);
        // 停在最底下时跟着新记录滚，翻上去看旧的就不打扰
        list.setTranscriptMode(ListView.TRANSCRIPT_MODE_NORMAL);
        list.setOnItemLongClickListener((g, v, i, id) -> {
            Map<String, Object> m = seen.get(i);
            a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("log", Json.str(m, "tag", "") + "：" + Json.str(m, "msg", "")));
            link.toast("已复制这一条");
            return true;
        });
        p.addView(list, Kit.at(Kit.FULL, 0, 1, 0, 0, 0, 0));
        return p;
    }

    private void again() {
        filter.setText(bad ? "看全部" : "只看警告");
        seen.clear();
        for (Map<String, Object> m : all) if (!bad || Json.num(m, "lv", 0) > 0) seen.add(m);
        rows.notifyDataSetChanged();
        list.setSelection(seen.size() - 1);
    }

    private void export() {
        Kit.paint(pack, Kit.PLAIN, false);
        pack.setText("正在打包…");
        link.ask(c -> {
            byte[] b = c.bytes("/api/report.zip");
            File d = new File(a.getCacheDir(), "share");
            d.mkdirs();
            File f = new File(d, "座舱诊断_" + new SimpleDateFormat("MMdd_HHmm", Locale.CHINA).format(new Date()) + ".zip");
            try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) { Reports.pass(b, z); }
            return f;
        }, f -> { ready(); ShareProvider.share(a, ShareProvider.uri(f), f.getName()); }, e -> { ready(); link.toast(Link.say(e)); });
    }

    private void ready() { Kit.paint(pack, Kit.PLAIN, true); pack.setText("导出诊断包"); }

    @Override void update() {
        String id = link.car == null ? "" : link.car.id;
        if (id.equals(carId)) return;
        carId = id;
        reset();
    }

    private void reset() {
        after = 0;
        run = "";
        all.clear();
        seen.clear();
        rows.notifyDataSetChanged();
    }

    @Override void show() {
        Thread t = new Thread(this::pull, "logs");
        puller = t;
        t.setDaemon(true);
        t.start();
    }

    @Override void hide() { puller = null; }

    private void pull() {
        final Thread me = Thread.currentThread();
        while (puller == me) {
            CarClient c = link.client;
            try {
                if (c == null) { Thread.sleep(1000); continue; }
                final long from = after;
                // 没有新记录时车机会等几秒再回，新记录一来马上返回
                final Map<String, Object> m = c.get("/api/logs?limit=500&wait=" + (from == 0 ? 0 : 7000) + "&after=" + from + (run.isEmpty() ? "" : "&run=" + CarClient.enc(run)), 15000);
                final String r = Json.str(m, "run", "");
                final boolean fresh = !run.isEmpty() && !run.equals(r);
                run = r;
                after = (long) Json.num(m, "seq", from);
                link.ui.post(() -> {
                    if (puller != me) return;
                    // 车机应用重启过：它会把上次的最后几百条一起带来，旧的清掉免得重复
                    if (fresh) { all.clear(); seen.clear(); }
                    boolean first = all.isEmpty();
                    for (Object o : Json.arr(m.get("items"))) {
                        Map<String, Object> x = Json.obj(o);
                        all.add(x);
                        if (!bad || Json.num(x, "lv", 0) > 0) seen.add(x);
                    }
                    rows.notifyDataSetChanged();
                    // 第一次打开停在最新那条
                    if (first) list.setSelection(seen.size() - 1);
                });
            } catch (java.io.IOException | RuntimeException e) {
                try { Thread.sleep(1500); } catch (InterruptedException x) { return; }
            } catch (InterruptedException e) { return; }
        }
    }
}
