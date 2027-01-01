package com.car.talk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 车外系统日志里现成的车辆信号，装上就认得，不用教。哪一行是什么，写在车型配置里（{@link CarFile}）。
 * 只做判断，不碰系统，可以单独测试。
 *
 * 坦克 400 的标准车辆属性全是系统自带的样板数据（厂牌写着 Toy Vehicle），永远不变。
 * 真的信号在车外系统的日志里，变一次打一行，比如
 *   avasSvr … [signalAdapter][1662]BCM3_DoorLockSts value:1
 */
final class CarLog {
    /** 开机记录：车外系统几点起来的，那以后和锁、门、电源有关的头一百来行 */
    static final String[] BOOT_ASK = {
            "date; pidin info 2>/dev/null | grep -i boot",
            "slog2info 2>/dev/null | grep -iE 'LockSts|LockCar|lock cur|doorWarn|DoorSts|SysPowerMod|Antitheft|welcome|wakeup|keyless' | head -n 120"};
    /** 车门锁动了一下，前后还有哪些信号跟着动 */
    static final String[] LOCK_ASK = {"slog2info 2>/dev/null | grep -iE 'lock|theft|door|PowerMod|charg|gun|plug|trunk|tail|wake|sleep|keyless|TurnLmp' | tail -n 160"};
    /** 充电枪认得对不对，别的车上还没核对过：和充电沾边的都记下来，多久以前的都要。同一种只在数字变了时留一行，电量那种一秒一行的只留最后一行 */
    static final String[] CHARGE_ASK = {"slog2info 2>/dev/null|awk '/ChargeShut/{next};/NewEnergy/{e=$0;next};tolower($0)~/charg|chrg|plug|obc|gun|battsta/{t=$0;$3=\"\";k=$0;gsub(/[0-9]/,\"\",k);if(s[k]!=$0){s[k]=$0;print t}};END{print e}'|tail -n 80"};

    /** 锁车、解锁时两边的灯也会一起闪一两下，这么久以内的不算双闪 */
    private static final long SHAKE_MS = 5000;
    /** 两边的灯前后差这么久以内，算一起亮的；灭了这么久再亮，算另外一次。锁车闪一下，解锁闪两下，中间只灭 0.33 秒 */
    private static final long PAIR_MS = 250, APART_MS = 700;
    /** 连着闪了这么久的是双闪、转向，不是锁车；这种灯停了要隔这么久再亮，才算另外一次：熄火时双闪会断一下又接着闪 */
    private static final long LONG_MS = 4000, REST_MS = 3000;
    private final CarFile file;
    CarLog(CarFile f) {
        file = f;
        left = new Lamp(f.dark);
        right = new Lamp(f.dark);
    }

    /** 空 = 还没听到过 */
    volatile Boolean locked, belted, door, charge;
    /** 四个门、后备箱、车窗这些（{@link Topic#PARTS}）：开着是 true，没听到过的没有 */
    private final Map<String, Boolean> open = new LinkedHashMap<String, Boolean>();
    /** 防盗设着没有，空 = 还没听到过；最近一次听到是什么时候 */
    volatile Boolean guard;
    volatile long guardAt;
    /** 0 断电，1 ACC，2 通电；-1 = 还没听到过 */
    volatile int power = -1;
    /** 挡位的数字，原样；空 = 还没听到过 */
    volatile String gear = "";
    /** 电量百分之几，-1 = 还没听到过 */
    volatile int battery = -1;
    /** 只拿来看的那些：名字 → {数, 什么时候变的} */
    private final Map<String, Object[]> shown = new LinkedHashMap<String, Object[]>();
    /** 两边的灯最近一次一起亮起来是什么时候，0 = 没见过。人在车外锁车、解锁，灯才会这样闪；车自己落锁、自己开锁都不闪 */
    volatile long flashAt;
    volatile float kmh = -1;
    /** 实时车速：配置里标了 live 的那条，几十毫秒一个新的 */
    volatile float pace;
    /** 刹车踩没踩（0、1）；变速箱在第几挡：0 没挂上，1～9，{@link #BACK} 倒挡。-1 = 还没听到过 */
    volatile int foot = -1, cog = -1;
    static final int BACK = -8;
    volatile int gas = -1, brake = -1;
    volatile boolean manual;
    volatile long gasAt, brakeAt, paceAt, speedAt, liveAt;
    /** 开着的时候车速几十毫秒一行，这么久没有新的就是断了。有的车匀速时不写，断过两次以后发现只是这样，就照以前的等 */
    private static final long GAP_MS = 2000, LAZY_MS = 45000;
    private volatile int lazy;
    private boolean leverSeen;

