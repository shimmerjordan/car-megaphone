package com.cockpitlab.phone;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.cockpitlab.core.cap.Steps;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 采集：拿着手机照提示一步一步做。做完后包自己存到手机，加几张照片，再分享到电脑。 */
final class CapturePage extends Page {
    private static final String ROOT = "captures";
    private final Map<String, Pack> packs = new HashMap<>();
    /** 采集时车上已有的包。结束后多出来的就是新的 */
    private final Set<String> known = new HashSet<>();
    private final Object lock = new Object();
    private Map<String, Object> st = Json.map();
    private LinearLayout idle, busy, list, moves, ends;
    private TextView said, skipped, forgive, group, count, text, hint, next, adb, qnx, doing, stop, note, rest, none;
    private Thread puller;
    /** 发一次命令加一。命令发出前问来的旧状态不要 */
    private volatile int turn;
    private boolean was;
    /** 下面那几行小字什么时候可以再换 */
    private long calm;
    private String calmed = "";
    private String carId = "";
    private Pack picking;

    CapturePage(MainActivity a) { super(a); }

    @Override String title() { return "采集"; }

    // ------------------------------------------------------------ 搭界面

    @Override View build() {
        ScrollView s = new ScrollView(a);
        LinearLayout p = Kit.page(s);
        busy = Kit.col(a);
        idle = Kit.col(a);
        p.addView(busy, Kit.wide(0));
        p.addView(idle, Kit.wide(0));
        buildBusy();
        buildIdle();
        draw();
        return s;
    }

    /** 人坐在驾驶位上，一眼就要看清：字大，按钮大，换步骤时按钮不挪地方 */
    private void buildBusy() {
        LinearLayout h = Kit.row(a);
        group = Kit.text(a, "", 16, Kit.SUB, true);
        count = Kit.text(a, "", 18, Kit.SUB, true);
        count.setTypeface(Kit.digits);
        h.addView(group, Kit.share(0));
        h.addView(count);
        busy.addView(h, Kit.wide(8));
        text = Kit.text(a, "", 30, Kit.INK, true);
        text.setMinLines(2);
        busy.addView(text, Kit.wide(8));
        hint = Kit.text(a, "", 16, Kit.SUB, false);
        hint.setMinLines(2);
        busy.addView(hint, Kit.wide(6));
        next = Kit.button(a, "", Kit.MAIN, v -> { });
        next.setTextSize(22);
        next.setMinHeight(Kit.dp(110));
        busy.addView(next, Kit.wide(14));
        moves = Kit.row(a);
        moves.addView(Kit.button(a, "上一步", Kit.PLAIN, v -> go("back")), Kit.share(0));
        moves.addView(Kit.button(a, "跳过", Kit.PLAIN, v -> go("skip")), Kit.share(8));
        moves.addView(Kit.button(a, "跳过这组", Kit.PLAIN, v -> go("group")), Kit.share(8));
        busy.addView(moves, Kit.wide(10));
        adb = Kit.text(a, "", 16, Kit.LIVE, true);
        qnx = Kit.text(a, "", 14, Kit.SUB, false);
        doing = Kit.text(a, "", 14, Kit.SUB, false);
        busy.addView(adb, Kit.wide(18));
        busy.addView(qnx, Kit.wide(10));
        busy.addView(doing, Kit.wide(4));
        ends = Kit.row(a);
        note = Kit.button(a, "记一句", Kit.PLAIN, v -> say());
        rest = Kit.button(a, "剩下的不做了", Kit.PLAIN, v -> ask("剩下的动作都不做了？", "已经做过的都留着。", "不做了", "read"));
        ends.addView(note, Kit.share(0));
        ends.addView(rest, Kit.share(8));
        busy.addView(ends, Kit.wide(20));
        stop = Kit.button(a, "停下并保存", Kit.PLAIN, v -> ask("现在停下？", "已经录到和读到的会打成一个包。", "停下并保存", "stop"));
        busy.addView(stop, Kit.wide(8));
        TextView no = Kit.button(a, "不要这次的了", Kit.BAD, v -> ask("不要这次的了？", "这次录到的全部丢掉。", "丢掉", "cancel"));
        no.setBackground(null);
        busy.addView(no, Kit.wide(4));
    }

