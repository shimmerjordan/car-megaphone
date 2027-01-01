package com.cockpitlab.core.net;

import com.cockpitlab.core.json.Json;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URLDecoder;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 小型 HTTP 服务。只接受局域网地址，连接数、请求头大小、等待时间都有上限。 */
public final class HttpServer {
    public interface Handler { void handle(Req q, Res r) throws Exception; }

    public static final class Halt extends Exception {
        public final int code;
        public final Map<String, Object> more;
        public Halt(int code, String msg) { this(code, msg, null); }
        public Halt(int code, String msg, Map<String, Object> more) { super(msg); this.code = code; this.more = more; }
    }

    public static final class Req {
        public String method, path;
        public final Map<String, String> query = new LinkedHashMap<String, String>();
        public final Map<String, String> head = new LinkedHashMap<String, String>();
        public InputStream body;
        public long length;
        public InetAddress peer;

        public String q(String k, String def) { String v = query.get(k); return v == null ? def : v; }

        public long qn(String k, long def) throws Halt {
            String v = query.get(k);
            if (v == null || v.isEmpty()) return def;
            try { return Long.parseLong(v); } catch (NumberFormatException e) { throw new Halt(400, k + " 应为整数"); }
        }

        public Map<String, Object> json() throws IOException, Halt {
            if (length > 512 * 1024) throw new Halt(413, "内容太大");
            if (length == 0) return new LinkedHashMap<String, Object>();
            try { return Json.parseObj(new String(bytes(), "UTF-8")); }
            catch (Json.ParseError e) { throw new Halt(400, "JSON 有误：" + e.getMessage()); }
        }

        public byte[] bytes() throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = body.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }

    public static final class Res {
        private final OutputStream out;
        private final Socket socket;
        boolean sent, close;

        Res(OutputStream out, Socket socket) { this.out = out; this.socket = socket; }

        /** 对方不收了，写的那一头还卡着：直接断开。任何线程可调用 */
        public void kill() { shut(socket); }

        public void json(Object v) throws IOException { json(200, v); }

        public void json(int code, Object v) throws IOException {
            bytes(code, "application/json; charset=utf-8", Json.write(v).getBytes("UTF-8"));
        }

        public void bytes(int code, String type, byte[] b) throws IOException {
            head(code, type, b.length, null);
            out.write(b);
            out.flush();
        }

        public void head(int code, String type, long len, String extra) throws IOException {
            sent = true;
            String s = "HTTP/1.1 " + code + " " + reason(code) + "\r\nContent-Type: " + type + "\r\nContent-Length: " + len
                    + "\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: " + (close ? "close" : "keep-alive")
                    + "\r\n" + (extra == null ? "" : extra) + "\r\n";
            out.write(s.getBytes("ISO-8859-1"));
        }

        public OutputStream raw() { return out; }

        /** 一直开着、有东西就往外写的回复。写完这个连接就不再用了。系统里只存一点点：网慢的时候，旧画面不能在这里越积越多 */
        public OutputStream stream(String type) throws IOException {
            sent = close = true;
            socket.setSendBufferSize(1 << 17);
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1"));
            out.flush();
            return out;
        }

        private static String reason(int c) {
            switch (c) {
                case 200: return "OK";
                case 206: return "Partial Content";
                case 400: return "Bad Request";
                case 401: return "Unauthorized";
                case 403: return "Forbidden";
                case 404: return "Not Found";
                case 409: return "Conflict";
                case 411: return "Length Required";
                case 413: return "Payload Too Large";
                case 416: return "Range Not Satisfiable";
                case 429: return "Too Many Requests";
                case 503: return "Service Unavailable";
                case 507: return "Insufficient Storage";
                default: return c < 500 ? "Error" : "Server Error";
            }
        }
    }

    /** 只读固定字节数的流，读完就返回 -1，不会吃掉同一连接上的下一个请求 */
    private static final class Fixed extends InputStream {
        final InputStream in;
        long left;

        Fixed(InputStream in, long left) { this.in = in; this.left = left; }

        @Override public int read() throws IOException {
            if (left <= 0) return -1;
            int c = in.read();
            if (c < 0) throw new IOException("连接中断，还差 " + left + " 字节");
            left--;
            return c;
        }

