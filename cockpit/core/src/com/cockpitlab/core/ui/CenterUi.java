package com.cockpitlab.core.ui;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.Platform;
import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.cap.Steps;
import com.cockpitlab.core.cap.Tape;
import com.cockpitlab.core.demo.Demo;
import com.cockpitlab.core.gfx.Arrow;
import com.cockpitlab.core.gfx.Blank;
import com.cockpitlab.core.gfx.Gfx;
import com.cockpitlab.core.gfx.Painter;
import com.cockpitlab.core.guard.Guard;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.net.DebugApi;
import com.cockpitlab.core.net.Discovery;
import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.sig.SignalStore;
import com.cockpitlab.core.theme.Editor;
import com.cockpitlab.core.theme.Theme;
import com.cockpitlab.core.theme.Widget;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 中控触屏界面。按坦克400 中控的可用区域 2736×980 设计，别的车机整体缩放。
 * 每帧重画一遍并重新登记可点区域，状态只有 Cockpit 里那一份，不会出现界面和实际不一致。
 * 橙色只表示一件事：内容正出现在原车屏幕上。
 */
public final class CenterUi {
    public static final int W = 2736, H = 980;
    private static final int BG = 0xFF0F1113, RAIL = 0xFF16191C, PANEL = 0xFF1B1F23, LINE = 0xFF2E343A;
    private static final int INK = 0xFFF2EFE8, SUB = 0xFFA3ABB2, OFF = 0xFF666E76, LIVE = 0xFFFF8B2B, GOOD = 0xFF6CCB92, RED = 0xFFFF6A5E;
    private static final int[] SWATCH = {0xFFF2EFE8, 0xFFFFA23A, 0xFFFF6A5E, 0xFFA9C97A, 0xFF8FD3E8, 0xFF7FA6FF, 0xFF9AA3AB, 0xFF1B1F23};
    private static final String[][] PAGES = {{"project", "投屏"}, {"edit", "编辑"}, {"dash", "中控"}, {"data", "数据"}, {"capture", "采集"}, {"debug", "调试"}, {"log", "记录"}};

    private static final class Hit {
        float x, y, w, h;
        Runnable tap;
        Drag drag;
        boolean in(float px, float py) { return px >= x && px < x + w && py >= y && py < y + h; }
    }

    private interface Drag {
        void down(float x, float y);
        void move(float x, float y);
        void up();
    }

    private static final class Pane { String id; float x, y, w, h, content; }

    private final Cockpit c;
    private Gfx g, real;
    private int viewW = W, viewH = H;
    private float k = 1, lw = W, lh = H;
    private List<Hit> hits = new ArrayList<Hit>(), building;
    private List<Pane> panes = new ArrayList<Pane>(), buildingPanes;
    private Hit pressed;
    private Pane scrolling;
    private float dx, dy, lastY, ox, oy;
    private float[] clip;
    private boolean moved;
    private final Map<String, Float> scroll = new HashMap<String, Float>();
    private final Map<String, Painter> previews = new HashMap<String, Painter>();
    private boolean busy;

    private String page = "project";
    private String calib = "";
    private String ask = "";
    private String toast = "";
    private long toastUp, dashTouch, armedUp;
    private String armed = "";
    private Editor editor;
    private boolean accentPick = true;
    private List<String> ip;
    private List<File> inbox = new ArrayList<File>();
    private long ipAt, inboxAt = -9999;

    public CenterUi(Cockpit c) { this.c = c; }

    public boolean calibrating(String out) { return calib.equals(out); }
    public int[] lastSize() { return new int[]{viewW, viewH}; }
    public String page() { return page; }
    public Editor editor() { return editor; }

    public void toast(String s) { toast = s; toastUp = c.pf.up(); }

    /** 最近一次提示：什么时候、什么话。网页中控页靠它显示同一句 */
    public Object[] said() { return new Object[]{toastUp, toast}; }

    private Runnable home;
    private boolean whole = true;

    /** 从网页中控页进来时，左上角变成返回。whole 为 false 时只留数据、采集、调试、记录：投屏和主题在网页上 */
    public void inside(Runnable home, boolean whole) {
        this.home = home;
        this.whole = whole;
        if (!whole && ownPage(page)) go("capture");
    }

    public boolean whole() { return whole; }

    /** 投屏、编辑、中控：网页画法用不到的三页 */
    private static boolean ownPage(String p) { return p.equals("project") || p.equals("edit") || p.equals("dash"); }

    public void go(String p) {
        if (page.equals("edit") && !p.equals("edit") && editor != null && editor.dirty()) saveEdit();
        page = p;
        ask = "";
        calib = "";
        if (p.equals("dash")) dashTouch = c.pf.up();
    }

    /** 离下一帧还可以等多少毫秒 */
    public long idle() {
        if (pressed != null) return 16;
        // 正在投的时候预览画慢一点，把时间让给驾驶员真正在看的那两块屏
        if (busy) return c.anyLive() ? 66 : 33;
        return page.equals("dash") || page.equals("project") ? 100 : 250;
    }

    // ------------------------------------------------------------ 触摸

    private static final int DOWN = 0, MOVE = 1, UP = 2, CANCEL = 3;

    /** type：0 按下，1 移动，2 抬起，3 取消。坐标是视图像素 */
    public void touch(int type, float px, float py) {
        float x = px / k, y = py / k;
        if (page.equals("dash")) dashTouch = c.pf.up();
        if (type == DOWN) {
            pressed = null;
            scrolling = null;
            moved = false;
            dx = x;
            dy = lastY = y;
            for (int i = hits.size() - 1; i >= 0; i--) if (hits.get(i).in(x, y)) { pressed = hits.get(i); break; }
            for (Pane p : panes) if (x >= p.x && x < p.x + p.w && y >= p.y && y < p.y + p.h) scrolling = p;
            if (pressed != null && pressed.drag != null) { pressed.drag.down(x, y); scrolling = null; }
        } else if (type == MOVE) {
            if (pressed != null && pressed.drag != null) {
                if (moved || Math.abs(x - dx) + Math.abs(y - dy) > 12) { moved = true; pressed.drag.move(x, y); }
                return;
            }
            if (Math.abs(x - dx) + Math.abs(y - dy) > 26) { moved = true; if (scrolling != null) pressed = null; }
            if (moved && scrolling != null) scrollBy(scrolling, lastY - y);
            lastY = y;
        } else {
            Hit h = pressed;
            pressed = null;
            scrolling = null;
            if (h == null) return;
            if (h.drag != null) h.drag.up();
            else if (type == UP && h.in(x, y) && h.tap != null) h.tap.run();
        }
    }

    /** 手机上点画面：坐标是 0 到 1 的比例 */
    public void remoteTap(float fx, float fy) {
        // 应用在后台时系统不会重画，能点的位置还是上一页的。先按现在的样子排一遍
        if (real != null) draw(new Blank(real), viewW, viewH);
        touch(DOWN, fx * viewW, fy * viewH);
        touch(UP, fx * viewW, fy * viewH);
    }

    /** 鼠标滚轮，电脑仿真器用 */
    public void wheel(float px, float py, float by) {
        for (Pane p : panes) if (px / k >= p.x && px / k < p.x + p.w && py / k >= p.y && py / k < p.y + p.h) scrollBy(p, by);
    }

    private void scrollBy(Pane p, float d) {
        Float at = scroll.get(p.id);
        scroll.put(p.id, Math.max(0, Math.min(Math.max(0, p.content - p.h), (at == null ? 0 : at) + d)));
    }

    // ------------------------------------------------------------ 绘制入口