    private void buildIdle() {
        said = Kit.text(a, "", 16, Kit.GOOD, true);
        idle.addView(said, Kit.wide(8));
        idle.addView(Kit.text(a, "把车上的数录下来，弄清哪个是什么，在电脑上做仿真也用它。只读，不改车上任何东西。", 15, Kit.SUB, false), Kit.wide(8));
        skipped = Kit.text(a, "", 14, Kit.RED, false);
        idle.addView(skipped, Kit.wide(12));
        forgive = Kit.button(a, "这次再试试那几项", Kit.PLAIN, v -> send("do", "forgive"));
        idle.addView(forgive, Kit.wide(8));
        card("核对数据", "照着提示把车窗、车门、空调一样样开一次关一次，" + Steps.check().size() + " 步，约 15 分钟，没有的跳过。停在空地，P 挡，手刹拉好，车前车后不站人。", "开始核对", Kit.MAIN,
                () -> new AlertDialog.Builder(a).setTitle("都准备好了吗？").setMessage("车停在空地，P 挡，手刹拉好，车前车后没有人。\n门窗先都关好。")
                        .setPositiveButton("都好了，开始", (d, w) -> start("mode", "check")).setNegativeButton("还没有", null).show());
        card("停车采集", "照着提示做几十个小动作，约 10 分钟。停在空地，P 挡，手刹拉好，车前车后不站人。\n想读得更全，先在车机的开发者选项里打开 USB 调试，开始后车机屏幕会问一次，点允许。不开也能采。", "开始停车采集", Kit.PLAIN,
                () -> new AlertDialog.Builder(a).setTitle("都准备好了吗？").setMessage("车停在空地，P 挡，手刹拉好，车前车后没有人。\n投屏先停掉，录的是原车本来的样子。")
                        .setPositiveButton("都好了，开始", (d, w) -> start("mode", "park")).setNegativeButton("还没有", null).show());
        card("行车采集", "停着点开始，再正常开一段，到了停好再点停止。路上不用管它，也不要看手机，最长录一小时。", "开始行车采集", Kit.PLAIN, () -> start("mode", "drive"));
        card("补采", "还差几样东西时用。把收到的清单粘进来，照着读一遍。", "粘贴清单", Kit.PLAIN, this::paste);
        idle.addView(Kit.title(a, "采集包"), Kit.wide(30));
        none = Kit.text(a, "", 14, Kit.SUB, false);
        idle.addView(none, Kit.wide(4));
        list = Kit.col(a);
        idle.addView(list, Kit.wide(4));
    }

    private void card(String name, String why, String press, int kind, final Runnable go) {
        idle.addView(Kit.title(a, name), Kit.wide(24));
        idle.addView(Kit.text(a, why, 14, Kit.SUB, false), Kit.wide(4));
        idle.addView(Kit.button(a, press, kind, v -> go.run()), Kit.wide(10));
    }

    // ------------------------------------------------------------ 和车机说话

    private void go(String what) { send("do", what); }

    /** 采完会自己把包存到手机。要的权限现在就问，别等人走开了才弹出来 */
    private void start(Object... how) {
        a.askBoth();
        List<Object> l = new ArrayList<>(Arrays.<Object>asList("do", "start"));
        l.addAll(Arrays.asList(how));
        send(l.toArray());
    }

    private void send(final Object... kv) {
        turn++;
        link.ask(c -> c.post("/api/capture", Json.map(kv)), m -> { turn++; take(m); poke(); }, e -> { turn++; link.toast(Link.say(e)); poke(); });
    }

