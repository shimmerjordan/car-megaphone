package com.cockpitlab.core.cam;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * 乱来一场：谁什么时候来看、哪一路崩、停不掉、自己没了、停住，原厂什么时候用，登录断不断，都随便。
 * 那边照实车的脾气来（和 FakeCamcorder.Trouble.real 一样），应用这头照 Around 的办法去问 AroundPlan。碰到忌讳就说出来：
 * 有停住的还在就开新的；四个位子占满了又开；那边一路也没在跑、刚没的还占着位子就开；别的还在录，先停了最早开的；两路挨得太近。
 * 闹够了就不再出事：要看的几分钟里都得好，都关了要停干净。同一个种子每次都一样，出错的拿种子单独跑。
 */
final class AroundStorm {
    private static final long AGES = 1L << 60, NEVER = -1000000000, FROM = 1000000;

    private final Random d;
    private final AroundPlan p = new AroundPlan();
    private final StringBuilder did = new StringBuilder();
    private long t = FROM;
    private String wrong;

    /** 那边在跑的，先开的在前；各是什么时候有画面、停住、自己没了、崩的；这一次发过东西没有，是不是崩的，请它停理不理 */
    private final List<Integer> there = new ArrayList<>();
    private final long[] at = new long[4], pic = new long[4], still = {AGES, AGES, AGES, AGES}, end = {AGES, AGES, AGES, AGES};
    private final boolean[] sent = new boolean[4], crash = new boolean[4], deaf = new boolean[4], held = new boolean[4];
    /** 刚没了的几个，各是什么时候空出位子 */
    private final List<Long> ghosts = new ArrayList<>();
    private long lastStart = NEVER, died = NEVER;
    /** 正好在哪一路停住的那一下开了新的，躲不开：以后哪一路都开不成了 */
    private boolean spoilt;
    /** 各种毛病有多常见；原厂用的时候我们的会怎样：0 没事，1 停住、用完接着来，2 停住不再来，3 自己没了 */
    private double crashes, quiets, dumbs, ends, stills, deafs, cuts;
    private int use;
    private boolean used, rare, logged;
    private long usedTill, shutTill = NEVER;
    private final int[] users = new int[4];
    private final boolean[] warm = new boolean[4], was = new boolean[4];
    private final long[] look = new long[4];

    private AroundStorm(long seed) { d = new Random(seed); }

    /** 返回 null 是好的，不然说出错在哪、前面都做了什么 */
    static String run(long seed) {
        AroundStorm x = new AroundStorm(seed);
        String s = x.all(), h = x.did.toString();
        return s == null ? null : "种子 " + seed + "：" + s + "。前面：…" + h.substring(Math.max(0, h.length() - 700));
    }

    private void did(String s) { did.append(' ').append(s).append('@').append((t - FROM) / 100 / 10.0); }
    private void bad(String s) { did("【" + s + "】"); if (wrong == null) wrong = s + "，第 " + (t - FROM) / 1000.0 + " 秒"; }
    private double some(int one) { return d.nextInt(one) == 0 ? d.nextDouble() : 0; }

    private String all() {
        crashes = some(1) * 0.6;
        quiets = some(2) * 0.3;
        dumbs = some(3) * 0.2;
        ends = some(3) * 0.4;
        stills = some(3) * 0.4;
        deafs = some(6) * 0.2;
        cuts = d.nextInt(5) == 0 ? 0.001 : 0;
        use = d.nextInt(4);
        if (d.nextInt(4) == 0) {
            for (int i = 0; i < 4; i++) if (d.nextBoolean()) there.add(i);
            Collections.shuffle(there, d);
            for (int i : there) { at[i] = pic[i] = t; deaf[i] = d.nextInt(20) == 0; if (d.nextInt(3) == 0) still[i] = t; }
            p.leftover(t + 20000, t + 10900000, true);
            did("上次留下" + there);
        }
        // 上一个进程刚走，它开的有的也是刚没的，应用不知道是哪几路
        if (!there.isEmpty() || d.nextInt(3) == 0) {
            for (int k = d.nextInt(5 - there.size()); k > 0; k--) ghosts.add(t + 15200 - d.nextInt(3000));
            p.full(t);
            did("刚没" + ghosts.size());
        }
        long until = t + 60000 + d.nextInt(900000), next = t;
        double rate = 2000 + d.nextInt(40000);
        while (t < until && wrong == null) {
            if (t >= next) { people(); next = t + (long) (-Math.log(1 - d.nextDouble()) * rate); }
            if (d.nextDouble() < cuts && t > shutTill + 60000) cut();
            turn();
        }
        if (wrong != null) return wrong;
        // 不闹了
        crashes = quiets = dumbs = ends = stills = deafs = cuts = 0;
        boolean stone = false;
        for (int i : there) { if (end[i] > t + 1000) end[i] = AGES; if (still[i] > t + 1000) still[i] = AGES; stone |= deaf[i]; }
        // 停不掉的自己没了，应用最多隔五分钟才去看
        for (int i = 0; i < 4; i++) stone |= p.runs(i) && !there.contains(i);
        usedTill = Math.min(usedTill, t + 3000);
        if (!p.busy() || users[0] + users[1] + users[2] + users[3] == 0) come(d.nextInt(4));
        did("不闹了");
        long from = t, good = 0;
        while (t - from < 420000 && (good == 0 || t - good < 60000)) {
            turn();
            boolean all = true;
            for (int i = 0; i < 4; i++) all &= !p.wanted(i) || p.alive(i, t);
            good = !all ? 0 : good == 0 ? t : good;
        }
        if (wrong != null || spoilt) return wrong;
        if (good == 0 && !stone) return "七分钟了还没全好：" + state();
        for (int i = 0; i < 4; i++) { while (users[i] > 0) go(i); if (warm[i]) warm(i); }
        p.stay(false);
        did("都关了");
        for (from = t; t - from < (stone ? 900000 : 90000) && wrong == null; ) turn();
        if (wrong != null) return wrong;
        for (int i : there) if (!deaf[i]) return "都关了，第 " + i + " 路还在跑：" + state();
        return !stone && p.dirty() ? "都停了，还说没停干净：" + state() : null;
    }

