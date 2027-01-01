package com.cockpitlab.phone;

import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 把诊断包、下载好的文件分享给微信等应用。只读，只有登记过的文件读得到。 */
public final class ShareProvider extends ContentProvider {
    private static final Map<String, File> FILES = new ConcurrentHashMap<>();

    static Uri uri(File f) {
        FILES.put(f.getName(), f);
        return new Uri.Builder().scheme("content").authority("com.cockpitlab.phone.share").appendPath(f.getName()).build();
    }

    static String mime(String name) {
        int i = name.lastIndexOf('.');
        String t = i < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(i + 1).toLowerCase(Locale.ROOT));
        return t == null ? "application/octet-stream" : t;
    }

    static void share(Context c, Uri u, String name) {
        Intent i = new Intent(Intent.ACTION_SEND).setType(mime(name)).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(android.content.ClipData.newRawUri(name, u));
        // 清单里不列自己：刚从车机下载的，不用再传回去
        c.startActivity(Intent.createChooser(i, "分享 " + name).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{new ComponentName(c, MainActivity.class)}));
    }

    private static File file(Uri u) throws FileNotFoundException {
        File f = u.getLastPathSegment() == null ? null : FILES.get(u.getLastPathSegment());
        if (f == null || !f.isFile()) throw new FileNotFoundException(String.valueOf(u));
        return f;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { return mime(String.valueOf(u.getLastPathSegment())); }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("只读");
        return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri u, String[] cols, String s, String[] a, String o) {
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        try { File f = file(u); c.addRow(new Object[]{f.getName(), f.length()}); } catch (FileNotFoundException e) { return c; }
        return c;
    }

    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
