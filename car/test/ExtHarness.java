package com.car.talk;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * 车外播放的端到端测试：真实的 App 代码 + test/fakeqnx 里的假车外系统。
 * 用法: java -cp <classes> com.car.talk.ExtHarness <共享目录> <端口> <场景...>
 * 场景: clip card pull nopull hang jam stream stall crowd again overlay piece selftest long kill full late wake fuse fuselive halt flow flowsong flowoff
 */
public class ExtHarness {
    static Path play;
    static int fails = 0;
    /** 坦克 400 的配置 */
    static CarFile CAR;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  通过  " : "  失败  ") + what);
        if (!ok) fails++;
    }

    static byte[] tone(int ms, double hz, double amp) {
        byte[] b = new byte[ms * 16];
        for (int i = 0; i < b.length / 2; i++) put(b, i, amp * Math.sin(2 * Math.PI * hz * i / 8000));
        return b;
    }

    static void put(byte[] b, int i, double v) {
        int s = (int) Math.round(v);
        b[i * 2] = (byte) s;
        b[i * 2 + 1] = (byte) (s >> 8);
    }

    static int s16(byte[] b, int i) { return (short) ((b[i * 2] & 0xFF) | (b[i * 2 + 1] << 8)); }

    /** 最近一次真正出声的播放：{pcm, 开始时刻, 结束时刻或 -1} */
    static Object[] last(int back) throws IOException {
        File[] fs = play.toFile().listFiles((d, n) -> n.endsWith(".txt"));
        Arrays.sort(fs, Comparator.comparing(File::getName));
        List<Object[]> ok = new ArrayList<>();
        for (File f : fs) {
            double st = -1, end = -1;
            for (String l : Files.readAllLines(f.toPath())) {
                if (l.startsWith("start ")) st = Double.parseDouble(l.split(" ")[1]);
                if (l.startsWith("end ")) end = Double.parseDouble(l.split(" ")[1]);
            }
            if (st > 0) {
                File p = new File(f.getPath().replace(".txt", ".pcm"));
                ok.add(new Object[]{Files.readAllBytes(p.toPath()), (long) (st * 1000), end < 0 ? -1L : (long) (end * 1000), p.lastModified()});
            }
        }
        return ok.size() > back ? ok.get(ok.size() - 1 - back) : null;
    }

    static int count() { File[] f = play.toFile().listFiles((d, n) -> n.endsWith(".pcm")); return f == null ? 0 : f.length; }

    /** 这个时刻以后还在放的有几个。假喇叭的进程起得慢，刚启动就被结束的，记录会晚几十毫秒才出现，所以停没停住不能看 count */
    static int after(long t) {
        File[] f = play.toFile().listFiles((d, n) -> n.endsWith(".pcm") && new File(d, n).length() > 0 && new File(d, n).lastModified() > t);
        return f == null ? 0 : f.length;
    }

    public static void main(String[] a) throws Exception {
        play = Paths.get(a[0], ".play");
        CAR = CarFile.read(new String(Files.readAllBytes(Paths.get("assets/cars/tank400-hi4t-2024.json")), "UTF-8"));
        ChannelConfig.set("127.0.0.1", Integer.parseInt(a[1]), "root", "");
        Outside.wakeMs = 0;             // 别的场景要逐字节比对，前面不垫低音；垫的单独测，见 wake()
        guard(240);
        for (int i = 2; i < a.length; i++) {
            System.out.println("== " + a[i]);
            /* 抛了异常也要走到最后的 exit：播放用的线程还活着，不退出就永远挂在那儿 */
            try { scene(a[i]); }
            catch (Throwable e) { check(false, "没跑完：" + e); e.printStackTrace(System.out); }
        }
        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** 太久没跑完：打出每个线程卡在哪，然后强行退出 */
    static void guard(final int sec) {
        Thread t = new Thread(() -> {
            try { Thread.sleep(sec * 1000L); } catch (InterruptedException e) { return; }
            System.out.println("  失败  " + sec + " 秒还没跑完，各线程停在：");
            for (Map.Entry<Thread, StackTraceElement[]> x : Thread.getAllStackTraces().entrySet()) {
                System.out.println("    " + x.getKey().getName());
                for (StackTraceElement s : x.getValue()) System.out.println("      " + s);
            }
            System.out.flush();
            Runtime.getRuntime().halt(1);
        });
        t.setDaemon(true);
        t.start();
    }

    static void scene(String s) throws Exception {
        switch (s) {
            case "clip": clip(); break;
            case "card": card(); break;
            case "kill": kill(); break;
            case "pull": pull(); break;
            case "nopull": nopull(); break;
            case "hang": hang(); break;
            case "jam": jam(); break;
            case "long": longClip(); break;
            case "stream": stream(); break;
            case "stall": stall(); break;
            case "crowd": crowd(); break;
            case "again": again(); break;
            case "overlay": overlay(); break;
            case "piece": piece(); break;
            case "full": full(); break;
            case "late": late(); break;
            case "wake": wake(); break;
            case "log": log(); break;
            case "dump": dump(); break;
            case "fuse": fuse(); break;
            case "fuselive": fuseLive(); break;
            case "halt": halt(); break;
            case "quit": quit(); break;
            case "flow": flow(); break;
            case "flowsong": flowSong(); break;
            case "flowboth": flowBoth(); break;
            case "flowoff": flowOff(); break;
            case "left": left(); break;
            case "selftest": self(true); break;
            case "selftest-stale": self(false); break;
            case "auth": auth(); break;
            default: throw new IllegalArgumentException(s);
        }
    }

    /**
     * 自带的每一份配置，放出来都要在车外听得见。没写声卡的 wave 也照样放完、不报错，软件这边看不出来：
     * 1.9.1 的「原厂通用」就是这样，车主选了它，车外没声音
     */
    static void card() throws Exception {
        int port = ChannelConfig.port();
        byte[] pcm = tone(500, 700, 12000);
        LiveTalk.warmup();
        Thread.sleep(1500);
        File[] all = new File("assets/cars").listFiles((d, n) -> n.endsWith(".json"));
        Arrays.sort(all);
        for (File f : all) {
            CarFile c = CarFile.read(new String(Files.readAllBytes(f.toPath()), "UTF-8"));
            ChannelConfig.base(c);
            ChannelConfig.set("127.0.0.1", port, "root", "");
            ExtPlayer.get().reset();
            int n = count();
            ExtPlayer.get().play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
            check(count() == n + 1 && Arrays.equals((byte[]) last(0)[0], pcm), c.name + "：松手播出，车外听得见（" + ChannelConfig.waveArgs() + "）");
            n = count();
            LiveTalk t = new LiveTalk();
            t.start();
            for (int i = 0; i < 3; i++) { t.push(tone(480, 500, 9000)); Thread.sleep(480); }
            Thread.sleep(600);
            t.stop();
            check(count() > n, c.name + "：实时喊话，车外听得见");
        }
        check(all.length == 4, "车机自带四份配置，逐份验证");
        check(!new File(play.toFile().getParentFile(), ".inside").exists(), "没有一段放到别的声卡上");
    }

    /** 一直听着车外的日志：先补上刚才的，再接着听；中间换连接不漏；停了以后车外不留没人听的进程 */
    static void log() throws Exception {
        final java.io.File f = play.resolveSibling("slog.txt").toFile();
        final String at = "avasSvr.1749122                 slog      0  [signalAdapter][1662]BCM3_DoorLockSts value:";
        final java.text.SimpleDateFormat t = new java.text.SimpleDateFormat("MMM dd HH:mm:ss.SSS", java.util.Locale.US);
        final java.util.function.BiConsumer<Long, String> put = (ago, s) -> {
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, true)) { o.write((t.format(new java.util.Date(System.currentTimeMillis() - ago)) + "             " + s + "\n").getBytes("UTF-8")); }
            catch (java.io.IOException e) { throw new RuntimeException(e); }
        };
        put.accept(3600000L, at + 2);
        put.accept(4000L, "HMI.11634                 HMI       0  [PowerManager.cpp][102] lock cur=0,pre=1");
        put.accept(3000L, "other.77                  slog      0  [signalAdapter][1662]BCM3_DoorLockSts value:9");
        put.accept(2000L, at + 1);
        final java.util.List<String> got = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        final int[] lost = {0};
        LogTail.LIFE_MS = 5000;
        LogTail.OVERLAP_MS = 2500;
        LogTail.Sink sink = new LogTail.Sink() {
            @Override public void line(String s, long age) { got.add((age == 0 ? "" : age < 0 ? "?" : age / 1000 + "秒前 ") + s.replaceAll(".*(value:|cur=|seq )", "")); }
            @Override public void lost() { lost[0]++; }
        };
        put.accept(1000L, "PRO.1634418                PRO       0  broadcast 1,0 DoorLockSts value:7");
        LogTail l = new LogTail("avasSvr,HMI+PRO", CAR.past, 40, false, sink);
        l.start();
        for (int i = 0; i < 100 && l.steadyMs() < 300; i++) Thread.sleep(100);
        String old = got.toString();
        check(old.matches("\\[(3600|3601|3602|3603|3604)秒前 2, [4-7]秒前 0,pre=1, [2-5]秒前 1\\]"), "刚接上先补听已有的，知道各是多久以前的，别的程序、只拿来看的程序不要：" + old);
        got.clear();
        long t0 = System.currentTimeMillis();
        put.accept(0L, at + 2);
        put.accept(0L, "other.77                  slog      0  [signalAdapter][1662]BCM3_DoorLockSts value:9");
        while (got.isEmpty() && System.currentTimeMillis() - t0 < 5000) Thread.sleep(10);
        long lag = System.currentTimeMillis() - t0;
        check(got.toString().equals("[2]") && lag < 1500, "新的一行马上就到（" + lag + " 毫秒）：" + got);
        got.clear();
        put.accept(0L, "PRO.1634418                PRO       0  broadcast 1,0 value:8");
        for (int i = 0; i < 40 && got.isEmpty(); i++) Thread.sleep(50);
        check(got.toString().equals("[8]"), "只拿来看的程序，新打的也听：" + got);
        got.clear();
        int n = 0;
        for (t0 = System.currentTimeMillis(); System.currentTimeMillis() - t0 < 9000; Thread.sleep(100)) put.accept(0L, "avasSvr.1749122                 slog      0  tick seq " + n++);
        Thread.sleep(700);
        int miss = 0;
        for (int i = 0; i < n; i++) if (!got.contains(String.valueOf(i))) miss++;
        String calls = new String(java.nio.file.Files.readAllBytes(play.resolveSibling("slog_calls.txt")), "UTF-8");
        int links = calls.split("-W", -1).length - 1;
        check(miss == 0 && links >= 2 && lost[0] == 0, "中间换了 " + (links - 1) + " 次连接，" + n + " 行一行没漏（漏 " + miss + "）");
        l.stop();
        Thread.sleep(3500);
        check(live().equals("0 / " + links), "停下以后，车外没有留下还在跑的日志工具：" + live());
        calls = null;
        LogTail none = new LogTail("nobody", "", 0, false, sink);
        none.start();
        Thread.sleep(8500);
        check(none.steadyMs() == 0 || live().startsWith("0 /"), "一轮下来一行都没有的，自己放掉连接：" + live());
        none.stop();

        /* 刚开机抢先听：还没有人要，先攒着；来领的时候一起交，旧的在前，也知道各是多久以前的 */
        LogTail.LIFE_MS = 600000;
        got.clear();
        LogTail.ahead("avasSvr,HMI", CAR.past, 40);
        for (int i = 0; i < 60 && !live().startsWith("1 /"); i++) Thread.sleep(100);
        Thread.sleep(300);
        put.accept(0L, at + 3);
        Thread.sleep(1500);
        boolean quiet = got.isEmpty();
        String was = live();
        LogTail e = LogTail.join("avasSvr,HMI", CAR.past, 40, true, sink);
        for (int i = 0; i < 30 && got.size() < 5; i++) Thread.sleep(50);
        String first = got.toString();
        put.accept(0L, at + 1);
        for (int i = 0; i < 40 && !got.toString().endsWith(", 1]"); i++) Thread.sleep(50);
        check(quiet && first.matches("\\[36\\d\\d秒前 2, .*秒前 0,pre=1, .*秒前 1, .*秒前 2, [12]秒前 3\\]") && got.toString().equals(first.replace("]", ", 1]")) && live().equals(was) && e.steadyMs() > 1500,
                "开机抢先听到的先攒着，接手时一行不少，也没有另开连接：" + got);
        e.stop();
        LogTail.ahead("avasSvr,HMI", CAR.past, 40);
        Thread.sleep(1200);
        LogTail other = LogTail.join("avasSvr", CAR.past, 40, true, sink);
        Thread.sleep(3500);
        check(live().startsWith("1 /"), "要听的不一样了：抢先的那条停掉，自己从头来：" + live());
        other.stop();
        Thread.sleep(1500);
    }
    /** 导出日志时把车外的日志从头翻一遍 */
    static void dump() throws Exception {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6000; i++) {
            String at = String.format("Dec 28 15:%02d:%02d.%03d             ", i / 1200, i / 20 % 60, i % 20 * 50);
            b.append(at).append(i % 3 == 0 ? "npa_drv.36876 npa_hi_rate_logging 16103 qcore:[npa_drv.c:428] client=" + i : i % 3 == 1 ? "avasSvr.17      slog      0  [signalAdapter][58]CSA2_SteerWheelAng value:" + i / 3 : "avasSvr.17 slog* 0  [signalAdapter][439]BCM8_PASWorkCmd value:" + i / 1500).append('\n');
        }
        for (int i = 0; i < 90; i++) b.append("Dec 28 15:05:0").append(i / 20).append(".").append(100 + i).append(" PRO.1634418 PRO 0 broadcast ").append(7340000 + i % 30).append(",0 ").append(i / 30).append(".500000 ;\n");
        b.append("Dec 28 15:05:08.000 BT.5 slog 0 phone number 13812345678\nDec 28 15:05:09.000 HMI.9 HMI 0 battsta 0\n");
        Files.write(play.resolveSibling("slog.txt"), b.toString().getBytes("UTF-8"));
        long t0 = System.currentTimeMillis();
        String s = CarDump.text();
        long took = System.currentTimeMillis() - t0;
        String[] l = s.split("\n");
        int angle = 0, bus = 0, cmd = 0;
        for (String x : l) { if (x.contains("SteerWheelAng")) angle++; if (x.contains("PRO.1634418")) bus++; if (x.contains("PASWorkCmd")) cmd++; }
        check(!s.contains("没取全") && angle == 40 && s.contains("value:1999") && bus == 90 && cmd == 4 && !s.contains("npa_drv.36876"), "整本日志翻一遍（" + took + " 毫秒，" + l.length + " 行）：一直在变的留最近 " + angle + " 条，信号总线 " + bus + " 条，没变的只留 " + cmd + " 条");
        check(!s.contains("1381234") && !s.contains("phone") && l[l.length - 1].contains("battsta 0") && l[l.length - 1].startsWith("Dec 28 15:05:09.000 HMI.9"), "电话那行不要，其余照先后排好、一直到最后一行");
        long most = CarDump.MS;
        CarDump.MS = 1;
        check(CarDump.text().contains("没取全：翻得太久"), "到了时间就停，写明没取全");
        CarDump.MS = most;
        ChannelConfig.set("127.0.0.1", 1, "root", "");
        String none = CarDump.text();
        check(none.contains("没取全：") && none.split("\n").length < 5, "连不上也有一份，写明原因：" + none.replaceAll("(?s).*没取全：", "").trim());
    }

    /** 还在跑几个 / 一共开过几个 */
    static String live() throws Exception {
        String s = new String(java.nio.file.Files.readAllBytes(play.resolveSibling("slog_live.txt")), "UTF-8");
        int a = s.split("\\+", -1).length - 1, b = s.split("-", -1).length - 1;
        return (a - b) + " / " + a;
    }

    static void clip() throws Exception {
        final byte[] pcm = tone(700, 440, 20000);
        ExtPlayer p = ExtPlayer.get();
        long t0 = System.currentTimeMillis();
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
        Object[] r = last(0);
        long first = (Long) r[1] - t0;
        check(Arrays.equals((byte[]) r[0], pcm), "车外听到的内容与原声完全一致（首次，含登录与上传，" + first + "ms 出声）");
        t0 = System.currentTimeMillis();
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
        r = last(0);
        long again = (Long) r[1] - t0;
        check(Arrays.equals((byte[]) r[0], pcm) && again < 900, "第二次不再上传，" + again + "ms 出声");
        final int[] n = {0};
        ExtPlayer.Job loop = new ExtPlayer.Job(ExtPlayer.SCENE, "reverse", "倒车");
        loop.rounds = 0;
        loop.hold = () -> n[0] < 1;
        new Thread(() -> { try { Thread.sleep(2300); } catch (InterruptedException e) { } n[0] = 1; }).start();
        t0 = System.currentTimeMillis();
        p.play(loop, src(pcm));
        long d = System.currentTimeMillis() - t0;
        check(loop.round >= 2 && d < 2700, "循环播放在条件消失后停下（播了 " + loop.round + " 遍，" + d + "ms）");
    }

    /** 车外一共响了多少毫秒，从第 from 次启动算起；中途被停掉的按真的放出来的算 */
    static int rang(int from) throws IOException {
        int ms = 0;
        for (int i = count() - from - 1; i >= 0; i--) ms += ((byte[]) last(i)[0]).length / 16;
        return ms;
    }

    /** 放一段，最多等 most 毫秒；到时候还没停就是「一直在响」，替它停掉。@return 用了多久，-1 = 没有自己停 */
    static long until(final ExtPlayer.Job j, final ExtPlayer.Pcm pcm, long most, final String[] why) throws Exception {
        final ExtPlayer p = ExtPlayer.get();
        long t0 = System.currentTimeMillis();
        Thread t = new Thread(() -> { try { p.play(j, pcm); } catch (IOException e) { if (why != null) why[0] = e.getMessage(); } });
        t.start();
        t.join(most);
        long ms = System.currentTimeMillis() - t0;
        if (!t.isAlive()) return ms;
        p.stop(3000);
        t.join(3000);
        return -1;
    }

    /** 停的信号丢了也不会一直响。真的是 30 秒、1 分半、3 分钟，这里都按比例缩短 */
    static void fuse() throws Exception {
        final byte[] ding = tone(700, 440, 20000);
        final Fuse f = Fuse.CAR;
        f.limit(3500, 0);
        Fuse.FULL_MS = 1400;
        Fuse.REVERSE_MS = 9000;

        ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.CLIP, "a", "循环");
        j.rounds = 0;
        j.gapMs = 100;
        int n0 = count();
        long ms = until(j, src(ding), 12000, null);
        check(ms > 0 && ms < 9000 && rang(n0) >= 1400 && rang(n0) <= 3500 && j.over.startsWith("已循环"), "循环播放没人去停，到时候就自己停（" + (ms < 0 ? "一直在响" : ms + "ms 停了") + "，放了 " + j.round + " 遍，响了 " + rang(n0) + "ms）：" + j.over);

        f.limit(6000, 0);
        f.reset();
        j = new ExtPlayer.Job(ExtPlayer.SCENE, "reverse", "倒车");
        j.rounds = 0;
        j.most = Fuse.REVERSE_MS;
        j.hold = () -> true;                    // 信号卡在倒挡上了
        n0 = count();
        ms = until(j, src(ding), 16000, null);
        List<Long> at = new ArrayList<>();
        for (int i = count() - n0 - 1; i >= 0; i--) at.add((Long) last(i)[1]);
        long first = at.get(1) - at.get(0), later = at.size() < 4 ? 0 : at.get(3) - at.get(2);
        check(ms > 0 && ms < 10500 && first < 1300 && later > 1900 && j.over.equals("已重复 9 秒，自动停止"),
                "倒车的信号卡住了：先一遍接一遍（隔 " + first + "ms），再放慢（隔 " + later + "ms），最后自己停（" + (ms < 0 ? "一直在响" : ms + "ms") + "，响了 " + rang(n0) + "ms）");

        /* 闪灯类：灯亮着就接着响，先连着两遍再放慢；歇着时关灯也要马上停 */
        f.reset();
        ExtPlayer.Job hazard = new ExtPlayer.Job(ExtPlayer.SCENE, "hazard", "双闪");
        hazard.rounds = 0;
        hazard.most = 20000;
        long start = Fuse.now();
        hazard.hold = () -> Fuse.now() - start < 1950;
        n0 = count();
        ms = until(hazard, src(ding), 5000, null);
        check(ms >= 1900 && ms < 2500 && count() == n0 + 2 && hazard.over.isEmpty(),
                "双闪接着放第二遍，歇着时关灯也立即停（" + ms + "ms，放了 " + hazard.round + " 遍）");
        /* 灯一直亮着没人关 */
        f.reset();
        hazard = new ExtPlayer.Job(ExtPlayer.SCENE, "hazard", "双闪");
        hazard.rounds = 0;
        hazard.most = 6000;
        hazard.hold = () -> true;
        n0 = count();
        ms = until(hazard, src(ding), 12000, null);
        check(ms > 4000 && ms < 7500 && count() - n0 >= 3 && hazard.over.equals("已重复 6 秒，自动停止"), "双闪一直不关，到上限就停（" + (ms < 0 ? "一直在响" : ms + "ms") + "，放了 " + hazard.round + " 遍，响了 " + rang(n0) + "ms）：" + hazard.over);

        /* 刚响得太多：双闪、倒车歇够了自己接着放，不报错 */
        f.limit(2000, 0);
        f.reset();
        final byte[] two = tone(1900, 440, 20000);
        until(new ExtPlayer.Job(ExtPlayer.CLIP, "two", "1.9 秒"), src(two), 5000, null);
        ExtPlayer.Job after = new ExtPlayer.Job(ExtPlayer.SCENE, "reverse", "倒车");
        after.most = Fuse.REVERSE_MS;
        after.hold = () -> true;
        n0 = count();
        String[] why = {""};
        ms = until(after, src(ding), 6000, why);
        check(ms >= 1500 && ms < 4000 && count() == n0 + 1 && why[0].isEmpty() && after.over.isEmpty(), "喇叭刚响得太多，倒车音歇够了再响，不丢（" + ms + "ms）" + why[0]);

        f.limit(6000, 0);
        f.reset();
        final byte[] lng = tone(18000, 300, 9000);
        n0 = count();
        j = new ExtPlayer.Job(ExtPlayer.CLIP, "l", "18 秒");
        ms = until(j, src(lng), 14000, null);
        Thread.sleep(300);
        check(ms > 0 && rang(n0) < 9000 && Fuse.told(j.over) && j.over.contains("已连续响 6 秒"), "很长的一段，响太久了中途停下（" + (ms < 0 ? "一直在响" : ms + "ms 停了") + "）：" + j.over);
        n0 = count();
        ms = until(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(ding), 5000, why);
        check(count() == n0 && why[0].contains("秒后再放"), "刚停下马上又点：先不放，说几秒后再放（" + why[0] + "）");
        long rest = f.rest(700, Fuse.now());
        Thread.sleep(rest + 50);
        check(rest > 500 && rest < 4000 && until(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(ding), 5000, null) > 0 && count() == n0 + 1, "歇了 " + rest + "ms，又能放了");

        /* 一段一段地放，累计满了也不让放 */
        f.limit(60000, 3000);
        f.reset();
        n0 = count();
        why[0] = "";
        for (int i = 0; i < 8 && why[0].isEmpty(); i++) until(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(ding), 5000, why);
        check(count() == n0 + 4 && why[0].startsWith("车外喇叭 10 分钟内最多响 3 秒，请 ") && why[0].endsWith(" 分钟后再放"), "一段一段地放，累计满了就不让放（放了 " + (count() - n0) + " 段）：" + why[0]);

        /* 场景音挑了一段很长的：挂出倒挡也要马上停 */
        f.limit(90000, 0);
        f.reset();
        final long t0 = System.currentTimeMillis();
        j = new ExtPlayer.Job(ExtPlayer.SCENE, "reverse", "倒车");
        j.hold = () -> System.currentTimeMillis() - t0 < 5000;
        ms = until(j, src(lng), 14000, null);
        check(ms > 0 && ms < 6500, "倒车音挑了 18 秒长的，退出倒挡就停（" + (ms < 0 ? "没停" : ms + "ms") + "）");
    }

    /** 在另一条线程里放，放完把 done 置 1；出错的原因放在 why[0] */
    static Thread go(final ExtPlayer.Job j, final ExtPlayer.Pcm pcm, final String[] why) {
        Thread t = new Thread(() -> { try { ExtPlayer.get().play(j, pcm); } catch (IOException e) { why[0] = e.getMessage(); } });
        t.start();
        return t;
    }

    /**
     * 按停止：正在响的马上停；排着队的、还在连车外的，之后也不会冒出来再响一下。
     * 有车主的日志里，按停止时车外正好断线重连，25~63 秒以后才真的停。
     */
    static void halt() throws Exception {
        final ExtPlayer p = ExtPlayer.get();
        final byte[] ding = tone(700, 440, 20000), lng = tone(6000, 440, 20000);
        String[] why = {""};
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(ding));
        ExtPlayer.Job a = new ExtPlayer.Job(ExtPlayer.CLIP, "l", "6 秒");
        Thread ta = go(a, src(lng), why);
        for (int i = 0; i < 400 && !a.sounding; i++) Thread.sleep(10);
        Thread.sleep(700);
        long t0 = System.currentTimeMillis();
        p.halt();
        long back = System.currentTimeMillis() - t0;
        ta.join(3000);
        long took = System.currentTimeMillis() - t0;
        check(back < 50 && !ta.isAlive() && took < 600 && (Long) last(0)[2] < 0, "正在响的马上停，没有放完（" + took + "ms），按停止的人不用等（" + back + "ms）");

        /* 四个一起来，再按一次停止：一个都不许再响 */
        ExtPlayer.Job[] l = new ExtPlayer.Job[4];
        Thread[] t = new Thread[4];
        for (int i = 0; i < 4; i++) { l[i] = new ExtPlayer.Job(ExtPlayer.SCENE, "q" + i, "一起来 " + i); t[i] = go(l[i], src(lng), why); }
        Thread.sleep(150);
        t0 = System.currentTimeMillis();
        p.halt();
        for (Thread x : t) x.join(4000);
        boolean all = p.current() == null;
        for (int i = 0; i < 4; i++) all &= l[i].done && !t[i].isAlive();
        Thread.sleep(2200);
        check(all && after(t0 + 700) == 0, "几个声音一起来，按一次停止全部取消，后面没有再响");
        t0 = System.currentTimeMillis();
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(ding));
        check(after(t0) == 1, "停过以后再点，照常放");

        /* 车外正响着，连接卡死了：停不下来的这几秒里又排上三个。按停止以后，连接恢复了也不许放 */
        final int real = ChannelConfig.port();
        final int[] wait = {0};
        final long[] ice = {0};            // 这个时刻以前开的连接，从此收发都不通
        final java.net.ServerSocket door = new java.net.ServerSocket(0);
        Thread slow = new Thread(() -> {
            try {
                while (true) {
                    final java.net.Socket in = door.accept();
                    final long at = System.currentTimeMillis();
                    new Thread(() -> {
                        try {
                            Thread.sleep(wait[0]);
                            final java.net.Socket out = new java.net.Socket("127.0.0.1", real);
                            new Thread(() -> pipe(in, out, at, ice)).start();
                            pipe(out, in, at, ice);
                        } catch (Exception e) { }
                    }).start();
                }
            } catch (IOException e) { }
        });
        slow.setDaemon(true);
        slow.start();
        ChannelConfig.set("127.0.0.1", door.getLocalPort(), "root", "");
        p.reset();
        a = new ExtPlayer.Job(ExtPlayer.CLIP, "l", "6 秒");
        ta = go(a, src(lng), why);
        for (int i = 0; i < 800 && !a.sounding; i++) Thread.sleep(10);
        Thread.sleep(500);
        wait[0] = 3000;
        ice[0] = System.currentTimeMillis();
        for (int i = 0; i < 3; i++) { l[i] = new ExtPlayer.Job(ExtPlayer.SCENE, "q" + i, "排队 " + i); t[i] = go(l[i], src(lng), why); }
        Thread.sleep(400);
        boolean was = a.sounding && !a.done && t[0].isAlive() && t[1].isAlive() && t[2].isAlive();
        int n = launched();
        t0 = System.currentTimeMillis();
        p.halt();
        back = System.currentTimeMillis() - t0;
        for (int i = 0; i < 3; i++) t[i].join(1000);
        all = true;
        for (int i = 0; i < 3; i++) all &= l[i].done && !t[i].isAlive();
        check(was && back < 50 && all, "连接卡死时排着三个，按停止马上全部取消（" + (System.currentTimeMillis() - t0) + "ms）");
        ta.join(20000);
        Thread.sleep(1000);
        check(!ta.isAlive() && launched() == n && p.current() == null, "连接恢复以后，排过队的也没有响");

        /* 头一次连，或者连着连着断了要重连：中途按停止，连上以后也不响 */
        wait[0] = 1500;
        for (String when : new String[]{"还在连车外", "断了正在重连"}) {
            final boolean first = when.startsWith("还在");
            if (first) p.reset(); else ice[0] = System.currentTimeMillis();
            n = launched();
            ExtPlayer.Job late = new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试");
            Thread tl = go(late, src(ding), why);
            Thread.sleep(first ? 800 : 3800);          // 断了的，命令要等 3 秒没有回音才去重连
            was = p.current() == late && !late.sounding;
            t0 = System.currentTimeMillis();
            p.halt();
            back = System.currentTimeMillis() - t0;
            check(was && back < 50 && p.current() == null && late.done, when + "，按停止马上就算停了（" + back + "ms），界面上不再显示");
            tl.join(15000);
            Thread.sleep(1000);
            check(!tl.isAlive() && launched() == n, when + "：过一会儿连上了，也不会再响一下");
            t0 = System.currentTimeMillis();
            p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(ding));
            check(after(t0) == 1 && launched() == n + 1, when + "：连上以后再点，照常放");
        }
        door.close();
        ChannelConfig.set("127.0.0.1", real, "root", "");
        p.reset();
    }

    /** 到现在为止，车外一共收到过几条播放命令 */
    static int launched() { String[] f = new File(play.getParent().toFile(), ".run").list(); return f == null ? 0 : f.length; }

    /** 两头对接。at 早于 ice[0] 的，从那以后就不通了 */
    static void pipe(java.net.Socket a, java.net.Socket b, long at, long[] ice) {
        byte[] buf = new byte[8192];
        try {
            InputStream in = a.getInputStream();
            OutputStream out = b.getOutputStream();
            for (int n; (n = in.read(buf)) > 0; ) if (at >= ice[0]) { out.write(buf, 0, n); out.flush(); }
        } catch (IOException e) { }
        try { a.close(); } catch (IOException e) { }
        try { b.close(); } catch (IOException e) { }
    }

    /** 完全退出：我们的声音、文件、连接都收走，车上别的不碰 */
    static void quit() throws Exception {
        final java.io.File dir = play.getParent().toFile(), nobo = new java.io.File(dir, "nobo");
        nobo.mkdirs();
        java.nio.file.Files.write(new java.io.File(nobo, "shut.wav").toPath(), WavUtil.pcmToWav(tone(14000, 300, 9000), 8000));
        java.nio.file.Files.write(new java.io.File(dir, "chime.wav").toPath(), new byte[2000]);
        java.nio.file.Files.write(new java.io.File(dir, "live_7.wav").toPath(), new byte[2000]);
        final ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.CLIP, "a", "一直响");
        j.rounds = 0;
        j.gapMs = 100;
        final long[] over = {0};
        Thread t = new Thread(() -> { try { ExtPlayer.get().play(j, src(tone(4000, 440, 20000))); } catch (IOException e) { } over[0] = System.currentTimeMillis(); });
        t.start();
        LogTail l = new LogTail(CAR.sources, "", 0, true, new LogTail.Sink() {
            @Override public void line(String s, long age) { }
            @Override public void lost() { }
        });
        l.start();
        Thread.sleep(2500);

        QnxClient q = new QnxClient();
        q.connect();
        q.drainInput();
        /* 等新的一遍刚开始放，下面几步都在这一遍里做完；赶上两遍之间的空当，就看不到我们的 */
        int c = count();
        while (count() == c) Thread.sleep(20);
        q.run("/bin/wave -a0:4 -p100 /etc/nobo_audio/shut.wav > /dev/null 2>&1 &", 3000);
        Thread.sleep(900);
        String was = q.run("pidin -p wave arg", 3000);
        check(was.contains("shut.wav") && Sweep.ours(was).size() == 1, "正在响的：一个我们的，一个原厂的");
        long t0 = System.currentTimeMillis();
        int n = Sweep.quiet(q);
        long took = System.currentTimeMillis() - t0;
        check(n >= 1 && took < 2500, "先让我们的安静下来（" + took + "ms，停了 " + n + " 个）");
        LogTail.shut();
        for (int i = 0; i < 80 && LogTail.left() > 0; i++) Thread.sleep(50);
        check(LogTail.left() == 0 && live().startsWith("0 /"), "听日志的好好断开了，车外没留下：" + live());
        QnxClient.only(q);
        Sweep.all(q, CAR.sources);
        t.join(9000);
        check(!t.isAlive(), "别处还想接着放的，放不出来了");
        int n0 = count();
        Thread.sleep(2500);
        String now = q.run("pidin -p wave arg", 3000);
        check(Sweep.ours(now).isEmpty() && count() <= n0 + 1 && now.contains("shut.wav"), "我们的一个不剩，原厂正在放的没有动");
        StringBuilder left = new StringBuilder();
        for (String f : dir.list()) if (f.matches("(ct_|ctsong_|live_|ctse|ctsi).*")) left.append(f).append(' ');
        check(left.length() == 0 && new java.io.File(dir, "chime.wav").isFile() && new java.io.File(nobo, "shut.wav").isFile(), "我们放进去的文件都删了，别的都在：" + left);
        boolean barred = false;
        try { new QnxClient().connect(); } catch (IOException e) { barred = true; }
        check(barred, "收拾完以后，别处连不进车外了");
        q.close();
        QnxClient.last = null;
        LogTail.shut = false;
    }

    /** 边说边播：上面的都没拦住，最底下这一层也不让它一直响 */
    static void fuseLive() throws Exception {
        LiveTalk.warmup();
        Thread.sleep(2500);
        Fuse.CAR.limit(1000, 0);          // 最底下那层比上限宽 3 秒
        LiveTalk t = new LiveTalk();
        t.start();
        byte[] said = tone(960, 500, 9000), still = tone(960, 300, 60);
        for (int i = 0; i < 3; i++) { t.push(still); Thread.sleep(600); }
        int calm = (int) Fuse.CAR.heat(Fuse.now());
        for (int i = 0; i < 12; i++) { t.push(said); Thread.sleep(700); }
        int n = t.playedCount();
        t.stop();
        check(calm == 0, "开着麦克风没人说话，不算在响（记了 " + calm + "ms）");
        check(n >= 6 && n <= 10, "一直有声音推过来，响满就不再往外送（15 片放了 " + n + " 片）");
        LiveTalk song = new LiveTalk(false);
        song.start();
        Fuse.CAR.reset();
        song.push(said);
        Thread.sleep(1500);
        song.stop();
        check(Fuse.CAR.heat(Fuse.now()) == 0, "一片一片放的歌不记在这里");
    }

    /** 有几次启动时喇叭还被占着 */
    static int busy() throws IOException {
        int n = 0;
        for (File f : play.toFile().listFiles((d, s) -> s.endsWith(".txt"))) if (Files.readAllLines(f.toPath()).contains("busy")) n++;
        return n;
    }

    static int peak(byte[] b, int from, int to) {
        int p = 0;
        for (int i = from / 2; i < to / 2; i++) p = Math.max(p, Math.abs(s16(b, i)));
        return p;
    }

    /** 喇叭歇着要一秒才醒：正式的声音一定要在醒了以后才开始。假喇叭一次只让一个进程用，没让出来就会失败 */
    static void wake() throws Exception {
        Outside.wakeMs = 1000;
        final ExtPlayer p = ExtPlayer.get();
        check(p.humReady() == null && p.keepAlive() && p.humReady() != null, "待命时就把叫醒用的低音传好了");
        final byte[] pcm = tone(700, 440, 20000);
        ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试");
        long t0 = System.currentTimeMillis();
        p.play(j, src(pcm));
        byte[] got = (byte[]) last(0)[0];
        check(got.length == pcm.length + 16000 && Arrays.equals(Arrays.copyOfRange(got, 16000, got.length), pcm) && peak(got, 0, 16000) < 1700,
                "歇着的时候放：前面垫 1 秒听不见的低音，正式的一点不少");
        long off = j.startAt - (Long) last(0)[1] - 1000;         // 替身启动要时间，电脑忙时更久
        check(off < 100 && off > -900, "进度从正式的声音开始算（差 " + off + "ms）");
        /* 不垫的那份要另传一次，传得慢的话喇叭又歇了，还得垫；再下一次就是现成的 */
        for (int i = 0; i < 2; i++) p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
        check(Arrays.equals((byte[]) last(0)[0], pcm), "紧接着再放，喇叭还醒着，不垫");
        Thread.sleep(700);

        /* 松手播出：按住 7 秒多，低音放完一段接一段；松手马上放 */
        p.rouse();
        Thread.sleep(7300);
        int hums = count();
        t0 = System.currentTimeMillis();
        p.play(new ExtPlayer.Job(ExtPlayer.SHOUT, "b", "说的话"), src(tone(900, 500, 20000)));
        long late = (Long) last(0)[1] - t0;
        check(((byte[]) last(0)[0]).length == 900 * 16 && hums >= 4, "按住的时候就叫醒了，松手 " + late + "ms 就放，不用再等（低音接了 " + (hums - 3) + " 段）");
        check((Long) last(1)[2] < 0, "正式的一开始，低音就停了");
        Thread.sleep(700);
        p.rouse();
        Thread.sleep(500);
        t0 = System.currentTimeMillis();
        p.play(new ExtPlayer.Job(ExtPlayer.SHOUT, "b", "说的话"), src(tone(901, 500, 20000)));
        int lead = ((byte[]) last(0)[0]).length / 16 - 901;
        check(lead > 200 && lead < 900, "只按了半秒：差多少补多少（补了 " + lead + "ms）");
        Thread.sleep(700);
        p.rouse();
        Thread.sleep(600);
        p.hush();
        Thread.sleep(300);
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
        check(busy() == 0, "录了又不放：低音停掉，喇叭马上让出来");

        /* 实时：第一片没人说话就不放，让它接着醒；说话的那片等它醒了再放 */
        LiveTalk.warmup();
        Thread.sleep(2500);
        final List<Long> at = new ArrayList<>();
        LiveTalk t = new LiveTalk();
        t.start();
        t.onSent((b, ms) -> { synchronized (at) { at.add(ms); } });
        t0 = System.currentTimeMillis();
        t.rouse(p.humReady());
        t.push(tone(480, 300, 60), 8000, false);
        byte[] said = tone(480, 600, 9000);
        t.push(said, 8000, true);
        Thread.sleep(1500);
        t.stop();
        long first = at.isEmpty() ? -1 : at.get(0) - t0;
        check(at.size() == 1 && Arrays.equals((byte[]) last(0)[0], said) && first >= 1000 && first < 1350, "实时喊话等喇叭醒了才放第一句（" + first + "ms），没人说话的那片不放");
        check(busy() == 0, "从头到尾没有撞上喇叭被占用");
        /* 什么都没说就松手：低音也要停掉 */
        Thread.sleep(700);
        t = new LiveTalk();
        t.start();
        t.rouse(p.humReady());
        Thread.sleep(300);
        t.stop();
        Thread.sleep(300);
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
        check(busy() == 0 && Arrays.equals(Arrays.copyOfRange((byte[]) last(0)[0], 16000, got.length), pcm), "按一下没说话：低音停掉，别的声音照样放");
    }

    static ExtPlayer.Pcm src(final byte[] pcm) {
        return new ExtPlayer.Pcm() {
            public int ms() { return pcm.length / 16; }
            public byte[] get(int rate) { return Rates.convert(pcm, 8000, rate); }
        };
    }

    static int ftps() throws IOException {
        File f = new File(play.getParent().toFile(), "ftp_calls.txt");
        return f.exists() ? Files.readAllLines(f.toPath()).size() : 0;
    }

    /** 车外自己来取文件，以及 48 kHz 高清 */
    static void pull() throws Exception {
        final byte[] pcm = tone(2500, 440, 20000);
        ExtPlayer p = ExtPlayer.get();
        check(!p.canPull() && p.keepAlive() && p.canPull(), "待命时试出来车外能自己取文件");
        long t0 = System.currentTimeMillis();
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "普通"), src(pcm));
        long first = (Long) last(0)[1] - t0;
        check(Arrays.equals((byte[]) last(0)[0], pcm) && ftps() == 2, "普通音质也走快的那条路，内容一致（" + first + "ms 出声）");
        ExtPlayer.hdWay = 1;
        t0 = System.currentTimeMillis();
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "高清"), src(pcm));
        first = (Long) last(0)[1] - t0;
        byte[] hd = Rates.convert(pcm, 8000, 48000);
        check(Arrays.equals((byte[]) last(0)[0], hd), "高清 48 kHz 内容一致（" + hd.length / 1024 + " KB，" + first + "ms 出声）");
        ExtPlayer.Job j = new ExtPlayer.Job(ExtPlayer.CLIP, "a", "又一次");
        int n = ftps();
        t0 = System.currentTimeMillis();
        p.play(j, src(pcm));
        check(ftps() == n && System.currentTimeMillis() - t0 < 3200, "高清的第二次播放不用再传");
        final byte[] lng = tone(16000, 300, 9000);
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "l", "16 秒"), src(lng));
        check(((byte[]) last(0)[0]).length == lng.length * 6, "16 秒的高清也是整段放");
    }

    /** 假系统带 --no-ftp */
    static void nopull() throws Exception {
        ExtPlayer p = ExtPlayer.get();
        ExtPlayer.hdWay = 1;
        check(p.keepAlive() && !p.canPull(), "没有 ftp 命令的车外认得出来");
        final byte[] pcm = tone(700, 440, 20000);
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
        check(Arrays.equals((byte[]) last(0)[0], pcm), "照旧从终端传，照样响");
    }

    /** 假系统带 --ftp-hang 2：试的时候好好的，真要用时卡死了 */
    static void hang() throws Exception {
        ExtPlayer p = ExtPlayer.get();
        p.keepAlive();
        ExtPlayer.hdWay = 1;
        final byte[] pcm = tone(1200, 440, 20000);
        long t0 = System.currentTimeMillis();
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
        check(Arrays.equals((byte[]) last(0)[0], pcm), "取文件卡死时改用普通音质，还是响了（" + ((Long) last(0)[1] - t0) + "ms 出声）");
        check(p.keepAlive() && p.canPull(), "下次待命会再试，好了就接着用");
    }

    /** 假系统带 --jam-up 1：第一次整段上传到一半，车外不收了，连接又没断 */
    static void jam() throws Exception {
        final byte[] pcm = tone(14000, 440, 20000);
        long t0 = System.currentTimeMillis();
        ExtPlayer.get().play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "14 秒"), src(pcm));
        long first = (Long) last(0)[1] - t0;
        check(Arrays.equals((byte[]) last(0)[0], pcm) && first < 25000, "传到一半车外不收了，换一条连接重传，照样响（" + first + "ms 出声）");
    }

    static void kill() throws Exception {
        final byte[] pcm = tone(5000, 500, 20000);
        final ExtPlayer p = ExtPlayer.get();
        p.prepare(src(pcm));
        final long[] at = {0};
        Thread t = new Thread(() -> { try { Thread.sleep(1500); } catch (InterruptedException e) { } at[0] = System.currentTimeMillis(); p.stop(1000); });
        t.start();
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "长"), src(pcm));
        t.join();
        long took = System.currentTimeMillis() - at[0];
        Thread.sleep(200);
        int before = count();
        Object[] r = last(0);
        check(took < 500 && ((byte[]) r[0]).length < pcm.length + 1, "按停止后 " + took + "ms 内结束");
        /* 喇叭要真的空出来：紧接着播另一段必须成功 */
        final byte[] q = tone(400, 700, 20000);
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "b", "短"), src(q));
        check(count() == before + 1 && Arrays.equals((byte[]) last(0)[0], q), "停止后马上能播下一段");
        /* 正在播时点另一个：旧的停、新的响 */
        Thread t2 = new Thread(() -> { try { p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "长"), src(pcm)); } catch (IOException e) { e.printStackTrace(); } });
        t2.start();
        Thread.sleep(1200);
        p.play(new ExtPlayer.Job(ExtPlayer.CLIP, "b", "短"), src(q));
        t2.join(2000);
        check(!t2.isAlive() && Arrays.equals((byte[]) last(0)[0], q), "播放中直接切到另一个音效");
    }

    static void longClip() throws Exception {
        final byte[] pcm = new byte[20000 * 16];
        Random rnd = new Random(1);
        for (int i = 0; i < pcm.length / 2; i++) put(pcm, i, rnd.nextGaussian() * 3000);
        long t0 = System.currentTimeMillis();
        ExtPlayer.get().play(new ExtPlayer.Job(ExtPlayer.CLIP, "l", "20秒"), src(pcm));
        Object[] r = last(0);
        byte[] got = (byte[]) r[0];
        check(got.length >= pcm.length && Arrays.equals(Arrays.copyOf(got, pcm.length), pcm),
                "20 秒长音频边传边播，内容完整（" + ((Long) r[1] - t0) + "ms 出声）");
    }

    static void self(boolean want) throws Exception {
        QnxClient q = new QnxClient();
        q.connect();
        q.drainInput();
        boolean ok = ExtStream.selfTest(q);
        q.close();
        check(ok == want, want ? "边放边改自检通过" : "共享目录读到旧内容时，自检能识别出来");
    }

    /** 音乐是低频小声，人声是高频大声；按「车内比车外早 LEAD 毫秒」的节奏一段段叠进去 */
    static void run(MusicOut out, MixTrack track, byte[] music, int lead, int seconds, boolean stream) throws Exception {
        out.open();
        final long cabin0 = System.currentTimeMillis();
        final int leadMs = lead;
        Thread go = new Thread(() -> {
            try { Thread.sleep(leadMs); out.launch(); }
            catch (Exception e) { check(false, "启动失败 " + e); }
        });
        go.start();
        final int CH = 480 * 16;
        byte[] voice = new byte[seconds * 16000];
        for (int i = 0; i < voice.length / 2; i++) put(voice, i, 9000 * Math.sin(2 * Math.PI * 1500 * i / 8000));
        Random rnd = new Random(7);
        int late = 0;
        int firstVoice = 0;
        for (int off = 0; off + CH <= voice.length; off += CH) {
            /* 这一片的声音在车内录完的时刻，再加上处理和抖动 */
            long due = cabin0 + (off + CH) / 16 + 90 + rnd.nextInt(120);
            long w = due - System.currentTimeMillis();
            if (w > 0) Thread.sleep(w);
            late += out.overlay(Arrays.copyOfRange(voice, off, off + CH), off, false);
        }
        Thread.sleep(1200);
        int heard = out.heardByte();
        out.stop();
        System.out.println("  车外听到第 " + heard / 16 + "ms，来不及的人声 " + late + "ms");
        if (!stream) { check(late == 0, "人声全部赶上"); return; }
        Object[] r = last(0);
        byte[] got = (byte[]) r[0];
        int n = Math.min(Math.min(got.length, heard), voice.length - CH) / 2;
        int bad = 0, firstBad = -1;
        for (int i = 0; i < n; i++) {
            int want = MixTrack.limit(s16(music, i) * track.gain() + s16(voice, i));
            if (Math.abs(want - s16(got, i)) > 1) {
                bad++;
                if (firstBad < 0) firstBad = i;
            }
        }
        check(late == 0 && bad == 0 && n > 32000, "前 " + n / 8 + "ms 每个采样点都是伴奏+人声，没有断点" + (bad == 0 ? "" : "（" + bad + " 个不符，首个在 " + firstBad / 8 + "ms）"));
    }

    /** 假系统带 --stall：写到一半有连接卡死。音乐一刻不能断，人声最多少两三秒 */
    static void stall() throws Exception {
        byte[] m = music(60);
        MixTrack t = new MixTrack(new MixTrack.Mem(m), 0.8);
        ExtStream s = new ExtStream(t, 0);
        s.open();
        Thread.sleep(2400);
        s.launch();
        final int CH = 480 * 16, SEC = 24;
        byte[] voice = new byte[SEC * 16000];
        for (int i = 0; i < voice.length / 2; i++) put(voice, i, 9000 * Math.sin(2 * Math.PI * 1500 * i / 8000 + 0.4));
        int from = -1, last = 0;
        for (int off = (s.earliestByte() / CH + 1) * CH; off + CH <= voice.length; off += CH) {
            while (s.heardByte() < off - 1700 * 16) Thread.sleep(5);
            s.overlay(Arrays.copyOfRange(voice, off, off + CH), off, false);
            if (from < 0) from = off;
            last = off + CH;
        }
        while (s.heardByte() < last) Thread.sleep(20);
        s.stop();
        byte[] got = (byte[]) last(0)[0];
        int broken = 0, bare = 0, at = -1;
        for (int i = 0; i < Math.min(got.length, last) / 2; i++) {
            double base = s16(m, i) * 0.8;
            boolean sung = Math.abs(MixTrack.limit(base + s16(voice, i)) - s16(got, i)) <= 1;
            boolean only = Math.abs(MixTrack.limit(base) - s16(got, i)) <= 1;
            if (!sung && !only) { broken++; if (at < 0) at = i; }
            if (!sung && i * 2 >= from) bare++;
        }
        File f = new File(play.getParent().toFile(), ".stalls");
        int n = f.exists() ? Files.readAllLines(f.toPath()).size() : 0;
        check(n > 0 && broken == 0, "写入卡死 " + n + " 次，音乐一直没断" + (broken == 0 ? "" : "（坏了 " + broken + " 个采样点，首个在 " + at / 8 + "ms）"));
        check(bare / 8 < n * 2600, "人声一共只少了 " + bare / 8 + "ms");
    }

    /** 假系统带 --max 3：先让待命的三条把名额占满，音效、喊话、唱歌都还得照常出声 */
    static void crowd() throws Exception {
        LiveTalk.warmup();
        Thread.sleep(2500);
        final byte[] pcm = tone(700, 440, 20000);
        long t0 = System.currentTimeMillis();
        ExtPlayer.get().play(new ExtPlayer.Job(ExtPlayer.CLIP, "a", "测试"), src(pcm));
        check(Arrays.equals((byte[]) last(0)[0], pcm), "登录名额满了，音效拿一条待命的连接照样响（" + ((Long) last(0)[1] - t0) + "ms 出声）");
        LiveTalk.warmup();
        Thread.sleep(300);
        t0 = System.currentTimeMillis();
        LiveTalk live = new LiveTalk();
        live.start();
        long ready = System.currentTimeMillis() - t0;
        for (int i = 0; i < 4; i++) live.push(tone(960, 500, 9000));
        Thread.sleep(4500);
        live.stop();
        check(ready < 900 && live.playedCount() == 4, "少一条连接也能喊话（" + ready + "ms 就绪，播了 " + live.playedCount() + " 片）");
        byte[] m = music(60);
        MixTrack t = new MixTrack(new MixTrack.Mem(m), 0.8);
        run(new ExtStream(t, 0), t, m, 2400, 8, true);
        check(ExtPlayer.get().linked(), "音效自己那条连接一直在");
        System.out.println("  同时登录最多 " + users() + " 个");
    }

    static int users() throws IOException {
        return Integer.parseInt(new String(Files.readAllBytes(play.getParent().resolve(".users"))).trim());
    }

    /** 松手马上又按，连着三次：每次都要出声，车外的登录数不能越攒越多 */
    static void again() throws Exception {
        LiveTalk.warmup();
        Thread.sleep(2000);
        final int[] sounded = {0};
        final long[] slow = {0};
        List<Thread> old = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            long t0 = System.currentTimeMillis();
            final LiveTalk t = new LiveTalk();
            t.start();
            t.push(tone(480, 500, 9000));
            slow[0] = Math.max(slow[0], System.currentTimeMillis() - t0);
            t.push(tone(960, 700, 9000));
            Thread end = new Thread(() -> { t.stop(); synchronized (sounded) { sounded[0] += t.playedCount(); } });
            end.start();
            old.add(end);
            Thread.sleep(150);
        }
        for (Thread x : old) x.join();
        check(sounded[0] >= 5 && slow[0] < 3300, "松手马上又按三次都出声（共 " + sounded[0] + " 片，最慢 " + slow[0] + "ms 送出第一片）");
        check(users() == 3, "同时登录一直没超过 3 个（最多 " + users() + " 个）");
        LiveTalk.warmup();
        Thread.sleep(400);
        long t0 = System.currentTimeMillis();
        LiveTalk t = new LiveTalk();
        t.start();
        check(System.currentTimeMillis() - t0 < 400 && users() == 3, "歇一会儿再按，连接现成的（" + (System.currentTimeMillis() - t0) + "ms）");
        t.stop();
    }

    static byte[] music(int seconds) {
        byte[] m = new byte[seconds * 16000];
        for (int i = 0; i < m.length / 2; i++) put(m, i, 6000 * Math.sin(2 * Math.PI * 200 * i / 8000) + 2500 * Math.sin(2 * Math.PI * 331 * i / 8000));
        return m;
    }

    static void stream() throws Exception {
        byte[] m = music(60);
        MixTrack t = new MixTrack(new MixTrack.Mem(m), 0.8);
        ExtStream s = new ExtStream(t, 0);
        QnxClient q = new QnxClient();
        q.connect();
        q.drainInput();
        boolean isShort = ExtStream.probeShortBuffer(q);
        q.close();
        run(s, t, m, isShort ? 2400 : 4600, 14, true);
        System.out.println("  声卡缓冲: " + (ExtStream.shortBuffer ? "短" : "默认"));
        /* 改音量 + 提示音压低音乐 */
        MixTrack t2 = new MixTrack(new MixTrack.Mem(m), 0.8);
        ExtStream s2 = new ExtStream(t2, 16000 * 10);
        s2.open();
        s2.launch();
        Thread.sleep(2500);
        s2.setGain(0.2);
        Thread.sleep(3500);
        byte[] ding = tone(800, 1200, 15000);
        int at = s2.earliestByte();
        int late = s2.overlay(ding, at, true);
        Thread.sleep(3000);
        s2.stop();
        byte[] got = (byte[]) last(0)[0];
        int base = 16000 * 10;
        double loud = rms(got, 0, 8000), quiet = rms(got, (at - base) / 2 - 12000, (at - base) / 2 - 4000);
        check(Math.abs(quiet / loud - 0.25) < 0.02, String.format("放到一半调低音乐音量会生效（前 %.0f 后 %.0f）", loud, quiet));
        double err = 0;
        for (int i = 1024; i < ding.length / 2 - 1024; i++) {
            int pos = at / 2 + i;
            int want = MixTrack.limit(s16(m, pos) * 0.2 * MixTrack.DUCK + s16(ding, i));
            err = Math.max(err, Math.abs(want - s16(got, pos - base / 2)));
        }
        check(late == 0 && err <= 2, "音乐播放中插播提示音，音乐自动压低（最大误差 " + err + "）");
    }

    /** 歌上叠一段 6 秒的音效，放到 2 秒时停掉：之后只剩歌，而且音量恢复 */
    static void overlay() throws Exception {
        byte[] m = music(60);
        MixTrack t = new MixTrack(new MixTrack.Mem(m), 0.8);
        ExtStream s = new ExtStream(t, 0);
        s.open();
        s.launch();
        Thread.sleep(1500);
        byte[] clip = tone(6000, 1200, 12000);
        int at = s.earliestByte() + 640;
        int late = s.overlay(clip, at, true);
        while (s.heardByte() < at + 2000 * 16) Thread.sleep(10);
        int cut = s.earliestByte();
        s.clearOverlay();
        while (s.heardByte() < at + 8000 * 16) Thread.sleep(20);
        int heard = s.heardByte();
        s.stop();
        byte[] got = (byte[]) last(0)[0];
        int bad = 0;
        for (int i = at / 2 + 1024; i < cut / 2; i++) {
            if (Math.abs(MixTrack.limit(s16(m, i) * 0.8 * MixTrack.DUCK + s16(clip, i - at / 2)) - s16(got, i)) > 1) bad++;
        }
        check(late == 0 && bad == 0, "音效叠在歌上，停之前每个采样点都对" + (bad == 0 ? "" : "（" + bad + " 个不符）"));
        int lastOver = cut / 2;
        for (int i = cut / 2; i < Math.min(got.length, heard) / 2; i++) {
            if (Math.abs(MixTrack.limit(s16(m, i) * 0.8) - s16(got, i)) > 1) lastOver = i;
        }
        check((lastOver - cut / 2) / 8 < 400, "停掉以后只剩歌、音量恢复（再过 " + (lastOver - cut / 2) / 8 + "ms 完全干净，之后 "
                + (heard / 2 - lastOver) / 8 + "ms 没有残留）");
    }

    // ---------------------------------------------------------------- 低延迟

    static byte[] noise(int ms, long seed) {
        Random r = new Random(seed);
        byte[] b = new byte[ms * 16];
        for (int i = 0; i < b.length / 2; i++) put(b, i, r.nextGaussian() * 3000);
        return b;
    }

    /** 试一试低延迟 */
    static int tryFlow() throws Exception {
        LiveTalk.warmup();
        QnxClient c = LiveTalk.take(2), w = LiveTalk.take(0);
        long t0 = System.currentTimeMillis();
        int lead = ExtStream.tryFlow(c, w);
        ExtStream.flow = lead;
        Flow.prepare(w);
        LiveTalk.giveBack(c, 2);
        LiveTalk.giveBack(w, 0);
        System.out.println("  自检用了 " + (System.currentTimeMillis() - t0) + "ms，提前 " + lead + "ms");
        return lead;
    }

    /** 像手机那样一小片一小片送。@return 开始说的时刻 */
    static long talk(LiveTalk t, byte[] said) throws Exception {
        long t0 = System.currentTimeMillis();
        Random r = new Random(9);
        for (int off = 0, p = 96 * 16; off < said.length; off += p) {
            long w = t0 + (off + p) / 16 + r.nextInt(15) - System.currentTimeMillis();
            if (w > 0) Thread.sleep(w);
            t.push(Arrays.copyOfRange(said, off, Math.min(said.length, off + p)), 8000, true);
        }
        return t0;
    }

    /** 说的话在录到的声音里从第几个字节开始，要一个采样不差；找不到返回 -1 */
    static int find(byte[] got, byte[] said, MixTrack.Source under, int from) throws IOException {
        byte[] low = new byte[got.length];
        if (under != null) under.read(0, low, 0, low.length);
        for (int at = from & ~1; at + 400 < got.length; at += 2) {
            boolean ok = true;
            for (int i = 0; ok && i < 200; i++) ok = Math.abs(s16(got, at / 2 + i) - MixTrack.limit(s16(low, at / 2 + i) + s16(said, i))) <= 1;
            if (!ok) continue;
            int bad = 0, n = 0, first = -1;
            for (int i = 0; i < said.length / 2 && at / 2 + i < got.length / 2; i++, n++) if (Math.abs(s16(got, at / 2 + i) - MixTrack.limit(s16(low, at / 2 + i) + s16(said, i))) > 1) { bad++; if (first < 0) first = i; }
            if (bad == 0 && n == said.length / 2) return at;
            System.out.println("    从 " + at / 16 + "ms 找到了，可是 " + n + " 个采样（应该 " + said.length / 2 + "）里有 " + bad + " 个不对，首个在 " + first / 8 + "ms");
            if (first >= 0) for (int d = -8000; d < 24000; d++) {
                int same = 0;
                for (int i = 0; i < 200; i++) { int g = at / 2 + first + i + d; if (g >= 0 && g < got.length / 2 && Math.abs(s16(got, g) - MixTrack.limit(s16(low, g) + s16(said, first + i))) <= 1) same++; }
                if (same > 150) System.out.println("      后面那段晚了 " + d + " 个采样");
            }
            return -1;
        }
        return -1;
    }

    /**
     * 声浪两边一起放：车内的照量到的往后挪，和车外同时响。车内自己那一路当它一直晚 130 毫秒。
     * 比的是两边算出来的时刻。播放程序从启动到真的出声还要一会儿，那一截量不到，只打出来看看
     */
    static void flowBoth() throws Exception {
        int lead = tryFlow(), own = 130;
        check(lead > 0, "低延迟用得了（提前 " + lead + "ms）");
        LiveTalk t = new LiveTalk(true, true);
        t.latest = true;
        t.start();
        byte[] said = noise(6000, 21);
        Later later = new Later();
        float[] l = new float[240], r = new float[240];
        int from = 4512, ms = 0, sent = 0;
        long t0 = System.currentTimeMillis(), in = 0, launch = 0;
        for (int k = 0; k < 1200; k++) {
            long w = t0 + k * 5 - System.currentTimeMillis();
            if (w > 0) Thread.sleep(w);
            for (int i = 0; i < 240; i++) l[i] = k * 240 + i;
            for (; (k + 1) * 80 >= sent + 768; sent += 768) t.push(Arrays.copyOfRange(said, sent, sent + 768), 8000, true);
            if (t.lateness() > 0) later.aim(t.lateness() + ExtStream.BLK_MS / 2 - own);
            later.pass(l, r, 240);
            if (in == 0 && l[0] >= from * 48) in = t0 + k * 5 + own - Math.round((l[0] - from * 48) / 48);
            if (launch == 0) launch = ((ExtStream) peek(peek(t, "flow"), "s")).launchAt();
        }
        ms = later.ms();
        Thread.sleep(700);
        t.stop(true);
        Object[] p = last(0);
        int at = find((byte[]) p[0], Arrays.copyOfRange(said, from * 16, (from + 480) * 16), null, 0);
        long out = launch + at / 16, late = (Long) p[1] - launch;
        System.out.println("  车内往后挪了 " + ms + "ms；假喇叭从启动到出声 " + late + "ms");
        check(at >= 0 && in > 0 && Math.abs(in - out) < 20, "同一下声音，两边算出来差 " + (in - out) + "ms");
    }
    private static Object peek(Object o, String f) throws Exception {
        java.lang.reflect.Field x = o.getClass().getDeclaredField(f);
        x.setAccessible(true);
        return x.get(o);
    }

    static void flow() throws Exception {
        int lead = tryFlow();
        check(lead >= 144 && lead < 750, "试出来 wave 提前多久读文件（" + lead + "ms）");
        LiveTalk t = new LiveTalk(true, true);
        t.start();
        byte[] said = noise(4032, 3);
        long t0 = talk(t, said);
        Thread.sleep(900);
        t.stop();
        Object[] r = last(0);
        int at = find((byte[]) r[0], said, null, 0);
        long late = at < 0 ? -1 : (Long) r[1] + at / 16 - t0;
        check(at >= 0 && late < lead + 420, "说 4 秒，中间没有接缝，一个采样不差，晚 " + late + "ms（一片一片放要一秒左右）");
        Thread.sleep(900);
        check(t.firstPlayMs() >= 0 && t.playedCount() >= 3, "放了多少、第一句什么时候响，说得出来（" + t.firstPlayMs() + "ms）");
        /* 喇叭歇着：先垫一秒低音，说的话排着队等它醒 */
        Outside.wakeMs = 1000;
        Thread.sleep(700);
        t = new LiveTalk(true, true);
        t.start();
        said = noise(1920, 4);
        t0 = talk(t, said);
        Thread.sleep(400);
        t.stop();
        r = last(0);
        MixTrack.Source hum = new MixTrack.Hum(20000);
        at = find((byte[]) r[0], said, hum, 0);
        check(at >= 1000 * 16 - 44 && at < 1500 * 16 && peak((byte[]) r[0], 200, 900 * 16) > 800, "喇叭歇着的时候：低音垫到 " + at / 16 + "ms 才开始说，说的话一点不少，松手也等它放完");
        /* 一直开着：安静几秒就把喇叭让出来，再说话接着放 */
        t = new LiveTalk(true, true);
        t.start();
        talk(t, noise(480, 5));
        Thread.sleep(7600);
        int n = count();
        r = last(0);
        check(((byte[]) r[0]).length / 16 < 7600 && System.currentTimeMillis() - (Long) r[3] > 300, "安静了几秒，喇叭让出来了（一共放了 " + ((byte[]) r[0]).length / 16 + "ms）");
        talk(t, said);
        Thread.sleep(1500);
        t.stop();
        check(count() == n + 1 && find((byte[]) last(0)[0], said, hum, 0) >= 0, "再说话，接着放");
        /* 声浪一直响，没有停顿可以追：喇叭醒了就放最新的，叫醒那一秒不能一直拖着 */
        t = new LiveTalk(true, true);
        t.latest = true;
        t.start();
        byte[] roar = noise(4032, 8), tail = Arrays.copyOfRange(roar, 2112 * 16, roar.length);
        t0 = talk(t, roar);
        Thread.sleep(900);
        t.stop();
        r = last(0);
        at = find((byte[]) r[0], tail, hum, 0);
        late = at < 0 ? -1 : (Long) r[1] + at / 16 - t0 - 2112;
        check(at >= 0 && late < lead + 420, "声浪：喇叭刚叫醒，也只晚 " + late + "ms，中间没有接缝");
        Thread.sleep(700);
        /* 什么都不要了：马上停 */
        t = new LiveTalk(true, true);
        t.start();
        talk(t, said);
        t0 = System.currentTimeMillis();
        t.stop(true);
        check(System.currentTimeMillis() - t0 < 1200, "不要了的，马上停（" + (System.currentTimeMillis() - t0) + "ms）");
        Outside.wakeMs = 0;
        /* 放完自己备好下一段。正放着的时候再备几次、再连一次车外，都不碰正在放的那个文件 */
        t = new LiveTalk(true, true);
        t.start();
        talk(t, noise(480, 6));
        t.stop();
        for (t0 = System.currentTimeMillis(); !Flow.prepared() && System.currentTimeMillis() - t0 < 5000; ) Thread.sleep(50);
        check(Flow.prepared(), "放完就备好下一段，再按下去不用等");
        n = count();
        t = new LiveTalk(true, true);
        t.start();
        final java.lang.reflect.Field key = ExtStream.class.getDeclaredField("spareKey");
        key.setAccessible(true);
        Thread more = new Thread(() -> {
            try {
                QnxClient q = new QnxClient();
                q.connect();
                q.drainInput();
                for (int i = 0; i < 7; i++) { key.set(null, null); Flow.prepare(q); }
                q.close();
                ExtPlayer.get().reset();
                ExtPlayer.get().keepAlive();
            } catch (Exception e) { check(false, "没备成：" + e); }
        });
        more.start();
        said = noise(4032, 7);
        talk(t, said);
        more.join();
        Thread.sleep(900);
        t.stop();
        check(count() == n + 1, "正说着话又备了七次、重连了一次，放的还是那一段（一共 " + (count() - n) + " 段）");
        check(find((byte[]) last(0)[0], said, null, 0) >= 0, "说的话一点不少");
    }

    /** 上次闪退留下一段听不见的还在放，占着喇叭：一连上就清掉，声音照样放得出来 */
    static void left() throws Exception {
        QnxClient q = new QnxClient();
        q.connect();
        q.drainInput();
        String f = ChannelConfig.shareDir() + "ctsong_7.wav";
        q.writeBlocks(WavUtil.pcmToWav(new byte[20 * 16000], 8000), f, -1, 6000);
        int pid = QnxClient.parsePid(q.run(QnxClient.buildLaunch(ChannelConfig.waveArgs(), f), 3000));
        Thread.sleep(400);
        check(pid > 0 && q.run(QnxClient.buildAlive(pid), 2000).contains("CTUP_"), "上次留下的正占着喇叭");
        int n = count();
        long t0 = System.currentTimeMillis();
        ExtPlayer.get().play(new ExtPlayer.Job(ExtPlayer.CLIP, "x", "一句话"), src(tone(600, 700, 12000)));
        check(count() == n + 1 && peak((byte[]) last(0)[0], 200, 4000) > 5000, "一连上就清掉，声音照样放（用了 " + (System.currentTimeMillis() - t0) + "ms）");
        q.close();
    }

    /** 歌在车外放着，人声现写进去。带 --flow-jam 时，写到一半那条连接不动了 */
    static void flowSong() throws Exception {
        if (tryFlow() <= 0) { check(false, "低延迟自检没过"); return; }
        final boolean jam = new File(play.getParent().toFile(), ".jam").exists();
        byte[] m = music(60);
        MixTrack t = new MixTrack(new MixTrack.Mem(m), 0.8);
        final ExtStream s = new ExtStream(t, 16000);
        s.open();
        s.launch();
        final boolean[] on = {false};
        final int BLK = QnxClient.BLOCK;
        final Map<Long, byte[]> sung = new TreeMap<>();
        final long[] most = {0};
        s.live(new ExtStream.Voice() {
            int k;
            public boolean on() { return on[0]; }
            public boolean duck() { return false; }
            public byte[] next(long heard) {
                byte[] b = noise(48, 100 + k++);
                synchronized (sung) { sung.put(heard, b); most[0] = Math.max(most[0], heard - System.currentTimeMillis()); }
                return b;
            }
        });
        Thread.sleep(1500);
        on[0] = true;
        Thread.sleep(3000);
        byte[] ding = tone(500, 1200, 6000);
        int at = s.earliestByte() + 640, late = s.overlay(ding, at, false);
        Thread.sleep(jam ? 7000 : 2500);
        on[0] = false;
        Thread.sleep(3500);
        long begin = s.launchAt();
        s.stop();
        byte[] got = (byte[]) last(0)[0], want = new byte[got.length];
        for (int i = 0; i < want.length / 2; i++) put(want, i, 0);
        int lost = 0, bad = 0, first = -1;
        double[] mix = new double[got.length / 2], plain = new double[got.length / 2];
        for (int i = 0; i < mix.length; i++) {
            int pos = i + 8000;
            plain[i] = mix[i] = s16(m, pos) * 0.8 + (pos * 2 >= at && pos * 2 < at + ding.length ? s16(ding, pos - at / 2) : 0);
        }
        for (Map.Entry<Long, byte[]> x : sung.entrySet()) {
            int from = (int) ((x.getKey() - begin) * 16 - 44) / 2, miss = 0;
            for (int i = 0; i < BLK / 2; i++) {
                if (from + i >= mix.length) continue;
                if (Math.abs(MixTrack.limit(plain[from + i] + s16(x.getValue(), i)) - s16(got, from + i)) <= 1) mix[from + i] += s16(x.getValue(), i);
                else miss++;
            }
            if (miss > 0) lost++;
        }
        for (int i = 0; i < mix.length; i++) if (Math.abs(MixTrack.limit(mix[i]) - s16(got, i)) > 1) { bad++; if (first < 0) first = i; }
        System.out.println("  人声 " + sung.size() + " 块，从取声音到响 " + most[0] + "ms");
        if (jam) check(lost < 45 && bad < 45 * 384, "写的那条连接不动了：歌没断，人声一共少了 " + lost * 48 + "ms");
        else {
            check(bad == 0 && lost == 0 && late == 0 && sung.size() > 90, "唱 5 秒多，歌和人声一个采样不差，插进来的音效也在" + (bad + lost == 0 ? "" : "（" + bad + " 个不对，首个在 " + first / 8 + "ms；少了 " + lost + " 块）"));
            check(most[0] < ExtStream.flow + 220, "人声晚 " + most[0] + "ms");
        }
    }

    /** 假系统带 --no-n 或 --stale：低延迟用不了，说得出来，手机喊话照旧一片一片放 */
    static void flowOff() throws Exception {
        check(tryFlow() == -1, "这台车用不了低延迟，自检认得出来");
        LiveTalk t = new LiveTalk(true, true);
        t.start();
        talk(t, tone(2880, 500, 9000));
        t.gap();
        talk(t, tone(480, 500, 9000));
        Thread.sleep(3000);
        int n = t.playedCount();
        t.stop();
        check(n == 7, "固定 480ms 播放：2880ms 加一句 480ms，不随说话时长拉大片长（" + n + " 片）");
    }

    static double rms(byte[] b, int from, int to) {
        double s = 0;
        for (int i = from; i < to; i++) s += (double) s16(b, i) * s16(b, i);
        return Math.sqrt(s / (to - from));
    }

    /** 假系统带 --full（存储快满了）或 --no-go（只认老写法）：整首放不进去，得改成一片一片放 */
    static void full() throws Exception {
        ExtPlayer.get().prepare(src(tone(300, 440, 9000)));      // 和真的一样，第一次传东西时弄清楚车外认哪种写法
        MixTrack t = new MixTrack(new MixTrack.Mem(music(40)), 0.8);
        ExtStream s = new ExtStream(t, 0);
        String said = "";
        try { s.open(); } catch (QnxClient.NotWritten e) { said = e.getMessage(); }
        s.stop();
        check(said.length() > 0, "车外存储放不下整首歌时说得出来（" + said + "）");
        piece();
        final byte[] pcm = tone(16000, 440, 9000);
        int n0 = count();
        ExtPlayer.get().play(new ExtPlayer.Job(ExtPlayer.CLIP, "l", "16秒"), src(pcm));
        check(count() - n0 == 17, "16 秒长音频也改成一片一片放（" + (count() - n0) + " 片）");
    }

    /** 假系统带 --slow-go：第一次「可以发了」报得晚，不能就此认定车外不会报 */
    static void late() throws Exception {
        ExtPlayer.get().prepare(src(tone(300, 440, 9000)));
        QnxClient q = new QnxClient();
        q.connect();
        q.drainInput();
        boolean ok = true;
        String f = QnxClient.SHARE_DIR + "ctlate";
        q.writeBlocks(new byte[1536], f, -1, 4000);
        try { q.writeBlocks(new byte[768], f, 1, 4000); } catch (QnxClient.NotWritten e) { ok = false; }
        q.close();
        check(ok, "车外刚开机反应慢，照样用新写法（唱歌不会降级成一片一片放）");
    }

    static void piece() throws Exception {
        byte[] m = music(40);
        MixTrack t = new MixTrack(new MixTrack.Mem(m), 0.8);
        int n0 = count();
        run(new PieceOut(t, 0), t, m, 2400, 8, false);
        check(count() - n0 >= 7, "分片方式播出 " + (count() - n0) + " 片");
    }

    /* 车外系统返回 Password for root@localhost: 时：没填密码报需要认证、错密码报未通过、填对密码正常登录并播放 */
    static void auth() throws Exception {
        String host = ChannelConfig.host(), user = ChannelConfig.user();
        int port = ChannelConfig.port();
        ChannelConfig.set(host, port, user, "");
        String err1 = "";
        QnxClient q1 = new QnxClient();
        try { q1.connect(); } catch (IOException e) { err1 = String.valueOf(e.getMessage()); } finally { q1.close(); }
        check(err1.contains("要求认证") && ChannelConfig.needsAuth(), "未填密码遇到 Password for root@localhost: 时报要求认证：" + err1);

        ChannelConfig.set(host, port, user, "wrongpass");
        String err2 = "";
        QnxClient q2 = new QnxClient();
        try { q2.connect(); } catch (IOException e) { err2 = String.valueOf(e.getMessage()); } finally { q2.close(); }
        check(err2.contains("未通过认证") && ChannelConfig.needsAuth(), "密码填错时立即报未通过认证：" + err2);

        ChannelConfig.set(host, port, user, "tank");
        ExtPlayer.get().reset();
        byte[] pcm = tone(400, 660, 10000);
        int n0 = count();
        ExtPlayer.get().play(new ExtPlayer.Job(ExtPlayer.CLIP, "auth-ok", "密码测试"), src(pcm));
        check(!ChannelConfig.needsAuth() && count() == n0 + 1 && Arrays.equals((byte[]) last(0)[0], pcm),
                "填写正确密码后可正常登录 Password for root@localhost: 并播放");
    }
}
