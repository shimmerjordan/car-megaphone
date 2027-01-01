package com.cockpitlab.sim;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把画面送进安卓模拟器。应用在模拟器自己的路由后面，电脑上发的包进不去，adb emu redir 转的也停在那个路由上。
 * 要应用先从收画面的端口往外发一个包，再照它的来路送回去。这里守着电脑上同号的端口，记住它从哪儿来。
 */
final class Gate {
    private static final Map<Integer, Gate> ALL = new ConcurrentHashMap<>();
    private final DatagramSocket s;
    private volatile SocketAddress who;

    private Gate(int port) throws IOException {
        s = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        Thread t = new Thread(this::watch, "gate-" + port);
        t.setDaemon(true);
        t.start();
    }

    /** 从 first 起连着四个端口，一路一个 */
    static void open(int first) {
        for (int i = 0; i < 4; i++) try { ALL.put(first + i, new Gate(first + i)); }
        catch (IOException e) { System.out.println("端口 " + (first + i) + " 被占着，这一路送不进模拟器"); }
    }

    static Gate at(int port) throws IOException {
        Gate g = ALL.get(port);
        if (g == null) throw new IOException("没有守着端口 " + port);
        return g;
    }

    private void watch() {
        while (true) try {
            DatagramPacket p = new DatagramPacket(new byte[16], 16);
            s.receive(p);
            who = p.getSocketAddress();
        } catch (IOException e) { /* 上次送的没人收，接着等 */ }
    }

    void send(byte[] b) throws IOException {
        SocketAddress to = who;
        if (to != null) s.send(new DatagramPacket(b, b.length, to));
    }
}
