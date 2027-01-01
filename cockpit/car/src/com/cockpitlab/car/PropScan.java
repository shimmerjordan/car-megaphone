package com.cockpitlab.car;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.SystemClock;

import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.cap.Tape;

import java.io.Closeable;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 标准车辆接口（com.android.car）的属性：先要清单，再慢慢读一遍，之后只盯着读得出值的那几个。
 * 只调用“列清单”和“读”，没有写。每读一个歇几毫秒，不和车机抢。
 */
final class PropScan {
    /** 坦克400 上已经读过、有值的那些，再加一个车速。一遍都没扫过时先盯它们 */
    private static final int[] KNOWN = {0x11600207, 0x1160030c, 0x11600309, 0x11600307, 0x11600106, 0x11600104, 0x11400401, 0x11400400, 0x11200405, 0x11200402, 0x1120030b, 0x1120030a, 0x11200308, 0x11100101};
    /** 上一遍读得出值的属性，盯变化时只看这些 */
    private static volatile List<int[]> live;

    private final Context ctx;

    PropScan(Context ctx) { this.ctx = ctx; }

    void collect(Capture.Shelf s) {
        s.put("props/list.txt", "车辆属性清单", 30, this::list);
        s.put("props/values.txt", "车辆属性的值", 240, this::sweep);
    }

    // ------------------------------------------------------------ 连接

    private static final class Link implements ServiceConnection, Closeable {
        final Context ctx;
        final CountDownLatch up = new CountDownLatch(1);
        volatile IBinder binder;
        volatile boolean gone;
        Object face;
        Class<?> type;
        Method get;

        Link(Context ctx) { this.ctx = ctx; }

        @Override public void onServiceConnected(ComponentName n, IBinder b) { binder = b; up.countDown(); }
        @Override public void onServiceDisconnected(ComponentName n) { gone = true; }

        Link open() throws Exception {
            if (!ctx.bindService(new Intent("android.car.ICar").setPackage("com.android.car"), this, Context.BIND_AUTO_CREATE)) { close(); throw new IOException("这台设备没有标准车辆接口"); }
            if (!up.await(8, TimeUnit.SECONDS)) { close(); throw new IOException("车辆服务一直没有回应"); }
            try {
                IBinder p = CarLink.service(binder);
                if (p == null) throw new IOException("车辆服务不提供属性接口");
                type = Class.forName("android.car.hardware.property.ICarProperty");
                face = Class.forName("android.car.hardware.property.ICarProperty$Stub").getMethod("asInterface", IBinder.class).invoke(null, p);
                get = type.getMethod("getProperty", int.class, int.class);
                return this;
            } catch (Exception | LinkageError e) { close(); throw e instanceof Exception ? (Exception) e : new IOException(e.toString()); }
        }

        List<?> list() throws Exception { return (List<?>) type.getMethod("getPropertyList").invoke(face); }

        @Override public void close() { try { ctx.unbindService(this); } catch (IllegalArgumentException e) { /* 本来就没绑上 */ } }
    }

    private static Object call(Object o, String m) throws Exception { return o.getClass().getMethod(m).invoke(o); }

    private static String name(int id) { return String.format("0x%08x", id); }

    /** 数组也展开成文字 */
    static String show(Object v) {
        if (v == null) return "null";
        if (!v.getClass().isArray()) return v.toString();
        StringBuilder b = new StringBuilder("[");
        int n = Array.getLength(v);
        for (int i = 0; i < n && i < 256; i++) b.append(i > 0 ? ", " : "").append(show(Array.get(v, i)));
        return b.append(n > 256 ? ", …共 " + n + " 个]" : "]").toString();
    }

    // ------------------------------------------------------------ 读

    private void list(Capture.Sheet o) throws Exception {
        try (Link k = new Link(ctx).open()) {
            List<?> l = k.list();
            o.line("共 " + l.size() + " 个。access 1=读 2=写 3=读写，changeMode 0=不变 1=变了才报 2=连续");
            for (Object c : l) o.line(name((Integer) call(c, "getPropertyId")) + " " + c);
        }
    }

    private static int[] areas(Object cfg) {
        try {
            Object a = call(cfg, "getAreaIds");
            if (a instanceof int[] && ((int[]) a).length > 0) return (int[]) a;
        } catch (Exception e) { /* 老接口没有这个方法，当成不分区域 */ }
        return new int[]{0};
    }

