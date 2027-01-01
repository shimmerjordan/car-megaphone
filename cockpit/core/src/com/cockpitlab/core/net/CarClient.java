package com.cockpitlab.core.net;

import com.cockpitlab.core.json.Json;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Map;

/** 连接车机的客户端。手机 APK 和电脑仿真器共用。 */
public final class CarClient {
    /** 手机上要指定走 Wi-Fi 还是热点，所以把“怎么建立连接”交给外面 */
    public interface Opener { HttpURLConnection open(URL u) throws IOException; }

    public interface Progress {
        void at(long done, long total);
        boolean cancelled();
    }

    public interface Source {
        String name();
        long size();
        InputStream open() throws IOException;
    }

    public static final class ApiError extends IOException {
        public final int code;
        public final Map<String, Object> body;
        ApiError(int code, String msg, Map<String, Object> body) { super(msg); this.code = code; this.body = body; }
    }

    private final String base;
    private final Opener opener;
    private volatile String token;

    public CarClient(String host, int port, String token, Opener opener) {
        this.base = "http://" + (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + port;
        this.token = token;
        this.opener = opener;
    }

    public String token() { return token; }

    public static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    private HttpURLConnection conn(String method, String path, int timeout) throws IOException {
        URL u = new URL(base + path);
        HttpURLConnection c = opener == null ? (HttpURLConnection) u.openConnection(java.net.Proxy.NO_PROXY) : opener.open(u);
        c.setRequestMethod(method);
        c.setConnectTimeout(4000);
        c.setReadTimeout(timeout);
        c.setUseCaches(false);
        if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    private static byte[] all(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toByteArray();
        } finally { in.close(); }
    }

    private static byte[] finish(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code >= 200 && code < 300) return all(c.getInputStream());
        String t = new String(all(c.getErrorStream()), "UTF-8");
        Map<String, Object> m;
        try { m = Json.parseObj(t); } catch (Json.ParseError e) { m = Json.map(); }
        throw new ApiError(code, Json.str(m, "error", "车机返回 " + code), m);
    }

    private static Map<String, Object> obj(byte[] b) throws IOException {
        try { return Json.parseObj(new String(b, "UTF-8")); }
        catch (Json.ParseError e) { throw new IOException("回应看不懂，对方可能不是座舱工坊"); }
    }

    public Map<String, Object> get(String path) throws IOException { return get(path, 12000); }
    public Map<String, Object> get(String path, int timeout) throws IOException { return obj(finish(conn("GET", path, timeout))); }
    public byte[] bytes(String path) throws IOException { return finish(conn("GET", path, 12000)); }

    /** 一直开着的回应。close 可以在别的线程上调用，正在读的那一头马上醒 */
    public static final class Stream implements Closeable {
        public final DataInputStream in;
        private final HttpURLConnection c;
        Stream(HttpURLConnection c) throws IOException { this.c = c; in = new DataInputStream(new BufferedInputStream(c.getInputStream(), 65536)); }
        @Override public void close() { c.disconnect(); }
    }

    /** quiet 是多久没有新东西就算断了 */
    public Stream open(String path, int quiet) throws IOException {
        HttpURLConnection c = conn("GET", path, quiet);
        int code = c.getResponseCode();
        if (code != 200) { finish(c); throw new IOException("车机返回 " + code); }
        return new Stream(c);
    }

    /** 送一段 JSON，回答原样拿回来，不拆开看 */
    public String text(String path, String json, int timeout) throws IOException {
        byte[] b = json.getBytes("UTF-8");
        HttpURLConnection c = conn("POST", path, timeout);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(b.length);
        c.setRequestProperty("Content-Type", "application/json");
        OutputStream o = c.getOutputStream();
        try { o.write(b); } finally { o.close(); }
        return new String(finish(c), "UTF-8");
    }

    /** 车上的一个文件，边收边用。total 是整个有多大，from 是从哪里开始的 */
    public static final class Part {
        public final InputStream in;
        public final long from, total;
        Part(InputStream in, long from, long total) { this.in = in; this.from = from; this.total = total; }
    }

    public Part part(String path, long from) throws IOException {
        HttpURLConnection c = conn("GET", path, 12000);
        if (from > 0) c.setRequestProperty("Range", "bytes=" + from + "-");
        int code = c.getResponseCode();
        if (code != 200 && code != 206) { finish(c); throw new IOException("车机返回 " + code); }
        long at = code == 206 ? from : 0, n = c.getContentLengthLong();
        return new Part(c.getInputStream(), at, n < 0 ? -1 : at + n);
    }

