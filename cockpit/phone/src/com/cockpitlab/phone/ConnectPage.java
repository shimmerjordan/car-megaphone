package com.cockpitlab.phone;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.Discovery;

import java.util.List;

/** 找车机、配对、换车。 */
final class ConnectPage extends Page {
    private TextView search, note;
    private LinearLayout found, known;
    private EditText host;
    private boolean busy;
    private String shownCars = "";

    ConnectPage(MainActivity a) { super(a); }

    @Override String title() { return "连接车机"; }
    @Override boolean needsCar() { return false; }

    @Override View build() {
        ScrollView s = new ScrollView(a);
        LinearLayout p = Kit.page(s);
        p.addView(Kit.text(a, "在车机上打开座舱工坊，点“设置 → 连接手机”。", 16, Kit.INK, false), Kit.wide(6));
        p.addView(Kit.text(a, "手机和车机要在同一个网络里：连同一个 Wi-Fi，或者车机连手机的热点。", 14, Kit.SUB, false), Kit.wide(6));
        search = Kit.button(a, "搜索车机", Kit.MAIN, v -> search());
        p.addView(search, Kit.wide(18));
        note = Kit.text(a, "", 14, Kit.SUB, false);
        Kit.show(note, false);
        p.addView(note, Kit.wide(12));
        found = Kit.col(a);
        p.addView(found, Kit.wide(0));

        known = Kit.col(a);
        p.addView(known, Kit.wide(20));

        p.addView(Kit.title(a, "手动输入地址"), Kit.wide(24));
        LinearLayout r = Kit.row(a);
        host = new EditText(a);
        host.setTextSize(18);
        host.setTypeface(Kit.digits);
        host.setTextColor(Kit.INK);
        host.setHintTextColor(Kit.OFF);
        host.setHint("192.168.1.20");
        host.setSingleLine(true);
        host.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        host.setImeOptions(EditorInfo.IME_ACTION_GO);
        host.setBackground(Kit.box(Kit.PANEL, 6));
        host.setPadding(Kit.dp(14), 0, Kit.dp(14), 0);
        host.setOnEditorActionListener((v, id, e) -> { typed(); return true; });
        r.addView(host, Kit.at(0, 50, 1, 0, 0, 10, 0));
        r.addView(Kit.button(a, "连接", Kit.PLAIN, v -> typed()));
        p.addView(r, Kit.wide(10));
        p.addView(Kit.text(a, "地址写在车机的“连接手机”里。", 13, Kit.SUB, false), Kit.wide(8));
        return s;
    }

    @Override void show() {
        // 没有配过对时，一打开就先找一次，省得用户再点
        if (link.cars.isEmpty() && link.mode == Link.NONE && found.getChildCount() == 0) search();
    }

    @Override void update() {
        StringBuilder k = new StringBuilder(link.mode + link.error);
        for (Link.Car c : link.cars) k.append(c.id).append(c.name).append(c.host);
        if (k.toString().equals(shownCars)) return;
        shownCars = k.toString();
        if (!link.error.isEmpty()) say(link.error, Kit.RED);
        known.removeAllViews();
        if (link.cars.isEmpty()) return;
        known.addView(Kit.title(a, "配过对的车"));
        for (final Link.Car c : link.cars) {
            LinearLayout r = Kit.row(a), t = Kit.col(a);
            r.setPadding(0, Kit.dp(12), 0, Kit.dp(12));
            t.addView(Kit.oneLine(Kit.text(a, c.name, 17, Kit.INK, true)));
            t.addView(Kit.oneLine(Kit.text(a, c.host, 14, Kit.SUB, false)));
            r.addView(t, Kit.share(0));
            TextView f = Kit.button(a, "忘记", Kit.BAD, v -> new AlertDialog.Builder(a).setTitle("忘记 " + c.name + "？")
                    .setMessage("以后要重新输入配对码才能连。").setPositiveButton("忘记", (d, w) -> link.forget(c)).setNegativeButton("取消", null).show());
            f.setBackground(null);
            r.addView(f);
            boolean mine = link.car == c, on = mine && (link.mode == Link.ON || link.mode == Link.LOST);
            r.addView(Kit.button(a, on ? "断开" : mine && link.mode == Link.BUSY ? "正在连" : "连接", Kit.PLAIN, v -> { if (on) link.leave(); else link.connect(c); }));
            known.addView(r);
            known.addView(Kit.line(a));
        }
    }

    private void say(String s, int color) { note.setText(s); note.setTextColor(color); Kit.show(note, !s.isEmpty()); }

