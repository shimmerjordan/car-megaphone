package com.cockpitlab.sim;

import com.cockpitlab.core.gfx.Gfx;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 用 Java2D 实现核心的画布，画在一张图片上。 */
final class G2d implements Gfx {
    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);
    private static final Font[] BASE = new Font[3];
    private static final Map<Long, Font> SIZED = new ConcurrentHashMap<>();
    private static final Map<String, BufferedImage> IMAGES = new ConcurrentHashMap<>();
    private static File imageDir;

    private final BufferedImage img;
    private final Deque<Graphics2D> stack = new ArrayDeque<>();
    private Graphics2D g;

    static void fonts(File b612) {
        BASE[REGULAR] = new Font("Microsoft YaHei", Font.PLAIN, 1);
        BASE[BOLD] = new Font("Microsoft YaHei", Font.BOLD, 1);
        try { BASE[DIGIT] = Font.createFont(Font.TRUETYPE_FONT, b612); }
        catch (Exception e) { throw new IllegalStateException("数字字体读不出来：" + b612, e); }
    }

    static void images(File dir) { imageDir = dir; }

    G2d(BufferedImage img) {
        this.img = img;
        g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    }

    void dispose() { while (!stack.isEmpty()) restore(); g.dispose(); }

    @Override public void save() { stack.push(g); g = (Graphics2D) g.create(); }
    @Override public void restore() { g.dispose(); g = stack.pop(); }
    @Override public void translate(float x, float y) { g.translate(x, y); }
    @Override public void scale(float s) { g.scale(s, s); }
    @Override public void rotate(float deg, float cx, float cy) { g.rotate(Math.toRadians(deg), cx, cy); }
    @Override public void clip(float x, float y, float w, float h) { g.clip(new Rectangle2D.Float(x, y, w, h)); }

    private void color(int argb) { g.setColor(new Color(argb, true)); }

    @Override public void clear(int argb) {
        Composite c = g.getComposite();
        AffineTransform t = g.getTransform();
        g.setComposite(AlphaComposite.Src);
        g.setTransform(new AffineTransform());
        color(argb);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setTransform(t);
        g.setComposite(c);
    }

    @Override public void rect(float x, float y, float w, float h, float r, int argb) {
        color(argb);
        g.fill(r > 0 ? new RoundRectangle2D.Float(x, y, w, h, r * 2, r * 2) : new Rectangle2D.Float(x, y, w, h));
    }

    @Override public void frame(float x, float y, float w, float h, float r, float stroke, int argb) {
        color(argb);
        g.setStroke(new BasicStroke(stroke));
        g.draw(r > 0 ? new RoundRectangle2D.Float(x, y, w, h, r * 2, r * 2) : new Rectangle2D.Float(x, y, w, h));
    }

    private static BasicStroke pen(float w, boolean round) {
        return new BasicStroke(w, round ? BasicStroke.CAP_ROUND : BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND);
    }

    @Override public void line(float x1, float y1, float x2, float y2, float stroke, int argb, boolean round) {
        color(argb);
        g.setStroke(pen(stroke, round));
        g.draw(new Line2D.Float(x1, y1, x2, y2));
    }

    @Override public void arc(float cx, float cy, float r, float start, float sweep, float stroke, int argb, boolean round) {
        color(argb);
        g.setStroke(pen(stroke, round));
        g.draw(new Arc2D.Float(cx - r, cy - r, r * 2, r * 2, -start, -sweep, Arc2D.OPEN));
    }

    @Override public void circle(float cx, float cy, float r, int argb) {
        color(argb);
        g.fill(new Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2));
    }

    @Override public void poly(float[] xy, int argb) {
        color(argb);
        Path2D.Float p = new Path2D.Float();
        p.moveTo(xy[0], xy[1]);
        for (int i = 2; i + 1 < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
        p.closePath();
        g.fill(p);
    }

    private static Font font(String s, float size, int face) {
        // B612 没有汉字，混进汉字时换成系统粗体，和安卓自动回退的效果一致
        if (face == DIGIT && BASE[DIGIT].canDisplayUpTo(s) >= 0) face = BOLD;
        int f = face;
        return SIZED.computeIfAbsent(((long) Math.round(size * 8) << 2) | f, k -> BASE[f].deriveFont(Math.round(size * 8) / 8f));
    }

    @Override public void text(String s, float x, float y, float size, int face, int align, int argb) {
        if (s.isEmpty()) return;
        Font f = font(s, size, face);
        color(argb);
        g.setFont(f);
        float w = align == LEFT ? 0 : (float) f.getStringBounds(s, FRC).getWidth();
        g.drawString(s, x - (align == CENTER ? w / 2 : align == RIGHT ? w : 0), y);
    }

    @Override public float textW(String s, float size, int face) {
        return s.isEmpty() ? 0 : (float) font(s, size, face).getStringBounds(s, FRC).getWidth();
    }

    @Override public boolean image(String name, float x, float y, float w, float h, float alpha) {
        if (imageDir == null) return false;
        File f = new File(imageDir, name);
        String key = f + "|" + f.lastModified();
        BufferedImage b = IMAGES.get(key);
        if (b == null) {
            try { b = ImageIO.read(f); } catch (Exception e) { return false; }
            if (b == null) return false;
            if (IMAGES.size() > 24) IMAGES.clear();
            IMAGES.put(key, b);
        }
        float k = Math.min(w / b.getWidth(), h / b.getHeight()), iw = b.getWidth() * k, ih = b.getHeight() * k;
        AffineTransform t = new AffineTransform(k, 0, 0, k, x + (w - iw) / 2, y + (h - ih) / 2);
        g.drawImage(b, t, null);
        return true;
    }
}
