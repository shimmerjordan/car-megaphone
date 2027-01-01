package com.car.talk;

import android.content.Context;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;

import com.car.talk.link.Log;
import com.car.talk.link.Mind;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 平台适配服务只读车辆状态采集（com.beantechs.adapterservice / IPlatformAdapter）。
 *
 * 严格安全边界：
 *  1. 仅通过 ServiceManager.getService("com.beantechs.adapterservice") 获取本地只读缓存接口，
 *     校验 descriptor 必须等于 com.beantechs.adapterservice.remote.IPlatformAdapter；
 *  2. 仅调用事务码 3（只读 getData(appKey, dataId) -> String），绝不调用 setData，绝不注册任何监听回调；
 *  3. 内置持久化防重启保护文件（adapter_guard，同步落盘 fsync）：
 *     首次探测前写入 probing，安全返回后写 ok；若上次探测中途异常退出或车机重启，
 *     下次启动检测到残留 probing 会永久标记为 blocked 并自动跳过，确保绝不引发反复重启。
 */
final class AdapterSignals {
    private static final String TAG = "AdapterSignals";
    static final String SERVICE = "com.beantechs.adapterservice";
    static final String DESCRIPTOR = "com.beantechs.adapterservice.remote.IPlatformAdapter";
    static final int TRANSACT_GET_DATA = 3;
    private static final String GUARD_FILE = "adapter_guard";

    /** 后台轮询的只读核心状态键（不含车架号/账号等隐私项） */
    private static final String[] LIVE_KEYS = {
            "car.basic.power_mode",
            "car.basic.driving_ready_state",
            "car.basic.engine_state",
            "car.basic.gear_status",
            "car.basic.current_gear",
            "car.basic.vehicle_speed",
            "car.basic.door_lock_status",
            "car.basic.door_status",
            "car.ev_info.battery_charge_percentage",
            "car.ev_info.cur_battery_power_percentage",
            "car.basic.battery_power_level",
            "car.basic.engine_speed"
    };

    /** 仅在诊断/上报时做一次只读采样的扩展配置与工况键 */
    private static final String[] DIAG_KEYS = {
            "car.basic.outside_temp",
            "car.basic.coolant_temp",
            "car.basic.remain_fuel_percentage",
            "car.basic.remain_odometer",
            "car.ev.setting.avas_enable",
            "car.ev.setting.avas_config",
            "car.configure.speaker",
            "car.configure.power_type",
            "car.configure.electric_sound_reminder",
            "sys.basic.power_mode",
            "sys.settings.audio.external_amp_enable",
            "sys.settings.audio.system_acoustics_enable",
            "car.door_lock_setting.unlock_by_flameout",
            "car.door_lock_setting.locked_by_speed"
    };

    interface Listener {
        void onAdapterUpdated();
    }

    private static volatile AdapterSignals I;
    private static volatile Listener listener;

    private static volatile int ignition = -1;
    private static volatile String gear = "";
    private static volatile boolean manual;
    private static volatile int cog = -1;
    private static volatile float speedKmh = -1f;
    private static volatile long speedAt;
    private static volatile int battery = -1;
    private static volatile int hvBattery = -1;
    private static volatile int rpm = -1;
    private static volatile long rpmAt;
    private static volatile Boolean doorLocked;
    private static volatile Boolean doorOpen;
    private static volatile boolean ready;
    private static volatile boolean engineRunning;
    private static volatile boolean available;
    private static volatile long lastPollAt;

    static void setListener(Listener l) { listener = l; }

    private static volatile List<CarFile.AdpRule> configuredRules = new ArrayList<CarFile.AdpRule>();

    /** 由持有车型配置的 CarState 在启动前注入只读映射规则（纯 Java 测试也可直接调用） */
    static synchronized void configure(List<CarFile.AdpRule> rules) {
        configuredRules = rules == null ? new ArrayList<CarFile.AdpRule>() : new ArrayList<CarFile.AdpRule>(rules);
        if (I != null) {
            I = new AdapterSignals(I.app, new AdpState(configuredRules));
        }
    }

    static synchronized AdapterSignals get(Context c) {
        if (I == null) I = new AdapterSignals(c.getApplicationContext(), new AdpState(configuredRules));
        return I;
    }

    AdpState adpState() { return adp; }

