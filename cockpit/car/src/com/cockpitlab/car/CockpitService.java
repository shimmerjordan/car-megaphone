package com.cockpitlab.car;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.Surface;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cam.Cams;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.PhoneSide;
import com.cockpitlab.core.sig.Needs;

import java.io.IOException;
import java.io.OutputStream;

/**
 * 座舱的前台服务，在 :cockpit 这个进程里：读数据、投副屏、收摄像头都靠它。没事可做就自己退出，进程也跟着走，不占内存。
 *
 * 鸣野用 startForegroundService 叫它起来，用不带 BIND_AUTO_CREATE 的 bindService 和它说话（见 Gate）：连着不会拖住它不让退。
 */
public final class CockpitService extends Service {
    /** 开机；刚换好新版；收拾干净退出 */
    public static final String AUTO = "auto", SWAP = "swap", QUIT = "quit";
    private static final String CH = "cockpit";
    private static final int NOTE = 7201, SWAP_DELAY = 4000;
    /** 手机多久没来问过，就当它走了 */
    private static final long PHONE_MS = 20000;

    private final Handler h = new Handler(Looper.getMainLooper());
    private App app;
    private Cockpit c;
    private Front front;
    private PhoneSide phone;
    /** 最近一次被叫起来是第几次。-1：鸣野让走的，不管后面还有没有人来叫 */
    private int last = -1;
    private int idle;
    private boolean autoPending;
    private volatile boolean seen, over;
    private volatile IBinder ear;
    /** 手机最近一次来问的时刻 */
    private volatile long phoneAt = -PHONE_MS;
    private String shown = "";

