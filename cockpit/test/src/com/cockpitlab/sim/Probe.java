package com.cockpitlab.sim;

import com.cockpitlab.core.gfx.Gfx;

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 假画布：不真的画，只记下每段文字在哪里、有没有超出画布。 */
final class Probe implements Gfx {
    record Txt(String s, float x, float y, float w, float size) { }

    final List<Txt> texts = new ArrayList<>();
    private final G2d measure = new G2d(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB));
    private AffineTransform t = new AffineTransform();
    private final Deque<AffineTransform> stack = new ArrayDeque<>();

    @Override public void save() { stack.push(new AffineTransform(t)); }
    @Override public void restore() { t = stack.pop(); }
    int depth() { return stack.size(); }
    @Override public void translate(float x, float y) { t.translate(x, y); }
    @Override public void scale(float s) { t.scale(s, s); }
    @Override public void rotate(float d, float cx, float cy) { t.rotate(Math.toRadians(d), cx, cy); }
    @Override public void clip(float x, float y, float w, float h) { num(x, y, w, h); }
    @Override public void clear(int c) { }
    @Override public void rect(float x, float y, float w, float h, float r, int c) { num(x, y, w, h, r); }
    @Override public void frame(float x, float y, float w, float h, float r, float s, int c) { num(x, y, w, h, r, s); }
    @Override public void line(float a, float b, float c, float d, float s, int col, boolean round) { num(a, b, c, d, s); }
    @Override public void arc(float cx, float cy, float r, float a, float b, float s, int c, boolean round) { num(cx, cy, r, a, b, s); }
    @Override public void circle(float x, float y, float r, int c) { num(x, y, r); }
    @Override public void poly(float[] p, int c) { num(p); }
    @Override public boolean image(String n, float x, float y, float w, float h, float a) { return false; }
    @Override public float textW(String s, float size, int face) { return measure.textW(s, size, face); }

    @Override public void text(String s, float x, float y, float size, int face, int align, int c) {
        num(x, y, size);
        float w = textW(s, size, face), left = align == CENTER ? x - w / 2 : align == RIGHT ? x - w : x;
        Point2D p = t.transform(new Point2D.Float(left, y - size * 0.35f), null);
        texts.add(new Txt(s, (float) p.getX(), (float) p.getY(), (float) (w * t.getScaleX()), size));
    }

    private static void num(float... v) { for (float f : v) if (Float.isNaN(f) || Float.isInfinite(f)) throw new AssertionError("画了非法坐标 " + f); }

    Txt find(String s) {
        for (Txt x : texts) if (x.s.equals(s)) return x;
        for (Txt x : texts) if (x.s.contains(s)) return x;
        return null;
    }
}
