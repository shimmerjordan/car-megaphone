package com.cockpitlab.droid;

import android.content.Context;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 正在跑的这个安装包里的文件。换过新版以后，系统给的 getAssets() 还是装着的那一份，
 * 所以会跟着版本变的文件（网页、样图）都从这里取。
 */
public final class Pack {
    private static ZipFile zip;

    /** path 从 assets 里面算起，比如 web/center.html */
    public static InputStream open(Context c, String path) throws IOException {
        ZipFile z;
        synchronized (Pack.class) {
            if (zip == null) zip = new ZipFile(System.getProperty(Starter.AT, c.getApplicationInfo().sourceDir));
            z = zip;
        }
        ZipEntry e = z.getEntry("assets/" + path);
        if (e == null) throw new FileNotFoundException(path);
        return z.getInputStream(e);
    }

    private Pack() { }
}
