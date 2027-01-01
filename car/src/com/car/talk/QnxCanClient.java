package com.car.talk;

import android.os.Process;
import android.os.SystemClock;

import com.car.talk.link.Log;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * QNX fdbus_can_service（信号总线）只读按需订阅客户端（纯 Java Socket + FDBus v4/v5）。
 *
 * 严格安全边界：
 *  1. 上行只发送 sessionInfo 与 MT_SUBSCRIBE_REQ（code=0）订阅帧，绝不发送任何 CAN 写帧或控制指令；
 *  2. 只订阅车型配置 fcan 里写明的信号 ID（几十条以内），不做全总线 2000+ 信号订阅，避免高负载；
 *  3. 只连车内内网地址（CarFile.inside 校验），外部地址一律拒绝；
 *  4. 下电电源分层：车辆断电且没有任何需要保持的安防信号（keepOff=true）时主动断开连接休眠；
 *     有安防信号时保留连接，但不持有 WakeLock，不阻止车机系统正常休眠；
 *  5. 网络 IO 异常全部静默退避重连，不影响喊话、场景音与锁车日志主链路。
 */
final class QnxCanClient {
    private static final String TAG = "QnxCanClient";
    private static final String CAN_SERVICE = "fdbus_can_service";
    private static final int CONNECT_TIMEOUT_MS = 1200;
    private static final int NS_TIMEOUT_MS = 1200;
    /** 供参考的 TCP keepalive 空闲提示（不用于主动断开静态信号连接） */
    static final long IDLE_DEAD_MS = 60000L;

    private static volatile QnxCanClient instance;

    private final CanSignalState state;
    private final AtomicInteger seq = new AtomicInteger(1);
    private volatile boolean running;
    private volatile boolean started;
    private volatile boolean connected;
    private volatile String endpoint = "";
    private volatile String status = "未启动";
    private volatile long connectCount;
    private volatile long lastRxMono;
    private volatile long lastChangeNotify;
    private Thread worker;
    private Thread watchdog;
    private volatile Socket activeSocket;

    interface AwakeSupplier { boolean isAwake(); }
    private volatile AwakeSupplier awakeSupplier;
    interface Listener { void onCanUpdated(); }
    private volatile Listener listener;

    private QnxCanClient(CanSignalState state) { this.state = state; }

    static synchronized QnxCanClient createOrGet(CanSignalState state) {
        if (instance == null) instance = new QnxCanClient(state);
        return instance;
    }

    static String brief() {
        QnxCanClient c = instance;
        if (c == null || !c.started) return "未启用";
        return (c.connected ? "在线 " + c.endpoint : c.status) + "，收到 " + c.state.rxTotal() + " 帧";
    }

    void setAwakeSupplier(AwakeSupplier s) { awakeSupplier = s; }
    void setListener(Listener l) { listener = l; }

    synchronized void start() {
        if (started || state.isEmpty()) return;
        started = true;
        running = true;
        state.setSink(new CanSignalState.Sink() {
            @Override public void onCanSignalChange() {
                long now = SystemClock.elapsedRealtime();
                synchronized (QnxCanClient.this) {
                    if (now - lastChangeNotify < 80L) return;       // 最多 12.5Hz 回调，转速/油门足够灵敏
                    lastChangeNotify = now;
                }
                Listener l = listener;
                if (l != null) l.onCanUpdated();
            }
        });
        worker = new Thread(new Runnable() {
            @Override public void run() { runLoop(); }
        }, "can-sig-ro");
        worker.setDaemon(true);
        worker.start();
        watchdog = new Thread(new Runnable() {
            @Override public void run() { watchLoop(); }
        }, "can-sig-wd");
        watchdog.setDaemon(true);
        watchdog.start();
        Log.i(TAG, "按需只读订阅 QNX 信号服务启动，信号种类=" + state.signalCount());
    }

    synchronized void stop() {
        running = false;
        connected = false;
        closeQuiet(activeSocket);
        activeSocket = null;
        if (worker != null) worker.interrupt();
        if (watchdog != null) watchdog.interrupt();
    }

    // ---------------------------------------------------------------- 后台主循环

