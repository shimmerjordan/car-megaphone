package com.cockpitlab.droid;

import java.io.IOException;
import java.io.InputStream;

/**
 * 正在跑的这个安装包里的文件。换过新版以后，系统给的 getAssets() 还是装着的那一份，
 * 所以会跟着版本变的文件（网页、样图）都从这里取。从哪里取由外面的应用说。
 */
public final class Pack {
    public interface Source { InputStream open(String path) throws IOException; }

    private static volatile Source from;

    public static void from(Source s) { from = s; }

    /** path 比如 web/out.html */
    public static InputStream open(String path) throws IOException {
        Source s = from;
        if (s == null) throw new IOException("还不知道从哪里取 " + path);
        return s.open(path);
    }

    private Pack() { }
}
