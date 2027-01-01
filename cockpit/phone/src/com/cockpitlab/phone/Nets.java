package com.cockpitlab.phone;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import com.cockpitlab.core.net.CarClient;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * 选对网络。车机所在的 Wi-Fi 常常没有外网，手机会默认改走流量或 VPN，那样连不上局域网里的车机，
 * 所以要指定从和车机同网段的那个网络出去。手机自己开热点时系统不把热点算作网络，不指定反而能通。
 */
final class Nets {
    private static List<Network> local(ConnectivityManager cm) {
        List<Network> a = new ArrayList<>();
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities k = cm.getNetworkCapabilities(n);
            if (k != null && !k.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && !k.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) a.add(n);
        }
        return a;
    }

    /** 和车机在同一网段的网络，没有就返回 null */
    static Network near(Context c, String host) throws IOException {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        byte[] h = InetAddress.getByName(host).getAddress();
        for (Network n : local(cm)) {
            LinkProperties p = cm.getLinkProperties(n);
            if (p == null) continue;
            for (LinkAddress a : p.getLinkAddresses()) if (same(a.getAddress().getAddress(), h, a.getPrefixLength())) return n;
        }
        return null;
    }

    static boolean same(byte[] a, byte[] b, int bits) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length && bits > 0; i++, bits -= 8) {
            int m = bits >= 8 ? 255 : 255 << (8 - bits) & 255;
            if ((a[i] & m) != (b[i] & m)) return false;
        }
        return true;
    }

    static CarClient.Opener opener(final Network n) {
        return u -> (HttpURLConnection) (n == null ? u.openConnection(Proxy.NO_PROXY) : n.openConnection(u, Proxy.NO_PROXY));
    }

    /** 找车机用：一个不指定网络的，再给每个局域网各一个 */
    static List<DatagramSocket> sockets(Context c) throws IOException {
        List<DatagramSocket> a = new ArrayList<>();
        a.add(new DatagramSocket());
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        for (Network n : local(cm)) {
            LinkProperties p = cm.getLinkProperties(n);
            boolean v4 = false;
            if (p != null) for (LinkAddress x : p.getLinkAddresses()) v4 |= x.getAddress() instanceof Inet4Address;
            if (!v4) continue;
            DatagramSocket s = new DatagramSocket();
            try { n.bindSocket(s); a.add(s); }
            catch (IOException e) { s.close(); /* VPN 不许绕过时会这样，前面不指定网络的那个还能试 */ }
        }
        return a;
    }
}
