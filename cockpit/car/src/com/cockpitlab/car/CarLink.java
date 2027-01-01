package com.cockpitlab.car;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.sig.Sig;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 标准 Android Automotive 车辆接口，只读，只轮询。
 * 不写任何属性，不订阅事件，也不碰车厂自己的车辆服务。只读系统列出来允许我们读的属性。
 */
final class CarLink implements ServiceConnection {
    private static final int SPEED = 0x11600207, GEAR = 0x11400401, GEAR_SEL = 0x11400400, IGNITION = 0x11400409, TURN = 0x11400408,
            HAZARD = 0x11400E03, RPM = 0x11600305, COOLANT = 0x11600301, OUT_TEMP = 0x11600703, FUEL = 0x11600307, FUEL_CAP = 0x11600104,
            BATTERY = 0x11600309, BATTERY_CAP = 0x11600106, RANGE = 0x11600308, ODO = 0x11600204, CHARGE_RATE = 0x1160030C;
    private static final int[] FAST = {SPEED, GEAR, GEAR_SEL, TURN, HAZARD, RPM, CHARGE_RATE};
    private static final int[] SLOW = {IGNITION, COOLANT, OUT_TEMP, FUEL, FUEL_CAP, BATTERY, BATTERY_CAP, RANGE, ODO};
    private static final String SRC = "车辆接口";
    private static final int PRIO = 10;

    private final Context ctx;
    private final Cockpit c;
    private HandlerThread thread;
    private Handler h;
    private volatile boolean stopped;
    private boolean bound;

    // 以下只在轮询线程上使用
    private Object prop;
    private Method get;
    private final Map<Integer, Double> now = new HashMap<Integer, Double>();
    private final Set<Integer> allowed = new HashSet<Integer>();
    private final Map<Integer, String> failed = new HashMap<Integer, String>();
    private boolean listed;
    private long lastSlow, lastGood;
    private volatile List<String> report = new ArrayList<String>();

    /** 车速的权限被设成不再询问 */
    private final boolean silent;

    CarLink(Context ctx, Cockpit c, boolean silent) { this.ctx = ctx; this.c = c; this.silent = silent; }

    void start() {
        thread = new HandlerThread("car-poll");
        thread.start();
        h = new Handler(thread.getLooper());
        bound = ctx.bindService(new Intent("android.car.ICar").setPackage("com.android.car"), this, Context.BIND_AUTO_CREATE);
        c.box.step(SRC, "bindService 返回 " + bound);
        if (!bound) { c.linkState("这台设备没有标准车辆接口"); return; }
        h.postDelayed(() -> { if (prop == null && !stopped) c.linkState("车辆服务一直没有回应"); }, 8000);
    }

    void stop() {
        stopped = true;
        if (bound) ctx.unbindService(this);
        bound = false;
        thread.quitSafely();
        c.dropSource(SRC);
    }

    @Override public void onServiceConnected(ComponentName n, final IBinder b) { h.post(() -> connected(b)); }

    @Override public void onServiceDisconnected(ComponentName n) {
        c.box.warn(SRC, "车辆服务断开");
        h.post(() -> { prop = null; h.removeCallbacks(poll); });
        c.dropSource(SRC);
        c.linkState("车辆服务断开了，等它恢复");
    }

    private static Throwable cause(Throwable t) { return t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t; }

    private void connected(IBinder b) {
        if (stopped) return;
        try {
            IBinder pb = service(b);
            if (pb == null) { c.linkState("车辆服务不提供属性接口"); return; }
            Object p = Class.forName("android.car.hardware.property.ICarProperty$Stub").getMethod("asInterface", IBinder.class).invoke(null, pb);
            Class<?> face = Class.forName("android.car.hardware.property.ICarProperty");
            get = face.getMethod("getProperty", int.class, int.class);
            c.box.step(SRC, "已拿到属性接口");
            list(face, p);
            prop = p;
            h.removeCallbacks(poll);
            h.post(poll);
        } catch (Exception | LinkageError e) {
            Throwable t = cause(e);
            c.box.crash("连接车辆接口", t);
            c.linkState("连不上车辆服务");
        }
    }

    static IBinder service(IBinder b) throws Exception {
        try {
            // 用这台车机自带的接口类，事务编号由系统自己决定，不靠猜
            Object car = Class.forName("android.car.ICar$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            return (IBinder) Class.forName("android.car.ICar").getMethod("getCarService", String.class).invoke(car, "property");
        } catch (ClassNotFoundException e) {
            // 系统库里没有这个类就按编号直接问。getCarService 是 2，坦克400 实车上验证过
            Parcel in = Parcel.obtain(), out = Parcel.obtain();
            try {
                in.writeInterfaceToken("android.car.ICar");
                in.writeString("property");
                if (!b.transact(2, in, out, 0)) return null;
                out.readException();
                return out.readStrongBinder();
            } finally { in.recycle(); out.recycle(); }
        }
    }

    private void list(Class<?> face, Object p) {
        allowed.clear();
        try {
            List<?> l = (List<?>) face.getMethod("getPropertyList").invoke(p);
            for (Object cfg : l) allowed.add(((Number) cfg.getClass().getMethod("getPropertyId").invoke(cfg)).intValue());
            listed = true;
            c.box.step(SRC, "系统允许读 " + allowed.size() + " 个属性");
        } catch (Exception e) {
            listed = false;
            c.box.warn(SRC, "拿不到属性清单，只试车速、挡位、电源挡：" + cause(e));
            allowed.add(SPEED);
            allowed.add(GEAR);
            allowed.add(GEAR_SEL);
            allowed.add(IGNITION);
        }
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (stopped || prop == null) return;
            long t = SystemClock.elapsedRealtime();
            boolean slow = t - lastSlow >= 2000;
            for (int id : FAST) read(id);
            if (slow) { lastSlow = t; for (int id : SLOW) read(id); }
            publish(t);
            if (slow) summary(t);
            // 车辆服务忙的时候自动放慢，不和它抢
            long cost = SystemClock.elapsedRealtime() - t;
            h.postDelayed(this, Math.max(250, Math.min(5000, cost * 4)));
        }
    };

