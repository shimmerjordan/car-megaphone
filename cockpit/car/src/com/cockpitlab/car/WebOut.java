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
 * 画面每一帧都来要一次数据，所以“多久没来要”就是“多久没动”。停在旧车速上的画面比没有画面更危险：
 * 三秒没动就把那个进程收掉、把屏刷干净，先自己重开；几分钟里反复出事才报给核心，由核心收回并上锁。
 */
final class WebOut extends Binder implements Shown, ServiceConnection {
    private static final long START_MS = 20000, QUIET_MS = 3000, LEAVE_MS = 1200, AGAIN_IN = 5 * 60000;
    private static final int AGAIN = 2;

    private final App app;
    private final Cockpit c;
    private final MapCast cast;
    private final CarEyes eyes;
    private final Display display;
    private final String out;
    private final boolean overlay, soft;
    private final Gone gone;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Long> restarts = new ArrayDeque<Long>();
    private IBinder remote;
    private boolean bound, closed, ended, killed;
    private int pid;
    private String bad;
    private Runnable after;
    private volatile boolean ready;
    private volatile long seen, opened, frames;
    private volatile String stat = "";
    /** 报的情况看不懂，已经记过一次 */
    private boolean odd;
    private long told, logAt;
    private int logs;

    WebOut(App app, Cockpit c, MapCast cast, CarEyes eyes, Display d, String out, boolean overlay, boolean soft, Gone gone) {
        this.app = app;
        this.c = c;
        this.cast = cast;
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
        cast.surface(out, null, 0, 0);
        eyes.leave(slots());
    }

    // ------------------------------------------------------------ 开、关、重开，都在主线程

    void start() {
        if (closed) return;
        opened = SystemClock.uptimeMillis();
        ready = false;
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
        if (restarts.size() >= AGAIN) { bad = "画面几分钟里停了 " + (AGAIN + 1) + " 次，不再重开。"; return; }
        restarts.add(now);
        opened = now;
        ready = false;
        c.box.warn("投屏", name() + "：画面进程没了，重开第 " + restarts.size() + " 次");
        ui.postDelayed(this::start, 800);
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
        if (remote == null) { unbind(); end(); } else leave();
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
        long now = SystemClock.uptimeMillis();
        // 屏灭了系统就不让画，不算停
        if (display.getState() == Display.STATE_OFF) { seen = opened = now; return null; }
        long quiet = ready ? now - seen : now - opened;
        if (quiet < (ready ? QUIET_MS : START_MS)) return null;
        c.box.warn("投屏", name() + "：" + (ready ? "画面停了 " : "等了 ") + quiet / 1000 + " 秒" + (ready ? "" : "还没出来") + "，收掉重开");
        opened = now;
        ready = false;
        if (pid != 0) kill(); else bad = "画面进程起不来。";
        return null;
    }

    @Override public Map<String, Object> stats() {
        Map<String, Object> m = Json.map("out", out, "display", display.getDisplayId(), "web", true, "ready", ready, "pulls", frames, "quietMs", SystemClock.uptimeMillis() - seen, "restarts", restarts.size());
        try { if (!stat.isEmpty()) m.put("page", Json.parse(stat)); } catch (Json.ParseError e) { m.put("page", stat); }
        return m;
    }

    /** 屏上现在的样子，JPEG。没有就返回 null。不能在主线程上调用，要等一两帧 */
    byte[] shot() {
        byte[] b = Wire.call(remote, Wire.SHOT, null, Parcel::createByteArray);
        return b == null || b.length == 0 ? null : b;
    }

    // ------------------------------------------------------------ 画面进程说的话，在 Binder 线程上

    @Override protected boolean onTransact(int code, Parcel d, Parcel r, int flags) throws RemoteException {
        if (code < Wire.PULL || code > Wire.CAM) return super.onTransact(code, d, r, flags);
        d.enforceInterface(Wire.TAG);
        if (getCallingUid() != Process.myUid()) throw new SecurityException("只认自己");
        switch (code) {
            case Wire.PULL: {
                seen = SystemClock.uptimeMillis();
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
                c.box.step("投屏", name() + "：画面出来了，用了 " + (seen - opened) / 100 / 10.0 + " 秒");
                return true;
            case Wire.STAT:
                stat = d.readString();
                try { c.stat(out, Json.parseObj(stat)); } catch (Json.ParseError e) { if (!odd) note("画面报的情况看不懂：" + stat); odd = true; }
                return true;
            case Wire.LOG: note(d.readString()); return true;
            case Wire.SURFACE: {
                final boolean on = d.readInt() != 0;
                final Surface s = on ? Surface.CREATOR.createFromParcel(d) : null;
                final int w = on ? d.readInt() : 0, h = on ? d.readInt() : 0;
                ui.post(() -> { if (closed) { if (s != null) s.release(); } else cast.surface(out, s, w, h); });
                return true;
            }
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
