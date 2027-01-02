package com.car.talk;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Fit;
import com.car.talk.link.Log;
import com.car.talk.link.Pair;
import com.car.talk.link.Runs;
import com.car.talk.link.Update;
import com.car.talk.link.Wire;

import java.util.*;

/**
 * 纯计算部分的检查：人声对齐、转采样、场景判断、锁车和安全带信号识别、运行记录、换版本和退回、叠歌时的人声处理、WAV 读取、发到车外的命令、
 * 没人来停时怎么自己停（车外响多久、麦克风开多久、场景音响得多勤）。
 * 用法: java -cp <classes> com.car.talk.PureCheck
 */
public class PureCheck {
    static int fails = 0;
    /** 坦克 400 的配置。实车日志都照它来认 */
    static CarFile CAR;
    static String asset(String name) throws Exception { return new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("assets", name)), "UTF-8"); }

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  通过  " : "  失败  ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] a) throws Exception {
        String only = a.length > 0 ? a[0] : "";
        CAR = CarFile.read(asset("cars/tank400-hi4t-2024.json"));
        SignalMatch.spam = CAR.noise;
        if (only.isEmpty() || only.equals("down")) down();
        if (only.isEmpty() || only.equals("loud")) loud();
        if (only.isEmpty() || only.equals("scene")) { scene(); whoLocked(); manySignals(); secondCar(); charging(); ajar(); lateUnlock(); stuck(); }
        if (only.isEmpty() || only.equals("signal")) { signal(); carLog(); guided(); topics(); places(); learned(); sceneLog(); }
        if (only.isEmpty() || only.equals("dsp")) dsp();
        if (only.isEmpty() || only.equals("wav")) wav();
        if (only.isEmpty() || only.equals("cmd")) cmd();
        if (only.isEmpty() || only.equals("link")) link();
        if (only.isEmpty() || only.equals("log")) log();
        if (only.isEmpty() || only.equals("runs")) runs();
        if (only.isEmpty() || only.equals("long")) tooLong();
        if (only.isEmpty() || only.equals("fit")) fit();
        if (only.isEmpty() || only.equals("said")) { said(); latest(); packets(); }
        if (only.isEmpty() || only.equals("fuse")) { fuse(); autoOff(); often(); }
        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }

    // ---------------------------------------------------------------- 背景怎么摆

    /** 对照表 fit.txt 是另外写的一遍算法算出来的；界面里的 back.js 也对同一张表（contract_test.js） */
    static void fit() throws Exception {
        System.out.println("---- 背景取景 ----");
        int n = 0;
        String bad = "";
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(PureCheck.class.getResourceAsStream("/fit.txt"), "UTF-8"));
        for (String l; (l = r.readLine()) != null; ) {
            if (l.startsWith("#") || l.trim().isEmpty()) continue;
            String[] s = l.trim().split(" ");
            float[] v = new float[s.length];
            for (int i = 0; i < v.length; i++) v[i] = Float.parseFloat(s[i]);
            float[] p = Fit.place(v[0], v[1], v[2], v[3], v[4], v[5], v[6]);
            boolean ok = Fit.gap(p, v[2], v[3]) == (v[11] == 1);
            for (int i = 0; i < 4; i++) ok &= Math.abs(p[i] - v[7 + i]) < 0.11;
            if (!ok) bad += l + " → " + Arrays.toString(p) + "\n";
            n++;
        }
        check(n == 16 && bad.isEmpty(), "图放在哪里，和对照表一样 " + bad);
    }

    // ---------------------------------------------------------------- 没人来停，也要自己停

    static void fuse() {
        System.out.println("---- 车外喇叭连着响了多久 ----");
        for (Fuse f : new Fuse[]{Fuse.CAR, Fuse.USB}) {
            String who = f == Fuse.CAR ? "原车喇叭：" : "USB 声卡：";
            f.reset();
            long t = 1000000;
            f.ring(10000, t);
            check(f.heat(t + 4000) == 4000 && f.heat(t + 10000) == 10000, who + "响着的时候一秒记一秒");
            check(f.heat(t + 20000) == 5000 && f.heat(t + 40000) == 0, who + "安静两秒抵掉一秒，抵完就是零");
            t += 200000;
            f.ring(10000, t);
            f.ring(3000, t + 1000);
            check(f.heat(t + 10000) == 10000 && f.total(t + 10000) == 20000, who + "两段叠着响，不重复记");
            t += 200000;
            f.ring(25000, t);
            f.quiet(t + 5000);
            check(f.heat(t + 5000) == 5000 && f.heat(t + 15000) == 0, who + "中途停下的，没响的那段不算");
            check(f.heat(t) == 0, who + "拿到一个早一点的时间也不会倒着算");
            t += 200000;
            f.ring(10000, t + 1000, t);
            check(f.heat(t + 1000) == 0 && f.heat(t + 6000) == 5000, who + "前面垫的低音不算在响");
            t += 200000;
            f.ring(28000, t);
            check(f.heat(t + 28000 + 30000) == 13000 && f.heat(t + 28000 + Fuse.COOL_MS) == 0, who + "歇满 2 分钟，连续的从头记");
            f.reset();
        }
        limits();
        twoLimits();

        Fuse u = Fuse.USB;
        long t = 1000000;
        u.ring(60000, t);
        t += 60000;
        check(u.rest(20000, t) == 0 && u.rest(300000, t) == 60000 && u.refuse(300000, t).equals("车外喇叭连续响太久，请 60 秒后再放"), "USB 声卡响了一分钟：短的还能放，长的要先歇一分钟");
        check(u.restOpen(t) == 60000 && u.restOpen(t + 59000) == 1000 && u.restOpen(t + 60000) == 0, "点开就不管的麦克风，歇一分钟才让开");

        /* 照播放器的样子走一遍：放一遍、问隔多久、再放 */
        int[] user = loop(u, 0, 4000, 800), beep = loop(u, 0, 300, 800), rev = loop(u, Fuse.REVERSE_MS, 4000, 0), longer = loop(u, Fuse.REVERSE_MS, 20000, 0), belt = loop(u, Fuse.REPEAT_MS, 4000, 0);
        check(user[2] <= 60 && user[2] >= 50 && user[1] >= 40, String.format("USB 声卡，点了循环没人管：%d 秒后停，响了 %d 秒", user[2], user[1]));
        check(beep[2] <= 60 && beep[2] >= 55, String.format("很短的一声循环，停顿也算在里面，一样是一分钟停：%d 秒", beep[2]));
        int[] mine = loop(Fuse.CAR, 0, 4000, 800), tick = loop(Fuse.CAR, 0, 300, 800);
        check(mine[2] <= 30 && mine[2] >= 25 && tick[2] <= 30 && tick[2] >= 28, String.format("原车喇叭，点了循环没人管：%d 秒后停，很短的一声也是 %d 秒", mine[2], tick[2]));
        for (Fuse f : new Fuse[]{Fuse.CAR, u}) {
            rev = loop(f, Fuse.REVERSE_MS, 4000, 0);
            longer = loop(f, Fuse.REVERSE_MS, 20000, 0);
            belt = loop(f, Fuse.REPEAT_MS, 4000, 0);
            check(rev[2] <= 90 && rev[2] >= 75 && rev[1] <= 45 && rev[3] <= 30, String.format("倒车信号卡住：%d 秒后停，一共只响 %d 秒，最多记到 %d 秒", rev[2], rev[1], rev[3]));
            check(longer[2] <= 90 && longer[1] <= 45 && longer[3] <= 30, String.format("倒车音挑了一首歌，信号卡住：%d 秒后停，一共响 %d 秒", longer[2], longer[1]));
            check(belt[2] <= 20 && belt[1] <= 20, String.format("安全带一直没系：%d 秒后停，响了 %d 秒", belt[2], belt[1]));
            for (int ms : new int[]{350, 3500, 4000, 11170, 16000, 20000}) {
                int[] lamp = loop(f, Fuse.BLINK_MS, ms, 0);
                check(lamp[2] <= 180 && lamp[2] >= 115 && lamp[3] <= (f == u ? 32 : 30) && lamp[4] == 0, String.format("双闪、转向灯一直亮着，一遍 %.1f 秒：%d 秒后停，放了 %d 遍，一共响 %d 秒，最多记到 %d 秒", ms / 1000.0, lamp[2], lamp[0], lamp[1], lamp[3]));
            }
        }
        check(u.gap(Fuse.REVERSE_MS, 8000, 9000, 4000, 0) == 0, "平常倒车，一遍接一遍不打折");
        for (int ms : new int[]{3500, 11170, 20000}) {
            u.reset();
            long at = 1000000, rang = 0, hottest = 0;
            for (int n = 0; n < 60; n++) {
                u.ring(ms, at);
                at += ms;
                rang += ms;
                hottest = Math.max(hottest, u.heat(at));
                at += Fuse.sceneGap(rang, ms, 0);
            }
            check(hottest < Fuse.FULL_MS + ms && Fuse.sceneGap(rang, ms, 0) == 2 * ms,
                    "连放 60 遍，持续放慢后不积热，单遍 " + ms + "ms，最多记到 " + hottest + "ms");
        }
        check(Fuse.sceneGap(11170, 11170, 0) == 0, "上传的 11.17 秒双闪音，第二遍不用等");
        for (Fuse f : new Fuse[]{Fuse.CAR, u}) for (int batch : new int[]{1, 2, 4, 8}) {
            f.reset();
            Fuse.Stream sound = new Fuse.Stream(f);
            int at = 0;
            while (at < 120000 && f.fullOpen(at).isEmpty()) {
                for (int i = 0; i < batch; i++) sound.ring(5, at);
                at += 5 * batch;
            }
            check(at == (f == u ? 60200 : 30200), "声浪一次写 " + batch + " 块，连续响 " + at / 1000 + " 秒就停");
        }
        u.reset();
        Fuse.Stream a = new Fuse.Stream(u), b = new Fuse.Stream(u);
        a.ring(5, 0);
        a.ring(5, 0);
        b.ring(10, 0);
        check(u.heat(10) == 10 && u.heat(30) == 0, "同一路按队列算，不同路重叠只算一遍，停下后正常降温");
        a.ring(5, 100);
        check(u.heat(105) == 5, "声卡写入中断后从当前时间起算");
        musicLimit();
        Fuse.CAR.reset();
        u.reset();
    }

    /** 原车喇叭的两道上限：连续 30 秒、10 分钟内累计 3 分钟；设置里能改 */
    static void limits() {
        final Fuse f = Fuse.CAR;
        final String where = "。上限可在车机「设置 → 车外喇叭」调整";
        check(f.most() == 30000 && f.sum() == 180000, "原车喇叭默认连续响 30 秒，10 分钟内累计响 3 分钟");
        long t = 1000000;
        f.ring(600000, t);
        check(f.full(t + 30000).isEmpty() && f.full(t + 30200).equals("车外喇叭已连续响 30 秒，自动停止" + where), "连续响满 30 秒就停：" + f.full(t + 30200));
        check(!f.blocked(t + 32900) && f.blocked(t + 33000), "上面的没停住，最底下一层过 3 秒再拦一次");
        f.reset();
        f.ring(600000, t);
        f.quiet(t += 30200);
        /* 时间只往前走，要按先后来问 */
        String clip = f.refuse(4000, t), song = f.refuse(600000, t), mic = f.refuseOpen(t);
        check(clip.equals("车外喇叭连续响太久，请 9 秒后再放") && f.refuse(4000, t + 8300).length() > 0 && f.refuse(4000, t + 8400).isEmpty(), "停了以后，4 秒长的歇 9 秒就能放：" + clip);
        check(song.equals("车外喇叭连续响太久，请 41 秒后再放") && f.refuse(600000, t + 40000).length() > 0 && f.refuse(600000, t + 40400).isEmpty(), "比上限还长的一段，歇到放得下三分之二就让放：" + song);
        f.reset();
        f.ring(600000, t -= 30200);
        f.quiet(t += 30200);
        check(f.restOpen(t) == 30400 && mic.equals("车外喇叭连续响太久，请 31 秒后再放") && f.refuseOpen(t + 30300).length() > 0 && f.refuseOpen(t + 30400).isEmpty(), "一直开着的麦克风、声浪，歇 30 秒才能再开：" + mic);

        /* 每分钟响 20 秒：连续的没超，累计到 3 分钟不让放，等最早的那段过了 10 分钟 */
        f.reset();
        t = 1000000;
        long first = t;
        int n = 0;
        while (f.refuse(20000, t).isEmpty() && n < 50) { f.ring(20000, t); t += 60000; n++; }
        check(n == 9 && t == first + 540000, "每分钟响 20 秒，响了 " + n + " 次就不让放了");
        clip = f.refuse(20000, t);
        mic = f.refuseOpen(t);
        check(clip.equals("车外喇叭 10 分钟内最多响 3 分钟，请 80 秒后再放") && mic.equals("车外喇叭 10 分钟内最多响 3 分钟，请 4 分钟后再放"), "说清楚要等多久：" + clip + "；一直开着的，要多腾出一分钟才让开：" + mic);
        check(f.refuse(5000, t + 64900).length() > 0 && f.refuse(5000, t + 65000).isEmpty() && f.refuse(20000, t + 65000).length() > 0, "最早的那段慢慢过了 10 分钟，先放得下短的");
        check(f.refuse(20000, t + 79900).length() > 0 && f.refuse(20000, t + 80000).isEmpty(), "再等一会儿，长的也放得下");
        f.ring(60000, t += 80000);
        check(f.full(t + 20100).isEmpty() && f.full(t + 20200).equals("车外喇叭 10 分钟内已响 3 分钟，自动停止" + where), "放到一半累计满了也停：" + f.full(t + 20200));
        f.reset();

        /* 改上限，正在响的马上照新的来 */
        t = 1000000;
        f.ring(600000, t);
        f.limit(120000, 0);
        check(f.full(t + 119000).isEmpty() && f.full(t + 120200).contains("已连续响 2 分钟"), "连续的改成 2 分钟、累计不限：" + f.full(t + 120200));
        f.reset();
        for (int i = 0; i < 100; i++) f.ring(20000, t + i * 60000);
        check(f.refuse(20000, t + 100 * 60000).isEmpty() && f.total(t + 100 * 60000) == 200000, "累计不限：一直隔一会儿响一下，不拦");
        f.limit(300000, 180000);
        f.reset();
        f.ring(600000, t);
        check(f.full(t + 180200).contains("10 分钟内已响 3 分钟"), "连续的比累计的大，累计先到：" + f.full(t + 180200));
        f.limit(Fuse.MOST_MS, Fuse.SUM_MS);
        check(f.full(t + 180200).contains("已连续响 30 秒"), "改回默认，正在响的马上停");
        f.reset();

        check(f.looped().equals("已循环 30 秒，自动停止" + where), f.looped());
        check(Fuse.USB.hint().isEmpty() && Fuse.USB.looped().equals("已循环 1 分钟，自动停止"), "USB 声卡的上限不能改，不提设置：" + Fuse.USB.looped());
        Fuse.USB.reset();
        Fuse.USB.ring(600000, t);
        String usb = Fuse.USB.full(t + 90200);
        check(usb.equals("车外喇叭连续响太久，自动停止") && Fuse.told(usb) && !Fuse.told("录满 1 分钟，已自动停止") && !Fuse.told("车外喇叭被占用，请稍后再试"), usb);
        Fuse.USB.reset();
        check(Fuse.span(30000).equals("30 秒") && Fuse.span(90000).equals("90 秒") && Fuse.span(180000).equals("3 分钟") && Fuse.span(1250).equals("2 秒"), "时长写法");
    }

    /** 各种声音乱放一小时：不管怎么放，连着不超过 30 秒，任意 10 分钟里不超过 3 分钟 */
    static void twoLimits() {
        final Fuse f = Fuse.CAR;
        final int[] clips = {500, 1000, 3000, 8000, 15000, 25000, 45000, 120000};
        long worstRun = 0, worstSum = 0, least = Long.MAX_VALUE, hottest = 0;
        int refused = 0;
        for (int seed = 1; seed <= 20; seed++) {
            f.reset();
            Random r = new Random(seed);
            List<long[]> rang = new ArrayList<>();
            long t = 1000000, end = t + 3600000, all = 0;
            while (t < end) {
                boolean open = r.nextInt(4) == 0;
                int ms = open ? 600000 : clips[r.nextInt(clips.length)];
                if ((open ? f.refuseOpen(t) : f.refuse(ms, t)).length() > 0) { refused++; t += 500 + r.nextInt(3000); continue; }
                long from = t;
                f.ring(ms, t);
                int mine = open ? 2000 + r.nextInt(60000) : ms;          // 开着就不管的，人过一阵才关
                while (t < from + mine && f.full(t).isEmpty()) t += 20;
                f.quiet(t);
                hottest = Math.max(hottest, f.heat(t));
                long[] x = rang.isEmpty() ? null : rang.get(rang.size() - 1);
                if (x != null && x[1] == from) x[1] = t; else rang.add(new long[]{from, t});
                all += t - from;
                t += r.nextInt(3) == 0 ? 0 : r.nextInt(r.nextInt(5) == 0 ? 150000 : 8000);
            }
            for (long[] x : rang) worstRun = Math.max(worstRun, x[1] - x[0]);
            for (long[] x : rang) {          // 最满的 10 分钟，一定从某一段的结尾往回数
                long s = 0;
                for (long[] y : rang) s += Math.max(0, Math.min(y[1], x[1]) - Math.max(y[0], x[1] - Fuse.WITHIN_MS));
                worstSum = Math.max(worstSum, s);
            }
            least = Math.min(least, all);
        }
        check(worstRun <= 30300 && hottest <= 30300, "乱放 20 个小时，连着响最久 " + worstRun + "ms");
        check(worstSum <= 180300 && refused > 100, "任意 10 分钟里最多响 " + worstSum + "ms");
        check(least > 600000, "歇够了照样能放：一小时里至少响了 " + least / 1000 + " 秒");
        f.reset();
    }

    static void musicLimit() {
        MusicLimit clock = new MusicLimit();
        long t = 1000000, minute = 60000;
        check(clock.rest(t) == 0 && clock.start(t) == 30 * minute, "第一次外放可以放半小时");
        clock.stop(t + 20 * minute);
        check(clock.start(t + 20 * minute) == 10 * minute, "手动切歌不重置半小时上限");
        clock.stop(t + 25 * minute);
        check(clock.start(t + 26 * minute) == 4 * minute, "换声卡或短暂停顿仍从第一次外放算起");
        t += 30 * minute;
        clock.stop(t);
        check(clock.rest(t) == 120000 && clock.rest(t + 500) == 119500, "到点自动停，同一声卡立即续播也要等");
        clock.stop(t + 10000);
        check(clock.rest(t + 119999) == 1 && clock.rest(t + 120000) == 0, "再点播放或切到车内不延长冷却，满两分钟即可继续");
        t += 120000;
        check(clock.start(t) == 30 * minute, "歇够两分钟后重新计时");
        clock.stop(t + 10 * minute);
        check(clock.start(t + 12 * minute) == 30 * minute, "没放满半小时就暂停，歇够两分钟同样重新计时");
        t += 42 * minute;
        clock.stop(t - 50);
        check(clock.rest(t - 50) == 0 && clock.rest(t + 50) == 119900, "切歌加载期间到点，出声前要再检查，冷却从停下算");
    }

    /** @return {放了几遍, 一共响了几秒, 几秒后停, 最多记到几秒, 放到一半被掐了几遍} */
    private static int[] loop(Fuse f, int most, int dur, int gap) {
        f.reset();
        long t = 5000000, first = t, rang = 0, top = 0;
        int cut = 0;
        for (int n = 1; ; n++) {
            long wait = f.rest(dur, t);          // 等的条件还在的，歇够了再放，见 ExtPlayer.room
            if (wait > 0 && most > 0) t += wait;
            f.ring(dur, t);
            if (!f.full(t + dur).isEmpty()) cut++;
            t += dur;
            rang += dur;
            top = Math.max(top, f.heat(t));
            long g = f.gap(most, rang, t - first, dur, gap);
            if (g < 0) { f.reset(); return new int[]{n, (int) (rang / 1000), (int) ((t - first) / 1000), (int) (top / 1000), cut}; }
            t += g;
        }
    }

    /** 一场麦克风：每 0.2 秒看一次，每 960 毫秒听完一片。@return {为什么关, 开了多久} */
    private static final class Mike {
        final AutoOff o;
        final boolean live;
        /** 说到什么时候、键报到什么时候、歌放到什么时候（按下以后多少毫秒） */
        long talk, beat, song;
        /** 说一阵停一阵：停多久。0 = 不停 */
        int breath;
        /** 从哪个喇叭响 */
        Fuse fuse = Fuse.CAR;
        Mike(int kind, boolean live, boolean key, boolean sure) { this.live = live; o = new AutoOff(kind, !live, key, sure, 777000); }
        long[] run(long most) {
            fuse.reset();
            for (long ms = 0; ms <= most; ms += 40) {
                long now = 777000 + ms;
                boolean on = ms < talk && (breath == 0 || ms % 5000 < 5000 - breath), sing = ms < song;
                if (ms >= 500 && ms < beat) o.beat(now);
                if (live && !sing && on) fuse.ring(40, now);
                String full = ms % 200 == 0 || ms % 960 == 0 ? fuse.fullOpen(now) : "";
                if (on && ms % 960 == 0) o.loud(now);
                int w = ms % 960 == 0 ? o.look(now, true, sing, full) : ms % 200 == 0 ? o.look(now, false, sing, full) : 0;
                if (w != 0) return new long[]{w, ms};
            }
            return new long[]{0, most};
        }
    }

    private static void ends(Mike m, long most, int why, long from, long to, String what) {
        long[] r = m.run(most);
        check(r[0] == why && r[1] >= from && r[1] <= to, String.format("%s（%s，%.1f 秒）", what, r[0] == 0 ? "没关" : AutoOff.NAMES[(int) r[0]], r[1] / 1000.0));
    }

    static void autoOff() {
        System.out.println("---- 麦克风没人来关 ----");
        final long FOREVER = 7200000;
        Mike m = new Mike(AutoOff.HOLD, false, false, false);
        m.talk = 30000; m.breath = 3000;
        ends(m, 30000, AutoOff.NO, 30000, 30000, "按住说半分钟，中间停顿 3 秒，不会误关");
        for (boolean live : new boolean[]{false, true}) {
            String w = live ? "边说边播" : "松手才播";
            m = new Mike(AutoOff.HOLD, live, false, false);
            m.talk = FOREVER;
            ends(m, FOREVER, live ? AutoOff.HOT : AutoOff.LONG, live ? 30000 : 60000, live ? 30600 : 60200, "屏幕上按住的，松手丢了，" + w);
            m = new Mike(AutoOff.LATCH, live, false, false);
            m.talk = 8000;
            ends(m, FOREVER, AutoOff.IDLE, 32000, 34500, "点开以后忘了，" + w);
            m = new Mike(AutoOff.LATCH, live, false, false);
            m.talk = FOREVER;
            ends(m, FOREVER, live ? AutoOff.HOT : AutoOff.LONG, live ? 30000 : 60000, live ? 31000 : 61000, "点开以后车里一直有声音（广播、聊天），" + w);
        }
        m = new Mike(AutoOff.LATCH, true, false, false);
        m.talk = FOREVER; m.fuse = Fuse.USB;
        ends(m, FOREVER, AutoOff.HOT, 60000, 61000, "接了 USB 声卡，点开以后车里一直有声音，一分钟关");
        m = new Mike(AutoOff.LATCH, true, false, false);
        m.talk = FOREVER; m.breath = 4000;
        ends(m, FOREVER, AutoOff.LONG, 600000, 600200, "点开着说说停停，喇叭歇得过来，最多 10 分钟");
        m = new Mike(AutoOff.LATCH, true, false, false);
        m.talk = FOREVER; m.breath = 3400;
        ends(m, FOREVER, AutoOff.HOT, 540000, 580000, "点开着说说停停，加起来响满 3 分钟就关");
        check(m.o.say(AutoOff.HOT, false).equals("车外喇叭 10 分钟内已响 3 分钟，麦克风已关闭。上限可在车机「设置 → 车外喇叭」调整"), m.o.say(AutoOff.HOT, false));

        /* 方向盘键：按着时每 80 毫秒报一次 */
        m = new Mike(AutoOff.HOLD, false, true, true);
        m.talk = 40000; m.breath = 4000; m.beat = 40000;
        ends(m, 40000, AutoOff.NO, 40000, 40000, "方向盘键一直按着，中间停顿 4 秒，不会误关");
        m = new Mike(AutoOff.HOLD, true, true, true);
        m.talk = 3000; m.beat = 3100;
        ends(m, FOREVER, AutoOff.PAUSE, 4300, 5900, "松手没收到，不说了就关");
        m = new Mike(AutoOff.HOLD, true, true, true);
        m.talk = FOREVER; m.beat = 3100;
        ends(m, FOREVER, AutoOff.LOST, 11000, 11400, "松手没收到，车里还一直有声音");
        m = new Mike(AutoOff.HOLD, false, true, false);
        m.talk = 5000;
        ends(m, FOREVER, AutoOff.PAUSE, 6500, 7800, "从来不报「还按着」、松手也收不到的车，说完 1.6 秒就关");
        m = new Mike(AutoOff.HOLD, false, true, true);
        m.talk = 5000;
        ends(m, FOREVER, AutoOff.PAUSE, 10900, 12500, "不报「还按着」、但松手收得到的车，多等几秒才关");
        m = new Mike(AutoOff.HOLD, false, false, false);
        m.talk = 5000;
        ends(m, 20000, AutoOff.NO, 20000, 20000, "屏幕上按住的，停着不说也不会关，等松手");

        m = new Mike(AutoOff.SING, true, false, false);
        m.talk = FOREVER; m.song = 200000;
        ends(m, FOREVER, AutoOff.NOSONG, 205000, 205400, "跟着唱的歌停了");
        m = new Mike(AutoOff.SING, true, false, false);
        m.talk = m.song = FOREVER;
        ends(m, FOREVER, AutoOff.LONG, 1800000, 1800200, "一直跟着唱，最多半小时");
        m = new Mike(AutoOff.SING, true, false, false);
        m.talk = FOREVER;
        ends(m, FOREVER, AutoOff.HOT, 30000, 31000, "没在放歌就点了唱歌，和开着麦说一样，响满就关");
        Fuse.CAR.reset();
        Fuse.USB.reset();

        AutoOff o = new AutoOff(AutoOff.HOLD, true, false, false, 0);
        o.kind = AutoOff.LATCH;
        check(o.look(26000, true, false, "") == AutoOff.IDLE, "按住很快松开，变成一直开着，也会因为没人说话关掉");
        check(AutoOff.plays(AutoOff.NO) && AutoOff.plays(AutoOff.PAUSE) && AutoOff.plays(AutoOff.LOST)
                && !AutoOff.plays(AutoOff.IDLE) && !AutoOff.plays(AutoOff.LONG) && !AutoOff.plays(AutoOff.HOT), "没松手、自己停下来的，录到的不会自己播出去");
        check(o.say(AutoOff.LONG, true).equals("录满 1 分钟，已自动停止。录音未播放，已存到「最近说过的」") && o.say(AutoOff.IDLE, false).equals("长时间没人说话，麦克风已关闭")
                && o.say(AutoOff.PAUSE, true).isEmpty(), "关掉时说清楚为什么、刚才说的在哪");
        AutoOff l = new AutoOff(AutoOff.LATCH, false, false, false, 0);
        Fuse.CAR.ring(600000, 1000000);
        check(l.look(1000, false, true, Fuse.CAR.full(1040000)) == AutoOff.NO && l.look(1000, false, false, Fuse.CAR.full(1040000)) == AutoOff.HOT, "叠在歌上唱的，跟着歌走");
        check(l.say(AutoOff.LONG, false).equals("麦克风已打开 10 分钟，自动关闭") && l.say(AutoOff.HOT, false).equals("车外喇叭已连续响 30 秒，麦克风已关闭。上限可在车机「设置 → 车外喇叭」调整") && Fuse.told(l.say(AutoOff.HOT, false)), l.say(AutoOff.HOT, false));
        Fuse.CAR.reset();
        for (int i = 1; i < AutoOff.NAMES.length; i++) check(AutoOff.NAMES[i].length() > 0, "运行记录里写得出原因：" + AutoOff.NAMES[i]);
    }

    static void often() {
        System.out.println("---- 场景音响得太勤 ----");
        Often o = new Often();
        int n = 0;
        for (int i = 0; i < 12; i++) if (o.ring("reverse", i * 8000).isEmpty()) n++;
        check(n == 12, "来回倒车十几把，每次都响");
        for (int gap : new int[]{3500, 20000}) {
            o = new Often();
            int rang = 0, told = 0;
            String said = "";
            for (long t = 0; t < 86400000; t += gap) { String r = o.ring("lock", t); if (r.isEmpty()) rang++; if (r.length() > 1) { told++; said += r.replaceAll(".*暂停 ", "") + "，"; } }
            check(rang <= 90 && told <= 7, String.format("锁车信号每 %.1f 秒跳一次，跳了一整天：只响 %d 次（不拦要响 %d 次），提醒 %d 次，歇 %s", gap / 1000.0, rang, 86400000 / gap, told, said));
        }
        o = new Often();
        for (int i = 0; i <= Often.BUSY; i++) o.ring("left", i * 1000);
        check(o.ring("left", 22000).equals("-") && o.ring("right", 22000).isEmpty(), "停的只是这一个场景，别的照响");
        o.clear("left");
        check(o.ring("left", 23000).isEmpty(), "重新打开这个场景，马上又能响");
        o = new Often();
        for (int i = 0; i <= Often.BUSY; i++) o.ring("left", i * 1000);
        check(o.ring("left", 20000 + 599999).equals("-") && o.ring("left", 20000 + 600000).isEmpty(), "停 10 分钟，到点自己恢复");
        /* 几个场景轮着来，哪一个都没到次数 */
        o = new Often();
        long sum = 0;
        String said = "";
        for (long t = 0; t < 3600000; t += 15000) {
            String r = o.ring(new String[]{"lock", "unlock", "door", "start", "off", "charge"}[(int) (t / 15000 % 6)], t);
            if (r.isEmpty()) { o.loud(12000, t); sum += 12000; } else if (r.length() > 1) said += r;
        }
        check(sum <= 6 * 190000 && said.contains("10 分钟内共响了 3 分钟"), "几个场景轮着响，加起来 10 分钟最多 3 分钟：一小时响了 " + sum / 1000 + " 秒（不拦是 2880 秒）");
        o = new Often();
        o.most = 300000;
        for (int i = 0; i < 20; i++) o.loud(20000, i * 20000);
        String five = o.ring("lock", 400000);
        o.most = 0;
        check(five.equals("所有场景音 10 分钟内共响了 5 分钟") && o.ring("lock", 400000).isEmpty(), "累计上限在设置里改了，这里跟着变；不限就不拦：" + five);
    }

    /** 这时候再问一次：持续响的还要不要继续。手里的样子是半秒前的 */
    static boolean holds(SceneLogic l, String key) { return l.holds(key, seenAt(l) + 500); }
    static long seenAt(SceneLogic l) {
        try {
            java.lang.reflect.Field f = SceneLogic.class.getDeclaredField("prev");
            f.setAccessible(true);
            return ((SceneLogic.Snap) f.get(l)).now;
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }

    /** 实车上有人反馈「自己不停地响」：条件没了、信号卡住了、没人来看车的样子了，都得停 */
    static void stuck() {
        System.out.println("== 场景音不会没完没了");
        SceneLogic l = new SceneLogic();
        SceneLogic.Snap a = snap(0, "", 10, 4, true), b = snap(1, "", 10, 4, true);
        a.turn = 0; b.turn = 2;
        play(l, a, b);
        check(l.holds("left", b.now + 1500) && !l.holds("left", b.now + 6000), "转向灯开着就接着响；软件里看车的那一头卡住了，几秒后就停，不会照着旧样子一直响");
        SceneLogic l2 = new SceneLogic();
        SceneLogic.Snap la = snap(0, "", 0, -1, true), lb = snap(1, "", 0, -1, true), lc = snap(2, "", 0, 1, true), ld = snap(3, "", 0, 1, true);
        la.locked = lb.locked = Boolean.TRUE; la.guard = lb.guard = Boolean.TRUE; la.turn = 0; lb.turn = 1;
        lc.turn = 0; ld.turn = 2;
        SceneLogic l3 = new SceneLogic(); l3.powerSure = true;
        SceneLogic l4 = new SceneLogic(); l4.powerSure = true;
        SceneLogic.Snap le = snap(4, "D", 20, 4, true), lf = snap(5, "D", 20, 4, true);
        le.locked = lf.locked = Boolean.TRUE; le.guard = lf.guard = Boolean.FALSE; le.turn = 0; lf.turn = 2;
        String r1 = play(l2, la, lb), r2 = play(l3, lc, ld), r3 = play(l4, le, lf);
        check(!r1.contains("right") && !r1.contains("left") && !r2.contains("left") && !r2.contains("right") && r3.contains("left@5"), "防盗设防或明确已断电时，解/锁车闪灯残影不误响转向（R1231-ZGC6），行车自动落锁后低速打转向灯仍正常响：" + r1 + " / " + r2 + " / " + r3);

        /* 打着左转灯就熄火，灭的那一行再也没来 */
        CarLog c = new CarLog(CAR);
        String R = "[signalAdapter][75]R_PBOX1_RTurnLmpSts_R_PBox value:", L = "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:";
        long t = 1000000;
        for (int i = 0; i < 5; i++) for (int on = 1; on >= 0; on--) c.line(raw("14:10:00.000", AVAS, L + on), t + i * 700 + (on == 1 ? 0 : 350));
        c.line(raw("14:10:00.000", AVAS, L + 1), t + 3500);
        check(c.turn(t + 3800) == 2 && c.turn(t + 5900) == 2 && c.turn(t + 6100) == 0 && !c.flashing(t + 6100), "闪着闪着没了下文（熄火、日志断了）：2.5 秒后就当灭了，不会一直算开着");
        c = new CarLog(CAR);
        c.line(raw("14:10:00.000", AVAS, L + 1), t);
        check(c.turn(t + 9000) == 2, "打着灯就一直报 1、从来不闪的车，照样认");
        /* 解锁时两边闪两下，紧接着又锁车：2026-12-28 实车日志里被当成了双闪 */
        c = new CarLog(CAR);
        boolean any = false;
        c.line(raw("14:51:32.000", AVAS, DOOR_LOCK + 1), t - 9000);
        for (long x = 0; x <= 8000; x += 10) {
            if (x == 0) c.line(raw("14:51:33.000", AVAS, DOOR_LOCK + 3), t);
            if (x == 1200) c.line(raw("14:51:34.200", AVAS, DOOR_LOCK + 1), t + x);
            boolean on = x % 700 < 350 && x < 1400 || x >= 1300 && x < 2300;
            if (x % 700 == 0 || x % 700 == 350 || x == 1300 || x == 2300) for (String k : new String[]{L, R}) c.line(raw("14:51:34.000", AVAS, k + (on ? 1 : 0)), t + x);
            any |= c.hazard(t + x);
        }
        check(!any, "解锁、锁车连着来，两边灯闪了好几下，不当成双闪");
        c = new CarLog(CAR);
        String hz = "";
        for (long x = 0; x < 12000; x += 350) {
            for (String k : new String[]{L, R}) c.line(raw("14:51:34.000", AVAS, k + (x % 700 == 0 ? 1 : 0)), t + x);
            if (x == 5250) c.line(raw("14:51:39.000", AVAS, DOOR_LOCK + 1), t + x);
            hz += c.hazard(t + x) ? "1" : "0";
        }
        check(hz.matches("0+1+"), "开着双闪锁车，双闪不会断一下又算一次：" + hz);

        /* 仪表刷新警告灯，车门那一位灭一下又亮：2026-12-27 实车日志里隔了 19 毫秒 */
        l = new SceneLogic();
        SceneLogic.Snap[] d = {snap(0, "", 0, 4, true), snap(5, "", 0, 4, true), snap(20, "", 0, 4, true), snap(20, "", 0, 4, true), snap(40, "", 0, 4, true), snap(50, "", 0, 4, true)};
        d[3].now += 19;
        for (int i = 0; i < d.length; i++) d[i].door = i != 0 && i != 2 && i != 4;
        String r = play(l, d);
        check(r.equals("door@5 door@50"), "车门开着，警告灯刷新一下不算又开了一次门：" + r);

        /* 自己选了一首歌当场景音 */
        byte[] song = tone(180000, 440, 20000, 24000), cut = Render.cut(song, 24000, Fuse.ONE_MS), small = tone(3000, 440, 20000, 24000);
        int end = 0, mid = 0;
        for (int i = cut.length - 200; i < cut.length; i += 2) end = Math.max(end, Math.abs((short) (cut[i] & 255 | cut[i + 1] << 8)));
        for (int i = cut.length / 2; i < cut.length / 2 + 2000; i += 2) mid = Math.max(mid, Math.abs((short) (cut[i] & 255 | cut[i + 1] << 8)));
        check(cut.length == 24000 * 2 * 20 && end < 400 && mid > 19000 && Render.cut(small, 24000, Fuse.ONE_MS) == small, "选了 3 分钟的歌，只传前 20 秒出去，收尾是渐渐小下去的；短的原样不动");
        Clip whole = new Clip(song, 24000, false), brief = new Clip(small, 24000, false);
        byte[] first = Render.first(whole, 10, 48000, Fuse.ONE_MS);
        end = 0;
        for (int i = first.length - 200; i < first.length; i += 2) end = Math.max(end, Math.abs((short) (first[i] & 255 | first[i + 1] << 8)));
        check(first.length == 48000 * 2 * 20 && end < 400 && whole.head(20200).ms() == 20200 && whole.head(20200) == whole.head(20200) && brief.head(20200) == brief,
                "只算要放的那一段，不把整首歌都算一遍（几分钟的要占两三百兆内存）：" + first.length + " 字节，收尾 " + end);
    }
    static byte[] tone(int ms, int hz, int amp, int rate) {
        byte[] b = new byte[rate / 1000 * ms * 2];
        for (int i = 0; i < b.length / 2; i++) { int v = (int) (amp * Math.sin(2 * Math.PI * hz * i / rate)); b[2 * i] = (byte) v; b[2 * i + 1] = (byte) (v >> 8); }
        return b;
    }

    // ---------------------------------------------------------------- 最近说过的：一句句分开

    static void said() {
        System.out.println("---- 边说边播时分句 ----");
        final int MS = Mic.RATE * 2 / 1000, PIECE = 100;
        final List<byte[]> got = new ArrayList<>();
        Spoken s = new Spoken(new Spoken.Ear() { @Override public void one(byte[] raw) { got.add(raw); } });
        class Say {
            byte no;
            /** 喂 ms 毫秒，每片填一个不一样的数，好认出是哪一片 */
            void go(int ms, boolean spoke, boolean whole) { for (int t = 0; t < ms; t += PIECE) { byte[] b = new byte[PIECE * MS]; Arrays.fill(b, ++no); s.feed(b, spoke, whole); } }
        }
        Say y = new Say();
        y.go(1000, false, true); s.cut();
        check(got.isEmpty(), "按住了没说话，不留");
        y.no = 0;
        y.go(500, false, true); y.go(1200, true, true); y.go(3000, false, true); y.go(800, true, true); s.cut();
        check(got.size() == 1 && got.get(0).length == (480 + 5000) * MS && got.get(0)[0] == 1, "按住说的，中间停三秒也算一句，从开口前半秒留起");
        got.clear();
        y.go(500, false, false); y.go(1500, true, false); y.go(1000, false, false); y.go(700, true, false); y.go(2500, false, false); y.go(900, true, false); y.go(600, false, false); s.cut();
        check(got.size() == 2 && got.get(0).length == (480 + 1500 + 1000 + 700 + 2000) * MS && got.get(1).length == (480 + 900 + 600) * MS, "一直开着的，停够两秒分成两句，关掉时把最后一句也留下");
        got.clear();
        s.cut();
        check(got.isEmpty(), "没说过话就关掉，不多出空的一句");
        s.feed(new byte[960 * MS], false, true); s.feed(new byte[960 * MS], false, true); s.feed(new byte[960 * MS], true, true); s.cut();
        check(got.size() == 1 && got.get(0).length == 1920 * MS, "一片将近一秒的，开口前留一片"); got.clear();
        y.go(70000, true, true); s.cut();
        check(got.size() == 1 && got.get(0).length == 60000 * MS, "一句最长留 60 秒");
    }

    static void packets() throws Exception {
        final List<byte[]> sent = new ArrayList<>();
        final List<Boolean> voiced = new ArrayList<>();
        LiveTalk.Packets p = new LiveTalk.Packets() {
            @Override void send(byte[] b, int hz, boolean v) { sent.add(b); voiced.add(v); }
        };
        // 重采样首包少 28 字节。一包跨两片，后一片仍要记为有声音。
        byte[] raw = new byte[480 * 16 * 3 + 70];
        new java.util.Random(1).nextBytes(raw);
        for (int i = 0; i < raw.length;) {
            int end = Math.min(raw.length, i + 96 * 16 - (i == 0 ? 28 : 0));
            p.put(Arrays.copyOfRange(raw, i, end), 8000, i <= 480 * 16 && end > 480 * 16);
            i = end;
        }
        p.flush();
        java.io.ByteArrayOutputStream joined = new java.io.ByteArrayOutputStream();
        for (byte[] b : sent) joined.write(b);
        check(sent.size() == 4 && joined.size() == 3 * 480 * 16 + 48 * 16
                && voiced.equals(Arrays.asList(true, true, false, false))
                && Arrays.equals(raw, Arrays.copyOf(joined.toByteArray(), raw.length)), "手机重采样零头跨片保留，只在句末补到 48ms，采样不丢不重");
        long launch = 0, gap = 0;
        int[] took = {268, 268, 321, 334, 315, 318};
        for (int i = 0; i < took.length; i++) {
            long ready = (i + 1L) * LiveTalk.VOICE_MS + took[i];
            long at = LiveTalk.nextLaunchTime(launch, LiveTalk.VOICE_MS, ready);
            if (i == 0) at = Math.max(1037, at + LiveTalk.CUSHION_MS);
            if (i > 0) gap += Math.abs(at - launch - LiveTalk.VOICE_MS);
            launch = at;
        }
        check(gap == 0, "回放实车首片和上传耗时，第三片不再多等，前六片没有排程空隙");
        Said a = new Said();
        byte[] one = new byte[96 * 16];
        a.put(one, true, 100);
        check(a.take(one.length, 160) != null && a.take(one.length, 256) == null, "首句仍按低延时启动");
        a.put(one, true, 320);
        a.put(one, true, 330);
        check(a.take(one.length, 380) == null && a.take(one.length, 470) != null && a.cuts() == 1, "Wi-Fi 成批到达，断过以后增加一小段缓冲");
        check(a.rest().length == one.length, "降级播放时能取回所有未播放的声音");
    }

    /** 声浪排队：一直响着，晚了要自己跳到最新的，跳的地方不能有「哒」一声 */
    static void latest() {
        System.out.println("---- 声浪排队 ----");
        final int B = QnxClient.BLOCK, MS = B / 16;
        /* 220 赫兹的正弦，第 k 块接着第 k-1 块 */
        class Tone { int i; byte[] next() { byte[] b = new byte[B]; for (int k = 0; k < B; k += 2, i++) { int v = (int) (12000 * Math.sin(2 * Math.PI * 220 * i / 8000)); b[k] = (byte) v; b[k + 1] = (byte) (v >> 8); } return b; } }
        Said s = new Said();
        Tone in = new Tone();
        long now = 1000;
        for (int i = 0; i < 21; i++, now += MS) s.latest(in.next(), now);
        check(s.ms() <= 2 * MS, "喇叭醒之前攒的不留着：还剩 " + s.ms() + "ms");
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int most = 0, holes = 0;
        for (int i = 0; i < 200; i++, now += MS) {
            s.latest(in.next(), now);
            if (i == 100) for (int k = 0; k < 6; k++) s.latest(in.next(), now);          // 车机卡了一下，一次来了一堆
            if (i > 105 || i < 100) most = Math.max(most, s.ms());
            byte[] b = s.take(B, now);
            if (b == null) holes++; else out.write(b, 0, b.length);
        }
        byte[] got = out.toByteArray();
        int jump = 0;
        for (int i = 2; i < got.length; i += 2) jump = Math.max(jump, Math.abs((got[i] & 0xff | got[i + 1] << 8) - (got[i - 2] & 0xff | got[i - 1] << 8)));
        check(most <= 4 * MS && holes == 0, "一直响着，最多晚 " + most + "ms，中间不断");
        check(jump < 2600, "跳到最新的时候没有「哒」一声（相邻两个采样最多差 " + jump + "，正常 2070）");
    }

    // ---------------------------------------------------------------- 连着响太久

    /** 按真的节奏每 250 毫秒问一次。@param plan 一段响、一段停，单位毫秒 @return 每次提醒是在第几毫秒 */
    static java.util.List<Integer> warned(int... plan) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        TooLong t = new TooLong();
        int at = 0, end = 0;
        for (int i = 0; i < plan.length; i++) for (end += plan[i]; at < end; at += 250) if (t.tick(i % 2 == 0, 5000000L + at)) out.add(at);
        return out;
    }

    static void tooLong() {
        System.out.println("---- 连着响太久 ----");
        check(warned(9900, 3000).isEmpty(), "不到 10 秒不提醒");
        check(warned(60000).equals(java.util.Arrays.asList(10000)), "响到 10 秒提醒，只提醒一次");
        check(warned(6000, 800, 6000, 800, 6000).equals(java.util.Arrays.asList(10000)), "一遍接一遍地循环，算连着");
        check(warned(8000, 2000, 8000, 2000, 8000).isEmpty(), "中间歇过就重新数");
        check(warned(12000, 3000, 12000).equals(java.util.Arrays.asList(10000, 25000)), "歇完又响太久，再提醒一次");
    }

    // ---------------------------------------------------------------- 换版本：跑哪一份，起不来怎么退

    static java.io.File box() throws Exception { return java.nio.file.Files.createTempDirectory("runs").toFile(); }

    static java.io.File apk(java.io.File d, int len) throws Exception {
        java.io.File f = java.io.File.createTempFile("get", ".apk", d);
        java.nio.file.Files.write(f.toPath(), new byte[len]);
        return f;
    }

    /** 每次都重新从文件里读，和真的一样：每一步都可能在另一次启动里 */
    static Runs at(java.io.File d) { return new Runs(new java.io.File(d, "run")); }

    static void runs() throws Exception {
        System.out.println("---- 换版本和退回 ----");
        final int A = 10600, B = 10700, C = 10800;
        String home = "/data/app/x-1/base.apk";

        java.io.File d = box();
        check(at(d).pick(A, home) == 0 && !new java.io.File(d, "run").exists(), "没换过：跑装着的，也不留文件");
        at(d).put(B, apk(d, 100), A);
        java.io.File b = at(d).apk(B);
        check(at(d).pick(A, home) == B && b.length() == 100 && !b.canWrite(), "放好新版，下次启动就跑它，文件改成只读");
        at(d).opened(B); at(d).shown(B); at(d).steady(B);
        for (int i = 0; i < 9; i++) at(d).opened(B);
        check(at(d).pick(A, home) == B, "站稳以后，打开多少次都算它好");
        at(d).crashed(B, "闪退", 90000, 1000000); at(d).crashed(B, "闪退", 90000, 1001000); at(d).crashed(B, "闪退", 90000, 1002000);
        check(at(d).pick(A, home) == B, "站稳以后用到一半闪退，不退");
        at(d).crashed(B, "闪退", 900, 2000000); at(d).crashed(B, "闪退", 900, 9000000); at(d).crashed(B, "闪退", 900, 9005000);
        check(at(d).pick(A, home) == B, "一启动就闪退，但不是连着三次，不退");
        at(d).crashed(B, "闪退", 900, 9010000);
        check(at(d).pick(A, home) == 0 && at(d).bad() == B && at(d).why().contains("闪退"), "连着三次一启动就闪退，退回装着的，记下是谁");

        d = box();
        at(d).put(B, apk(d, 100), A); at(d).pick(A, home); at(d).opened(B); at(d).shown(B); at(d).steady(B);
        at(d).put(C, apk(d, 200), B); at(d).tidy(A);
        check(at(d).pick(A, home) == C && at(d).apk(B).isFile(), "再换一版：前一份先留着");
        boolean back = at(d).crashed(C, "闪退", 300, 5000000);
        check(back && at(d).pick(A, home) == B && at(d).bad() == C, "刚换上就闪退，马上退回前一份，不是退到装着的");
        check(!at(d).crashed(B, "闪退", 300, 5001000) && at(d).pick(A, home) == B, "退回来以后偶尔闪退一次，不再退");
        at(d).tidy(A);
        check(!at(d).apk(C).exists() && at(d).apk(B).isFile(), "起不来的那份清掉");
        at(d).put(C, apk(d, 200), B);
        check(at(d).pick(A, home) == C && at(d).bad() == 0, "再试一次同一版，可以");
        at(d).opened(C); at(d).shown(C); at(d).steady(C); at(d).tidy(A);
        check(at(d).pick(A, home) == C && !at(d).apk(B).exists(), "站稳以后，前一份清掉");

        d = box();
        at(d).put(B, apk(d, 100), A);
        for (int i = 0; i < 3; i++) { check(at(d).pick(A, home) == B, "界面没出来，第 " + (i + 1) + " 次打开还给机会"); at(d).opened(B); }
        check(at(d).pick(A, home) == 0 && at(d).bad() == B, "打开三次界面都没出来，退回去");
        at(d).put(C, apk(d, 200), A);
        check(at(d).pick(A, home) == C && at(d).bad() == 0, "又换上更新的一版，以前那版没起来的事就不提了");
        at(d).crashed(C, "闪退", 300, 1000000); at(d).put(B, apk(d, 100), A); at(d).pick(A, home); at(d).crashed(B, "闪退", 300, 9000000);
        check(at(d).pick(A, home) == 0 && at(d).bad() == B, "新的撤掉、换回旧一点的，也没起来：记的是这一次的");

        d = box();
        at(d).put(B, apk(d, 100), A); at(d).pick(A, home);
        check(!at(d).crashed(B, "闪退", 3600000, 1000000) && at(d).pick(A, home) == B, "换上以后在后台好好跑了一个小时才闪退，不退");
        boolean idle = at(d).waiting(B);
        at(d).opened(B);
        boolean open = at(d).waiting(B);
        at(d).shown(B);
        check(!idle && open && !at(d).waiting(B), "知道界面是还没画出来，还是已经好了");

        d = box();
        at(d).put(B, apk(d, 100), A);
        for (int i = 0; i < 6; i++) { at(d).pick(A, home); at(d).opened(B); at(d).shown(B); }
        check(at(d).pick(A, home) == B, "界面每次都出来了，只是没待够 20 秒，不退");

        /* 座舱在另外几个进程里，只看主进程留的这一句：新版放好了、主进程还没重启时，它不能先换过去 */
        d = box();
        at(d).on(0);
        boolean none = !new java.io.File(d, "run").exists() && at(d).on() == 0;
        at(d).put(B, apk(d, 100), A);
        int early = at(d).on();
        at(d).on(B);
        at(d).put(C, apk(d, 200), B);
        check(none && early == 0 && at(d).on() == B, "座舱的进程跟着主进程跑同一版；没换过版本的不留文件");
        at(d).on(0);
        check(at(d).on() == 0, "主进程退回装着的那一版，座舱也跟着退");

        d = box();
        at(d).put(B, apk(d, 100), A);
        java.nio.file.Files.write(d.toPath().resolve("half"), new byte[60]);
        at(d).apk(B).setWritable(true);
        java.nio.file.Files.write(at(d).apk(B).toPath(), new byte[60]);
        check(at(d).pick(A, home) == 0 && at(d).bad() == B, "新版的文件短了一截，不跑");
        at(d).put(B, apk(d, 100), A); at(d).apk(B).setWritable(true); at(d).apk(B).delete();
        check(at(d).pick(A, home) == 0, "新版的文件没了，不跑");

        d = box();
        at(d).put(B, apk(d, 100), A); at(d).pick(A, home); at(d).opened(B); at(d).shown(B); at(d).steady(B);
        check(at(d).pick(A, "/data/app/x-2/base.apk") == 0 && at(d).now() == 0, "又装了一次同一个安装包：以装的为准");
        at(d).tidy(A);
        check(!at(d).apk(B).exists(), "装过以后，换来的那份清掉");
        at(d).put(B, apk(d, 100), A);
        check(at(d).pick(A, "/data/app/x-2/base.apk") == B, "装过以后，还能再换");

        d = box();
        at(d).put(B, apk(d, 100), A); at(d).pick(A, home); at(d).crashed(B, "闪退", 1, 1);
        at(d).pick(A, "/data/app/x-2/base.apk");
        at(d).put(C, apk(d, 100), A);
        check(at(d).pick(A, "/data/app/x-2/base.apk") == C, "退回来以后又装过，再换新版，不会被当成「又装了一次」");

        d = box();
        at(d).put(B, apk(d, 100), A); at(d).pick(A, home);
        check(at(d).pick(C, home) == 0, "装着的已经更新：跑装着的");
        at(d).tidy(C);
        check(!at(d).apk(B).exists() && at(d).now() == 0, "旧的清掉");

        d = box();
        at(d).put(B, apk(d, 100), A); at(d).put(C, apk(d, 200), A);
        at(d).pick(A, home); at(d).crashed(C, "闪退", 1, 1);
        check(at(d).pick(A, home) == 0, "放好了还没重启，又来了更新的：不行时退回真正跑过的那份");
        at(d).crashed(B, "闪退", 1, 1);
        check(at(d).bad() == C, "旧的那份闪退，不记到别人头上");

        d = box();
        at(d).put(B, apk(d, 100), A);
        java.nio.file.Files.write(d.toPath().resolve("run/state"), new byte[]{'n', 'o', 'w', '=', '\\', 'u', '1'});
        check(at(d).pick(A, home) == 0, "记录写坏了：跑装着的");
        at(d).put(B, apk(d, 100), A);
        check(at(d).pick(A, home) == B, "写坏以后还能再换");

        java.io.File o = new java.io.File(d, "run/oat/arm64");
        o.mkdirs();
        for (String n : new String[]{"10700.vdex", "10700.odex", "10650.vdex"}) new java.io.File(o, n).createNewFile();
        at(d).put(C, apk(d, 100), A); at(d).tidy(A);
        check(o.list().length == 1, "系统给它编译好的那几份也跟着清掉");
    }

    // ---------------------------------------------------------------- 手机和车机之间的连接

    /** 一头：认识谁、看到的数字、怎么回答 */
    static class Side implements Pair.Book {
        final Map<String, byte[]> keys = new HashMap<String, byte[]>();
        final int answer;
        final long think;
        volatile String code = "", error = "";
        volatile Pair.Peer peer;
        volatile Wire wire;
        private long asked;
        Side(int answer, long think) { this.answer = answer; this.think = think; }
        @Override public byte[] token(String id) { return keys.get(id); }
        @Override public int show(String id, String name, String c) {
            if (code.length() == 0) { code = c; asked = System.currentTimeMillis(); }
            return System.currentTimeMillis() - asked < think ? 0 : answer;
        }
    }

    interface Tap { void run(java.net.Socket phone, java.net.Socket car) throws Exception; }

    /** 两头各跑一个线程认人，等两边都有结果。tap 不为空 = 中间插一个人 */
    static void meet(final Side car, final Side phone, final Tap tap) throws Exception {
        final java.net.InetAddress lo = java.net.InetAddress.getLoopbackAddress();
        final java.net.ServerSocket ss = new java.net.ServerSocket(0, 5, lo);
        java.net.ServerSocket mid = ss;
        if (tap != null) {
            final java.net.ServerSocket m = mid = new java.net.ServerSocket(0, 5, lo);
            new Thread() { public void run() { try { tap.run(m.accept(), new java.net.Socket(lo, ss.getLocalPort())); } catch (Exception ignore) { } } }.start();
        }
        final int port = mid.getLocalPort();
        car.code = phone.code = car.error = phone.error = "";
        car.peer = phone.peer = null;
        Thread c = new Thread() { public void run() {
            try { car.wire = new Wire(ss.accept()); car.peer = Pair.car(car.wire, "car1", "坦克 400", car); if (car.peer.fresh) car.keys.put(car.peer.id, car.peer.token); }
            catch (Exception e) { car.error = String.valueOf(e.getMessage()); car.wire.close(); }
        } };
        Thread h = new Thread() { public void run() {
            try { phone.wire = new Wire(new java.net.Socket(lo, port)); phone.peer = Pair.phone(phone.wire, "ph1", "小米 14", phone); if (phone.peer.fresh) phone.keys.put(phone.peer.id, phone.peer.token); }
            catch (Exception e) { phone.error = String.valueOf(e.getMessage()); phone.wire.close(); }
        } };
        c.start(); h.start();
        c.join(15000); h.join(15000);
        ss.close();
    }

    static List<Lan.Nic> nics(String... a) { List<Lan.Nic> l = new ArrayList<Lan.Nic>(); for (String s : a) l.add(new Lan.Nic(s.substring(0, s.indexOf('=')), s.substring(s.indexOf('=') + 1))); return l; }

    static void link() throws Exception {
        System.out.println("== 二维码写哪个地址");
        /* 实车上的那一串（2026-12-27）：只有 192.168.143.166 是手机连得上的，以前写成了头一个 */
        String[] real = {"a=172.16.11.99", "b=192.168.143.166", "c=172.16.13.99", "d=172.16.12.99", "e=172.16.3.99", "f=172.16.4.99", "g=172.16.2.99"};
        check(Lan.order(nics(real), "", "").get(0).equals("192.168.143.166") && Lan.order(nics(real), "", "").size() == 7, "实车上的七个地址，挑中手机连得上的那个，别的留着换");
        real[0] = "wlan0=172.16.11.99";
        check(Lan.order(nics(real), "", "").get(0).equals("192.168.143.166"), "车里自己用的那一串，网卡名字像 Wi-Fi 也不挑");
        check(Lan.order(nics("eth0=192.168.1.5", "wlan1=192.168.43.1"), "", "").get(0).equals("192.168.43.1"), "平常的车机：先挑热点、Wi-Fi 的");
        check(Lan.order(nics("wlan0=192.168.1.5", "ap0=192.168.43.1"), "192.168.1.5", "192.168.43.1").get(0).equals("192.168.1.5"), "手机正连着：就用它连进来的那个");
        check(Lan.order(nics("wlan0=192.168.1.5", "ap0=192.168.43.7"), "", "192.168.43.1").get(0).equals("192.168.43.7"), "没连着：用上次那个网段的，热点换了尾数也认得");
        check(Lan.order(nics("wlan0=172.20.10.3"), "", "").get(0).equals("172.20.10.3") && Lan.order(nics(), "", "").isEmpty(), "只有一个就用它，一个都没有就不写");
        System.out.println("== 手机连接");
        Side car = new Side(1, 600), phone = new Side(0, 0);
        meet(car, phone, null);
        check(car.peer != null && phone.peer != null && car.code.length() == 4 && car.code.equals(phone.code), "第一次配对：两边数字一样 " + car.code + "，点允许就连上 " + car.error + phone.error);
        check(Arrays.equals(car.peer.token, phone.peer.token) && car.peer.name.equals("小米 14") && phone.peer.name.equals("坦克 400"), "两边算出同一个密钥，名字对得上");
        car.wire.send(Wire.JSON, "车到手机");
        phone.wire.send(Wire.AUDIO, new byte[640], 640);
        check(phone.wire.read().text().equals("车到手机") && car.wire.read().data.length == 640, "连上以后两边收发正常");

        meet(car, phone, null);
        check(car.peer != null && phone.peer != null && !car.peer.fresh && phone.code.isEmpty(), "第二次直接认出来，不用再点");
        /* 传文件的速度：加解密不能拖后腿。车里的 Wi-Fi 也就每秒几 MB */
        final Wire up = phone.wire;
        final byte[] piece = new byte[65536];
        long t0 = System.nanoTime();
        new Thread() { public void run() { try { for (int i = 0; i < 640; i++) up.send(Wire.FILE, piece, piece.length); } catch (Exception ignore) { } } }.start();
        long n = 0;
        while (n < 640L * 65536) n += car.wire.read().data.length;
        double mb = 40 / ((System.nanoTime() - t0) / 1e9);
        check(mb > 6, String.format("传文件 40 MB，每秒 %.0f MB", mb));

        Side forgot = new Side(1, 0);
        meet(forgot, phone, null);
        check(phone.peer != null && phone.peer.fresh && forgot.code.equals(phone.code), "车机忘了这台手机：重新配对，不会卡住");
        car = new Side(1, 0);
        meet(car, phone, null);
        phone.keys.clear();
        meet(car, phone, null);
        check(car.peer != null && phone.peer != null && car.peer.fresh && Arrays.equals(car.peer.token, phone.peer.token), "手机忘了这台车：也能重新配对");
        Side stranger = new Side(0, 0);
        stranger.keys.put("car1", new byte[32]);
        meet(car, stranger, null);
        check(stranger.peer == null && car.peer == null, "拿着假密钥的手机登录不了：" + stranger.error);
        Side no = new Side(-1, 300), fresh = new Side(0, 0);
        meet(no, fresh, null);
        check(no.peer == null && fresh.peer == null && fresh.error.contains("拒绝"), "点不允许：手机上说清楚「" + fresh.error + "」");
        Side wait = new Side(0, 60000), quit = new Side(-1, 1500);
        t0 = System.currentTimeMillis();
        meet(wait, quit, null);
        check(wait.peer == null && System.currentTimeMillis() - t0 < 9000, "手机自己取消了，车机这边不会一直问：" + wait.error);

        /* 有人夹在中间，跟两边各配各的：两边数字对不上，人一看就知道 */
        final Side evilCar = new Side(1, 300), evilPhone = new Side(0, 0);
        Side c2 = new Side(1, 500), p2 = new Side(0, 0);
        int same = 0;
        for (int i = 0; i < 3; i++) {
            evilCar.keys.clear(); evilPhone.keys.clear(); c2.keys.clear(); p2.keys.clear();
            meet(c2, p2, new Tap() { public void run(final java.net.Socket ph, final java.net.Socket ca) throws Exception {
                Thread t = new Thread() { public void run() { try { Pair.car(new Wire(ph), "car1", "坦克 400", evilCar); } catch (Exception ignore) { } } };
                t.start();
                try { Pair.phone(new Wire(ca), "ph1", "小米 14", evilPhone); } catch (Exception ignore) { }
                t.join();
            } });
            if (c2.code.equals(p2.code)) same++;
            evilCar.code = evilPhone.code = "";
        }
        check(same == 0, "有人冒充：手机和车机上的数字不一样（" + p2.code + " / " + c2.code + "）");

        /* 认完以后改一个字节 */
        final int[] frame = new int[1];
        meet(car, phone, new Tap() { public void run(final java.net.Socket ph, final java.net.Socket ca) throws Exception {
            Thread back = new Thread() { public void run() { try { byte[] b = new byte[4096]; for (int k; (k = ca.getInputStream().read(b)) > 0; ) { ph.getOutputStream().write(b, 0, k); } } catch (Exception ignore) { } } };
            back.start();
            java.io.DataInputStream in = new java.io.DataInputStream(ph.getInputStream());
            while (true) {
                byte[] h = new byte[4];
                in.readFully(h);
                byte[] b = new byte[(h[1] & 255) << 16 | (h[2] & 255) << 8 | h[3] & 255];
                in.readFully(b);
                if (h[0] == Wire.JSON && ++frame[0] == 2) b[5] ^= 1;
                ca.getOutputStream().write(h);
                ca.getOutputStream().write(b);
            }
        } });
        phone.wire.send(Wire.JSON, "one");
        phone.wire.send(Wire.JSON, "two");
        String got = car.wire.read().text(), bad = "";
        try { car.wire.read(); } catch (java.io.IOException e) { bad = e.getMessage(); }
        check(got.equals("one") && bad.contains("密钥对不上"), "路上改了一个字节就不认");

        /* 手机话筒：断断续续到的声音按顺序拿出来，算得出每个采样是什么时候说的 */
        final PhoneMic mic = new PhoneMic();
        final long start = System.nanoTime();
        new Thread() { public void run() {
            try {
                Random r = new Random(3);
                for (int i = 0; i < 40; i++) {
                    byte[] b = new byte[640];
                    for (int k = 0; k < 640; k += 2) { int v = i * 320 + k / 2; b[k] = (byte) v; b[k + 1] = (byte) (v >> 8); }
                    long due = start + (i + 1) * 20000000L + 8000000L + (i % 7 == 0 ? r.nextInt(60000000) : 0);
                    while (System.nanoTime() < due) Thread.sleep(1);
                    mic.push(b);
                }
                mic.pause();
            } catch (Exception ignore) { }
        } }.start();
        byte[] b = new byte[640];
        int read = 0, wrong = 0;
        long off = 0;
        for (int k; (k = mic.read(b)) != Mic.GAP; ) {
            for (int i = 0; i < k; i += 2) if ((short) (b[i] & 255 | b[i + 1] << 8) != (short) (read + i / 2)) wrong++;
            if (read > 6000) off = Math.max(off, Math.abs(mic.nano(read, read + k / 2) - (start + read * 62500L + 8000000L)));
            read += k / 2;
        }
        check(read == 12800 && wrong == 0, "手机的声音一个采样都不少");
        check(off < 12000000, String.format("网络抖动几十毫秒，算出来的时刻误差只有 %.1f 毫秒", off / 1e6));
        mic.push(b);
        while (mic.read(b) != 0) { }
        t0 = System.currentTimeMillis();
        String cut = "";
        try { while (System.currentTimeMillis() - t0 < 4000) mic.read(b); } catch (java.io.IOException e) { cut = e.getMessage(); }
        check(cut.contains("中断") && System.currentTimeMillis() - t0 < 2200, "说到一半没声音了，一秒半就收尾：" + cut);
    }

    // ---------------------------------------------------------------- 发到车外的命令

    /** 用 sh 跑一段脚本，喂给它 in，返回输出。脚本写进文件再跑：Windows 上直接当参数传，里面的双引号会丢 */
    static byte[] sh(byte[] in, String script) throws Exception {
        java.io.File f = java.io.File.createTempFile("cartalk", ".sh");
        java.nio.file.Files.write(f.toPath(), script.getBytes());
        try { return exec(in, "sh", f.getPath().replace('\\', '/')); }
        finally { f.delete(); }
    }

    static byte[] exec(byte[] in, String... c) throws Exception {
        Process p = new ProcessBuilder(c).redirectErrorStream(true).start();
        /* awk 见到结束行就退出，后面的它不要了，写不进去是正常的 */
        try { p.getOutputStream().write(in); p.getOutputStream().close(); }
        catch (java.io.IOException ignore) { }
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[4096];
        for (int n; (n = p.getInputStream().read(b)) > 0; ) o.write(b, 0, n);
        return p.waitFor() == 0 ? o.toByteArray() : null;
    }

    static void cmd() throws Exception {
        String d = QnxClient.SHARE_DIR, big = d + "ct_ffffffff_480044.wav";
        String[] all = {
                QnxClient.withMark(QnxClient.TTY_VAR, 99999), QnxClient.withMark(QnxClient.AWK_VAR, 99999),
                QnxClient.withMark(QnxClient.FLOW_VAR, 99999), QnxClient.buildFlow(d + "ctsong_3.wav", 99999, 99999),
                QnxClient.buildBlockWrite(big, -1, 99999, 960088),
                QnxClient.buildBlockWrite(d + "ctsong_3.wav", 99999, 99999, 122880), QnxClient.buildUploadSetupEof(big, 99999),
                QnxClient.withMark(QnxClient.buildLaunch("-a0:4 -p100 -f 768 -n 12", big), 99999),
                QnxClient.withMark(QnxClient.buildLaunchAfter(123456789, false, "-a0:4 -p100 -f 4608 -n 12", big), 99999),
                QnxClient.withMark(QnxClient.buildStop(123456789), 99999), LiveTalk.buildHum("-a0:4 -p100 -f 768", big), LiveTalk.END_HUM + ";" + LiveTalk.buildPlayCommandBg(99),
                LiveTalk.buildSetup(31049, d + "live_99.wav", 99, false), LiveTalk.buildPlayCommandBg(99),
                QnxClient.withMark(CarLog.BOOT_ASK[0], 99999), QnxClient.withMark(CarLog.BOOT_ASK[1], 99999), QnxClient.withMark(CarLog.LOCK_ASK[0], 99999), QnxClient.withMark(CarLog.CHARGE_ASK[0], 99999),
                QnxClient.withMark(LogTail.find(CAR.sources, CAR.past[0], 40), 99999), QnxClient.withMark(LogTail.find(CAR.sources, CAR.past[1], 40), 99999)};
        /* 学过信号的车，听的程序、要找的词会更多：CarState 里最长 170 和 150 个字 */
        String many = CAR.sources, words = CAR.past[1];
        while (many.length() < 160) many += ",BcmSvr" + many.length();
        while (words.length() < 145) words += "|Lamp" + words.length();
        List<String> dig = new ArrayList<String>(LogTail.both(CAR.sources, CAR.past, 40));
        for (String s : LogTail.both(many, new String[]{CAR.past[0], words}, 40)) dig.add(s);
        dig.addAll(Arrays.asList(CarDump.asks()));
        for (int i = 0; i < dig.size(); i++) dig.set(i, QnxClient.withMark(dig.get(i), 99999));
        dig.addAll(0, Arrays.asList(all));
        all = dig.toArray(new String[0]);
        int most = 0;
        boolean syntax = true;
        for (String s : all) {
            most = Math.max(most, s.length() + 1);
            syntax &= exec(s.getBytes(), "sh", "-n") != null;
        }
        check(most <= QnxClient.LINE_MAX, "发到车外的命令一行最长 " + most + " 字节，没超过终端上限 " + QnxClient.LINE_MAX);
        check(syntax, "命令语法都对");
        check(LogTail.find(CAR.sources, CAR.past[0], 40).contains(CAR.past[0]) && LogTail.find(CAR.sources, CAR.past[1], 40).contains(CAR.past[1]), "刚接上时要找的那几种，一条命令写得下，没有被截掉");

        /* 两种一遍找完，和分两次找一样：很少打的不会被一直在打的挤掉 */
        StringBuilder book = new StringBuilder();
        for (int i = 0; i < 300; i++) book.append(i % 100 == 7 ? "x DoorLockSts value:" + i : i % 3 == 0 ? "x [AVAS-OTHER] " + i : "x nothing " + i).append('\n');
        List<String> two = LogTail.both("a,b", CAR.past, 5);
        StringBuilder script = new StringBuilder("slog2info() { [ \"$1 $2\" = '-b a,b' ] && cat; }\n");
        for (String s : two) script.append(s).append('\n');
        String dug = new String(sh(book.toString().getBytes(), script.toString())).replaceAll("x (\\S+ )?(value:)?", "").trim().replaceAll("\\s+", " ");
        check(dug.equals("7 107 207 285 288 291 294 297") && LogTail.both("a", new String[]{"(?i)soc", "x"}, 5).isEmpty() && LogTail.both("a", new String[]{"x"}, 5).isEmpty(), "两种旧日志一遍找完，各留最后几行：" + dug);

        String ps = "     pid Arguments\n 4419611 /bin/wave -a0:4 -p100 -f 768 " + d + "ct_a1b2c3_44044.wav\n 4419612 wave -a0:4 /etc/nobo_audio/sound/chargeShut/Shut_mono.wav\n"
                + " 4419613 /bin/wave -a0:4 -p100 -f 768 " + d + "ctsong_2.wav\n 4419614 /bin/wave -a0:4 " + d + "chime.wav\n 77 /bin/wave -a0:4 -p100 " + d + "live_12.wav\n 5 grep -E /(ct_|live_)\n";
        check(Sweep.ours(ps).toString().equals("[4419611, 4419613, 77]"), "完全退出时只结束放我们自己文件的，原厂正在放的不碰：" + Sweep.ours(ps));
        String ls = " 81 slog2info -b " + CAR.sources + " -W\n 82 slog2info -W\n 83 /usr/bin/slog2info -b " + CAR.sources + ",BcmSvr -W\n 84 slog2info -b HMI -W\n 85 slogger2 -s 4096\n";
        check(Sweep.readers(ls, CAR.sources).toString().equals("[81, 83]"), "留在车外听日志的，只认我们那几个来源：" + Sweep.readers(ls, CAR.sources));

        byte[] pcm = new byte[64 * 40];
        new Random(3).nextBytes(pcm);
        String hex = new String(QnxClient.toHex(pcm)) + "   \n" + QnxClient.HEX_END + "\n";
        String run = QnxClient.AWK_VAR + "; export LC_ALL=C; awk -v c=" + pcm.length * 2 + " -v g=GO \"$CTA\"";
        byte[] ok = sh(hex.getBytes(), run + " 2>/dev/null");
        check(Arrays.equals(ok, pcm), "音频还原后一个字节不差");
        /* 第 10 行少一个字：那一行会坏，后面必须马上对齐 */
        int at = 129 * 9 + 20;
        String cut = hex.substring(0, at) + hex.substring(at + 1);
        byte[] hurt = sh(cut.getBytes(), run + " 2>/dev/null");
        check(hurt.length == pcm.length - 2
                && Arrays.equals(Arrays.copyOf(hurt, 64 * 9), Arrays.copyOf(pcm, 64 * 9))
                && Arrays.equals(Arrays.copyOfRange(hurt, 64 * 10 - 2, hurt.length), Arrays.copyOfRange(pcm, 64 * 10, pcm.length)),
                "路上丢了一个字，只坏 4 毫秒，后面不会错位成噪音");
        String said = new String(sh(cut.getBytes(), run + " 2>&1 >/dev/null"));
        check(said.startsWith("GO") && said.contains("CTLOST_") && !new String(sh(hex.getBytes(), run + " 2>&1 >/dev/null")).contains("LOST"),
                "少了字会报出来，没少不误报");

        /* 一块一块接着写：第 3 块是静音，第 5 块路上少了一个字 */
        byte[] part = new byte[768 * 6];
        new Random(4).nextBytes(part);
        Arrays.fill(part, 768 * 2, 768 * 3, (byte) 0);
        StringBuilder in = new StringBuilder();
        for (int k = 1; k <= 6; k++) {
            String h = k == 3 ? "" : new String(QnxClient.toHex(Arrays.copyOfRange(part, 768 * (k - 1), 768 * k)));
            in.append(k == 5 ? h.substring(0, 129 * 4 + 9) + h.substring(129 * 4 + 10) : h).append('=').append(k).append('\n').append(String.format("%64s\n", ""));
        }
        run = QnxClient.FLOW_VAR + "; export LC_ALL=C; awk -v e=/dev/stderr -v g=GO \"$CTF\"";
        byte[] flow = sh((in + QnxClient.HEX_END + "\nxx\n").getBytes(), run + " 2>/dev/null");
        boolean same = flow.length == part.length;
        for (int k = 0; same && k < 6; k++) same = k == 4 || Arrays.equals(Arrays.copyOfRange(flow, 768 * k, 768 * k + 768), Arrays.copyOfRange(part, 768 * k, 768 * k + 768));
        check(same, "一块一块接着写：静音不用传，少了字只坏那一块，后面的还在原位");
        check(new String(sh((in + QnxClient.HEX_END + "\n").getBytes(), run + " 2>&1 >/dev/null")).replaceAll("\\s+", " ").trim().equals("GO CTF_1_ CTF_2_ CTF_3_ CTF_4_ CTF_5_ CTF_6_"), "每块写完都回一声");
    }

    // ---------------------------------------------------------------- WAV 读取

    /** 造一个 440 Hz 的 WAV。kind: 1 整数 3 浮点 85 压缩；size: 头里写的数据长度，null = 如实写 */
    static byte[] wavFile(int kind, int rate, int ch, int bits, double sec, boolean ext, boolean junk, Integer size) {
        int n = (int) (rate * sec), bytes = bits / 8, data = n * ch * bytes, fmt = ext ? 40 : 16;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(12 + 8 + fmt + (junk ? 8 + 6 : 0) + 8 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(b.capacity() - 8).put("WAVE".getBytes());
        if (junk) b.put("LIST".getBytes()).putInt(5).put(new byte[6]);      // 奇数长度，后面补一个字节
        b.put("fmt ".getBytes()).putInt(fmt).putShort((short) (ext ? 0xFFFE : kind)).putShort((short) ch).putInt(rate)
                .putInt(rate * ch * bytes).putShort((short) (ch * bytes)).putShort((short) bits);
        if (ext) b.putShort((short) 22).putShort((short) bits).putInt(3).putShort((short) kind).put(new byte[14]);
        b.put("data".getBytes()).putInt(size == null ? data : size);
        for (int i = 0; i < n; i++) for (int c = 0; c < ch; c++) {
            double v = 0.5 * Math.sin(2 * Math.PI * 440 * i / rate);
            if (kind == 3) b.putFloat((float) v);
            else if (bits == 8) b.put((byte) (128 + Math.round(v * 127)));
            else if (bits == 16) b.putShort((short) (v * 32767));
            else if (bits == 24) { int x = (int) (v * 8388607); b.put((byte) x).put((byte) (x >> 8)).put((byte) (x >> 16)); }
            else b.putInt((int) (v * 2147483647.0));
        }
        return b.array();
    }

    static short[] readWav(byte[] w) throws Exception {
        final java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        AudioDecoder.wav(w, 8000, new AudioDecoder.Sink() {
            @Override public boolean put(byte[] p) { o.write(p, 0, p.length); return true; }
        });
        return shorts(o.toByteArray());
    }

    static void wav() throws Exception {
        System.out.println("== wav");
        check(CabinAudio.need(false, false, 0) && !CabinAudio.need(false, true, 0) && CabinAudio.need(true, true, 0)
                && !CabinAudio.need(true, false, 2), "车内默认不打断音乐，兼容模式申请临时焦点，通话中不申请");
        check(LocalSpeaker.pad(800, 6400) == 5600 && LocalSpeaker.pad(8000, 6400) == 0, "短提示音补足启动缓冲，长录音不额外拖尾");
        check(java.util.Arrays.equals(LocalSpeaker.stereo(new byte[]{1, -2, 3, 4}), new byte[]{1, -2, 1, -2, 3, 4, 3, 4}), "车内兼容模式左右声道同相");
        Object[][] all = {
                {"44.1k 立体声 16 位", 1, 44100, 2, 16, false, false, null}, {"48k 单声道 24 位", 1, 48000, 1, 24, false, true, null},
                {"96k 立体声 32 位浮点", 3, 96000, 2, 32, true, false, null}, {"16k 32 位整数", 1, 16000, 1, 32, false, false, null},
                {"11.025k 8 位", 1, 11025, 1, 8, false, true, null}, {"8k 16 位（原样）", 1, 8000, 1, 16, false, false, null},
                {"长度没填（0）", 1, 44100, 1, 16, false, false, 0}, {"长度没填（-1）", 1, 44100, 1, 16, false, false, -1}};
        for (Object[] t : all) {
            short[] s = readWav(wavFile((Integer) t[1], (Integer) t[2], (Integer) t[3], (Integer) t[4], 2.0, (Boolean) t[5], (Boolean) t[6], (Integer) t[7]));
            double re = 0, im = 0, sum = 0;
            for (int i = 2000; i < 14000; i++) {
                double p = 2 * Math.PI * 440 * i / 8000;
                re += s[i] * Math.cos(p); im += s[i] * Math.sin(p); sum += (double) s[i] * s[i];
            }
            double amp = 2 * Math.hypot(re, im) / 12000 / 32767, pure = 12000 * Math.pow(amp * 32767, 2) / 2 / sum;
            check(Math.abs(s.length - 16000) < 40 && Math.abs(amp - 0.5) < 0.02 && pure > 0.999, t[0] + String.format("：%d 个采样，音量 %.3f，纯度 %.4f", s.length, amp, pure));
        }
        for (Object[] t : new Object[][]{{"压缩过的 WAV", wavFile(85, 44100, 1, 16, 1, false, false, null)}, {"只有文件头", "RIFFxxxxWAVE".getBytes()},
                {"头里的长度是乱的", java.util.Arrays.copyOf("RIFFxxxxWAVEfmt \177\177\177\177".getBytes("ISO-8859-1"), 60)}}) {
            String why = null;
            try { readWav((byte[]) t[1]); } catch (java.io.IOException e) { why = e.getMessage(); }
            check(why != null, t[0] + " → " + why);
        }
        byte[] half = wavFile(1, 44100, 2, 16, 2, false, false, null);
        check(readWav(java.util.Arrays.copyOf(half, half.length / 2)).length > 7800, "没下载完整的文件，能读到的部分照样能用");
        /* 系统解码器不认的几种。都是 0.6 秒、440 Hz、一半音量，用 ffmpeg 生成的 */
        java.io.File[] kinds = new java.io.File("test/pcm").listFiles();
        Arrays.sort(kinds);
        StringBuilder off = new StringBuilder(), odd = new StringBuilder();
        java.io.File to = java.io.File.createTempFile("ct_", ".wav");
        for (java.io.File f : kinds) {
            byte[] raw = java.nio.file.Files.readAllBytes(f.toPath());
            for (byte[] w : new byte[][]{raw, PcmFile.toWav(f, to) ? java.nio.file.Files.readAllBytes(to.toPath()) : raw}) {
                short[] s = readWav(w);
                double re = 0, im = 0, sum = 0;
                for (int i = 400; i < 4400; i++) {
                    double p = 2 * Math.PI * 440 * i / 8000;
                    re += s[i] * Math.cos(p); im += s[i] * Math.sin(p); sum += (double) s[i] * s[i];
                }
                double amp = 2 * Math.hypot(re, im) / 4000 / 32767, pure = 4000 * Math.pow(amp * 32767, 2) / 2 / sum;
                if (Math.abs(s.length - 4800) > 1400 || Math.abs(amp - 0.5) > 0.02 || pure < 0.995) off.append(f.getName()).append(String.format(" %d %.3f %.4f；", s.length, amp, pure));
                if (w != raw && !PcmFile.open(w, w.length).plain()) odd.append(f.getName()).append(' ');
            }
        }
        to.delete();
        check(kinds.length == 17 && off.length() == 0 && odd.length() == 0, "WAV、AIFF、CAF、AU 共 " + kinds.length + " 种写法都读得准，换成 WAV 也一样 " + off + odd);
        check(PcmFile.open("ID3 xxxxxxxxxxxxxxxxxxxxxxxxxxxx".getBytes(), 99) == null && !PcmFile.open("RIFFxxxxWAVE".getBytes(), 12).ok() && !PcmFile.open(Arrays.copyOf("FORMxxxxAIFFCOMM".getBytes(), 40), 40).ok()
                && !PcmFile.open(Arrays.copyOf("caff\0\1\0\0desc".getBytes(), 60), 60).ok() && !PcmFile.open(Arrays.copyOf(".snd".getBytes(), 24), 24).ok(), "别的格式、只有个开头的，不硬读");

        /* 后缀名 */
        StringBuilder bad = new StringBuilder();
        for (String s : "歌.mp3 歌.M4A 歌.Wma a.ape 录音.amr x.AIFF 铃声.m4r 视频.mp4 微信.3gp b.opus".split(" ")) if (!Formats.no(s).isEmpty() || !Formats.song(s)) bad.append(s).append(' ');
        for (String s : "下载.ncm b.kgm c.mflac0 d.qmcflac e.QMC3 f.kwm g.mgg1".split(" ")) if (!Formats.no(s).contains("加密") || Formats.song(s)) bad.append(s).append(' ');
        for (String s : "a.txt b.pdf mp3 c".split(" ")) if (!Formats.no(s).startsWith("不支持") || !Formats.locked(s).isEmpty()) bad.append(s).append(' ');
        check(bad.length() == 0 && !Formats.song("电影.mkv") && Formats.no("电影.mkv").isEmpty() && Formats.bare("到家了.v2.m4a").equals("到家了.v2") && Formats.bare("到家了").equals("到家了"), "后缀名：常见的都收，加密的说明原因，翻 U 盘时不列电影 " + bad);
        check(Formats.bad("/tmp/ct_1.wma").equals("车机解不开 WMA 格式，请转成 MP3") && Formats.bad("a.mp3").contains("不完整") && Formats.bad("x.tmp").equals("车机解不开这种格式，请转成 MP3") && Formats.no("a.txt").equals("不支持 TXT 格式，请用 MP3、M4A、WAV、FLAC 等"), "放不了的，说得出是哪种格式");
        check(Formats.mute("/tmp/ct_2.M4A").contains("苹果无损") && Formats.mute("录像.mp4").equals("文件里没有声音") && Formats.mute("a.mka").equals("车机解不开 MKA 格式，请转成 MP3"), "打开了却没有能解的声音：视频是真没有，M4A 多半是苹果无损");
    }

    static short clip(double v) { return (short) Math.max(-32768, Math.min(32767, Math.round(v))); }

    static byte[] bytes(short[] s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) { b[i * 2] = (byte) s[i]; b[i * 2 + 1] = (byte) (s[i] >> 8); }
        return b;
    }

    static short[] shorts(byte[] b) {
        short[] s = new short[b.length / 2];
        for (int i = 0; i < s.length; i++) s[i] = (short) ((b[i * 2] & 0xFF) | (b[i * 2 + 1] << 8));
        return s;
    }

    static void down() {
        System.out.println("== 转采样");
        for (int[] c : new int[][]{{44100, 2}, {48000, 2}, {16000, 1}, {22050, 1}}) {
            int rate = c[0], ch = c[1], n = rate * 3;
            short[] in = new short[n * ch];
            for (int i = 0; i < n; i++) for (int k = 0; k < ch; k++) in[i * ch + k] = clip(9000 * Math.sin(2 * Math.PI * 1000 * i / rate) + (rate > 16000 ? 6000 * Math.sin(2 * Math.PI * 6500.0 * i / rate) : 0));
            byte[] all = bytes(in);
            RateStream whole = new RateStream(rate, ch, 8000, false), parts = new RateStream(rate, ch, 8000, false);
            byte[] a = whole.feed(all, all.length);
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            Random r = new Random(3);
            for (int off = 0; off < all.length; ) {
                int len = Math.min(all.length - off, (1 + r.nextInt(3000)) * 2 * ch);
                byte[] p = parts.feed(Arrays.copyOfRange(all, off, off + len), len);
                o.write(p, 0, p.length);
                off += len;
            }
            byte[] b = o.toByteArray();
            short[] s = shorts(a);
            double err = 0;
            for (int i = 400; i < s.length - 400; i++) err = Math.max(err, Math.abs(s[i] - 9000 * Math.sin(2 * Math.PI * 1000 * i / 8000.0)));
            check(Arrays.equals(a, b), rate + "Hz " + ch + " 声道：一段段送和一次送完，结果一模一样");
            check(err < 160 && Math.abs(s.length - 24000) < 60, String.format("  1kHz 原样保留、位置不偏，6.5kHz 不混进来（最大误差 %.0f）", err));
        }
        /* 响度：前半很轻、后半很响，转完应该差不多 */
        short[] in = new short[44100 * 40 * 2];
        for (int i = 0; i < in.length / 2; i++) {
            double g = i < in.length / 4 ? 1200 : 16000;
            in[i * 2] = in[i * 2 + 1] = clip(g * Math.sin(2 * Math.PI * 440 * i / 44100.0));
        }
        RateStream d = new RateStream(44100, 2, 8000, true);
        short[] s = shorts(d.feed(bytes(in), in.length * 2));
        double q = rms(s, 8000 * 15, 8000 * 19), l = rms(s, 8000 * 35, 8000 * 39);
        check(l / q < 1.8, String.format("一首歌里轻的和响的拉近（原来差 13 倍，现在 %.1f 倍）", l / q));
    }

    // ---------------------------------------------------------------- 响度

    static byte[] scaled(byte[] pcm, double k) {
        double[] x = Rates.doubles(pcm);
        for (int i = 0; i < x.length; i++) x[i] *= k;
        return Rates.bytes(x);
    }

    /** 说话部分的平均响度，dB */
    static double active(byte[] pcm, int rate) {
        double[] x = Rates.doubles(pcm);
        int f = rate / 50;
        double top = 0, sum = 0;
        double[] e = new double[x.length / f];
        for (int k = 0; k < e.length; k++) {
            for (int i = k * f; i < (k + 1) * f; i++) e[k] += x[i] * x[i] / f;
            top = Math.max(top, e[k]);
        }
        int n = 0;
        for (double v : e) if (v > top * 0.1) { sum += v; n++; }
        return 10 * Math.log10(sum / Math.max(1, n) + 1e-12);
    }

    static double top(byte[] pcm) {
        double p = 0;
        for (double v : Rates.doubles(pcm)) p = Math.max(p, Math.abs(v));
        return p;
    }

    static double[] tone(int rate, double hz, double amp, int ms) {
        double[] x = new double[rate * ms / 1000];
        for (int i = 0; i < x.length; i++) x[i] = amp * Math.sin(2 * Math.PI * hz * i / rate);
        return x;
    }

    /** 某个频率还剩多少（对原幅度的倍数），掐掉头尾 */
    static double left(double[] y, int rate, double hz) {
        double re = 0, im = 0;
        int a = rate / 10, b = y.length - rate / 10;
        for (int i = a; i < b; i++) { double w = 2 * Math.PI * hz * i / rate; re += y[i] * Math.cos(w); im += y[i] * Math.sin(w); }
        return 2 * Math.hypot(re, im) / (b - a);
    }

    static double worst(double[] y, int rate) {
        double p = 0;
        for (int i = rate / 10; i < y.length - rate / 10; i++) p = Math.max(p, Math.abs(y[i]));
        return p;
    }

    static void loud() throws Exception {
        System.out.println("== 响度与整段转采样");
        check(Math.abs(left(Rates.convert(tone(24000, 1000, 0.5, 600), 24000, 8000), 8000, 1000) - 0.5) < 0.005
                && Math.abs(left(Rates.convert(tone(24000, 9000, 0.5, 600), 24000, 48000), 48000, 9000) - 0.5) < 0.01, "转采样：该留的频率原样保留");
        double fold = worst(Rates.convert(tone(24000, 5200, 0.5, 600), 24000, 8000), 8000), ghost = left(Rates.convert(tone(8000, 1000, 0.5, 600), 8000, 48000), 48000, 7000);
        check(fold < 0.002 && ghost < 0.002, String.format("转采样：不折叠、不长毛刺（%.4f / %.4f）", fold, ghost));

        byte[] v8 = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("test/say8k.wav"));
        final byte[] voice = Arrays.copyOfRange(v8, 44, v8.length);
        Clip normal = new Clip(scaled(voice, 0.25 / top(voice)), 8000, true), soft = new Clip(scaled(voice, 0.03 / top(voice)), 8000, true);
        /* 只有一个音量：1 到 10 档一档比一档响，每档差得不多，没有白调的，也没有突然跳一大截的 */
        double last = -99, least = 9, most = 0;
        double[] db = new double[11];
        for (int v = 1; v <= 10; v++) {
            byte[] a = Render.out(normal, v, 8000), b = Render.out(soft, v, 8000);
            double la = db[v] = active(a, 8000), lb = active(b, 8000);
            if (v > 1) { least = Math.min(least, la - last); most = Math.max(most, la - last); }
            check(top(a) < 0.99 && top(b) < 0.99 && Math.abs(la - lb) < 1.5 && a.length == normal.pcm.length, String.format("音量 %d：正常说话 %.1f dB，轻声说话 %.1f dB，不削顶", v, la, lb));
            last = la;
        }
        check(least > 0.7 && most < 2.7, String.format("每加一档响 %.1f 到 %.1f dB", least, most));
        check(db[7] > -10.5 && db[10] > -7 && db[10] - db[7] > 3, String.format("默认的 7 档 %.1f dB，10 档还能再响 %.1f dB", db[7], db[10] - db[7]));
        double[] fx = new double[11];
        for (int v = 1; v <= 10; v++) fx[v] = active(Render.out(BuiltinSounds.test(), v, 8000), 8000);
        boolean rise = Render.out(normal, 0, 8000).length > 0 && top(Render.out(normal, 0, 8000)) == 0;
        for (int v = 2; v <= 10; v++) rise &= fx[v] > fx[v - 1] + 0.2;
        check(rise, String.format("音效也是一档比一档响（7 档 %.1f dB，10 档 %.1f dB），0 档没有声音", fx[7], fx[10]));
        /* 录音整理：前后各多录了一秒多底噪，要剪干净，剪开的地方不能有「啪」一声 */
        boolean clean = true;
        String ends = "";
        for (int noise : new int[]{18, 120}) {
            double[] mid = Rates.convert(Rates.doubles(scaled(voice, 0.3 / top(voice))), 8000, 16000), all16 = new double[16000 + mid.length + 24000 + noise];
            System.arraycopy(mid, 0, all16, 16000, mid.length);
            Random r = new Random(noise);
            for (int i = 0; i < all16.length; i++) all16[i] += r.nextGaussian() * noise / 32768;
            byte[] cut = com.car.talk.link.Trim.orAll(WavUtil.clean(Rates.bytes(all16), 16000), 16000);
            double edge = Math.max(top(Arrays.copyOf(cut, 640)), top(Arrays.copyOfRange(cut, cut.length - 640, cut.length))), sec = cut.length / 32000.0;
            clean &= edge < 0.01 && sec < mid.length / 16000.0 + 0.55 && sec > mid.length / 16000.0 - 0.3;
            ends += String.format(" %.2f 秒剪成 %.2f 秒、头尾 %.4f", all16.length / 16000.0, sec, edge);
        }
        check(clean, "录音掐头去尾，头尾没有爆音：" + ends.trim());
        /* 降噪：说得很短、中间没有停顿时，不能把人声当底噪压掉（和整段一起处理时比）；开头一小段全零也不能让降噪失灵 */
        double[] v16 = Rates.convert(Rates.doubles(scaled(voice, 0.3 / top(voice))), 8000, 16000);
        byte[] full = WavUtil.clean(Rates.bytes(v16), 16000);
        double lost = 0;
        for (int ms : new int[]{400, 700, 1500}) for (int from = 0; from + ms * 16 <= v16.length; from += 4800) {
            byte[] part = Rates.bytes(Arrays.copyOfRange(v16, from, from + ms * 16));
            if (active(part, 16000) > -30) lost = Math.max(lost, active(Arrays.copyOfRange(full, from * 2, from * 2 + part.length), 16000) - active(WavUtil.clean(part, 16000), 16000));
        }
        double[] hiss = new double[48000];
        Random rnd = new Random(5);
        for (int i = 6400; i < hiss.length; i++) hiss[i] = rnd.nextGaussian() * 100 / 32768;
        double kept = rms(Rates.bytes(hiss), 32000, 48000), after = rms(WavUtil.clean(Rates.bytes(hiss), 16000), 32000, 48000);
        check(lost < 2.5 && after < kept * 0.18, String.format("降噪：短句最多轻 %.1f dB，底噪降 %.0f dB", lost, 20 * Math.log10(kept / after)));
        double old = active(WavUtil.applyOutputVolume(normal.pcm), 8000);
        check(last > old + 3, String.format("10 档比原来实时喊话的 7 档高 %.1f dB", last - old));
        byte[] hd = Render.out(normal, 10, 48000);
        check(hd.length == normal.pcm.length * 6 && Math.abs(active(hd, 48000) - last) < 2 && top(hd) < 0.99, String.format("转成 48 kHz 也差不多响（%.1f dB）", active(hd, 48000)));
        check(Render.out(normal, 10, 8000) == Render.out(normal, 10, 8000) && Math.abs(top(Render.out(normal, 5, 8000)) - top(Render.out(normal, 7, 8000)) * Render.gain(5) / Render.gain(7)) < 0.01, "同样的参数不重算，音量按比例");
        check(top(Render.out(new Clip(new byte[16000], 8000, true), 10, 48000)) < 0.001, "全是静音的不会被放大成噪声");
        boolean all = BuiltinSounds.all().size() == 6 && top(BuiltinSounds.test().pcm) > 0.15;
        for (Clip c : BuiltinSounds.all().values()) all &= c.ms() >= 300 && c.ms() <= 5000 && top(c.pcm) > 0.15;
        for (String k : new String[]{"lock", "unlock", "reverse", "left", "right", "drive", "park", "start", "off", "neutral", "hazard", "door", "charge"}) all &= BuiltinSounds.scene(k).ms() >= 200 && top(BuiltinSounds.scene(k).pcm) > 0.15;
        check(all, "自带提示音、场景默认音都有声音，长短合适");
        boolean up = Render.gain(0) == 0 && Render.gain(10) == 1;
        for (int i = 1; i <= 10; i++) up &= Render.gain(i) > Render.gain(i - 1) * 1.02;
        check(up, "音量每一档都比前一档响，10 档满幅");

        /* 实时喊话：低音（会传回麦克风的那部分）的放大倍数不能比原来大 */
        double worstLow = 0;
        String at = "";
        for (int vol : new int[]{5, 7, 10}) for (double amp : new double[]{0.002, 0.01, 0.05, 0.2}) for (double hz : new double[]{150, 300, 500, 700}) {
            WavUtil.volumeLevel = vol;
            byte[] in = Rates.bytes(tone(8000, hz, amp, 960));
            LiveLoud l = new LiveLoud(8000);
            byte[] y = null;
            for (int k = 0; k < 4; k++) y = l.process(in, vol);
            double g = left(Rates.doubles(y), 8000, hz) / left(Rates.doubles(WavUtil.applyOutputVolume(in)), 8000, hz);
            if (g > worstLow) { worstLow = g; at = "音量 " + vol + "，" + (int) hz + " Hz，幅度 " + amp; }
        }
        WavUtil.volumeLevel = 7;
        check(worstLow < 1.02, String.format("实时喊话 700 Hz 以下的放大倍数没有超过原来（最多 %.2f 倍，%s）", worstLow, at));
        LiveLoud one = new LiveLoud(8000), two = new LiveLoud(8000);
        byte[] whole = one.process(normal.pcm, 7);
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < normal.pcm.length; i += 3840) o.write(two.process(Arrays.copyOfRange(normal.pcm, i, Math.min(normal.pcm.length, i + 3840)), 7));
        check(Arrays.equals(whole, o.toByteArray()) && top(whole) < 0.99, "实时喊话一片片处理没有接缝");
        /* 和车上一样先过一遍 StreamDsp 再比 */
        for (int vol : new int[]{7, 10}) {
            WavUtil.volumeLevel = vol;
            StreamDsp d = new StreamDsp(8000);
            LiveLoud l = new LiveLoud(8000);
            java.io.ByteArrayOutputStream was = new java.io.ByteArrayOutputStream(), now = new java.io.ByteArrayOutputStream();
            for (int i = 0; i + 15360 <= normal.pcm.length; i += 15360) {
                byte[] y = d.process(Arrays.copyOfRange(normal.pcm, i, i + 15360));
                was.write(WavUtil.applyOutputVolume(y));
                now.write(l.process(y, vol));
            }
            double a = active(was.toByteArray(), 8000), b = active(now.toByteArray(), 8000);
            check(b > a, String.format("实时喊话音量 %d：%.1f dB（原来 %.1f）", vol, b, a));
        }
        WavUtil.volumeLevel = 7;
    }

    static double rms(byte[] pcm, int a, int b) {
        double e = 0;
        double[] x = Rates.doubles(pcm);
        for (int i = a; i < b; i++) e += x[i] * x[i];
        return Math.sqrt(e / (b - a));
    }

    static double rms(short[] s, int a, int b) {
        double e = 0;
        for (int i = a; i < b; i++) e += (double) s[i] * s[i];
        return Math.sqrt(e / (b - a));
    }

    // ---------------------------------------------------------------- 场景

    static SceneLogic.Snap snap(long t, String gear, double kmh, int ign, boolean screen) {
        SceneLogic.Snap s = new SceneLogic.Snap();
        s.now = t * 1000; s.gear = gear; s.kmh = (float) kmh; s.ignition = ign; s.screen = screen;
        s.belted = true;
        return s;
    }
    /** 同上，再给出主驾安全带（null = 读不到）和电量 */
    static SceneLogic.Snap snap(long t, String gear, int ign, boolean screen, Boolean belted, int battery) {
        SceneLogic.Snap s = snap(t, gear, 0, ign, screen);
        s.belted = belted; s.battery = battery;
        return s;
    }

    static String play(SceneLogic l, SceneLogic.Snap... all) {
        StringBuilder b = new StringBuilder();
        for (SceneLogic.Snap s : all) for (String k : l.step(s)) b.append(b.length() > 0 ? " " : "").append(k).append('@').append(s.now / 1000);
        return b.toString();
    }

    static void scene() {
        System.out.println("== 场景判断");
        String r = play(new SceneLogic(), snap(0, "P", 0, 4, true), snap(20, "R", 0, 4, true), snap(21, "R", 3, 4, true),
                snap(30, "D", 0, 4, true), snap(60, "D", 40, 4, true), snap(100, "P", 0, 4, true),
                snap(130, "P", 0, 1, true), snap(140, "P", 0, 1, false), snap(141, "P", 0, 1, false), snap(700, "P", 0, 1, true), snap(705, "P", 0, 4, true), snap(712, "D", 0, 4, true));
        check(r.equals("reverse@20 park@100 off@130 lock@140 unlock@700 start@705 drive@712"), "一趟完整的行程：" + r);

        r = play(new SceneLogic(), snap(0, "P", 0, 4, true), snap(10, "P", 0, 4, false), snap(40, "P", 0, 4, true));
        check(r.isEmpty(), "车没熄火时手动关屏，不当成锁车" + r);
        r = play(new SceneLogic(), snap(0, "D", 60, 4, true), snap(10, "D", 60, 4, false), snap(40, "D", 60, 4, true));
        check(r.isEmpty(), "行驶中关屏，不当成锁车" + r);
        r = play(new SceneLogic(), snap(0, "P", 0, 4, true), snap(10, "P", 0, 4, false), snap(14, "P", 0, 1, false));
        check(r.equals("lock@14 off@14"), "先熄屏、几秒后才断电也认，锁车排在熄火前面：" + r);
        r = play(new SceneLogic(), snap(0, "P", 0, -1, true), snap(10, "P", 0, -1, false), snap(12, "P", 0, -1, true));
        check(r.equals("lock@10"), "读不到电源状态时按熄屏算，两秒内又亮不报解锁：" + r);

        SceneLogic.Snap a = snap(0, "P", 0, 4, true), b = snap(10, "P", 0, 1, true), c = snap(12, "P", 0, 1, false), d = snap(60, "P", 0, 1, true);
        a.locked = false; b.locked = true; c.locked = true; d.locked = false;
        r = play(new SceneLogic(), a, b, c, d);
        check(r.equals("lock@10 off@10 unlock@60"), "读得到车门锁时只看车门锁：" + r);

        SceneLogic l = new SceneLogic();
        l.explicitLock = true;
        r = play(l, snap(0, "P", 0, 1, true), snap(10, "P", 0, 1, false), snap(60, "P", 0, 1, true));
        SceneLogic.Snap[] on = {snap(70, "P", 0, 1, true), snap(71, "P", 0, 1, true), snap(72, "P", 0, 1, true), snap(73, "P", 0, 1, true), snap(80, "P", 0, 1, true)};
        for (int i = 0; i < on.length; i++) on[i].locked = i == 1 || i == 3;
        check(r.isEmpty() && play(l, on).equals("lock@71 unlock@72 unlock@80"), "有专门的锁车信号后，屏幕亮灭不再起作用；短时间内重复的不响两次");

        l = new SceneLogic();
        play(l, snap(0, "D", 0, 4, true), snap(5, "R", 0, 4, true));
        boolean in = holds(l, "reverse");
        l.step(snap(9, "", 0, 4, true));
        boolean still = holds(l, "reverse");
        l.step(snap(12, "D", 0, 4, true));
        check(in && still && !holds(l, "reverse"), "倒车音在 R 挡期间一直有效，偶尔读空不断，退出就停");

        a = snap(0, "P", 0, 4, true); b = snap(5, "P", 0, 4, true); c = snap(8, "D", 50, 4, true); d = snap(9, "D", 50, 4, true);
        a.door = false; b.door = true; c.door = false; d.door = true;
        r = play(new SceneLogic(), a, b, c, d);
        check(r.startsWith("door@5") && !r.contains("door@9"), "停着开门才提醒：" + r);

        l = new SceneLogic();
        l.powerSure = true;
        a = snap(1, "D", 50, 4, true); b = snap(5, "D", 50, 1, true); c = snap(5, "", 50, 1, true); d = snap(6, "", 0, 1, true);
        c.now += 80; c.open = Arrays.asList("doorfl"); d.door = true; d.open = Arrays.asList("doorfl", "doorfr");
        r = play(l, a, b, c, d);
        check(r.equals("off@5 door@5"), "刚断电仪表停报、上次车速还在，按独立门信号只响一次：" + r);
        l = new SceneLogic(); l.powerSure = true;
        c.open = Arrays.asList("trunk", "winfl"); d.now = 18000;
        check(play(l, a, b, c, d).equals("off@5"), "尾门和车窗不算开车门，过时的首帧也不补");
        l = new SceneLogic(); l.powerSure = true;
        b.open = Arrays.asList("doorrr"); c.open = b.open;
        check(play(l, a, b, c).equals("door@5 off@5"), "断电与开门在同一帧");
        l = new SceneLogic(); l.powerSure = true;
        b.open = java.util.Collections.emptyList();
        l.settle(b);
        check(play(l, c).isEmpty(), "重连后的未知门状态不补响");

        l = new SceneLogic();
        SceneLogic.Snap e = snap(13, "D", 110, 4, true), f = snap(14, "D", 110, 4, true);
        a = snap(0, "D", 20, 4, true); b = snap(5, "D", 20, 4, true); c = snap(9, "D", 20, 4, true); d = snap(12, "D", 110, 4, true);
        a.turn = 0; b.turn = 2; c.turn = 1; d.turn = 1; e.turn = 0; f.turn = 2;
        r = play(l, a, b);
        boolean left = holds(l, "left") && !holds(l, "right");
        r += " " + play(l, c);
        boolean right = holds(l, "right") && !holds(l, "left");
        l.step(d);
        boolean fast = holds(l, "right");
        l.step(e);
        boolean dark = !holds(l, "right");
        r += " " + play(l, f);
        check(r.equals("left@5 right@9 left@14") && left && right && fast && dark && holds(l, "left"), "左转、右转分开响，开多快都响，关灯就停：" + r);
        a = snap(0, "P", 0, 4, true); a.fresh = true;
        b = snap(200, "N", 0, 4, true); b.hazard = false; c = snap(201, "N", 0, 4, true); c.hazard = true;
        r = play(new SceneLogic(), a, b, c);
        check(r.equals("start@0 hazard@201 neutral@201"), "刚开机就通着电算启动，空挡、双闪也认：" + r);
        l = new SceneLogic();
        l.step(b);
        boolean blinking = true;
        int fires = 0;
        for (int sec = 201; sec <= 325; sec++) {
            c = snap(sec, "P", 0, 4, true);
            c.hazard = true;
            if (l.step(c).contains("hazard")) fires++;
            blinking &= holds(l, "hazard");
        }
        boolean stale = l.holds("hazard", c.now + 5000);
        c = snap(326, "P", 0, 4, true);
        c.hazard = false;
        l.step(c);
        check(blinking && fires == 1 && !stale && !holds(l, "hazard"), "双闪连续两分钟只启动一次，关灯或失去读数即停");
        r = play(new SceneLogic(), snap(0, "P", 0, 4, true), snap(9, "P", 0, 4, true));
        check(r.isEmpty(), "开着车时重开软件，不当成启动" + r);
        /* 车辆服务中途断开一会儿又回来，这中间断了电、又通了电：自动播放每次都要知道，启动提示音一分钟内只响一次 */
        l = new SceneLogic();
        a = snap(0, "P", 0, 4, true);
        a.fresh = true;
        SceneLogic.Hits h0 = l.step(a), h1 = l.step(snap(5, "P", 0, -1, true)), h2 = l.step(snap(8, "P", 0, 1, true)), h3 = l.step(snap(12, "P", 0, 4, true));
        check(Boolean.TRUE.equals(h0.power) && h1.power == null && Boolean.FALSE.equals(h2.power) && Boolean.TRUE.equals(h3.power)
                && h2.contains("off") && !h3.contains("start"), "一分钟内又通电：自动播放每次都知道，启动提示音不重复响");
        lamps();
        belt();
        low();
    }

    /** sec 秒时的样子：双闪、转向灯、电源、设没设防 */
    private static SceneLogic.Snap lamp(double sec, boolean hazard, int turn, int ign, Boolean guard) {
        SceneLogic.Snap s = snap(0, "P", 0, ign, true);
        s.now = (long) (sec * 1000); s.hazard = hazard; s.turn = turn; s.guard = guard;
        return s;
    }

    /** 2026-12 有车主反馈：充满电去拔枪，走到车边已经在响，按停止也停不掉 */
    static void lamps() {
        SceneLogic l = new SceneLogic();
        l.powerSure = true;
        String r = play(l, lamp(0, false, 0, 1, false), lamp(5, true, 0, 1, false));
        boolean off = holds(l, "hazard");
        r += play(new SceneLogic(), lamp(0, false, 0, -1, true), lamp(5, true, 0, -1, true));
        check(r.isEmpty() && !off, "断了电、设了防，灯闪的是锁车、充电，双闪的声音不响：" + r);
        r = play(l, lamp(8, true, 0, 4, false), lamp(9, true, 0, 4, false));
        check(only("hazard", r).isEmpty() && play(l, lamp(20, false, 0, 4, false), lamp(21, true, 0, 4, false)).equals("hazard@21"), "闪着闪着通了电，不补响；重新打开才响：" + r);
        boolean on = holds(l, "hazard");
        l.step(lamp(30, true, 0, 1, false));
        check(on && !holds(l, "hazard"), "双闪响着，一断电就停");

        l = new SceneLogic();
        play(l, lamp(0, false, 0, 4, false), lamp(1, true, 0, 4, false));
        on = holds(l, "hazard");
        l.mute("hazard", 1600);
        boolean cut = !holds(l, "hazard");
        StringBuilder b = new StringBuilder();
        /* 灯一直亮、断断续续、灭了 9 秒又亮：都不算重新打开 */
        for (double t = 2; t < 60; t += 0.5) b.append(play(l, lamp(t, t < 20 || t % 7 < 3 || t > 50, 0, 4, false)));
        for (double t = 60; t < 69; t += 0.5) b.append(play(l, lamp(t, false, 0, 4, false)));
        b.append(play(l, lamp(69, true, 0, 4, false)));
        check(on && cut && b.length() == 0 && !holds(l, "hazard"), "双闪按了停止：灯还亮着不再响，灭一小会儿又亮也不响 " + b);
        for (double t = 70; t < 81; t += 0.5) b.append(play(l, lamp(t, false, 0, 4, false)));
        b.append(play(l, lamp(81, true, 0, 4, false)));
        check(b.toString().equals("hazard@81") && holds(l, "hazard"), "灭满 10 秒，再打开又响：" + b);

        l = new SceneLogic();
        play(l, lamp(0, false, 0, 4, false), lamp(1, false, 2, 4, false));
        l.mute("", 1500);          // 刚要响、还没轮到，就按了停止
        r = play(l, lamp(2, false, 2, 4, false), lamp(3, false, 0, 4, false), lamp(4, false, 1, 4, false), lamp(6, false, 0, 4, false), lamp(7, false, 2, 4, false));
        check(r.equals("right@4") && !holds(l, "left"), "停的是左转灯，右转照样响：" + r);
        l = new SceneLogic();
        play(l, lamp(0, false, 0, 4, false), lamp(1, false, 0, 4, false));
        l.mute("reverse", 1500);
        check(play(l, lamp(2, true, 0, 4, false)).equals("hazard@2"), "停的是倒车音，灯没亮着，之后打开双闪照样响");
        l.mute("hazard", 2500);
        check(play(l, lamp(4000, false, 0, 4, false), lamp(4001, true, 0, 4, false)).equals("hazard@4001"), "中间隔了很久没人看（车机睡了一觉），不会一直哑着");
    }

    /** 每秒看一次，从 from 看到 to */
    static SceneLogic.Snap[] hold(int from, int to, String gear, int ign, boolean screen, Boolean belted, int battery) {
        SceneLogic.Snap[] a = new SceneLogic.Snap[to - from + 1];
        for (int i = 0; i < a.length; i++) a[i] = snap(from + i, gear, ign, screen, belted, battery);
        return a;
    }
    static String only(String key, String r) {
        StringBuilder b = new StringBuilder();
        for (String x : r.split(" ")) if (x.startsWith(key + "@")) b.append(b.length() > 0 ? " " : "").append(x);
        return b.toString();
    }

    static void belt() {
        Boolean no = false, yes = true, dunno = null;
        SceneLogic l = new SceneLogic();
        String r = play(l, hold(0, 9, "P", 4, true, no, -1)) + " " + play(l, hold(10, 30, "D", 4, true, no, -1));
        boolean ring = holds(l, "belt");
        r += " " + play(l, hold(31, 60, "D", 4, true, yes, -1));
        check(only("belt", r).equals("belt@14") && ring && !holds(l, "belt"), "没系安全带就挂 D 挡：过 4 秒提醒，只提醒一次，系上就停：" + only("belt", r));
        r = play(l, hold(61, 80, "D", 4, true, no, -1));
        check(only("belt", r).equals("belt@65"), "路上解开了再提醒：" + only("belt", r));
        r = play(l, hold(81, 90, "P", 4, true, no, -1)) + " " + play(l, hold(91, 100, "R", 4, true, no, -1));
        check(only("belt", r).equals("belt@95"), "停下来又走，还没系，再提醒：" + only("belt", r));
        l = new SceneLogic();
        r = play(l, hold(0, 9, "P", 4, true, no, -1)) + " " + play(l, hold(10, 12, "D", 4, true, no, -1)) + " " + play(l, hold(13, 30, "D", 4, true, yes, -1));
        check(only("belt", r).isEmpty(), "挂上挡马上就系，不出声" + only("belt", r));

        l = new SceneLogic();
        r = play(l, hold(0, 9, "P", 4, true, dunno, -1)) + " " + play(l, hold(10, 20, "R", 4, true, dunno, -1)) + " " + play(l, hold(21, 40, "D", 4, true, dunno, -1))
                + " " + play(l, hold(41, 50, "P", 4, true, dunno, -1)) + " " + play(l, hold(51, 60, "D", 4, true, dunno, -1));
        check(only("belt", r).equals("belt@11") && !holds(l, "belt"), "读不到安全带：一趟只在头一回挂挡时提醒一次：" + only("belt", r));
        r = play(l, hold(61, 70, "P", 4, true, dunno, -1)) + " " + play(l, hold(71, 80, "P", 1, true, dunno, -1)) + " " + play(l, hold(81, 90, "P", 4, true, dunno, -1)) + " " + play(l, hold(91, 99, "D", 4, true, dunno, -1));
        check(only("belt", r).equals("belt@92"), "熄火再开，算新的一趟：" + only("belt", r));
        l = new SceneLogic();
        r = play(l, hold(0, 9, "P", -1, true, dunno, -1)) + " " + play(l, hold(10, 20, "D", -1, true, dunno, -1)) + " " + play(l, hold(21, 25, "P", -1, true, dunno, -1))
                + " " + play(l, hold(26, 50, "P", -1, false, dunno, -1)) + " " + play(l, hold(51, 60, "P", -1, true, dunno, -1)) + " " + play(l, hold(61, 70, "D", -1, true, dunno, -1))
                + " " + play(l, hold(71, 80, "P", -1, true, dunno, -1)) + " " + play(l, hold(81, 160, "P", -1, false, dunno, -1)) + " " + play(l, hold(161, 170, "P", -1, true, dunno, -1)) + " " + play(l, hold(171, 180, "D", -1, true, dunno, -1));
        check(only("belt", r).equals("belt@11 belt@172"), "电源也读不到：停着时中控黑过一分钟才算新的一趟：" + only("belt", r));
        r = play(new SceneLogic(), hold(0, 30, "D", 4, true, dunno, 12));
        check(r.isEmpty(), "开着车时软件重启，不补提醒" + r);
        SceneLogic.Snap[] boot = hold(10, 15, "D", 4, true, dunno, -1);
        for (SceneLogic.Snap s : boot) s.fresh = true;
        check(only("belt", play(new SceneLogic(), boot)).equals("belt@11"), "车机刚开机、一上来就已经挂了挡，照样提醒");

        /* 2026-12-30 坦克 400 车主上报：路上没系安全带，挂 P 时车速还是半分钟前报的 31，一秒提醒一次，连着响了 19 秒 */
        l = new SceneLogic();
        play(l, hold(0, 9, "P", 4, true, yes, -1));
        SceneLogic.Snap[] go = hold(10, 60, "D", 4, true, no, -1), stop = hold(61, 80, "P", 4, true, no, -1);
        for (SceneLogic.Snap s : go) s.kmh = 31;
        for (SceneLogic.Snap s : stop) s.kmh = 31;
        r = play(l, go) + " " + play(l, stop);
        check(only("belt", r).equals("belt@14") && !holds(l, "belt"), "挂了 P 就是停了，车速还没报新的也不再提醒：" + only("belt", r));
        SceneLogic.Snap shut = snap(81, "P", 31, 4, true), out = snap(83, "P", 31, 4, true);
        shut.door = false; out.door = true;
        check(only("door", play(l, shut, out)).equals("door@83"), "挂 P 后马上开门，照样算停着开门");
        /* 挡位、安全带的信号一直来回跳：再怎么也不会连着响 */
        l = new SceneLogic();
        StringBuilder jump = new StringBuilder();
        for (int i = 0; i < 60; i++) jump.append(play(l, hold(i * 6, i * 6, "P", 4, true, no, -1))).append(' ').append(play(l, hold(i * 6 + 1, i * 6 + 5, "D", 4, true, no, -1))).append(' ');
        int n = only("belt", jump.toString()).split(" ").length;
        check(n > 5 && n <= 18, "挡位来回跳，6 分钟里最多 20 秒提醒一次：" + n + " 次");
    }

    static void low() {
        SceneLogic l = new SceneLogic();
        StringBuilder b = new StringBuilder();
        int[] at = {30, 25, 21, 20, 19, 12, 18, 23, 24, 20, 25, 22, 20, 15};
        for (int i = 0; i < at.length; i++) b.append(play(l, snap(i * 10, i < 1 ? "P" : "D", 4, true, true, at[i]))).append(' ');
        String r = b.toString();
        check(only("low", r).equals("low@30 low@120"), "电量掉到 20% 提醒一次；在边上来回跳不重复，充上来 5% 再掉才重新提醒：" + only("low", r));
        l = new SceneLogic();
        r = play(l, hold(0, 9, "P", 4, true, true, 15)) + " " + play(l, hold(10, 90, "D", 4, true, true, 14)) + " " + play(l, hold(91, 95, "P", 1, true, true, 14)) + " " + play(l, hold(96, 99, "P", 4, true, true, 14));
        check(only("low", r).equals("low@0 low@96"), "上车时就低：一上车提醒一次，下一趟再提醒：" + only("low", r));
        l = new SceneLogic();
        SceneLogic.Snap c = snap(0, "P", 4, true, true, 10);
        c.charge = true;
        r = play(l, c, snap(1, "P", 4, false, true, 10), snap(2, "P", 4, true, true, -1));
        check(only("low", r).isEmpty(), "正在充电、中控黑着、读不到电量时不提醒" + r);
        l = new SceneLogic();
        l.low = 30;
        check(only("low", play(l, snap(0, "P", 4, true, true, 31), snap(1, "P", 4, true, true, 30))).equals("low@1"), "提醒的门槛能改");
        float[][] v = {{18550, 37100, 50}, {50, 0, 50}, {50, 37100, 50}, {18.55f, 37.1f, 50}, {50, 100, 50}, {37500, 37100, 100}, {0, 37100, -1}, {-1, 0, -1}, {18550, 0, -1}, {60000, 37100, -1}};
        StringBuilder bad = new StringBuilder();
        for (float[] x : v) if (SceneLogic.percent(x[0], x[1]) != (int) x[2]) bad.append(x[0]).append('/').append(x[1]).append(" → ").append(SceneLogic.percent(x[0], x[1])).append(' ');
        check(bad.length() == 0, "电量读数：Wh、kWh、直接给百分数都认，对不上的当读不到 " + bad);
    }

    // ---------------------------------------------------------------- 锁车信号

    static void signal() {
        System.out.println("== 锁车信号识别");
        List<SignalMatch.Ev> e = new ArrayList<>();
        Random r = new Random(5);
        e.add(new SignalMatch.Ev(0, "prop:11400409:0", "4"));
        e.add(new SignalMatch.Ev(0, "prop:21400abc:0", "0"));
        e.add(new SignalMatch.Ev(0, "screen", "1"));
        for (int i = 1; i < 60; i++) e.add(new SignalMatch.Ev(i * 700, "prop:11600207:0", String.valueOf(r.nextInt(9))));
        e.add(new SignalMatch.Ev(9000, "prop:21400abc:0", "1"));      // 真正的锁车
        e.add(new SignalMatch.Ev(12000, "prop:11400409:0", "1"));     // 熄火，之后没变回来
        e.add(new SignalMatch.Ev(13500, "screen", "0"));
        e.add(new SignalMatch.Ev(19400, "prop:21400abc:0", "0"));     // 解锁
        e.add(new SignalMatch.Ev(20100, "screen", "1"));
        List<SignalMatch.Hit> h = SignalMatch.rank(e, SignalMatch.LOCK, null);
        check(!h.isEmpty() && h.get(0).key.equals("prop:21400abc:0") && h.get(0).on.equals("1") && h.get(0).off.equals("0"),
                "从一堆读数里认出锁车信号，锁 = " + (h.isEmpty() ? "?" : h.get(0).on));
        boolean speed = false;
        for (SignalMatch.Hit x : h) speed |= x.key.contains("11600207");
        check(!speed, "一直在变的车速不会被当成锁车信号");
        e.clear();
        /* 格式照 QNX 文档：时间 来源.进程号 缓冲区（最旧的一条带星号） 编号 内容 */
        String[] lines = {"Jan 01 00:00:01.100 vhal_srv2.4104 events* 0 BCM door lock status 1 seq 17", "Jan 01 00:00:11.600     vhal_srv2.9200    events   0   BCM door lock status 0 seq 18"};
        String[] a = SignalMatch.splitLog(lines[0]), b = SignalMatch.splitLog(lines[1]);
        check(a[0].equals(b[0]) && !a[1].equals(b[1]), "日志行：样子相同、数字不同能分开，进程号和星号不算（" + a[0] + " → " + a[1] + "）");
        check("vhal_srv2".equals(SignalMatch.logSource("log:" + a[0] + "@1")), "能只听这一个来源的日志：" + SignalMatch.logSource("log:" + a[0] + "@1"));
        check("a1,b.2".equals(SignalMatch.logSource("log:a1 x locked||b.2 y unlocked")) && "bcm".equals(SignalMatch.logSource("log:bcm x locked||bcm y unlocked")), "一对日志来自两个程序时两个都听");
        check("".equals(SignalMatch.logSource("log:$(reboot) x lock@0")) && "".equals(SignalMatch.logSource("log:a;b x lock@0")) && "".equals(SignalMatch.logSource("log:- x lock@0")), "来源名不规矩就不拼进命令");
        String[] odd = SignalMatch.splitLog("2026-12-26 10:11:12.345 door lock 1");
        check("- door lock #".equals(odd[0]) && "1".equals(odd[1]), "不认识的日志格式也能拆：" + odd[0] + " → " + odd[1]);
        String[] dots = SignalMatch.splitLog("Dec 27 14:08:47.310     vt_avm.421944..0      vt_avm      0  [signalAdapter][1032]PEPS2_SysPowerMod value:2");
        check(dots[0].equals("vt_avm vt_avm # [signalAdapter][#]PEPS#_SysPowerMod value:#") && dots[1].equals("0,1032,2,2"), "进程号后面还拖着东西的也拆得对，不然重启一次就认不得了：" + dots[0]);
        String avas = "log:avasSvr slog # [signalAdapter][#]", hmi = "log:HMI HMI # [WarningPageCtr.cpp][#] doorWarn=# seatWarn=# m_doorWarn=# m_seatWarn=# value=#@";
        String[][] names = {{avas + "BCM#_DoorLockSts value:#@3", "BCM_DoorLockSts"}, {hmi + "3", "seatWarn"}, {hmi + "2", "doorWarn"}, {avas + "R_PBOX#_LTurnLmpSts_R_PBox value:#@3", "R_PBOX_LTurnLmpSts_R_PBox"},
                {"log:avasSvr slog # [writeData][#][AVAS-OTHER]receive mode:#, gear:#, speed:#.#, speedValid:#, engineRuning:#, power mode:#,@3", "gear"}, {"log:HMI HMI # [PowerManager.cpp][#] lock cur=#,pre=#@2", "lock cur"},
                {"log:HMI HMI # LockCar=#@1", "LockCar"}, {"log:- xx #@1", ""}, {"log:HMI HMI # [Door.cpp][#] driver door opened@*", "driver door opened"}, {avas + "BCM#_DoorLockSts value:#@1", ""},
                {avas + "A#_LTurn value:#@3&&" + avas + "A#_RTurn value:#@3", "A_LTurn、A_RTurn"}, {"log:x slog # lock ok||x slog # unlock ok", "lock ok / unlock ok"}};
        for (String[] x : names) {
            String got = SignalMatch.logName(x[0]);
            check(x[1].length() == 0 ? got.length() < 40 : got.equals(x[1]), "名字认得出：" + got);
        }
        System.out.println("     显示成：" + SignalMatch.logText("log:" + a[0] + "@1") + " | " + SignalMatch.logText("log:central x # all doors locked||central x # doors unlocked by remote"));
        check(SignalMatch.rank(new ArrayList<SignalMatch.Ev>(), SignalMatch.LOCK, null).isEmpty(), "什么都没录到时不硬凑答案");

        /* 日志里带流水号：每行都不一样，要认出其中 0/1 的那个数，而不是流水号 */
        String[] log = {"3000|BCM heartbeat door ok seq 4", "8000|BCM door lock status 1 seq 17", "13000|BCM heartbeat door ok seq 5", "18600|BCM door lock status 0 seq 18", "23000|BCM heartbeat door ok seq 6"};
        for (String l : log) {
            String[] kv = SignalMatch.splitLog("Jan 01 00:00:01.100 bcm.4104 slog 0 " + l.substring(l.indexOf('|') + 1));
            e.add(new SignalMatch.Ev(Long.parseLong(l.substring(0, l.indexOf('|'))), "log:" + kv[0], kv[1]));
        }
        h = SignalMatch.rank(e, SignalMatch.LOCK, null);
        String next = h.isEmpty() ? "" : SignalMatch.logValue(h.get(0).key, SignalMatch.splitLog("Jan 02 09:10:01.250 bcm.7 slog* 0 BCM door lock status 1 seq 9031"));
        check(!h.isEmpty() && h.get(0).on.equals(next), "日志带流水号也能认，第二天再锁车还对得上（" + (h.isEmpty() ? "没认出" : h.get(0).key + " = " + h.get(0).on) + "）");
        check(SignalMatch.logValue(h.get(0).key, SignalMatch.splitLog("Jan 02 09:10:01.250 bcm.7 slog* 0 BCM heartbeat door ok seq 7")) == null, "别的日志行不会误触发");
        e.clear();
        String[] two = {"2500|avas: idle", "7000|central locking: all doors locked", "7100|chime: play shut", "16500|central locking: doors unlocked by remote"};
        for (String l : two) {
            String[] kv = SignalMatch.splitLog("Jan 01 00:00:01.100 bcm.4104 slog 0 " + l.substring(l.indexOf('|') + 1));
            e.add(new SignalMatch.Ev(Long.parseLong(l.substring(0, l.indexOf('|'))), "log:" + kv[0], kv[1]));
        }
        h = SignalMatch.rank(e, SignalMatch.LOCK, null);
        String x = h.isEmpty() ? "" : SignalMatch.logValue(h.get(0).key, SignalMatch.splitLog("Jan 05 10:00:00.000 bcm.88 slog 0 central locking: all doors locked"));
        String y = h.isEmpty() ? "" : SignalMatch.logValue(h.get(0).key, SignalMatch.splitLog("Jan 05 10:00:09.000 bcm.88 slog 0 central locking: doors unlocked by remote"));
        check(!h.isEmpty() && h.get(0).on.equals(x) && h.get(0).off.equals(y), "锁车、解锁各打一句不同的日志时，能配成一对");
        /* 每秒重复打印的状态：只在锁车、解锁时变 */
        e.clear();
        for (int i = 1; i < 30; i++) {
            String[] kv = SignalMatch.splitLog("Jan 01 00:00:01.100 bcm.4104 slog 0 door state lock=" + (i >= 8 && i < 19 ? 1 : 0) + " cnt=" + (100 + i));
            e.add(new SignalMatch.Ev(i * 1000, "log:" + kv[0], kv[1]));
        }
        h = SignalMatch.rank(e, SignalMatch.LOCK, null);
        check(!h.isEmpty() && h.get(0).on.equals("1") && h.get(0).seen == 29, "每秒重复的状态日志也能认，并且知道它是重复打印的（" + (h.isEmpty() ? 0 : h.get(0).seen) + " 次）");

        System.out.println("== 安全带信号识别");
        String belt = SignalMatch.BELT;
        e.clear();
        e.add(new SignalMatch.Ev(0, "prop:15200b82:1", "0"));
        e.add(new SignalMatch.Ev(0, "prop:21400abc:0", "0"));
        e.add(new SignalMatch.Ev(4000, "prop:15200b82:1", "1"));
        e.add(new SignalMatch.Ev(4100, "prop:21400abc:0", "1"));       // 同时变的别的东西
        e.add(new SignalMatch.Ev(14000, "prop:15200b82:1", "0"));
        e.add(new SignalMatch.Ev(14100, "prop:21400abc:0", "0"));
        h = SignalMatch.rank(e, belt, null);
        check(!h.isEmpty() && h.get(0).key.equals("prop:15200b82:1") && h.get(0).on.equals("1") && h.get(0).off.equals("0"), "有标准的安全带属性就用它，系上 = " + (h.isEmpty() ? "?" : h.get(0).on));
        e.clear();
        for (int i = 1; i < 30; i++) for (String l : new String[]{"SRS telltale drv_belt=" + (i >= 8 && i < 19 ? 0 : 1) + " cnt=" + (100 + i), "BCM door lock status 0 seq " + i}) {
            String[] kv = SignalMatch.splitLog("Jan 01 00:00:01.100 cluster.4104 slog 0 " + l);
            e.add(new SignalMatch.Ev(i * 1000, "log:" + kv[0], kv[1]));
        }
        h = SignalMatch.rank(e, belt, null);
        check(!h.isEmpty() && h.get(0).key.contains("belt") && h.get(0).on.equals("0") && h.get(0).off.equals("1"), "从仪表的日志里认出安全带灯，0 是系上也分得清（" + (h.isEmpty() ? "没认出" : h.get(0).key) + "）");
        e.clear();
        String[] pair = {"3000|cabin: driver buckled", "3100|chime: stop", "13000|cabin: driver unbuckled"};
        for (String l : pair) {
            String[] kv = SignalMatch.splitLog("Jan 01 00:00:01.100 body.4104 slog 0 " + l.substring(l.indexOf('|') + 1));
            e.add(new SignalMatch.Ev(Long.parseLong(l.substring(0, l.indexOf('|'))), "log:" + kv[0], kv[1]));
        }
        h = SignalMatch.rank(e, belt, null);
        x = h.isEmpty() ? "" : SignalMatch.logValue(h.get(0).key, SignalMatch.splitLog("Jan 05 10:00:00.000 body.88 slog 0 cabin: driver buckled"));
        y = h.isEmpty() ? "" : SignalMatch.logValue(h.get(0).key, SignalMatch.splitLog("Jan 05 10:00:09.000 body.88 slog 0 cabin: driver unbuckled"));
        check(!h.isEmpty() && h.get(0).on.equals(x) && h.get(0).off.equals(y), "系上、解开各打一句不同的日志，也能配成一对");
        check("bcm,cluster".equals(SignalMatch.logSource("log:bcm x lock@0", "prop:15200b82:1", "log:cluster y belt@0")) && "".equals(SignalMatch.logSource("log:bcm x lock@0", "log:;rm y belt@0")), "锁车和安全带来自两个程序时两个都听");
    }

    /** 照 2026-12-27 坦克 400 实车日志的样子打一行 */
    static String raw(String time, String from, String text) { return "Dec 27 " + time + "             " + from + "                 " + (from.startsWith("HMI") ? "HMI " : "slog") + "      0  " + text; }
    static final String AVAS = "avasSvr.1749122", HMI = "HMI.1163337", DOOR_LOCK = "[signalAdapter][1662]BCM3_DoorLockSts value:", HMI_LOCK = "[PowerManager.cpp][102] lock cur=";
    static String avas(int gear, double kmh) { return avas(gear, kmh, 2); }
    /** 2026-12-28 录到的完整一行，后面还有电源 */
    static String avas(int gear, double kmh, int power) { return String.format("[writeData][358][AVAS-OTHER]receive mode:2, gear:%d, speed:%.3f, speedValid:1, engineRuning:1, power mode:%d, powermodValid:1", gear, kmh, power); }
    /** 和 CarState 里一样：车型配置写着的那一个加分 */
    static final SignalMatch.Memory OWN = new SignalMatch.Memory() {
        @Override public double of(String topic, SignalMatch.Hit h) { Boolean own = CAR.same(topic, h.key, h.on); return own == null ? 0 : own ? 60 : -60; }
    };
    static final String POWER = "[signalAdapter][1032]PEPS2_SysPowerMod value:", LEVER = "[signalAdapter][82]DCT5_TGS_LEVER value:", SPEED = "[signalAdapter][222]ESP_FD2_VehSpd value:";
    static String warn(int door, int seat, int door0, int seat0, int v) { return "[WarningPageCtr.cpp][364] doorWarn=" + door + " seatWarn=" + seat + " m_doorWarn=" + door0 + " m_seatWarn=" + seat0 + " value=" + v; }

    static void carLog() {
        System.out.println("== 车外日志里现成的信号");
        CarLog c = new CarLog(CAR);
        long t = 1000000;
        check(!c.line(raw("14:08:45.000", AVAS, "[signalAdapter][1477]ABM2_VehLgtAccel value:0.098340"), t) && !c.line(raw("14:08:45.000", AVAS, "[onBroadcast][507]onBroadcast msg_code:38084352."), t)
                && !c.line(raw("14:08:45.000", "ExtAudioDriver.49184", "ExtAudioDriver[ExtDriverCore.cpp:115][cmdDispatcher][3]: cmd_mutex locked."), t) && c.heard.isEmpty(), "加速度、心跳、别的程序的「locked」都不当信号");
        check(c.line(raw("14:08:47.500", AVAS, DOOR_LOCK + 1), t) && c.locked && c.line(raw("14:09:00.000", AVAS, DOOR_LOCK + 2), t) && !c.locked
                && !c.line(raw("14:09:01.000", AVAS, DOOR_LOCK + 0), t) && !c.locked, "车门锁：1 是锁着，2 是开着，0 不知道就不理");
        CarLog k = new CarLog(CAR);
        check(k.line(raw("14:08:47.360", HMI, HMI_LOCK + "0,pre=1"), t) && k.locked && k.line(raw("14:08:47.500", AVAS, DOOR_LOCK + 1), t) && k.locked && k.line(raw("14:09:00.000", HMI, HMI_LOCK + "1,pre=0"), t) && !k.locked
                && k.line(raw("14:09:00.100", AVAS, DOOR_LOCK + 2), t) && !k.line(raw("14:09:00.300", HMI, HMI_LOCK + "0,pre=1"), t) && !k.locked, "仪表也会转述，0 是锁着；车门锁自己报过开着以后就只听它的");
        /* 实车锁车那一刻，两行前后差 0.14 秒。开着时车门锁报几还没录到，2、3、0 都得对 */
        String r = "";
        for (int open : new int[]{2, 3, 0}) {
            k = new CarLog(CAR);
            SceneLogic g = new SceneLogic();
            long at = 0;
            for (String s : new String[]{raw("14:00:00.000", HMI, HMI_LOCK + "1,pre=0"), raw("14:08:47.360", HMI, HMI_LOCK + "0,pre=1"), raw("14:08:47.500", AVAS, DOOR_LOCK + 1), raw("14:09:30.000", HMI, HMI_LOCK + "1,pre=0"), raw("14:09:30.140", AVAS, DOOR_LOCK + open)}) {
                k.line(s, at);
                SceneLogic.Snap x = snap(at += 10, "P", 0, 1, true);
                x.locked = k.locked;
                r += g.step(x);
            }
            r += " ";
        }
        check(r.equals("[][lock][][unlock][] [][lock][][unlock][] [][lock][][unlock][] "), "照实车的样子锁一次、开一次：各响一次，锁车是锁车，解锁是解锁：" + r);
        String key = "log:avasSvr slog # [signalAdapter][#]BCM#_DoorLockSts value:#@3";
        check(Boolean.FALSE.equals(CAR.agrees(key, "2", "1")) && Boolean.FALSE.equals(CAR.agrees(key, "2|3", "1")) && Boolean.FALSE.equals(CAR.agrees(key, "0", "1")), "以前照着反的方向学会的，认得出来");
        check(Boolean.TRUE.equals(CAR.agrees(key, "1", "2")) && CAR.agrees(key, "1", "0") == null && CAR.agrees("log:HMI HMI # LockCar=#@1", "1", "0") == null && CAR.agrees("", "", "") == null, "方向一样的、别的信号、没学过的，都不当成反的");
        check(c.line(raw("14:08:49.350", AVAS, "[signalAdapter][1032]PEPS2_SysPowerMod value:2"), t) && c.ignition() == 4 && c.line(raw("14:08:43.500", AVAS, "[signalAdapter][1032]PEPS2_SysPowerMod value:0"), t) && c.ignition() == 1 && new CarLog(CAR).ignition() == -1, "电源：0 断电，2 通电");
        /* 2026-12-27 到 30 实车上见过的每一种，和仪表自己的提醒清单（31 号是没系安全带）逐行对过。最后一个是系着没有 */
        String off = "";
        for (int[] w : new int[][]{{0, 1, 0, 0, 3, 0}, {0, 1, 0, 1, 1, 1}, {0, 1, 1, 0, 2, 1}, {1, 0, 0, 0, 4, 1}, {1, 0, 0, 1, 4, 1}, {1, 0, 1, 0, 4, 1}, {1, 1, 0, 1, 3, 0}, {1, 1, 1, 1, 3, 0}, {1, 1, 1, 0, 3, 0}, {1, 1, 0, 0, 3, 0}, {0, 1, 1, 1, 3, 0}, {0, 1, 0, 1, 3, 0}}) {
            CarLog b = new CarLog(CAR);
            if (!b.line(raw("08:20:07.727", HMI, warn(w[0], w[1], w[2], w[3], w[4])), t) || b.belted != (w[5] == 1) || b.door != (w[0] == 1)) off += Arrays.toString(w);
        }
        check(off.isEmpty(), "安全带看最后那个 value，3 才是没系；门关着时 seatWarn 系没系都是 1：" + off);

        /* 转向灯：一闪一闪的 */
        c = new CarLog(CAR);
        r = "";
        for (int i = 0; i < 6; i++) {
            c.line(raw("14:10:00.000", AVAS, "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:1"), t + i * 700);
            r += c.turn(t + i * 700 + 300);
            c.line(raw("14:10:00.000", AVAS, "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:0"), t + i * 700 + 350);
            r += c.turn(t + i * 700 + 650);
        }
        long end = t + 5 * 700 + 350;
        check(r.equals("222222222222") && c.turn(end + 1000) == 2 && c.turn(end + 1300) == 0 && c.flashing(end + 1300) && !c.flashing(end + 1700) && !c.hazard(end), "左转灯闪着算一直打着，灭了 1.2 秒算关：" + r);
        c = new CarLog(CAR);
        r = "";
        for (int i = 0; i < 6; i++) for (int on = 1; on >= 0; on--) {
            long at = t + i * 700 + (on == 1 ? 0 : 350);
            c.line(raw("14:10:00.000", AVAS, "[signalAdapter][75]R_PBOX1_RTurnLmpSts_R_PBox value:" + on), at);
            c.line(raw("14:10:00.000", AVAS, "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:" + on), at + 12);
            r += c.turn(at + 1) + (c.hazard(at + 300) ? "双" : "-");
        }
        boolean side = false;
        for (long x = t + 3850; x < t + 7000; x += 7) side |= c.turn(x) != 0;
        check(r.equals("0-0-0-0-0-0-0-0双0双0双0双0双") && !side && !c.hazard(t + 5200), "两边一起闪：2.5 秒以后算双闪，开头结尾都不会误当成单边转向：" + r);
        c = new CarLog(CAR);
        c.line(raw("14:08:47.400", AVAS, "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:1"), t);
        c.line(raw("14:08:47.400", AVAS, "[signalAdapter][75]R_PBOX1_RTurnLmpSts_R_PBox value:1"), t);
        c.line(raw("14:08:48.380", AVAS, "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:0"), t + 980);
        c.line(raw("14:08:48.380", AVAS, "[signalAdapter][75]R_PBOX1_RTurnLmpSts_R_PBox value:0"), t + 980);
        boolean any = false;
        for (long x = t; x < t + 4000; x += 50) any |= c.hazard(x) || c.turn(x) != 0;
        check(!any, "锁车、解锁时两边一起闪一下，不当成双闪");

        c = new CarLog(CAR);
        c.line(raw("14:08:43.290", AVAS, avas(0, 0)), t);
        check(c.gear.equals("0") && c.kmh == 0 && !c.prnd, "挡位只有数字，先不猜");
        c.line(raw("14:20:00.000", AVAS, avas(3, 12)), t);
        boolean slow = c.prnd;
        c.line(raw("14:20:10.000", AVAS, avas(3, 26.4)), t);
        check(!slow && c.prnd && CarLog.letter("1", "1", "0").equals("R") && CarLog.letter("0", "1", "0").equals("P") && CarLog.letter("2", "1", "0").equals("N") && CarLog.letter("3", "1", "0").equals("D") && CarLog.letter("5", "1", "0").equals("D"),
                "开过 20 km/h 时是 3、停着是 0，就知道 0 1 2 3 是 P R N D");
        check(CarLog.letter("7", "7", "2").equals("R") && CarLog.letter("5", "7", "2").equals("-") && CarLog.letter("", "7", "2").equals("") && CarLog.letter("解锁", "锁车", "解锁").equals("P"), "不是挨着排的，只认学过的那两个，别的不乱说");
        check(CarLog.age(raw("14:08:47.500", AVAS, "x"), ((14 * 60 + 8) * 60 + 50) * 1000L) == 2500 && CarLog.age(raw("23:59:58.000", AVAS, "x"), 1000) == 3000 && CarLog.age(raw("14:08:47.500", AVAS, "x"), ((14 * 60 + 8) * 60 + 47) * 1000L) == 0 && CarLog.age("没有时间", 5) == -1, "算得出一行日志是多久以前打的，跨零点也对");
    }

    /** 按提示做两遍：四次提示在 12、23、34、45 秒，56 秒收尾 */
    static final long[] CUE = {12000, 23000, 34000, 45000, 56000};
    static SignalMatch.Ev ev(long at, String line) {
        String[] kv = SignalMatch.splitLog(line);
        return new SignalMatch.Ev(at, "log:" + kv[0], kv[1]);
    }

    static void guided() {
        System.out.println("== 跟着提示做两遍");
        Random r = new Random(11);
        List<SignalMatch.Ev> e = new ArrayList<>();
        /* 实车上把人骗过的两样：加速度一直在跳；锁车时灯闪、功放开关，每一步都有 */
        for (int i = 0; i < 400; i++) e.add(ev(200 + i * 140, raw("14:08:45.000", AVAS, "[signalAdapter][1477]ABM2_VehLgtAccel value:0." + new String[]{"098340", "088540", "108140", "078740"}[r.nextInt(4)])));
        for (int i = 0; i < 4; i++) {
            long at = CUE[i] + 2500;
            e.add(ev(at, raw("14:08:47.500", AVAS, DOOR_LOCK + (1 + i % 2))));
            for (int x = 1; x >= 0; x--) e.add(ev(at + 900 - x * 900, raw("14:08:47.400", AVAS, "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:" + x)));
            e.add(ev(at + 100, raw("14:08:47.400", "POWM.77836", "[applyAMPOnOff][76]AMPHandler AMPONOFF ivi mode 9 cluster mode " + r.nextInt(6) + " presleep3sexp 1")));
            e.add(ev(at + 50, raw("14:08:47.360", HMI, HMI_LOCK + i % 2 + ",pre=" + (1 - i % 2))));
        }
        java.util.Collections.sort(e, new java.util.Comparator<SignalMatch.Ev>() { @Override public int compare(SignalMatch.Ev a, SignalMatch.Ev b) { return Long.compare(a.t, b.t); } });
        List<SignalMatch.Hit> h = SignalMatch.match(e, SignalMatch.LOCK, CUE, null);
        String all = "";
        for (SignalMatch.Hit x : h) all += SignalMatch.logText(x.key) + "@" + x.key.replaceFirst(".*@", "") + "=" + x.on + "/" + x.off + " " + Math.round(x.score) + "；";
        check(h.size() == 2 && all.contains("DoorLockSts") && all.contains("lock cur") && !all.contains("Accel") && !all.contains("Turn"), "锁车：只留下真跟着变的两行，加速度和闪灯都筛掉：" + all);
        SignalMatch.Hit d = h.get(0).key.contains("DoorLock") ? h.get(0) : h.get(1), m = d == h.get(0) ? h.get(1) : h.get(0);
        check(d.on.equals("1") && d.off.equals("2") && m.key.endsWith("@2") && m.on.equals("0") && m.off.equals("1"), "锁着、开着分得清；一行里有「现在」和「上一次」两个数时取现在的");
        /* 开始时就已经锁着：第一步没有动静 */
        List<SignalMatch.Ev> f = new ArrayList<>();
        for (int i = 1; i < 4; i++) f.add(ev(CUE[i] + 2500, raw("14:08:47.500", AVAS, DOOR_LOCK + (1 + i % 2))));
        h = SignalMatch.match(f, SignalMatch.LOCK, CUE, null);
        check(h.size() == 1 && h.get(0).on.equals("1") && h.get(0).off.equals("2"), "开始时就已经锁着，也认得出");
        check(SignalMatch.match(e.subList(0, 60), SignalMatch.LOCK, CUE, null).isEmpty(), "什么都没做，就什么都不说");

        /* 倒挡：挡位数字、倒车影像、AVAS 的声音模式都会跟着变，要挑挡位 */
        e.clear();
        for (int i = 0; i < 4; i++) {
            boolean on = i % 2 == 0;
            long at = CUE[i] + 3000;
            e.add(ev(at, raw("14:08:43.290", AVAS, "[writeData][358][AVAS-OTHER]receive mode:" + (on ? 4 : 2) + ", gear:" + (on ? 1 : 0) + ", speed:0.000, speedValid:1, engineRuning:1, power mode:2, powermodValid:1")));
            e.add(ev(at + 200, raw("14:08:43.400", "vt_avm.421944..0", on ? "[avm]start preview" : "[avm]stop preview")));
            e.add(ev(at + 210, raw("14:08:43.400", "vt_avm.421944..0", "[avm] view id " + (on ? 5 : 9))));
        }
        h = SignalMatch.match(e, SignalMatch.REVERSE, CUE, null);
        check(!h.isEmpty() && h.get(0).key.contains("gear:#") && SignalMatch.isGear(h.get(0).key) && h.get(0).on.equals("1") && h.get(0).off.equals("0"), "倒挡：同一行里有好几个数跟着变，挑 gear 后面那个：" + (h.isEmpty() ? "没认出" : h.get(0).key.replaceFirst(".*@", "@") + " = " + h.get(0).on + "/" + h.get(0).off));
        String next = SignalMatch.logValue(h.get(0).key, SignalMatch.splitLog(raw("09:00:00.000", "avasSvr.88", avas(1, 0.5))));
        check("1".equals(next), "第二天倒车，车在动也对得上");
        List<SignalMatch.Ev> only = new ArrayList<>();
        for (SignalMatch.Ev x : e) if (x.key.contains("preview")) only.add(x);
        h = SignalMatch.match(only, SignalMatch.REVERSE, CUE, null);
        check(h.size() == 1 && !SignalMatch.isGear(h.get(0).key) && h.get(0).key.contains("start preview||"), "只有倒车影像开关两句话时，也能配成一对用");
        /* 2026-12-29、30 车主上报的三次：没跟上提示，对得上的信号没有，几千行里总有两句碰巧一先一后 */
        e.clear();
        String[] odd = {"SAFETY.1658|[OnDataChangedSafetyGearCRC][2881]SafetyApplication::OnDataChangedSafetyGearCRC, id : 0, data : 8FB1", "PRO.1650|onClientRecvSignalsMulti 4,0X12ad ; 9,0X1f ;",
                "MIS.127|[printCounterAndReset][90]IPC Messages Counter: 1:2 3:4 total:7", "PRO.1650|onClientRecvSignalsMulti 4,0X12 ; 9,0X1f ;", "LIFECYC.5|[vipHeartbeatTimerHandler][3][4]lifecycle send heartbeat to mcu count: 5 ret: 0", "PRO.1650|onClientRecvSignalsMulti 4,0X1ad ; 9,0X1f ;"};
        for (int i = 0; i < 4; i++) for (int k = i % 2; k < odd.length; k += 2) e.add(ev(CUE[i] + 2000 + k * 100, raw("14:08:43.290", odd[k].substring(0, odd[k].indexOf('|')), odd[k].substring(odd[k].indexOf('|') + 1))));
        for (String what : new String[]{"drive", "lock", "reverse", "belt", "charge"}) {
            String got = "";
            for (SignalMatch.Hit x : SignalMatch.match(e, what, CUE, null)) if (x.sure || x.key.contains("||")) got += x.key + " ";
            for (SignalMatch.Hit x : SignalMatch.rank(e, what, null)) if (x.sure || x.key.contains("||")) got += x.key + " ";
            check(got.isEmpty(), "两句没关系的日志不凑成一对（" + Topic.of(what).name + "）" + got);
        }
        String start = "log:vt_avm slog # [avm]start preview||vt_avm slog # [avm]stop preview", buckle = "log:body slog # cabin: driver buckled||body slog # cabin: driver unbuckled";
        check(SignalMatch.odd("drive", "log:SAFETY SAFETY # [OnDataChangedSafetyGearCRC][#]SafetyApplication::OnDataChangedSafetyGearCRC, id : #, data : #FB#||PRO PRO # onClientRecvSignalsMulti #,#X#d ;")
                && SignalMatch.odd("lock", "log:MIS MIS # [printCounterAndReset][#]IPC Messages Counter: #:# #:# #:# #:# total:#||PRO PRO # onClientRecvSignalsMulti #,#X# ; #,#X# ;")
                && SignalMatch.odd("lock", "log:LIFECYC LIFECYC # [vipHeartbeatTimerHandler][#][#]lifecycle send heartbeat to mcu count: # ret: #||PRO PRO # onClientRecvSignalsMulti #,#X#ad ; #,#X# ;")
                && !SignalMatch.odd("reverse", start) && !SignalMatch.odd("belt", buckle) && !SignalMatch.odd("lock", "log:avasSvr slog # [signalAdapter][#]BCM#_DoorLockSts value:#@3") && !SignalMatch.odd("lock", ""), "以前凑错的认得出来，配得对的不动");
        /* 倒挡：在不在 P 挡也跟着变，不能选它，不然一挂 D 就响倒车 */
        e.clear();
        for (int i = 0; i < 4; i++) {
            e.add(ev(CUE[i] + 2000, raw("14:08:43.290", "WARNING.33", "[callbackchimeData][700]CChimeClient: Gear P status " + i % 2)));
            e.add(ev(CUE[i] + 2050, raw("14:08:43.290", AVAS, LEVER + (i % 2 == 0 ? 7 : 0))));
        }
        h = SignalMatch.match(e, SignalMatch.REVERSE, CUE, null);
        check(!h.isEmpty() && h.get(0).key.contains("LEVER") && h.get(0).on.equals("7"), "倒挡：挑换挡杆的数，不挑「在不在 P 挡」：" + (h.isEmpty() ? "没有" : h.get(0).key));
        /* 安全带 */
        e.clear();
        for (int i = 0; i < 4; i++) {
            int off = i % 2;
            e.add(ev(CUE[i] + 2000, raw("14:16:21.970", HMI, warn(1, off, 1, 1 - off, 3))));
            if (off == 0) e.add(ev(CUE[i] + 2500, raw("14:16:22.470", HMI, warn(1, 0, 1, 0, 4))));
        }
        h = SignalMatch.match(e, SignalMatch.BELT, CUE, null);
        check(!h.isEmpty() && SignalMatch.near(h.get(0).key).contains("seatWarn") && !SignalMatch.near(h.get(0).key).contains("m_") && h.get(0).on.equals("0") && h.get(0).off.equals("1"), "安全带，开着门做：挑 seatWarn，不挑上一次的：" + (h.isEmpty() ? "没认出" : SignalMatch.near(h.get(0).key)));
        h = SignalMatch.match(e, SignalMatch.BELT, CUE, OWN);
        check(!h.isEmpty() && h.get(0).key.endsWith("@6") && h.get(0).on.equals("4") && h.get(0).off.equals("3"), "车型配置里写着看哪个数的，就挑那个：" + (h.isEmpty() ? "没认出" : h.get(0).key));
        /* 2026-12-30 08:20 实车，关着门做的：seatWarn 一直是 1，m_seatWarn 是上一次的，开关一下车门就全反了 */
        e.clear();
        for (int i = 0; i < 4; i++) e.add(ev(CUE[i] + 2000, raw("08:20:07.727", HMI, i % 2 == 0 ? warn(0, 1, 0, 1, 1) : warn(0, 1, 0, 0, 3))));
        for (SignalMatch.Memory mem : new SignalMatch.Memory[]{null, OWN}) {
            h = SignalMatch.match(e, SignalMatch.BELT, CUE, mem);
            check(!h.isEmpty() && h.get(0).key.endsWith("@6") && h.get(0).on.equals("1") && h.get(0).off.equals("3"), "安全带，关着门做：挑 value，不挑上一次的 m_seatWarn" + (mem == null ? "（别的车型）" : "") + "：" + (h.isEmpty() ? "没认出" : h.get(0).key));
        }
        /* 2026-12-30 08:16～08:25 实车：几行一起跟着换挡杆变，配置里写着的那行排第一 */
        String[][] gears = {{"reverse", "7"}, {"drive", "5"}, {"neutral", "6"}};
        for (String[] g : gears) {
            e.clear();
            for (int i = 0; i < 4; i++) {
                boolean on = i % 2 == 0;
                e.add(ev(CUE[i] + 2000, raw("08:16:30.000", AVAS, LEVER + (on ? g[1] : "0"))));
                e.add(ev(CUE[i] + 2030, raw("08:16:30.030", "WARNING.33", "[callbackchimeData][700]CChimeClient: Gear P status " + (on ? 0 : 1))));
                e.add(ev(CUE[i] + 2060, raw("08:16:30.060", "ANIMAI.405559", "[onBroadcast][720]Received gear message,the gear state is 1 and the gear value is " + (on ? 3 : 0) + ", animation playing")));
            }
            h = SignalMatch.match(e, g[0], CUE, OWN);
            boolean last = h.size() == 3 && h.get(2).key.contains("Gear P status");
            check(last && h.get(0).key.contains("LEVER") && h.get(0).on.equals(g[1]), "识别" + g[0] + "：挑换挡杆那行的 " + g[1] + "，「在不在 P 挡」排最后：" + (h.isEmpty() ? "没认出" : h.get(0).key + " " + h.get(0).on));
        }
        check(SignalMatch.noise(raw("14:08:45.000", AVAS, "[signalAdapter][1477]ABM2_VehLgtAccel value:0.1")) && SignalMatch.noise(raw("14:08:45.000", AVAS, "-----ONLINE-----")) && SignalMatch.noise(raw("14:08:45.000", "diag_service.36880", "socket: 20, connect error : No route to host"))
                && !SignalMatch.noise(raw("14:08:45.000", AVAS, "[signalAdapter][1662]BCM3_DoorLockSts value:1")) && !SignalMatch.noise(raw("14:08:45.000", AVAS, avas(1, 0))), "实车上骗过人的几种刷屏日志，识别时不看");
    }

    static SignalMatch.Ev line(long at, String from, String text) { return ev(at, raw("14:10:00.000", from, text)); }
    static List<SignalMatch.Ev> sorted(List<SignalMatch.Ev> e) {
        java.util.Collections.sort(e, new java.util.Comparator<SignalMatch.Ev>() { @Override public int compare(SignalMatch.Ev a, SignalMatch.Ev b) { return Long.compare(a.t, b.t); } });
        return e;
    }
    static String tell(List<SignalMatch.Hit> l) {
        String s = "";
        for (SignalMatch.Hit h : l) s += SignalMatch.logText(h.key) + " " + h.on + "/" + h.off + (h.hold > 0 ? " 等 " + h.hold : "") + " " + Math.round(h.score) + (h.sure ? "" : "?") + "；";
        return s.length() == 0 ? "没认出" : s;
    }
    /** 第 1、3 步打开一盏灯，听到下一句提示过一会才关 */
    static void lamp(List<SignalMatch.Ev> e, String from, String text, int late) {
        for (int w = 0; w < 4; w += 2) for (long t = CUE[w] + 1500; t < CUE[w + 1] + late; t += 700) {
            e.add(line(t, from, text.replace("$", "1")));
            e.add(line(t + 350, from, text.replace("$", "0")));
        }
    }

    static void topics() {
        System.out.println("== 每个场景都能识别");
        String LT = "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:$", RT = "[signalAdapter][75]R_PBOX1_RTurnLmpSts_R_PBox value:$";
        List<SignalMatch.Ev> e = new ArrayList<>();
        lamp(e, AVAS, LT, 1800);
        List<SignalMatch.Hit> h = SignalMatch.match(sorted(e), "left", CUE, null);
        check(h.size() == 1 && h.get(0).sure && h.get(0).key.contains("LTurnLmpSts") && h.get(0).on.equals("1") && h.get(0).off.equals("0") && h.get(0).hold == 1400, "左转灯：一闪一闪的也认得出，灭了 1.4 秒算关：" + tell(h));
        String left = h.get(0).key;
        e.clear();
        for (int w = 0; w < 4; w += 2) for (long t = CUE[w] + 2000; t < CUE[w + 1] + 2500; t += 700) e.add(line(t, "cluster.77", "tick: play turn sound L seq " + t));
        h = SignalMatch.match(sorted(e), "left", CUE, null);
        check(h.size() == 1 && h.get(0).key.endsWith("@*") && h.get(0).on.equals("*") && h.get(0).hold == 1400 && "*".equals(SignalMatch.logValue(h.get(0).key, SignalMatch.splitLog(raw("09:00:00.000", "cluster.5", "tick: play turn sound L seq 88")))), "灯闪一下打一行、没有 0 和 1 的，有这一行就算：" + tell(h));
        e.clear();
        for (int w = 0; w < 4; w += 2) { e.add(line(CUE[w] + 1500, AVAS, "[signalAdapter][9]BCM1_TurnLmpSwtSts value:2")); e.add(line(CUE[w + 1] + 1500, AVAS, "[signalAdapter][9]BCM1_TurnLmpSwtSts value:0")); }
        h = SignalMatch.match(sorted(e), "right", CUE, null);
        check(h.size() == 1 && h.get(0).on.equals("2") && h.get(0).off.equals("0") && h.get(0).hold == 0, "拨杆只报一次位置的也行：" + tell(h));

        /* 双闪：两盏灯一起闪，没有哪一行写着双闪 */
        e.clear();
        lamp(e, AVAS, LT, 1800);
        lamp(e, AVAS, RT, 1800);
        h = SignalMatch.match(sorted(e), "hazard", CUE, null);
        check(!h.isEmpty() && h.get(0).key.contains(SignalMatch.AND) && h.get(0).key.contains("LTurn") && h.get(0).key.contains("RTurn") && h.get(0).sure, "双闪：两盏灯都在闪才算，只看一盏的话打转向灯也会响：" + tell(h));
        check(SignalMatch.parts(h.get(0).key).length == 2 && "avasSvr".equals(SignalMatch.logSource(h.get(0).key)) && SignalMatch.logText(h.get(0).key).contains(" / "), "两盏灯写在一起，拆得开、说得清：" + SignalMatch.logText(h.get(0).key));
        for (int w = 0; w < 4; w++) e.add(line(CUE[w] + 900, "HzrdAlarmSwich.5", "[handle][31]hazard switch state " + (1 - w % 2)));
        h = SignalMatch.match(sorted(e), "hazard", CUE, null);
        check(!h.isEmpty() && h.get(0).key.contains("hazard switch") && h.get(0).on.equals("1") && h.get(0).off.equals("0"), "有一行直接写着双闪的，就用那一行：" + tell(h));
        e.clear();
        lamp(e, AVAS, LT, 9000);                              // 一直没关
        check(SignalMatch.match(sorted(e), "left", CUE, null).isEmpty(), "提示了关掉还在闪，就不算");

        /* 车门：只在打开时打一行；锁也跟着动 */
        e.clear();
        for (int w = 0; w < 4; w += 2) { e.add(line(CUE[w] + 1800, "body.7", "door event: driver opened, seq " + w)); e.add(line(CUE[w] + 1700, AVAS, DOOR_LOCK + 2)); }
        h = SignalMatch.match(sorted(e), "door", CUE, null);
        check(!h.isEmpty() && h.get(0).key.contains("driver opened") && h.get(0).hold == 3000 && h.get(0).sure, "开门只打一行、关门不打的，也能用：" + tell(h));
        check(!Topic.of("lock").once() && SignalMatch.match(sorted(e), "lock", CUE, null).isEmpty(), "锁车不行：只知道锁、不知道开，会一直以为锁着");
        for (int w = 0; w < 4; w++) e.add(line(CUE[w] + 1750, HMI, warn(1 - w % 2, 0, w % 2, 0, 3)));
        h = SignalMatch.match(sorted(e), "door", CUE, null);
        check(!h.isEmpty() && SignalMatch.near(h.get(0).key).contains("doorWarn") && h.get(0).on.equals("1") && h.get(0).off.equals("0"), "开着、关着都报的更好：" + tell(h));

        /* 电源：先断电再通电。一下子好多行都在变 */
        e.clear();
        for (int w = 0; w < 4; w++) {
            boolean off = w % 2 == 0;
            e.add(line(CUE[w] + 2500, AVAS, "[signalAdapter][1032]PEPS2_SysPowerMod value:" + (off ? 0 : 2)));
            e.add(line(CUE[w] + 2600, HMI, "[HardkeyMgr.cpp][88] m_ign_state = " + (off ? 1 : 0) + " cur_ign_state= " + (off ? 0 : 1)));
            e.add(line(CUE[w] + 2700, "POWM.77836", "[applyAMPOnOff][76]AMPHandler AMPONOFF ivi mode 9 cluster mode " + (off ? 3 : 6) + " presleep3sexp 1"));
            e.add(line(CUE[w] + 2800, "vt_avm.421944..0", off ? "[VTHMI_SetKeysts][90]power_off update" : "[VTHMI_SetKeysts][90]power_on update"));
        }
        h = SignalMatch.match(sorted(e), "power", CUE, null);
        check(h.size() >= 3 && h.get(0).key.contains("SysPowerMod") && h.get(0).on.equals("0") && h.get(0).off.equals("2") && !h.get(0).key.contains("AMP"), "电源：断电是 0，通电是 2，功放跟着开关的那行排在后面：" + tell(h));

        /* 前进挡：从 P 挂到 D 会路过 R 和 N */
        e.clear();
        for (int w = 0; w < 4; w++) for (int i = 0; i < 4; i++) e.add(line(CUE[w] + 2000 + i * 120, AVAS, avas(w % 2 == 0 ? i : 3 - i, 0)));
        h = SignalMatch.match(sorted(e), "drive", CUE, null);
        check(!h.isEmpty() && h.get(0).on.equals("3") && h.get(0).off.equals("0") && SignalMatch.isGear(h.get(0).key), "前进挡：路过倒挡、空挡不影响：" + tell(h));
        e.clear();
        for (int w = 0; w < 4; w++) e.add(line(CUE[w] + 2000, AVAS, avas(w % 2 == 0 ? 2 : 0, 0)));
        h = SignalMatch.match(sorted(e), "neutral", CUE, null);
        check(!h.isEmpty() && h.get(0).on.equals("2") && h.get(0).off.equals("0"), "空挡：" + tell(h));

        /* 充电枪：跟着变的还有充电提示音、手机无线充电 */
        e.clear();
        for (int w = 0; w < 4; w++) {
            int on = 1 - w % 2;
            e.add(line(CUE[w] + 5000, AVAS, "[signalAdapter][771]OBC1_ChrgCnctrSts value:" + on));
            e.add(line(CUE[w] + 5100, "audio.9", "ChargeShutMode = " + on));
            e.add(line(CUE[w] + 5200, "BACKLIGHT.12", "set level " + on));
        }
        h = SignalMatch.match(sorted(e), "charge", CUE, null);
        check(!h.isEmpty() && h.get(0).key.contains("ChrgCnctrSts") && h.get(0).on.equals("1") && h.get(0).score - h.get(1).score > 20, "充电枪：" + tell(h));

        /* 两遍的数不一样、第一遍没做成 */
        e.clear();
        int[] lock = {2, 1, 3, 1};              // 换一辆车，方向可能是反的，学出来是什么就是什么
        for (int w = 0; w < 4; w++) { e.add(line(CUE[w] + 2000, AVAS, DOOR_LOCK + lock[w])); e.add(line(CUE[w] + 2000, AVAS, "[idle][5]load " + lock[w])); }
        h = SignalMatch.match(sorted(e), "lock", CUE, null);
        check(h.size() == 1 && h.get(0).on.equals("2|3") && h.get(0).off.equals("1") && h.get(0).sure, "遥控锁是 2、按键锁是 3，两个都算锁上；名字不像的不敢这么猜：" + tell(h));
        e.clear();
        for (int w = 1; w < 4; w++) e.add(line(CUE[w] + 2000, AVAS, DOOR_LOCK + (w == 2 ? 1 : 2)));
        e.add(0, line(500, AVAS, DOOR_LOCK + 2));
        h = SignalMatch.match(sorted(e), "lock", CUE, null);
        check(h.size() == 1 && !h.get(0).sure && h.get(0).on.equals("1"), "第一遍没做成的，只列出来让人挑，不自己用上：" + tell(h));

        /* 记过的：好的加分，不对的减分，别人正用着的不要 */
        e.clear();
        for (int w = 0; w < 4; w++) { e.add(line(CUE[w] + 2000, "a.1", "xx yy " + w % 2)); e.add(line(CUE[w] + 2100, "b.1", "zz ww " + w % 2)); }
        final String[] good = {"b"};
        SignalMatch.Memory mem = new SignalMatch.Memory() { @Override public double of(String topic, SignalMatch.Hit x) { return x.key.startsWith("log:" + good[0]) ? 40 : -30; } };
        h = SignalMatch.match(sorted(e), "door", CUE, mem);
        String first = h.get(0).key;
        good[0] = "a";
        check(first.startsWith("log:b ") && SignalMatch.match(e, "door", CUE, mem).get(0).key.startsWith("log:a "), "分不出来的时候，记忆库里确认过的排前面");

        /* 电量 */
        e.clear();
        String[] rows = {"HMI.1163337|[EvPage.cpp][20] soc=63 range=88", "ev.3|BMS1_BattSOC value:632", "HMI.1163337|page index 63", "avasSvr.1749122|[signalAdapter][3]ECM_X value:7", "body.3|temp 63.5 volt 12.6"};
        for (String r : rows) e.add(line(100, r.substring(0, r.indexOf('|')), r.substring(r.indexOf('|') + 1)));
        h = SignalMatch.number(sorted(e), 63, null);
        check(h.size() >= 3 && h.get(0).key.contains("soc=") && h.get(0).key.endsWith("@2") && h.get(0).scale == 1 && h.get(1).key.contains("BattSOC") && h.get(1).scale == 0.1 && SignalMatch.percent("587", 0.1) == 59 && SignalMatch.percent("250", 1) == -1, "电量：仪表上写 63，报 63 的、报 632 的都找得到：" + tell(h));
        check(SignalMatch.scale("0.63", 63) == 100 && SignalMatch.scale("0x3F", 63) == 1 && SignalMatch.scale("64", 63) == 0 && SignalMatch.scale("x", 63) == 0, "电量还可能写成 0.63、0x3F");

        /* 每个场景都有对应的信号，每种信号的提示音都在 */
        String lack = "";
        for (String k : new String[]{"lock", "unlock", "reverse", "belt", "low", "left", "right", "drive", "park", "start", "off", "neutral", "hazard", "door", "charge"}) if (Topic.of(Topic.ofScene(k)) == null) lack += k + " ";
        for (Topic t : Topic.ALL) for (String c : new String[]{t.cueOne, t.cueTwo}) for (String n : new String[]{"", "2"})
            if (c.length() > 0 && !new java.io.File("assets/say/cue/" + c + n + ".ogg").exists()) lack += c + n + ".ogg ";
        check(lack.length() == 0, "每个场景都有对应的信号，每句提示音都在：" + lack);

        /* 给 AI 看的 */
        e.clear();
        for (int w = 0; w < 4; w++) { e.add(line(CUE[w] + 2000, AVAS, "[signalAdapter][1662]BCM3_XqSts value:" + (w % 2 == 0 ? 2 : 1))); }
        lamp(e, AVAS, LT, 1800);
        e.add(line(13000, "a.1", "door misc 5"));
        e.add(line(15000, "a.1", "door misc 6"));
        List<String[]> ask = SignalMatch.brief(sorted(e), "lock", CUE, null, 80);
        String all = "";
        for (String[] a : ask) all += SignalMatch.logText(a[0]) + "｜" + a[1] + "；";
        check(all.contains("XqSts value｜14.0=2 25.0=1 36.0=2 47.0=1") && all.contains("…共变了") && all.contains("door misc"), "给 AI 的单子：什么时候变成多少，名字像但对不上的也在：" + all);
        SignalMatch.Hit c = SignalMatch.check(e, "lock", CUE, null, "log:avasSvr slog # [signalAdapter][#]BCM#_XqSts value:#@3", "2", "1");
        SignalMatch.Hit m = SignalMatch.check(e, "lock", CUE, null, "log:a slog # door misc #@1", "5", "6");
        check(c != null && c.sure && c.on.equals("2") && c.off.equals("1") && m != null && !m.sure && m.gapMs == 2000 && SignalMatch.check(e, "lock", CUE, null, "log:a slog # door misc #@1", "9", "6") == null && SignalMatch.check(e, "lock", CUE, null, "log:没有的@1", "1", "0") == null, "AI 挑的要拿记录核一遍：对得上的直接用，记录里没有的不认");
    }

    /** 从 t 开始闪 n 下，亮 350 灭 350。@return 最后一下灭掉的时刻 */
    static long blink(Sig[] s, int[] part, long t, int n) {
        for (int i = 0; i < n; i++, t += 700) for (int k = 0; k < s.length; k++) { s[k].set(part[k], "1", t); s[k].set(part[k], "0", t + 350); }
        return t - 350;
    }

    static void learned() {
        System.out.println("== 学会的信号怎么用");
        Sig l = new Sig("left", "log:a L:#@0", "1", "0", false, 1400, 1), r = new Sig("right", "log:a R:#@0", "1", "0", false, 1400, 1);
        check(l.state(1000) == null && l.known(1000) == Boolean.FALSE && Sig.turn(l, null, -1, false, 1000) == 0, "转向灯没听到过就是没打");
        long t = blink(new Sig[]{l}, new int[]{0}, 10000, 2);
        check(Sig.turn(l, null, -1, false, t) == 0, "只学过左边：闪一两下不算，可能是锁车时两边一起闪");
        l.forget();
        t = blink(new Sig[]{l}, new int[]{0}, 20000, 3);
        check(Sig.turn(l, null, -1, false, t) == 2 && Sig.turn(l, null, -1, false, t + 1300) == 2 && Sig.turn(l, null, -1, false, t + 1500) == 0 && l.live(t + 1500) && !l.live(t + 1900), "闪到第三下就算左转，停了 1.4 秒算关掉");
        l.set(0, "1", 30000);
        check(Sig.turn(l, r, -1, false, 30100) == 0 && Sig.turn(l, r, -1, false, 30250) == 2, "两边都学过的，等 0.2 秒看看另一边亮不亮就行");
        l.forget();
        t = blink(new Sig[]{l, r}, new int[]{0, 0}, 40000, 2);
        check(!Sig.both(l, r, t) && Sig.turn(l, r, -1, false, t) == 0, "两边一起闪两下，不是转向，也不是双闪");
        t = blink(new Sig[]{l, r}, new int[]{0, 0}, t + 350, 3);
        check(Sig.both(l, r, t) && Sig.turn(l, r, -1, false, t) == 0, "一起闪够 2.5 秒就是双闪");
        check(Sig.turn(null, r, 2, false, t + 3000) == 2 && Sig.turn(null, r, 0, false, t + 3000) == 0, "没学过的那一边，听别的来源的");

        Sig h = new Sig("hazard", "log:a L:#@0&&log:a R:#@0", "1&&1", "0&&0", false, 1400, 1);
        t = blink(new Sig[]{h}, new int[]{0}, 10000, 8);
        check(Boolean.FALSE.equals(h.state(t)), "双闪看两盏灯：只有左边闪，不算");
        h.forget();
        t = blink(new Sig[]{h, h}, new int[]{0, 1}, 20000, 2);
        boolean early = Boolean.TRUE.equals(h.state(t));
        t = blink(new Sig[]{h, h}, new int[]{0, 1}, t + 350, 3);
        check(!early && Boolean.TRUE.equals(h.state(t)) && Boolean.FALSE.equals(h.state(t + 1500)), "两盏一起闪够 2.5 秒才算，停了就算关掉");
        Sig hz = new Sig("hazard", "log:a hazard:#@0", "1", "0", false, 0, 1);
        hz.set(0, "1", t);
        boolean lost = !hz.recent(t + 91000);
        hz.set(0, "1", t + 89000);
        check(lost && hz.recent(t + 91000), "学过的双闪开关不能用旧读数一直响，相同的新读数仍算数");

        Sig d = new Sig("door", "log:a door opened@*", "*", "", false, 3000, 1), p = new Sig("door", "prop:16400b00:1", "1", "0", false, 0, 1), s = new Sig("door", "log:a door #@0", "1", "0", true, 0, 1);
        check(d.known(1) == Boolean.FALSE && p.known(1) == null && s.known(1) == null && d.set(0, "*", 5000) && Boolean.TRUE.equals(d.state(5100)) && Boolean.FALSE.equals(d.state(8001)), "只在开门时打一行的：听到算开，过 3 秒算关；属性和反复打印的，没读到就是不知道");
        Sig k = new Sig("lock", "log:a lock:#@0", "2|3", "1", false, 0, 1);
        k.set(0, "3", 1);
        Boolean a = k.state(1);
        k.set(0, "0", 2);
        Boolean b = k.state(2);
        k.set(0, "1", 3);
        check(Boolean.TRUE.equals(a) && Boolean.TRUE.equals(b) && Boolean.FALSE.equals(k.state(3)) && k.first(), "两种锁法都算锁上；认不出的数字不理会，还是原来的样子");

        Map<String, Sig> g = new HashMap<String, Sig>();
        Sig rev = new Sig("reverse", "log:a gear:#@0", "1", "0", false, 0, 1), drv = new Sig("drive", "log:a gear:#@0", "3", "0", false, 0, 1), cam = new Sig("reverse", "log:a camera:#@0", "1", "0", false, 0, 1);
        check(Sig.gear(g, 1, true).isEmpty(), "没学过挡位就是不知道");
        g.put("reverse", rev);
        String got = Sig.gear(g, 1, true);
        for (String v : new String[]{"0", "1", "2", "3"}) { rev.set(0, v, 1); got += Sig.gear(g, 1, true); }
        check(got.equals("PRND"), "倒挡是 1、P 是 0 的，能推出 N 和 D：" + got);
        g.clear();
        g.put("drive", drv);
        got = "";
        for (String v : new String[]{"0", "1", "2", "3"}) { drv.set(0, v, 1); got += Sig.gear(g, 1, true); }
        check(got.equals("P--D"), "只学过 D 的，P 和 D 认得，中间两个不敢说：" + got);
        g.put("reverse", cam);
        drv.set(0, "1", 2);
        cam.set(0, "1", 2);
        got = Sig.gear(g, 2, true);
        cam.set(0, "0", 3);
        drv.set(0, "0", 3);
        got += Sig.gear(g, 3, true);
        check(got.equals("RP"), "倒车影像开了是 R，关了听别的信号说是什么挡：" + got);
        check(l.same(new Sig("left", "log:a L:#@0", "1", "0", true, 1400, 1)) && !l.same(r) && !l.same(null), "换了信号才从头开始认");
    }

    /** 四个门、后备箱、车窗：配置里认得的，和只有编号的总线信号怎么识别 */
    static void places() {
        System.out.println("== 四个门、后备箱、车窗");
        CarLog c = new CarLog(CAR);
        long t = 1000;
        String r = "";
        for (String[] x : new String[][]{{AVAS, DRIVER + 1}, {AVAS, "[signalAdapter][103]BCM1_PassengerDoorSts value:1"}, {AVAS, "[signalAdapter][110]BCM1_RRDoorSts value:1"}, {AVAS, TRUNK + 1}, {PRO, doors(0, 0, 1, 0)}}) {
            c.line(raw("08:43:01.270", x[0], x[1]), t += 1000);
            for (String k : Topic.PARTS) r += Boolean.TRUE.equals(c.open(k)) ? k + " " : "";
            r += "| ";
        }
        check(r.equals("doorfl | doorfl doorfr | doorfl doorfr doorrr | doorfl doorfr doorrr trunk | doorrl trunk | ") && c.open("winfl") == null && c.heard.containsAll(java.util.Arrays.asList("doorfl", "doorrl", "trunk")), "哪个门、后备箱开着都分得清，左后车门只有总线那一行报：" + r);
        check(c.line(raw("08:43:06.933", PRO, doors(0, 0, 0, 0)), t) && !c.open("doorrl") && c.door == null, "都关上了；仪表那个「有门开着」不归它管");
        String[] a = SignalMatch.splitLog("Dec 29 08:43:09.848 PRO.1622139 PRO 0 broadcast 3866704,0 1 ;"), b = SignalMatch.splitLog("Dec 29 08:43:09.848 PRO.1622139 PRO 0 broadcast 3866650,0 1 ;");
        check(a[0].equals("PRO PRO # broadcast 3866704,0 # ;") && a[1].equals("0,1") && !a[0].equals(b[0]) && SignalMatch.logName("log:" + a[0] + "@1").equals("信号 3866704") && "PRO".equals(SignalMatch.logSource("log:" + a[0] + "@1")), "总线信号按编号分开，不同编号不再混在一起：" + a[0]);
        check("on".equals(CAR.says("doorrl", "log:PRO PRO # broadcast 65578,0 # # # # # # # # -# ;@5", "1")) && CAR.says("doorrl", "log:PRO PRO # broadcast 65579,0 # # # # # # # # -# ;@5", "1") == null, "识别出来的左后车门和配置里是同一行，看得出来");

        /* 车窗：总线上报开到哪里，一路在变；别的编号也在跳 */
        List<SignalMatch.Ev> e = new ArrayList<>();
        Random n = new Random(3);
        for (int i = 0; i < 300; i++) { e.add(line(200 + i * 190, PRO, "broadcast 3997716,0 -" + n.nextInt(40) + ".200000 ;")); e.add(line(260 + i * 190, PRO, "broadcast 4194329,0 " + (1000 + i) + " ;")); }
        for (int w = 0; w < 4; w++) for (int s = 0; s <= 5; s++) e.add(line(CUE[w] + 1500 + s * 600, PRO, "broadcast 3866999,0 " + (w % 2 == 0 ? s * 20 : 100 - s * 20) + " ;"));
        List<SignalMatch.Hit> h = SignalMatch.match(sorted(e), "winfl", CUE, null);
        check(!h.isEmpty() && h.get(0).sure && h.get(0).key.endsWith(" # broadcast 3866999,0 # ;@1") && h.get(0).on.equals("100") && h.get(0).off.equals("0"), "车窗：一路在变也认得出，是哪个编号：" + tell(h));
        Sig x = new Sig("winfl", h.get(0).key, h.get(0).on, h.get(0).off, true, 0, 1), d = new Sig("doorfl", "log:a d:#@0", "1", "0", false, 0, 1);
        r = "";
        for (String v : new String[]{"0", "35", "100", "20", "0"}) { x.set(0, v, 1); r += Boolean.TRUE.equals(x.state(1)) ? "开" : "关"; }
        for (String v : new String[]{"0", "1", "3", "0", "3"}) { d.set(0, v, 1); r += Boolean.TRUE.equals(d.state(1)) ? "开" : "关"; }
        check(r.equals("关开开开关关开开关关"), "车窗不是全关就算开着；车门只认识别时的那两个数：" + r);
        /* 第二回没开到底 */
        e.clear();
        int[] to = {100, 0, 60, 0};
        for (int w = 0; w < 4; w++) for (int s = 1; s <= 5; s++) e.add(line(CUE[w] + 1500 + s * 600, AVAS, "[signalAdapter][9]BCM5_DrvWinPosn value:" + ((w == 0 ? 0 : to[w - 1]) * (5 - s) + to[w] * s) / 5));
        h = SignalMatch.match(sorted(e), "winfl", CUE, null);
        check(!h.isEmpty() && h.get(0).sure && h.get(0).off.equals("0") && h.get(0).on.equals("100|60"), "两回开得不一样大也行：" + tell(h));
        /* 只报开、关两种样子的 */
        e.clear();
        for (int w = 0; w < 4; w++) e.add(line(CUE[w] + 1800, PRO, "broadcast 3866672,0 " + (1 - w % 2) + " ;"));
        h = SignalMatch.match(sorted(e), "hood", CUE, null);
        check(h.size() == 1 && h.get(0).sure && h.get(0).on.equals("1") && h.get(0).off.equals("0"), "引擎盖这种只有 0 和 1 的：" + tell(h));
        e.clear();
        for (int i = 0; i < 300; i++) e.add(line(200 + i * 190, PRO, "broadcast 3997716,0 " + n.nextInt(6) + " ;"));
        check(SignalMatch.match(sorted(e), "winfl", CUE, null).isEmpty(), "没有动过车窗，只有别的数在乱跳：不硬凑");
        for (String k : Topic.PARTS) if (Topic.of(k) == null || Topic.of(k).once()) check(false, k + " 关上了也得知道");
    }

    static void sceneLog() {
        System.out.println("== 从车外日志触发");
        SceneLogic l = new SceneLogic();
        l.explicitLock = true;
        SceneLogic.Snap a = snap(0, "", 0, -1, true), b = snap(1, "", 0, -1, true), c = snap(5, "", 0, -1, true), d = snap(9, "", 0, -1, false);
        String r = play(l, a);
        l.before(false, -1, null);
        b.locked = true; c.locked = false; d.locked = false;
        r += "|" + play(l, b, c, d);
        check(r.equals("|lock@1 unlock@5"), "头一回听到锁车就响；报得出车门锁的车，断电黑屏不当成锁车：" + r);
        l = new SceneLogic();
        a = snap(0, "", 0, -1, true); b = snap(1, "", 0, -1, true); b.locked = true;
        play(l, a);
        l.settle(b);
        c = snap(3, "", 0, -1, true); c.locked = true; d = snap(9, "", 0, -1, true); d.locked = false;
        check(play(l, c, d).equals("unlock@9"), "刚接上时翻出来的旧日志只当成现在的样子，不响");
        l = new SceneLogic();
        SceneLogic.Snap[] s = {snap(0, "P", 0, 4, true), snap(5, "D", 8, 4, true), snap(8, "D", 20, 4, true), snap(60, "P", 0, 4, true), snap(62, "P", 0, 4, true), snap(80, "P", 0, 1, true), snap(90, "P", 0, 1, true)};
        boolean[] on = {false, false, true, true, false, true, false};
        for (int i = 0; i < s.length; i++) s[i].locked = on[i];
        r = play(l, s);
        check(only("lock", r).equals("lock@80") && only("unlock", r).equals("unlock@90"), "开起来自己落锁、停下自己打开不响，人锁的才响：" + r);
        l = new SceneLogic();
        a = snap(0, "", 0, -1, true); b = snap(1, "", 0, 4, true);
        play(l, a);
        l.before(null, 1, null);
        check(play(l, b).equals("start@1"), "头一回听到通电就算启动");
        l = new SceneLogic();
        a = snap(0, "P", 0, 4, true); b = snap(9, "R", 0, 4, true); c = snap(12, "-", 0, 4, true); d = snap(20, "R", 0, 4, true);
        r = play(l, a, b);
        boolean ring = holds(l, "reverse");
        r += "|" + play(l, c);
        check(only("reverse", r).startsWith("reverse@9") && ring && !holds(l, "reverse") && play(l, d).contains("reverse@20"), "只认得倒挡的车：挂上就响，换成别的挡就停");
    }

    /** 照 CarState 的样子听一辆车：一行行喂进去，中间每秒看一次。时间都是秒 */
    private static final class Ride {
        final CarLog c = new CarLog(CAR);
        final SceneLogic l = new SceneLogic();
        final StringBuilder out = new StringBuilder();
        /** 从这一刻算起。真的钟不会是 0，翻旧日志时会往前减 */
        static final long ZERO = 100000000;
        long t = ZERO;
        /** 学来的那个信号现在说是哪个挡，空 = 没学过，看日志里现成的 */
        String learned = "";
        /** 识别出来的那几处（车窗）现在开着的，配置里认得的不写在这 */
        final java.util.Set<String> mine = new java.util.LinkedHashSet<String>();
        /** 车机刚开机，听了还不到 20 秒：头一回听到的样子不当成刚变的，除非灯也跟着闪了 */
        boolean boot;
        Ride(boolean powerSure) { l.explicitLock = true; l.powerSure = powerSure; look(0); }
        private SceneLogic.Snap now(long old) {
            SceneLogic.Snap s = new SceneLogic.Snap();
            s.now = t;
            s.old = old;
            s.gear = learned.length() > 0 ? learned : c.heard.contains("lever") ? c.lever() : c.prnd ? CarLog.letter(c.gear, "1", "0") : "";
            s.kmh = Math.max(0, c.kmh);
            s.flashAt = c.flashAt;
            s.ignition = c.ignition();
            s.locked = c.locked;
            s.guard = c.guard;
            s.guardAt = c.guardAt;
            s.door = Boolean.TRUE.equals(c.door);
            s.charge = c.charge;
            s.battery = c.battery;
            s.belted = c.belted == null ? Boolean.TRUE : c.belted;
            s.turn = 0;
            s.open = new ArrayList<String>();
            for (String k : Topic.PARTS) if (Boolean.TRUE.equals(c.open(k)) || mine.contains(k)) s.open.add(k);
            if (mine.contains("door")) s.open.add("door");
            return s;
        }
        private void look(long old) {
            for (String k : l.step(now(old))) out.append(out.length() > 0 ? " " : "").append(k).append('@').append((t - ZERO) / 1000);
            if (c.kmh > 5) c.locked = null;
        }
        Ride to(double sec) {
            long x = ZERO + (long) (sec * 1000);
            while (t + 1000 <= x) { t += 1000; look(0); }
            t = Math.max(t, x);
            return this;
        }
        /** 学来的那个信号变了 */
        Ride gear(double sec, String g) { to(sec); learned = g; look(0); return this; }
        /** 识别出来的这一处开了、关了 */
        Ride part(double sec, String k, boolean open) { to(sec); if (open) mine.add(k); else mine.remove(k); look(0); return this; }
        /** 刚锁了车、有没关好的，正等着：CarState 每 0.2 秒看一次 */
        Ride fast(double sec) {
            long x = ZERO + (long) (sec * 1000);
            while (t + 200 <= x) { t += 200; look(0); }
            return this;
        }
        /** 两边的灯一起亮、一起灭 */
        Ride lamps(double on, double off) { return at(on, AVAS, LEFT + 1).at(on + 0.004, AVAS, RIGHT + 1).at(off, AVAS, LEFT + 0).at(off + 0.004, AVAS, RIGHT + 0); }
        /** 刚打的一行 */
        Ride at(double sec, String from, String text) {
            to(sec);
            Boolean was = c.locked, gun = c.charge;
            c.line(raw("14:00:00.000", from, text), t);
            l.guarded(c.heard.contains("guard"));
            if (was == null && c.locked != null && (!boot || c.flashAt > 0 && t - c.flashAt <= LockRule.FLASH)) l.before(!c.locked, -1, null);
            if (gun == null && c.charge != null && !boot) l.before(null, -1, !c.charge);
            look(0);
            return this;
        }
        /** 刚接上时翻出来的一行，是 ago 秒前打的 */
        Ride old(double ago, String from, String text) {
            c.line(raw("14:00:00.000", from, text), t - (long) (ago * 1000));
            l.guarded(c.heard.contains("guard"));
            if (ago > 8) l.settle(now(0)); else look((long) (ago * 1000));
            return this;
        }
        String got(String... keys) { StringBuilder b = new StringBuilder(); for (String k : keys) { String s = only(k, out.toString()); b.append(b.length() > 0 && s.length() > 0 ? " " : "").append(s); } return b.toString(); }
    }

    /** 2026-12-28 有人反馈：开起来自动落锁，车外也响锁车音。那时手里的车速、挡位还是半分钟前停着的样子 */
    static void whoLocked() {
        System.out.println("== 是人在锁车，还是车自己落的锁");
        Ride r = new Ride(true).old(60, AVAS, DOOR_LOCK + 3).at(2, AVAS, POWER + 2).at(5, AVAS, avas(0, 0)).at(21, AVAS, DOOR_LOCK + 1).to(30);
        check(r.got("lock").isEmpty() && r.got("auto:lock").equals("auto:lock@25"), "起步十几秒自动落锁，车速还是半分钟前的 0：不响，记一笔「车自己落的锁」：" + r.out);
        r.at(35, AVAS, avas(5, 42)).at(65, AVAS, avas(5, 60)).at(95, AVAS, avas(0, 0)).at(100, AVAS, DOOR_LOCK + 3);
        check(r.got("lock", "unlock").isEmpty(), "停好车自动开锁，也不响：" + r.out);
        r.at(103, AVAS, POWER + 0).at(112, HMI, HMI_LOCK + "0,pre=1").at(112.14, AVAS, DOOR_LOCK + 1).to(130);
        check(r.got("lock").equals("lock@112") && r.got("unlock").isEmpty(), "熄火、下车、锁车：马上响，只响一次：" + r.out);
        r.at(140, AVAS, DOOR_LOCK + 3);
        check(r.got("unlock").equals("unlock@140"), "回来解锁也响：" + r.out);

        r = new Ride(true).at(1, AVAS, DOOR_LOCK + 3).at(2, AVAS, POWER + 2).at(40, AVAS, DOOR_LOCK + 1).at(41.6, AVAS, POWER + 0).to(50);
        check(r.got("lock").equals("lock@41") && r.got("auto:lock").isEmpty(), "上了锁才自己断电的车：断电那一下就响：" + r.out);
        r = new Ride(true).old(60, AVAS, DOOR_LOCK + 3).at(2, AVAS, POWER + 2).at(40, AVAS, DOOR_LOCK + 1).at(42, AVAS, DOOR_LOCK + 3).at(43, AVAS, POWER + 0).to(60);
        check(r.got("lock", "unlock").isEmpty(), "坐在车里按上锁、又按开，再熄火：都不响：" + r.out);
        r = new Ride(true).at(1, AVAS, POWER + 2).at(40, AVAS, DOOR_LOCK + 1).to(300).at(301, AVAS, POWER + 0).to(320);
        check(r.got("lock").isEmpty(), "落锁很久以后才熄火，不会这时候突然响：" + r.out);

        /* 有实时车速的车：场景也用它，不用等半分钟一次的那行 */
        r = new Ride(true).at(1, AVAS, POWER + 2).at(2, AVAS, avas(5, 31)).at(3, AVAS, LEVER + 5).at(9, AVAS, SPEED + "29.418751");
        boolean quick = r.c.kmh > 29 && r.c.kmh < 30 && r.c.pace == r.c.kmh;
        r.at(12, AVAS, SPEED + "0.000000").at(13, AVAS, LEVER + 0).at(16, HMI, warn(0, 1, 0, 0, 3)).to(40);
        check(quick && r.c.kmh == 0 && r.got("belt").isEmpty(), "车速用最新报的那个：" + r.c.kmh + " " + r.out);
        r = new Ride(true).at(1, AVAS, POWER + 2).at(2, AVAS, LEVER + 5).at(3, AVAS, avas(5, 31)).at(5, HMI, warn(0, 1, 0, 0, 3)).at(20, AVAS, LEVER + 0).to(33).at(33, AVAS, avas(0, 0)).to(50);
        check(r.got("belt").equals("belt@6") || r.got("belt").split(" ").length == 1, "没有实时车速的车，挂 P 后也只响过一次：" + r.got("belt"));

        /* 2026-12-30 07:43～07:56 实车：系好了安全带，中途开关过一次车门，一挂 D 还是提醒 */
        r = new Ride(true).at(1, AVAS, POWER + 2).at(2, AVAS, LEVER + 0).at(3, HMI, warn(1, 1, 0, 0, 3)).at(8, HMI, warn(0, 1, 1, 1, 3)).at(16, HMI, warn(0, 1, 0, 1, 1)).at(20, AVAS, LEVER + 5).at(24, AVAS, SPEED + "31.5").to(60);
        r.at(61, AVAS, SPEED + "0.000000").at(62, AVAS, LEVER + 0).at(70, HMI, warn(1, 0, 0, 0, 4)).at(75, HMI, warn(0, 1, 1, 0, 2)).at(80, AVAS, LEVER + 7).at(86, AVAS, LEVER + 5).at(90, AVAS, SPEED + "28.0").to(140);
        String quiet = r.got("belt");
        r.at(150, HMI, warn(0, 1, 0, 0, 3)).to(200);
        check(quiet.isEmpty() && r.got("belt").matches("belt@15\\d"), "系着安全带，开关过车门再走也不提醒；路上真解开了才提醒：" + quiet + " / " + r.got("belt"));
        /* 2026-12-30 08:15～08:30 实车：挂 D、挂 N 不经过 R，都响倒车 */
        r = new Ride(true).at(1, AVAS, POWER + 2).at(2, AVAS, LEVER + 0).at(10, AVAS, LEVER + 5).at(10.05, "WARNING.33", "[callbackchimeData][700]CChimeClient: Gear P status 0").at(20, AVAS, LEVER + 0).at(20.05, "WARNING.33", "[callbackchimeData][700]CChimeClient: Gear P status 1").at(30, AVAS, LEVER + 6).at(30.05, "WARNING.33", "[callbackchimeData][700]CChimeClient: Gear P status 0").to(40);
        check(r.got("reverse").isEmpty() && r.got("drive").startsWith("drive@1") && r.got("neutral").startsWith("neutral@3"), "挂 D 只算起步，挂 N 只算空挡，都不算倒车：" + r.out);

        r = new Ride(true).at(21, AVAS, avas(0, 0)).at(33, AVAS, DOOR_LOCK + 1).to(40);
        check(r.got("lock").isEmpty() && r.c.ignition() == 4, "软件是更新完重开的，没赶上通电那一行：从 30 秒一次的那行里也知道通着电：" + r.out);
        r = new Ride(true).at(21, AVAS, avas(0, 0, 0)).at(33, AVAS, DOOR_LOCK + 1).to(40);
        check(r.got("lock").equals("lock@33") && r.c.ignition() == 1, "那行里写着断了电，锁车照响：" + r.out);
        r = new Ride(false);
        r.c.power = 2;
        r.to(30).at(33, AVAS, DOOR_LOCK + 1).to(40);
        check(r.got("lock").equals("lock@33"), "从来不报断电的车，不拿电源判断，照旧响：" + r.out);
    }

    /** 防盗那一行，实车上是这样打的 */
    static String theft(int v) { return "[callbackchimeData][597]CChimeClient:BCM3_345 CAN timeoutflag:0, AntitheftSts_flag:0, AntitheftSts:" + v + " !"; }
    static final String WARN = "WARNING.1163310";

    /** 光看车门锁会认错，要和防盗对得上。时间都照 2026-12-27 实车日志，那几次原厂的锁车音也响了 */
    static void manySignals() {
        System.out.println("== 几个信号对得上才算锁车、解锁");
        Ride r = new Ride(true).old(60, WARN, theft(0)).old(60, AVAS, DOOR_LOCK + 3).old(60, AVAS, POWER + 2);
        r.at(4.70, AVAS, POWER + 0).at(4.79, WARN, theft(0)).at(4.92, AVAS, DOOR_LOCK + 3).at(4.96, WARN, theft(0))
                .at(8.94, WARN, theft(2)).at(8.99, WARN, theft(2)).at(9.00, HMI, HMI_LOCK + "0,pre=1").at(9.14, AVAS, DOOR_LOCK + 1).at(9.16, WARN, theft(2))
                .at(10.87, WARN, theft(0)).at(10.89, AVAS, POWER + 2).at(11.98, WARN, theft(0)).at(12.10, WARN, theft(0)).at(12.12, AVAS, DOOR_LOCK + 3).to(30);
        check(r.got("lock").equals("lock@9") && r.got("unlock").equals("unlock@12") && !r.out.toString().contains("auto"), "14:05 那次锁车、解锁：各响一次，车门锁一到就响：" + r.out);
        r.at(140, AVAS, POWER + 0).at(143.07, WARN, theft(2)).at(143.14, HMI, HMI_LOCK + "0,pre=1").at(143.35, AVAS, DOOR_LOCK + 1).at(143.37, WARN, theft(2)).to(146).at(146.23, WARN, theft(0)).at(146.24, AVAS, POWER + 2).at(148.24, AVAS, DOOR_LOCK + 3).to(200);
        check(r.got("lock").equals("lock@9 lock@143") && r.got("unlock").equals("unlock@12 unlock@148"), "14:06 那次也是：" + r.out);

        /* 开起来自动落锁、停下自动开锁：防盗一直是 0 */
        r = new Ride(true).old(60, WARN, theft(2)).old(50, WARN, theft(0)).old(50, AVAS, DOOR_LOCK + 3).at(2, AVAS, POWER + 2);
        r.at(21, AVAS, DOOR_LOCK + 1).at(21.03, WARN, theft(0)).to(30).at(35, AVAS, avas(5, 42)).at(65, AVAS, avas(5, 3)).at(70, AVAS, DOOR_LOCK + 1).at(80, AVAS, DOOR_LOCK + 3).at(80.02, WARN, theft(0)).to(90);
        check(r.got("lock", "unlock").isEmpty() && r.out.toString().contains("auto:lock@23") && r.l.why().contains("没有响"), "行车自动落锁、停好自动开锁：都不响，记下为什么：" + r.out + "（" + r.l.why() + "）");
        r.at(100, AVAS, POWER + 0).at(103.1, WARN, theft(2)).at(103.3, AVAS, DOOR_LOCK + 1).to(120);
        check(r.got("lock").equals("lock@103"), "接着下车锁车：响：" + r.out);

        /* 已经知道车在走的时候才落的锁：车一走就不记锁的样子了，原因也不能写成「解锁」 */
        r = new Ride(true).old(60, WARN, theft(2)).old(50, WARN, theft(0)).old(50, AVAS, DOOR_LOCK + 3).at(2, AVAS, POWER + 2).at(10, AVAS, avas(5, 22)).at(12, AVAS, DOOR_LOCK + 1).at(12.03, WARN, theft(0)).to(20);
        check(r.got("lock", "unlock").isEmpty() && r.got("auto:lock").equals("auto:lock@14") && r.got("auto:unlock").isEmpty() && r.l.why().startsWith("落了锁"), "车已经在走，这时落的锁：不响，记的是落锁：" + r.out + "（" + r.l.why() + "）");
        r.at(40, AVAS, avas(0, 0)).at(41, AVAS, DOOR_LOCK + 3).at(41.03, WARN, theft(0)).to(50).at(100, AVAS, POWER + 0).at(103.1, WARN, theft(2)).at(103.3, AVAS, DOOR_LOCK + 1).to(120);
        check(r.got("lock").equals("lock@103") && r.got("unlock").isEmpty(), "停下自动开锁不响，下车锁车响一次：" + r.out);
        /* 别的车型没有防盗信号，落锁那一下也没听到：等红灯时有人在车里开锁下车，不是解锁 */
        Ride bare = new Ride(true).at(1, AVAS, POWER + 2).at(2, AVAS, LEVER + 5).at(3, AVAS, SPEED + "38.250000").at(30, AVAS, SPEED + "0.000000").at(40, AVAS, DOOR_LOCK + 3).to(60);
        check(bare.got("lock", "unlock").isEmpty() && bare.got("auto:unlock").equals("auto:unlock@40") && bare.l.why().contains("在车里开的锁"), "没有防盗信号的车，挂着挡开锁不响：" + bare.out + "（" + bare.l.why() + "）");
        bare.at(70, AVAS, LEVER + 0).at(75, AVAS, POWER + 0).at(90, AVAS, DOOR_LOCK + 1).at(200, AVAS, DOOR_LOCK + 3).to(210);
        check(bare.got("lock").equals("lock@90") && bare.got("unlock").equals("unlock@200"), "熄火后锁车、回来解锁照样各响一次：" + bare.out);

        /* 锁着充电：车门锁那一位来回跳，防盗一直设着 */
        r.at(200, AVAS, DOOR_LOCK + 2).at(200.05, WARN, theft(2)).at(203, AVAS, DOOR_LOCK + 1).at(203.05, WARN, theft(2)).at(260, AVAS, DOOR_LOCK + 3).at(260.02, WARN, theft(2)).at(290, AVAS, DOOR_LOCK + 1).at(290.02, WARN, theft(2)).to(400);
        check(r.got("lock").equals("lock@103") && r.got("unlock").isEmpty(), "插着充电枪，尾部的锁让车门锁那一位来回跳：一声不响：" + r.out + "（" + r.l.why() + "）");
        r.at(400, WARN, theft(0)).at(401.25, AVAS, DOOR_LOCK + 3).at(401.27, WARN, theft(0)).to(410);
        check(r.got("unlock").equals("unlock@401"), "充完电真的解锁：响一次：" + r.out);
        /* 没断电就充电，车门锁自己跳：防盗一直是 0 */
        r = new Ride(true).old(60, WARN, theft(2)).old(50, WARN, theft(0)).old(50, AVAS, DOOR_LOCK + 3).at(1, AVAS, POWER + 0);
        for (int i = 0; i < 6; i++) r.at(10 + i * 20, AVAS, DOOR_LOCK + 1).at(10.03 + i * 20, WARN, theft(0)).at(20 + i * 20, AVAS, DOOR_LOCK + 3).at(20.03 + i * 20, WARN, theft(0));
        r.to(200);
        check(r.got("lock", "unlock").isEmpty(), "没锁车就插枪、拔枪，锁自己开关了 6 回：一声不响：" + r.out);

        /* 2026-12-31 坦克400 车主上报（R1231-YSCA）：停好车没熄火、人坐在车里，车门锁反复跳，车外误响了几次解锁。
           防盗一直是 0（没有新的防盗行跟着跳）、转向灯也没闪 */
        r = new Ride(true).old(60, WARN, theft(0)).old(50, AVAS, DOOR_LOCK + 1).at(2, AVAS, POWER + 2).at(3, AVAS, LEVER + 0);
        for (int i = 0; i < 4; i++) r.at(20 + i * 15, AVAS, DOOR_LOCK + 3).at(28 + i * 15, AVAS, DOOR_LOCK + 1);
        r.to(90);
        check(r.got("lock", "unlock").isEmpty(), "停稳通着电、人在车里，车门锁自己来回跳：防盗、转向灯都没动，一声不响：" + r.out + "（" + r.l.why() + "）");

        /* 开后备厢：防盗解除，车门还锁着；关上又设上 */
        r = new Ride(true).old(60, WARN, theft(2)).old(60, AVAS, DOOR_LOCK + 1).at(1, AVAS, POWER + 0);
        r.at(10, WARN, theft(0)).at(12, HMI, warn(1, 0, 0, 0, 4)).at(40, HMI, warn(0, 1, 1, 0, 2)).at(45, WARN, theft(2)).to(60);
        check(r.got("lock", "unlock").isEmpty(), "车门锁着，只开了一下后备厢：不响：" + r.out);
        /* 按了解锁没开门，半分钟后车自己又锁上：原厂也会响 */
        r.at(100, WARN, theft(0)).at(101.2, AVAS, DOOR_LOCK + 3).at(131, WARN, theft(2)).at(131.2, AVAS, DOOR_LOCK + 1).to(140);
        check(r.got("unlock").equals("unlock@101") && r.got("lock").equals("lock@131"), "解锁没开门，车自己又锁上、设上防盗：和原厂一样各响一次：" + r.out);

        /* 听不到防盗：那个程序比我们晚起来，日志工具要过几分钟换一条连接才听得到 */
        r = new Ride(true);
        r.l.guarded(true);
        r.old(50, AVAS, DOOR_LOCK + 3).old(50, AVAS, POWER + 2).at(100, AVAS, POWER + 0);
        r.l.guarded(true);
        r.c.heard.add("guard");
        r.at(110, AVAS, DOOR_LOCK + 1).to(120).at(200, AVAS, DOOR_LOCK + 3).to(210);
        check(r.got("lock").equals("lock@112") && r.got("unlock").equals("unlock@202"), "平时报得出防盗、这会儿听不到：等一秒半，照老办法看电源，不会变成哑巴：" + r.out);
        r.at(300, AVAS, POWER + 2).at(330, AVAS, DOOR_LOCK + 1).to(340);
        check(r.got("lock").equals("lock@112"), "这时行车落锁也不响：" + r.out);

        /* 刚装好，头一回听到防盗就是在锁车 */
        r = new Ride(true).at(1, AVAS, DOOR_LOCK + 3).at(2, AVAS, POWER + 0).at(10, WARN, theft(2)).at(10.2, AVAS, DOOR_LOCK + 1).to(20);
        check(r.got("lock").equals("lock@10"), "刚装好，头一次锁车就响：" + r.out);
        r = new Ride(true).old(600, AVAS, DOOR_LOCK + 1).at(5, WARN, theft(2)).to(20);
        check(r.out.length() == 0, "锁着车时重开软件，只听到防盗设着：不响：" + r.out);
        /* 车机睡着时解的锁，醒来接上，从旧日志里补 */
        r = new Ride(true).old(600, WARN, theft(2)).old(600, AVAS, DOOR_LOCK + 1).to(5).old(4.0, WARN, theft(0)).old(3.9, AVAS, POWER + 2).old(2.7, AVAS, DOOR_LOCK + 3).to(20);
        check(r.got("unlock").equals("unlock@5"), "车机睡着时解的锁，醒来补响：" + r.out);
        r = new Ride(true).old(600, WARN, theft(2)).old(600, AVAS, DOOR_LOCK + 1).old(300, WARN, theft(0)).old(299, AVAS, DOOR_LOCK + 3).to(20);
        check(r.out.length() == 0, "几分钟以前的锁车、解锁，只当成现在的样子：" + r.out);
        /* 信号断了的那种行不能信 */
        CarLog c = new CarLog(CAR);
        check(c.line(raw("14:00:00.000", WARN, theft(2)), 5) && c.guard && !c.line(raw("14:00:01.000", WARN, theft(0).replace("timeoutflag:0", "timeoutflag:1")), 6) && c.guard
                && !c.line(raw("14:00:01.000", WARN, theft(0).replace("Sts_flag:0", "Sts_flag:1")), 6) && c.guard && !c.line(raw("14:00:01.000", WARN, theft(1)), 6) && c.guard && c.guardAt == 5 && c.line(raw("14:00:02.000", WARN, theft(0)), 7) && !c.guard,
                "标着信号断了的、没见过的数字，都不当数");
        check(c.line(raw("14:00:03.000", AVAS, POWER + 0), 8) && c.line(raw("14:00:04.000", AVAS, avas(0, 0, 2)), 9) && c.ignition() == 1, "电源自己报过，就不听 30 秒一次的那一行，不会一会儿通电一会儿断电");
    }

    static final String PRO = "PRO.1622139", DRIVER = "[signalAdapter][89]BCM1_DrvDoorSts value:", TRUNK = "[signalAdapter][815]BCM1_TrunkSts value:";
    /** 总线上四个门一行 */
    static String doors(int fl, int fr, int rl, int rr) { return "broadcast 65578,0 " + fl + " 0 " + fr + " 0 " + rl + " 0 " + rr + " 0 -1 ;"; }
    /** 2026-12-29 实车：08:43:00 熄火，开门、关门，开后备箱、关上，08:43:41 锁车。时间都照原样，从 08:43:00 起算 */
    static Ride parked(boolean watch) {
        Ride r = new Ride(true).old(60, WARN, theft(0)).old(60, AVAS, DOOR_LOCK + 3).old(60, AVAS, POWER + 2).old(60, AVAS, LEVER + 0);
        r.l.watch = watch;
        r.at(0.616, AVAS, POWER + 0).at(0.776, AVAS, DOOR_LOCK + 3).at(1.267, PRO, doors(1, 0, 0, 0)).at(1.270, AVAS, DRIVER + 1).at(6.932, AVAS, DRIVER + 0).at(6.933, PRO, doors(0, 0, 0, 0)).at(9.848, AVAS, TRUNK + 1);
        return r;
    }

    /** 锁车时有没关好的。没关好时按锁车，车会有什么反应还没有录到过，锁得上、弹开、不设防盗的都要对 */
    static void ajar() {
        System.out.println("== 锁车时有没关好的");
        Ride r = parked(true).at(21.121, AVAS, TRUNK + 0).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).fast(56).at(56.551, WARN, theft(1)).to(70);
        check(r.got("lock").equals("lock@41") && r.got("ajar").isEmpty(), "照实车的样子锁一次，都关好了：马上响锁车音，不提醒：" + r.out);
        r = parked(true).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).fast(70);
        check(r.got("lock").isEmpty() && r.got("ajar").equals("ajar@44") && r.l.left().toString().equals("[trunk]"), "后备箱没关：不响锁车音，2.5 秒后提醒，说得出是后备箱：" + r.out + r.l.left());
        r = parked(true).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).fast(42.9).at(42.95, AVAS, TRUNK + 0).fast(60);
        check(r.got("lock").equals("lock@42") && r.got("ajar").isEmpty(), "按了锁才关上后备箱：关上那一下补响锁车音：" + r.out);
        r = parked(false).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).fast(70);
        check(r.got("lock").equals("lock@41") && r.got("ajar").isEmpty(), "「没关好」关掉了：和以前一样响锁车音：" + r.out);
        /* 锁上又弹开，防盗没设 */
        r = parked(true).at(21.121, AVAS, TRUNK + 0).at(30, PRO, doors(0, 0, 1, 0)).at(41.752, AVAS, DOOR_LOCK + 1).at(41.77, WARN, theft(0)).at(42.35, AVAS, DOOR_LOCK + 3).at(42.37, WARN, theft(0)).fast(70);
        check(r.got("lock", "unlock").isEmpty() && r.got("ajar").equals("ajar@44") && r.l.left().toString().equals("[doorrl]"), "左后车门没关，锁上又自己弹开，防盗没设：照样提醒：" + r.out + r.l.left());
        /* 防盗设上又跟着弹开解除 */
        r = parked(true).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).at(42.3, WARN, theft(0)).at(42.4, AVAS, DOOR_LOCK + 3).fast(70);
        check(r.got("lock", "unlock").isEmpty() && r.got("ajar").equals("ajar@44"), "防盗设上又解除：是车自己弹开的，不响解锁音，照样提醒：" + r.out);
        /* 锁上了，防盗一直没设 */
        r = parked(true).at(41.752, AVAS, DOOR_LOCK + 1).at(41.77, WARN, theft(0)).fast(70);
        check(r.got("lock").isEmpty() && r.got("ajar").equals("ajar@44") && r.got("auto:lock").equals("auto:lock@43"), "锁上了但没设防盗：照样提醒：" + r.out);
        /* 等的时候人自己解了锁 */
        r = parked(true).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).fast(43.4).at(43.5, WARN, theft(0)).at(43.6, AVAS, DOOR_LOCK + 3).fast(70);
        check(r.got("unlock").equals("unlock@43") && r.got("lock", "ajar").isEmpty(), "两秒后人自己解了锁：响解锁音，不提醒：" + r.out);
        /* 车窗 */
        r = parked(true).at(21.121, AVAS, TRUNK + 0).part(30, "winfr", true).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).fast(70);
        check(r.got("lock").equals("lock@41") && r.got("ajar").equals("ajar@49") && r.l.left().toString().equals("[winfr]"), "只有车窗没关：先响锁车音，8 秒后提醒：" + r.out + r.l.left());
        r = parked(true).at(21.121, AVAS, TRUNK + 0).part(30, "winfr", true).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).fast(46).part(46.2, "winfr", false).fast(70);
        check(r.got("lock").equals("lock@41") && r.got("ajar").isEmpty(), "锁车后自己升上去了：不提醒：" + r.out);
        r = parked(true).part(30, "winfr", true).at(41.550, WARN, theft(2)).at(41.752, AVAS, DOOR_LOCK + 1).fast(70);
        check(r.got("lock").isEmpty() && r.got("ajar").equals("ajar@44") && r.l.left().toString().equals("[trunk, winfr]"), "后备箱、车窗都没关：一次说完：" + r.out + r.l.left());
        /* 又关好了再锁一次 */
        r.at(80, AVAS, TRUNK + 0).part(81, "winfr", false).at(85, WARN, theft(0)).at(85.1, AVAS, DOOR_LOCK + 3).at(90, WARN, theft(2)).at(90.2, AVAS, DOOR_LOCK + 1).fast(110);
        check(r.got("lock").equals("lock@90") && r.got("ajar").equals("ajar@44"), "关好再锁：只响锁车音：" + r.out);
        /* 不该响的时候 */
        r = new Ride(true).old(60, WARN, theft(2)).old(50, WARN, theft(0)).old(50, AVAS, DOOR_LOCK + 3).at(2, AVAS, POWER + 2).at(3, AVAS, LEVER + 0);
        r.l.watch = true;
        r.part(4, "winfl", true).at(10, PRO, doors(1, 0, 0, 0)).at(12, AVAS, DOOR_LOCK + 1).at(12.03, WARN, theft(0)).fast(30).at(31, PRO, doors(0, 0, 0, 0)).at(40, AVAS, LEVER + 5).at(52, AVAS, DOOR_LOCK + 1).at(52.02, WARN, theft(0)).at(70, AVAS, avas(5, 40)).to(120);
        check(r.got("lock", "ajar").isEmpty(), "通着电在车里按锁、开着窗行车落锁：都不提醒：" + r.out);
        /* 只有一个「有门开着」的信号的车 */
        SceneLogic l = new SceneLogic();
        l.explicitLock = l.powerSure = l.watch = true;
        String got = "";
        for (int late = 0; late < 2; late++) {
            SceneLogic.Snap[] s = new SceneLogic.Snap[30];
            for (int i = 0; i < s.length; i++) {
                s[i] = snap(late * 100 + i, "P", 0, i < 5 ? 4 : 1, true);
                s[i].locked = i >= 15 && i < 25;
                s[i].door = late == 0 ? i >= 2 : i >= 2 && i != 8;             // 头一回熄火前就开着、之后再没报过；第二回熄火后又关又开
                s[i].open = s[i].door ? java.util.Arrays.asList("door") : new ArrayList<String>();
            }
            got += only("lock", play(l, s)) + "," + l.left() + " ";
        }
        check(got.equals("lock@15,[] ,[door] "), "只报得出有门开着的车：熄火前就报开着、之后没再报过的不算，熄火后报的才算：" + got);
        check(Topic.lines(java.util.Arrays.asList("doorfl", "doorrr", "trunk", "winfl", "roof")).toString().equals("[a_door, a_trunk, a_winfl]") && Topic.lines(java.util.Arrays.asList("doorrl", "winfl", "winrr")).toString().equals("[a_doorrl, a_win]") && Topic.lines(java.util.Arrays.asList("door")).toString().equals("[a_door]"), "一处一句，两个门合成一句，最多三句");
    }

    static final String LEFT = "[signalAdapter][68]R_PBOX1_LTurnLmpSts_R_PBox value:", RIGHT = "[signalAdapter][75]R_PBOX1_RTurnLmpSts_R_PBox value:";

    /** 2026-12-28 另一辆车的日志，时间都照原样（从 15:12:00、15:49:00 起算的秒数）。1.8.0 在这几处全认错了 */
    static void secondCar() {
        System.out.println("== 行车落锁、停车有人下车、插着充电枪锁车解锁");
        /* 15:12 通电，15:19:34 挂 D，15:19:46 自动落锁（那时车速还读到 0），15:20:03 才看到车在走 */
        Ride r = new Ride(true).old(60, WARN, theft(2)).old(20, WARN, theft(0)).old(20, AVAS, DOOR_LOCK + 3);
        r.at(2, AVAS, POWER + 2).at(3, AVAS, LEVER + 0).at(453.95, AVAS, LEVER + 5).at(466.078, AVAS, DOOR_LOCK + 1).at(466.10, WARN, theft(0)).at(483, AVAS, avas(5, 31)).at(513, AVAS, avas(5, 62));
        check(r.got("lock", "unlock").isEmpty() && r.got("auto:lock").equals("auto:lock@468"), "开起来十几秒自动落锁：不响：" + r.out);
        check(r.got("drive").equals("drive@453"), "挡位不用学，挂上 D 就知道是起步：" + r.got("drive"));
        /* 停下来有人下车：在车里开锁，关上门，再开走又自动落锁 */
        r.at(600, AVAS, avas(5, 0)).at(601, AVAS, DOOR_LOCK + 3).at(601.02, WARN, theft(0)).at(603, HMI, warn(1, 0, 0, 0, 4)).at(611, HMI, warn(0, 1, 1, 0, 2)).at(630, AVAS, DOOR_LOCK + 1).at(630.02, WARN, theft(0)).at(633, AVAS, avas(5, 25)).to(660);
        check(r.got("lock", "unlock").isEmpty(), "停下来有人下车，开锁不响；接着开走，又落锁，也不响：" + r.out);
        /* 熄火那一下车自己开锁 */
        r.at(690, AVAS, avas(5, 0)).at(695, AVAS, LEVER + 0).at(712.751, AVAS, POWER + 0).at(713.007, AVAS, DOOR_LOCK + 3).at(713.03, WARN, theft(0)).to(730);
        check(r.got("lock", "unlock").isEmpty(), "熄火那一下车自己开了锁：不响：" + r.out);

        /* 15:49:52 熄火，10 秒后学来的挡位信号变成 D；插上充电枪，15:52:29 起锁、开、锁、开、锁，17:33:17 回来解锁。防盗当时设没设没有录到，两种都要对 */
        for (int armed = 0; armed < 2; armed++) {
            r = new Ride(true).old(60, WARN, theft(0)).old(60, AVAS, DOOR_LOCK + 3).old(60, AVAS, POWER + 2).old(60, AVAS, LEVER + 0);
            r.gear(1, "P").at(52.751, AVAS, POWER + 0).at(53.007, AVAS, DOOR_LOCK + 3).at(53.03, WARN, theft(0)).gear(62.903, "D");
            double[] on = {209.05, 218.8, 238.69, 245.82, 281.87}, line = {209.154, 219.603, 238.806, 245.940, 281.983};
            for (int i = 0; i < 5; i++) {
                if (i == 4) r.at(252.866, AVAS, POWER + 2).gear(253.105, "P").at(256.241, HMI, warn(1, 1, 0, 0, 3)).at(272.590, AVAS, POWER + 0).gear(281.900, "D");      // 15:53:12 通电坐了一会儿又熄火
                boolean lock = i % 2 == 0;
                if (armed == 1) r.at(on[i] - 0.09, WARN, theft(lock ? 2 : 0));
                r.at(on[i], AVAS, LEFT + 1).at(on[i] + 0.004, AVAS, RIGHT + 1).at(line[i], AVAS, DOOR_LOCK + (lock ? 1 : 3)).at(line[i] + 0.02, WARN, theft(lock && armed == 1 ? 2 : 0)).at(line[i] + 0.9, AVAS, LEFT + 0).at(line[i] + 0.904, AVAS, RIGHT + 0);
            }
            String five = r.got("lock", "unlock");
            /* 充着电，车尾那把锁自己开了又锁，灯不闪 */
            for (int k = 0; k < 3; k++) r.at(1000 + k * 900, AVAS, DOOR_LOCK + 2).at(1000.02 + k * 900, WARN, theft(armed * 2)).at(1300 + k * 900, AVAS, DOOR_LOCK + 1).at(1300.02 + k * 900, WARN, theft(armed * 2));
            String still = r.got("lock", "unlock");
            /* 车睡着了，解锁时灯比车门锁早 2 秒 */
            if (armed == 1) r.at(6255.27, WARN, theft(0));
            r.at(6255.28, AVAS, LEFT + 1).at(6255.284, AVAS, RIGHT + 1).at(6257.287, AVAS, DOOR_LOCK + 3).at(6257.3, WARN, theft(0)).at(6257.56, AVAS, LEFT + 0).at(6257.564, AVAS, RIGHT + 0).lamps(6257.89, 6258.22).at(6267.269, AVAS, POWER + 2).gear(6267.504, "P").to(6300);
            String how = armed == 1 ? "防盗照常设上" : "插着枪防盗不设";
            check(five.equals("lock@209 lock@238 lock@281 unlock@219 unlock@245"), "插着充电枪锁、开、锁、开、锁（" + how + "）：各响一次：" + five);
            check(still.equals(five), "充电时锁自己跳了三回（" + how + "）：一声不响：" + still);
            check(r.got("unlock").equals("unlock@219 unlock@245 unlock@6257") && r.got("lock").equals("lock@209 lock@238 lock@281"), "充完电回来解锁（" + how + "）：响一次：" + r.got("lock", "unlock"));
            check(r.got("drive", "park", "reverse", "hazard").isEmpty(), "熄火以后冒出来的 D 不当成起步，通电后变回 P 也不当成停车，锁车闪的灯不当成双闪：" + r.got("drive", "park", "reverse", "hazard"));
        }

        /* 锁着时车机断过电，重新开机才听到解锁；解锁把车叫醒，灯一闪就通了电 */
        r = new Ride(true).old(3000, AVAS, DOOR_LOCK + 1).old(3000, WARN, theft(0));
        r.l.guarded(true);
        r.at(10, AVAS, LEFT + 1).at(10.004, AVAS, RIGHT + 1).at(10.05, AVAS, POWER + 2).at(12.0, AVAS, DOOR_LOCK + 3).at(12.02, WARN, theft(0)).to(30);
        check(r.got("unlock").equals("unlock@12"), "没设防盗，解锁的同时车就通电了：照样响：" + r.out);
        /* 坐在车里通着电：双闪开着、刚打开双闪，这时按锁，都不响 */
        r = new Ride(true).old(60, WARN, theft(0)).old(60, AVAS, DOOR_LOCK + 3).at(1, AVAS, POWER + 2).at(20, AVAS, LEFT + 1).at(20.01, AVAS, RIGHT + 1).at(20.5, AVAS, DOOR_LOCK + 1).at(20.52, WARN, theft(0)).at(24, AVAS, DOOR_LOCK + 3).at(24.02, WARN, theft(0)).to(40);
        check(r.got("lock", "unlock").isEmpty(), "坐在车里通着电，打开双闪又按锁：不响：" + r.out);
        /* 打着双闪熄火，车自己开锁：灯早就在闪了，不算 */
        r = new Ride(true).old(60, WARN, theft(0)).old(60, AVAS, DOOR_LOCK + 1).at(1, AVAS, POWER + 2);
        for (int i = 0; i < 40; i++) r.lamps(10 + i * 0.7, 10.35 + i * 0.7);
        r.at(38.1, AVAS, POWER + 0).at(38.3, AVAS, DOOR_LOCK + 3).at(38.32, WARN, theft(0));
        for (int i = 0; i < 10; i++) r.lamps(38.7 + i * 0.7, 39.05 + i * 0.7);
        r.to(60);
        check(r.got("lock", "unlock").isEmpty(), "打着双闪熄火，车自己开锁：不响：" + r.out);
        /* 只闪一边的不算；锁好以后防盗才设上，不重复响 */
        r = new Ride(true).old(60, WARN, theft(0)).old(60, AVAS, DOOR_LOCK + 3).at(1, AVAS, POWER + 0).at(10, AVAS, LEFT + 1).at(10.1, AVAS, DOOR_LOCK + 1).at(10.12, WARN, theft(0)).at(10.4, AVAS, LEFT + 0).to(20);
        check(r.got("lock").isEmpty(), "只有一边的灯亮，不算锁车：" + r.out);
        r = new Ride(true).old(60, WARN, theft(0)).old(60, AVAS, DOOR_LOCK + 3).at(1, AVAS, POWER + 0).lamps(10, 10.02).at(10.1, AVAS, DOOR_LOCK + 1).at(10.12, WARN, theft(0)).at(30, WARN, theft(2)).to(60).at(100, WARN, theft(0)).at(101.2, AVAS, DOOR_LOCK + 3).to(120);
        check(r.got("lock").equals("lock@10") && r.got("unlock").equals("unlock@101"), "先响了锁车，过 20 秒防盗才设上：不重复响；解锁照防盗认：" + r.out);

        /* 换挡杆的数字 */
        CarLog c = new CarLog(CAR);
        String g = "";
        for (int v : new int[]{0, 7, 6, 5, 8, 14, 15, 3}) { c.line(raw("15:40:50.475", AVAS, LEVER + v), 1); g += c.lever(); }
        check(g.equals("PRNDDDDD") && c.heard.contains("lever") && c.line(raw("15:40:50.475", AVAS, avas(15, 0)), 1) && c.gear.equals("8"), "换挡杆：0 P、7 R、6 N、5 和 8 是 D，14、15 和没见过的不当数：" + g);
        r = new Ride(true).at(1, AVAS, POWER + 2).at(2, AVAS, LEVER + 0).at(20, AVAS, LEVER + 7).at(20.3, AVAS, LEVER + 6).at(20.5, AVAS, LEVER + 5).to(40);
        check(r.got("reverse").equals("reverse@20") && r.got("neutral").isEmpty(), "从 R 换到 D 路过 N：不算空挡：" + r.out);
        r.at(50, AVAS, LEVER + 6).to(60);
        check(r.got("neutral").equals("neutral@51"), "停在 N 才算空挡：" + r.out);
        r.at(70, AVAS, LEVER + 7).to(72);
        boolean hold = r.l.holds("reverse", r.t);
        r.at(73, AVAS, POWER + 0).to(74);
        check(hold && !r.l.holds("reverse", r.t), "挂着倒挡熄火，倒车提示就停");
    }

    /** 充电枪那一行，两台实车上都是这样打的 */
    static String gun(int v) { return "[callbackchimeData][634]CChimeClient:OBC2_317 CAN timeoutflag:0, sts_flag:0, OBC_ConnectSts:" + v + " !"; }

    /** 时间照 2026-12-29 两台实车的日志。1.9.1 要自己识别，有人认成了仪表的提示音，熄火后插枪不响 */
    static void charging() {
        System.out.println("== 插上充电枪");
        /* 7:23:59 开机时报没插；8:43:00 熄火，8:43:37 插枪，8:43:41 锁车，一直充着；中间信号断过又来 */
        Ride r = new Ride(true).old(60, WARN, gun(0)).old(60, WARN, theft(0)).old(60, AVAS, DOOR_LOCK + 3).old(60, AVAS, POWER + 2);
        r.at(10, AVAS, POWER + 0).at(47.594, WARN, gun(1)).at(51.5, WARN, theft(2)).at(51.7, AVAS, DOOR_LOCK + 1).to(300);
        check(r.got("charge").equals("charge@49") && r.got("lock").equals("lock@51"), "熄火以后插枪：插稳 2 秒响一次，接着锁车也响：" + r.out);
        r.at(310, WARN, gun(0).replace("timeoutflag:0", "timeoutflag:1")).at(311, WARN, gun(0).replace("sts_flag:0", "sts_flag:1")).at(320, WARN, gun(1)).at(330, WARN, gun(7)).at(340, WARN, gun(1)).to(400);
        check(r.got("charge").equals("charge@49") && r.c.charge, "充着电，信号断了又来、数字没见过：不重复响：" + r.out);
        r.at(3000, WARN, gun(0)).at(3020, WARN, gun(1)).at(3021, WARN, gun(0)).at(3021.4, WARN, gun(1)).at(3040, WARN, gun(0)).to(3060);
        check(r.got("charge").equals("charge@49 charge@3023"), "拔下不响，再插又响，插的时候抖了一下只响一次：" + r.out);
        /* 2026-12-29 实车日志：02:38:00.993 报 0，01.204 报 1，01.413 又报 0 */
        r.at(3100, WARN, gun(1)).to(3200);
        r.at(3600.993, WARN, gun(0)).at(3601.204, WARN, gun(1)).at(3601.413, WARN, gun(0)).to(3700);
        check(r.got("charge").equals("charge@49 charge@3023 charge@3102"), "拔枪那一下抖出 0.2 秒的「已插」，不响：" + r.out);
        /* 车机睡着的时候插上的、断过信号的：醒来报的是现在的样子 */
        r.to(5000).l.woke(r.t);
        r.at(5001.5, WARN, gun(1)).to(5030);
        check(r.got("charge").endsWith("charge@3102"), "车机刚睡醒，重新报一遍「已插」，不响：" + r.out);
        r.at(5040, WARN, gun(0)).at(5045, WARN, gun(1)).to(5060);
        check(r.got("charge").endsWith("charge@3102 charge@5047"), "醒来以后真的插枪，照样响：" + r.out);
        r = new Ride(true).at(1, AVAS, POWER + 2).at(18, WARN, gun(1)).at(34, WARN, gun(0)).at(54, WARN, gun(1)).to(60);
        check(r.got("charge").equals("charge@20 charge@56"), "通着电插枪也响；头一回听到就是插上，也响：" + r.out);

        /* 另一台车插着枪开的机 */
        r = new Ride(true).old(70, WARN, gun(1)).to(5).at(6, WARN, gun(1)).at(20, WARN, gun(0)).to(30);
        check(r.got("charge").isEmpty(), "插着枪开机、更新后重开，拔枪：都不响：" + r.out);
        r = new Ride(true);
        r.boot = true;
        r.at(4, WARN, gun(1)).to(20);
        check(r.got("charge").isEmpty(), "刚开机报的是原来的样子，不响：" + r.out);
        r = new Ride(true).old(500, WARN, gun(0)).to(3).old(4, WARN, gun(1)).to(20);
        check(r.got("charge").equals("charge@3"), "连接断过几秒，正好这时插的枪：接上就补响：" + r.out);

        /* 电量低，可是正充着 */
        r = new Ride(true).old(60, WARN, gun(1)).old(60, AVAS, POWER + 2).at(5, "GAUGE.5", "ProcessNewEnergy energyPre.PowerBattery_Percent 12").to(30);
        boolean low = r.got("low").isEmpty();
        r.at(40, WARN, gun(0)).to(50);
        check(low && r.got("low").equals("low@40"), "充着电不提醒电量低，拔了才提醒：" + r.out);
    }

    /** 锁久了整台车都断电。两次开机都照 2026-12-28 实车日志的时间放 */
    static void lateUnlock() {
        System.out.println("== 开机以后补响解锁音");
        Ride r = new Ride(true);
        r.l.boot(Ride.ZERO, false);
        r.to(2.9).old(20, HMI, HMI_LOCK + "0,pre=1").old(9, AVAS, POWER + 2).at(3.9, AVAS, avas(0, 0)).at(4.24, HMI, warn(1, 1, 0, 0, 3)).to(20);
        check(r.got("unlock").equals("unlock@4") && r.l.filled && r.got("lock").isEmpty(), "13:12 那次：接上 1 秒后开的门，这时补响：" + r.out);
        r.at(30, HMI, warn(0, 1, 1, 1, 3)).at(200, HMI, warn(1, 1, 0, 1, 3));
        check(r.got("unlock").equals("unlock@4"), "补过一次就不再补：" + r.out);

        r = new Ride(true);
        r.l.boot(Ride.ZERO, false);
        r.to(3.2).old(25, HMI, warn(1, 1, 0, 0, 3)).old(15, HMI, warn(0, 1, 1, 1, 3)).at(60, HMI, warn(1, 1, 0, 1, 3)).to(70);
        check(r.got("unlock").isEmpty(), "14:48 那次：接上时人已经坐进去了，之后再开门也不响：" + r.out);
        r = new Ride(true);
        r.l.boot(Ride.ZERO, false);
        r.to(3.2).old(15, HMI, warn(0, 1, 1, 1, 3)).at(60, HMI, warn(1, 1, 0, 1, 3)).to(70);
        check(r.got("unlock").isEmpty(), "开门那一行没赶上，只看到门关着、安全带没系：也算人在车里：" + r.out);
        r = new Ride(true);
        r.l.boot(Ride.ZERO, false);
        r.to(3.2).old(3, HMI, warn(1, 1, 0, 0, 3)).to(10);
        check(r.got("unlock").equals("unlock@3"), "接上前 3 秒刚开的门，马上补：" + r.out);
        r = new Ride(true);
        r.l.boot(Ride.ZERO, false);
        r.to(3.2).old(7, HMI, warn(1, 1, 0, 0, 3)).to(10).at(12, HMI, warn(0, 1, 1, 1, 3)).at(20, HMI, warn(1, 1, 0, 1, 3));
        check(r.got("unlock").isEmpty(), "门开了 7 秒才接上，太迟了，不响：" + r.out);

        r = new Ride(true);
        r.l.boot(Ride.ZERO, false);
        r.to(5).at(5, AVAS, POWER + 2).to(3000);
        check(r.out.indexOf("lock@") < 0, "半夜自己醒来（充电、远程启动、升级），没有人开门：一声不响：" + r.out);
        r.at(3001, HMI, warn(1, 1, 0, 0, 3));
        check(r.got("unlock").isEmpty(), "开机很久以后才开门，不算：" + r.out);
        r = new Ride(true);
        r.l.boot(Ride.ZERO, false);
        r.at(4, AVAS, DOOR_LOCK + 1).at(9, AVAS, DOOR_LOCK + 3).at(12, HMI, warn(1, 1, 0, 0, 3)).to(20);
        check(r.got("unlock").equals("unlock@9") && !r.l.filled, "赶上了解锁那一行，照常响，开门时不再补一遍：" + r.out);
        /* 关机前锁着，开机时锁已经开了、防盗解除了、通了电：人就在车边，不等开门 */
        r = new Ride(true);
        r.l.boot(Ride.ZERO, true);
        r.to(1.2).old(22, WARN, theft(0)).old(20, AVAS, DOOR_LOCK + 3).old(20, AVAS, POWER + 2).to(3).at(8, HMI, warn(1, 1, 0, 0, 3)).to(20);
        check(r.got("unlock").equals("unlock@2") && r.l.filled, "关机前锁着，开机时已经解了锁：接上就补，不等开门，也只响一次：" + r.out);
        r = new Ride(true);
        r.l.boot(Ride.ZERO, true);
        r.to(1.2).old(22, WARN, theft(0)).old(20, AVAS, DOOR_LOCK + 3).old(20, AVAS, POWER + 2).old(15, HMI, warn(1, 1, 0, 0, 3)).old(12, HMI, warn(0, 1, 1, 1, 3)).old(10, HMI, warn(0, 1, 0, 1, 1)).to(20);
        check(r.got("unlock").isEmpty(), "人早就坐进去系好安全带了：不响：" + r.out);
        for (int why = 0; why < 4; why++) {
            r = new Ride(true);
            r.l.boot(Ride.ZERO, why != 0);
            r.to(1.2).old(22, WARN, theft(why == 1 ? 2 : 0)).old(20, AVAS, DOOR_LOCK + (why == 2 ? 1 : 3)).old(20, AVAS, POWER + (why == 3 ? 0 : 2)).to(60);
            check(r.got("unlock").isEmpty(), new String[]{"关机前本来就没锁", "防盗还设着（充电时锁自己跳）", "锁还锁着（远程启动）", "没有通电（半夜充电时醒来）"}[why] + "：没有开门就不响：" + r.out);
        }
        /* 刚开机，听了还不到 20 秒：灯跟着闪了的才是真解锁，把原来的样子报一遍的不算 */
        r = new Ride(true);
        r.l.boot(Ride.ZERO, true);
        r.boot = true;
        r.at(5, AVAS, DOOR_LOCK + 3).to(12);
        String plain = r.got("unlock");
        r = new Ride(true);
        r.l.boot(Ride.ZERO, true);
        r.boot = true;
        r.at(3, AVAS, LEFT + 1).at(3.004, AVAS, RIGHT + 1).at(5, AVAS, DOOR_LOCK + 3).at(5.02, WARN, theft(0)).at(5.28, AVAS, LEFT + 0).at(5.284, AVAS, RIGHT + 0).to(12);
        check(plain.isEmpty() && r.got("unlock").equals("unlock@5"), "刚开机就解锁，灯跟着闪：马上响；只报了一遍样子的，不响：" + r.out);
        r = new Ride(true);
        r.at(4, AVAS, POWER + 2).at(30, HMI, warn(1, 1, 0, 0, 3)).to(40);
        check(r.got("unlock").isEmpty(), "不是刚开机（软件更新完重开），开门不响解锁音：" + r.out);
    }

    // ---------------------------------------------------------------- 运行记录、版本号

    static String copy() throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        Log.copy(o);
        return o.toString("UTF-8");
    }

    static void log() throws Exception {
        System.out.println("== 运行记录、版本号");
        java.io.File dir = java.nio.file.Files.createTempDirectory("ctlog").toFile();
        Log.start(dir, 4000);
        for (int i = 0; i < 40; i++) Log.i("t", "第一段 " + i);
        for (int i = 0; i < 500; i++) Log.w("t", "一直重复的一句");
        Log.e("t", "重复完了");
        String s = copy();
        check(s.contains("第一段 0\n") && s.contains("第一段 39\n") && s.contains("上一句又出现了 499 次") && s.contains("重复完了") && s.split("一直重复的一句").length == 2, "写进文件、取得出来，反复出现的只记次数");
        for (int i = 0; i < 1500; i++) { Log.i("t", "第二段 " + i); if (i % 300 == 0) Log.flush(2000); }
        s = copy();
        java.io.File[] all = dir.listFiles();
        long sum = 0;
        for (java.io.File f : all) sum += f.length();
        int first = s.indexOf("第二段 "), from = Integer.parseInt(s.substring(first + 4, s.indexOf('\n', first)));
        boolean whole = !s.contains("第一段");
        for (int i = from; i < 1500; i++) whole &= s.contains("第二段 " + i + "\n");
        Thread dog = new Thread("FinalizerWatchdogDaemon");
        Exception late = new java.util.concurrent.TimeoutException("android.view.ThreadedRenderer.finalize() timed out after 10 seconds");
        check(Log.slow(dog, late) && !Log.slow(new Thread("main"), late) && !Log.slow(dog, new RuntimeException("x")), "系统回收窗口太慢，不当成闪退；别的错照旧");
        check(all.length == 4 && sum < 4 * 4200 && from > 0 && whole && s.trim().endsWith("第二段 1499"), "最多四个文件，写满了丢最旧的，留下的一行不缺、顺序不乱（" + all.length + " 个，共 " + sum + " 字节，从第 " + from + " 行起）");

        String[][] v = {{"1.5.1", "1.5.0"}, {"1.10.0", "1.9.9"}, {"2.0", "1.99.99"}, {"1.5.0", ""}, {"1.8.0.1", "1.8.0"}, {"1.8.0.2", "1.8.0.1"}, {"1.8.1", "1.8.0.9"}},
                w = {{"1.5.0", "1.5.0"}, {"1.5", "1.5.0"}, {"1.8.0", "1.8.0.1"}, {"1.8.0.1", "1.8.0.1"}, {"1.8.0.9", "1.8.1"}, {"1.4.9", "1.5.0"}, {"", "1.0"}, {"1.9.9", "1.10.0"}};
        boolean ok = true;
        for (String[] x : v) ok &= Update.newer(x[0], x[1]);
        for (String[] x : w) ok &= !Update.newer(x[0], x[1]);
        check(ok, "版本号一段段按数字比，1.10.0 比 1.9.9 新；版本号一样就比 pre 号");
        String[] up = {"1.8.0", "1.8.0.1", "1.8.0.9", "1.8.0.10", "1.8.0.123", "1.8.1", "1.8.10", "1.8.10.2", "1.9.0", "1.10.0", "1.100.0", "2.0.0"};
        String said = "";
        ok = true;
        for (int i = 0; i < up.length; i++) {
            said += AppVersion.show(up[i]) + " ";
            ok &= i == 0 || Update.newer(up[i], up[i - 1]) && !Update.newer(up[i - 1], up[i]);
        }
        check(ok && said.equals("1.8.0 1.8.0 pre1 1.8.0 pre9 1.8.0 pre10 1.8.0 pre123 1.8.1 1.8.10 1.8.10 pre2 1.9.0 1.10.0 1.100.0 2.0.0 "), "从旧到新，哪一段都没有上限，pre 号给人看时写明：" + said.trim());

        /* 安装包改过名字，发布时新旧两种名字各带一份 */
        String C = "car-megaphone-car-1.9.0.apk", P = "car-megaphone-phone-1.9.0.apk", c = "CarTalk-car-1.9.0.apk", p = "CarTalk-phone-1.9.0.apk";
        String got = assets(c, p, "update.json") + assets(c, p, C, P) + assets(C, P, c, p) + assets(P, "car-megaphone-car-1.9.0-testkey.apk", "my-car-megaphone-car-1.9.0.apk", "car-megaphone-1.9.0.apk");
        check(got.equals(c + " " + p + "；" + C + " " + P + "；" + C + " " + P + "； " + P + "；"), "安装包新旧两种名字都认，都有时下新名字的 " + got);
    }

    /** 发布页上有这几个文件时，软件会下哪两个 */
    private static String assets(String... names) throws Exception {
        org.json.JSONArray a = new org.json.JSONArray();
        for (String n : names) a.put(new org.json.JSONObject().put("name", n).put("size", 1).put("url", "u"));
        java.lang.reflect.Method m = Update.class.getDeclaredMethod("fromApi", org.json.JSONObject.class);
        m.setAccessible(true);
        org.json.JSONObject o = (org.json.JSONObject) m.invoke(null, new org.json.JSONObject().put("tag_name", "v1.9.0").put("assets", a)), none = new org.json.JSONObject();
        return (o.has("car") ? o.getJSONObject("car") : none).optString("name") + " " + (o.has("phone") ? o.getJSONObject("phone") : none).optString("name") + "；";
    }

    // ---------------------------------------------------------------- 叠歌时的人声

    static void dsp() {
        System.out.println("== 叠到歌上的人声");
        int n = 8000 * 6, piece = 3840;
        double[] quiet = new double[2], edge = new double[2];
        for (int mode = 0; mode < 2; mode++) {
            StreamDsp d = new StreamDsp(8000);
            d.setContinuous(mode == 1);
            short[] in = new short[n];
            Random r = new Random(2);
            for (int i = 0; i < n; i++) in[i] = clip((i % 16000 < 11000 ? 6000 : 500) * Math.sin(2 * Math.PI * 300 * i / 8000.0) + r.nextGaussian() * 40);
            byte[] raw = bytes(in);
            short[] out = new short[n];
            for (int off = 0; off + piece * 2 <= raw.length; off += piece * 2) {
                short[] o = shorts(d.process(Arrays.copyOfRange(raw, off, off + piece * 2)));
                System.arraycopy(o, 0, out, off / 2, o.length);
            }
            /* 接缝处的响度比片中间低多少：分片播放要渐隐防爆音，连着播就不能有 */
            double seam = 0, mid = 0;
            for (int k = 2; k * piece + 200 < n; k++) {
                if (k * piece % 16000 > 9000 || k * piece % 16000 < 1000) continue;
                seam += rms(out, k * piece - 12, k * piece + 12);
                mid += rms(out, k * piece + 400, k * piece + 1000);
            }
            edge[mode] = seam / mid;
            quiet[mode] = rms(out, 8000 * 2 - 2400, 8000 * 2 - 400) / rms(out, 8000, 8000 + 4000);
        }
        check(edge[1] > 0.85, String.format("片与片之间没有凹下去（接缝响度是中间的 %.0f%%，分片方式是 %.0f%%）", edge[1] * 100, edge[0] * 100));
        check(quiet[1] > 0.012, String.format("轻声的尾音不会被整个切掉（留下 %.1f%%）", quiet[1] * 100));
    }
}
