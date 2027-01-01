package com.cockpitlab.core.cap;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.DebugApi;
import com.cockpitlab.core.sig.BusFeed;
import com.cockpitlab.core.sig.KeyFeed;
import com.cockpitlab.core.sig.Sig;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 采集：把做仿真要用的东西从车上读出来，打成一个包。全程只读。
 *
 * 核对数据：照提示把每样东西开一次关一次，录日志、总线原文和适配服务的回答，用来弄清哪个数是什么。
 * 停车采集：一边照提示做动作一边录日志，安卓那边的参数同时在后台读；动作做完再读 QNX 的屏幕参数和配置。
 * 行车采集：只录，不用管它，GPS 车速一起记下来对照。
 * 补采：照一张清单再读几样，省得为了多看一个文件又装一次应用。
 *
 * 每读一项之前先把名字落盘。要是读到哪一项时车机重启了，下次就跳过它。
 */
public final class Capture {
    public static final String IDLE = "idle", STEPS = "steps", DRIVE = "drive", READ = "read", PACK = "pack";
    public static final String PARK = "park", CHECK = "check", EXTRA = "extra";
    /** 行车采集最长录这么久，忘了关也不会把存储写满 */
    private static final long DRIVE_MAX = 60 * 60000L;
    private static final long STEP_MAX = 12 * 60000L;
    private static final long NEED_FREE = 400L << 20;
    /** 按下“做完了”以后再录这么一会儿，日志常常慢半拍。核对数据时还要等适配服务，它一秒才问一次 */
    private static final long TAIL = 600, TAIL_CHECK = 2500, BOUNCE = 300;

    public interface Body { void write(Sheet s) throws Exception; }

    /** 平台把能读的东西一项一项交进来，超时、打码、落盘、记结果都由这里管 */
    public interface Shelf {
        boolean on();
        void put(String file, String name, int limitSec, Body b);
    }

    // ------------------------------------------------------------ 一项的内容

    /** 写一个文件。文字先涂掉个人信息再落盘 */
    public static final class Sheet {
        private final File f;
        private final long max;
        private OutputStream out;
        private long size;
        private String note;
        private boolean closed;

        Sheet(File f, long max) { this.f = f; this.max = max; }

        public void line(String s) throws IOException { write((Mask.text(s) + "\n").getBytes(Qnx.UTF)); }

        /** 按单字节读来的一行，写回去还是原来的字节 */
        public void raw(String s) throws IOException { write((Mask.raw(s) + "\n").getBytes(Qnx.LATIN)); }

        public void json(Object o) throws IOException { for (String l : Json.pretty(o).split("\n")) line(l); }

        /** 原样写，给图片这类二进制用 */
        public void bytes(byte[] b, int n) throws IOException { write(n == b.length ? b : Arrays.copyOf(b, n)); }

        public void note(String s) { if (s != null) note = note == null ? s : note + "；" + s; }

        private synchronized void write(byte[] b) throws IOException {
            if (closed) throw new IOException("已经收起来了");
            if (size + b.length > max) { note("太长，只留前面一部分"); throw new Full(); }
            if (out == null) {
                f.getParentFile().mkdirs();
                out = new BufferedOutputStream(new FileOutputStream(f), 32768);
            }
            out.write(b);
            size += b.length;
        }

        private synchronized void close() {
            closed = true;
            try { if (out != null) out.close(); } catch (IOException e) { note("没写完：" + e.getMessage()); }
        }
    }

    private static final class Full extends IOException { Full() { super("写满了"); } }

    public static final class Result {
        public final String file, name, note;
        public final boolean ok;
        public final long bytes, ms;
        Result(String file, String name, boolean ok, String note, long bytes, long ms) { this.file = file; this.name = name; this.ok = ok; this.note = note; this.bytes = bytes; this.ms = ms; }
    }

    // ------------------------------------------------------------ 状态

    private final Cockpit c;
    private final File done, work;
    private Thread worker;
    private volatile String phase = IDLE, mode = "";
    /** 读一项的进度，两条线各一句：安卓、QNX */
    private volatile String nowApp = "", nowQnx = "", adb = "", qnx = "";
    private volatile boolean stopping, save, dead, noMore;
    private volatile Tape tape;
    private volatile Live live;
    private File dir;
    private long startWall, startUp;
    private int step;
    private long stepUp;
    private String asked;
    private volatile boolean settling;
    private volatile String said = "";
    private final List<Result> results = new ArrayList<Result>();
    private final List<Object> marks = new ArrayList<Object>();
    private final Set<String> running = new LinkedHashSet<String>();
    private final Map<String, String> answers = new LinkedHashMap<String, String>();
    private List<String> extra = new ArrayList<String>();

    public Capture(Cockpit c) {
        this.c = c;
        done = new File(c.pf.dir(), "captures");
        work = new File(c.pf.dir(), "cap-work");
        done.mkdirs();
    }

    public File folder() { return done; }
    public boolean busy() { return !phase.equals(IDLE); }
    public String phase() { return phase; }
    public String mode() { return mode; }
    /** 最近一次的结果或者没做成的原因 */
    public String said() { return said; }

    private boolean on() { return !stopping && !dead; }

    private final Qnx.Keep keep = new Qnx.Keep() { @Override public boolean on() { return Capture.this.on(); } };

    // ------------------------------------------------------------ 开始和操作

