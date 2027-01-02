package com.car.talk;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.Surface;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Log;
import com.car.talk.link.Own;
import com.cockpitlab.car.CockpitService;
import com.cockpitlab.car.Gate;
import com.cockpitlab.car.Lull;
import com.cockpitlab.droid.Pack;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 「仪表盘」在主进程里的这一头：开没开、叫它起来、和它说话。
 *
 * 座舱的核心在 :cockpit 进程里（com.cockpitlab.car.CockpitService），副屏的画面在 :cluster 和 :hud。
 * 它们卡死、崩了都碍不着喊话，所以这里有一条规矩：主线程和网页等着回话的线程上，绝不等座舱。
 * 关着时这里什么都不连，一个线程也没有，那几个进程也不存在。
 */
final class CockpitLink implements ServiceConnection {
    private static final String TAG = "座舱", ON = "cockpit", SWAP_AT = "cockpit_swap";
    /** 清单里要有这几样。装着的那份清单还是旧的，就得请用户重新安装一次，见 tools/pack.py */
    private static final List<String> NEED = Arrays.asList("com.cockpitlab.car.CockpitService", "com.cockpitlab.car.OutService$Cluster", "com.cockpitlab.car.OutService$Hud",
            "com.cockpitlab.car.ToolsActivity", "com.cockpitlab.car.MediaListener", "com.cockpitlab.car.SteerHeatService");
    /** 平时关着，用到时才打开的：一打开系统就会一直连着它 */
    static final String SONG = "com.cockpitlab.car.MediaListener", HEAT = "com.cockpitlab.car.SteerHeatService";
    /** 叫它起来最多等多久；让它走时，仪表和 HUD 上的画面、整个座舱各最多等多久，还不走就直接结束。停摄像头要一路一路来，所以后一个长 */
    private static final long UP_MS = 9000, SCREEN_MS = 3000, LEAVE_MS = 11000;
    /** 叫它起来以后这么久还没连上，就不等它了 */
    private static final long RISE_MS = 4000;
    /** 让它走，连同卡住了再结束它，一共最多这么久 */
    static final long GONE_MS = RISE_MS + LEAVE_MS + 1500;
    /** 换版本以后这么久以内重新起来，才接着投原来那几块屏 */
    private static final long SWAP_MS = 3 * 60000;
    /** 这么久以内没了的几次算连着的 */
    private static final long FALL_MS = 300000;

    interface Ear {
        /** 连上了、断了 */
        void changed();
        /** 网页里 slot 那一格摄像头为什么没有画面，空的是有了 */
        void eye(String slot, String text);
    }

    private static CockpitLink one;
    static synchronized CockpitLink get(Context c) {
        if (one == null) one = new CockpitLink(c.getApplicationContext());
        return one;
    }

    private final Context app;
    private final SharedPreferences sp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Ear ear;
    private String can;
    private boolean bound;
    /** 连着的；gate 是认过、版本也对的，不然是 null */
    private volatile IBinder raw, gate;
    private volatile boolean front, leaving;
    /** 最近一次叫它是什么时候 */
    private volatile long wokeAt = -RISE_MS;
    /** 连着几次没起来、版本不对 */
    private int falls;
    private long fellAt;
    /** 有几个人正等它起来 */
    private int waiting;

    private CockpitLink(Context c) {
        app = c;
        sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        Pack.from(new Pack.Source() { @Override public InputStream open(String path) throws IOException { return Own.open("cockpit/" + path); } });
        Drive.cockpit = howl;
    }

    void ear(Ear e) { ear = e; }

    // ---------------------------------------------------------------- 开关

    /** 这台车机能不能用。空 = 能；os = 系统低于安卓 9；again = 装着的安装包是以前的，要重新安装一次 */
    synchronized String can() {
        if (can != null) return can;
        if (Build.VERSION.SDK_INT < 28) return can = "os";
        Set<String> have = new HashSet<String>();
        try {
            PackageInfo i = app.getPackageManager().getPackageInfo(app.getPackageName(), PackageManager.GET_SERVICES | PackageManager.GET_ACTIVITIES | PackageManager.MATCH_DISABLED_COMPONENTS);
            for (ServiceInfo s : i.services == null ? new ServiceInfo[0] : i.services) have.add(s.name);
            for (ActivityInfo a : i.activities == null ? new ActivityInfo[0] : i.activities) have.add(a.name);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) { Log.w(TAG, "看不到装着的清单: " + e); }
        return can = have.containsAll(NEED) ? "" : "again";
    }

