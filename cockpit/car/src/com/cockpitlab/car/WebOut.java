package com.cockpitlab.car;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.theme.Theme;

import java.util.ArrayDeque;
import java.util.Map;

/**
 * 主进程这头：把画面进程叫起来、给它数据、盯着它还在不在画。
 *
 * 画面一秒来要几次到二十次数据，上一张没画成就不来要，所以“多久没来要”就是“多久没动”。停在旧车速上的画面比没有画面更危险：
 * 两秒没动，画面进程自己先把屏擦干净，缓过来再露出来（见 OutService）。连这也做不到的，三秒就把那个进程收掉、把屏刷干净，
 * 再自己重开，一次比一次等得久：多半是整台车机在忙，缓过来就好。
 * 开不出来、自己崩掉的，几分钟里反复出事就报给核心，由核心收回并上锁。
 */
final class WebOut extends Binder implements Shown, ServiceConnection {
    private static final long START_MS = 20000, QUIET_MS = 3000, VEILED_MS = 10000, LEAVE_MS = 1200, COMING_MS = 4000, AGAIN_IN = 5 * 60000;
    private static final int AGAIN = 2;
    /** 重开以前等多久，看五分钟里是第几次。车机正忙时马上重开，只会更忙 */
    private static final long[] WAIT_MS = {800, 5000, 15000, 30000, 60000};

    private final App app;
    private final Cockpit c;
    private final CarEyes eyes;
    private final Display display;
    private final String out;
    private final boolean overlay, soft;
    private final Gone gone;
    private final Handler ui = new Handler(Looper.getMainLooper());
    /** 五分钟里重开过几次；里面有几次是它自己坏了，不是车机忙 */
    private final ArrayDeque<Long> restarts = new ArrayDeque<Long>(), faults = new ArrayDeque<Long>();
    private IBinder remote;
    private boolean bound, closed, ended, killed, stuck;
    private long looked, calm;
    private int pid;
    private String bad;
    private Runnable after;
    /** veiled：停住了，它自己已经把屏擦干净 */
    private volatile boolean ready, veiled;
    private volatile long seen, opened, frames;
    private volatile String stat = "";
    /** 报的情况看不懂，已经记过一次 */
    private boolean odd;
    private long told, logAt;
    private int logs;

    WebOut(App app, Cockpit c, CarEyes eyes, Display d, String out, boolean overlay, boolean soft, Gone gone) {
        this.app = app;
        this.c = c;
        this.eyes = eyes;
        this.out = out;
        this.overlay = overlay;
        this.soft = soft;
        this.gone = gone;
        display = d;
        opened = SystemClock.uptimeMillis();
    }

    private String name() { return Theme.screenName(out); }
    /** 这块屏的网页画面里要的摄像头，名字都这样开头 */
    private String slots() { return "slot:" + out + "/"; }

    /** 画面进程给的画布都不能再用了 */
    private void cut() {
        eyes.leave(slots());
    }

    // ------------------------------------------------------------ 开、关、重开，都在主线程