    public void draw(Gfx gfx, int w, int h) {
        g = gfx;
        if (!(gfx instanceof Blank)) real = gfx;
        viewW = w;
        viewH = h;
        k = Math.min(w / (float) W, h / (float) H);
        lw = w / k;
        lh = h / k;
        building = new ArrayList<Hit>();
        buildingPanes = new ArrayList<Pane>();
        busy = false;
        ox = oy = 0;
        clip = null;
        g.save();
        g.scale(k);
        g.rect(0, 0, lw, lh, 0, BG);
        if (page.equals("dash")) dash();
        else {
            rail();
            if (page.equals("project")) project();
            else if (page.equals("edit")) edit();
            else if (page.equals("data")) data();
            else if (page.equals("capture")) capture();
            else if (page.equals("debug")) debug();
            else log();
        }
        toastBar();
        g.restore();
        hits = building;
        panes = buildingPanes;
    }

    // ------------------------------------------------------------ 小零件

    private Hit hit(float x, float y, float w, float h, Runnable tap) {
        Hit t = new Hit();
        t.x = x + ox;
        t.y = y + oy;
        t.w = w;
        t.h = h;
        t.tap = tap;
        if (clip != null) {
            float r = Math.min(t.x + t.w, clip[0] + clip[2]), b = Math.min(t.y + t.h, clip[1] + clip[3]);
            t.x = Math.max(t.x, clip[0]);
            t.y = Math.max(t.y, clip[1]);
            t.w = r - t.x;
            t.h = b - t.y;
        }
        if (t.w > 0 && t.h > 0) building.add(t);
        return t;
    }

    private boolean held(float x, float y, float w, float h) {
        return pressed != null && !moved && Math.abs(pressed.x - x - ox) < 1 && Math.abs(pressed.y - y - oy) < 1
                && Math.abs(pressed.w - w) < 1 && Math.abs(pressed.h - h) < 1;
    }

    private void t(String s, float x, float base, float size, int face, int align, int color) { g.text(s, x, base, size, face, align, color); }

    private static final int PLAIN = 0, MAIN = 1, HOT = 2, BAD = 3;

    private void btn(String s, float x, float y, float w, float h, int style, boolean on, Runnable tap) {
        int bg = !on ? PANEL : style == MAIN ? INK : style == HOT ? LIVE : 0xFF2A3036;
        int fg = !on ? OFF : style == MAIN || style == HOT ? 0xFF15120D : style == BAD ? RED : INK;
        g.rect(x, y, w, h, 8, bg);
        if (on && held(x, y, w, h)) g.rect(x, y, w, h, 8, style == MAIN || style == HOT ? 0x33000000 : 0x26FFFFFF);
        float size = Math.min(36, h * 0.42f);
        t(Painter.fit(g, s, size, Gfx.BOLD, w - 20), x + w / 2, y + h / 2 + size * 0.36f, size, Gfx.BOLD, 1, fg);
        if (on) hit(x, y, w, h, tap);
    }

    private void toggle(String s, String note, float x, float y, float w, boolean on, boolean can, Runnable tap) {
        t(s, x, y + 40, 36, Gfx.BOLD, 0, can ? INK : OFF);
        if (note != null) para(note, x, y + 82, w - 170, 28, SUB, 2);
        float tx = x + w - 124;
        g.rect(tx, y + 6, 124, 64, 32, on ? INK : 0xFF343B42);
        g.circle(tx + (on ? 92 : 32), y + 38, 24, on ? 0xFF15120D : can ? SUB : OFF);
        if (can) hit(x, y - 10, w, 100, tap);
    }

    /** 画一段会换行的文字，返回下一行的基线 */
    private float para(String s, float x, float base, float w, float size, int color, int max) {
        List<String> a = Painter.wrap(g, s, size, w);
        for (int i = 0; i < a.size() && i < max; i++) {
            String line = a.get(i);
            if (i == max - 1 && a.size() > max) line = Painter.fit(g, line + "……", size, Gfx.REGULAR, w);
            t(line, x, base, size, Gfx.REGULAR, 0, color);
            base += size * 1.42f;
        }
        return base;
    }

    private float beginPane(String id, float x, float y, float w, float h, float content) {
        Pane p = new Pane();
        p.id = id;
        p.x = x;
        p.y = y;
        p.w = w;
        p.h = h;
        p.content = content;
        buildingPanes.add(p);
        float at = scroll.containsKey(id) ? Math.max(0, Math.min(scroll.get(id), Math.max(0, content - h))) : 0;
        g.save();
        g.clip(x, y, w, h);
        g.translate(0, -at);
        oy = -at;
        clip = new float[]{x, y, w, h};
        return at;
    }

    private void endPane() {
        Pane p = buildingPanes.get(buildingPanes.size() - 1);
        float at = -oy;
        g.restore();
        oy = 0;
        clip = null;
        if (p.content > p.h) {
            float len = Math.max(50, p.h * p.h / p.content), top = p.y + (p.h - len) * at / (p.content - p.h);
            g.rect(p.x + p.w - 6, top, 6, len, 3, 0x50FFFFFF);
        }
    }

    private boolean armed(String id) { return armed.equals(id) && c.pf.up() - armedUp < 3000; }
    private void arm(String id) { armed = id; armedUp = c.pf.up(); }

    private void toastBar() {
        if (toast.isEmpty() || c.pf.up() - toastUp > 3600) return;
        float w = Math.min(lw - 400, g.textW(toast, 34, Gfx.BOLD) + 80);
        g.rect((lw - w) / 2, lh - 128, w, 84, 8, INK);
        t(Painter.fit(g, toast, 34, Gfx.BOLD, w - 40), lw / 2, lh - 74, 34, Gfx.BOLD, 1, 0xFF15120D);
    }

    private void rail() {
        g.rect(0, 0, 272, lh, 0, RAIL);
        if (home != null && held(0, 0, 272, 112)) g.rect(0, 0, 272, 112, 0, 0x18FFFFFF);
        t(home != null ? "‹ 返回" : "座舱工坊", 40, 82, 40, Gfx.BOLD, 0, INK);
        if (home != null) hit(0, 0, 272, 112, home);
        float y = 16;
        for (String[] p : PAGES) {
            final String id = p[0];
            if (!whole && ownPage(id)) continue;
            y += 104;
            boolean on = page.equals(id);
            if (on) g.rect(0, y, 272, 96, 0, 0xFF252A2F);
            if (held(0, y, 272, 96)) g.rect(0, y, 272, 96, 0, 0x18FFFFFF);
            t(p[1], 40, y + 62, 38, Gfx.BOLD, 0, on ? INK : SUB);
            if (id.equals("project") && c.anyLive()) g.circle(222, y + 49, 10, LIVE);
            if (id.equals("capture") && c.cap.busy()) g.circle(222, y + 49, 10, RED);
            if (id.equals("debug") && c.pairing.online(c.pf.up())) g.circle(222, y + 49, 10, GOOD);
            hit(0, y, 272, 96, new Runnable() { @Override public void run() { go(id); } });
        }
        t(c.sig.isDemo() ? "演示数据" : "实车数据", 40, lh - 74, 30, Gfx.BOLD, 0, c.sig.isDemo() ? INK : SUB);
        t(c.guard.safeMode() ? "安全模式" : "版本 " + c.pf.version(), 40, lh - 34, 26, Gfx.REGULAR, 0, c.guard.safeMode() ? RED : OFF);
    }

    private Painter preview(String key) {
        Painter p = previews.get(key);
        if (p == null) previews.put(key, p = new Painter());
        return p;
    }

    /** 按真实屏幕的比例画，比预留的地方更高的屏就缩窄居中 */
    private void previewBox(String out, float x, float y, float w, float h, boolean live) {
        int[] s = c.shape(out);
        float k = Math.min(w / s[0], h / s[1]);
        x += (w - s[0] * k) / 2;
        y += (h - s[1] * k) / 2;
        w = s[0] * k;
        h = s[1] * k;
        Painter.Env e = c.env(out);
        e.nested = true;
        g.save();
        g.clip(x, y, w, h);
        g.translate(x, y);
        busy |= c.drawWith(preview("p." + out), out, g, Math.round(w), Math.round(h), e);
        g.restore();
        g.frame(x, y, w, h, 0, live ? 5 : 2, live ? LIVE : LINE);
    }

    // ------------------------------------------------------------ 投屏页