    private String state() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 4; i++) b.append(i).append('[').append(p.wanted(i) ? "要" : "").append(p.on(i) ? "开" : "").append(p.runs(i) ? "跑" : "").append(there.contains(i) ? "在" : "").append(still[i] <= t ? "停住" : "").append(deaf[i] ? "聋" : "").append(' ').append(p.why(i)).append("] ");
        return b + p.held(t);
    }

    // ------------------------------------------------------------ 外面出的事

    private void come(int i) { users[i]++; did("来" + i); p.join(i, t); }
    private void go(int i) { users[i]--; did("走" + i); p.leave(i, t); }
    private void warm(int i) { warm[i] ^= true; did((warm[i] ? "热" : "凉") + i); p.warm(i, warm[i], t); }

    private void people() {
        int i = d.nextInt(4);
        switch (d.nextInt(9)) {
            case 0: case 1: come(i); break;
            case 2: case 3: if (users[i] > 0) go(i); break;
            case 4: warm(d.nextBoolean() ? 1 : 3); break;
            case 5: did("点" + i); p.nudge(i, t); break;
            case 6: if (!used) factory(true); break;
            case 7: for (i = 0; i < 4; i++) come(i); break;
            default: for (i = 0; i < 4; i++) while (users[i] > 0) go(i); break;
        }
    }

    private void factory(boolean on) {
        used = on;
        did(on ? "原厂用" : "原厂完");
        p.factory(on, t);
        if (on) usedTill = t + 300 + d.nextInt(d.nextInt(4) == 0 ? 40000 : 9000);
        for (int i : there) {
            if (!on) { if (held[i] && use == 1) { still[i] = AGES; held[i] = false; pic[i] = Math.max(pic[i], t + 200 + d.nextInt(2500)); } }
            else if (use == 3) { end[i] = Math.min(end[i], t + 50 + d.nextInt(400)); crash[i] = false; }
            else if (use > 0 && still[i] > t) { still[i] = t; held[i] = true; }
        }
    }

    /** 登录断了，几十秒里都登不进去。程序有时跟着停，有时还在 */
    private void cut() {
        shutTill = t + d.nextInt(40000);
        logged = false;
        did("断线");
        if (d.nextBoolean()) for (int i : there) { end[i] = t; crash[i] = false; }
    }

    /** 过 ms 毫秒：画面照来，事照出 */
    private void pass(long ms) {
        for (long to = t + ms; t < to; ) {
            t += 50;
            for (int i : new ArrayList<>(there)) {
                if (t >= end[i]) { sent[i] |= crash[i]; did((crash[i] ? "崩" : "没") + i); gone(i, crash[i]); }
                else if (t >= pic[i] && t < still[i]) { sent[i] = true; if (p.heard(i, t)) did("见" + i); }
            }
            if (used && t >= usedTill) factory(false);
        }
    }

    private void gone(int i, boolean fall) {
        int k = there.indexOf(i);
        there.remove(k);
        end[i] = AGES;
        died = t;
        // 好好录着没了的、崩的、停掉的都要过一阵才空出位子；一声不响就退的没占上
        if (fall || sent[i]) ghosts.add(t + 15200 + d.nextInt(900));
        if (!fall && k == 0 && t >= pic[i]) for (int x : there) still[x] = Math.min(still[x], t + 1000);
    }

    private int ghosts() { ghosts.removeIf(x -> x <= t); return ghosts.size(); }

    // ------------------------------------------------------------ 应用那头，照 Around 的来

    private void turn() {
        AroundPlan.Job j = p.next(t);
        for (int i = 0; i < 4; i++) {
            if (was[i] && !p.on(i) && p.why(i) != null && !used && logged) said(i);
            was[i] = p.on(i);
        }
        if (rare && !used) Arrays.fill(look, 0);
        rare = used;
        if (j == null) { if (!care()) pass(50); return; }
        if (t < shutTill) { pass(1000 + d.nextInt(3000)); did("登不进"); p.away(t); return; }
        if (!logged) login();
        if (j.what == AroundPlan.Job.LOOK) { pass(50 + d.nextInt(300)); p.found(there, t); did("看" + there); }
        else if (j.what == AroundPlan.Job.STOP) stop(j.i);
        else start(j.i);
    }

    /** 它留下的话里看得出是崩的 */
    private void said(int i) { if (!there.contains(i) && crash[i]) p.crashed(i, Math.min(t, at[i] + 1500)); }

    private void login() {
        pass(300 + d.nextInt(1200));
        logged = true;
        p.home();
        for (int i = 0; i < 4; i++) if (p.on(i) && !there.contains(i)) { said(i); p.cut(i, "断了", t); did("断" + i); }
    }

    private boolean care() {
        for (int i = 0; i < 4; i++) {
            if (!p.on(i)) continue;
            long quiet = p.quiet(i, t);
            if (quiet < (p.came(i) ? AroundPlan.STILL : 450)) { look[i] = 0; continue; }
            if (t < look[i] || t < shutTill) continue;
            look[i] = t + (used ? 10000 : quiet < 3000 ? 500 : 1500);
            if (!logged) login();
            pass(50 + d.nextInt(150));
            if (p.on(i) && !there.contains(i)) { p.gone(i, sent[i], "自己退出了", t); did("发现没了" + i); }
            return true;
        }
        return false;
    }

    private void start(int i) {
        boolean odd = false, lost = false;
        for (int k = 0; k < 4; k++) {
            if (there.contains(k) == p.runs(k)) continue;
            if (p.on(k)) { lost = true; p.gone(k, sent[k], "自己退出了", t); did("正好没了" + k); } else odd = true;
        }
        if (odd) { did("想不到"); p.doubt(t + 11000000); }
        if (odd || lost) return;
        pass(300 + d.nextInt(1000));
        p.soil(i, t + 10900000);
        if (!p.ready(i, t)) { did("不开了" + i); return; }
        p.touch(i, t + 10900000);
        did("开" + i);
        if (there.contains(i)) bad("旧的还在，又开第 " + i + " 路");
        for (int k : there) if (still[k] + 400 <= t && !deaf[k]) bad("第 " + k + " 路停住了还在，就开了第 " + i + " 路");
        if (t - lastStart < 2000) bad("隔 " + (t - lastStart) + " 毫秒又开一路");
        boolean full = there.size() + ghosts() > 3;
        if (full) bad("在跑 " + there.size() + " 路，刚没的还占着 " + ghosts() + " 个位子，又开第 " + i + " 路");
        // 唯一开着的那一路正好这一下没的，躲不开
        if (there.isEmpty() && ghosts() > 0 && t - died > 500) bad("那边一路也没有，刚没的还占着 " + ghosts() + " 个位子，又开第 " + i + " 路：整台车机会卡住");
        for (int k : there) spoilt |= still[k] <= t && !deaf[k];
        lastStart = at[i] = t;
        sent[i] = crash[i] = held[i] = false;
        still[i] = end[i] = AGES;
        pic[i] = t + 400 + d.nextInt(700);
        there.add(i);
        if (spoilt || full || used && use > 0 || d.nextDouble() < quiets) { pic[i] = AGES; end[i] = t + 150; }
        else if (d.nextDouble() < crashes) { crash[i] = true; end[i] = pic[i] + 50; pic[i] = AGES; }
        else if (d.nextDouble() < dumbs) pic[i] = AGES;
        else if (d.nextDouble() < ends) end[i] = t + 2000 + d.nextInt(200000);
        else if (d.nextDouble() < stills) still[i] = t + 2000 + d.nextInt(200000);
        deaf[i] = d.nextDouble() < deafs;
        pass(50);
        p.begun(i, t, 10800000);
        look[i] = 0;
    }

    private void stop(int i) {
        pass(100 + d.nextInt(300));
        if (!there.contains(i)) { said(i); p.stopped(i, t, false); did("本来就没了" + i); return; }
        if (deaf[i]) { pass(6000); did("停不掉" + i); p.stuck(i, t); return; }
        if (there.get(0) == i && t >= pic[i]) for (int k : there) if (k != i && still[k] > t + 1000 && !deaf[k]) bad("第 " + k + " 路还在录，就停了最早开的第 " + i + " 路");
        did("停" + i);
        gone(i, false);
        pass(150 + d.nextInt(900));
        p.stopped(i, t, true);
    }
}