    private void read(int id) {
        if (!allowed.contains(id) || failed.containsKey(id)) return;
        now.remove(id);
        try {
            Object v = get.invoke(prop, id, 0);
            if (v == null) return;
            int st = ((Number) v.getClass().getMethod("getStatus").invoke(v)).intValue();
            if (st != 0) return;
            Object x = v.getClass().getMethod("getValue").invoke(v);
            if (x instanceof Boolean) now.put(id, (Boolean) x ? 1.0 : 0.0);
            else if (x instanceof Number) now.put(id, ((Number) x).doubleValue());
        } catch (Exception e) {
            Throwable t = cause(e);
            // 没权限的不再反复问；别的错误可能是暂时的，下次再试
            if (t instanceof SecurityException) {
                failed.put(id, "没有权限");
                c.box.info(SRC, name(id) + " 没有权限");
            }
        }
    }

    private double val(int id) { Double v = now.get(id); return v == null ? Double.NaN : v; }

    private void put(Sig s, double v) { if (!Double.isNaN(v)) { c.feed(s, v, SRC, PRIO); lastGood = SystemClock.elapsedRealtime(); } }

    private void publish(long t) {
        put(Sig.SPEED, Math.abs(val(SPEED)) * 3.6);
        double g = val(GEAR);
        if (Double.isNaN(g) || g == 0) g = val(GEAR_SEL);
        if (!Double.isNaN(g) && g > 0) c.feedText(Sig.GEAR, gear((int) g), SRC, PRIO);
        double hz = val(HAZARD), tr = val(TURN);
        put(Sig.TURN, hz > 0 ? 3 : tr);
        put(Sig.RPM, val(RPM));
        // 标准里正数是充电，这里显示的是输出功率，所以取反。单位毫瓦
        put(Sig.POWER, -val(CHARGE_RATE) / 1e6);
        if (t != lastSlow) return;
        put(Sig.IGNITION, val(IGNITION));
        put(Sig.COOLANT, val(COOLANT));
        put(Sig.OUT_TEMP, val(OUT_TEMP));
        put(Sig.RANGE, val(RANGE) / 1000);
        put(Sig.ODO, val(ODO));
        if (val(FUEL_CAP) > 0) put(Sig.FUEL, Math.min(100, val(FUEL) / val(FUEL_CAP) * 100));
        if (val(BATTERY_CAP) > 0) put(Sig.SOC, Math.min(100, val(BATTERY) / val(BATTERY_CAP) * 100));
    }

    private static String gear(int g) { return g == 4 ? "P" : g == 2 ? "R" : g == 1 ? "N" : "D"; }

    private void summary(long t) {
        List<String> r = new ArrayList<String>();
        int ok = 0;
        for (int[] part : new int[][]{FAST, SLOW}) for (int id : part) {
            boolean has = now.containsKey(id);
            if (has) ok++;
            r.add(name(id) + (has ? " 有值" : refused(id) ? " 弹窗里没点允许" : failed.containsKey(id) ? " 没有权限" : allowed.contains(id) ? " 没有值" : " 系统没开放"));
        }
        // 清单里其余的只记编号，不去读
        StringBuilder more = new StringBuilder();
        for (int id : allowed) if (!known(id)) more.append(String.format("0x%08X ", id));
        if (more.length() > 0) r.add("还开放了 " + more.toString().trim());
        report = r;
        c.linkState(refused(SPEED) ? silent ? "没有车速：“位置”没有允许，系统也不再询问。到系统设置里允许，或者卸载重装" : "没有车速：问“位置”时要点允许。点错了就断开再连"
                : ok == 0 ? "连上了，但一个数都读不到" + (failed.isEmpty() ? "" : "，车机没有给权限")
                : refused(BATTERY) ? "读到 " + ok + " 项。没允许“车辆信息”，所以没有电量和油量"
                : "正常，读到 " + ok + " 项" + (listed ? "" : "（没有清单）"));
    }

    /** 可以给、但用户没点允许。这时系统不把属性列出来，看着像没开放。安卓把车速归在“位置”那一组，很容易被拒绝 */
    private boolean refused(int id) {
        String p = id == SPEED ? "android.car.permission.CAR_SPEED"
                : id == FUEL || id == BATTERY || id == RANGE || id == CHARGE_RATE ? "android.car.permission.CAR_ENERGY" : null;
        if (p == null || ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) return false;
        try {
            return (ctx.getPackageManager().getPermissionInfo(p, 0).protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS;
        } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    List<String> report() { return report; }

    private static boolean known(int id) {
        for (int[] part : new int[][]{FAST, SLOW}) for (int x : part) if (x == id) return true;
        return false;
    }

    private static String name(int id) {
        switch (id) {
            case SPEED: return "车速";
            case GEAR: return "当前挡位";
            case GEAR_SEL: return "挡位选择";
            case IGNITION: return "电源挡";
            case TURN: return "转向灯";
            case HAZARD: return "双闪";
            case RPM: return "转速";
            case COOLANT: return "水温";
            case OUT_TEMP: return "车外温度";
            case FUEL: return "油量";
            case FUEL_CAP: return "油箱容量";
            case BATTERY: return "电池电量";
            case BATTERY_CAP: return "电池容量";
            case RANGE: return "续航";
            case ODO: return "总里程";
            case CHARGE_RATE: return "电池功率";
            default: return String.format("0x%08X", id);
        }
    }
}