    private void ask(String title, String why, String yes, final String what) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(why).setPositiveButton(yes, (d, w) -> go(what)).setNegativeButton("接着采", null).show();
    }

    private EditText edit(int lines) {
        EditText e = new EditText(a);
        e.setTextSize(16);
        e.setTextColor(Kit.INK);
        e.setHintTextColor(Kit.OFF);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (lines > 1 ? InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS : 0));
        e.setMinLines(lines);
        e.setMaxLines(12);
        e.setGravity(Gravity.TOP);
        return e;
    }

    private View inset(View v) {
        LinearLayout b = Kit.col(a);
        b.setPadding(Kit.dp(22), Kit.dp(8), Kit.dp(22), 0);
        b.addView(v, Kit.wide(0));
        return b;
    }

    private void say() {
        final EditText e = edit(1);
        e.setHint("比如：刚才错挂成了 N");
        AlertDialog x = new AlertDialog.Builder(a).setTitle("记一句").setView(inset(e)).setPositiveButton("记下", (d, w) -> {
            if (e.getText().toString().trim().isEmpty()) return;
            send("do", "note", "text", e.getText().toString().trim());
        }).setNegativeButton("取消", null).create();
        // 直接弹出键盘，少点一下
        x.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        x.show();
        e.requestFocus();
    }

    private void paste() {
        final EditText e = edit(6);
        e.setHint("一行一样，例如\nqnx pidin ar\nfile /vendor/etc/…");
        ClipData c = a.getSystemService(ClipboardManager.class).getPrimaryClip();
        CharSequence t = c == null || c.getItemCount() == 0 ? null : c.getItemAt(0).coerceToText(a);
        // 剪贴板里正好是清单才替用户填上，别的内容不往里放
        if (t != null && t.toString().trim().matches("(?s)(#|qnx |adb |file /|dir /|prop 0x|props).*")) e.setText(t.toString().trim());
        new AlertDialog.Builder(a).setTitle("补采清单").setView(inset(e)).setPositiveButton("照着读", (d, w) ->
                start("mode", "extra", "list", new ArrayList<Object>(Arrays.asList(e.getText().toString().split("\n"))))).setNegativeButton("取消", null).show();
    }

    @Override void show() {
        final Thread t = new Thread(this::pull, "capture");
        puller = t;
        t.setDaemon(true);
        t.start();
    }

    @Override void hide() { puller = null; poke(); }

    private void poke() { synchronized (lock) { lock.notifyAll(); } }

    private void pull() {
        final Thread me = Thread.currentThread();
        while (puller == me) {
            long nap = 1000;
            CarClient c = link.client;
            final int t = turn;
            if (c != null) try {
                final Map<String, Object> m = c.get("/api/capture", 6000);
                if (!Json.str(m, "phase", "idle").equals("idle")) nap = 350;
                link.ui.post(() -> { if (puller == me && t == turn) take(m); });
            } catch (CarClient.ApiError e) {
                if (e.code == 404) link.ui.post(() -> { if (puller == me) take(Json.map("phase", "idle", "said", "车机上的座舱工坊是旧版本，还没有采集。先把车机上的更新到新版")); });
                nap = 3000;
            } catch (java.io.IOException | RuntimeException e) { nap = 1500; }
            synchronized (lock) { try { if (puller == me) lock.wait(nap); } catch (InterruptedException e) { return; } }
        }
    }

    private void take(Map<String, Object> m) {
        st = m;
        String ph = Json.str(m, "phase", "idle");
        if (ph.equals("steps") || ph.equals("drive") || ph.equals("read")) {
            was = true;
            known.clear();
            for (Object o : Json.arr(m.get("packs"))) known.add(Json.str(Json.obj(o), "name", ""));
        }
        draw();
        if (!ph.equals("idle") || !was) return;
        was = false;
        // 刚采完：新的那个包直接存到手机，省得再点
        for (Object o : Json.arr(m.get("packs"))) {
            Pack p = packs.get(Json.str(Json.obj(o), "name", ""));
            if (p != null && !known.contains(p.name) && p.job == null) p.fetch();
        }
    }

    // ------------------------------------------------------------ 刷新

    @Override void update() {
        String id = link.car == null ? "" : link.car.id;
        if (!id.equals(carId)) {
            carId = id;
            st = Json.map();
            was = false;
            known.clear();
            packs.clear();
            list.removeAllViews();
            draw();
        }
        for (Pack p : packs.values()) p.update();
    }

    private static String clock(long ms) { return String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60); }

    private void draw() {
        String ph = Json.str(st, "phase", "idle");
        boolean on = !ph.equals("idle"), steps = ph.equals("steps"), drive = ph.equals("drive"), read = ph.equals("read"), check = Json.str(st, "mode", "").equals("check"), wait = Json.str(st, "adb", "").startsWith("等");
        Kit.show(busy, on);
        Kit.show(idle, !on);
        busy.setKeepScreenOn(on);
        if (on) {
            Map<String, Object> s = Json.obj(st.get("step"));
            boolean auto = Json.bool(s, "auto", false), hold = Json.bool(s, "settling", false);
            Kit.set(group, steps ? Json.str(s, "group", "") : Json.str(st, "title", ""));
            Kit.set(count, steps ? (int) Json.num(s, "i", 0) + " / " + (int) Json.num(s, "n", 0) : clock((long) Json.num(st, "elapsed", 0)));
            Kit.set(text, steps ? Json.str(s, "text", "") : drive ? "正在录，正常开车就行" : read ? check ? "正在收尾" : "正在读参数" : "正在打包");
            Kit.set(hint, steps ? Json.str(s, "hint", "") : drive ? "路上不用管它，也不要看手机。到了停好再点停止。" : read ? check ? "不到一分钟，车机别熄火。" : "还要几分钟。人可以离开，车机别熄火。" : "马上就好");
            Kit.show(next, steps || drive || read && wait);
            if (steps) key(auto ? "不用按，还剩 " + (int) Json.num(s, "left", 0) + " 秒" : hold ? "记下了…" : "做完了，下一步", Kit.MAIN, !auto && !hold, "next");
            else if (drive) key("停好了，停止并保存", Kit.MAIN, true, "stop");
            else key("不等了，跳过这部分", Kit.PLAIN, true, "skip");
            Kit.show(moves, steps);
            Kit.show(ends, steps || drive);
            Kit.show(rest, steps);
            Kit.show(stop, steps || read);
            String a = Json.str(st, "adb", ""), q = Json.str(st, "qnx", ""), one = Json.str(st, "nowApp", ""), two = Json.str(st, "nowQnx", "");
            Kit.set(adb, wait ? "车机屏幕上弹出了“允许 USB 调试”，去点一下允许" : a);
            Kit.show(adb, !a.isEmpty());
            // 连没连上马上说。行数、正在读哪一项三秒才换一次，不然一直在跳，晃眼
            long up = SystemClock.elapsedRealtime();
            if (!calmed.equals(ph + q) || up >= calm) {
                calmed = ph + q;
                calm = up + 3000;
                int n = (int) Json.num(st, "qnxLines", 0), ok = (int) Json.num(st, "ok", 0), bad = (int) Json.num(st, "bad", 0);
                Kit.set(qnx, q + (n > 0 ? "，已录 " + n + " 行" : ""));
                qnx.setTextColor(q.contains("没连上") ? Kit.RED : Kit.SUB);
                Kit.show(qnx, !q.isEmpty());
                String now = one.isEmpty() ? two : two.isEmpty() ? one : one + "、" + two;
                StringBuilder also = new StringBuilder();
                for (Object o : Json.arr(st.get("others"))) also.append(o).append('\n');
                Kit.set(doing, also + (now.isEmpty() ? "" : "正在读 " + now + "\n") + (ok + bad == 0 ? "" : "读到 " + ok + " 项" + (bad == 0 ? "" : "，没读到 " + bad + " 项")));
                Kit.show(doing, doing.length() > 0);
            }
        } else {
            calmed = "";
            Map<String, Object> tell = Json.obj(st.get("tell"));
            String t = Json.str(st, "said", ""), id = Json.str(tell, "id", ""), no = Json.str(tell, "why", "");
            if (Json.bool(tell, "busy", false)) t = "正在发给作者";
            else if (!id.isEmpty()) t = "已发给作者，编号 " + id;
            else if (!no.isEmpty()) t = "没有发出去：" + no;
            Kit.set(said, t);
            said.setTextColor(t.startsWith("已存好") || t.startsWith("已发给") ? Kit.GOOD : t.startsWith("采集中断") ? Kit.RED : Kit.INK);
            Kit.show(said, !t.isEmpty());
            int k = (int) Json.num(st, "skipped", 0);
            Kit.set(skipped, "之前读到其中 " + k + " 项时车机重启过，现在会跳过它们。");
            Kit.show(skipped, k > 0);
            Kit.show(forgive, k > 0);
        }
        rows();
    }

    private void key(String s, int kind, boolean on, final String what) {
        Kit.set(next, s);
        String now = kind + "" + on;
        if (!now.equals(next.getTag())) { Kit.paint(next, kind, on); next.setTag(now); }
        next.setOnClickListener(v -> {
            // 先变灰再发，手快点两下也只算一下
            if (what.equals("next")) key("记下了…", Kit.MAIN, false, "next");
            go(what);
        });
    }

    // ------------------------------------------------------------ 采集包

    private void rows() {
        List<Object> l = Json.arr(st.get("packs"));
        Kit.set(none, l.isEmpty() ? "还没有。" : "存到手机后点“分享”，传到电脑上。\n仪表每一页、HUD、中控各拍一张加进去，仿真就照着画。");
        List<View> want = new ArrayList<>();
        Set<String> there = new HashSet<>();
        for (Object o : l) {
            String n = Json.str(Json.obj(o), "name", "");
            Pack p = packs.get(n);
            if (p == null) packs.put(n, p = new Pack(n, (long) Json.num(Json.obj(o), "size", 0), (long) Json.num(Json.obj(o), "at", 0)));
            there.add(n);
            p.update();
            want.add(p.box);
        }
        packs.keySet().retainAll(there);
        boolean same = want.size() == list.getChildCount();
        for (int i = 0; same && i < want.size(); i++) same = list.getChildAt(i) == want.get(i);
        if (same) return;
        list.removeAllViews();
        for (View v : want) list.addView(v, Kit.wide(10));
    }

    /** 车上的一个包：存到手机、加照片、分享、从车上删掉 */
    private final class Pack {
        final String name, about;
        final long size;
        final LinearLayout box = Kit.col(a);
        final TextView info = Kit.text(a, "", 14, Kit.SUB, false), go, pics, mail;
        final ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        Transfers.Item job;
        Photos.Mixed mixed;
        String working = "", trouble = "";

        Pack(String name, long size, long at) {
            this.name = name;
            this.size = size;
            about = Kit.size(size) + "　" + new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(at));
            box.setBackground(Kit.box(Kit.PANEL, 6));
            box.setPadding(Kit.dp(14), Kit.dp(12), Kit.dp(14), Kit.dp(12));
            LinearLayout h = Kit.row(a);
            h.addView(Kit.oneLine(Kit.text(a, name, 16, Kit.INK, true)), Kit.share(0));
            TextView del = Kit.button(a, "删除", Kit.PLAIN, v -> new AlertDialog.Builder(a).setTitle("从车机上删掉这个包？").setMessage(name + "\n已经存到手机上的不受影响。")
                    .setPositiveButton("删除", (d, w) -> send("do", "delete", "name", name)).setNegativeButton("取消", null).show());
            del.setBackground(null);
            del.setTextColor(Kit.SUB);
            del.setMinHeight(Kit.dp(42));
            h.addView(del);
            box.addView(h);
            box.addView(info, Kit.wide(0));
            bar.setMax(100);
            bar.setProgressTintList(ColorStateList.valueOf(Kit.INK));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(Kit.OFF));
            box.addView(bar, Kit.at(Kit.FULL, 6, 0, 0, 8, 0, 0));
            LinearLayout b = Kit.row(a);
            pics = Kit.button(a, "加照片", Kit.PLAIN, v -> { picking = this; a.pickPhotos(); });
            go = Kit.button(a, "", Kit.PLAIN, v -> act());
            b.addView(pics, Kit.share(0));
            b.addView(go, Kit.share(8));
            box.addView(b, Kit.wide(10));
            // 从车机上发，要车机能上网。照片是存到手机以后加的，不在里面
            mail = Kit.button(a, "让车机发给作者", Kit.PLAIN, v -> new AlertDialog.Builder(a).setTitle("发给作者？").setMessage("里面是车机的日志和总线上的数，车架号、位置、电话都涂掉了。")
                    .setPositiveButton("发送", (d, w) -> send("do", "tell", "name", name)).setNegativeButton("取消", null).show());
            box.addView(mail, Kit.wide(8));
        }

        void fetch() {
            a.askBoth();
            job = App.of(a).transfers.download(ROOT, name, size);
        }

        private void act() {
            if (job == null) fetch();
            else if (job.live()) App.of(a).transfers.cancel(job);
            else if (job.state != Transfers.DONE) App.of(a).transfers.again(job, false);
            else if (mixed != null) ShareProvider.share(a, mixed.uri, mixed.name);
            else ShareProvider.share(a, job.saved, name);
        }

        void add(final List<Uri> l) {
            final App app = App.of(a);
            final Uri from = mixed != null ? mixed.uri : job.saved;
            working = "正在合并…";
            trouble = "";
            update();
            link.io.execute(() -> {
                Photos.Mixed m = null;
                String bad = "";
                try { m = Photos.mix(app, from, name, l, s -> link.ui.post(() -> { working = s; update(); })); }
                catch (java.io.IOException | RuntimeException e) { bad = Link.say(e); }
                final Photos.Mixed got = m;
                final String why = got != null && got.bad > 0 ? "有 " + got.bad + " 张打不开，没有加进去" : bad;
                link.ui.post(() -> { working = ""; trouble = why; if (got != null) mixed = got; update(); });
            });
        }

        void update() {
            int s = job == null ? -1 : job.state;
            boolean live = job != null && job.live(), done = s == Transfers.DONE, work = !working.isEmpty();
            Kit.set(info, work ? working : !trouble.isEmpty() ? trouble : live ? job.note.isEmpty() ? "正在存到手机　" + job.percent() + "%" : job.note
                    : done ? "已存到手机的 下载/座舱助手" + (mixed == null ? "" : "\n加了 " + mixed.all + " 张照片：" + mixed.name) : job != null ? job.note : about);
            info.setTextColor(!work && (!trouble.isEmpty() || s == Transfers.BAD && !job.cancel) ? Kit.RED : done && !work ? Kit.GOOD : Kit.SUB);
            Kit.show(bar, live);
            if (live) bar.setProgress(job.percent());
            Kit.show(pics, done);
            Kit.show(mail, Json.bool(Json.obj(st.get("tell")), "on", false));
            Kit.set(go, job == null ? "存到手机" : live ? "取消" : done ? "分享" : "接着存");
            String k = done + "" + work;
            if (k.equals(go.getTag())) return;
            go.setTag(k);
            Kit.paint(go, done ? Kit.MAIN : Kit.PLAIN, !work);
            Kit.paint(pics, Kit.PLAIN, !work);
        }
    }

    /** 选完照片回来 */
    void photos(List<Uri> l) {
        Pack p = picking;
        picking = null;
        if (l.isEmpty()) return;
        if (p == null || p.job == null || p.job.saved == null) link.toast("先把采集包存到手机，再加照片");
        else p.add(l);
    }
}
