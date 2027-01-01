package com.car.talk.link;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 跑着的这份代码自己的安装包：界面、声音都从这里取。
 * 不能用系统给的 getAssets() 和 R：换上下载来的新版以后，那两个还是装着的旧版里的东西。
 */
public final class Own {
    /** 界面走一个虚拟的 https 地址，由 {@link #serve} 从安装包里取文件，不上网 */
    public static final String BASE = "https://appassets.androidplatform.net/assets/";
    private static ZipFile zip;

    private Own() { }

    /** 这份代码在哪个安装包里 */
    static String path(ClassLoader c) {
        java.net.URL u = c.getResource("assets/shell");
        String s = u == null ? "" : u.getPath();        // file:/data/app/…/base.apk!/assets/shell
        return s.lastIndexOf("!/") < 0 ? "" : Uri.decode(s.substring(s.indexOf(':') + 1, s.lastIndexOf("!/")));
    }

    private static synchronized ZipFile zip() throws IOException {
        if (zip == null) zip = new ZipFile(path(Own.class.getClassLoader()));
        return zip;
    }

    private static ZipEntry entry(String name) throws IOException {
        ZipEntry e = zip().getEntry("assets/" + name);
        if (e == null) throw new FileNotFoundException(name);
        return e;
    }

    public static InputStream open(String name) throws IOException { return zip().getInputStream(entry(name)); }

    static byte[] bytes(String name) throws IOException {
        try (InputStream in = open(name)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    /** 一个文字文件的内容 */
    public static String text(String name) throws IOException { return new String(bytes(name), "UTF-8"); }

    /** 一个文件夹里有哪些文件，只有名字 */
    public static java.util.List<String> list(String dir) {
        java.util.List<String> a = new java.util.ArrayList<String>();
        String at = "assets/" + dir + "/";
        try { for (java.util.Enumeration<? extends ZipEntry> i = zip().entries(); i.hasMoreElements(); ) { String n = i.nextElement().getName(); if (n.startsWith(at) && n.indexOf('/', at.length()) < 0 && n.length() > at.length()) a.add(n.substring(at.length())); } }
        catch (IOException e) { Log.w("Own", "列不出 " + dir + ": " + e); }
        return a;
    }

    /** 没有这个文件就是 0 */
    public static int size(String name) { try { return (int) entry(name).getSize(); } catch (IOException e) { return 0; } }

    /** 给 WebView 的 shouldInterceptRequest 用。别的地址一律不放行 */
    public static WebResourceResponse serve(String url) {
        if (url.startsWith(BASE)) {
            String f = url.substring(BASE.length()).replaceFirst("[?#].*$", "");
            /* 软件开着时这些不会变，留着：座舱的每一页都要用这里的样式和字体，不用一页读一遍 */
            try { return new WebResourceResponse(mime(f), "utf-8", 200, "OK", Collections.singletonMap("Cache-Control", "max-age=86400"), open(f)); }
            catch (IOException e) { Log.w("Own", "没有这个文件: " + f); }
        }
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.<String, String>emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private static String mime(String f) {
        return f.endsWith(".html") ? "text/html" : f.endsWith(".js") ? "application/javascript" : f.endsWith(".css") ? "text/css" : f.endsWith(".woff2") ? "font/woff2" : f.endsWith(".png") ? "image/png" : f.endsWith(".jpg") ? "image/jpeg" : f.endsWith(".webp") ? "image/webp" : "application/octet-stream";
    }

    /** 通知栏图标。只能用装着的那份里的，按名字找：编号和这份代码里写的可能对不上 */
    public static int icon(Context c) {
        int i = c.getResources().getIdentifier("ic_mic", "drawable", c.getPackageName());
        return i == 0 ? android.R.drawable.ic_btn_speak_now : i;
    }

    /** 安装包里外壳的编号（tools/pack.py 写进去的）。两个包一样，才能不经过系统安装器直接换。没有就是空 */
    static String shell(File apk) {
        try (ZipFile z = new ZipFile(apk)) {
            ZipEntry e = z.getEntry("assets/shell");
            if (e == null) return "";
            byte[] b = new byte[64];
            try (InputStream in = z.getInputStream(e)) { int n = in.read(b); return n <= 0 ? "" : new String(b, 0, n, "US-ASCII").trim(); }
        } catch (IOException e) { return ""; }
    }
}
