package com.cockpitlab.core.net;

import com.cockpitlab.core.json.Json;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 局域网里找车机：手机广播一句“谁是座舱工坊”，车机回自己的名字和端口。 */
public final class Discovery {
    public static final int UDP_PORT = 47400;
    public static final int HTTP_PORT = 47401;
    private static final String ASK = "cockpitlab?1";

    public interface Info { Map<String, Object> info(); }

    public static final class Found {
        /** 车机应用的固定编号，换了 IP 也认得出是同一台 */
        public final String id, host, name;
        public final int port;
        public Found(String id, String host, int port, String name) { this.id = id; this.host = host; this.port = port; this.name = name; }
    }

    private DatagramSocket sock;

    public synchronized void start(final Info info) throws IOException {
        if (sock != null) return;
        final DatagramSocket s = new DatagramSocket(null);
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(UDP_PORT));
        sock = s;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                byte[] buf = new byte[256];
                while (!s.isClosed()) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        s.receive(p);
                        if (!HttpServer.localPeer(p.getAddress())) continue;
                        if (!ASK.equals(new String(p.getData(), 0, p.getLength(), "UTF-8"))) continue;
                        byte[] a = Json.write(info.info()).getBytes("UTF-8");
                        s.send(new DatagramPacket(a, a.length, p.getSocketAddress()));
                    } catch (IOException e) {
                        // 网络切换时会短暂出错，继续等下一个；已关闭则退出
                        if (!s.isClosed()) pause();
                    }
                }
            }
        }, "debug-discovery");
        t.setDaemon(true);
        t.start();
    }

    private static void pause() {
        try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    public synchronized void stop() {
        if (sock != null) sock.close();
        sock = null;
    }

    /** 手机端：在这些网段里广播，收集回应 */
    public static List<Found> scan(int millis, List<InetAddress> extra) throws IOException { return scan(millis, extra, new DatagramSocket()); }

    /** 用指定的 socket 找，用完会关掉。手机要绑定到某个网络时用这个 */
    public static List<Found> scan(int millis, List<InetAddress> extra, DatagramSocket s) throws IOException {
        Map<String, Found> out = new LinkedHashMap<String, Found>();
        try {
            s.setBroadcast(true);
            byte[] ask = ASK.getBytes("UTF-8");
            List<InetAddress> to = new ArrayList<InetAddress>(broadcasts());
            if (extra != null) to.addAll(extra);
            long end = System.nanoTime() + millis * 1000000L, again = 0;
            byte[] buf = new byte[1024];
            while (System.nanoTime() < end) {
                if (System.nanoTime() >= again) {
                    for (InetAddress a : to) {
                        try { s.send(new DatagramPacket(ask, ask.length, a, UDP_PORT)); }
                        catch (IOException e) { /* 这块网卡现在发不出去，换下一块 */ }
                    }
                    again = System.nanoTime() + 500 * 1000000L;
                }
                s.setSoTimeout(200);
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { s.receive(p); } catch (SocketTimeoutException e) { continue; }
                try {
                    Map<String, Object> m = Json.parseObj(new String(p.getData(), 0, p.getLength(), "UTF-8"));
                    if (!"cockpitlab".equals(Json.str(m, "app", ""))) continue;
                    String host = p.getAddress().getHostAddress(), id = Json.str(m, "id", host);
                    if (!out.containsKey(id)) out.put(id, new Found(id, host, (int) Json.num(m, "port", HTTP_PORT), Json.str(m, "name", "车机")));
                } catch (Json.ParseError e) { /* 别的软件的数据包 */ }
            }
        } finally { s.close(); }
        return new ArrayList<Found>(out.values());
    }

    public static List<InetAddress> broadcasts() throws IOException {
        List<InetAddress> a = new ArrayList<InetAddress>();
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!n.isUp()) continue;
            for (InterfaceAddress i : n.getInterfaceAddresses()) if (i.getBroadcast() != null) a.add(i.getBroadcast());
        }
        a.add(InetAddress.getByName("127.0.0.1"));
        return a;
    }

    /** 本机的局域网 IPv4 地址 */
    public static List<String> addresses() {
        List<String> a = new ArrayList<String>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress i : Collections.list(n.getInetAddresses()))
                    if (i.getAddress().length == 4 && i.isSiteLocalAddress()) a.add(i.getHostAddress());
            }
        } catch (IOException e) { /* 没有网络时就是空列表 */ }
        return a;
    }
}