    static boolean available() { return available; }
    static int ignition() { return fresh() ? ignition : -1; }
    static String gear() { return fresh() ? gear : ""; }
    static boolean manual() { return fresh() && manual; }
    static int cog() { return fresh() ? cog : -1; }
    static float speedKmh() { return speedWithin(5000) ? speedKmh : -1f; }
    static boolean speedWithin(long ms) { return speedKmh >= 0 && CarLog.recent(speedAt, SystemClock.elapsedRealtime(), ms); }
    static int battery() { return fresh() ? battery : -1; }
    static int rpm() { return rpm >= 0 && CarLog.recent(rpmAt, SystemClock.elapsedRealtime(), 5000) ? rpm : -1; }
    static Boolean doorLocked() { return fresh() ? doorLocked : null; }
    static Boolean doorOpen() { return fresh() ? doorOpen : null; }
    static boolean engineRunning() { return fresh() && engineRunning; }
    static boolean drivingReady() { return fresh() && ready; }

    private static boolean fresh() {
        return available && CarLog.recent(lastPollAt, SystemClock.elapsedRealtime(), 15000);
    }

    private final Context app;
    private final File guardFile;
    /** 车型配置 adp 声明的只读键映射（始终非空列表） */
    final AdpState adp;
    /** 调度：key → 下次到期单调毫秒 */
    private final Map<String, Long> nextDue = new LinkedHashMap<String, Long>();
    /** 每秒 Binder 调用预算（保护全车共用的适配服务，默认不超过 120 次/秒） */
    private static final int MAX_CALLS_PER_SEC = 120;
    private long budgetWindowMs;
    private int budgetUsed;
    private final Map<String, String> snapshot = new LinkedHashMap<String, String>();
    private volatile boolean polling;
    private volatile boolean probed;
    private volatile String status = "尚未探测";
    private IBinder binder;
    private Thread thread;

    private AdapterSignals(Context c, AdpState state) {
        app = c;
        guardFile = new File(c.getFilesDir(), GUARD_FILE);
        adp = state == null ? new AdpState(new ArrayList<CarFile.AdpRule>()) : state;
    }

    /** 供测试与指定车型配置初始化 */
    static synchronized AdapterSignals withRules(Context c, List<CarFile.AdpRule> rules) {
        I = new AdapterSignals(c.getApplicationContext(), new AdpState(rules));
        return I;
    }

    /** 给 AdpState 直接喂入模拟值（离线测试用） */
    void putForTest(String key, String value, long monoMs) { adp.put(key, value, monoMs); }

    /** 启动只读轮询（自带持久化防重启保护，重复调用安全） */
    synchronized void start() {
        if (polling) return;
        polling = true;
        thread = new Thread(new Runnable() {
            @Override public void run() { pollLoop(); }
        }, "adapter-ro");
        thread.setDaemon(true);
        thread.start();
    }

    synchronized void stop() {
        polling = false;
        binder = null;
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    private void pollLoop() {
        if (!connectSafely()) {
            polling = false;
            return;
        }
        while (polling) {
            try {
                if (!pollOnce()) {
                    sleepQuiet(5000);
                    if (!connectSafely()) break;
                    continue;
                }
            } catch (Throwable e) {
                Log.w(TAG, "轮询异常: " + e.getClass().getSimpleName());
                binder = null;
                sleepQuiet(5000);
            }
            sleepQuiet(300L);
        }
    }

    private synchronized boolean connectSafely() {
        probed = true;
        if (binder != null) {
            try { if (binder.isBinderAlive()) return true; } catch (Throwable ignore) { }
            binder = null;
        }
        if (guardBlocks(guardFile)) {
            status = "检测到上次探测未正常完成，已自动跳过以防异常";
            Log.w(TAG, status);
            return false;
        }
        boolean firstGuard = !guardOk(guardFile);
        if (firstGuard) guardBegin(guardFile);
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getService = sm.getMethod("getService", String.class);
            IBinder b = (IBinder) getService.invoke(null, SERVICE);
            if (b == null) {
                status = "未发现服务 " + SERVICE;
                if (firstGuard) guardFinish(guardFile);
                return false;
            }
            String desc;
            try { desc = b.getInterfaceDescriptor(); } catch (Throwable t) { desc = null; }
            if (desc == null || !DESCRIPTOR.equals(desc)) {
                status = "接口不匹配：" + String.valueOf(desc);
                if (firstGuard) guardFinish(guardFile);
                return false;
            }
            // 做一次最小只读试探
            String probeVal = transactGetData(b, app.getPackageName(), "car.basic.power_mode");
            binder = b;
            available = true;
            status = "已连接（只读 getData，power_mode=" + safeVal(probeVal) + "）";
            if (firstGuard) guardFinish(guardFile);
            Log.i(TAG, status);
            return true;
        } catch (Throwable t) {
            status = "连接或读取失败：" + t.getClass().getSimpleName() + (t.getMessage() == null ? "" : " " + t.getMessage());
            if (firstGuard) guardFinish(guardFile);
            Log.w(TAG, status);
            return false;
        }
    }

