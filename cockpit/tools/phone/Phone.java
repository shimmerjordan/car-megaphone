import com.car.talk.link.Pair;
import com.car.talk.link.Wire;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;

/**
 * 假手机，smoke.py 用。认人、加密走的是手机和车机共用的真代码（shared 里的 Wire、Pair）。一行一条命令，做完回一行：
 *   甲 main               连上车机，一直连着。没配对过的先配对，车机上要点允许
 *   甲 get 路径           另开一条传文件的连接，取车机存储里的一个文件，回收到多少字节
 *   甲 put 路径 兆 秒     存一个这么多兆的文件，匀着发这么多秒
 */
public final class Phone {
    private static final Map<String, byte[]> KEYS = new HashMap<>();
    private static int port;

    private static Wire open(String who, String what) throws IOException {
        Wire w = new Wire(new Socket("127.0.0.1", port));
        Pair.Peer p = Pair.phone(w, "smoke-" + who, who, new Pair.Book() {
            @Override public byte[] token(String id) { return KEYS.get(who); }
            @Override public int show(String id, String name, String code) { return 1; }
        });
        KEYS.put(who, p.token);
        w.send(Wire.JSON, what);
        return w;
    }

    /** 连着：三秒报一次平安，车机说什么都收下 */
    private static String join(String who) throws IOException {
        Wire w = open(who, "{\"open\":\"main\",\"v\":1}");
        String hi = w.read().text();
        w.timeout(0);
        run(() -> { while (true) { w.send(Wire.JSON, "{\"t\":\"ping\"}"); Thread.sleep(3000); } });
        run(() -> { while (true) w.read(); });
        return hi;
    }

    private static String file(String who, String[] a) throws Exception {
        try (Wire w = open(who, "{\"open\":\"file\"}")) {
            boolean put = a[1].equals("put");
            byte[] b = new byte[65536];
            long n = put ? Long.parseLong(a[3]) * 16 : 0;
            w.send(Wire.JSON, "{\"op\":\"" + a[1] + "\",\"kind\":\"disk\",\"root\":\"disk\",\"path\":\"" + a[2] + "\",\"size\":" + n * b.length + "}");
            String said = w.read().text();
            if (said.contains("\"error\"")) return said;
            if (!put) {
                long size = Long.parseLong(said.replaceAll(".*\"size\":(\\d+).*", "$1")), got = 0;
                while (got < size) got += w.read().data.length;
                return "收到 " + got;
            }
            for (long i = 0; i < n; i++) { w.send(Wire.FILE, b, b.length); Thread.sleep(Integer.parseInt(a[4]) * 1000L / n); }
            return w.read().text();
        }
    }

    private interface Job { void run() throws Exception; }
    private static void run(Job j) {
        Thread t = new Thread(() -> { try { j.run(); } catch (Exception e) { /* 断了 */ } });
        t.setDaemon(true);
        t.start();
    }

    public static void main(String[] a) throws IOException {
        port = Integer.parseInt(a[0]);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        for (String l; (l = in.readLine()) != null; ) {
            String[] w = l.split(" ");
            String r;
            try { r = w[1].equals("main") ? join(w[0]) : file(w[0], w); } catch (Exception e) { r = "断了 " + e; }
            System.out.println(r.replace('\n', ' '));
        }
    }
}
