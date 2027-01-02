package com.car.talk.link;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 在线更新，两个 App 共用。新版发在 GitHub Releases，一次发布里同时有车机端和手机端，版本号一样。
 *
 * 怎么下见 {@link Down}。安装器读不了软件自己的目录，要靠 {@link Give} 递过去。
 * 车机端有两个包：平常的，和带着全部音色的（full，大很多）。版本、代码都一样，更新时由用户挑。
 *
 * 内测版单独一条线：全放在标签叫 {@link #BETA} 的那一个发布里，不标成最新，装着正式版的问不到它。
 * 装着内测版的两边都问，哪边新用哪边，所以正式版发布了，它们也跟着换成正式版。
 *
 * 换之前核对三样：文件的 SHA-256、包名、签名和现在装着的是不是同一把密钥。
 * 核对完能自己换就自己换（见 {@link Shell}），换不了的才交给系统安装器：安卓 8，或者新版动了清单。
 */
public final class Update {
    private static final String TAG = "Update", TYPE = "application/vnd.android.package-archive";
    /** 1.8.0 pre1 和更早的只认 CarTalk- 开头的，发布时给它们带一份到 2027-01-12，见 tools/publish.sh。两份内容一样 */
    private static final Pattern NAME = Pattern.compile("(?:car-megaphone|CarTalk)-(car|phone)-(\\d+(?:\\.\\d+)+)\\.apk");
    /** 带全部音色的车机端。1.10.4 和更早的不认识这个名字，拿到的是平常的那个 */
    private static final Pattern FULL = Pattern.compile("car-megaphone-(car)-voices-(\\d+(?:\\.\\d+)+)\\.apk");

    public interface Ear {
        /** 开始查、开始下、有了结果时叫一声；进度让界面自己来问 */
        void changed();
        /** 点了「更新」，已经下好、核对过。@param f 空 = 已经放好，重启就是新版；不然这个安装包得交给别人去装 */
        void got(File f);
    }

    /** 最近一次更换桌面名称或图标的版本 */
    private static final int LAUNCHER = 11060;
    /** 从这一版起安装包叫 car-megaphone。更早的叫 CarTalk，2027-01-12 起不再发布，见 tools/publish.sh */
    private static final int NAMED = 10810;
    /** 请换新安装包的提示，关掉以后隔多久再问 */
    private static final long MOVE_MS = 20 * 3600_000L;

    /** 内测版放在哪个标签下。标签不变，里面的安装包换成新的，见 tools/publish.sh */
    private static final String BETA = "beta-latest";

    /** 从「安装未知应用」那一页回来时的编号 */
    public static final int ASK = 71;

    /** 安装包叫什么。@param who car / phone */
    public static String apk(String who, String ver) { return "car-megaphone-" + who + "-" + ver + ".apk"; }
    /** 这一版的文件在哪里下，接在 {@link Down#WEB} 或 {@link Down#CNB} 后面 */
    private static String path(String ver, String file) { return "releases/download/" + (AppVersion.beta(ver) ? BETA : "v" + ver) + "/" + file; }
    /** 在浏览器里下安装包的地址 */
    public static String page(String who, String ver) { return Down.WEB + path(ver, apk(who, ver)); }

    private final Context app;
    private final SharedPreferences sp;
    private final String who, pkg;
    private final boolean self;
    private final Ear ear;
    /** 空 / check 正在查 / get 正在下 / bad 没成，原因在 why / swap 新版放好了，等着重启 */
    private volatile String state = "", why = "";
    private volatile Down net = new Down();
    private Thread job;
    /** 正在做的是打开软件时顺便查的：不显示，没查成也不出声 */
    private boolean hush;
    private Runnable next;
    private boolean handing;
    /** 第几次打开界面；哪一次查成过；哪一次点过忽略。查一次两个安装包都有了，所以前两个是共用的 */
    private static volatile int opening, asked;
    private volatile int later;
    /** 换上以后没起来的那一版，没有就是 0 */
    private volatile int fell;
    private String sysName = "";
    private boolean sys;
    /** 桌面名称或图标还是旧的：自己换上新版时，系统里装着的那份没有动，要重新安装一次图标才变 */
    private final boolean old;
    /** 系统里装着的还是 CarTalk 那时候的安装包。万一退回它，它认不出新名字，就再也找不到更新了，所以要请用户重新安装一次 */
    private final boolean cartalk;

    /** @param who 管哪一个安装包：car 车机端 / phone 手机端。手机也能替车机下载 */
    public Update(Context c, String who, Ear ear) {
        app = c.getApplicationContext();
        sp = app.getSharedPreferences("update", Context.MODE_PRIVATE);
        this.who = who;
        this.ear = ear;
        pkg = "car".equals(who) ? "com.car.talk" : "com.car.talk.phone";
        self = pkg.equals(app.getPackageName());
        int bad = self ? runs().bad() : 0;
        fell = bad > AppVersion.CODE ? bad : 0;             // 已经跑着更新的了，以前哪一版没起来就不用再提
        int base = LAUNCHER;
        try { base = app.getPackageManager().getPackageInfo(pkg, 0).versionCode; } catch (PackageManager.NameNotFoundException ignore) { }
        boolean swapped = self && runs().now() == AppVersion.CODE;
        old = swapped && base < LAUNCHER;
        cartalk = legacy(swapped, base);
    }

    static boolean legacy(boolean swapped, int base) { return swapped && base > 0 && base < NAMED; }

    private Runs runs() { return runs(app); }
    private static Runs runs(Context c) { return new Runs(new File(c.getNoBackupFilesDir(), "run")); }

    /** 现在跑的是哪一份，写进日志用 */
    public static String about(Context c) { return runs(c).toString(); }

    // ---------------------------------------------------------------- 给界面

    /**
     * @param now 对方现在是哪一版
     * @return ver 不为空 = 有新版，和 now 都是给人看的写法。beta = now 是内测版。ask = 该弹窗问了；skip = 点过「忽略此版本」；fell = 换过，没起来；
     *         state 比上面多一个 ready = 下好了；sys = 下好的这个得走系统安装器；old = 桌面名称或图标还是旧的
     *         cartalk = 装着的还是 CarTalk 的旧安装包；move = 该弹窗请人换了
     *         size 平常的那个包多大；full 带全部音色的多大，没有就是 0；big = 正在下、下好的是带音色的；like = 上次挑的是带音色的
     */
    public JSONObject json(String now) {
        JSONObject o = new JSONObject(), r = release(), p = pick(r), full = full(r), small = r.optJSONObject(who);
        String v = r.optString("ver"), s = state;
        boolean has = p != null && now.length() > 0 && newer(v, now), got = has && whole(p),
                skip = has && v.equals(sp.getString("skip." + who, "")), bad = has && fell > 0 && v.equals(fellName());
        if (s.length() == 0 && got) s = "ready";
        try {
            o.put("now", AppVersion.show(now)).put("beta", AppVersion.beta(now)).put("ver", has ? AppVersion.show(v) : "").put("notes", has ? r.optString("notes") : "").put("at", sp.getLong("at", 0))
                    .put("state", s).put("why", why).put("size", has && small != null ? small.optLong("size") : 0).put("done", net.done)
                    .put("full", has && full != null ? full.optLong("size") : 0).put("big", has && p == full).put("like", sp.getBoolean("full", false))
                    .put("ask", has && !skip && !bad && later != opening && (got || asked == opening) && (s.length() == 0 || s.equals("ready")))
                    .put("skip", skip).put("fell", bad).put("sys", s.equals("ready") && sys(file(p))).put("old", old)
                    .put("cartalk", cartalk).put("move", cartalk && Math.abs(System.currentTimeMillis() - sp.getLong("move", 0)) > MOVE_MS);          // 车机刚开机时钟可能不准，往前往后都算
        } catch (JSONException ignore) { }
        return o;
    }

    /**
     * 界面好好地画出来了。再跑一会儿没事，就算换成功了。
     * @return 换过版本以后第一次打开，要告诉用户的一句话；没有就是空
     */
    public String shown() {
        runs().shown(AppVersion.CODE);
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() { runs().steady(AppVersion.CODE); clean(); }
        }, Runs.STEADY);
        int ran = sp.getInt("ran", 0);
        String s = fell > 0 && fell != sp.getInt("fell", 0) ? AppVersion.show(fellName()) + " 启动失败，已退回 " + AppVersion.TEXT
                : ran > 0 && ran < AppVersion.CODE ? "已更新到 " + AppVersion.TEXT : "";
        sp.edit().putInt("ran", AppVersion.CODE).putInt("fell", fell).apply();
        return s;
    }

    /** 没起来的那一版叫什么，放上去的时候记下的：代号里看不出来 */
    private String fellName() {
        String s = sp.getString("put", "");
        return s.startsWith(fell + " ") ? s.substring(s.indexOf(' ') + 1) : "新版";
    }

    private JSONObject release() {
        try { return new JSONObject(sp.getString("release", "{}")); } catch (JSONException e) { return new JSONObject(); }
    }
    /** 这一回要的是哪个包 */
    private JSONObject pick(JSONObject r) {
        JSONObject f = r.optBoolean("big") ? full(r) : null;
        return f == null ? r.optJSONObject(who) : f;
    }
    /** 带全部音色的，只有车机端有 */
    private JSONObject full(JSONObject r) { return who.equals("car") ? r.optJSONObject("full") : null; }
    private File file(JSONObject p) { return new File(Give.dir(app), p.optString("name")); }
    private boolean whole(JSONObject p) { File f = file(p); return f.isFile() && f.length() == p.optLong("size"); }

    /** 用户点的那件事还没做完，或者刚下好、正交给别人 */
    public synchronized boolean busy() { return job != null && !hush || handing; }

    /** 下好的这个，要人在系统安装器里点一下 */
    public boolean tap() {
        File f = ready();
        return f != null && sys(f);
    }

    /** 下好、核对过的安装包；没有就是 null */
    public File ready() {
        JSONObject p = pick(release());
        return p != null && whole(p) ? file(p) : null;
    }

    /** a 比 b 新。一段一段按数字比，1.10.0 比 1.9.9 新 */
    public static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int m = part(x, i), n = part(y, i);
            if (m != n) return m > n;
        }
        return false;
    }
    private static int part(String[] a, int i) {
        try { return i < a.length ? Integer.parseInt(a[i].replaceAll("\\D.*$", "")) : 0; } catch (NumberFormatException e) { return 0; }
    }

    // ---------------------------------------------------------------- 查、下

    /** 界面打开了：查一次有没有新版 */
    public void open() {
        opening++;
        run("check", true, new Work() { @Override public void go() throws IOException { look(); } });
    }

    /** 用户点了「检查更新」 */
    public void check() {
        run("check", false, new Work() { @Override public void go() throws IOException { look(); } });
    }

    /** 挑哪个包：big = 带全部音色的。挑完接着 {@link #go}。已经在下了的不换 */
    public void want(boolean big) {
        if (!who.equals("car")) return;
        synchronized (this) { if (job != null && !hush) return; }
        sp.edit().putBoolean("full", big).putString("release", mark(release(), big).toString()).apply();
    }
    private static JSONObject mark(JSONObject r, boolean big) {
        try { return r.put("big", big && r.has("full")); } catch (JSONException e) { return r; }
    }

    /** 点了「更新」：没下的先下，断过就接着下，下好就换上。换不了的交给 {@link Ear#got} */
    public void go() {
        later = opening;
        run("get", false, new Work() { @Override public void go() throws IOException { place(fetch()); } });
    }

    /** 这次不更，下次打开再问 */
    public void later() { later = opening; ear.changed(); }

    /** 这一版不要再问了。设置里还是能更新 */
    public void skip() {
        sp.edit().putString("skip." + who, release().optString("ver")).apply();
        ear.changed();
    }

    /** 请换新安装包的提示看过了，今天不再弹 */
    public void moved() {
        sp.edit().putLong("move", System.currentTimeMillis()).apply();
        ear.changed();
    }

    public void cancel() { net.cancel(); }

    private interface Work { void go() throws IOException; }

    private synchronized void run(final String what, final boolean quiet, final Work w) {
        if (state.equals("swap")) return;
        if (job != null) {
            if (quiet || !hush) return;                     // 用户点的那一件还没做完
            why = "";
            state = what;
            if (what.equals("check")) hush = false;         // 本来就在查，改成有结果要出声的
            else {
                next = new Runnable() { @Override public void run() { Update.this.run(what, false, w); } };
                cancel();
            }
            ear.changed();
            return;
        }
        net = new Down();
        hush = quiet;
        why = "";
        state = quiet ? "" : what;
        job = new Thread(new Runnable() {
            @Override public void run() {
                String bad = "";
                try { w.go(); }
                catch (IOException e) {
                    Log.w(TAG, "没成: " + e);
                    bad = net.quit ? "" : Down.say(e);
                }
                Runnable n;
                boolean hand;
                synchronized (Update.this) {
                    n = next;
                    next = null;
                    hand = handing = n == null && what.equals("get") && bad.length() == 0 && !net.quit;
                    job = null;
                    if (n == null && !state.equals("swap")) {
                        why = hush ? "" : bad;
                        state = why.length() > 0 ? "bad" : "";
                    }
                }
                if (n != null) { n.run(); return; }
                ear.changed();
                if (!hand) return;
                try { ear.got(ready()); } finally { synchronized (Update.this) { handing = false; } }
            }
        }, "update");
        job.start();
        ear.changed();
    }

    /**
     * 查指定版本时不动正常更新的进度。优先走国内 CNB 加速通道，不通时自动回退 GitHub 两条官方通路。
     * @param want 哪一版；空 = 最新的正式版；{@link #BETA} = 最新的内测版
     */
    static JSONObject find(Down down, final String who, final String want) throws IOException {
        final boolean latest = want.isEmpty(), beta = want.equals(BETA);
        /* 内测的那份换了个名字：镜像上万一把它当成最新的正式版，问 update.json 的也读不到它 */
        String list = beta || AppVersion.beta(want) ? "beta.json" : "update.json";
        String tail = latest ? "releases/latest/download/" + list : beta ? "releases/download/" + BETA + "/" + list : path(want, list);
        String cnb = Down.CNB + tail;
        String api = Down.API + "releases/" + (latest ? "latest" : "tags/" + (beta || AppVersion.beta(want) ? BETA : "v" + want));
        String web = Down.WEB + tail;
        return down.first(new Down.Request<JSONObject>() {
            @Override public JSONObject read(Down lane, String url) throws IOException {
                try {
                    JSONObject data = new JSONObject(lane.text(url));
                    JSONObject r = url.startsWith(Down.API) ? fromApi(data) : fromWeb(data);
                    String v = r.optString("ver");
                    JSONObject p = r.optJSONObject(who);
                    /* 内测版万一被标成了最新的正式版，也不要它：没说要试的人不该收到 */
                    if (!v.matches("[0-9]+(?:[.][0-9]+){2,3}") || (latest || beta ? AppVersion.beta(v) != beta : !v.equals(want)) || p == null || p.optLong("size") <= 0)
                        throw new Down.Bad("没有找到对应版本的安装包");
                    String name = p.optString("name");
                    if (!name.equals(apk(who, v)) && !name.equals("CarTalk-" + who + "-" + v + ".apk"))
                        throw new Down.Bad("安装包名称与版本不符");
                    if (!latest && !p.optString("sha").matches("[0-9a-fA-F]{64}")) throw new Down.Bad("没有找到文件校验信息");
                    return r;
                } catch (JSONException e) { throw new Down.Bad("GitHub 返回异常，请稍后再试"); }
            }
        }, cnb, api, web);
    }

    /** 装着内测版的先问内测的，再问正式的，哪边新用哪边。有一边没问到，另一边又没有新的，就说没问到 */
    static JSONObject newest(Down down, String who, boolean beta, String now) throws IOException {
        JSONObject r = null;
        IOException bad = null;
        for (String want : beta ? new String[]{BETA, ""} : new String[]{""}) {
            try {
                JSONObject x = find(down, who, want);
                if (r == null || newer(x.optString("ver"), r.optString("ver"))) r = x;
            } catch (IOException e) {
                if (down.quit) throw e;
                Log.w(TAG, (want.isEmpty() ? "正式版" : "内测版") + "没问到: " + e);
                bad = e;
            }
        }
        if (bad != null && (r == null || !newer(r.optString("ver"), now))) throw bad;
        return r;
    }

    private void look() throws IOException {
        JSONObject r = newest(net, who, AppVersion.BETA, AppVersion.NAME);
        String v = r.optString("ver");
        Log.i(TAG, "GitHub 上最新是 " + v);
        JSONObject had = release();
        if (v.equals(had.optString("ver"))) mark(r, had.optBoolean("big"));          // 挑过的还算数，下了一半的才接得上
        sp.edit().putString("release", r.toString()).putLong("at", System.currentTimeMillis()).apply();
        asked = opening;
        clean();
    }

    /** 接口的回答里只挑我们要的 */
    static JSONObject fromApi(JSONObject r) throws JSONException {
        JSONArray a = r.optJSONArray("assets");
        boolean beta = r.optString("tag_name").equals(BETA);
        String ver = beta ? "" : r.optString("tag_name").replaceFirst("^v", "");
        /* 内测的标签里没有版本号，看安装包的名字。前几次的还留在里面，要最新的那一版 */
        for (int i = 0; beta && a != null && i < a.length(); i++) {
            Matcher m = NAME.matcher(a.getJSONObject(i).optString("name"));
            if (m.matches() && (ver.length() == 0 || newer(m.group(2), ver))) ver = m.group(2);
        }
        JSONObject o = new JSONObject().put("ver", ver).put("notes", plain(r.optString("body")));
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.getJSONObject(i);
            Matcher m = NAME.matcher(x.optString("name")), f = FULL.matcher(x.optString("name"));
            if (beta && !(m.matches() && m.group(2).equals(ver))) continue;
            if (f.matches()) { o.put("full", asset(x)); continue; }
            if (!m.matches() || o.has(m.group(1)) && m.group().startsWith("CarTalk")) continue;
            o.put(m.group(1), asset(x));
        }
        return o;
    }
    /** 发布页上的说明是照网页的写法写的，改回原来的字。怎么改过去的见 tools/version.sh 的 page */
    static String plain(String body) {
        return body.replace("\r", "").replace("\u200b", "").replace("\\~", "~").replaceAll("<(https?://[^<>\\s]+)>", "$1").replaceAll("\n{2,}", "\n").replaceAll("\n(\\d[^\n]* 的改动：\n)", "\n\n$1").trim();
    }
    /** 接口里的一个附件 → {name, size, sha, api} */
    static JSONObject asset(JSONObject x) throws JSONException {
        String d = x.optString("digest");
        return new JSONObject().put("name", x.optString("name")).put("size", x.optLong("size")).put("sha", d.startsWith("sha256:") ? d.substring(7) : "").put("api", x.optString("url"));
    }

    /** 发布时附带的 update.json（内测版是 beta.json），内容一样，只是没有接口地址 */
    static JSONObject fromWeb(JSONObject r) throws JSONException {
        JSONObject o = new JSONObject().put("ver", r.optString("ver")).put("notes", r.optString("notes"));
        for (String k : new String[]{"car", "phone"}) {
            JSONObject x = r.optJSONObject(k);
            if (x != null && NAME.matcher(x.optString("name")).matches()) o.put(k, x);
        }
        JSONObject f = r.optJSONObject("full");
        if (f != null && FULL.matcher(f.optString("name")).matches()) o.put("full", f);
        return o;
    }

    private PackageInfo fetch() throws IOException {
        JSONObject r = release(), p = pick(r);
        if (p == null) throw new Down.Bad("请先检查更新");
        File f = file(p), part = new File(f.getPath() + ".part");
        long size = p.optLong("size");
        if (whole(p)) return verify(f, p);
        if (f.getParentFile().getUsableSpace() < size * 3 + (50 << 20)) throw new Down.Bad("存储空间不足，请先清理");
        String tail = path(r.optString("ver"), p.optString("name"));
        net.get(part, size, Down.CNB + tail, p.optString("api"), Down.WEB + tail);
        f.delete();
        if (!part.renameTo(f)) throw new Down.Bad("保存失败，请检查存储空间");
        Log.i(TAG, "下好了 " + f.getName());
        return verify(f, p);
    }

    /** 仓库里的一个文字文件。内测版先看内测的分支，没有再看主干。出错时的话能直接给人看 */
    public static String repo(String path) throws IOException {
        if (AppVersion.BETA) try { return repo("beta", path); } catch (IOException e) { Log.w(TAG, path + " 内测的分支上没取到: " + e); }
        return repo("main", path);
    }
    /** 优先走国内 CNB 镜像，不通再走 GitHub */
    private static String repo(String branch, String path) throws IOException {
        try { return Down.text(null, Down.CNB + "git/raw/" + branch + "/" + path, "text/plain"); }
        catch (IOException e0) {
            Log.w(TAG, path + " CNB 那条不行: " + e0);
            try { return Down.text(null, Down.API + "contents/" + path + "?ref=" + branch, "application/vnd.github.raw"); }
            catch (IOException e) {
                Log.w(TAG, path + " 接口那条不行: " + e);
                try { return Down.text(null, "https://raw.githubusercontent.com/" + Down.REPO + "/" + branch + "/" + path, "text/plain"); }
                catch (IOException e2) { throw new IOException(Down.say(e)); }
            }
        }
    }

    // ---------------------------------------------------------------- 核对、换上

    private PackageInfo verify(File f, JSONObject p) throws IOException { return verify(f, p, false); }

    @SuppressWarnings("deprecation")
    private PackageInfo verify(File f, JSONObject p, boolean reinstall) throws IOException {
        try {
            String want = p == null ? "" : p.optString("sha");
            if (want.length() > 0 && !want.equalsIgnoreCase(Down.sha(f))) throw new Down.Bad("文件校验失败，请重新下载");
            PackageManager pm = app.getPackageManager();
            PackageInfo i = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNATURES);
            if (i == null) throw new Down.Bad("安装包已损坏，请重新下载");
            if (!pkg.equals(i.packageName)) throw new Down.Bad("这不是「鸣野」的安装包");
            PackageInfo me = pm.getPackageInfo(app.getPackageName(), PackageManager.GET_SIGNATURES);
            if (i.signatures == null || i.signatures.length == 0 || !Arrays.equals(i.signatures, me.signatures)) throw new Down.Bad("安装包签名不一致，已取消安装");
            if (reinstall) {
                if (!self || i.versionCode != AppVersion.CODE || !AppVersion.NAME.equals(i.versionName))
                    throw new Down.Bad("安装包与正在使用的版本不符");
            } else if (self && i.versionCode <= AppVersion.CODE) throw new Down.Bad("安装包版本不高于当前版本");
            return i;
        } catch (PackageManager.NameNotFoundException e) { throw new Down.Bad("读不到当前版本"); }
        catch (Down.Bad e) { f.delete(); throw e; }
    }

    /** 能自己换的，放到 {@link Shell} 会去找的地方，重启就是新版 */
    private void place(PackageInfo i) throws IOException {
        File f = ready();
        if (f == null || sys(f)) return;
        try { runs().put(i.versionCode, f, AppVersion.CODE); }
        catch (IOException e) { Log.w(TAG, "放不过去: " + e); throw new Down.Bad("保存失败，请检查存储空间"); }
        fell = 0;
        /* 没起来的那一版再试一次，还是不行的话，要再说一遍。马上就重启，所以当场写完 */
        sp.edit().remove("fell").putString("put", i.versionCode + " " + i.versionName).commit();
        synchronized (this) { state = "swap"; }
        Log.i(TAG, i.versionName + " 放好了，重启就是它");
    }

    /** 自己换不了，得交给系统安装器：安卓 8，或者外壳和装着的不一样 */
    private synchronized boolean sys(File f) {
        if (!self) return true;
        if (!f.getName().equals(sysName)) {
            String a = Build.VERSION.SDK_INT < 28 ? "" : Own.shell(new File(app.getApplicationInfo().sourceDir));
            sys = a.length() == 0 || !a.equals(Own.shell(f));
            sysName = f.getName();
        }
        return sys;
    }

    /** 别处拿来的安装包（手机传给车机的）：核对好，当成已经下好的新版 */
    public String take(File part) throws IOException {
        PackageInfo i = verify(part, null);
        String name = apk(who, i.versionName);
        if (!NAME.matcher(name).matches()) { part.delete(); throw new Down.Bad("无法识别安装包版本"); }
        cancel();
        Thread j = job;
        if (j != null) try { j.join(5000); } catch (InterruptedException ignore) { }
        File f = new File(Give.dir(app), name);
        f.delete();
        if (!part.renameTo(f)) throw new Down.Bad("保存失败，请检查存储空间");
        JSONObject r = release();
        try {
            if (!i.versionName.equals(r.optString("ver"))) r = new JSONObject().put("ver", i.versionName).put("notes", "");
            r.put(who, new JSONObject().put("name", name).put("size", f.length()).put("sha", Down.sha(f)));
            r.remove("big");          // 送来的就算平常的那个，不管里面带没带音色
        } catch (JSONException e) { throw new IOException(e); }
        sp.edit().putString("release", r.toString()).apply();
        ear.changed();
        return i.versionName;
    }

    /**
     * 自己换不了的，交给系统安装器，最后一步要用户在它的画面上点。
     * 没允许过「安装未知应用」就先打开那一页；用户回来时界面收到 {@link #ASK}，再调一次。
     * @param back 刚从那一页回来
     * @return 没开成的原因；开了返回 null
     */
    public String install(Activity a, boolean back) {
        boolean mine = back && redo;
        redo = false;
        if (mine) return give(a, true, same);
        File f = ready();
        if (f == null) return "安装包不存在，请重新下载";
        try { verify(f, pick(release())); } catch (IOException e) { ear.changed(); return Down.say(e); }
        return give(a, back, f);
    }

    /** 正在用的这一版，要重新安装。{@link #clean} 不删它，下次打开软件时才删 */
    private volatile File same;
    /** 去了「允许安装未知应用」那一页，回来接着重新安装 */
    private boolean redo;

    /**
     * 自己换上的新版，用的还是装着的那份清单：新添的权限它没有。正在跑的这一版用系统安装器装一次，两边就一样了。
     * @return 正在跑的这一版的安装包
     * @throws IOException 说明能直接给人看
     */
    public File current() throws IOException { return prepare(null); }

    private final Object copyLock = new Object();
    private File prepare(Down download) throws IOException {
        if (!self || runs().now() != AppVersion.CODE) throw new Down.Bad("已经是重新安装过的");
        File from = runs().apk(AppVersion.CODE);
        File target = new File(Give.dir(app), apk(who, AppVersion.NAME));
        File tmp = new File(app.getCacheDir(), (download == null ? "copy-" : "reload-") + target.getName());
        JSONObject asset = null;
        if (download != null) {
            asset = find(download, who, AppVersion.NAME).optJSONObject(who);
            long size = asset.optLong("size");
            if (app.getCacheDir().getUsableSpace() < size + (10 << 20)) throw new Down.Bad("存储空间不足，请先清理");
            String tail = path(AppVersion.NAME, target.getName());
            download.get(tmp, size, Down.CNB + tail, asset.optString("api"), Down.WEB + tail);
        }
        synchronized (copyLock) {
            if (download == null) {
                if (target.equals(same) && target.isFile()) return target;
                if (!from.isFile()) throw new Down.Bad("本地安装包不可用，请点「重新下载」");
                try (InputStream in = new FileInputStream(from); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] b = new byte[65536];
                    for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                } catch (IOException e) { tmp.delete(); throw new Down.Bad("保存失败，请检查存储空间"); }
            }
            verify(tmp, asset, true);
            if (download != null && download.quit) throw new Down.Bad("");
            same = target;
            if (!tmp.renameTo(target)) throw new Down.Bad("保存失败，请检查存储空间");
            return target;
        }
    }

    public interface Message { void say(String text); }

    /** 复制、校验或下载都在工作线程，系统安装器仍由本人确认。 */
    public synchronized void again(final Activity a, final boolean download, final Message message) {
        if (!self || busy() || state.equals("swap")) { message.say("请等当前更新完成"); return; }
        run(download ? "reload" : "copy", false, new Work() {
            @Override public void go() throws IOException {
                final Down task = net;
                final File f;
                try { f = prepare(download ? task : null); }
                catch (IOException e) {
                    if (!task.quit) message.say(Down.say(e));
                    throw e;
                }
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (task.quit || a.isFinishing() || a.isDestroyed()) return;
                        if (!a.hasWindowFocus()) { message.say("安装包已准备好，回到设置即可安装"); return; }
                        redo = !a.getPackageManager().canRequestPackageInstalls();
                        String error = give(a, false, f);
                        if (error != null) message.say(error);
                    }
                });
            }
        });
    }

    private String give(Activity a, boolean back, File f) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            Log.w(TAG, back ? "回来了，还是没允许安装" : "先去允许安装未知应用");
            if (back) return "没有安装权限";
            try {
                a.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())), ASK);
                return null;
            } catch (Exception e) { Log.w(TAG, "没有那一页，直接试安装器: " + e); }
        }
        try {
            Uri u = Give.uri(a, f);
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, TYPE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            String who = hand(a, i, u);
            a.startActivity(i);
            Log.i(TAG, "交给安装器了 " + f.getName() + "，能接的：" + who);
            return null;
        } catch (Exception e) {
            Log.w(TAG, "安装器打不开: " + e);
            return "系统安装器打不开";
        }
    }

    /**
     * 有的系统不认 Intent 上的那个标志，再点名把这个文件给安装器一次。各家的安装器包名不一样，所以能打开安装包的都给：
     * 只给这一个文件，只能读，本来就是公开发布的。
     * @return 给了谁，写进日志
     */
    private static String hand(Activity a, Intent i, Uri u) {
        Set<String> all = new LinkedHashSet<>(Arrays.asList("com.android.packageinstaller", "com.google.android.packageinstaller"));
        StringBuilder got = new StringBuilder();
        try { for (ResolveInfo r : a.getPackageManager().queryIntentActivities(i, 0)) if (r.activityInfo != null) all.add(r.activityInfo.packageName); }
        catch (RuntimeException e) { Log.w(TAG, "查不到谁是安装器: " + e); }
        for (String p : all) {
            try { a.grantUriPermission(p, u, Intent.FLAG_GRANT_READ_URI_PERMISSION); got.append(got.length() > 0 ? " " : "").append(p); }
            catch (RuntimeException ignore) { }             // 没有装这一个
        }
        return got.length() == 0 ? "一个也没有" : got.toString();
    }

    /** 用不着的安装包删掉：换上了的、不是最新那一版的。下好了还没换的留着 */
    public void clean() {
        if (self) {
            try { runs().tidy(app.getPackageManager().getPackageInfo(pkg, 0).versionCode); } catch (PackageManager.NameNotFoundException ignore) { }
        }
        String now = AppVersion.NAME, want = release().optString("ver");
        File[] all = Give.dir(app).listFiles();
        for (File f : all == null ? new File[0] : all) {
            String n = f.getName().replaceFirst("\\.part$", "");
            Matcher m = NAME.matcher(n);
            if (!m.matches()) m = FULL.matcher(n);
            if (!m.matches() || f.equals(same)) continue;
            boolean mine = m.group(1).equals("com.car.talk".equals(app.getPackageName()) ? "car" : "phone");
            if (!m.group(2).equals(want) || mine && !newer(m.group(2), now)) Log.i(TAG, "清掉 " + f.getName() + (f.delete() ? "" : "，没删掉"));
        }
    }
}