    void start() {
        if (closed) return;
        opened = SystemClock.uptimeMillis();
        ready = veiled = false;
        c.guard.waiting(out, true);
        pid = 0;
        Class<?> k = out.equals(Theme.HUD) ? OutService.Hud.class : OutService.Cluster.class;
        bound = app.bindService(new Intent(app, k), this, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
        if (!bound) bad = "画面进程起不来。";
    }

    @Override public void onServiceConnected(ComponentName n, IBinder b) {
        remote = b;
        if (closed) { leave(); return; }
        Integer p = Wire.call(b, Wire.OPEN, d -> {
            d.writeStrongBinder(this);
            d.writeInt(display.getDisplayId());
            d.writeInt(overlay ? 1 : 0);
            d.writeInt(soft ? 1 : 0);
            d.writeString(out);
        }, Parcel::readInt);
        if (p != null) pid = p;
    }

    /** 画面进程没了：自己走的、崩了、或者被我们收掉的 */
    @Override public void onServiceDisconnected(ComponentName n) {
        remote = null;
        pid = 0;
        unbind();
        cut();
        if (closed) { end(); return; }
        clear();
        c.past.died(name(), killed);
        killed = false;
        long now = SystemClock.uptimeMillis();
        while (!restarts.isEmpty() && now - restarts.peek() > AGAIN_IN) restarts.poll();
        while (!faults.isEmpty() && now - faults.peek() > AGAIN_IN) faults.poll();
        if (!stuck) {
            if (faults.size() >= AGAIN) { bad = "画面几分钟里停了 " + (AGAIN + 1) + " 次，不再重开。"; return; }
            faults.add(now);
        }
        stuck = false;
        long wait = WAIT_MS[Math.min(restarts.size(), WAIT_MS.length - 1)];
        restarts.add(now);
        opened = now + wait;
        ready = false;
        c.box.warn("投屏", name() + "：画面进程没了，" + (wait < 1000 ? "" : wait / 1000 + " 秒后") + "重开第 " + restarts.size() + " 次");
        ui.postDelayed(this::start, wait);
    }

    private void unbind() {
        if (!bound) return;
        bound = false;
        try { app.unbindService(this); } catch (IllegalArgumentException e) { /* 系统已经替我们断开 */ }
    }

    private void kill() {
        if (pid != 0) { killed = true; Process.killProcess(pid); }
        else if (closed) { unbind(); end(); }
    }

    /** 请它把屏刷透明再走，到点没走就直接收掉 */
    private void leave() {
        Wire.tell(remote, Wire.CLOSE, null);
        ui.postDelayed(this::kill, LEAVE_MS);
        ui.postDelayed(() -> { unbind(); end(); }, LEAVE_MS + 1000);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        cut();
        if (remote != null) leave();
        // 那个进程还在起：等它起来了请它走。现在就松手，会剩下一个什么都不做的进程
        else if (bound) ui.postDelayed(() -> { unbind(); end(); }, COMING_MS);
        else end();
    }

    @Override public void closeImmediate() {
        boolean was = closed;
        closed = true;
        cut();
        if (!was || !ended) kill();
    }

    /** 进程已经不在了。它走之前刷过一遍，这里再刷一遍：崩掉的、被收掉的来不及自己刷 */
    private void end() {
        if (ended) return;
        ended = true;
        ui.removeCallbacksAndMessages(null);
        clear();
        if (after != null) ui.postDelayed(after, 300);
    }

    private void clear() {
        try { OutWindow.clearOnce(app, display, "clear-" + out, overlay); }
        catch (RuntimeException e) { c.box.warn("投屏", name() + "：清屏没成 " + e.getMessage()); }
    }

    boolean ended() { return ended; }
    @Override public boolean over() { return ended; }

    /** 上一个还没走完时，走完了再做 r */
    void then(Runnable r) { after = r; }

    // ------------------------------------------------------------ 看着它

    @Override public String trouble() {
        if (closed) return null;
        if (bad != null) return bad;
        long now = SystemClock.uptimeMillis(), gap = now - looked;
        looked = now;
        // 屏灭了系统就不让画，不算停
        if (display.getState() == Display.STATE_OFF) { seen = opened = now; return null; }
        // 平常一秒来看一次。隔了这么久才来，是整台车机刚才卡住了：先让它缓一秒再说
        if (gap > 2500) calm = now + 1000;
        long quiet = ready ? now - seen : now - opened;
        // 自己擦干净了的不急：多半是头一次画立体的车、打开很大的图，让它画完。收掉重开，又要从头画一遍
        if (quiet < (!ready ? START_MS : veiled ? VEILED_MS : QUIET_MS) || now < calm && quiet < 3 * QUIET_MS) return null;
        c.box.warn("投屏", name() + "：" + (ready ? "画面停了 " : "等了 ") + quiet / 1000 + " 秒" + (ready ? "" : "还没出来") + "，收掉重开");
        opened = now;
        stuck = ready;
        ready = false;
        if (pid != 0) kill(); else bad = "画面进程起不来。";
        return null;
    }

    @Override public Map<String, Object> stats() {
        Map<String, Object> m = Json.map("out", out, "display", display.getDisplayId(), "web", true, "ready", ready, "pulls", frames, "quietMs", SystemClock.uptimeMillis() - seen, "restarts", restarts.size());
        try { if (!stat.isEmpty()) m.put("page", Json.parse(stat)); } catch (Json.ParseError e) { m.put("page", stat); }
        return m;
    }

    // ------------------------------------------------------------ 画面进程说的话，在 Binder 线程上

    @Override protected boolean onTransact(int code, Parcel d, Parcel r, int flags) throws RemoteException {
        if (code < Wire.PULL || code > Wire.CAM) return super.onTransact(code, d, r, flags);
        d.enforceInterface(Wire.TAG);
        if (getCallingUid() != Process.myUid()) throw new SecurityException("只认自己");
        switch (code) {
            case Wire.PULL: {
                long now = SystemClock.uptimeMillis();
                if (veiled) { veiled = false; note("停了 " + (now - seen) / 100 / 10.0 + " 秒，又动了"); }
                seen = now;
                frames++;
                long at = d.readLong(), pulse = c.live.pulse();
                String s = c.live.diff(at, SystemClock.elapsedRealtime(), told);
                if (!s.isEmpty()) told = pulse;
                r.writeNoException();
                r.writeString(s);
                return true;
            }
            case Wire.READY:
                seen = SystemClock.uptimeMillis();
                ready = true;
                c.guard.waiting(out, false);
                c.box.step("投屏", name() + "：画面出来了，用了 " + (seen - opened) / 100 / 10.0 + " 秒");
                return true;
            case Wire.STAT:
                stat = d.readString();
                try { c.stat(out, Json.parseObj(stat)); } catch (Json.ParseError e) { if (!odd) note("画面报的情况看不懂：" + stat); odd = true; }
                return true;
            case Wire.LOG: note(d.readString()); return true;
            // 擦要零点几秒，说的时候可能已经又动了
            case Wire.VEIL: veiled = SystemClock.uptimeMillis() - seen > 1500; return true;
            case Wire.CAM: {
                final String slot = d.readString();
                if (d.readInt() == 0) { ui.post(() -> eyes.lose(slots() + slot)); return true; }
                final String seat = d.readString(), view = d.readString();
                final int w = d.readInt(), h = d.readInt();
                final Surface s = w > 0 ? Surface.CREATOR.createFromParcel(d) : null;
                ui.post(() -> {
                    if (closed) { if (s != null) s.release(); return; }
                    eyes.place(slots() + slot, display.getDisplayId(), seat, view, s, w, h, t -> Wire.tell(remote, Wire.CAMSAY, p -> { p.writeString(slot); p.writeString(t); }));
                });
                return true;
            }
            default: {
                final String why = d.readString();
                ui.post(() -> { if (!closed) { bad = why; gone.gone(); } });
                return true;
            }
        }
    }

    /** 页面报的错记进日志，一分钟最多记十条 */
    private synchronized void note(String s) {
        long now = SystemClock.uptimeMillis();
        if (now - logAt > 60000) { logAt = now; logs = 0; }
        if (++logs <= 10) c.box.warn("画面", name() + "：" + s);
    }
}
