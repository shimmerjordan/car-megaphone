package com.cockpitlab.core.gfx;

/** 只排版不落笔的画布：量字宽借用真画布，其余什么都不做。 */
public final class Blank implements Gfx {
    private final Gfx real;

    public Blank(Gfx real) { this.real = real; }

    @Override public float textW(String s, float size, int face) { return real.textW(s, size, face); }
    @Override public void save() { }
    @Override public void restore() { }
    @Override public void translate(float x, float y) { }
    @Override public void scale(float s) { }
    @Override public void rotate(float deg, float cx, float cy) { }
    @Override public void clip(float x, float y, float w, float h) { }
    @Override public void clear(int argb) { }
    @Override public void rect(float x, float y, float w, float h, float r, int argb) { }
    @Override public void frame(float x, float y, float w, float h, float r, float stroke, int argb) { }
    @Override public void line(float x1, float y1, float x2, float y2, float stroke, int argb, boolean round) { }
    @Override public void arc(float cx, float cy, float r, float start, float sweep, float stroke, int argb, boolean round) { }
    @Override public void circle(float cx, float cy, float r, int argb) { }
    @Override public void poly(float[] xy, int argb) { }
    @Override public void text(String s, float x, float y, float size, int face, int align, int argb) { }
    @Override public boolean image(String name, float x, float y, float w, float h, float alpha) { return true; }
}
