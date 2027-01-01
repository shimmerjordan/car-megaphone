package com.cockpitlab.car;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.Log;
import android.util.LruCache;

import com.cockpitlab.core.gfx.Gfx;
import com.cockpitlab.droid.Pack;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 用安卓画布实现核心的画布接口。对象反复使用，画一帧几乎不产生垃圾。
 * 每一笔都记进指纹，两帧指纹相同就是画面没有变化。
 */
final class AGfx implements Gfx {
    private static Typeface[] faces;
    private static File imageDir;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(48 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF box = new RectF();
    private final Path path = new Path();
    private Canvas c;
    private long hash;

    static void init(Context ctx) {
        if (faces == null) faces = new Typeface[]{Typeface.DEFAULT, Typeface.DEFAULT_BOLD, digits(ctx)};
    }

    /** 数字用的字体。自己换过新版以后，它在新的安装包里，系统按名字取不到，所以先抄一份出来。没有就用系统的粗体 */
    private static Typeface digits(Context ctx) {
        File f = new File(ctx.getCacheDir(), "B612-Bold.ttf"), part = new File(f.getPath() + ".part");
        try {
            if (!f.isFile()) {
                try (InputStream in = Pack.open("fonts/B612-Bold.ttf"); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] b = new byte[16384];
                    for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                }
                if (!part.renameTo(f)) throw new IOException("存不进去");
            }
            return Typeface.createFromFile(f);
        } catch (IOException | RuntimeException e) {
            Log.w("座舱", "数字的字体用不了，改用系统的：" + e);
            return Typeface.DEFAULT_BOLD;
        }
    }

    static void images(File dir) { imageDir = dir; }

    AGfx() { stroke.setStyle(Paint.Style.STROKE); }

    AGfx on(Canvas canvas) { c = canvas; hash = 1; return this; }

    /** 这一帧画到现在的指纹 */
    long hash() { return hash; }

    private void mix(int v) { hash = (Long.rotateLeft(hash, 5) ^ v) * 0x9E3779B97F4A7C15L; }
    private void mix(float v) { mix(Float.floatToRawIntBits(v)); }
    private void mix(int op, float a, float b, float c, float d) { mix(op); mix(a); mix(b); mix(c); mix(d); }

    @Override public void save() { mix(1); c.save(); }
    @Override public void restore() { mix(2); c.restore(); }
    @Override public void translate(float x, float y) { mix(3, x, y, 0, 0); c.translate(x, y); }
    @Override public void scale(float s) { mix(4, s, 0, 0, 0); c.scale(s, s); }
    @Override public void rotate(float deg, float cx, float cy) { mix(5, deg, cx, cy, 0); c.rotate(deg, cx, cy); }
    @Override public void clip(float x, float y, float w, float h) { mix(6, x, y, w, h); c.clipRect(x, y, x + w, y + h); }
    @Override public void clear(int argb) { mix(7); mix(argb); c.drawColor(argb, argb >>> 24 == 0 ? PorterDuff.Mode.CLEAR : PorterDuff.Mode.SRC); }

    @Override public void rect(float x, float y, float w, float h, float r, int argb) {
        mix(8, x, y, w, h);
        mix(r);
        mix(argb);
        fill.setColor(argb);
        box.set(x, y, x + w, y + h);
        if (r > 0) c.drawRoundRect(box, r, r, fill); else c.drawRect(box, fill);
    }

    private Paint pen(float w, int argb, boolean round) {
        mix(round ? 9 : 10);
        mix(w);
        mix(argb);
        stroke.setColor(argb);
        stroke.setStrokeWidth(w);
        stroke.setStrokeCap(round ? Paint.Cap.ROUND : Paint.Cap.BUTT);
        return stroke;
    }

    @Override public void frame(float x, float y, float w, float h, float r, float s, int argb) {
        mix(11, x, y, w, h);
        mix(r);
        box.set(x, y, x + w, y + h);
        pen(s, argb, false);
        if (r > 0) c.drawRoundRect(box, r, r, stroke); else c.drawRect(box, stroke);
    }

    @Override public void line(float x1, float y1, float x2, float y2, float s, int argb, boolean round) {
        mix(12, x1, y1, x2, y2);
        c.drawLine(x1, y1, x2, y2, pen(s, argb, round));
    }

    @Override public void arc(float cx, float cy, float r, float start, float sweep, float s, int argb, boolean round) {
        mix(13, cx, cy, r, start);
        mix(sweep);
        pen(s, argb, round);
        if (Math.abs(sweep) >= 360) { c.drawCircle(cx, cy, r, stroke); return; }
        box.set(cx - r, cy - r, cx + r, cy + r);
        c.drawArc(box, start, sweep, false, stroke);
    }

    @Override public void circle(float cx, float cy, float r, int argb) {
        mix(14, cx, cy, r, 0);
        mix(argb);
        fill.setColor(argb);
        c.drawCircle(cx, cy, r, fill);
    }

    @Override public void poly(float[] xy, int argb) {
        mix(15);
        mix(argb);
        for (float v : xy) mix(v);
        fill.setColor(argb);
        path.rewind();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i + 1 < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        path.close();
        c.drawPath(path, fill);
    }

    @Override public void text(String s, float x, float y, float size, int face, int align, int argb) {
        text.setTypeface(faces[face]);
        text.setTextSize(size);
        text.setTextAlign(align == CENTER ? Paint.Align.CENTER : align == RIGHT ? Paint.Align.RIGHT : Paint.Align.LEFT);
        text.setColor(argb);
        mix(16, x, y, size, face);
        mix(align);
        mix(argb);
        mix(s.hashCode());
        c.drawText(s, x, y, text);
    }

    @Override public float textW(String s, float size, int face) {
        text.setTypeface(faces[face]);
        text.setTextSize(size);
        return text.measureText(s);
    }

    @Override public boolean image(String name, float x, float y, float w, float h, float alpha) {
        if (imageDir == null) return false;
        File f = new File(imageDir, name);
        String key = name + "|" + f.lastModified();
        Bitmap b = CACHE.get(key);
        if (b == null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0) return false;
            o.inJustDecodeBounds = false;
            // 手机照片动辄几千像素，先缩到屏幕用得上的大小
            for (o.inSampleSize = 1; Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 3000; ) o.inSampleSize *= 2;
            b = BitmapFactory.decodeFile(f.getPath(), o);
            if (b == null) return false;
            CACHE.put(key, b);
        }
        float k = Math.min(w / b.getWidth(), h / b.getHeight()), iw = b.getWidth() * k, ih = b.getHeight() * k;
        box.set(x + (w - iw) / 2, y + (h - ih) / 2, x + (w + iw) / 2, y + (h + ih) / 2);
        mix(17, x, y, w, h);
        mix(alpha);
        mix(key.hashCode());
        pic.setAlpha(Math.round(alpha * 255));
        c.drawBitmap(b, null, box, pic);
        return true;
    }
}