    private boolean pollOnce() {
        IBinder b = binder;
        if (b == null) return false;
        String pkg = app.getPackageName();
        int hits = 0;
        boolean changed = false;
        long now = SystemClock.elapsedRealtime();
        if (now - budgetWindowMs >= 1000L) { budgetWindowMs = now; budgetUsed = 0; }

        // 1. 原有核心 LIVE_KEYS（保持原有语义；周期按到期调度，首次立即轮）
        for (String key : LIVE_KEYS) {
            Long due = nextDue.get("L:" + key);
            if (due != null && now < due) continue;
            if (!consumeBudget(now)) break;
            nextDue.put("L:" + key, now + 1500L);
            try {
                String raw = transactGetData(b, pkg, key);
                if (raw == null) continue;
                String clean = safeVal(raw);
                synchronized (snapshot) {
                    String prev = snapshot.put(key, clean);
                    if (!clean.equals(prev)) changed = true;
                }
                if (clean.length() > 0 && !"null".equalsIgnoreCase(clean) && !clean.startsWith("<")) {
                    hits++;
                    applyKey(key, clean, now);
                }
            } catch (Throwable e) {
                if (!isAlive(b)) { binder = null; return false; }
            }
        }

        // 2. 车型 adp 映射里的 getData 键：按 key 去重（多规则共用同一键时只请求一次），共享最小轮询周期
        Map<String, Long> periods = new LinkedHashMap<String, Long>();
        for (CarFile.AdpRule r : adpRules()) {
            Long cur = periods.get(r.key);
            if (cur == null || r.periodMs < cur) periods.put(r.key, (long) r.periodMs);
        }
        boolean budgetOut = false;
        for (Map.Entry<String, Long> e : periods.entrySet()) {
            String key = e.getKey();
            String tag = "A:" + key;
            Long due = nextDue.get(tag);
            if (due != null && now < due) continue;
            if (!consumeBudget(now)) { budgetOut = true; break; }  // 不推进 nextDue，下一轮（300ms 后）优先补采
            nextDue.put(tag, now + e.getValue());
            try {
                String raw = transactGetData(b, pkg, key);
                if (raw == null) continue;
                String clean = safeVal(raw);
                synchronized (snapshot) {
                    String prev = snapshot.put(key, clean);
                    if (!clean.equals(prev)) changed = true;
                }
                adp.put(key, raw, now);
                if (clean.length() > 0 && !"null".equalsIgnoreCase(clean) && !clean.startsWith("<")) hits++;
            } catch (Throwable ex) {
                if (!isAlive(b)) { binder = null; return false; }
            }
        }

        if (hits > 0) {
            available = true;
            lastPollAt = now;
            if (changed) {
                Listener l = listener;
                if (l != null) l.onAdapterUpdated();
            }
        }
        return true;
    }

    private List<CarFile.AdpRule> adpRules() {
        List<CarFile.AdpRule> out = new ArrayList<CarFile.AdpRule>();
        // 不依赖 getDeclaredRules 反射：AdpState 保存规则列表并提供读取
        out.addAll(adp.rules());
        return out;
    }

    private boolean consumeBudget(long now) {
        if (now - budgetWindowMs >= 1000L) { budgetWindowMs = now; budgetUsed = 0; }
        if (budgetUsed >= MAX_CALLS_PER_SEC) return false;
        budgetUsed++;
        return true;
    }