    private void project() {
        float side = 440, x2 = lw - side - 40, hudW = 600;
        Theme.Layout cl = c.theme().get(Theme.CLUSTER);
        // 屏幕越扁，预览就越高。给选屏按钮和操作按钮留够地方，多出来的宽度分到两边
        float cw = Math.min(x2 - hudW - 56 * 2 - 320, (lh - 214 - 130 - 28 - 96 - 24) * cl.w / cl.h), x1 = 320 + cw + (x2 - 320 - cw - hudW) / 2;
        output(Theme.CLUSTER, 320, cw, 4);
        output(Theme.HUD, x1, hudW, 2);
        t("主题", x2, 92, 44, Gfx.BOLD, 0, INK);
        List<Theme> all = c.themes.all();
        float listH = lh - 130 - 504;
        beginPane("themes", x2, 130, side, listH, all.size() * 100);
        for (int i = 0; i < all.size(); i++) {
            final Theme th = all.get(i);
            float y = 130 + i * 100;
            boolean on = c.theme().id.equals(th.id);
            g.rect(x2, y, side, 92, 8, on ? 0xFF2A3036 : PANEL);
            if (on) g.rect(x2, y, 8, 92, 0, INK);
            t(Painter.fit(g, th.name, 34, Gfx.BOLD, side - 130), x2 + 32, y + 58, 34, Gfx.BOLD, 0, on ? INK : SUB);
            t(th.builtin ? "内置" : "我的", x2 + side - 24, y + 57, 26, Gfx.REGULAR, 2, OFF);
            hit(x2, y, side, 92, new Runnable() { @Override public void run() { c.useTheme(th.id); } });
        }
        endPane();
        float y = lh - 476;
        btn("编辑这套主题", x2, y, side, 92, PLAIN, true, new Runnable() { @Override public void run() { openEditor(); } });
        final boolean fgOnly = c.foregroundOnly();
        toggle("仅前台投屏", "离开应用就收回", x2, y + 112, side, fgOnly, true, new Runnable() {
            @Override public void run() { c.foregroundOnly(!fgOnly); }
        });
        boolean any = false;
        for (String o : new String[]{Theme.CLUSTER, Theme.HUD}) {
            Platform.Screen s = c.picked(o);
            if (s != null && c.guard.trusted(o, s.sign())) any = true;
        }
        final boolean auto = c.autoEnabled();
        toggle("开机自动投", any ? "只投确认过的屏" : "先确认过一块屏", x2, y + 224, side, auto, any || auto, new Runnable() {
            @Override public void run() { c.auto(!auto); }
        });
        final boolean over = c.prefs.bool("overlay", false);
        toggle("悬浮窗方式", "看不到画面时再开", x2, y + 336, side, over, !c.anyLive(), new Runnable() {
            @Override public void run() { c.prefs.set("overlay", !over); }
        });
    }

    private void output(final String out, float x, float w, int perRow) {
        final Guard.Out o = c.guard.out(out);
        boolean live = Cockpit.live(o);
        Theme.Layout l = c.theme().get(out);
        float ph = w * l.h / l.w;
        t(Theme.screenName(out), x, 92, 44, Gfx.BOLD, 0, INK);
        String st = o.state.equals(Guard.TRIAL) ? "试投中，" + c.guard.trialLeft(out) + " 秒后自动收回" : o.state.equals(Guard.ON) ? "正在投 · 屏 " + o.display
                : o.state.equals(Guard.LOCKED) ? "已锁住" : "没有投";
        t(st, x + w, 90, 32, Gfx.BOLD, 2, live ? LIVE : o.state.equals(Guard.LOCKED) ? RED : SUB);
        previewBox(out, x, 130, w, ph, live);
        float y = 130 + ph + 28, act = lh - 214;
        if (calib.equals(out)) { calibrate(out, x, w, y, act); return; }

        final List<Platform.Screen> sub = new ArrayList<Platform.Screen>();
        for (Platform.Screen s : c.pf.screens()) if (!s.main) sub.add(s);
        final Platform.Screen pick = c.picked(out);
        if (sub.isEmpty()) para("车机没有把副屏开放给普通应用。可以先用“中控”页，把诊断报告导出来再看。", x, y + 34, w, 30, SUB, 3);
        float gap = 16, bw = (w - gap * (perRow - 1)) / perRow;
        for (int i = 0; i < sub.size() && i < 4; i++) {
            final Platform.Screen s = sub.get(i);
            float bx = x + (i % perRow) * (bw + gap), by = y + (i / perRow) * 108;
            boolean on = pick != null && pick.id == s.id;
            g.rect(bx, by, bw, 96, 8, on ? 0xFF2A3036 : PANEL);
            if (on) g.frame(bx, by, bw, 96, 8, 3, INK);
            t("屏 " + s.id, bx + 24, by + 42, 32, Gfx.BOLD, 0, live && o.display != s.id ? OFF : INK);
            t(s.w + "×" + s.h + guess(s), bx + 24, by + 78, 26, Gfx.REGULAR, 0, SUB);
            if (!live) hit(bx, by, bw, 96, new Runnable() { @Override public void run() { c.pick(out, s); ask = ""; } });
        }

        Runnable stop = new Runnable() { @Override public void run() { c.stopByHand(out, "手动停止"); } };
        Runnable restore = new Runnable() { @Override public void run() { c.restoreScreen(out); } };
        float half = (w - gap) / 2;
        float g3 = 12, b1 = Math.round((w - g3 * 2) * 0.42f), b2 = Math.round((w - g3 * 2) * 0.27f), b3 = w - g3 * 2 - b1 - b2;
        if (o.state.equals(Guard.LOCKED)) {
            btn("解除锁定", x, act, half, 104, PLAIN, true, new Runnable() { @Override public void run() { c.unlock(out); } });
            btn("恢复原厂", x + half + gap, act, half, 104, PLAIN, pick != null, restore);
            para(o.lockReason, x, act + 142, w, 28, RED, 2);
        } else if (o.state.equals(Guard.TRIAL)) {
            btn("画面正常，保留", x, act, half, 104, HOT, true, new Runnable() {
                @Override public void run() { try { c.confirm(out); } catch (Guard.Refused e) { toast(e.getMessage()); } }
            });
            btn("收回", x + half + gap, act, half, 104, PLAIN, true, stop);
            para("看一眼原车的转向灯、故障灯和挡位有没有被挡住。挡住了就点收回，再调安全区。", x, act + 142, w, 28, SUB, 2);
        } else if (o.state.equals(Guard.ON)) {
            btn("停止", x, act, b1, 104, PLAIN, true, stop);
            btn("安全区", x + b1 + g3, act, b2, 104, PLAIN, true, new Runnable() { @Override public void run() { calib = out; } });
            btn("恢复原厂", x + b1 + g3 + b2 + g3, act, b3, 104, HOT, true, restore);
        } else if (ask.equals(out)) {
            btn("已停好，试投", x, act, half, 104, HOT, true, new Runnable() { @Override public void run() { ask = ""; start(out, pick, true); } });
            btn("取消", x + half + gap, act, half, 104, PLAIN, true, new Runnable() { @Override public void run() { ask = ""; } });
            para("读不到车速和挡位。车停好、挂 P 挡了吗？", x, act + 142, w, 28, INK, 2);
        } else {
            boolean known = pick != null && c.guard.trusted(out, pick.sign());
            btn(pick == null ? "先选一块屏" : known ? Theme.join("投到", Theme.screenName(out)) : "试投 15 秒", x, act, b1, 104, HOT, pick != null && !c.guard.safeMode(),
                    new Runnable() { @Override public void run() { start(out, pick, false); } });
            btn("安全区", x + b1 + g3, act, b2, 104, PLAIN, true, new Runnable() { @Override public void run() { calib = out; } });
            btn("恢复原厂", x + b1 + g3 + b2 + g3, act, b3, 104, PLAIN, pick != null, restore);
            if (c.guard.safeMode()) para("安全模式下不能投屏，到“记录”页解除。", x, act + 142, w, 28, RED, 2);
            else if (Theme.HUD.equals(out)) para("提示：坦克400 的屏 3 为透明叠加层，无法盖住原厂 HUD，默认已用纯透明底减轻干扰。", x, act + 142, w, 26, SUB, 2);
        }
    }