    static int percent(double v) { return v >= 0 && v <= 100 ? (int) Math.round(v) : -1; }
    static boolean recent(long at, long now, long limit) { return at > 0 && now >= at && now - at <= limit; }
    /** 标准 Android 挡位是位标志。8 是 D，16 起才有序号。 */
    static int numbered(int g) {
        return g >= 16 && g <= 4096 && (g & (g - 1)) == 0 ? Integer.numberOfTrailingZeros(g) - 3 : -1;
    }
    /** 挡杆的 P/R/N 优先于变速箱尚未更新的挡位。只有明确选择了 1～9 挡，才显示 M。 */
    static int selected(int selector, int actual) {
        return selector == 1 || selector == 2 || selector == 4 || selector == 8 || numbered(selector) > 0 ? selector : actual;
    }
    static int forward(int selector, int actual) {
        if (selector == 1 || selector == 2 || selector == 4) return -1;
        return numbered(actual) > 0 ? numbered(actual) : numbered(selector);
    }
    /** 开起来看出来的：停着时是 0、跑起来是 3，那就是 P R N D 按 0 1 2 3 排 */
    volatile boolean prnd;
    /** 听懂过哪几种 */
    final Set<String> heard = new TreeSet<String>();

    /** 这几样已经有靠得住的规则听到过，后备的规则（spare）不用了 */
    private final Set<String> sure = new HashSet<String>();
    private boolean zeroStill;
    /** 双闪正开着；最近一次锁车、解锁、防盗变了是什么时候 */
    private boolean both;
    private long shook = -SHAKE_MS;
    private final Lamp left, right;

    /** 喂一行日志。@return 听没听懂 */
    synchronized boolean line(String s, long now) {
        boolean got = false;
        long done = 0;
        for (CarFile.Rule r : file.rules) {
            if ((done >> r.slot & 1) != 0) continue;
            String[] v = from(s, r.prog) ? r.line.read(s) : null;
            if (v == null) continue;
            done |= 1L << r.slot;                       // 同一样东西，先对上的那条说了算
            if (r.fits(v) && !(r.spare && sure.contains(r.what))) got |= heard(r, v[0], now);
        }
        return got;
    }

    /** 行首写着是哪个程序打的，像 avasSvr.1749122 */
    private static boolean from(String s, String prog) {
        int i = s.indexOf(prog);
        return i >= 0 && i < 64 && i + prog.length() < s.length() && s.charAt(i + prog.length()) == '.' && (i == 0 || s.charAt(i - 1) == ' ');
    }

    /** @return 样子可能变了。只拿来看的、认不得的数都不算 */
    private boolean heard(CarFile.Rule r, String v, long now) {
        String is = r.of(v);
        boolean on = is.equals("on");
        switch (r.what) {
            case "":
                if (r.live.length() > 0) live(r.live, CarFile.value(v) * r.scale, now);
                show(r.show, r.unit, CarFile.neat(v, r.scale), now);
                return false;
            case "speed":
                float summary = (float) (CarFile.value(v) * r.scale);
                if (!(summary >= 0 && summary < 500)) return false;
                if (!recent(paceAt, now, 1500)) {
                    speed(summary);
                    pace = summary;
                }
                speedAt = liveAt = now;
                return know("speed");
            case "battery": return battery((int) Math.round(CarFile.value(v) * r.scale));
            case "gear":
                if (r.bare() ? leverSeen : is.length() == 0) return false;
                if (!r.bare()) {
                    leverSeen = true;
                    manual = r.manual != null && r.manual.has(v);
                    if (!"D".equals(is)) cog = -1;
                }
                gear = v;
                return know(r.bare() ? "gear" : "lever");
        }
        if (is.length() == 0) return false;
        /* 锁：报过开着，才说明两个方向都报得出 */
        if (!r.spare && (!r.what.equals("lock") || !on)) sure.add(r.what);
        switch (r.what) {
            case "lock": return lock(on, now);
            case "guard": return guard(on, now);
            case "power": return power(on ? 2 : is.equals("acc") ? 1 : 0);
            case "left": return lamp(left, right, on, now);
            case "right": return lamp(right, left, on, now);
            case "belt": belted = on; break;
            case "door": door = on; break;
            case "charge": charge = on; break;
            default: open.put(r.what, on);
        }
        return know(r.what);
    }