    private void applyKey(String key, String raw, long now) {
        switch (key) {
            case "car.basic.power_mode": {
                int p = parsePowerMode(raw);
                if (p >= 0) ignition = p;
                break;
            }
            case "car.basic.driving_ready_state":
                ready = "1".equals(raw) || "true".equalsIgnoreCase(raw);
                break;
            case "car.basic.engine_state":
                engineRunning = "2".equals(raw) || "1".equals(raw) || "running".equalsIgnoreCase(raw);
                break;
            case "car.basic.gear_status": {
                String g = parseGearStatus(raw);
                if (g.length() > 0) {
                    gear = g;
                    manual = parseManual(raw);
                }
                break;
            }
            case "car.basic.current_gear": {
                int c = parseCog(raw);
                if (c >= 0) cog = c;
                break;
            }
            case "car.basic.vehicle_speed": {
                float v = parseSpeedKmh(raw);
                if (v >= 0f) {
                    speedKmh = v;
                    speedAt = now;
                }
                break;
            }
            case "car.basic.door_lock_status": {
                Boolean l = parseDoorLocked(raw);
                if (l != null) doorLocked = l;
                break;
            }
            case "car.basic.door_status": {
                Boolean d = parseDoorOpen(raw);
                if (d != null) doorOpen = d;
                break;
            }
            case "car.ev_info.battery_charge_percentage":
            case "car.ev_info.cur_battery_power_percentage": {
                int pct = parseBattery(raw);
                if (pct >= 0) {
                    hvBattery = pct;
                    battery = pct;
                }
                break;
            }
            case "car.basic.battery_power_level": {
                // 实车上该项常为 12V 小电瓶电量，绝不覆盖动力电池 SOC（cur_battery_power_percentage）
                int pct = parseBattery(raw);
                if (pct >= 0 && hvBattery < 0) battery = pct;
                break;
            }
            case "car.basic.engine_speed": {
                int r = parseRpm(raw);
                if (r >= 0) {
                    rpm = r;
                    rpmAt = now;
                }
                break;
            }
        }
    }

    /** 诊断/上报时做一次完整只读快照 */
    static String report(Context c) {
        AdapterSignals a = get(c);
        if (!a.probed) a.connectSafely();
        StringBuilder s = new StringBuilder();
        s.append("状态：").append(a.status).append('\n');
        IBinder b = a.binder;
        if (b != null && isAlive(b)) {
            a.pollOnce();
            String pkg = a.app.getPackageName();
            for (String key : DIAG_KEYS) {
                try {
                    String raw = transactGetData(b, pkg, key);
                    if (raw != null && raw.trim().length() > 0 && !"null".equalsIgnoreCase(raw.trim())) {
                        String val = safeVal(raw);
                        if (!Mind.whose(key, val)) synchronized (a.snapshot) { a.snapshot.put(key, val); }
                    }
                } catch (Throwable ignore) { }
            }
        }
        synchronized (a.snapshot) {
            if (a.snapshot.isEmpty()) s.append("未读到任何键值\n");
            else for (Map.Entry<String, String> e : a.snapshot.entrySet()) {
                if (e.getValue().length() > 0 && !Mind.whose(e.getKey(), e.getValue())) {
                    s.append("  ").append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
                }
            }
        }
        return Mind.noId(s.toString());
    }

    static String brief(Context c) {
        AdapterSignals a = get(c);
        if (!a.probed) return "未探测";
        synchronized (a.snapshot) {
            return a.status + (a.snapshot.isEmpty() ? "" : "，读到 " + a.snapshot.size() + " 项");
        }
    }

    private static String transactGetData(IBinder b, String appKey, String dataId) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(appKey);
            data.writeString(dataId);
            boolean ok = b.transact(TRANSACT_GET_DATA, data, reply, 0);
            if (!ok) return null;
            reply.readException();
            return reply.readString();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static boolean isAlive(IBinder b) {
        try { return b != null && b.isBinderAlive(); } catch (Throwable t) { return false; }
    }