    private void runLoop() {
        int backoffMs = 3000;
        while (running) {
            boolean awake = state.isAwake();
            if (!awake && !state.hasKeepOffRule()) {
                status = "车辆断电休眠中";
                sleepQuiet(2000L);
                continue;
            }
            List<String> targets = findCanUrls();
            Exception lastErr = null;
            boolean sessionFinishedCleanly = false;
            for (String url : targets) {
                if (!running) return;
                if (!state.isAwake() && !state.hasKeepOffRule()) break;
                if (!isSafeCanUrl(url)) continue;
                endpoint = stripScheme(url);
                for (int vi = 0; vi < 1 && running; vi++) {   // fdbus_can_service 实测为 FDBus v4，固定用 v4，避免静态信号期间误切 v5
                    boolean v5 = vi == 1;
                    if (!state.isAwake() && !state.hasKeepOffRule()) break;
                    try {
                        subscribeSession(url, v5);
                        sessionFinishedCleanly = true;
                    } catch (Exception e) {
                        lastErr = e;
                    } finally {
                        connected = false;
                        closeQuiet(activeSocket);
                        activeSocket = null;
                    }
                    if (sessionFinishedCleanly) break;
                    if (lastErr != null && (isConnectRefused(lastErr) || lastErr instanceof IllegalArgumentException)) break;
                }
                if (sessionFinishedCleanly) break;
            }
            connected = false;
            state.setOnline(false);
            if (!running) return;
            if (lastErr != null) {
                status = "连接断开：" + safeMsg(lastErr);
                Log.w(TAG, "信号服务连接中断: " + safeMsg(lastErr));
                sleepQuiet(backoffMs);
                backoffMs = Math.min(30000, backoffMs * 2);
            } else {
                status = state.isAwake() ? "暂无可用地址" : "下电休眠暂停";
                sleepQuiet(state.isAwake() ? backoffMs : 2000L);
                if (state.isAwake()) backoffMs = Math.min(30000, backoffMs * 2);
            }
        }
    }

    private void subscribeSession(String url, boolean v5) throws Exception {
        Socket s = new Socket();
        try {
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            try { s.setReceiveBufferSize(65536); } catch (SocketException ignore) { }
            // 用有限的读超时（例如 5000ms）做兜底：正常情况信号周期帧几百毫秒必到，不会触发超时异常；
            // 真正的断流由看门狗 15 秒判死并 close(socket) 触发 SocketException 立即唤醒阻塞读。
            s.setSoTimeout(0);      // 阻塞读不主动抛超时：can_service 对静态信号只在变化时推送，长时间无新字节是正常的
            s.connect(new InetSocketAddress(hostOf(url), portOf(url)), CONNECT_TIMEOUT_MS);
            InputStream in = new BufferedInputStream(s.getInputStream(), 65536);
            OutputStream out = s.getOutputStream();

            int sn = seq.getAndIncrement();
            out.write(FdbusProto.encodeSessionInfo(sn, "cartalk_ro", Process.myPid(), v5));
            List<Integer> ids = uniqueIds();
            int[] next = {seq.getAndIncrement()};
            sendSubscribeBatch(out, ids, next, v5);
            out.flush();

            activeSocket = s;
            state.clearValues();
            connected = true;
            state.setOnline(true);
            lastRxMono = SystemClock.elapsedRealtime();
            status = "在线订阅 " + ids.size() + " 个信号";
            connectCount++;
            Log.i(TAG, "已连接 QNX 信号服务 " + endpoint + " (v" + (v5 ? 5 : 4) + ")，订阅 " + ids.size() + " 个信号");

            byte[][] body = new byte[1][];
            while (running) {
                FdbusProto.Header h;
                try {
                    h = FdbusProto.readFrame(in, body);
                } catch (java.net.SocketTimeoutException st) {
                    if (!running) break;
                    continue;
                }
                lastRxMono = SystemClock.elapsedRealtime();
                if (h == null) throw new EOFException("对端关闭连接");
                if (h.type != FdbusProto.MT_BROADCAST) continue;
                state.onBroadcast(h.code, body[0], lastRxMono);
            }
        } finally {
            connected = false;
            state.setOnline(false);
            closeQuiet(s);
        }
    }

    /** 只读订阅帧分批发出去；包可见静态方法供离线测试逐帧审计上行包类型 */
    static void sendSubscribeBatch(OutputStream out, List<Integer> ids, int[] seq, boolean v5) throws IOException {
        int n = 0;
        for (Integer id : ids) {
            if (id == null || id <= 0) continue;
            out.write(FdbusProto.encodeSubscribe(seq[0]++, id, null, v5));
            n++;
            if (n % 20 == 0) {
                out.flush();
                sleepQuiet(10L);
            }
        }
        out.flush();
    }

    private void watchLoop() {
        while (running) {
            try {
                Thread.sleep(2000L);
                AwakeSupplier sup = awakeSupplier;
                if (sup != null) {
                    boolean want = sup.isAwake();
                    state.setAwake(want);
                    if (!want && !state.hasKeepOffRule()) {
                        closeQuiet(activeSocket);
                        continue;
                    }
                }
                // 注意：不因为“长时间没收到新广播”关闭 socket（静态信号只在变化时推送）；
                // 若车机深度休眠导致对端消失，阻塞读会收到 EOF/RST 或 TCP keepalive 超时自动进入重连。
                state.setOnline(connected && activeSocket != null && !activeSocket.isClosed());
            } catch (InterruptedException e) { return; }
        }
    }

    private List<Integer> uniqueIds() {
        List<Integer> out = new ArrayList<Integer>();
        Set<Integer> seen = new HashSet<Integer>();
        for (Integer id : state.ids()) if (seen.add(id)) out.add(id);
        return out;
    }

    // ---------------------------------------------------------------- 服务地址发现（只查 name_server，拒绝非内网）

