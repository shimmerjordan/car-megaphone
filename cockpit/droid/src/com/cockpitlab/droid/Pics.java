package com.cockpitlab.droid;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/** 打开一张图片：转正、缩小。手机照片动辄几千万像素，竖着拍的还是横着存、靠一个标记转过来的。 */
public final class Pics {
    /** 放得进 w×h 的最大一张，本来就小的不放大。打不开就抛异常 */
    public static Bitmap open(ContentResolver cr, Uri u, int w, int h) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = in(cr, u)) { BitmapFactory.decodeStream(in, null, o); }
        if (o.outWidth < 1 || o.outHeight < 1) throw new IOException("这张图片打不开");
        int turn = turn(cr, u);
        boolean lie = turn % 180 != 0;
        float k = Math.min(1f, Math.min(w / (float) (lie ? o.outHeight : o.outWidth), h / (float) (lie ? o.outWidth : o.outHeight)));
        // 先按倍数粗缩，省内存；剩下的再精确缩
        o.inSampleSize = 1;
        while (k * o.inSampleSize * 2 <= 1) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap b;
        try (InputStream in = in(cr, u)) { b = BitmapFactory.decodeStream(in, null, o); }
        catch (OutOfMemoryError e) { throw new IOException("这张图片太大"); }
        if (b == null) throw new IOException("这张图片打不开");
        k = Math.min(1f, k * o.inSampleSize);
        if (k > 0.99f && turn == 0) return b;
        Matrix m = new Matrix();
        m.postScale(k, k);
        m.postRotate(turn);
        Bitmap s;
        try { s = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); }
        catch (OutOfMemoryError e) { b.recycle(); throw new IOException("这张图片太大"); }
        if (s != b) b.recycle();
        return s;
    }

    /** 要顺时针转多少度才是正的 */
    private static int turn(ContentResolver cr, Uri u) {
        try (InputStream in = in(cr, u)) {
            int t = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            return t == 3 ? 180 : t == 6 ? 90 : t == 8 ? 270 : 0;
        } catch (IOException | RuntimeException e) { return 0; }
    }

    private static InputStream in(ContentResolver cr, Uri u) throws IOException {
        InputStream i;
        try { i = "file".equals(u.getScheme()) ? new FileInputStream(u.getPath()) : cr.openInputStream(u); }
        catch (SecurityException e) { throw new IOException("没有权限看这张图片"); }
        if (i == null) throw new IOException("这张图片打不开");
        return i;
    }

    private Pics() { }
}