    private void search() {
        if (busy) return;
        busy = true;
        Kit.paint(search, Kit.MAIN, false);
        search.setText("正在搜索…");
        say("", Kit.SUB);
        found.removeAllViews();
        link.io.execute(() -> {
            List<Discovery.Found> l;
            try { l = link.scan(3000); } catch (java.io.IOException | RuntimeException e) { l = java.util.Collections.emptyList(); }
            final List<Discovery.Found> r = l;
            link.ui.post(() -> results(r));
        });
    }

    private void results(List<Discovery.Found> l) {
        busy = false;
        Kit.paint(search, Kit.MAIN, true);
        search.setText("再搜一次");
        if (l.isEmpty()) {
            say("没有搜到。先在车机上打开“连接手机”，再看两边是不是同一个网络。手机开着 VPN 就先关掉。也可以在下面输入地址。", Kit.SUB);
            return;
        }
        for (final Discovery.Found f : l) {
            LinearLayout r = Kit.row(a), t = Kit.col(a);
            r.setBackground(Kit.press(Kit.PANEL, 6));
            r.setPadding(Kit.dp(16), Kit.dp(14), Kit.dp(16), Kit.dp(14));
            t.addView(Kit.oneLine(Kit.text(a, f.name, 18, Kit.INK, true)));
            t.addView(Kit.text(a, f.host, 14, Kit.SUB, false));
            r.addView(t, Kit.share(0));
            Link.Car old = null;
            for (Link.Car c : link.cars) if (c.id.equals(f.id)) old = c;
            final Link.Car mine = old;
            r.addView(Kit.text(a, mine == null ? "配对" : "连接", 16, Kit.LIVE, true));
            r.setOnClickListener(v -> {
                if (mine == null) { pin(f.host, f.port, f.name); return; }
                mine.host = f.host;
                mine.port = f.port;
                link.connect(mine);
            });
            found.addView(r, Kit.wide(8));
        }
    }

    private void typed() {
        String s = host.getText().toString().trim().replace("http://", "");
        int i = s.lastIndexOf(':'), port = Discovery.HTTP_PORT;
        if (i > 0) {
            try { port = Integer.parseInt(s.substring(i + 1).replace("/", "")); } catch (NumberFormatException e) { say("端口不对", Kit.RED); return; }
            s = s.substring(0, i);
        }
        if (s.isEmpty()) { say("先填地址", Kit.RED); return; }
        a.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(host.getWindowToken(), 0);
        final String h = s;
        final int p = port;
        say("正在连 " + h, Kit.SUB);
        link.probe(h, p, m -> {
            say("", Kit.SUB);
            for (Link.Car c : link.cars) if (c.id.equals(Json.str(m, "id", ""))) { c.host = h; c.port = p; link.connect(c); return; }
            pin(h, p, Json.str(m, "name", "车机"));
        }, e -> say(h + "：" + e, Kit.RED));
    }

    private void pin(final String h, final int port, String name) {
        LinearLayout b = Kit.col(a);
        b.setPadding(Kit.dp(24), Kit.dp(8), Kit.dp(24), 0);
        b.addView(Kit.text(a, "把车机“连接手机”里的 6 位配对码输到这里。", 15, Kit.SUB, false));
        final EditText e = new EditText(a);
        e.setTextSize(34);
        e.setTypeface(Kit.digits);
        e.setTextColor(Kit.INK);
        e.setLetterSpacing(0.18f);
        e.setGravity(Gravity.CENTER);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        b.addView(e, Kit.wide(10));
        final TextView t = Kit.text(a, "", 14, Kit.SUB, false);
        t.setGravity(Gravity.CENTER);
        b.addView(t, Kit.wide(6));
        final AlertDialog d = new AlertDialog.Builder(a).setTitle("和 " + name + " 配对").setView(b).setNegativeButton("取消", null).create();
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int n) { }
            @Override public void onTextChanged(CharSequence s, int st, int c, int n) { }
            @Override public void afterTextChanged(Editable s) {
                if (s.length() != 6) return;
                e.setEnabled(false);
                t.setTextColor(Kit.SUB);
                t.setText("正在配对…");
                link.pair(h, port, s.toString(), m -> {
                    t.setTextColor(Kit.RED);
                    t.setText(m);
                    e.setEnabled(true);
                    e.setText("");
                    e.requestFocus();
                });
            }
        });
        if (a.pin != null) a.pin.dismiss();
        a.pin = d;
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        d.show();
        e.requestFocus();
    }
}