    private static String guess(Platform.Screen s) {
        // 安卓车机桌面把地图卡片做成虚拟屏，也会出现在清单里
        if (s.name.startsWith("ActivityView")) return "，桌面小窗";
        if (s.w <= 800 && s.h <= 480) return "，像 HUD";
        return s.w >= s.h * 2 ? "，像仪表" : "";
    }

    private void start(String out, Platform.Screen s, boolean said) {
        if (s == null) return;
        try { c.project(out, s.id, said); }
        catch (Guard.Refused e) { if (e.code.equals("ask")) ask = out; else toast(e.getMessage()); }
    }

    private void calibrate(final String out, float x, float w, float y, float act) {
        final float[] r = c.safe(out);
        String[] n = {"左", "上", "右", "下"};
        int cols = w > 900 ? 4 : 2;
        float gap = 16, bw = (w - gap * (cols - 1)) / cols;
        for (int i = 0; i < 4; i++) {
            final int e = i;
            float bx = x + (i % cols) * (bw + gap), by = y + (i / cols) * 108;
            g.rect(bx, by, bw, 96, 8, PANEL);
            t(n[i] + " " + Math.round((i < 2 ? r[i] : 1 - r[i]) * 100) + "%", bx + bw / 2, by + 60, 32, Gfx.BOLD, 1, INK);
            t("−", bx + 42, by + 64, 48, Gfx.BOLD, 1, INK);
            t("＋", bx + bw - 42, by + 62, 40, Gfx.BOLD, 1, INK);
            hit(bx, by, bw / 2, 96, new Runnable() { @Override public void run() { margin(out, r, e, -0.01f); } });
            hit(bx + bw / 2, by, bw / 2, 96, new Runnable() { @Override public void run() { margin(out, r, e, 0.01f); } });
        }
        float half = (w - gap) / 2;
        btn("完成", x, act, half, 104, MAIN, true, new Runnable() { @Override public void run() { calib = ""; } });
        btn("恢复默认", x + half + gap, act, half, 104, PLAIN, true, new Runnable() { @Override public void run() { c.safe(out, Theme.base(out)); } });
        para("数字是离四边留出的距离。橙框以内才会有内容，原车指示灯要全在框外。", x, act + 142, w, 28, SUB, 2);
    }

    private void margin(String out, float[] r, int e, float d) {
        r[e] += e < 2 ? d : -d;
        r[e] = Math.max(0, Math.min(1, r[e]));
        if (r[2] - r[0] >= 0.2f && r[3] - r[1] >= 0.2f) c.safe(out, r);
    }

    // ------------------------------------------------------------ 编辑页

    public void openEditor() {
        Theme t = c.theme();
        if (t.builtin) t = c.themes.fork(t, c.pf.wall());
        else t = t.copy(t.id, t.name);
        editor = new Editor(t);
        page = "edit";
    }

    private void saveEdit() {
        try {
            c.themes.save(editor.theme());
            editor.saved();
            c.useTheme(editor.theme().id);
            toast("已保存 " + editor.theme().name);
        } catch (IOException e) { toast("没有存进去：" + e.getMessage()); c.box.warn("主题", "保存失败 " + e); }
    }

    private void edit() {
        if (editor == null) openEditor();
        final Editor ed = editor;
        boolean drive = Boolean.FALSE.equals(c.truth.parked(c.pf.up()));
        float x = 320;
        for (int i = 0; i < 3; i++) {
            final String s = Theme.SCREENS[i];
            boolean on = ed.screen().equals(s);
            btn(Theme.screenName(s), x + i * 172, 36, 160, 84, on ? MAIN : PLAIN, true, new Runnable() { @Override public void run() { ed.screen(s); } });
        }
        btn("撤销", x + 548, 36, 130, 84, PLAIN, ed.canUndo(), new Runnable() { @Override public void run() { ed.undo(); } });
        btn("重做", x + 690, 36, 130, 84, PLAIN, ed.canRedo(), new Runnable() { @Override public void run() { ed.redo(); } });
        float side = 620, sx = lw - side - 40, cw = sx - 40 - x;
        t(Painter.fit(g, ed.theme().name + (ed.dirty() ? "（没保存）" : ""), 32, Gfx.BOLD, cw - 850 - 200), x + 846, 90, 32, Gfx.BOLD, 0, SUB);
        hit(x + 846, 36, Math.max(60, cw - 850 - 200), 84, new Runnable() {
            @Override public void run() {
                c.pf.askText("主题名称", ed.theme().name, new Platform.TextBack() { @Override public void text(String s) { ed.rename(s); } });
            }
        });
        btn("保存", x + cw - 180, 36, 180, 84, MAIN, ed.dirty(), new Runnable() { @Override public void run() { saveEdit(); } });

        // 画布
        final Theme.Layout l = ed.layout();
        float top = 148, room = lh - top - 176, s = Math.min(cw / l.w, room / l.h);
        final float vw = l.w * s, vh = l.h * s, vx = x + (cw - vw) / 2, vy = top + (room - vh) / 2, sc = s;
        g.rect(x, top, cw, room, 0, 0xFF0A0B0D);
        g.save();
        g.clip(vx, vy, vw, vh);
        g.translate(vx, vy);
        g.scale(s);
        Painter.Env e = c.env(ed.screen());
        e.nested = true;
        e.editing = true;
        e.showSafe = false;
        e.safe = new float[]{0, 0, 1, 1};
        e.base = e.safe;
        Painter p = preview("edit");
        p.draw(g, l, c.sig, c.pf.up(), e);
        busy |= p.moving();
        g.restore();
        float[] b = Theme.base(ed.screen());
        if (b[0] > 0) g.frame(vx + b[0] * vw, vy + b[1] * vh, (b[2] - b[0]) * vw, (b[3] - b[1]) * vh, 0, 2, 0x70FF8B2B);
        g.frame(vx, vy, vw, vh, 0, 2, LINE);
        Widget cur = ed.current();
        if (cur != null) {
            float wx = vx + cur.x * s, wy = vy + cur.y * s, ww = cur.w * s, wh = cur.h * s;
            g.frame(wx, wy, ww, wh, 0, 4, INK);
            g.circle(wx + ww, wy + wh, 18, INK);
            g.circle(wx + ww, wy + wh, 12, 0xFF15120D);
        }
        Hit h = hit(x, top, cw, room, null);
        h.drag = new Drag() {
            @Override public void down(float px, float py) { ed.down((px - vx) / sc, (py - vy) / sc, 44 / sc); }
            @Override public void move(float px, float py) { ed.drag((px - vx) / sc, (py - vy) / sc); }
            @Override public void up() { ed.up(); }
        };

        // 添加控件
        t("添加", x, lh - 78, 30, Gfx.BOLD, 0, SUB);
        int per = Widget.TYPES.length;
        float ax = x + 84, bw = (cw - 84 - (per - 1) * 8) / per;
        for (int i = 0; i < per; i++) {
            final String type = Widget.TYPES[i];
            float bx = ax + i * (bw + 8);
            g.rect(bx, lh - 136, bw, 92, 8, held(bx, lh - 136, bw, 92) ? 0xFF3A4148 : PANEL);
            t(Painter.fit(g, Widget.NAMES[i], Math.min(28, bw / 3.6f), Gfx.BOLD, bw - 6), bx + bw / 2, lh - 80, Math.min(28, bw / 3.6f), Gfx.BOLD, 1, INK);
            hit(bx, lh - 136, bw, 92, new Runnable() { @Override public void run() { if (!ed.add(type)) toast("一块屏最多 60 个控件"); } });
        }
        inspector(ed, sx, side);
        if (drive) {
            g.rect(272, 0, lw - 272, lh, 0, 0xE60F1113);
            building.clear();
            rail();
            t("行驶中不能编辑", 272 + (lw - 272) / 2, lh / 2, 60, Gfx.BOLD, 1, INK);
        }
    }