    static List<String> findCanUrls() {
        List<String> urls = new ArrayList<String>();
        String host = ChannelConfig.host();
        List<String> nsUrls = new ArrayList<String>();
        if (CarFile.inside(host)) nsUrls.add("tcp://" + host + ":60001");
        if (!nsUrls.contains("tcp://193.18.1.200:60001")) nsUrls.add("tcp://193.18.1.200:60001");

        for (String ns : nsUrls) {
            if (urls.isEmpty()) queryNs(ns, false, host, urls);
            if (urls.isEmpty()) queryNs(ns, true, host, urls);
            if (!urls.isEmpty()) break;
        }
        // 兜底直连已知 QNX 信号服务端口（60006 为坦克 400 实测 fdbus_can_service 端口）
        if (CarFile.inside("193.18.1.200")) addUrl(urls, "tcp://193.18.1.200:60006");
        if (CarFile.inside(host)) addUrl(urls, "tcp://" + host + ":60006");
        return urls;
    }

    private static void queryNs(String ns, boolean v5, String qnxHost, List<String> urls) {
        Socket s = null;
        try {
            s = new Socket();
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(hostOf(ns), portOf(ns)), NS_TIMEOUT_MS);
            s.setSoTimeout(NS_TIMEOUT_MS);
            s.getOutputStream().write(FdbusProto.encodeSessionInfo(70, "cartalk_ro", Process.myPid(), v5));
            s.getOutputStream().write(FdbusProto.encodeQueryServices(71, v5));
            s.getOutputStream().flush();
            InputStream in = new BufferedInputStream(s.getInputStream(), 16384);
            byte[][] body = new byte[1][];
            for (int i = 0; i < 8; i++) {
                FdbusProto.Header h = FdbusProto.readFrame(in, body);
                if (h == null) break;
                if (h.type == FdbusProto.MT_REPLY && h.code == FdbusProto.REQ_QUERY_SERVICE) {
                    List<FdbusProto.ServiceInfo> list = FdbusProto.parseServiceTable(body[0], h.v5);
                    for (FdbusProto.ServiceInfo info : list) {
                        if (!CAN_SERVICE.equals(info.serviceName)) continue;
                        for (String u : info.urls) {
                            String fixed = normalizeTcpUrl(u, qnxHost);
                            if (fixed != null) addUrl(urls, fixed);
                        }
                    }
                    return;
                }
            }
        } catch (Exception ignore) {
        } finally { closeQuiet(s); }
    }

    /** 把 tcp://0:60006 这类通配地址替换为 QNX 实地址，并严格校验内网 */
    static String normalizeTcpUrl(String raw, String host) {
        if (raw == null || !raw.startsWith("tcp://")) return null;
        String rest = raw.substring(6);
        int colon = rest.lastIndexOf(':');
        if (colon <= 0 || colon == rest.length() - 1) return null;
        String ip = rest.substring(0, colon);
        String port = rest.substring(colon + 1);
        if (!port.matches("\\d{2,5}")) return null;
        int p;
        try { p = Integer.parseInt(port); } catch (NumberFormatException e) { return null; }
        if (p < 1024 || p > 65535) return null;
        if ("0".equals(ip) || "0.0.0.0".equals(ip)) ip = (CarFile.inside(host) ? host : "193.18.1.200");
        if (!CarFile.inside(ip)) return null;
        return "tcp://" + ip + ":" + p;
    }

    static boolean isSafeCanUrl(String url) {
        if (url == null || !url.startsWith("tcp://")) return false;
        return CarFile.inside(hostOf(url)) && portOf(url) >= 1024 && portOf(url) <= 65535;
    }

    private static void addUrl(List<String> l, String url) {
        if (isSafeCanUrl(url) && !l.contains(url)) l.add(url);
    }

    private static String hostOf(String url) {
        String s = url.startsWith("tcp://") ? url.substring(6) : url;
        int c = s.lastIndexOf(':');
        return c < 0 ? s : s.substring(0, c);
    }

    private static int portOf(String url) {
        String s = url.startsWith("tcp://") ? url.substring(6) : url;
        int c = s.lastIndexOf(':');
        try { return c < 0 ? 0 : Integer.parseInt(s.substring(c + 1)); } catch (NumberFormatException e) { return 0; }
    }

    private static String stripScheme(String url) { return url.startsWith("tcp://") ? url.substring(6) : url; }

    private static boolean isConnectRefused(Throwable e) {
        String m = String.valueOf(e.getMessage()).toLowerCase(Locale.US);
        return m.contains("refused") || m.contains("no such file") || m.contains("permission")
                || m.contains("denied") || m.contains("unreachable") || m.contains("failed to connect");
    }

    private static String safeMsg(Throwable e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) return e.getClass().getSimpleName();
        return m.length() > 80 ? m.substring(0, 80) : m;
    }

    private static void closeQuiet(Closeable c) {
        if (c != null) try { c.close(); } catch (Throwable ignore) { }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignore) { }
    }
}
