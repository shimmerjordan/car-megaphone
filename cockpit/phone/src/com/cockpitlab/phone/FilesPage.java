package com.cockpitlab.phone;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 车机上的文件：看、传、下载、安装、删除、改名、复制、移动。 */
final class FilesPage extends Page {
    private static final String[] SORTS = {"最近的在前", "按名字", "大的在前"};
    private static final String SEEN = "(?i).*\\.(jpe?g|png|webp|gif|bmp)";
    private static final long SEEN_MAX = 40000000;

    private static final class One {
        final String name;
        final boolean dir;
        final long size, at;

        One(Map<String, Object> m) {
            name = Json.str(m, "name", "");
            dir = Json.bool(m, "dir", false);
            size = (long) Json.num(m, "size", 0);
            at = (long) Json.num(m, "at", 0);
        }
    }

    private String root = "", path = "", rootKey = "", carId = "";
    private final List<One> items = new ArrayList<>();
    private final Set<String> picked = new LinkedHashSet<>();
    /** 要复制或移动的，和它们原来在哪 */
    private List<String> clip;
    private String clipRoot = "";
    private boolean move;
    private int sort, turn, doneBefore, mine = -1, told = -1;

    private LinearLayout roots, jobs, pathRow, foot, pickBar, clipBar, workBar;
    private ListView list;
    private TextView up, where, info, order, create, send, none, pickText, clipText, workText, get, copy, shift, name, kill, paste;
    private ProgressBar work;
    private final Map<Transfers.Item, Job> rows = new HashMap<>();

    FilesPage(MainActivity a) { super(a); }

    // ------------------------------------------------------------ 搭界面

    @Override View build() {
        LinearLayout all = Kit.col(a), head = Kit.col(a);
        head.setPadding(Kit.dp(18), Kit.dp(10), Kit.dp(18), 0);
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        roots = Kit.row(a);
        hs.addView(roots);
        head.addView(hs, Kit.wide(8));
        jobs = Kit.col(a);
        head.addView(jobs, Kit.wide(4));

        pathRow = Kit.row(a);
        up = Kit.flat(a, "‹", v -> back());
        up.setTextSize(26);
        up.setPadding(0, 0, 0, Kit.dp(5));
        up.setContentDescription("上一层");
        pathRow.addView(up, Kit.at(40, 50, 0, -8, 0, 4, 0));
        LinearLayout t = Kit.col(a);
        where = Kit.title(a, "");
        where.setMaxLines(2);
        where.setEllipsize(TextUtils.TruncateAt.START);
        info = Kit.text(a, "", 13, Kit.SUB, false);
        t.addView(where);
        t.addView(info);
        pathRow.addView(t, Kit.share(0));
        order = Kit.flat(a, "排序", v -> new AlertDialog.Builder(a).setTitle("排序").setSingleChoiceItems(SORTS, sort, (d, i) -> { d.dismiss(); sort = i; arrange(); }).show());
        create = Kit.flat(a, "新建", v -> type("新建文件夹", "", s -> desk("do", "mkdir", "root", root, "path", in(s))));
        create.setContentDescription("新建文件夹");
        for (TextView x : new TextView[]{order, create}) { x.setPadding(Kit.dp(10), 0, Kit.dp(10), 0); pathRow.addView(x); }
        head.addView(pathRow, Kit.wide(8));
        none = Kit.text(a, "", 15, Kit.SUB, false);
        head.addView(none, Kit.wide(14));

        list = new ListView(a);
        list.setDivider(null);
        list.setSelector(new ColorDrawable(0));
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Kit.dp(12));
        list.addHeaderView(head, null, false);
        list.setAdapter(files);
        all.addView(list, Kit.at(Kit.FULL, 0, 1, 0, 0, 0, 0));