    /** 返回要写下来的一行；读不出值返回 null，原因记进 why */
    private static String read(Link k, int id, int area, Map<String, Integer> why) {
        try {
            Object v = k.get.invoke(k.face, id, area);
            if (v == null) { count(why, "返回空"); return null; }
            int st = (Integer) call(v, "getStatus");
            Object x = call(v, "getValue");
            if (st != 0) { count(why, "状态 " + st); return null; }
            return show(x) + " (" + (x == null ? "null" : x.getClass().getSimpleName()) + ")";
        } catch (InvocationTargetException e) {
            Throwable t = e.getCause();
            count(why, t == null ? "出错" : t.getClass().getSimpleName());
        } catch (Exception e) { count(why, e.getClass().getSimpleName()); }
        return null;
    }

    private static void count(Map<String, Integer> m, String k) { Integer n = m.get(k); m.put(k, n == null ? 1 : n + 1); }

    void sweep(Capture.Sheet o) throws Exception {
        List<int[]> ok = new ArrayList<>();
        Map<String, Integer> why = new TreeMap<>();
        try (Link k = new Link(ctx).open()) {
            for (Object c : k.list()) {
                if (k.gone) { o.line("车辆服务断开了，后面的没有读"); break; }
                int id = (Integer) call(c, "getPropertyId"), access = 3, mode = 1;
                try { access = (Integer) call(c, "getAccess"); mode = (Integer) call(c, "getChangeMode"); } catch (Exception e) { /* 按能读处理 */ }
                if ((access & 1) == 0) { count(why, "只能写"); continue; }
                for (int a : areas(c)) {
                    String v = read(k, id, a, why);
                    Thread.sleep(6);
                    // 第一个区域都读不出来，别的区域不用再问
                    if (v == null) break;
                    o.line(name(id) + " 区域 " + a + " = " + v);
                    if (mode != 0 && ok.size() < 300) ok.add(new int[]{id, a});
                }
            }
        }
        for (Map.Entry<String, Integer> e : why.entrySet()) o.line("没有值：" + e.getKey() + " " + e.getValue() + " 个");
        if (ok.isEmpty()) return;
        live = ok;
        // 行车采集不扫属性，照停车时扫出来的盯
        StringBuilder b = new StringBuilder();
        for (int[] p : ok) b.append(p[0]).append(':').append(p[1]).append(' ');
        ctx.getSharedPreferences("props", Context.MODE_PRIVATE).edit().putString("live", b.toString().trim()).apply();
    }

    private static List<int[]> remembered(Context ctx) {
        List<int[]> a = new ArrayList<>();
        try {
            for (String s : ctx.getSharedPreferences("props", Context.MODE_PRIVATE).getString("live", "").split(" ")) if (!s.isEmpty()) a.add(new int[]{Integer.parseInt(s.split(":")[0]), Integer.parseInt(s.split(":")[1])});
        } catch (RuntimeException e) { a.clear(); }
        if (a.isEmpty()) for (int id : KNOWN) a.add(new int[]{id, 0});
        return a;
    }

    void one(Capture.Sheet o, int id, int area) throws Exception {
        Map<String, Integer> why = new TreeMap<>();
        try (Link k = new Link(ctx).open()) { String v = read(k, id, area, why); o.line(name(id) + " 区域 " + area + " = " + (v == null ? "没有值 " + why : v)); }
    }

    // ------------------------------------------------------------ 盯变化

    /** 每秒最多四遍，变了才记。停车采集扫完新的一遍后自动换成新清单。车辆服务慢的时候自动放慢 */
    static Closeable watch(Context ctx, Tape t) {
        if (live == null) live = remembered(ctx);
        Thread th = new Thread(() -> {
            Map<Long, String> old = new HashMap<>();
            Link k = null;
            try {
                k = new Link(ctx).open();
                while (!Thread.interrupted()) {
                    if (k.gone) { t.put(Tape.NOTE, "车辆服务断开了，不再盯车辆属性"); return; }
                    List<int[]> l = live;
                    long at = SystemClock.elapsedRealtime();
                    Map<String, Integer> why = new HashMap<>();
                    for (int[] p : l) {
                        String v = read(k, p[0], p[1], why), was = old.put((long) p[0] << 32 | p[1] & 0xffffffffL, String.valueOf(v));
                        // 第一遍看到的也记下来，不然不知道变之前是多少
                        if (was == null ? v != null : !was.equals(String.valueOf(v))) t.put(Tape.PROP, name(p[0]) + " 区域 " + p[1] + " = " + v);
                    }
                    long cost = SystemClock.elapsedRealtime() - at;
                    Thread.sleep(Math.max(250, Math.min(5000, cost * 4)));
                }
            } catch (InterruptedException e) { /* 采集结束 */ }
            catch (Exception e) { t.put(Tape.NOTE, "车辆属性没盯住：" + e); }
            finally { if (k != null) k.close(); }
        }, "cap-prop");
        th.setDaemon(true);
        th.start();
        return th::interrupt;
    }
}