    /** 叫起来，或者带句话。任何进程都可以用 */
    public static void wake(Context x, String action) { x.startForegroundService(new Intent(x, CockpitService.class).setAction(action)); }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CH, "座舱", NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTE, note("已启动"));
        app = App.of(this);
        // 刚退出、进程还没走完就又被叫起来：在这里再建一份，零点几秒后会跟着进程一起没了，还会被当成“没撑过一分钟”。什么都不做，系统过一秒会在新的进程里再起一次
        if (app.gone) { over = true; return; }
        c = app.cockpit();
        front = new Front(app, c);
        phone = new PhoneSide(c);
        h.postDelayed(check, 5000);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        // 正在退出时又有人来叫：话留着，这个进程走了以后，系统在新的进程里再送一次
        if (over) return QUIT.equals(a) ? START_NOT_STICKY : START_REDELIVER_INTENT;
        last = id;
        if (QUIT.equals(a)) { finish("用户点了停止", false); return START_NOT_STICKY; }
        // 没有带话的，是系统把被收走的服务重新拉了起来，画面也要跟着回来。鸣野那边已经关掉了，就不回来
        if (i == null && !App.host().wanted()) { finish("仪表盘已经关掉", false); return START_NOT_STICKY; }
        boolean back = i == null && c.autoEnabled(), swap = SWAP.equals(a);
        if ((AUTO.equals(a) || swap || back) && !autoPending) {
            autoPending = true;
            // 等系统和仪表都稳定了再投
            long wait = swap ? SWAP_DELAY : c.autoWait();
            c.box.step("自动投屏", (back ? "座舱被系统重新拉起，" : swap ? "刚换好新版，" : "车机刚开机，") + wait / 1000 + " 秒后投");
            h.postDelayed(() -> { autoPending = false; c.autoProject(); }, wait);
        }
        return START_STICKY;
    }

    private Notification note(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 7201, App.host().home(this), PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent quit = PendingIntent.getService(this, 7202, new Intent(this, CockpitService.class).setAction(QUIT), PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH).setSmallIcon(App.host().icon(this)).setContentTitle("鸣野 座舱").setContentText(text)
                .setContentIntent(open).setOngoing(true).setShowWhen(false)
                .addAction(new Notification.Action.Builder(null, "停止", quit).build()).build();
    }

    private final Runnable check = new Runnable() {
        @Override public void run() {
            boolean live = c.anyLive(), eyes = c.cams.busy(), cap = c.cap.busy();
            Object job = c.desk.state();
            boolean phone = SystemClock.elapsedRealtime() - phoneAt < PHONE_MS || job != null && !Json.bool(Json.obj(job), "over", true);
            // 没给悬浮窗权限时，车上只有这里看得见有人在远程看
            String who = c.cams.watching();
            String t = cap ? "正在采集" : !who.isEmpty() ? who + " 正在看摄像头" : live ? "正在投屏" : phone ? "手机连着" : eyes ? "小窗开着" : "待机";
            if (!t.equals(shown)) { shown = t; getSystemService(NotificationManager.class).notify(NOTE, note(t)); }
            idle = live || phone || eyes || seen || app.platform().activity != null || autoPending || cap || app.slim().busy() ? 0 : idle + 1;
            if (idle >= 6) finish("没事可做", false); else h.postDelayed(this, 5000);
        }
    };

    /** 收回画面、停掉摄像头，再结束自己这个进程：内存一点不留。副屏要刷干净再走，不然最后一帧会留在上面；环视的录像程序一次只停一路，要等它停完 */
    private void finish(String why, boolean again) {
        if (over) return;
        over = app.gone = true;
        h.removeCallbacksAndMessages(null);
        final AndroidPlatform p = app.platform();
        c.box.info("退出", why);
        if (p.activity != null) p.activity.finish();
        if (again) c.handOver();
        app.shutdown();
        final long until = SystemClock.uptimeMillis() + 10000;
        h.post(new Runnable() {
            @Override public void run() {
                if ((!p.quiet() || c.cams.closing()) && SystemClock.uptimeMillis() < until) { h.postDelayed(this, 50); return; }
                stopForeground(true);
                stopSelf(last);         // 自己要走的这一会儿又有人来叫，这一句就停不掉它，进程没了以后系统会再起一个
                h.postDelayed(() -> Process.killProcess(Process.myPid()), 300);
            }
        });
    }

    /** 别处让它停的，比如系统设置里的「正在运行的服务」：一样收拾干净，不然服务没了，核心还接着跑 */
    @Override public void onDestroy() {
        super.onDestroy();
        finish("服务被停掉", false);
    }

    // ------------------------------------------------------------ 鸣野说的话

    @Override public IBinder onBind(Intent i) { return gate; }

    private final Binder gate = new Binder() {
        /** 网页、声浪上次各拿到第几拍，见 Live.diff */
        private final long[] told = new long[2];

        /** 页面里的摄像头都收掉 */
        private void blind() { if (!over) app.platform().eyes().leave("center/"); }

        @Override protected boolean onTransact(int code, Parcel d, Parcel r, int flags) throws RemoteException {
            if (code < Gate.HELLO || code > Gate.HIDE) return super.onTransact(code, d, r, flags);
            if (c == null || over && code != Gate.LEAVE) return false;          // 正在退出，不接新的事
            d.enforceInterface(Gate.TAG);
            if (getCallingUid() != Process.myUid()) throw new SecurityException("只认自己");
            switch (code) {
                case Gate.HELLO: {
                    final IBinder e = d.readStrongBinder();
                    int v = d.readInt();
                    if (v != App.host().code()) c.box.warn("座舱", "鸣野跑着 " + v + "，这边是 " + App.host().code() + "，不是同一版");
                    ear = e;
                    // 来认的是刚连上的鸣野，页面里还要哪几格它马上会再说一遍。以前那几格的画布可能是上一个鸣野的，先收掉
                    h.post(this::blind);
                    // 鸣野那边没了：界面当然也不在前面了
                    e.linkToDeath(() -> { if (ear == e) { ear = null; h.post(() -> { blind(); seen(false); }); } }, 0);
                    r.writeNoException();
                    r.writeInt(App.host().code());
                    return true;
                }
                case Gate.CALL: {
                    String s = front.call(d.readString());
                    r.writeNoException();
                    Gate.text(r, s);
                    return true;
                }
                case Gate.PULL: {
                    long after = d.readLong(), pulse = c.live.pulse();
                    int who = d.readInt() == Gate.HOWL ? 1 : 0;
                    String need = d.readString(), s;
                    if (need != null) c.need(Needs.of(need), Needs.KEEP);
                    synchronized (told) {
                        s = c.live.diff(after, SystemClock.elapsedRealtime(), told[who]);
                        if (!s.isEmpty()) told[who] = pulse;
                    }
                    r.writeNoException();
                    Gate.text(r, s);
                    return true;
                }
                case Gate.FRONT: { final boolean on = d.readInt() != 0; h.post(() -> seen(on)); return true; }
                case Gate.EYE: {
                    final String slot = d.readString(), seat = d.readString(), view = d.readString();
                    final int w = d.readInt(), h2 = d.readInt();
                    final Surface s = Surface.CREATOR.createFromParcel(d);
                    h.post(() -> {
                        if (over) { s.release(); return; }
                        app.platform().eyes().place("center/" + slot, 0, seat, view, s, w, h2, t -> Gate.tell(ear, Gate.EYESAY, p -> { p.writeString(slot); p.writeString(t); }));
                    });
                    return true;
                }
                case Gate.BLIND: { final String slot = d.readString(); h.post(() -> { if (!over) app.platform().eyes().lose("center/" + slot); }); return true; }
                case Gate.PHONE: case Gate.FILE: {
                    phoneAt = SystemClock.elapsedRealtime();
                    String s = code == Gate.PHONE ? phone.call(d.readString()) : phone.find(d.readString(), d.readString(), d.readLong());
                    r.writeNoException();
                    Gate.text(r, s);
                    return true;
                }
                case Gate.SHOW: {
                    String who = d.readString(), no = "";
                    String[] ids = d.createStringArray();
                    ParcelFileDescriptor to = ParcelFileDescriptor.CREATOR.createFromParcel(d);
                    int n = 0;
                    try { n = show(who, ids, to); } catch (HttpServer.Halt e) { no = e.getMessage(); Gate.shut(to); }
                    r.writeNoException();
                    r.writeInt(n);
                    r.writeString(no);
                    return true;
                }
                case Gate.PICK: {
                    Cams.Show s;
                    synchronized (shows) { s = shows.get(d.readInt()); }
                    if (s != null) s.pick(d.createStringArray(), d.readInt() != 0);
                    return true;
                }
                case Gate.HIDE: {
                    Cams.Show s;
                    synchronized (shows) { s = shows.get(d.readInt()); }
                    if (s != null) s.close();
                    return true;
                }
                default: { final String why = d.readString(); final boolean again = d.readInt() != 0; h.post(() -> { last = -1; finish(why, again); }); return true; }
            }
        }
    };

    /**
     * 鸣野里的座舱界面到前面来了，或者离开了。页面里的摄像头不在这里收：只是被别的界面盖了一下的话，画布都还在，
     * 收掉以后没有人会再来要。真看不见了，系统会收走画布，那时有 BLIND。
     */
    private void seen(boolean on) {
        if (over || seen == on) return;
        seen = on;
        if (on) c.onForeground(); else c.onBackground();
    }

    // ------------------------------------------------------------ 手机看摄像头

    /** 正在看的几部手机，编号告诉鸣野 */
    private final SparseArray<Cams.Show> shows = new SparseArray<Cams.Show>();
    private int showId;

    /** 一部手机开始看，画面往 to 里送。送不动了、手机走了、鸣野那边没了，这一条自己收场 */
    private int show(String who, String[] ids, final ParcelFileDescriptor to) throws HttpServer.Halt {
        final Cams.Show s = c.cams.show(who, () -> Gate.hang(to));
        final int id;
        synchronized (shows) { shows.put(id = ++showId, s); }
        s.pick(ids, true);
        Thread t = new Thread(() -> {
            try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(to)) { s.run(o); }
            catch (IOException | InterruptedException e) { /* 手机不看了 */ }
            catch (RuntimeException e) { c.box.crash("手机看摄像头", e); }
            synchronized (shows) { shows.remove(id); }
        }, "phone-eyes");
        t.setDaemon(true);
        t.start();
        return id;
    }
}