    /** 用户要开着。装着的安装包太旧时，重新安装以后才真的开 */
    boolean wanted() { return sp.getBoolean(ON, false); }
    boolean on() { return wanted() && can().isEmpty(); }
    /** 正在跑，能说上话 */
    boolean up() { return gate != null; }
    /** 摄像头的录像程序刚停：这边要放视频，还得等多少毫秒。没打开过仪表盘的不用等 */
    long calm() { return sp.contains(ON) ? Lull.left(app, on()) : 0; }
    /** 一句话说现在怎么样，给诊断和 AI 助手 */
    String about() { return !wanted() ? "关着" : can().equals("os") ? "系统太旧，用不了" : !can().isEmpty() ? "打开了，还要重新安装一次" : up() ? "开着，正在运行" : "开着，没有运行"; }

    /** knob：拨开关、关掉以后的收拾，不能穿插着来。quits：关、开、关连着点的，一次一次收拾 */
    private final Object knob = new Object(), quits = new Object();

    void turn(boolean yes) {
        synchronized (knob) {
            if (yes == wanted()) return;
            if (!yes) CockpitHost.rest(app, true);
            sp.edit().putBoolean(ON, yes).commit();
        }
        Log.did("软件", yes ? "打开了仪表盘" : "关掉了仪表盘");
        if (yes) { again(); return; }
        front = false;
        new Thread(new Runnable() { @Override public void run() { quit(); } }, "cockpit-off").start();
    }

    /** 关掉以后的收拾 */
    private void quit() {
        synchronized (quits) {
            if (!wanted()) off("关掉了仪表盘");
            synchronized (knob) {
                /* 等它退出的时候又打开了：那时叫不起来，现在叫 */
                if (wanted()) { Perms.show(app); wake(""); return; }
                unbind();
            }
        }
    }

    /** 让它走，不再回来：系统也不许自己把它拉起来，读歌名、方向盘加热那两个服务一起关。会等，不能在主线程上 */
    void off(String why) {
        if (!sp.contains(ON)) return;           // 从来没打开过
        CockpitHost.rest(app, true);
        allow(SONG, false);
        allow(HEAT, false);
        leave(why, false);
    }