    /** 开始一次采集。返回 null 表示开始了，否则是没开始的原因 */
    public synchronized String start(String m, List<String> list) {
        if (dead) return "应用正在退出";
        if (busy()) return "正在采集，先停掉这一次";
        if (!m.equals(PARK) && !m.equals(CHECK) && !m.equals(DRIVE) && !m.equals(EXTRA)) return "没有这种采集";
        if (Boolean.FALSE.equals(c.truth.parked(c.pf.up()))) return m.equals(DRIVE) ? "先停好、挂 P 挡，点了开始再上路" : "先停好、挂 P 挡再开始";
        if (!m.equals(CHECK) && c.anyLive()) return "先停止投屏。要录的是原车本来的样子";
        if (done.getUsableSpace() < NEED_FREE) return "车机存储不够，至少要空出 400 MB";
        List<String> items = new ArrayList<String>();
        if (m.equals(EXTRA)) {
            for (String l : list) if (!l.trim().isEmpty() && !l.trim().startsWith("#")) items.add(l.trim());
            if (items.isEmpty()) return "补采清单是空的";
            if (items.size() > 200) return "补采清单最多 200 行";
            for (String l : items) { String why = refuse(l); if (why != null) return "“" + l + "”" + why; }
        }
        extra = items;
        mode = m;
        phase = m.equals(PARK) || m.equals(CHECK) ? STEPS : m.equals(DRIVE) ? DRIVE : READ;
        stopping = noMore = false;
        save = true;
        step = 0;
        asked = null;
        settling = false;
        said = nowApp = nowQnx = adb = "";
        qnx = m.equals(EXTRA) ? "" : "正在登录 QNX";
        results.clear();
        marks.clear();
        synchronized (answers) { answers.clear(); }
        startWall = c.pf.wall();
        startUp = c.pf.up();
        stepUp = startUp;
        dir = new File(work, stamp(startWall));
        // 采集开始前先让 QNX 实时数据流让出连接名额，避免触发 8 名额上限
        c.qnxFeed.pause(true);
        worker = new Thread(new Runnable() {
            @Override public void run() {
                try { work(); }
                catch (Throwable e) { said = "采集中断：" + e; c.box.crash("采集", e); }
                finally { end(); }
            }
        }, "cap");
        worker.setDaemon(true);
        worker.start();
        c.box.step("采集", "开始" + title(m));
        return null;
    }

    private static String stamp(long wall) { return new SimpleDateFormat("MMdd_HHmmss", Locale.CHINA).format(new Date(wall)); }

    public static String title(String m) { return m.equals(DRIVE) ? "行车采集" : m.equals(EXTRA) ? "补采" : m.equals(CHECK) ? "核对数据" : "停车采集"; }

    /** 现在照着哪一张单子做 */
    private List<Steps.Step> plan() { return mode.equals(CHECK) ? Steps.check() : Steps.park(); }
    public int steps() { return plan().size(); }

    /**
     * next 做完了，back 回上一步，skip 跳过，group 跳过这一组，read 剩下的动作都不做了，stop 停下并保存，cancel 不要了。
     * 返回 null 表示照办了
     */
    public synchronized String act(String what) {
        if (!busy()) return "现在没有在采集";
        if (what.equals("stop") || what.equals("cancel")) {
            if (phase.equals(PACK)) return "已经在打包了，稍等";
            save = what.equals("stop");
            stopping = true;
        } else if (phase.equals(READ) && what.equals("skip")) noMore = true;
        else if (!phase.equals(STEPS)) return "现在没有要做的动作";
        // 手快点了两下，第二下不能算到下一步头上。“剩下的不做了”不会是手快，收完尾就照办
        else if (settling ? !what.equals("read") : (what.equals("next") || what.equals("skip")) && c.pf.up() - stepUp < BOUNCE) return null;
        else if (what.equals("next") || what.equals("back") || what.equals("skip") || what.equals("group") || what.equals("read")) asked = what;
        else return "没有这个操作";
        notifyAll();
        return null;
    }

    /** 随手记一句，比如“刚才错挂成了 N” */
    public String note(String text) {
        Tape t = tape;
        if (t == null || text.trim().isEmpty()) return "现在没有在录";
        t.put(Tape.MARK, "note " + text.trim());
        return null;
    }

    /** 真实数据进来时顺手记一笔，行车时靠 GPS 车速核对日志里的数 */
    public void fed(Sig s, double v, String src) {
        Tape t = tape;
        if (t == null || s == Sig.PITCH || s == Sig.ROLL || s == Sig.ALTITUDE) return;
        t.put(Tape.FEED, s.key + " " + Math.round(v * 100) / 100.0 + " " + src);
    }

    /** 适配服务答了一句。和上次一样的不记 */
    public void answer(String key, String s) {
        Tape t = tape;
        if (t == null) return;
        String now = s == null ? "没有" : s;
        synchronized (answers) { if (now.equals(answers.get(key))) return; answers.put(key, now); }
        t.put(Tape.KEY, key + " " + now);
    }

    /** 应用要退了：停下来，录到的留在盘上，下次启动再打包 */
    public synchronized void kill() { dead = true; notifyAll(); }

    private synchronized void end() {
        Tape t = tape;
        if (t != null) t.close();
        tape = null;
        live = null;
        worker = null;
        phase = IDLE;
        nowApp = nowQnx = adb = qnx = "";
        if (!said.isEmpty()) c.box.step("采集", said);
        c.qnxFeed.pause(false);
        notifyAll();
    }