    /** 变速箱报的数：0 没挂上，1～7 前进挡，8 是倒挡，所以第 8、9 挡应该是 9、10（还没在实车上见过） */
    private void live(String what, double v, long now) {
        int n = (int) Math.round(v);
        liveAt = now;
        switch (what) {
            case "speed":
                if (v >= 0 && v < 500) {
                    if (pace > 3 && paceAt > 0 && now - paceAt > GAP_MS && Math.abs(v - pace) < 1) lazy++;
                    pace = kmh = (float) v;
                    speedAt = paceAt = now;
                }
                break;
            case "brake": foot = v == 0 || v == 1 ? n : -1; break;
            case "brakePct": brake = percent(v); brakeAt = now; break;
            case "gas": gas = percent(v); gasAt = now; break;
            case "manual":
                manual = n >= 1 && n <= 9 && n == v;
                cog = manual ? n : -1;
                break;
            case "gear":
                cog = n < 0 || n > 10 || n != v ? -1 : n < 8 ? n : n == 8 ? BACK : n - 1;
                break;
        }
    }

    /** 开着开着没有车速了。停着本来就不写，不算 */
    boolean cut(long now) { return pace > 3 && !recent(speedAt, now, lazy > 1 ? LAZY_MS : GAP_MS); }

    int pedal(boolean accelerator, long now) {
        return recent(accelerator ? gasAt : brakeAt, now, 1500) ? (accelerator ? gas : brake) : -1;
    }

    /** 这一处开没开着，空 = 还没听到过 */
    synchronized Boolean open(String part) { return open.get(part); }

    private boolean guard(boolean on, long now) {
        if (guard != null && guard != on) shook = now;
        guard = on;
        guardAt = now;
        return !on || know("guard");                    // 从来没设上过的，说不准它报不报得出
    }

    private void speed(float v) {
        kmh = v;
        zeroStill |= v == 0 && gear.equals("0");
        prnd |= zeroStill && v > 20 && gear.equals("3");
    }

    /** 刚开机时报 0，没信号时报 255，都不当数 */
    private boolean battery(int n) {
        if (n <= 0 || n > 100 || n == battery) return false;
        battery = n;
        return know("battery");
    }

    private void show(String name, String unit, String v, long now) {
        Object[] was = shown.get(name);
        if (was == null || !was[0].equals(v)) shown.put(name, new Object[]{v, now, unit});
    }
    /** 只拿来看的那些，一项一个：{名字, 数, 单位, 什么时候变的}。没听到过的数是空 */
    synchronized List<Object[]> shown() {
        List<Object[]> l = new ArrayList<Object[]>();
        Set<String> seen = new HashSet<String>();
        for (CarFile.Rule r : file.rules) {
            if (r.show.length() == 0 || !seen.add(r.show)) continue;
            Object[] o = shown.get(r.show);
            l.add(new Object[]{r.show, o == null ? "" : o[0], r.unit, o == null ? 0L : o[1]});
        }
        return l;
    }

    private boolean lamp(Lamp a, Lamp b, boolean on, long now) {
        if (on && !a.lit(now)) {
            if (a.offAt == 0 || now - a.offAt >= (a.offAt - a.from > LONG_MS ? REST_MS : APART_MS)) a.from = now;
            if (b.lit(now) && Math.abs(a.from - b.from) <= PAIR_MS) flashAt = Math.max(a.from, b.from);
        }
        a.set(on, now);
        return know("turn");
    }

    private boolean power(int v) {
        power = v;
        if (power == 0) {
            kmh = pace = 0;
            foot = cog = gas = brake = -1;
            speedAt = paceAt = liveAt = gasAt = brakeAt = 0;
            leverSeen = manual = false;
            belted = null;
        }
        return know("power");
    }

    private boolean lock(boolean shut, long now) {
        if (locked != null && locked != shut) shook = now;
        locked = shut;
        return know("lock");
    }

    private boolean know(String what) { heard.add(what); return true; }

    /** 这款车有没有实时车速 */
    boolean paced() { return tells("speed"); }
    /** 配置里有没有这一种实时的信号 */
    boolean tells(String live) { for (CarFile.Rule r : file.rules) if (r.live.equals(live)) return true; return false; }