        @Override public int read(byte[] b, int o, int n) throws IOException {
            if (left <= 0) return -1;
            int k = in.read(b, o, (int) Math.min(n, left));
            if (k < 0) throw new IOException("连接中断，还差 " + left + " 字节");
            left -= k;
            return k;
        }
    }

    private final Handler handler;
    private ServerSocket server;
    private ThreadPoolExecutor pool;
    /** 正在用的连接。关闭服务时要一起断开，否则已连上的手机还能继续访问 */
    private final Set<Socket> open = Collections.synchronizedSet(new HashSet<Socket>());
    /** 正等着对方发下一个请求的连接，等得最久的排在最前面 */
    private final Set<Socket> idle = Collections.synchronizedSet(new LinkedHashSet<Socket>());

    /** 只让本机连。仿真器给浏览器用的那一个就是 */
    private final boolean only;
    private final int most;

    public HttpServer(Handler handler) { this(handler, false, 16); }

    public HttpServer(Handler handler, boolean only, int most) {
        this.handler = handler;
        this.only = only;
        this.most = most;
    }

    /** port 为 0 时由系统分配，返回真正监听的端口 */
    public synchronized int start(int port) throws IOException {
        if (server != null) return server.getLocalPort();
        final ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(only ? new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port) : new InetSocketAddress(port), 64);
        server = s;
        // 不排队：手机会留着用过的连接，排在它们后面的“收回”会迟到十几秒
        pool = new ThreadPoolExecutor(0, most, 20, TimeUnit.SECONDS, new SynchronousQueue<Runnable>());
        Thread t = new Thread(new Runnable() {
            @Override public void run() { accept(s); }
        }, "debug-accept");
        t.setDaemon(true);
        t.start();
        return s.getLocalPort();
    }

    public synchronized void stop() {
        if (server == null) return;
        try { server.close(); } catch (IOException e) { /* 关闭监听口失败也只能放弃它 */ }
        pool.shutdownNow();
        synchronized (open) { for (Socket c : open) shut(c); }
        server = null;
        pool = null;
    }

    public synchronized boolean running() { return server != null; }

    private void accept(ServerSocket s) {
        while (!s.isClosed()) {
            final Socket c;
            try { c = s.accept(); } catch (IOException e) { continue; }
            if (!localPeer(c.getInetAddress()) && !tailnet(c)) { shut(c); continue; }
            ThreadPoolExecutor p;
            synchronized (this) { p = pool; }
            if (p == null) { shut(c); return; }
            if (!take(p, c)) shut(c);
        }
    }

    /** 满了就断开闲得最久的那个，给新来的让位 */
    private boolean take(ThreadPoolExecutor p, final Socket c) {
        Runnable r = new Runnable() { @Override public void run() { serve(c); } };
        for (int i = 0; i < 50 && !p.isShutdown(); i++) {
            try { p.execute(r); return true; }
            catch (RejectedExecutionException e) {
                if (i % 10 == 0) synchronized (idle) {
                    Iterator<Socket> k = idle.iterator();
                    if (k.hasNext()) { shut(k.next()); k.remove(); }
                }
                try { Thread.sleep(5); } catch (InterruptedException x) { return false; }
            }
        }
        return false;
    }

    /** 局域网、热点、本机地址才放行 */
    public static boolean localPeer(InetAddress a) {
        if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()) return true;
        byte[] b = a.getAddress();
        return b.length == 16 && (b[0] & 0xFE) == 0xFC;
    }

    /**
     * 车主自己的 Tailscale 网，离车远的时候也能连上来看。
     * 运营商的内网也用 100.64/10 这一段，所以光看对方地址不够，还要自己这头真的在隧道网卡上。
     */
    private static boolean tailnet(Socket c) {
        if (!shared(c.getInetAddress()) || !shared(c.getLocalAddress())) return false;
        try {
            NetworkInterface n = NetworkInterface.getByInetAddress(c.getLocalAddress());
            return n != null && (n.getName().startsWith("tun") || n.getName().startsWith("tailscale"));
        } catch (SocketException e) { return false; }
    }

    private static boolean shared(InetAddress a) {
        byte[] b = a.getAddress();
        return b.length == 4 && b[0] == 100 && (b[1] & 0xC0) == 64;
    }

    private static void shut(Socket c) {
        try { c.close(); } catch (IOException e) { /* 对端已经断开 */ }
    }

    private void serve(Socket c) {
        open.add(c);
        try {
            if (!running()) return;
            c.setSoTimeout(15000);
            c.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(c.getInputStream(), 16384);
            OutputStream out = new BufferedOutputStream(c.getOutputStream(), 16384);
            for (int i = 0; i < 200; i++) if (!once(c, in, out)) break;
        } catch (IOException e) {
            // 手机熄屏、走远都会断线，属于正常情况
        } finally { shut(c); idle.remove(c); open.remove(c); }
    }

    private boolean once(Socket c, InputStream in, OutputStream out) throws IOException {
        idle.add(c);
        in.mark(1);
        int b = in.read();
        idle.remove(c);
        if (b < 0) return false;
        in.reset();
        String first = line(in, 8192);
        if (first == null || first.isEmpty()) return false;
        Res r = new Res(out, c);
        Req q = new Req();
        q.peer = c.getInetAddress();
        try {
            String[] p = first.split(" ");
            if (p.length != 3 || !p[2].startsWith("HTTP/1.")) throw new Halt(400, "请求行不对");
            q.method = p[0];
            int total = 0;
            for (String h; (h = line(in, 8192)) != null && !h.isEmpty(); ) {
                total += h.length();
                if (total > 32768) throw new Halt(413, "请求头太大");
                int k = h.indexOf(':');
                if (k > 0) q.head.put(h.substring(0, k).trim().toLowerCase(Locale.ROOT), h.substring(k + 1).trim());
            }
            if (q.head.containsKey("transfer-encoding")) throw new Halt(411, "需要 Content-Length");
            String len = q.head.get("content-length");
            try { q.length = len == null ? 0 : Long.parseLong(len); }
            catch (NumberFormatException e) { throw new Halt(400, "Content-Length 不对"); }
            if (q.length < 0) throw new Halt(400, "Content-Length 不对");
            int k = p[1].indexOf('?');
            q.path = dec(k < 0 ? p[1] : p[1].substring(0, k));
            if (k >= 0) for (String kv : p[1].substring(k + 1).split("&")) {
                int e = kv.indexOf('=');
                if (e > 0) q.query.put(dec(kv.substring(0, e)), dec(kv.substring(e + 1)));
            }
            Fixed body = new Fixed(in, q.length);
            q.body = body;
            r.close = "close".equalsIgnoreCase(q.head.get("connection"));
            handler.handle(q, r);
            if (!r.sent) throw new Halt(404, "没有这个接口");
            out.flush();
            return !r.close && body.left == 0;
        } catch (Halt h) {
            fail(r, h.code, h.getMessage(), h.more);
            linger(c, in);
            return false;
        } catch (IOException e) {
            // 不一定是对方走了，也可能是盘满了、文件读不出来。还没回过话就说一声；对方真走了，这句话自己会写不出去
            if (r.sent) throw e;
            fail(r, 500, "车机上没办成：" + e.getMessage(), null);
            linger(c, in);
            return false;
        } catch (Exception e) {
            return fail(r, 500, e.getClass().getSimpleName() + ": " + e.getMessage(), null);
        }
    }

    /** 拒绝时对方可能还在发内容。直接断开会让它收不到拒绝理由，所以先停发、再读掉一小会儿 */
    private static void linger(Socket c, InputStream in) {
        try {
            c.shutdownOutput();
            c.setSoTimeout(500);
            byte[] b = new byte[16384];
            long end = System.nanoTime() + 2000000000L;
            while (System.nanoTime() < end && in.read(b) >= 0) { /* 丢弃 */ }
        } catch (IOException e) { /* 对方已经走了 */ }
    }

    private static boolean fail(Res r, int code, String msg, Map<String, Object> more) throws IOException {
        if (r.sent) return false;
        r.close = true;
        Map<String, Object> m = Json.map("error", msg);
        if (more != null) m.putAll(more);
        r.json(code, m);
        return false;
    }

    private static String dec(String s) throws Halt {
        try { return URLDecoder.decode(s, "UTF-8"); }
        catch (Exception e) { throw new Halt(400, "地址编码不对"); }
    }

    private static String line(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(128);
        while (true) {
            int c = in.read();
            if (c < 0) return b.size() == 0 ? null : b.toString("ISO-8859-1");
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > max) throw new IOException("请求行太长");
        }
        return b.toString("ISO-8859-1");
    }
}
