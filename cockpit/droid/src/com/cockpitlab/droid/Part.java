package com.cockpitlab.droid;

import android.webkit.WebResourceResponse;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 网页要一个文件的后半截时（Range），交给浏览器内核的流。
 * 内核拿到流以后会自己再跳过前面那一截，可我们给的已经从那里开始，所以它跳的那一下只当跳过了。
 * 内核不跳也没关系。
 */
public final class Part extends InputStream {
    private final InputStream in;
    private final long total;
    /** 内核还会来跳多少 */
    private long skip;
    private boolean read;

    /** in 已经停在 from 上，total 是整个文件多大，不知道就是 -1 */
    public Part(InputStream in, long from, long total) {
        this.in = in;
        this.total = total;
        skip = from;
    }

    /** 头一次读以前问的是整个有多大，内核拿它来算要多少 */
    @Override public int available() throws IOException { return read || total < 0 ? in.available() : (int) Math.min(Integer.MAX_VALUE, total); }

    @Override public long skip(long n) throws IOException {
        if (read || skip <= 0) return in.skip(n);
        long k = Math.min(n, skip);
        skip -= k;
        return k;
    }

    @Override public int read() throws IOException { read = true; return in.read(); }
    @Override public int read(byte[] b, int off, int len) throws IOException { read = true; return in.read(b, off, len); }
    @Override public void close() throws IOException { in.close(); }

    // ------------------------------------------------------------ 回答网页

    /** 网页要从第几个字节开始，没说就是 -1 */
    public static long from(Map<String, String> head) {
        for (Map.Entry<String, String> h : head.entrySet())
            if (h.getKey().equalsIgnoreCase("range") && h.getValue().matches("bytes=\\d{1,18}-.*")) return Long.parseLong(h.getValue().substring(6, h.getValue().indexOf('-')));
        return -1;
    }

    public static WebResourceResponse answer(String type, File f, Map<String, String> head) throws IOException {
        long want = from(head), at = want > 0 && want < f.length() ? want : 0;
        FileInputStream in = new FileInputStream(f);
        if (at > 0) in.getChannel().position(at);
        return answer(type, in, at, f.length(), want >= 0 && f.length() > 0);
    }

    /** in 停在 from 上。total 是整个有多大，-1 是安装包里的东西。part：网页要的是一截 */
    public static WebResourceResponse answer(String type, InputStream in, long from, long total, boolean part) {
        Map<String, String> h = new HashMap<>();
        // 安装包里的东西不会变，留着，列表重画时小图不用再读一遍
        h.put("Cache-Control", total < 0 ? "max-age=86400" : "no-store");
        if (total >= 0) { h.put("Accept-Ranges", "bytes"); h.put("Content-Length", Long.toString(total - from)); }
        if (part) h.put("Content-Range", "bytes " + from + "-" + (total - 1) + "/" + total);
        boolean text = type.startsWith("text") || type.endsWith("json");
        return new WebResourceResponse(type, text ? "utf-8" : null, part ? 206 : 200, part ? "Partial Content" : "OK", h, total < 0 ? in : new Part(in, from, total));
    }
}
