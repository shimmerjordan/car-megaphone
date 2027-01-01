package com.cockpitlab.core.theme;

import com.cockpitlab.core.sig.Sig;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** 主题编辑。车机触屏和电脑鼠标共用这一套操作。 */
public final class Editor {
    public static final int GRID = 10;
    private static final int UNDO = 60;

    private Theme theme;
    private String screen = Theme.CLUSTER;
    private int sel = -1;
    private boolean dirty;
    private final Deque<String> undo = new ArrayDeque<String>();
    private final Deque<String> redo = new ArrayDeque<String>();
    private float grabX, grabY;
    private boolean sizing, dragging;

    public Editor(Theme t) { theme = t; }

    public Theme theme() { return theme; }
    public String screen() { return screen; }
    public Theme.Layout layout() { return theme.get(screen); }
    public boolean dirty() { return dirty; }
    public void saved() { dirty = false; }
    public int selected() { return sel; }
    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }

    public void screen(String s) { screen = s; sel = -1; }

    public Widget current() {
        List<Widget> a = layout().items;
        return sel >= 0 && sel < a.size() ? a.get(sel) : null;
    }

    private void mark() {
        undo.push(theme.toJson());
        while (undo.size() > UNDO) undo.removeLast();
        redo.clear();
        dirty = true;
    }

    private void swap(Deque<String> from, Deque<String> to) {
        if (from.isEmpty()) return;
        to.push(theme.toJson());
        String id = theme.id;
        theme = Theme.fromJson(id, from.pop());
        dirty = true;
        if (current() == null) sel = -1;
    }

    public void undo() { swap(undo, redo); }
    public void redo() { swap(redo, undo); }

    /** 点选。从最上层往下找，返回是否点到 */
    public boolean pick(float x, float y) {
        List<Widget> a = layout().items;
        for (int i = a.size() - 1; i >= 0; i--) {
            Widget w = a.get(i);
            if (x >= w.x && x <= w.x + w.w && y >= w.y && y <= w.y + w.h) { sel = i; return true; }
        }
        sel = -1;
        return false;
    }

    /** 按下。handle 是缩放角的触控半径 */
    public void down(float x, float y, float handle) {
        Widget c = current();
        dragging = false;
        sizing = c != null && Math.abs(x - c.x - c.w) <= handle && Math.abs(y - c.y - c.h) <= handle;
        if (!sizing) {
            // 已选中的优先，免得重叠时一拖就换了对象
            boolean onCur = c != null && x >= c.x && x <= c.x + c.w && y >= c.y && y <= c.y + c.h;
            if (!onCur) pick(x, y);
            c = current();
        }
        if (c == null) return;
        grabX = sizing ? c.x + c.w - x : x - c.x;
        grabY = sizing ? c.y + c.h - y : y - c.y;
    }

    public void drag(float x, float y) {
        Widget c = current();
        if (c == null) return;
        if (!dragging) { mark(); dragging = true; c = current(); }
        if (sizing) size(c, x + grabX - c.x, y + grabY - c.y);
        else place(c, x - grabX, y - grabY);
    }

    public void up() { dragging = false; sizing = false; }

    private static float snap(float v) { return Math.round(v / GRID) * GRID; }

    /** 至少留一截在屏幕里，不会拖丢 */
    private void place(Widget c, float x, float y) {
        Theme.Layout l = layout();
        c.x = Math.max(40 - c.w, Math.min(l.w - 40, snap(x)));
        c.y = Math.max(20 - c.h, Math.min(l.h - 20, snap(y)));
    }

    private void size(Widget c, float w, float h) {
        Theme.Layout l = layout();
        boolean thin = c.type.equals("line");
        c.w = Math.max(thin ? 2 : 40, Math.min(l.w, snap(w)));
        c.h = Math.max(thin ? 2 : 20, Math.min(l.h, thin ? Math.max(2, Math.round(h)) : snap(h)));
        // 贴着左上边缩小时，别让它整个缩出屏幕
        c.x = Math.max(40 - c.w, c.x);
        c.y = Math.max(20 - c.h, c.y);
    }

    public void nudge(float dx, float dy, float dw, float dh) {
        Widget c = current();
        if (c == null) return;
        mark();
        if (dw != 0 || dh != 0) size(c, c.w + dw, c.h + dh);
        else place(c, c.x + dx, c.y + dy);
    }

    public boolean add(String type) {
        Theme.Layout l = layout();
        if (l.items.size() >= Theme.MAX_WIDGETS) return false;
        mark();
        float k = l.h / 720f;
        float w = 360 * k, h = 140 * k;
        if (type.equals("gauge")) { w = h = 420 * k; }
        else if (type.equals("tilt")) { w = 800 * k; h = 380 * k; }
        else if (type.equals("compass")) { w = 700 * k; h = 130 * k; }
        else if (type.equals("limit")) { w = h = 120 * k; }
        else if (type.equals("line")) { w = 500 * k; h = 3; }
        else if (type.equals("text")) { h = 60 * k; }
        else if (type.equals("bar")) { h = 80 * k; }
        else if (type.equals("nav")) { w = 520 * k; h = 170 * k; }
        Widget n = new Widget(type, 0, 0, w, h);
        size(n, w, h);
        place(n, (l.w - n.w) / 2, (l.h - n.h) / 2);
        if (type.equals("gauge")) n.sig(Sig.SPEED).range(0, 220, 20);
        if (type.equals("value")) n.sig(Sig.RANGE).accent(0xFF9AA3AB);
        if (type.equals("bar")) n.sig(Sig.SOC).range(0, 100, 20);
        if (type.equals("panel")) n.color(0xFF1B1F23);
        if (type.equals("line")) n.color(0x60FFFFFF);
        if (type.equals("text")) n.text("文字");
        l.items.add(n);
        sel = l.items.size() - 1;
        return true;
    }

    public void delete() {
        if (current() == null) return;
        mark();
        layout().items.remove(sel);
        sel = -1;
    }

    public void duplicate() {
        Widget c = current();
        if (c == null || layout().items.size() >= Theme.MAX_WIDGETS) return;
        mark();
        Widget n = current().copy();
        layout().items.add(n);
        sel = layout().items.size() - 1;
        place(n, n.x + 40, n.y + 40);
    }

    public void toFront(boolean front) {
        Widget c = current();
        if (c == null) return;
        mark();
        c = current();
        List<Widget> a = layout().items;
        a.remove(c);
        if (front) a.add(c); else a.add(0, c);
        sel = a.indexOf(c);
    }

    public void color(boolean accent, int c) {
        if (current() == null) return;
        mark();
        if (accent) current().accent = c; else current().color = c;
    }

    public void align(int a) { if (current() != null) { mark(); current().align = a; } }
    public void unit(boolean on) { if (current() != null) { mark(); current().unit = on; } }
    public void text(String s) { if (current() != null) { mark(); current().text = s.length() > 80 ? s.substring(0, 80) : s; } }

    public void nextSig(int dir) {
        Widget c = current();
        if (c == null) return;
        mark();
        Sig[] all = Sig.values();
        boolean numeric = !c.type.equals("value");
        int i = c.sig == null ? 0 : c.sig.ordinal();
        do { i = (i + dir + all.length) % all.length; } while (numeric && (all[i].textual() || all[i] == Sig.NAV_ICON));
        c.sig = all[i];
        if (numeric) {
            // 换信号时给一组能直接用的量程
            double hi = c.sig == Sig.SPEED ? 220 : c.sig == Sig.RPM ? 6000 : c.sig == Sig.POWER ? 300 : c.sig == Sig.RANGE ? 1000
                    : c.sig == Sig.ALTITUDE ? 5000 : c.sig == Sig.COOLANT ? 120 : c.sig == Sig.OUT_TEMP ? 50 : 100;
            double lo = c.sig == Sig.POWER || c.sig == Sig.OUTPUT ? -100 : c.sig == Sig.OUT_TEMP ? -30 : 0;
            c.range(lo, hi, (hi - lo) / 10);
        }
    }

    public void max(double v) {
        Widget c = current();
        if (c == null || v <= c.min) return;
        mark();
        c.range(c.min, v, (v - c.min) / 10);
    }

    public void rename(String name) {
        String n = name.trim();
        if (n.isEmpty()) return;
        mark();
        theme.name = n.length() > 24 ? n.substring(0, 24) : n;
    }
}