    private void inspector(final Editor ed, float x, float w) {
        final Widget cur = ed.current();
        g.rect(x - 20, 0, w + 60, lh, 0, RAIL);
        if (cur == null) {
            t("没有选中控件", x, 92, 38, Gfx.BOLD, 0, INK);
            para("点画布上的控件来选中，拖动可以移动，拖右下角的圆点可以缩放。橙色细框以外默认留给原车指示灯，投出去时会裁掉。", x, 150, w, 30, SUB, 6);
            final String s = ed.screen();
            if (!s.equals(Theme.CENTER)) {
                final boolean tr = c.prefs.bool("clear." + s, Theme.HUD.equals(s));
                toggle("透明底", "能看到下面的原车画面，要那块屏支持才有效", x, 420, w, tr, true, new Runnable() {
                    @Override public void run() { c.prefs.set("clear." + s, !tr); }
                });
            }
            final Theme th = c.themes.find(ed.theme().id);
            if (th != null) btn(armed("del") ? "再点一次删除" : "删除这套主题", x, lh - 136, w, 92, BAD, true, new Runnable() {
                @Override public void run() {
                    if (!armed("del")) { arm("del"); return; }
                    if (c.themes.delete(th.id)) { c.useTheme("rings"); editor = null; page = "project"; toast("已删除 " + th.name); }
                }
            });
            return;
        }
        t(Widget.nameOf(cur.type), x, 92, 40, Gfx.BOLD, 0, INK);
        btn("复制", x + w - 260, 40, 120, 76, PLAIN, true, new Runnable() { @Override public void run() { ed.duplicate(); } });
        btn("删除", x + w - 128, 40, 128, 76, BAD, true, new Runnable() { @Override public void run() { ed.delete(); } });
        float y = 146, half = (w - 16) / 2;
        step("左", cur.x, x, y, half, ed, -10, 0, 0, 0);
        step("上", cur.y, x + half + 16, y, half, ed, 0, -10, 0, 0);
        step("宽", cur.w, x, y + 92, half, ed, 0, 0, -10, 0);
        step("高", cur.h, x + half + 16, y + 92, half, ed, 0, 0, 0, -10);
        y += 200;
        boolean sig = cur.type.equals("gauge") || cur.type.equals("value") || cur.type.equals("bar");
        if (sig) {
            Sig s = cur.sig == null ? Sig.SPEED : cur.sig;
            pick2("信号", s.label, x, y, w, new Runnable() { @Override public void run() { ed.nextSig(-1); } }, new Runnable() { @Override public void run() { ed.nextSig(1); } });
            y += 100;
            if (!cur.type.equals("value")) {
                final double st = cur.max >= 2000 ? 500 : cur.max >= 400 ? 100 : 10;
                pick2("最大值", String.valueOf(Math.round(cur.max)), x, y, w, new Runnable() { @Override public void run() { ed.max(cur.max - st); } },
                        new Runnable() { @Override public void run() { ed.max(cur.max + st); } });
                y += 100;
            }
        }
        if (cur.type.equals("text") || cur.type.equals("image")) {
            btn(cur.type.equals("text") ? "改文字：" + cur.text : cur.text.isEmpty() ? "选图片" : "图片：" + cur.text, x, y, w, 84, PLAIN, true, new Runnable() {
                @Override public void run() {
                    if (cur.type.equals("image")) { nextImage(ed); return; }
                    c.pf.askText("文字内容", cur.text, new Platform.TextBack() { @Override public void text(String s) { ed.text(s); } });
                }
            });
            y += 100;
        }
        boolean two = !cur.type.equals("text") && !cur.type.equals("panel") && !cur.type.equals("line") && !cur.type.equals("clock") && !cur.type.equals("speed") && !cur.type.equals("limit");
        if (two) {
            btn("主色", x, y, half, 72, !accentPick ? MAIN : PLAIN, true, new Runnable() { @Override public void run() { accentPick = false; } });
            btn("强调色", x + half + 16, y, half, 72, accentPick ? MAIN : PLAIN, true, new Runnable() { @Override public void run() { accentPick = true; } });
            y += 88;
        } else { t("颜色", x, y + 32, 30, Gfx.BOLD, 0, SUB); y += 52; }
        final boolean acc = two && accentPick;
        float cell = w / SWATCH.length;
        for (int i = 0; i < SWATCH.length; i++) {
            final int col = SWATCH[i];
            float cx = x + cell * (i + 0.5f);
            boolean on = (acc ? cur.accent : cur.color) == col;
            g.circle(cx, y + 40, 32, on ? INK : 0xFF3A4148);
            g.circle(cx, y + 40, on ? 25 : 29, col);
            hit(cx - cell / 2, y - 4, cell, 88, new Runnable() { @Override public void run() { ed.color(acc, col); } });
        }
        y += 104;
        if (cur.type.equals("text") || cur.type.equals("speed") || cur.type.equals("value") || cur.type.equals("clock")) {
            String[] n = {"靠左", "居中", "靠右"};
            for (int i = 0; i < 3; i++) {
                final int a = i;
                btn(n[i], x + i * (w + 16) / 3, y, (w - 32) / 3, 72, cur.align == i ? MAIN : PLAIN, true, new Runnable() { @Override public void run() { ed.align(a); } });
            }
            y += 88;
        }
        btn("移到最前", x, lh - 128, half, 84, PLAIN, true, new Runnable() { @Override public void run() { ed.toFront(true); } });
        btn("移到最后", x + half + 16, lh - 128, half, 84, PLAIN, true, new Runnable() { @Override public void run() { ed.toFront(false); } });
    }

    private void nextImage(Editor ed) {
        File[] f = c.themes.images().listFiles();
        List<String> a = new ArrayList<String>();
        if (f != null) for (File x : f) if (com.cockpitlab.core.theme.ThemeStore.okImage(x.getName())) a.add(x.getName());
        Collections.sort(a);
        if (a.isEmpty()) { toast("还没有图片。在手机「文件」页选“主题图片”传过来"); return; }
        ed.text(a.get((a.indexOf(ed.current().text) + 1) % a.size()));
    }

    private void step(String n, float v, float x, float y, float w, final Editor ed, final float a, final float b, final float d, final float e) {
        pick2(n, String.valueOf(Math.round(v)), x, y, w, new Runnable() { @Override public void run() { ed.nudge(a, b, d, e); } },
                new Runnable() { @Override public void run() { ed.nudge(-a, -b, -d, -e); } });
    }

    private void pick2(String n, String v, float x, float y, float w, Runnable less, Runnable more) {
        g.rect(x, y, w, 84, 8, 0xFF22272C);
        if (held(x, y, w / 2, 84)) g.rect(x, y, w / 2, 84, 8, 0x20FFFFFF);
        if (held(x + w / 2, y, w / 2, 84)) g.rect(x + w / 2, y, w / 2, 84, 8, 0x20FFFFFF);
        t("−", x + 36, y + 57, 44, Gfx.BOLD, 1, INK);
        t("＋", x + w - 36, y + 55, 36, Gfx.BOLD, 1, INK);
        t(Painter.fit(g, n + " " + v, 32, Gfx.BOLD, w - 130), x + w / 2, y + 54, 32, Gfx.BOLD, 1, INK);
        hit(x, y, w / 2, 84, less);
        hit(x + w / 2, y, w / 2, 84, more);
    }

    // ------------------------------------------------------------ 中控仪表台

    private void dash() {
        Painter.Env e = c.env(Theme.CENTER);
        e.nested = true;
        g.rect(0, 0, lw, lh, 0, c.theme().get(Theme.CENTER).bg | 0xFF000000);
        busy |= c.drawWith(preview("dash"), Theme.CENTER, g, Math.round(lw), Math.round(lh), e);
        if (c.pf.up() - dashTouch < 5000) btn("返回", lw - 220, 24, 180, 84, MAIN, true, new Runnable() { @Override public void run() { go("project"); } });
    }