    // ------------------------------------------------------------ 主流程

    private void work() throws Exception {
        if (!dir.mkdirs()) throw new IOException("建不了文件夹");
        final Tape t = new Tape(new File(dir, "timeline.txt"), new Tape.Clock() { @Override public long up() { return c.pf.up(); } });
        tape = t;
        info("info.json");
        t.put(Tape.NOTE, "开始 " + mode + " " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.CHINA).format(new Date(c.pf.wall())));
        Closeable watch = null;
        Thread app = null;
        // 总线的原文：核对数据时全录，行车时只录配置里写着的。车主关了总线就没有
        boolean bus = mode.equals(CHECK) || mode.equals(DRIVE);
        try {
            if (bus) c.bus.tape(new BusFeed.Tap() {
                @Override public void frame(long up, int id, byte[] b, int len) { t.frame(up, id, b, len); }
            }, mode.equals(CHECK));
            if (!mode.equals(EXTRA)) {
                try { watch = c.pf.watch(t); } catch (Exception e) { t.put(Tape.NOTE, "盯不了安卓这边的变化：" + e); }
                live = new Live();
                live.start();
            }
            if (mode.equals(PARK)) {
                app = new Thread(new Runnable() { @Override public void run() { readApp(); } }, "cap-app");
                app.setDaemon(true);
                app.start();
                guide();
                read(app);
            } else if (mode.equals(CHECK)) {
                guide();
                last();
            } else if (mode.equals(DRIVE)) cruise();
            else more();
        } finally {
            if (bus) c.bus.tape(null, false);
            Qnx q = live == null ? null : live.finish();
            if (q != null) q.close();
            if (watch != null) try { watch.close(); } catch (IOException e) { t.put(Tape.NOTE, "收尾时出错：" + e); }
        }
        if (dead) return;
        phase = PACK;
        t.put(Tape.NOTE, "结束");
        t.close();
        if (!save) {
            wipe(dir);
            said = "已停止，没有保存";
            return;
        }
        info("info.json");
        File z = pack(dir, c.pf.wall());
        said = "已存好 " + z.getName() + "，" + DebugApi.size(z.length());
    }

    /** 带着用户一步一步做 */
    private void guide() {
        List<Steps.Step> all = plan();
        int i = 0;
        while (i < all.size() && on()) {
            Steps.Step s = all.get(i);
            long from;
            synchronized (this) {
                step = i;
                stepUp = c.pf.up();
                from = tape.ms();
                settling = false;
            }
            tape.put(Tape.MARK, "begin " + s.id + " " + s.text);
            String did = null;
            synchronized (this) {
                while (on() && did == null) {
                    if (s.auto > 0 && c.pf.up() - stepUp >= s.auto * 1000L) did = "next";
                    else if (asked != null) { did = asked; asked = null; }
                    // 人走开了：后面的动作不等了，该读的照样读完
                    else if (c.pf.up() - stepUp > STEP_MAX) did = "read";
                    else pause(200);
                }
                settling = did != null && did.equals("next");
            }
            if (settling) nap(mode.equals(CHECK) ? TAIL_CHECK : TAIL);
            if (did == null) did = "stop";
            tape.put(Tape.MARK, did + " " + s.id);
            synchronized (this) {
                marks.add(Json.map("id", s.id, "group", s.group, "text", s.text, "did", did, "from", from, "to", tape.ms()));
                settling = false;
            }
            if (did.equals("back")) i = Math.max(0, i - 1);
            else if (did.equals("read")) return;
            else if (did.equals("group")) { int k = i; while (k < all.size() && all.get(k).group.equals(s.group)) k++; i = k; }
            else i++;
        }
    }

    /** 只能在拿着锁时调用 */
    private void pause(long ms) {
        Tape t = tape;
        if (t != null) t.flush();
        try { wait(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); dead = true; }
    }

    private void nap(long ms) {
        long to = c.pf.up() + ms;
        synchronized (this) { while (on() && c.pf.up() < to) pause(Math.max(10, Math.min(200, to - c.pf.up()))); }
    }

    private void cruise() {
        long to = startUp + DRIVE_MAX;
        synchronized (this) { while (on() && c.pf.up() < to) pause(500); }
        if (on()) tape.put(Tape.NOTE, "录满 " + DRIVE_MAX / 60000 + " 分钟，自己停了");
    }

    /** 核对数据做完以后：只把 QNX 的全部日志倒一遍，开始以前写的也在里面 */
    private void last() {
        phase = READ;
        Qnx q = live.finish();
        if (on()) new QnxReader(q).log();
        else if (q != null) q.close();
        nowQnx = "";
    }

    /** 动作做完以后：读 QNX 的参数，再等安卓那边读完 */
    private void read(Thread app) throws InterruptedException {
        phase = READ;
        Live l = live;
        Qnx q = l.finish();
        if (on()) new QnxReader(q).all();
        else if (q != null) q.close();
        nowQnx = "";
        // 等授权弹窗的那几项最多再等一分钟，别的有自己的时限
        long to = c.pf.up() + 60000;
        while (app.isAlive() && !dead) {
            app.join(200);
            tape.flush();
            if (adb.startsWith("等") && c.pf.up() > to) noMore = true;
        }
    }

    // ------------------------------------------------------------ 跟着日志录

    private final class Live extends Thread {
        private volatile boolean go = true;
        private Qnx q;

        Live() { super("cap-qnx"); setDaemon(true); }

        private final Qnx.Keep k = new Qnx.Keep() { @Override public boolean on() { return go && Capture.this.on(); } };

        @Override public void run() {
            long wait = 2000;
            while (k.on()) {
                try {
                    q = connect(k);
                    wait = 2000;
                    qnx = "正在录 QNX 日志";
                    q.follow(new Qnx.Sink() {
                        @Override public boolean line(String raw) {
                            tape.raw(Tape.QNX, raw);
                            // 画面上的数照常走，几处说的还能互相对
                            c.qnxFeed.lent(raw);
                            return true;
                        }
                    }, 10 * 60000L, 45000, k);
                } catch (IOException e) {
                    if (q != null) q.close();
                    q = null;
                    if (!k.on()) return;
                    qnx = "QNX 没连上：" + why(e) + "。会自己再试";
                    tape.put(Tape.NOTE, "QNX 断开：" + why(e));
                    c.box.warn("采集", "QNX 断开：" + why(e));
                    Qnx.nap(e instanceof Qnx.Refused ? 30000 : wait, k);
                    wait = Math.min(30000, wait * 2);
                }
            }
        }

        /** 停下来，把还连着的登录交出去接着用；没连着返回 null */
        Qnx finish() {
            go = false;
            try { join(12000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            Qnx r = q;
            if (isAlive()) { if (r != null) r.close(); r = null; }
            q = null;
            if (dead && r != null) { r.close(); r = null; }
            return r;
        }
    }

    private Qnx connect(Qnx.Keep k) throws IOException {
        String at = c.qnxAt();
        int p = at.lastIndexOf(':');
        Qnx q = Qnx.open(at.substring(0, p), Integer.parseInt(at.substring(p + 1)), k);
        c.box.info("采集", "已登录 QNX");
        Tape t = tape;
        if (t != null) t.put(Tape.NOTE, "QNX 已连上");
        return q;
    }

    static String why(Throwable e) {
        String m = e.getMessage();
        if (e instanceof java.net.ConnectException) return "连不上 QNX，对面没有应答";
        if (e instanceof java.net.SocketTimeoutException) return "连 QNX 超时";
        if (e instanceof java.net.NoRouteToHostException || e instanceof java.net.SocketException && m != null && m.contains("unreachable")) return "没有通往 QNX 的网络";
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    // ------------------------------------------------------------ 读一项

    private final Shelf shelf = new Shelf() {
        @Override public boolean on() { return Capture.this.on(); }
        @Override public void put(String file, String name, int limitSec, Body b) { nowApp = name; item(file, name, limitSec, 24 << 20, b); }
    };

    private void item(String file, String name, int sec, long max, final Body b) {
        if (!on()) return;
        if (Json.arr(c.prefs.raw("cap.skip")).contains(file)) { result(new Result(file, name, false, "上次读到它时车机重启了，这次跳过", 0, 0)); return; }
        mark(file);
        long from = c.pf.up();
        final Sheet s = new Sheet(new File(dir, file), max);
        final Throwable[] bad = {null};
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { b.write(s); }
                catch (Full e) { /* 原因已经记在 note 里 */ }
                catch (Throwable e) { bad[0] = e; }
            }
        }, "cap-item");
        t.setDaemon(true);
        t.start();
        long to = System.nanoTime() + sec * 1000000000L;
        try {
            while (t.isAlive() && System.nanoTime() < to) {
                t.join(100);
                // 用户叫停以后，正在读的这一项还给它两秒收尾
                if (!on()) to = Math.min(to, System.nanoTime() + 2000000000L);
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (t.isAlive()) { s.note(on() ? sec + " 秒没读完" : "已停止"); t.interrupt(); }
        else if (bad[0] != null) s.note(why(bad[0]));
        s.close();
        if (s.size == 0) { s.f.delete(); s.note(s.note == null ? "没有内容" : null); }
        synchronized (running) { running.remove(file); }
        result(new Result(file, name, s.size > 0, s.note, s.size, c.pf.up() - from));
    }

    /** 开始读之前落盘。读完不马上抹掉，由下一项盖过去，少写一半盘 */
    private void mark(String file) {
        List<Object> a;
        synchronized (running) { running.add(file); a = new ArrayList<Object>(running); }
        c.prefs.set("cap.now", a, "cap.boot", c.pf.bootId());
    }

    /** 一条线读完了。另一条线可能还在读，它的那一项要留着 */
    private void settle() {
        List<Object> a;
        synchronized (running) { a = new ArrayList<Object>(running); }
        c.prefs.set("cap.now", a.isEmpty() ? null : a, "cap.boot", a.isEmpty() ? null : c.pf.bootId());
    }

    private void result(Result r) {
        synchronized (results) { results.add(r); }
        if (!r.ok || r.note != null) c.box.info("采集", r.name + "：" + (r.note == null ? "没有内容" : r.note));
    }

    // ------------------------------------------------------------ 安卓这边

    private void readApp() {
        try { c.pf.collect(shelf); }
        catch (Exception e) { c.box.crash("采集安卓参数", e); }
        try { readAdb(new ArrayList<String>(Arrays.asList(ADB))); }
        finally { nowApp = ""; settle(); }
    }

    /** 文件名、说明、命令 */
    private static final String[] ADB = {
            "adb/getprop.txt|全部系统属性|getprop", "adb/display.txt|显示设备|dumpsys display", "adb/surfaceflinger.txt|显示合成|dumpsys SurfaceFlinger",
            "adb/window-displays.txt|各屏窗口|dumpsys window displays", "adb/window-policy.txt|窗口策略|dumpsys window policy", "adb/window.txt|全部窗口|dumpsys window windows",
            "adb/activities.txt|界面栈|dumpsys activity activities", "adb/activity-displays.txt|屏上的界面|dumpsys activity displays", "adb/services.txt|运行的服务|dumpsys activity services",
            "adb/broadcasts.txt|最近的广播|dumpsys activity broadcasts", "adb/processes.txt|进程|dumpsys activity processes", "adb/car_service.txt|车辆服务|dumpsys car_service",
            "adb/package.txt|应用详情|dumpsys package", "adb/service-names.txt|系统服务名单|dumpsys -l", "adb/features.txt|系统特性|pm list features", "adb/libraries.txt|系统库|pm list libraries",
            "adb/overlay.txt|资源覆盖|cmd overlay list", "adb/settings-system.txt|系统设置|settings list system", "adb/settings-global.txt|全局设置|settings list global",
            "adb/settings-secure.txt|安全设置|settings list secure", "adb/audio.txt|音频|dumpsys audio", "adb/audio-policy.txt|音频策略|dumpsys media.audio_policy",
            "adb/input.txt|输入设备|dumpsys input", "adb/getevent.txt|按键能力|getevent -lp", "adb/sensors.txt|传感器|dumpsys sensorservice", "adb/power.txt|电源|dumpsys power",
            "adb/uimode.txt|界面模式|dumpsys uimode", "adb/media_session.txt|媒体会话|dumpsys media_session", "adb/ip-addr.txt|网络地址|ip addr", "adb/ip-route.txt|路由|ip route",
            "adb/ps.txt|进程表|ps -A", "adb/top.txt|负载|top -b -n 1", "adb/drm.txt|显示接口|ls -l /sys/class/drm/", "adb/logcat.txt|安卓日志|logcat -d -v threadtime -t 20000",
            "adb/screen0.png|中控截图|screencap -p -d 0", "adb/screen1.png|副屏截图|screencap -p -d 1"};

    private void readAdb(List<String> list) {
        if (!on()) return;
        if (!Adb.listening("127.0.0.1", c.pf.adbPort())) {
            result(new Result("adb/", "显示合成等系统内部信息", false, "车机没有开 USB 调试，跳过了", 0, 0));
            return;
        }
        Adb a = null;
        try {
            adb = "连 ADB";
            a = Adb.open("127.0.0.1", c.pf.adbPort(), AdbKey.load(new File(c.pf.dir(), "adb.key")), 5 * 60000L, new Qnx.Keep() {
                @Override public boolean on() { return Capture.this.on() && !noMore; }
            }, new Runnable() {
                @Override public void run() { adb = "等你在车机屏幕上点“允许 USB 调试”"; c.box.step("采集", "屏幕上弹出了“允许 USB 调试”"); }
            });
            adb = "";
            final Adb link = a;
            for (String l : list) {
                final String[] p = l.split("\\|", 3);
                nowApp = p[1];
                item(p[0], p[1], 50, 24 << 20, new Body() { @Override public void write(Sheet s) throws Exception { adbTo(link, p[2], s); } });
            }
        } catch (Exception e) {
            result(new Result("adb/", "显示合成等系统内部信息", false, noMore ? "没有点允许，跳过了" : why(e), 0, 0));
        } finally {
            adb = "";
            if (a != null) a.close();
        }
    }

    private void adbTo(Adb a, final String cmd, final Sheet s) throws IOException {
        final boolean binary = cmd.startsWith("screencap");
        final StringBuilder b = new StringBuilder();
        s.note(a.run(cmd, 40000, 23 << 20, new Adb.Bytes() {
            @Override public boolean more(byte[] d, int n) throws IOException {
                if (binary) { s.bytes(d, n); return true; }
                b.append(new String(d, 0, n, Qnx.LATIN));
                int k;
                while ((k = b.indexOf("\n")) >= 0) {
                    prop(b.substring(0, k > 0 && b.charAt(k - 1) == '\r' ? k - 1 : k));
                    b.delete(0, k + 1);
                }
                return true;
            }

            /** 属性表和设置表按名字判断要不要藏 */
            private void prop(String l) throws IOException {
                if (cmd.equals("getprop")) {
                    int k = l.indexOf("]: [");
                    if (k > 0 && Mask.secret(l.substring(1, k))) l = l.substring(0, k + 4) + Qnx.raw("<已隐藏>") + "]";
                } else if (cmd.startsWith("settings list")) {
                    int k = l.indexOf('=');
                    if (k > 0 && Mask.secret(l.substring(0, k))) l = l.substring(0, k + 1) + Qnx.raw("<已隐藏>");
                } else if (cmd.startsWith("ip ")) l = Mask.ip(l);
                s.raw(l);
            }
        }, keep));
        if (b.length() > 0) s.raw(b.toString());
    }

    // ------------------------------------------------------------ QNX 那边

    /** 用剩下的那一个登录把屏幕参数和配置读完。断了会自己再连，最多三次 */
    private final class QnxReader {
        private Qnx q;
        private int opened;
        private long total;

        QnxReader(Qnx q) { this.q = q; }

        private Qnx link() throws IOException {
            if (q != null) return q;
            if (++opened > 3) throw new IOException("QNX 断了三次，不再试了");
            return q = connect(keep);
        }

        private boolean linked() {
            try { link(); return true; }
            catch (IOException e) {
                result(new Result("qnx/", "QNX 参数", false, why(e), 0, 0));
                qnx = "QNX 没连上：" + why(e);
                return false;
            }
        }

        void log() {
            if (!linked()) return;
            try { cmd("qnx/slog2info.txt", "QNX 全部日志", "slog2info", 200, 60 << 20, null); }
            finally {
                if (q != null) q.close();
                q = null;
                settle();
            }
        }

        void all() {
            if (!linked()) return;
            qnx = "正在读 QNX 参数";
            try {
                for (String l : BASIC) {
                    String[] p = l.split("\\|");
                    cmd("qnx/" + p[0] + ".txt", p[1], p[2], 25, 4 << 20, null);
                }
                List<String> files = new ArrayList<String>(), screen = new ArrayList<String>();
                screens(screen);
                configs(files);
                walk(files);
                pick(files);
                // 放在最后：动作期间的日志也在里面，前面跟着录要是断过，还能从这里补
                cmd("qnx/slog2info.txt", "QNX 全部日志", "slog2info", 200, 60 << 20, null);
            } finally {
                if (q != null) q.close();
                q = null;
                settle();
            }
        }

        /** 跑一条命令存成一个文件。seen 不为 null 时把每一行也收进去 */
        void cmd(String file, String name, final String cmd, final int sec, final long max, final List<String> seen) {
            nowQnx = name;
            if (opened > 3 || !on()) return;
            item(file, name, sec + 25, max + 65536, new Body() {
                @Override public void write(final Sheet s) throws Exception {
                    try {
                        Qnx.Done d = link().run(cmd, sec * 1000L, max, new Qnx.Sink() {
                            @Override public boolean line(String raw) throws IOException {
                                s.raw(raw);
                                if (seen != null && seen.size() < 200000) seen.add(raw);
                                return true;
                            }
                        }, keep);
                        s.note(d.cut);
                        if (d.code > 0 && d.cut == null) s.note("返回 " + d.code + (d.lines <= 2 ? "：" + Qnx.human(d.head) : ""));
                        total += d.bytes;
                    } catch (Full e) { throw e; }
                    catch (Qnx.Refused e) { throw e; }
                    catch (IOException e) {
                        // 连接坏了：丢掉它，下一项会重新连
                        if (q != null) q.close();
                        q = null;
                        throw e;
                    }
                }
            });
        }

        private void screens(List<String> out) {
            List<String> l = new ArrayList<String>();
            cmd("qnx/screen/list.txt", "屏幕服务里有什么", "ls -lR /dev/screen", 25, 2 << 20, l);
            for (String p : Listing.screen(l)) {
                if (out.size() >= 90 || !on()) break;
                out.add(p);
                cmd("qnx/screen" + p.substring("/dev/screen".length()) + ".txt", "屏幕 " + p.substring(12), "cat " + p, 10, 512 << 10, null);
            }
        }

        /** 屏幕服务启动时用的配置，还有别的程序启动参数里写着的配置文件，这些最要紧 */
        private void configs(List<String> files) {
            File f = new File(dir, "qnx/pidin-ar.txt");
            try { files.addAll(Listing.args(lines(f))); } catch (IOException e) { /* 进程表没读到，那就只靠翻目录 */ }
        }

        private void walk(List<String> files) {
            List<String> top = new ArrayList<String>(), all = new ArrayList<String>();
            cmd("qnx/ls/root.txt", "QNX 根目录", "ls -l /", 15, 1 << 20, top);
            for (String d : Listing.dirs(top)) {
                if (!on()) return;
                if (d.equals("proc") || d.equals("dev") || d.equals("net") || Qnx.refuse("ls -lR /" + d + "/") != null) continue;
                List<String> one = new ArrayList<String>();
                // 目录写成带斜杠的，根目录下的链接才会跟进去
                cmd("qnx/ls/" + d + ".txt", "QNX 目录 /" + d, "ls -lR /" + d + "/", 45, 5 << 20, one);
                all.addAll(one);
            }
            files.addAll(Listing.configs(all));
        }

        private void pick(List<String> files) {
            Set<String> seen = new LinkedHashSet<String>();
            total = 0;
            for (String p : files) {
                if (!on() || seen.size() >= 320 || total > 7 << 20) break;
                if (Qnx.refuse("cat " + p) != null || !seen.add(p)) continue;
                cmd("qnx/files" + p, "QNX 文件 " + p, "cat " + p, 12, 384 << 10, null);
            }
        }
    }

    private static final String[] BASIC = {"uname|QNX 版本|uname -a", "date|QNX 的时间|date", "pidin-info|QNX 概况|pidin info", "pidin-ar|QNX 进程和参数|pidin ar", "mount|QNX 挂载|mount",
            "df|QNX 磁盘|df -k", "pidin-fds|QNX 打开的文件|pidin fds", "pidin-env|QNX 环境变量|pidin env", "pidin-mem|QNX 内存|pidin mem", "ifconfig|QNX 网络|ifconfig -a",
            "netstat|QNX 端口|netstat -an", "netstat-r|QNX 路由|netstat -rn", "slog-list|QNX 日志清单|ls -l /dev/shmem/slogger2"};

    private static List<String> lines(File f) throws IOException {
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(f), Qnx.LATIN));
        try {
            List<String> a = new ArrayList<String>();
            for (String l; (l = r.readLine()) != null; ) a.add(l);
            return a;
        } finally { r.close(); }
    }

    // ------------------------------------------------------------ 补采

    /** 清单里的一行能不能做。能做返回 null */
    private String refuse(String l) {
        int k = l.indexOf(' ');
        String kind = k < 0 ? l : l.substring(0, k), rest = k < 0 ? "" : l.substring(k + 1).trim();
        if (kind.equals("qnx")) return Qnx.refuse(rest);
        if (kind.equals("adb")) return Adb.refuse(rest);
        try { return c.pf.extra(l, null) ? null : "看不懂"; } catch (Exception e) { return "看不懂：" + e.getMessage(); }
    }

    private void more() {
        List<String> viaAdb = new ArrayList<String>();
        QnxReader r = new QnxReader(null);
        int n = 0;
        try {
            for (final String l : extra) {
                if (!on()) return;
                n++;
                String file = String.format(Locale.ROOT, "extra/%03d.txt", n);
                if (l.startsWith("qnx ")) r.cmd(file, l, l.substring(4).trim(), 240, 64 << 20, null);
                else if (l.startsWith("adb ")) viaAdb.add((l.contains("screencap") ? file.replace(".txt", ".png") : file) + "|" + l + "|" + l.substring(4).trim());
                else { nowApp = l; item(file, l, 60, 20 << 20, new Body() { @Override public void write(Sheet s) throws Exception { c.pf.extra(l, s); } }); }
                tape.flush();
            }
        } finally { if (r.q != null) r.q.close(); }
        if (!viaAdb.isEmpty()) readAdb(viaAdb);
        nowApp = nowQnx = "";
        settle();
    }

    // ------------------------------------------------------------ 打包

    private void info(String name) throws IOException {
        Map<String, Object> m = Json.map("format", 1, "app", "鸣野 " + c.pf.version(), "mode", mode, "wall", startWall,
                "time", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.CHINA).format(new Date(startWall)), "ms", c.pf.up() - startUp, "facts", c.pf.facts());
        List<Object> items = new ArrayList<Object>();
        synchronized (results) {
            for (Result r : results) items.add(Json.map("file", r.file, "name", r.name, "ok", r.ok, "note", r.note, "bytes", r.bytes, "ms", r.ms));
        }
        synchronized (this) { m.put("steps", new ArrayList<Object>(marks)); }
        m.put("items", items);
        // 照哪一份配置读的，每条规则读到了什么，和别处的比过几次
        m.put("track", c.track().facts(c.pf.up()));
        Cockpit.Src s = c.sources().get(BusFeed.LABEL);
        if (s != null) m.put("bus", Json.map("state", s.state, "facts", c.bus.facts()));
        if (!extra.isEmpty()) m.put("extra", extra);
        Tape t = tape;
        if (t != null) { m.put("lines", t.counts()); if (t.error() != null) m.put("tapeError", t.error()); }
        FileOutputStream o = new FileOutputStream(new File(dir, name));
        try {
            for (String l : Json.pretty(m).split("\n")) o.write((Mask.text(l) + "\n").getBytes(Qnx.UTF));
            o.getFD().sync();
        } finally { o.close(); }
    }

    private File pack(File d, long wall) throws IOException {
        File z = new File(done, "采集_" + d.getName() + ".zip"), tmp = new File(work, d.getName() + ".zip");
        ZipOutputStream o = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp), 65536));
        try { zip(o, d, ""); } finally { o.close(); }
        if (z.exists() && !z.delete() || !tmp.renameTo(z)) throw new IOException("包改不了名字");
        z.setLastModified(wall);
        wipe(d);
        return z;
    }

    private static void zip(ZipOutputStream o, File d, String at) throws IOException {
        File[] a = d.listFiles();
        if (a == null) return;
        Arrays.sort(a);
        byte[] b = new byte[65536];
        for (File f : a) {
            if (f.isDirectory()) { zip(o, f, at + f.getName() + "/"); continue; }
            ZipEntry e = new ZipEntry(at + f.getName());
            e.setTime(f.lastModified());
            o.putNextEntry(e);
            InputStream in = new FileInputStream(f);
            try { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); } finally { in.close(); }
            o.closeEntry();
        }
    }

    private static void wipe(File d) {
        File[] a = d.listFiles();
        if (a != null) for (File f : a) if (f.isDirectory()) wipe(f); else f.delete();
        d.delete();
    }

    /** 启动时叫一次：上次没录完的打包留着；读到哪一项时车机重启了，以后跳过它 */
    public void recover() {
        List<Object> was = Json.arr(c.prefs.raw("cap.now"));
        if (!was.isEmpty()) {
            boolean reboot = !c.pf.bootId().equals(c.prefs.str("cap.boot", ""));
            if (reboot) {
                Set<Object> skip = new LinkedHashSet<Object>(Json.arr(c.prefs.raw("cap.skip")));
                skip.addAll(was);
                c.prefs.set("cap.skip", new ArrayList<Object>(skip), "cap.now", null, "cap.boot", null);
                c.box.warn("采集", "上次读到 " + was + " 时车机重启了，以后跳过");
            } else {
                c.prefs.set("cap.now", null, "cap.boot", null);
                c.box.warn("采集", "上次读到 " + was + " 时应用没了");
            }
        }
        final File[] left = work.listFiles();
        if (left == null || left.length == 0) return;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                for (File f : left) {
                    if (!f.isDirectory()) { f.delete(); continue; }
                    try {
                        File z = pack(f, c.pf.wall());
                        c.box.step("采集", "上次没录完的已打包：" + z.getName());
                    } catch (IOException e) { c.box.warn("采集", "上次没录完的打不了包：" + e.getMessage()); }
                }
            }
        }, "cap-left");
        t.setDaemon(true);
        t.start();
    }

    public int skipped() { return Json.arr(c.prefs.raw("cap.skip")).size(); }

    /** 被记成“读到时重启”的那几项，下次照样再读 */
    public void forgive() { c.prefs.set("cap.skip", null); c.box.step("采集", "之前跳过的几项下次再试"); }

    // ------------------------------------------------------------ 结果

    /** 存好的包，新的在前 */
    public List<File> packs() {
        List<File> a = new ArrayList<File>();
        File[] f = done.listFiles();
        if (f != null) for (File x : f) if (x.isFile() && x.getName().endsWith(".zip")) a.add(x);
        Collections.sort(a, new Comparator<File>() {
            @Override public int compare(File p, File q) { return q.getName().compareTo(p.getName()); }
        });
        return a;
    }

    public boolean delete(File f) { return f.getParentFile().equals(done) && f.delete(); }

    /** 复制到车机的下载目录，方便用 U 盘拷走。返回给用户看的话 */
    public String share(File f) {
        File to = c.pf.shared();
        if (to == null) return "先到「设置 → 文件」允许存储权限";
        to.mkdirs();
        File z = new File(to, f.getName());
        try {
            InputStream in = new FileInputStream(f);
            try {
                FileOutputStream o = new FileOutputStream(z);
                try {
                    byte[] b = new byte[65536];
                    for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                    o.getFD().sync();
                } finally { o.close(); }
            } finally { in.close(); }
            return "已放到车机的下载目录：" + f.getName();
        } catch (IOException e) { z.delete(); return "没有复制成：" + e.getMessage(); }
    }

    public Steps.Step step() { return phase.equals(STEPS) ? plan().get(step) : null; }
    public int stepIndex() { return step; }
    public boolean settling() { return settling; }
    /** 自动走的步骤还剩几秒 */
    public int left() {
        Steps.Step s = step();
        return s == null || s.auto == 0 ? 0 : (int) Math.max(0, (s.auto * 1000L - (c.pf.up() - stepUp) + 999) / 1000);
    }
    public long elapsed() { return busy() ? c.pf.up() - startUp : 0; }
    public String qnxState() { return qnx; }
    public String adbState() { return adb; }
    public String nowApp() { return nowApp; }
    public String nowQnx() { return nowQnx; }
    public int lines(char type) { Tape t = tape; return t == null ? 0 : t.count(type); }
    public String lastLine() { Tape t = tape; return t == null ? "" : t.last(); }

    /** 总线和适配服务各录到多少，没录到的写原因：要做十几分钟，缺了得一开始就知道。停车采集和补采不录它们 */
    public List<String> others() {
        List<String> l = new ArrayList<String>();
        if (!mode.equals(CHECK) && !mode.equals(DRIVE) || tape == null) return l;
        other(l, BusFeed.LABEL, lines(Tape.FRAME), " 条");
        other(l, KeyFeed.LABEL, lines(Tape.KEY), " 句");
        return l;
    }

    private void other(List<String> l, String name, int n, String unit) {
        Cockpit.Src s = c.sources().get(name);
        if (n > 0) l.add(name + "：已录 " + n + unit);
        else if (s != null) l.add(name + NOT + (s.state.startsWith("正常") ? "正在接上" : s.state));
    }

    /** {@link #others} 里没录到的那些都带着它 */
    public static final String NOT = "还没有录到：";

    public List<Result> results() { synchronized (results) { return new ArrayList<Result>(results); } }

    /** 给手机看的状态 */
    public Map<String, Object> state() {
        Map<String, Object> m = Json.map("phase", phase, "mode", mode, "title", mode.isEmpty() ? "" : title(mode), "elapsed", elapsed(), "said", said, "qnx", qnx, "adb", adb,
                "nowApp", nowApp, "nowQnx", nowQnx, "qnxLines", lines(Tape.QNX), "others", new ArrayList<Object>(others()), "last", lastLine(), "skipped", skipped(), "speed", c.truth.get(Sig.SPEED, c.pf.up()) != null, "tell", c.reports.state());
        Steps.Step s = step();
        if (s != null) m.put("step", Json.map("i", step + 1, "n", steps(), "id", s.id, "group", s.group, "text", s.text, "hint", s.hint, "auto", s.auto > 0, "left", left(), "settling", settling));
        List<Object> r = new ArrayList<Object>(), p = new ArrayList<Object>();
        List<Result> all = results();
        int ok = 0;
        for (Result x : all) if (x.ok) ok++;
        for (int i = all.size() - 1; i >= 0 && r.size() < 12; i--) r.add(Json.map("name", all.get(i).name, "ok", all.get(i).ok, "note", all.get(i).note));
        for (File f : packs()) p.add(Json.map("name", f.getName(), "size", f.length(), "at", f.lastModified()));
        m.put("ok", ok);
        m.put("bad", all.size() - ok);
        m.put("results", r);
        m.put("packs", p);
        return m;
    }
}