    public Map<String, Object> delete(String path) throws IOException { return obj(finish(conn("DELETE", path, 12000))); }

    public Map<String, Object> post(String path, Object body) throws IOException {
        byte[] b = Json.write(body == null ? Json.map() : body).getBytes("UTF-8");
        HttpURLConnection c = conn("POST", path, 12000);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(b.length);
        c.setRequestProperty("Content-Type", "application/json");
        OutputStream o = c.getOutputStream();
        try { o.write(b); } finally { o.close(); }
        return obj(finish(c));
    }

    public Map<String, Object> hello() throws IOException {
        Map<String, Object> m = get("/api/hello", 4000);
        if (!"cockpitlab".equals(Json.str(m, "app", ""))) throw new IOException("这个地址不是座舱工坊");
        return m;
    }

    public void pair(String pin, String name) throws IOException { pair(pin, name, ""); }

    public void pair(String pin, String name, String dev) throws IOException {
        token = Json.str(post("/api/pair", Json.map("pin", pin, "name", name, "dev", dev)), "token", null);
    }

    /**
     * 上传。断线后用同样的参数再调一次会从断点继续。
     * replace 为 false 且车上已有同名文件时抛 ApiError 409（exists=true）。
     */
    public void upload(String root, String path, Source src, boolean replace, Progress pr) throws IOException {
        InputStream h = src.open();
        String sha;
        try { sha = FileBox.sha256(h); } finally { h.close(); }
        String at = "root=" + enc(root) + "&path=" + enc(path);
        Map<String, Object> st = get("/api/stat?" + at + "&need=" + src.size());
        if (Json.bool(st, "exists", false) && !replace)
            throw new ApiError(409, "车上已有同名文件", Json.map("exists", true));
        long total = src.size(), have = (long) Json.num(st, "part", 0);
        if (have > total) have = 0;
        HttpURLConnection c = conn("PUT", "/api/file?" + at + "&offset=" + have + "&total=" + total + "&sha=" + sha
                + "&replace=" + (replace ? 1 : 0), 60000);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(total - have);
        InputStream in = src.open();
        try {
            for (long skip = have; skip > 0; ) {
                long k = in.skip(skip);
                if (k <= 0) { if (in.read() < 0) throw new IOException("本地文件变短了"); k = 1; }
                skip -= k;
            }
            OutputStream o = c.getOutputStream();
            try {
                byte[] buf = new byte[65536];
                long done = have;
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (pr != null && pr.cancelled()) { c.disconnect(); throw new IOException("已取消，下次会接着传"); }
                    o.write(buf, 0, n);
                    done += n;
                    if (pr != null) pr.at(done, total);
                }
            } finally { o.close(); }
        } finally { in.close(); }
        if (!Json.bool(obj(finish(c)), "done", false)) throw new IOException("没有传完，再点一次会接着传");
    }

    /** 下载到 to，支持接着上次的 .part 继续 */
    public void download(String path, File to, long total, Progress pr) throws IOException {
        File part = new File(to.getPath() + ".part");
        long have = part.isFile() ? part.length() : 0;
        if (have >= total) { part.delete(); have = 0; }
        HttpURLConnection c = conn("GET", path, 60000);
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        int code = c.getResponseCode();
        if (code != 200 && code != 206) { finish(c); throw new IOException("车机返回 " + code); }
        if (code == 200) have = 0;
        // 以车机这次说的长度为准：日志文件在列出来以后还会变长
        long len = c.getContentLengthLong(), want = len >= 0 ? have + len : total;
        InputStream in = c.getInputStream();
        FileOutputStream o = new FileOutputStream(part, have > 0);
        try {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) {
                if (pr != null && pr.cancelled()) { c.disconnect(); throw new IOException("已取消"); }
                o.write(buf, 0, n);
                have += n;
                if (pr != null) pr.at(have, want);
            }
        } finally { o.close(); in.close(); }
        if (want > 0 && have != want) throw new IOException("没有下载完，再点一次会接着下");
        if (to.exists() && !to.delete()) throw new IOException("替换不了旧文件");
        if (!part.renameTo(to)) throw new IOException("保存不了 " + to.getName());
    }
}