    private static String safeVal(String raw) {
        if (raw == null) return "";
        String t = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return t.length() > 80 ? t.substring(0, 80) + "…" : t;
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // ---------------------------------------------------------------- 防重启保护状态机（纯文件操作，便于离线单测）

    /** 检查是否应当阻止探测：若上次遗留 probing 或已标记 blocked，写盘 blocked 并返回 true */
    static boolean guardBlocks(File f) {
        String s = readGuard(f);
        if ("blocked".equals(s)) return true;
        if ("probing".equals(s)) {
            writeGuard(f, "blocked");
            return true;
        }
        return false;
    }

    static boolean guardOk(File f) { return "ok".equals(readGuard(f)); }
    static void guardBegin(File f) { writeGuard(f, "probing"); }
    static void guardFinish(File f) { writeGuard(f, "ok"); }

    private static String readGuard(File f) {
        if (f == null || !f.isFile()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[64];
            int n = in.read(buf);
            if (n > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    private static void writeGuard(File f, String state) {
        if (f == null) return;
        File p = f.getParentFile();
        if (p != null && !p.isDirectory()) p.mkdirs();
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(state.getBytes(StandardCharsets.UTF_8));
            o.flush();
            try { o.getFD().sync(); } catch (IOException ignore) { }
        } catch (IOException ignore) { }
    }

    // ---------------------------------------------------------------- 车辆键值解析（纯计算，供离线自检）

    /** car.basic.power_mode：0=OFF -> 1, 1=ACC -> 3, 2=ON/RUN -> 4 */
    static int parsePowerMode(String raw) {
        if (raw == null) return -1;
        String s = raw.trim().toUpperCase(Locale.US);
        if ("0".equals(s) || "OFF".equals(s)) return 1;
        if ("1".equals(s) || "ACC".equals(s)) return 3;
        if ("2".equals(s) || "ON".equals(s) || "RUN".equals(s)) return 4;
        return -1;
    }

    /** car.basic.gear_status（实车对照：3=P, 4=R, 0=N, 2=D, 5=M） */
    static String parseGearStatus(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toUpperCase(Locale.US);
        if ("3".equals(s) || "P".equals(s)) return "P";
        if ("4".equals(s) || "R".equals(s)) return "R";
        if ("0".equals(s) || "N".equals(s)) return "N";
        if ("2".equals(s) || "5".equals(s) || "D".equals(s) || "M".equals(s)) return "D";
        return "";
    }

    static boolean parseManual(String raw) {
        if (raw == null) return false;
        String s = raw.trim().toUpperCase(Locale.US);
        return "5".equals(s) || "M".equals(s);
    }

    /** car.basic.current_gear：1..9 返回实际前进挡，否则 -1 */
    static int parseCog(String raw) {
        if (raw == null) return -1;
        String s = raw.trim().toUpperCase(Locale.US);
        if (s.startsWith("D") || s.startsWith("M")) s = s.substring(1);
        try {
            int g = Integer.parseInt(s);
            return g >= 1 && g <= 9 ? g : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static float parseSpeedKmh(String raw) {
        if (raw == null) return -1f;
        try {
            float v = Float.parseFloat(raw.trim());
            return Float.isFinite(v) && v >= 0f && v <= 300f ? v : -1f;
        } catch (NumberFormatException e) {
            return -1f;
        }
    }

    static int parseBattery(String raw) {
        if (raw == null) return -1;
        try {
            double v = Double.parseDouble(raw.trim());
            if (Double.isNaN(v) || Double.isInfinite(v)) return -1;
            int n = (int) Math.round(v > 0 && v <= 1 ? v * 100 : v);
            return n >= 1 && n <= 100 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static int parseRpm(String raw) {
        if (raw == null) return -1;
        try {
            int n = (int) Math.round(Double.parseDouble(raw.trim()));
            return n >= 0 && n <= 10000 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 保守解析中控锁状态（实车 1=锁、3=未锁，同步兼容 locked/unlocked；多字段 JSON 仍不盲判） */
    static Boolean parseDoorLocked(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toLowerCase(Locale.US);
        if ("1".equals(s) || "locked".equals(s) || "true".equals(s)) return Boolean.TRUE;
        if ("3".equals(s) || "unlocked".equals(s) || "false".equals(s)) return Boolean.FALSE;
        return null;
    }

    /** 解析车门开关状态（实车常见 {1,0,0,0,0,0} / {0,0,0,0,-1,-1} 六位数组，或 open/closed） */
    static Boolean parseDoorOpen(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toLowerCase(Locale.US);
        if ("open".equals(s) || "true".equals(s)) return Boolean.TRUE;
        if ("closed".equals(s) || "close".equals(s) || "false".equals(s)) return Boolean.FALSE;
        if (s.startsWith("{") && s.endsWith("}")) {
            String inner = s.substring(1, s.length() - 1).trim();
            if (inner.isEmpty()) return null;
            boolean sawClosed = false;
            for (String part : inner.split(",")) {
                String v = part.trim();
                if ("1".equals(v)) return Boolean.TRUE;
                if ("0".equals(v)) sawClosed = true;
            }
            return sawClosed ? Boolean.FALSE : null;
        }
        return null;
    }
}
