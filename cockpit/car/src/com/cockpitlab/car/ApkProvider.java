package com.cockpitlab.car;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

/** 把收件夹里的安装包临时交给系统安装界面读取，只读，只认 apk。 */
public final class ApkProvider extends ContentProvider {
    /** 只在内存里登记本次要装的那一个文件 */
    private static volatile File current;

    static Uri uri(File f) {
        current = f;
        return new Uri.Builder().scheme("content").authority("com.cockpitlab.car.apk").appendPath(f.getName()).build();
    }

    private static File file(Uri u) throws FileNotFoundException {
        File f = current;
        if (f == null || !f.getName().equals(u.getLastPathSegment()) || !f.getName().toLowerCase(Locale.ROOT).endsWith(".apk"))
            throw new FileNotFoundException(String.valueOf(u));
        return f;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { return "application/vnd.android.package-archive"; }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("只读");
        return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri u, String[] cols, String s, String[] a, String o) {
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        try { File f = file(u); c.addRow(new Object[]{f.getName(), f.length()}); }
        catch (IOException e) { return c; }
        return c;
    }

    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
