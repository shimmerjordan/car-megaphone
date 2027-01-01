package com.cockpitlab.phone;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.media.ExifInterface;
import android.net.Uri;

import com.cockpitlab.droid.Pics;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** 把仪表、HUD 的照片和采集包合成一个。照片重新压一遍，拍摄地点和手机型号都不会带进去。 */
final class Photos {
    /** 长边留这么多，仪表上的小字还看得清 */
    private static final int LONG = 2560;
    private static final String LIST = "photos/list.txt";

    interface Say { void say(String s); }

    static final class Mixed {
        Uri uri;
        String name;
        /** 包里一共几张，这次有几张打不开 */
        int all, bad;
    }

    private Photos() { }

    static Mixed mix(App app, Uri pack, String base, List<Uri> pics, Say say) throws IOException {
        ContentResolver r = app.getContentResolver();
        File f = File.createTempFile("mix", null, app.getCacheDir());
        Mixed m = new Mixed();
        try {
            StringBuilder list = new StringBuilder();
            try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(Transfers.open(r, pack), 65536));
                 ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(f), 65536))) {
                say.say("正在合并…");
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                    if (e.getName().equals(LIST)) { list.append(new String(all(in), "UTF-8")); continue; }
                    if (e.getName().startsWith("photos/")) m.all++;
                    ZipEntry x = new ZipEntry(e.getName());
                    x.setTime(e.getTime());
                    out.putNextEntry(x);
                    Transfers.pipe(in, out);
                    out.closeEntry();
                }
                int n = 0;
                for (Uri u : pics) {
                    say.say("正在处理照片 " + ++n + " / " + pics.size());
                    try {
                        ExifInterface x = exif(r, u);
                        byte[] b = small(r, u);
                        String name = String.format(Locale.ROOT, "%02d.jpg", ++m.all);
                        out.putNextEntry(new ZipEntry("photos/" + name));
                        out.write(b);
                        out.closeEntry();
                        // 只留拍摄时间，用来和采集时的动作对上
                        String at = x == null ? null : x.getAttribute(ExifInterface.TAG_DATETIME);
                        list.append(name).append(' ').append(at == null ? "时间不明" : at).append('\n');
                    } catch (Unreadable e) { m.bad++; }
                }
                out.putNextEntry(new ZipEntry(LIST));
                out.write(list.toString().getBytes("UTF-8"));
                out.closeEntry();
            }
            if (m.bad == pics.size()) throw new IOException("选的照片都打不开");
            m.name = base.replaceAll("\\.zip$", "") + "_" + m.all + "张照片.zip";
            m.uri = app.transfers.publish(f, m.name);
            return m;
        } finally { f.delete(); }
    }

    private static final class Unreadable extends Exception { }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        Transfers.pipe(in, b);
        return b.toByteArray();
    }

    private static ExifInterface exif(ContentResolver r, Uri u) {
        try (InputStream in = Transfers.open(r, u)) { return new ExifInterface(in); }
        catch (IOException | RuntimeException e) { return null; }
    }

    private static byte[] small(ContentResolver r, Uri u) throws Unreadable {
        try {
            Bitmap b = Pics.open(r, u, LONG, LONG);
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
            b.compress(Bitmap.CompressFormat.JPEG, 85, out);
            b.recycle();
            return out.toByteArray();
        } catch (IOException | RuntimeException | OutOfMemoryError e) { throw new Unreadable(); }
    }
}