    /**
     * 读歌名、方向盘加热要系统一直连着一个服务，不用的时候在系统里也看不见它。关有两种写法，安卓 9 上差别很大：
     * 写明“停用”，系统十秒左右松手，不再为它拉起进程。读歌名用这种，再打开时系统自己会接上。
     * 写“照清单来”（清单里也是关着），系统不松手，进程没了还会拉起来，来了自己会走，见 com.cockpitlab.car.App.spare。
     * 方向盘加热只能用这种：写明停用的话，无障碍那边一直以为还连着，再打开也不接，要人到系统设置里关了再开，或者重启车机。
     */
    void allow(String name, boolean yes) {
        if (!can().isEmpty()) return;
        try {
            app.getPackageManager().setComponentEnabledSetting(new ComponentName(app.getPackageName(), name), yes ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    : name.equals(HEAT) ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        } catch (RuntimeException e) { Log.w(TAG, name + " 开关不了: " + e); }
    }

    // ---------------------------------------------------------------- 起来、退出

    /** 主进程起来了，TalkHost 一建好就叫一次，开机和换包的广播来了再叫一次。刚开机、刚换好新版的，照原来的样子接着投；别的时候只看它是不是还在跑 */
    void boot(boolean boot, boolean replaced) {
        if (!on()) {
            /* 关到一半这个进程正好没了，它可能还在跑。连上就会请它走，见 meet */
            if (!wanted() && sp.contains(ON) && pids(app, "cockpit").size() > 0) bind();
            return;
        }
        /* 完全退出时放的记号撤掉，关掉的那两个服务还给它 */
        if (!Rescue.away(app)) { CockpitHost.rest(app, false); Perms.show(app); }
        boolean swap = replaced || Math.abs(System.currentTimeMillis() - sp.getLong(SWAP_AT, 0)) < SWAP_MS;
        if (sp.contains(SWAP_AT)) sp.edit().remove(SWAP_AT).apply();
        if (boot) wake(CockpitService.AUTO); else if (swap) wake(CockpitService.SWAP); else bind();
    }

    /** 叫它起来，马上返回。action 空的是不带话 */
    void wake(final String action) {
        if (!on()) return;
        main.post(new Runnable() { @Override public void run() {
            if (!on() || leaving || Rescue.away(app)) return;
            CockpitHost.rest(app, false);
            bind();
            wokeAt = SystemClock.elapsedRealtime();
            try { CockpitService.wake(app, action.isEmpty() ? null : action); }
            catch (RuntimeException e) { Log.w(TAG, "叫不起来: " + e); }
        } });
    }

    /** 0：只在它跑着的时候连着，不会把它拉起来，也不拦着它自己退出 */
    private synchronized void bind() {
        if (bound) return;
        try { bound = app.bindService(new Intent(app, CockpitService.class), this, 0); }
        catch (RuntimeException e) { Log.w(TAG, "连不上: " + e); }
    }

    private synchronized void unbind() {
        if (!bound) return;
        bound = false;
        try { app.unbindService(this); } catch (RuntimeException ignore) { }
        raw = gate = null;
    }

    @Override public void onServiceConnected(ComponentName n, final IBinder b) {
        raw = b;
        new Thread(new Runnable() { @Override public void run() { meet(b); } }, "cockpit-hello").start();
    }

    /** 认一下。不是同一版的（它跑着旧版，主进程已经换了新版）请它走，再叫一个新的起来 */
    private void meet(IBinder b) {
        int v = Gate.hello(b, voice, AppVersion.CODE);
        if (v == 0) return;
        if (!wanted()) { quit(); return; }
        if (v != AppVersion.CODE) {
            Log.w(TAG, "它跑着 " + v + "，这边是 " + AppVersion.CODE);
            if (fell()) return;
            leave("换成同一版", true);
            wake(CockpitService.SWAP);
            return;
        }
        synchronized (this) {
            if (raw != b) return;
            gate = b;
            notifyAll();
        }
        Log.i(TAG, "起来了");
        if (front) { Gate.front(b, true); pump(); }
        say();
    }

    /** 它没了：自己退出的、崩了、被系统收走的都到这里 */
    @Override public void onServiceDisconnected(ComponentName n) {
        final boolean need;
        synchronized (this) { raw = gate = null; need = waiting > 0; }
        String why = last();
        Log.w(TAG, "座舱的进程没了" + (why.isEmpty() ? "" : "：" + why));
        if ((front || need) && !leaving && !fell()) main.postDelayed(new Runnable() { @Override public void run() { if (front || need) wake(""); } }, 1500);
        say();
    }

    /** 它自己停掉服务以后，这次连接就作废了，以后再起来也不会来说一声。放掉重新连，不然它回来了这边也不知道 */
    @Override public void onBindingDied(ComponentName n) {
        unbind();
        if (on()) bind();
    }

    /** 五分钟里没了三次，就先不再自己叫它，等人来点。几个人同时在等的，只算一次 */
    private synchronized boolean fell() {
        long now = SystemClock.elapsedRealtime();
        if (now - fellAt > FALL_MS) falls = 0;
        if (falls > 0 && now - fellAt < 1500) return falls > 3;
        fellAt = now;
        if (++falls > 3) { Log.w(TAG, "连着没起来，先不叫了"); return true; }
        return false;
    }
    /** 连着几次没起来，不再自己叫了 */
    private synchronized boolean worn() { return falls > 3 && SystemClock.elapsedRealtime() - fellAt < FALL_MS; }

    /** 有人点了「再试一次」 */
    void again() {
        synchronized (this) { falls = 0; }
        wake("");
    }

    /** 座舱自己结束以前留的话，见 CockpitHost */
    private String last() {
        File f = CockpitHost.last(app);
        if (!f.isFile()) return "";
        byte[] b = new byte[2000];
        try (InputStream in = new FileInputStream(f)) { int n = in.read(b); return n <= 0 ? "" : new String(b, 0, n, "UTF-8"); }
        catch (IOException e) { return ""; }
        finally { f.delete(); }
    }

    private void say() { Ear e = ear; if (e != null) e.changed(); }

    /**
     * 让它收回画面退出，等它走干净；卡住了就直接结束它。关掉功能、换版本、完全退出之前用，不能在主线程上。
     * @param again 马上还会有新的一份接着跑：记下正在投的那几块
     */
    void leave(String why, boolean again) {
        IBinder b = raw;
        /* 刚叫起来就要关：等它站稳了再请它走。它还没亮出通知就被停掉的话，系统会说软件「已停止运行」 */
        for (; b == null && SystemClock.elapsedRealtime() - wokeAt < RISE_MS; b = raw) SystemClock.sleep(40);
        if (b != null) {
            leaving = true;
            try {
                /* 它一停下服务，系统就不再替我们盯着那个进程。不自己盯，它早走了这里还当它在，每次都等满 */
                b.linkToDeath(new IBinder.DeathRecipient() { @Override public void binderDied() { } }, 0);
                Gate.leave(b, why, again);
                long from = SystemClock.elapsedRealtime(), t;
                boolean cut = false;
                while (b.isBinderAlive() && (t = SystemClock.elapsedRealtime() - from) < LEAVE_MS) {
                    if (!cut && t > SCREEN_MS) { cut = true; end(app, "cluster|hud"); }
                    SystemClock.sleep(40);
                }
            } catch (RemoteException e) {
                /* 已经走了 */
            } finally { leaving = false; }
        }
        cut(app);
    }

    /**
     * 座舱的几个进程还在的，全结束掉，系统也不许再拉起来。自己好好退出了的，这时什么都没有，叫了也没事。
     * 服务要停掉：光结束进程，或者它刚崩掉，系统过一秒就会再起一个，画面又回到仪表上。
     */
    static void cut(Context c) {
        end(c, "cockpit|cluster|hud");
        try { if (c.stopService(new Intent(c, CockpitService.class))) end(c, "cockpit|cluster|hud"); }
        catch (RuntimeException e) { Log.w(TAG, "停不掉: " + e); }
    }

    /** 座舱的这几个进程，还在的都结束掉。系统会收走它们的画面，原车的就回来了 */
    private static void end(Context c, String which) {
        for (int p : pids(c, which)) { Log.w(TAG, "进程 " + p + " 没有自己退出，结束它"); Process.killProcess(p); }
    }

    /** 在跑的有哪几个。除了问系统，自己也数一遍：卡死了、被系统标成「没有响应」的，系统给的名单里没有 */
    private static Set<Integer> pids(Context c, String which) {
        Set<Integer> r = new HashSet<Integer>();
        if (Build.VERSION.SDK_INT < 28) return r;
        String name = java.util.regex.Pattern.quote(c.getPackageName()) + ":(" + which + ")";
        List<ActivityManager.RunningAppProcessInfo> l = ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getRunningAppProcesses();
        if (l != null) for (ActivityManager.RunningAppProcessInfo p : l) if (p.processName.matches(name)) r.add(p.pid);
        String[] all = new File("/proc").list();        // 安卓只让看见自己的
        if (all != null) for (String s : all) if (s.matches("\\d+")) {
            byte[] b = new byte[200];
            try (InputStream in = new FileInputStream("/proc/" + s + "/cmdline")) {
                int n = in.read(b), k = 0;
                while (k < n && b[k] != 0) k++;
                if (new String(b, 0, k, "UTF-8").matches(name)) r.add(Integer.parseInt(s));
            } catch (IOException ignore) { }        // 正好没了
        }
        r.remove(Process.myPid());
        return r;
    }

    /** 主进程要重新启动，换上新版：座舱先记下正在投什么，收拾好退出。不能在主线程上 */
    void swap() {
        if (!on() || raw == null) return;
        sp.edit().putLong(SWAP_AT, System.currentTimeMillis()).commit();
        leave("换上新版", true);
    }

    /** 座舱现在不让换版本的原因（正在开车、正在采集），能换就是空的。不在跑也是空的。会等，不能在主线程上 */
    String hold() {
        IBinder b = gate;
        String s = b == null ? null : Gate.call(b, "{\"act\":\"hold\"}");
        try { JSONObject o = s == null ? null : new JSONObject(s); return o == null || o.isNull("why") ? "" : o.optString("why"); } catch (JSONException e) { return ""; }
    }

    // ---------------------------------------------------------------- 说话

    private final Gate.Ear voice = new Gate.Ear() {
        @Override protected void eye(String slot, String text) { Ear e = ear; if (e != null) e.eye(slot, text); }
    };

    /** 办一件事：一句 JSON 进，一句 JSON 出。没起来就叫起来，会等，不能在主线程上 */
    String call(String json) {
        IBinder b = reach();
        String s = b == null ? null : Gate.call(b, json);
        return s != null ? s : sorry(b);
    }

    /** 网页来办事。界面不在前面（盖着系统的弹窗、在看别的软件）时不把座舱叫起来：它没事可做刚退出，网页一问又回来，没完没了 */
    String ask(String json) { return front || gate != null ? call(json) : "{\"error\":\"座舱在后台歇着\",\"rest\":true}"; }

    /** 为什么没办成。b 是刚才找的那一头。down：是座舱没起来，不是这件事不行，换个问法也没用 */
    private String sorry(IBinder b) {
        String off = off();
        return "{\"error\":\"" + (off.length() > 0 ? off : b == null ? worn() ? "座舱连着几次没能启动" : "座舱还没启动好，再试一次" : "座舱刚才断开了，再试一次") + "\",\"down\":true}";
    }
    private String off() { return !wanted() ? "仪表盘没有打开" : !can().isEmpty() ? "要重新安装一次才能用" : ""; }

    /** 手机要办的事、要取要存的文件，见 PhoneDeck、PhoneDisk。都会等，不能在主线程上 */
    final PhoneDeck.Deck hand = new PhoneDeck.Deck() {
        @Override public String phone(String json) {
            IBinder b = reach();
            String s = b == null ? null : Gate.phone(b, json);
            return s != null ? s : sorry(b);
        }
        @Override public String file(String root, String path, long size) {
            IBinder b = reach();
            String s = b == null ? null : Gate.file(b, root, path, size);
            return s != null ? s : sorry(b);
        }
    };

    /** 手机看摄像头，见 PhoneEyes */
    final PhoneEyes.Deck eyes = new PhoneEyes.Deck() {
        @Override public String off() { return CockpitLink.this.off(); }
        @Override public boolean up() { return CockpitLink.this.up(); }
        @Override public PhoneEyes.Tap show(String who, String[] ids, String[] no) {
            IBinder b = reach();
            final Gate.Show s = b == null ? null : Gate.show(b, who, ids, no);
            return s == null ? null : new PhoneEyes.Tap() {
                @Override public InputStream in() { return s.in; }
                @Override public void pick(String[] l, boolean fresh) { s.pick(l, fresh); }
                @Override public void close() { s.close(); }
            };
        }
    };

    /** 系统权限可能刚给过：座舱在另一个进程里，叫它重新看一遍 */
    void perms() {
        final IBinder b = gate;
        if (b != null) new Thread(new Runnable() { @Override public void run() { Gate.call(b, "{\"act\":\"perms\"}"); } }, "cockpit-perms").start();
    }

    private IBinder reach() {
        IBinder b = gate;
        if (b != null || !on() || worn()) return b;
        wake("");
        long end = SystemClock.elapsedRealtime() + UP_MS;
        synchronized (this) {
            waiting++;
            try { for (long left; gate == null && (left = end - SystemClock.elapsedRealtime()) > 0; ) wait(left); }
            catch (InterruptedException e) { return null; }
            finally { waiting--; }
            if (gate == null && !leaving) { fell(); say(); }
            return gate;
        }
    }

    /** 座舱的页面在不在前面。在前面就叫它起来 */
    void front(boolean yes) {
        if (yes && !on()) return;
        if (front == yes) return;
        front = yes;
        IBinder b = gate;
        if (b != null) Gate.front(b, yes);
        if (!yes) return;
        synchronized (this) { falls = 0; }
        if (b == null) wake(""); else pump();
    }

    /** 把网页里那一格的摄像头画到 s 上；s 空的是不要了 */
    void eye(String slot, String seat, String view, Surface s, int w, int h) {
        IBinder b = gate;
        if (b == null) return;
        if (s == null) Gate.blind(b, slot); else Gate.eye(b, slot, seat, view, s, w, h);
    }

    // ---------------------------------------------------------------- 数据

    private final Object box = new Object();
    /** 网页要的是 after 以后变了的；got 是替它取好的 */
    private long after = -1, askedAt;
    private String got;
    private Thread pump;

    /**
     * 网页来拿新数据，没有就是空的。网页等着这句话，所以绝不在这里等座舱：另有一条线程先取好放着。
     */
    String pull(long from) {
        synchronized (box) {
            askedAt = SystemClock.elapsedRealtime();
            if (from != after) { after = from; got = null; }
            String s = got;
            got = null;
            return s == null ? "" : s;
        }
    }

    /** 替网页取数据，一秒最多二十次。网页不来拿了、座舱没了就停 */
    private synchronized void pump() {
        if (pump != null && pump.isAlive()) return;
        pump = new Thread(new Runnable() {
            @Override public void run() {
                for (IBinder b; ; SystemClock.sleep(50)) {
                    /* 停下和再叫它起来都拿着这把锁，不会正好错过 */
                    synchronized (CockpitLink.this) { if (!front || (b = gate) == null) { pump = null; return; } }
                    long from;
                    synchronized (box) {
                        if (got != null || SystemClock.elapsedRealtime() - askedAt > 2000) continue;
                        from = after;
                    }
                    String s = Gate.pull(b, from, Gate.PAGE, null);
                    if (s != null && !s.isEmpty()) synchronized (box) { if (from == after) got = s; }
                }
            }
        }, "cockpit-pull");
        pump.setDaemon(true);
        pump.start();
    }

    /** 声浪跟着真车走时从这里取，在它自己的线程上。座舱没在跑就由它自己去读 */
    private final Drive.Link howl = new Drive.Link() {
        private String want;
        @Override public boolean on() { return gate != null; }
        @Override public void need(String names) { want = names; }
        @Override public String pull(long after) {
            IBinder b = gate;
            String n = want;
            want = null;
            return b == null ? null : Gate.pull(b, after, Gate.HOWL, n);
        }
    };

    /** 座舱的诊断包。它在跑就让它现做一份，没在跑是 null。会等，不能在主线程上 */
    File report() {
        IBinder b = gate;
        String s = b == null ? null : Gate.call(b, "{\"act\":\"report\"}");
        try {
            File f = s == null ? null : new File(new JSONObject(s).optString("path"));
            return f != null && f.isFile() ? f : null;
        } catch (JSONException e) { return null; }
    }

    /** 以前单独装的那个座舱。两个一起开会抢仪表屏，登录也不够用 */
    static final String OLD = "com.cockpitlab.car";
    private boolean old;
    private long oldAt;
    private synchronized boolean old() {
        long now = SystemClock.elapsedRealtime();
        if (oldAt == 0 || now - oldAt > 5000) {
            oldAt = now;
            try { old = app.getPackageManager().getApplicationInfo(OLD, 0).enabled; } catch (PackageManager.NameNotFoundException | RuntimeException e) { old = false; }
        }
        return old;
    }

    /** 给界面看的。old = 以前的「座舱工坊」还装着，worn = 连着几次没能启动，等人来点 */
    JSONObject json() throws JSONException {
        return new JSONObject().put("on", on()).put("want", wanted()).put("can", can()).put("up", up()).put("old", old()).put("worn", !up() && worn());
    }
}