    // ------------------------------------------------------------ 数据页

    private void data() {
        float side = 700, sx = lw - side - 40, x = 320, w = sx - 60 - x, colW = (w - 40) / 2;
        t("信号", x, 92, 44, Gfx.BOLD, 0, INK);
        long now = c.pf.up();
        Sig[] all = Sig.values();
        int rows = (all.length + 1) / 2;
        float rh = 88;
        beginPane("sig", x, 130, w, lh - 160, rows * rh);
        for (int i = 0; i < all.length; i++) {
            Sig s = all[i];
            float bx = x + (i / rows) * (colW + 40), by = 130 + (i % rows) * rh;
            SignalStore.Val v = c.sig.last(s);
            boolean fresh = v != null && now - v.at <= s.maxAge;
            t(s.label, bx, by + 54, 32, Gfx.REGULAR, 0, SUB);
            String val = v == null ? "没有" : s.textual() ? v.text : (Math.abs(v.num) < 100 && v.num != Math.rint(v.num) ? String.format("%.1f", v.num) : String.valueOf(Math.round(v.num))) + " " + s.unit;
            if (s == Sig.TURN && v != null) val = new String[]{"关", "右", "左", "双闪"}[(int) v.num & 3];
            if (s == Sig.IGNITION && v != null) val = new String[]{"未知", "锁止", "关", "附件", "开", "启动"}[(int) v.num];
            if (s == Sig.NAV_ICON && v != null) val = Math.round(v.num) + "（" + Arrow.name((int) v.num) + "）";
            t(Painter.fit(g, val, 34, Gfx.BOLD, 380), bx + 190, by + 54, 34, Gfx.BOLD, 0, fresh ? INK : OFF);
            if (v != null) t(v.src + " " + (fresh ? (now - v.at < 1000 ? "刚刚" : (now - v.at) / 1000 + " 秒前") : "已过期"), bx + colW - 14, by + 54, 26, Gfx.REGULAR, 2, fresh ? SUB : RED);
            g.rect(bx, by + rh - 2, colW - 14, 2, 0, LINE);
        }
        endPane();

        t("用哪种数据", sx, 92, 44, Gfx.BOLD, 0, INK);
        final boolean demo = c.sig.isDemo();
        btn("实车", sx, 130, (side - 16) / 2, 96, demo ? PLAIN : MAIN, true, new Runnable() { @Override public void run() { c.demo(false); } });
        btn("演示", sx + (side + 16) / 2, 130, (side - 16) / 2, 96, demo ? MAIN : PLAIN, true, new Runnable() { @Override public void run() { c.demo(true); } });
        float y = 250;
        if (demo) {
            float bw = (side - 36) / 4;
            for (int i = 0; i < Demo.IDS.length; i++) {
                final String id = Demo.IDS[i];
                btn(Demo.NAMES[i], sx + i * (bw + 12), y, bw, 84, c.demo.scene().equals(id) ? MAIN : PLAIN, true, new Runnable() { @Override public void run() { c.demo.scene(id, c.pf.up()); } });
            }
            y += 108;
        }
        t("数据来源", sx, y + 52, 38, Gfx.BOLD, 0, INK);
        y += 100;
        Map<String, Cockpit.Src> src = c.sources();
        float tall = 0;
        for (Cockpit.Src v : src.values()) tall += srcH(v, side);
        beginPane("src", sx, y - 24, side, lh - y + 14, tall);
        for (Map.Entry<String, Cockpit.Src> e : src.entrySet()) {
            Cockpit.Src v = e.getValue();
            float bw = srcBtn(v);
            t(e.getKey(), sx, y + 14, 32, Gfx.BOLD, 0, INK);
            para(v.state, sx, y + 54, side - bw - 40, 28, SUB, 3);
            if (v.action != null) btn(v.action, sx + side - bw - 14, y - 12, bw, 84, PLAIN, true, v.go);
            y += srcH(v, side);
        }
        endPane();
    }

    private static float srcBtn(Cockpit.Src v) { return v.action == null ? 0 : 176; }

    /** 说明越长，这一项越高，最多三行 */
    private float srcH(Cockpit.Src v, float side) { return 84 + 40 * Math.max(1, Math.min(3, Painter.wrap(g, v.state, 28, side - srcBtn(v) - 40).size())); }

    // ------------------------------------------------------------ 采集页

    private void capture() {
        float side = 760, sx = lw - side - 40, x = 320, w = sx - 60 - x;
        if (c.cap.busy()) {
            capturing(x, w);
            captureState(sx, side);
            return;
        }
        t("采集", x, 92, 44, Gfx.BOLD, 0, INK);
        para("把车上的数录下来，弄清哪个是什么，回家做仿真也用它。只读，不改车上任何东西。", x, 150, w, 30, SUB, 2);
        float y = 210;
        y = captureCard(Capture.CHECK, "照着提示把车窗、车门、空调一样样开一次关一次，" + Steps.check().size() + " 步，约 15 分钟，没有的跳过。停在空地，P 挡，手刹拉好。", x, y, w);
        y = captureCard(Capture.PARK, "照着提示做 " + Steps.park().size() + " 个小动作，约 10 分钟。停在空地，P 挡，手刹拉好，车前车后不站人。开着 USB 调试能多读一批，没开也行。", x, y, w);
        Cockpit.Src gps = c.sources().get("定位");
        final boolean ask = gps != null && gps.action != null;
        y = captureCard(Capture.DRIVE, "停着点开始，再正常开一段，到了停好再点停止。路上不用管它，最长录一小时。" + (ask ? "先允许定位，才有卫星车速作对照。" : ""), x, y, w);
        if (ask) { btn("允许定位", x, y, 340, 88, PLAIN, true, gps.go); y += 112; }
        if (c.cap.skipped() > 0) {
            t("有 " + c.cap.skipped() + " 项上次读到时车机重启了，会跳过", x, y + 56, 30, Gfx.REGULAR, 0, RED);
            btn("下次再试", x + w - 260, y, 260, 88, PLAIN, true, new Runnable() { @Override public void run() { c.cap.forgive(); } });
            y += 112;
        }
        if (!c.cap.said().isEmpty()) para(c.cap.said(), x, y + 40, w, 32, INK, 2);

        t("采集包", sx, 92, 44, Gfx.BOLD, 0, INK);
        // 每次都现读，不留旧的：刚录完就点，存走的得是新包
        final List<File> a = c.cap.packs();
        final Map<String, Object> tell = c.reports.state();
        final boolean on = Boolean.TRUE.equals(tell.get("on")), sending = Boolean.TRUE.equals(tell.get("busy"));
        String sent = Json.str(tell, "id", ""), why = Json.str(tell, "why", "");
        para(a.isEmpty() ? "录好的包会出现在这里。" : sending ? "正在发给作者。" : !sent.isEmpty() ? "已发给作者，编号 " + sent : !why.isEmpty() ? "没有发出去：" + why
                : on ? "车架号、位置、电话这些都涂掉了，可以直接发给作者。" : "手机上的座舱助手连着时，会自己把包下载过去。没有手机就存到车机下载目录，再用文件管理拷到 U 盘。", sx, 150, side, 28, SUB, 3);
        beginPane("packs", sx, 270, side, lh - 300, a.size() * 208);
        for (int i = 0; i < a.size(); i++) {
            final File f = a.get(i);
            float by = 270 + i * 208;
            t(Painter.fit(g, f.getName(), 32, Gfx.BOLD, side - 200), sx, by + 48, 32, Gfx.BOLD, 0, INK);
            t(DebugApi.size(f.length()), sx + side - 24, by + 48, 28, Gfx.REGULAR, 2, SUB);
            float at = sx;
            if (on) {
                final String go = "send" + f.getName();
                btn(armed(go) ? "再点一次" : "发给作者", at, by + 80, 232, 88, MAIN, !sending, new Runnable() {
                    @Override public void run() { if (armed(go)) sendPack(f); else arm(go); }
                });
                at += 248;
            }
            btn("存到下载目录", at, by + 80, 272, 88, PLAIN, true, new Runnable() { @Override public void run() { sharePack(f); } });
            at += 288;
            final String id = "pack" + f.getName();
            btn(armed(id) ? on ? "再点一次" : "再点一次删除" : "删除", at, by + 80, sx + side - 24 - at, 88, BAD, true, new Runnable() {
                @Override public void run() { if (!armed(id)) { arm(id); return; } toast(c.cap.delete(f) ? "已删除" : "删不掉"); }
            });
            g.rect(sx, by + 192, side - 14, 2, 0, LINE);
        }
        endPane();
    }