        foot = Kit.col(a);
        foot.setPadding(Kit.dp(18), Kit.dp(10), Kit.dp(18), Kit.dp(10));
        send = Kit.button(a, "传文件到这里", Kit.MAIN, v -> a.pick());
        foot.addView(send, Kit.wide(0));
        buildPick();
        buildClip();
        buildWork();
        all.addView(foot, Kit.wide(0));
        return all;
    }

    private void buildPick() {
        pickBar = Kit.col(a);
        LinearLayout h = Kit.row(a), b = Kit.row(a);
        pickText = Kit.text(a, "", 16, Kit.INK, true);
        h.addView(pickText, Kit.share(0));
        h.addView(Kit.flat(a, "全选", v -> { for (One o : items) picked.add(o.name); mark(); }));
        h.addView(Kit.flat(a, "取消", v -> { picked.clear(); mark(); }));
        get = tool(b, "下载", Kit.PLAIN, v -> { boolean dir = false; for (One o : items) if (picked.contains(o.name)) if (o.dir) dir = true; else load(o); if (dir) link.toast("文件夹要打开以后，下载里面的文件"); picked.clear(); mark(); });
        copy = tool(b, "复制", Kit.PLAIN, v -> take(false, paths()));
        shift = tool(b, "移动", Kit.PLAIN, v -> take(true, paths()));
        name = tool(b, "改名", Kit.PLAIN, v -> rename(picked.iterator().next()));
        kill = tool(b, "删除", Kit.BAD, v -> delete(paths()));
        pickBar.addView(h);
        pickBar.addView(b, Kit.wide(4));
        foot.addView(pickBar, Kit.wide(0));
    }

    private TextView tool(LinearLayout to, String s, int kind, View.OnClickListener go) {
        TextView t = Kit.button(a, s, kind, go);
        t.setPadding(0, 0, 0, 0);
        to.addView(t, Kit.share(to.getChildCount() == 0 ? 0 : 6));
        return t;
    }

    private void buildClip() {
        clipBar = Kit.col(a);
        clipText = Kit.text(a, "", 16, Kit.INK, true);
        clipBar.addView(clipText);
        clipBar.addView(Kit.text(a, "打开要放的文件夹，再点“放这里”。", 13, Kit.SUB, false), Kit.wide(2));
        LinearLayout b = Kit.row(a);
        tool(b, "取消", Kit.PLAIN, v -> { clip = null; mark(); });
        paste = tool(b, "放这里", Kit.HOT, v -> {
            final List<String> l = clip;
            clip = null;
            mark();
            post(m -> { }, e -> { clip = l; mark(); link.toast(Link.say(e)); }, "do", move ? "move" : "copy", "root", clipRoot, "paths", l, "toRoot", root, "toPath", path);
        });
        clipBar.addView(b, Kit.wide(8));
        foot.addView(clipBar, Kit.wide(0));
    }

    private void buildWork() {
        workBar = Kit.row(a);
        LinearLayout t = Kit.col(a);
        workText = Kit.oneLine(Kit.text(a, "", 15, Kit.INK, false));
        workText.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        t.addView(workText);
        work = bar();
        work.setMax(1000);
        t.addView(work, Kit.at(Kit.FULL, 6, 0, 0, 8, 0, 0));
        workBar.addView(t, Kit.share(0));
        workBar.addView(Kit.button(a, "停下", Kit.PLAIN, v -> link.ask(c -> c.post("/api/files", Json.map("do", "stop")), null, null)), Kit.at(Kit.WRAP, Kit.WRAP, 0, 12, 0, 0, 0));
        foot.addView(workBar, Kit.wide(0));
    }

    private ProgressBar bar() {
        ProgressBar b = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        b.setProgressTintList(ColorStateList.valueOf(Kit.INK));
        b.setProgressBackgroundTintList(ColorStateList.valueOf(Kit.OFF));
        return b;
    }

    // ------------------------------------------------------------ 在哪个文件夹

    /** 传文件传到哪。还没问到车机有哪些文件夹时，放进“收到的文件” */
    @Override String title() { return "车机里的文件"; }

    String root() { return root.isEmpty() ? "inbox" : root; }
    String path() { return path; }
    private String in(String n) { return path.isEmpty() ? n : path + "/" + n; }

    /** 车机上的应用够不够新，能不能改名、复制这些 */
    private boolean desk() { return link.state.containsKey("job"); }

    /** 整个存储排最前，再是 U 盘 */
    private List<Map<String, Object>> places() {
        List<Map<String, Object>> l = new ArrayList<>();
        for (int k = 0; k < 3; k++) for (Object o : link.list("roots")) {
            String id = Json.str(Json.obj(o), "id", "");
            if ((id.equals("disk") ? 0 : id.startsWith("usb") ? 1 : 2) == k) l.add(Json.obj(o));
        }
        return l;
    }

    private Map<String, Object> place(String id) {
        for (Map<String, Object> m : places()) if (Json.str(m, "id", "").equals(id)) return m;
        return Json.map();
    }

    private boolean writable() { return Json.bool(place(root), "write", false); }
    /** 主题、图片、轮播按文件名认，不能建文件夹、改名 */
    private boolean fixed() { return root.equals("themes") || root.equals("images") || root.equals("media"); }

    private void go(String r, String p) {
        root = r;
        path = p;
        rootKey = "";
        items.clear();
        picked.clear();
        none.setText("正在读…");
        none.setTextColor(Kit.SUB);
        files.notifyDataSetChanged();
        list.setSelection(0);
        a.changed();
        load();
    }

    @Override void show() { if (!root.isEmpty()) load(); }

    @Override boolean back() {
        if (!picked.isEmpty()) { picked.clear(); mark(); return true; }
        if (!path.isEmpty()) { go(root, path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : ""); return true; }
        if (clip == null) return false;
        clip = null;
        mark();
        return true;
    }

    @Override void update() {
        String id = link.car == null ? "" : link.car.id;
        if (!id.equals(carId)) { carId = id; root = path = rootKey = ""; clip = null; picked.clear(); items.clear(); files.notifyDataSetChanged(); none.setText("正在读…"); }
        List<Map<String, Object>> l = places();
        if (l.isEmpty()) { foot(); return; }
        // 头一次：能看整个存储就从那里开始。U 盘拔掉了也回到这里
        if (place(root).isEmpty()) { go(Json.str(place("disk").isEmpty() ? place("inbox") : place("disk"), "id", "inbox"), ""); return; }
        StringBuilder k = new StringBuilder(root);
        for (Map<String, Object> m : l) k.append('|').append(Json.str(m, "id", "")).append(Json.str(m, "name", ""));
        if (!k.toString().equals(rootKey)) {
            rootKey = k.toString();
            roots.removeAllViews();
            for (Map<String, Object> m : l) {
                final String r = Json.str(m, "id", "");
                TextView t = Kit.text(a, Json.str(m, "name", r), 15, Kit.SUB, true);
                t.setGravity(Gravity.CENTER);
                t.setMinHeight(Kit.dp(46));
                t.setPadding(Kit.dp(16), 0, Kit.dp(16), 0);
                Kit.chip(t, r.equals(root));
                t.setOnClickListener(v -> go(r, ""));
                roots.addView(t, Kit.at(Kit.WRAP, Kit.WRAP, 0, roots.getChildCount() == 0 ? 0 : 8, 0, 0, 0));
            }
        }
        Map<String, Object> r = place(root);
        boolean w = writable();
        Kit.set(where, path.isEmpty() ? Json.str(r, "name", "") : path.replace("/", " › "));
        Kit.show(up, !path.isEmpty());
        Kit.show(create, w && desk() && !fixed());
        Kit.show(order, items.size() > 1);
        String tip = w ? "车机还剩 " + Kit.size((long) Json.num(r, "free", 0)) : "这里只能看和下载";
        if (root.equals("themes")) tip = "主题是 .json 文件，传进来马上能用";
        if (root.equals("images")) tip = "主题里用的图片，只收 png 和 jpg";
        if (desk() && place("disk").isEmpty()) tip += "。想管整个车机存储，到车机的“文件”页点“去允许”";
        Kit.set(info, tip);
        jobs();
        job();
        foot();
    }

    // ------------------------------------------------------------ 列表

    private void load() {
        if (link.client == null) return;
        final int me = ++turn;
        final String r = root, p = path;
        link.ask(c -> c.get("/api/files?root=" + CarClient.enc(r) + "&path=" + CarClient.enc(p)), m -> {
            if (me != turn) return;
            items.clear();
            for (Object o : Json.arr(m.get("items"))) items.add(new One(Json.obj(o)));
            none.setTextColor(Kit.SUB);
            none.setText(items.isEmpty() ? "这里还没有文件。" : items.size() >= 3000 ? "太多了，只列出 3000 个。" : "");
            arrange();
        }, e -> {
            if (me != turn) return;
            items.clear();
            none.setText(Link.say(e));
            none.setTextColor(Kit.RED);
            arrange();
        });
    }

    private void arrange() {
        final Collator zh = Collator.getInstance(Locale.CHINA);
        items.sort((x, y) -> x.dir != y.dir ? x.dir ? -1 : 1 : sort == 0 ? Long.compare(y.at, x.at) : sort == 1 || x.dir ? zh.compare(x.name, y.name) : Long.compare(y.size, x.size));
        Set<String> have = new LinkedHashSet<>();
        for (One o : items) have.add(o.name);
        picked.retainAll(have);
        Kit.show(order, items.size() > 1);
        mark();
    }

    /** 列表、选中的变了 */
    private void mark() {
        files.notifyDataSetChanged();
        Kit.show(none, none.length() > 0);
        foot();
    }

    /** 下面那一条：正在做的事、复制到哪里、选中了几个、传文件 */
    private void foot() {
        boolean w = writable(), busy = !Json.bool(Json.obj(link.state.get("job")), "over", true), pick = !busy && clip == null && !picked.isEmpty();
        Kit.show(workBar, busy);
        Kit.show(clipBar, !busy && clip != null);
        Kit.show(pickBar, pick);
        Kit.show(send, !busy && clip == null && !pick && w);
        foot.setBackgroundColor(send.getVisibility() == View.VISIBLE ? 0 : Kit.BAR);
        Kit.show(foot, busy || clip != null || pick || w);
        Kit.set(pickText, "选了 " + picked.size() + " 个");
        for (TextView t : new TextView[]{shift, kill}) Kit.show(t, w);
        Kit.show(name, w && !fixed());
        Kit.paint(name, Kit.PLAIN, picked.size() == 1);
        if (clip != null) Kit.set(clipText, (move ? "移动 " : "复制 ") + clip.size() + " 个到哪里？");
        Kit.paint(paste, Kit.HOT, w && !fixed());
    }

    /** 文件夹的样子 */
    private static final class Folder extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float u = b.height() / 40f, x = b.left, y = b.top;
            p.setColor(0xFFC08A2E);
            c.drawRoundRect(x, y + 4 * u, x + 20 * u, y + 20 * u, 4 * u, 4 * u, p);
            p.setColor(0xFFE2A63C);
            c.drawRoundRect(x, y + 9 * u, x + b.width(), y + 37 * u, 4 * u, 4 * u, p);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private final class Row {
        final LinearLayout box = Kit.row(a);
        final TextView icon = Kit.text(a, "", 13, Kit.INK, true), name = Kit.text(a, "", 16, Kit.INK, true), note = Kit.text(a, "", 13, Kit.SUB, false), ck = Kit.text(a, "", 13, Kit.DARK, true);
        final FrameLayout ring = new FrameLayout(a);
        One it;

        Row() {
            box.setMinimumHeight(Kit.dp(64));
            box.setPadding(Kit.dp(18), 0, Kit.dp(6), 0);
            icon.setGravity(Gravity.CENTER);
            icon.setTypeface(Kit.digits);
            box.addView(icon, Kit.at(44, 40, 0, 0, 0, 0, 0));
            LinearLayout t = Kit.col(a);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            t.addView(name);
            t.addView(note);
            box.addView(t, Kit.at(0, Kit.WRAP, 1, 14, 9, 6, 9));
            ck.setGravity(Gravity.CENTER);
            ring.addView(ck, new FrameLayout.LayoutParams(Kit.dp(22), Kit.dp(22), Gravity.CENTER));
            box.addView(ring, Kit.at(48, 60, 0, 0, 0, 0, 0));
            ring.setOnClickListener(v -> flip());
            box.setOnClickListener(v -> { if (!picked.isEmpty() && clip == null) flip(); else if (it.dir) go(root, in(it.name)); else if (clip == null) menu(it); });
            box.setOnLongClickListener(v -> { flip(); return true; });
            box.setTag(this);
        }

        private void flip() {
            if (clip != null || !desk()) return;
            if (!picked.remove(it.name)) picked.add(it.name);
            mark();
        }

        void show(One o) {
            it = o;
            boolean on = picked.contains(o.name);
            box.setBackground(Kit.press(on ? Kit.FILL : Kit.BG, 0));
            int dot = o.name.lastIndexOf('.');
            String e = o.dir || dot < 0 || o.name.length() - dot > 5 ? "" : o.name.substring(dot + 1).toUpperCase(Locale.ROOT);
            icon.setText(e);
            icon.setBackground(o.dir ? new Folder() : Kit.box(color(e), 6));
            name.setText(o.name);
            note.setText((o.at > 0 ? clock.format(new Date(o.at)) : "") + (o.dir ? "" : o.name.endsWith(".part") ? "　没传完，再传一次同名文件会接着传" : "　" + Kit.size(o.size)));
            GradientDrawable d = Kit.box(on ? Kit.LIVE : 0, 11);
            if (!on) d.setStroke(Kit.dp(1.5f), Kit.OFF);
            ck.setBackground(d);
            ck.setText(on ? "✓" : "");
            Kit.show(ring, clip == null && desk());
            ring.setContentDescription((on ? "取消选中 " : "选中 ") + o.name);
        }
    }

    private static int color(String e) {
        return e.matches("JPG|JPEG|PNG|WEBP|GIF|BMP|HEIC") ? 0xFF1F7A55 : e.matches("MP4|MKV|WEBM|MOV|AVI|TS|3GP|FLV") ? 0xFF2B5F9E : e.matches("MP3|FLAC|WAV|M4A|AAC|OGG|APE|OPUS|WMA") ? 0xFF94427A
                : e.equals("APK") ? 0xFFA5641B : e.matches("ZIP|RAR|7Z|TAR|GZ|CAR") ? 0xFF6D5C1E : 0xFF3A434B;
    }

    private final SimpleDateFormat clock = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);

    private final BaseAdapter files = new BaseAdapter() {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup g) {
            Row r = v == null ? new Row() : (Row) v.getTag();
            r.show(items.get(i));
            return r.box;
        }
    };

    // ------------------------------------------------------------ 能做的事

    private void menu(final One o) {
        final boolean w = writable();
        final String full = in(o.name), r = root;
        final List<String> what = new ArrayList<>();
        final List<Runnable> does = new ArrayList<>();
        if (o.name.matches(SEEN) && o.size < SEEN_MAX) { what.add("看图片"); does.add(() -> look(r, full, o)); }
        what.add("下载到手机");
        does.add(() -> load(o));
        if (Kit.apk(o.name)) { what.add("在车机上安装"); does.add(() -> install(r, full)); }
        if (desk()) {
            if (w && !fixed()) { what.add("改名"); does.add(() -> rename(o.name)); }
            what.add("复制");
            does.add(() -> take(false, Collections.singletonList(full)));
            if (w) { what.add("移动"); does.add(() -> take(true, Collections.singletonList(full))); }
        }
        if (w) { what.add("删除"); does.add(() -> delete(Collections.singletonList(full))); }
        new AlertDialog.Builder(a).setTitle(o.name).setItems(what.toArray(new String[0]), (d, i) -> does.get(i).run()).show();
    }

    private List<String> paths() {
        List<String> l = new ArrayList<>();
        for (String s : picked) l.add(in(s));
        return l;
    }

    private void load(One o) {
        a.askBoth();
        App.of(a).transfers.download(root, in(o.name), o.size);
    }

    private void install(String r, String full) { link.act(null, "act", "install", "root", r, "path", full); }

    private void take(boolean move, List<String> l) {
        this.move = move;
        clip = l;
        clipRoot = root;
        picked.clear();
        mark();
    }

    /** 让车机去做。慢的它在后台做，进度跟着状态回来 */
    private void post(final Link.Got<Map<String, Object>> ok, final Link.Got<Exception> bad, final Object... kv) {
        link.ask(c -> c.post("/api/files", Json.map(kv)), m -> {
            Map<String, Object> j = Json.obj(m.get("job"));
            if (!j.isEmpty()) mine = (int) Json.num(j, "id", -1);
            if (Json.bool(j, "over", false)) over(j); else if (j.isEmpty()) load(); else link.poke();
            ok.got(m);
        }, bad);
    }

    private void desk(Object... kv) { post(m -> { }, null, kv); }

    private void job() {
        Map<String, Object> j = Json.obj(link.state.get("job"));
        if (j.isEmpty()) return;
        if (Json.bool(j, "over", false)) { over(j); return; }
        double all = Json.num(j, "total", 0);
        Kit.set(workText, "正在" + Json.str(j, "what", "") + "　" + Json.str(j, "name", ""));
        work.setProgress(all > 0 ? (int) Math.min(1000, Json.num(j, "done", 0) * 1000 / all) : 0);
    }

    /** 做完一件：重新读一遍。是从这里点的，就说一声结果 */
    private void over(Map<String, Object> j) {
        int id = (int) Json.num(j, "id", -1);
        if (id == told) return;
        told = id;
        if (id == mine) link.toast(Json.str(j, "msg", ""));
        load();
    }

    private void rename(final String old) {
        type("改名", old, s -> { if (!s.equals(old)) { picked.clear(); desk("do", "rename", "root", root, "path", in(old), "name", s); } });
    }

    private void delete(final List<String> l) {
        final String r = root, first = l.get(0).substring(l.get(0).lastIndexOf('/') + 1), title = "删除“" + first + "”" + (l.size() > 1 ? "等 " + l.size() + " 个" : "") + "？", end = "删掉就没了，车机没有回收站。";
        if (!desk()) {
            sure(title, end, () -> link.ask(c -> c.delete("/api/file?root=" + CarClient.enc(r) + "&path=" + CarClient.enc(l.get(0))), v -> load(), null));
            return;
        }
        link.ask(c -> c.post("/api/files", Json.map("do", "count", "root", r, "paths", l)), m -> {
            String n = (Json.num(m, "dirs", 0) > 0 ? "里面一共 " : "") + (Json.bool(m, "more", false) ? "超过 " : "") + (int) Json.num(m, "files", 0) + " 个文件，" + Kit.size((long) Json.num(m, "bytes", 0)) + "。\n";
            sure(title, n + end, () -> { picked.clear(); mark(); desk("do", "delete", "root", r, "paths", l); });
        }, null);
    }

    private void sure(String title, String text, Runnable go) {
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title).setMessage(text).setPositiveButton("删除", (x, y) -> go.run()).setNegativeButton("取消", null).show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Kit.RED);
    }

    private void type(String title, final String was, final Link.Got<String> go) {
        final EditText e = new EditText(a);
        e.setTextSize(18);
        e.setTextColor(Kit.INK);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setText(was);
        FrameLayout f = new FrameLayout(a);
        f.setPadding(Kit.dp(20), Kit.dp(8), Kit.dp(20), 0);
        f.addView(e);
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title).setView(f).setPositiveButton("确定", (x, y) -> {
            String s = e.getText().toString().trim();
            if (s.isEmpty() || s.contains("/")) link.toast("名字里不能有斜杠，也不能空着"); else go.got(s);
        }).setNegativeButton("取消", null).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        e.requestFocus();
        // 后缀一般不改，只选中前面的名字
        int dot = was.lastIndexOf('.');
        e.setSelection(0, dot > 0 ? dot : was.length());
    }

    // ------------------------------------------------------------ 看图片

    private void look(final String r, final String full, One o) {
        final Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout f = new FrameLayout(a);
        final ImageView i = new ImageView(a);
        i.setContentDescription(o.name);
        final TextView t = Kit.text(a, "正在打开…", 15, Kit.SUB, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Kit.dp(18), Kit.dp(12), Kit.dp(18), Kit.dp(18));
        f.addView(i, new FrameLayout.LayoutParams(Kit.FULL, Kit.FULL));
        f.addView(t, new FrameLayout.LayoutParams(Kit.FULL, Kit.WRAP, Gravity.BOTTOM));
        f.setOnClickListener(v -> d.dismiss());
        d.setContentView(f);
        d.show();
        link.ask(c -> decode(c.bytes("/api/file?root=" + CarClient.enc(r) + "&path=" + CarClient.enc(full))), b -> { i.setImageBitmap(b); t.setText(o.name + "　" + Kit.size(o.size)); }, e -> t.setText("打不开：" + Link.say(e)));
    }

    /** 缩到屏幕够用的大小再放进内存。新系统会顺便把横着拍的转正 */
    private static Bitmap decode(byte[] b) throws IOException {
        final int most = 2400;
        if (Build.VERSION.SDK_INT >= 28) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(b)), (d, i, s) -> d.setTargetSampleSize(Math.max(1, Math.max(i.getSize().getWidth(), i.getSize().getHeight()) / most)));
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / most);
        o.inJustDecodeBounds = false;
        Bitmap m = BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (m == null) throw new IOException("这张图坏了");
        return m;
    }

    // ------------------------------------------------------------ 传输

    /** 一条传输。每次刷新只改字和进度，不重建 */
    private final class Job {
        final Transfers.Item it;
        final LinearLayout box = Kit.col(a);
        final TextView name = Kit.oneLine(Kit.text(a, "", 16, Kit.INK, true)), note = Kit.text(a, "", 13, Kit.SUB, false), go, off;
        final ProgressBar bar = bar();

        Job(final Transfers.Item it) {
            this.it = it;
            box.setBackground(Kit.box(Kit.PANEL, 6));
            box.setPadding(Kit.dp(14), Kit.dp(12), Kit.dp(8), Kit.dp(10));
            LinearLayout r = Kit.row(a), t = Kit.col(a);
            name.setText(it.name);
            t.addView(name);
            t.addView(note);
            r.addView(t, Kit.share(0));
            go = Kit.button(a, "", Kit.PLAIN, v -> act());
            off = Kit.flat(a, "", v -> { if (it.live()) App.of(a).transfers.cancel(it); else App.of(a).transfers.remove(it); });
            go.setMinHeight(Kit.dp(42));
            off.setMinHeight(Kit.dp(42));
            r.addView(go);
            r.addView(off);
            box.addView(r);
            bar.setMax(100);
            box.addView(bar, Kit.at(Kit.FULL, 6, 0, 0, 8, 6, 2));
        }

        private boolean apk() { return it.up && (desk() || it.root.equals("inbox")) && Kit.apk(it.name); }

        private void act() {
            Transfers t = App.of(a).transfers;
            if (it.state == Transfers.ASK) t.again(it, true);
            else if (it.state == Transfers.BAD) t.again(it, it.replace);
            else if (it.state == Transfers.DONE) {
                if (apk()) install(it.root, it.path);
                else if (it.saved != null) ShareProvider.share(a, it.saved, it.name);
            }
        }

        void update() {
            int s = it.state;
            bar.setProgress(it.percent());
            Kit.show(bar, s == Transfers.RUN || s == Transfers.WAIT);
            String n = s == Transfers.WAIT ? "排队中" : s == Transfers.DONE ? (it.up ? "已传到车机，" + Kit.size(it.size) : "已存到手机的 下载/座舱助手") : it.note;
            if (s == Transfers.RUN && n.isEmpty()) n = it.done == 0 ? "正在核对文件…" : it.percent() + "%　" + Kit.size(it.done) + " / " + Kit.size(it.size) + (it.speed > 0 ? "　" + Kit.size(it.speed) + "/秒" : "");
            Kit.set(note, n);
            note.setTextColor(s == Transfers.BAD && !it.cancel ? Kit.RED : s == Transfers.DONE ? Kit.GOOD : Kit.SUB);
            String g = s == Transfers.ASK ? "替换" : s == Transfers.BAD ? it.done > 0 && it.done < it.size ? "接着传" : "重试" : s == Transfers.DONE ? apk() ? "在车机上安装" : it.up ? "" : "分享" : "";
            Kit.set(go, g);
            Kit.show(go, !g.isEmpty());
            Kit.set(off, it.live() ? "取消" : "清掉");
        }
    }

    private void jobs() {
        List<Transfers.Item> l = App.of(a).transfers.items();
        Collections.reverse(l);
        int done = 0;
        for (Transfers.Item i : l) if (i.up && i.state == Transfers.DONE) done++;
        if (done > doneBefore && shown) load();
        doneBefore = done;
        rows.keySet().retainAll(l);
        List<View> want = new ArrayList<>();
        for (Transfers.Item i : l) {
            Job j = rows.get(i);
            if (j == null) rows.put(i, j = new Job(i));
            j.update();
            want.add(j.box);
        }
        boolean same = want.size() == jobs.getChildCount();
        for (int i = 0; same && i < want.size(); i++) same = jobs.getChildAt(i) == want.get(i);
        if (same) return;
        jobs.removeAllViews();
        for (View v : want) jobs.addView(v, Kit.wide(8));
    }
}
