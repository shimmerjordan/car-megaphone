package com.cockpitlab.core.gfx;

/**
 * 画布接口。车机上由 android.graphics.Canvas 实现，电脑仿真器由 Java2D 实现。
 * 角度单位是度，0 度在三点钟方向，顺时针为正。text 的 y 是基线。
 */
public interface Gfx {
    int LEFT = 0;
    int CENTER = 1;
    int RIGHT = 2;

    int REGULAR = 0;
    int BOLD = 1;
    /** 数字专用字体 B612 Bold */
    int DIGIT = 2;

    void save();
    void restore();
    void translate(float x, float y);
    void scale(float s);
    void rotate(float deg, float cx, float cy);
    void clip(float x, float y, float w, float h);

    /** 把整块画布换成这个颜色，透明色也会真的变透明 */
    void clear(int argb);
    void rect(float x, float y, float w, float h, float r, int argb);
    void frame(float x, float y, float w, float h, float r, float stroke, int argb);
    void line(float x1, float y1, float x2, float y2, float stroke, int argb, boolean round);
    void arc(float cx, float cy, float r, float start, float sweep, float stroke, int argb, boolean round);
    void circle(float cx, float cy, float r, int argb);
    void poly(float[] xy, int argb);
    void text(String s, float x, float y, float size, int face, int align, int argb);
    float textW(String s, float size, int face);

    /** 画主题图片，找不到就返回 false */
    boolean image(String name, float x, float y, float w, float h, float alpha);
}