    private float captureCard(final String mode, String note, float x, float y, float w) {
        float h = 196;
        g.rect(x, y, w, h, 8, PANEL);
        t(Capture.title(mode), x + 36, y + 66, 40, Gfx.BOLD, 0, INK);
        para(note, x + 36, y + 116, w - 400, 28, SUB, 2);
        btn("开始", x + w - 316, y + 36, 280, 124, MAIN, true, new Runnable() {
            @Override public void run() { String bad = c.cap.start(mode, Collections.<String>emptyList()); if (bad != null) toast(bad); }
        });
        return y + h + 24;
    }

    private void sendPack(final File f) {
        try { c.reports.act(Json.map("what", "采集", "pack", f.getName())); }
        catch (Exception e) { toast(e.getMessage()); }
    }

    /** 几兆的文件，复制时不占着界面 */
    private void sharePack(final File f) {
        toast("正在复制");
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                final String said = c.cap.share(f);
                c.pf.runUi(new Runnable() { @Override public void run() { toast(said); } });
            }
        }, "pack-share");
        t.setDaemon(true);
        t.start();
    }

    private void act(String what) { String bad = c.cap.act(what); if (bad != null) toast(bad); }

    private Runnable doing(final String what) { return new Runnable() { @Override public void run() { act(what); } }; }

    /** 大字。开车门、低头看挡杆时扫一眼就够 */
    private float big(String s, float x, float base, float w, float size) {
        for (String l : Painter.wrap(g, s, size, w * 0.92f)) { t(l, x, base, size, Gfx.BOLD, 0, INK); base += size * 1.3f; }
        return base;
    }

    private void capturing(float x, float w) {
        Capture p = c.cap;
        float act = lh - 190, gap = 16;
        Steps.Step s = p.step();
        if (s != null) {
            t(s.group, x, 92, 44, Gfx.BOLD, 0, INK);
            t("第 " + (p.stepIndex() + 1) + " 步，共 " + p.steps() + " 步", x + w, 90, 32, Gfx.BOLD, 2, SUB);
            g.rect(x, 124, w, 8, 4, LINE);
            g.rect(x, 124, w * (p.stepIndex() + 1) / p.steps(), 8, 4, SUB);
            float y = big(s.text, x, 290, w, 92);
            if (!s.hint.isEmpty()) para(s.hint, x, y + 6, w, 40, SUB, 2);
            if (s.auto > 0) { t("不用按，还有 " + p.left() + " 秒", x, act + 88, 44, Gfx.BOLD, 0, SUB); return; }
            float bw = (w - 560 - gap * 3) / 3;
            btn(p.settling() ? "记下了" : "做完了", x, act, 560, 150, MAIN, !p.settling(), doing("next"));
            btn("上一步", x + 560 + gap, act, bw, 150, PLAIN, !p.settling() && p.stepIndex() > 0, doing("back"));
            btn("跳过", x + 560 + gap * 2 + bw, act, bw, 150, PLAIN, !p.settling(), doing("skip"));
            btn("跳过这一组", x + 560 + gap * 3 + bw * 2, act, bw, 150, PLAIN, !p.settling(), doing("group"));
            return;
        }
        boolean drive = p.phase().equals(Capture.DRIVE), pack = p.phase().equals(Capture.PACK), check = p.mode().equals(Capture.CHECK);
        t(Capture.title(p.mode()), x, 92, 44, Gfx.BOLD, 0, INK);
        t(clock(p.elapsed()), x + w, 92, 44, Gfx.DIGIT, 2, SUB);
        float y = big(pack ? "正在打包" : drive ? "正在录，放心开车" : p.mode().equals(Capture.EXTRA) ? "正在照清单读" : check ? "动作做完了，正在收尾" : "动作做完了，正在读参数", x, 290, w, 92);
        para(pack ? "马上就好。" : drive ? "不用管它。到了停好、挂 P 挡，再点停下。" : check ? "不到一分钟。" : "要几分钟。车保持通电，先别锁车。", x, y + 6, w, 40, SUB, 2);
        if (!p.adbState().isEmpty()) para(p.adbState(), x, y + 130, w, 36, INK, 2);
        if (pack) return;
        btn("停下并保存", x, act, 560, 150, MAIN, true, doing("stop"));
        drop(x + 560 + gap, act, 320, 150);
        if (p.adbState().startsWith("等")) btn("不等授权了", x + 880 + gap * 2, act, 360, 150, PLAIN, true, doing("skip"));
    }

    private void drop(float x, float y, float w, float h) {
        btn(armed("drop") ? "再点一次不要" : "不要了", x, y, w, h, BAD, true, new Runnable() {
            @Override public void run() { if (armed("drop")) act("cancel"); else arm("drop"); }
        });
    }

    private static String clock(long ms) { return String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60); }

    /** 右边一栏：现在录到了什么 */
    private void captureState(float x, float w) {
        Capture p = c.cap;
        g.rect(x - 28, 0, w + 68, lh, 0, RAIL);
        t("QNX 日志", x, 92, 36, Gfx.BOLD, 0, INK);
        t(p.lines(Tape.QNX) + " 行", x + w, 92, 36, Gfx.BOLD, 2, INK);
        float y = para(p.qnxState(), x, 144, w, 28, SUB, 3);
        t(Painter.fit(g, p.lastLine().trim().replaceAll("\\s+", " "), 26, Gfx.REGULAR, w), x, y, 26, Gfx.REGULAR, 0, OFF);
        y += 62;
        for (String s : p.others()) y = para(s, x, y, w, 28, s.contains(Capture.NOT) ? INK : SUB, 2) + 4;
        y += 14;
        boolean gps = c.truth.get(Sig.SPEED, c.pf.up()) != null;
        if (p.phase().equals(Capture.DRIVE)) { t(gps ? "车速对照：有" : "车速对照：没有，等卫星或没允许定位", x, y, 30, Gfx.REGULAR, 0, gps ? GOOD : SUB); y += 60; }
        List<Capture.Result> r = p.results();
        int ok = 0;
        for (Capture.Result v : r) if (v.ok) ok++;
        // 核对数据时动作做完了才读
        if (!p.mode().equals(Capture.DRIVE) && !(p.mode().equals(Capture.CHECK) && p.step() != null)) {
            t("参数", x, y, 36, Gfx.BOLD, 0, INK);
            t("读到 " + ok + " 项" + (r.size() > ok ? "，没读到 " + (r.size() - ok) + " 项" : ""), x + w, y, 30, Gfx.REGULAR, 2, SUB);
            y += 52;
            String now = p.nowQnx().isEmpty() ? p.nowApp() : p.nowQnx();
            if (!now.isEmpty()) t(Painter.fit(g, "正在读 " + now, 28, Gfx.REGULAR, w), x, y, 28, Gfx.REGULAR, 0, INK);
            y += 50;
            float room = lh - 250 - y;
            for (int i = r.size() - 1; i >= 0 && room > 0; i--, y += 44, room -= 44) {
                Capture.Result v = r.get(i);
                t(Painter.fit(g, (v.ok ? "" : "没读到 ") + v.name + (v.note == null ? "" : "，" + v.note), 26, Gfx.REGULAR, w), x, y, 26, Gfx.REGULAR, 0, v.ok ? OFF : SUB);
            }
        }
        if (p.step() == null) return;
        // 动作做到一半想收工
        float half = (w - 16) / 2;
        btn(p.mode().equals(Capture.CHECK) ? "剩下的不做了" : "动作不做了，去读参数", x, lh - 232, w, 88, PLAIN, true, doing("read"));
        btn("停下并保存", x, lh - 128, half, 88, PLAIN, true, doing("stop"));
        drop(x + half + 16, lh - 128, half, 88);
    }

    // ------------------------------------------------------------ 调试页

    private void debug() {
        float x = 320, w = (lw - x - 40 - 80) / 2, x2 = x + w + 80;
        final boolean on = c.debugOn();
        t("手机调试", x, 92, 44, Gfx.BOLD, 0, INK);
        toggle(on ? "已打开" : "已关闭", "手机和车机连同一个 Wi-Fi，或让车机连手机热点", x, 130, w, on, true, new Runnable() { @Override public void run() { c.debug(!on); } });
        float y = 292;
        if (!c.debugError().isEmpty()) y = para(c.debugError(), x, y, w, 30, RED, 2) + 10;
        if (on) {
            if (c.pf.up() - ipAt > 3000 || ip == null) { ip = Discovery.addresses(); ipAt = c.pf.up(); }
            t("车机地址", x, y + 6, 30, Gfx.REGULAR, 0, SUB);
            t(ip.isEmpty() ? "没有连上网络" : Painter.fit(g, ip.get(0) + (c.port() == Discovery.HTTP_PORT ? "" : ":" + c.port()), 46, Gfx.DIGIT, w - 180), x + 170, y + 10, 46, ip.isEmpty() ? Gfx.BOLD : Gfx.DIGIT, 0, INK);
            if (ip.size() > 1) t("也可能是 " + Painter.fit(g, ip.subList(1, ip.size()).toString().replaceAll("[\\[\\]]", ""), 26, Gfx.REGULAR, w - 300), x + 170, y + 52, 26, Gfx.REGULAR, 0, SUB);
            y += 100;
            String pin = c.pairing.pin(c.pf.up());
            if (pin == null) btn("显示配对码", x, y, 420, 104, MAIN, true, new Runnable() { @Override public void run() { c.pairing.open(c.pf.up()); } });
            else {
                t(pin.substring(0, 3) + " " + pin.substring(3), x, y + 100, 120, Gfx.DIGIT, 0, INK);
                t("在手机上输入，" + c.pairing.left(c.pf.up()) + " 秒内有效", x, y + 156, 30, Gfx.REGULAR, 0, SUB);
            }
            y += 236;
            List<Object> peers = c.pairing.peers();
            t(peers.isEmpty() ? "还没有配对的手机" : "已配对", x, y, 34, Gfx.BOLD, 0, peers.isEmpty() ? SUB : INK);
            for (int i = 0; i < peers.size() && i < 3; i++) {
                final int n = peers.size() - 1 - i;
                Map<String, Object> p = Json.obj(peers.get(n));
                String name = Json.str(p, "name", "手机");
                float py = y + 28 + i * 96;
                t(Painter.fit(g, name, 34, Gfx.REGULAR, w - 420), x, py + 52, 34, Gfx.REGULAR, 0, INK);
                if (c.pairing.online(p, c.pf.up())) t("正在连接", x + w - 170, py + 52, 28, Gfx.REGULAR, 2, GOOD);
                btn(armed("peer" + n) ? "确定？" : "移除", x + w - 150, py + 4, 150, 80, BAD, true, new Runnable() {
                    @Override public void run() { if (armed("peer" + n)) { c.pairing.remove(n); c.cams.kick("车机上移除了这部手机"); armed = ""; } else arm("peer" + n); }
                });
            }
        }
        t("收到的文件", x2, 92, 44, Gfx.BOLD, 0, INK);
        if (c.pf.up() - inboxAt > 1500) {
            inboxAt = c.pf.up();
            File[] f = c.pf.inbox().listFiles();
            inbox = new ArrayList<File>();
            if (f != null) for (File v : f) if (v.isFile() && !v.getName().endsWith(".part")) inbox.add(v);
            Collections.sort(inbox, new java.util.Comparator<File>() { @Override public int compare(File p, File q) { return Long.compare(q.lastModified(), p.lastModified()); } });
        }
        List<File> a = inbox;
        if (a.isEmpty()) para("手机传来的文件会出现在这里，安装包可以直接点安装。", x2, 170, w, 30, SUB, 3);
        beginPane("inbox", x2, 130, w, lh - 160, a.size() * 108);
        for (int i = 0; i < a.size(); i++) {
            final File v = a.get(i);
            float by = 130 + i * 108;
            boolean apk = v.getName().toLowerCase(Locale.ROOT).endsWith(".apk");
            t(Painter.fit(g, v.getName(), 32, Gfx.BOLD, w - 200), x2, by + 44, 32, Gfx.BOLD, 0, INK);
            t(DebugApi.size(v.length()) + "，" + new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(v.lastModified())), x2, by + 84, 26, Gfx.REGULAR, 0, SUB);
            if (apk) btn("安装", x2 + w - 170, by + 10, 150, 84, PLAIN, true, new Runnable() {
                @Override public void run() {
                    if (Boolean.FALSE.equals(c.truth.parked(c.pf.up()))) { toast("先停好、挂 P 挡再装"); return; }
                    try { toast(c.pf.install(v)); } catch (Exception e) { toast("打不开安装界面：" + e.getMessage()); c.box.warn("安装", e.toString()); }
                }
            });
            g.rect(x2, by + 106, w - 14, 2, 0, LINE);
        }
        endPane();
    }

    // ------------------------------------------------------------ 记录页

    private void log() {
        float x = 320, w = lw - x - 40, y = 130;
        t("记录", x, 92, 44, Gfx.BOLD, 0, INK);
        t("重启、崩溃前的最后几步都在这里", x + 120, 90, 30, Gfx.REGULAR, 0, SUB);
        if (c.guard.safeMode()) {
            g.rect(x, y, w, 120, 8, 0xFF3A1F1C);
            String why = "最近连续几次没撑过一分钟，已进入安全模式：不投屏，也不连车辆接口。先看下面出事前的最后几步，再决定要不要解除。";
            para(why, x + 32, y + (Painter.wrap(g, why, 30, w - 420).size() > 1 ? 50 : 70), w - 420, 30, INK, 2);
            btn("解除安全模式", x + w - 330, y + 16, 300, 88, MAIN, true, new Runnable() {
                @Override public void run() { c.guard.leaveSafeMode(); c.box.step("保护", "手动解除安全模式"); toast("已解除。投屏和车辆接口要自己重新打开"); }
            });
            y += 144;
        }
        List<BlackBox.Line> a = c.box.after(0, 200);
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.CHINA);
        float rh = 62;
        beginPane("log", x, y, w, lh - y - 30, a.size() * rh);
        for (int i = 0; i < a.size(); i++) {
            BlackBox.Line l = a.get(a.size() - 1 - i);
            float by = y + i * rh;
            if (by + oy > lh || by + rh + oy < y) continue;
            int col = l.level == BlackBox.BAD ? RED : l.level == BlackBox.WARN ? 0xFFF1C878 : INK;
            t(fmt.format(new Date(l.wall)), x, by + 42, 26, Gfx.DIGIT, 0, OFF);
            t(Painter.fit(g, l.tag, 28, Gfx.BOLD, 150), x + 160, by + 42, 28, Gfx.BOLD, 0, SUB);
            int nl = l.msg.indexOf('\n');
            t(Painter.fit(g, nl < 0 ? l.msg : l.msg.substring(0, nl), 30, Gfx.REGULAR, w - 350), x + 324, by + 42, 30, Gfx.REGULAR, 0, col);
        }
        endPane();
    }

    /** 测试用：现在能点的位置，每项是中心点坐标（视图像素） */
    public List<float[]> spots() {
        List<float[]> a = new ArrayList<float[]>();
        for (Hit h : hits) a.add(new float[]{(h.x + h.w / 2) * k, (h.y + h.h / 2) * k, h.w, h.h});
        return a;
    }
}