    /** 换成标准的电源状态：1 断电，3 ACC，4 通电，-1 不知道 */
    int ignition() { return power < 0 ? -1 : power == 0 ? 1 : power == 1 ? 3 : 4; }

    /** -1 没听到过，0 没打，1 右转，2 左转 */
    synchronized int turn(long now) {
        if (!heard.contains("turn")) return -1;
        if (left.active(now) && right.quiet(now) && now - left.since >= 200) return 2;
        if (right.active(now) && left.quiet(now) && now - right.since >= 200) return 1;
        return 0;
    }

    synchronized Boolean hazard(long now) {
        if (!heard.contains("turn")) return null;
        return both = left.active(now) && right.active(now) && (both || now - Math.max(left.since, right.since) >= file.hazard && now - shook >= SHAKE_MS);
    }

    /** 灯还在闪：没有新的一行也要接着看，才知道什么时候关的 */
    synchronized boolean flashing(long now) { return !left.quiet(now) || !right.quiet(now); }

    /** 连接断过，灯灭了那一行可能没听到 */
    synchronized void lost() {
        left.clear();
        right.clear();
        /* 重连后先听新的状态摘要，旧踏板和挡位不再参与声浪。 */
        leverSeen = manual = false;
        foot = cog = gas = brake = -1;
        speedAt = paceAt = liveAt = gasAt = brakeAt = 0;
    }

    private static final class Lamp {
        /** 一闪一闪的灯，亮这么久还没灭，是灭的那一行没听到（车断电了、日志断了），不能当它一直亮着 */
        private static final long STUCK_MS = 2500, BLINK_MS = 1500;
        /** 灯是闪的，灭了这么久才算关掉 */
        private final long dark;
        Lamp(long dark) { this.dark = dark; }
        boolean on;
        /** 见过它亮一下就灭：是一闪一闪的，不是打着就一直报 1 的 */
        private boolean blinks;
        long since, offAt, onAt;
        /** 这一次锁车、解锁的闪灯是从什么时候开始的 */
        long from;

        void set(boolean v, long now) {
            if (v && !active(now)) since = now;
            if (!v && on) {
                blinks |= now - onAt <= BLINK_MS;
                offAt = now;
            }
            if (v) onAt = now;
            on = v;
        }
        private boolean lit(long now) { return on && (!blinks || now - onAt < STUCK_MS); }
        boolean active(long now) { return lit(now) || offAt > 0 && now - offAt < dark; }
        /** 彻底灭了。比 active 多等一会：两边的灯不是同一毫秒灭的 */
        boolean quiet(long now) { return !lit(now) && (offAt == 0 || now - offAt >= dark + 400); }
        void clear() { on = false; offAt = 0; }
    }

    // ---------------------------------------------------------------- 挡位

    /** 挡位数字的意思。@param r 倒挡的数字 @param p 停车挡的数字；两个紧挨着，就是按 P R N D 排的 */
    static String letter(String now, String r, String p) {
        if (now.length() == 0) return "";
        if (now.equals(r)) return "R";
        if (now.equals(p)) return "P";
        try {
            int d = Integer.parseInt(now) - Integer.parseInt(p);
            if (Integer.parseInt(r) - Integer.parseInt(p) == 1) return d == 2 ? "N" : d > 2 && d < 14 ? "D" : "-";
        } catch (NumberFormatException ignore) { }
        return "-";           // 不是 R 也不是 P，别的不敢说
    }

    /** 换挡杆报的数字是哪个挡，照配置里写的。认不得是空 */
    String lever() {
        for (CarFile.Rule r : file.rules) if (r.what.equals("gear") && !r.bare()) {
            String g = r.of(gear);
            if (g.length() > 0) return g;
        }
        return "";
    }

    /** 这一行打印的时刻离现在多久（毫秒），用来分辨已有日志里哪些是刚发生的。认不出时间返回 -1 */
    static long age(String s, long nowOfDay) {
        Matcher m = CLOCK.matcher(s);
        if (!m.find()) return -1;
        long t = ((Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 60 + Long.parseLong(m.group(3))) * 1000 + Long.parseLong(m.group(4));
        long a = (nowOfDay - t + 86400000) % 86400000;
        return a > 43200000 ? 0 : a;           // 比现在还晚一点：两边的钟差几毫秒
    }
    private static final Pattern CLOCK = Pattern.compile("(\\d\\d):(\\d\\d):(\\d\\d)\\.(\\d{3})");
}
