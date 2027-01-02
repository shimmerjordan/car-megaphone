package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cam.CamWire;
import com.cockpitlab.core.cam.Cams;
import com.cockpitlab.core.json.Json;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 一部正在看摄像头的手机：直接接在核心的 Show 上，几路拆开，各记各的 */
final class Watcher implements AutoCloseable {
    /** 其中一路收到的 */
    static final class Feed {
        final String id;
        private final long from = System.nanoTime();
        /** 收到的画面，一段一个字母 */
        final StringBuffer kinds = new StringBuffer();
        final List<CamWire.Frame> got = Collections.synchronizedList(new ArrayList<>());
        /** 头一张等了多少毫秒 */
        volatile long first = -1;
        /** 车机最近说的一句话，说过的全部 */
        volatile String said = "";
        final List<String> all = Collections.synchronizedList(new ArrayList<>());
        /** 车机给的摆法，给过几次 */
        volatile Map<String, Object> lay;
        volatile int lays;

        Feed(String id) { this.id = id; }

        private void in(CamWire.Frame f) {
            if (f.kind == 'N') { said = f.text(); all.add(said); return; }
            if (f.kind == 'L') { lay = Json.parseObj(f.text()); lays++; kinds.append('L'); return; }
            if (f.kind != 'C' && first < 0) first = (System.nanoTime() - from) / 1000000;
            got.add(f);
            kinds.append(f.kind);
        }

        /** 只算画面，不算摆法 */
        int pictures() { int n = 0; synchronized (got) { for (CamWire.Frame f : got) if (f.kind != 'C') n++; } return n; }
    }

    /** 车机到手机的这一段，装得下 64 KB，满了写的就等着。车机上约 200 KB，这里的录像小得多，照着缩小。Java 自带的 Pipe 在有的 Windows 上装得下几秒的画面，试不出“收得慢” */
    private static final class Tube {
        private final byte[] b = new byte[64 << 10];
        private int at, n;
        private boolean shut;

        final OutputStream in = new OutputStream() {
            @Override public void write(int x) throws IOException { write(new byte[]{(byte) x}, 0, 1); }

            @Override public void write(byte[] s, int o, int l) throws IOException {
                synchronized (Tube.this) {
                    while (l > 0) {
                        while (n == b.length && !shut) hold();
                        if (shut) throw new IOException("断了");
                        int to = (at + n) % b.length, k = Math.min(l, Math.min(b.length - n, b.length - to));
                        System.arraycopy(s, o, b, to, k);
                        n += k;
                        o += k;
                        l -= k;
                        Tube.this.notifyAll();
                    }
                }
            }
        };

        final InputStream out = new InputStream() {
            @Override public int read() throws IOException { byte[] x = new byte[1]; return read(x, 0, 1) < 0 ? -1 : x[0] & 255; }

            @Override public int read(byte[] d, int o, int l) throws IOException {
                synchronized (Tube.this) {
                    while (n == 0 && !shut) hold();
                    if (n == 0) return -1;
                    int k = Math.min(l, Math.min(n, b.length - at));
                    System.arraycopy(b, at, d, o, k);
                    at = (at + k) % b.length;
                    n -= k;
                    Tube.this.notifyAll();
                    return k;
                }
            }
        };

        synchronized void close() { shut = true; notifyAll(); }

        private void hold() throws IOException { try { wait(); } catch (InterruptedException e) { throw new InterruptedIOException(); } }
    }

    final Cams.Show show;
    private final Tube pipe = new Tube();
    private final Thread in, out;
    private final String[] ids = {"", "", "", ""};
    final Feed[] at = new Feed[4];
    /** 先不收了，像信号不好的手机 */
    volatile boolean asleep;
    /** 送的那一头自己停了 */
    volatile boolean over;
    /** 核心掐断过 */
    volatile boolean cut;
    volatile Throwable bad;

    Watcher(Cockpit c, String who) throws Exception {
        show = c.cams.show(who, () -> { cut = true; shut(); });
        out = new Thread(() -> {
            try { show.run(pipe.in); } catch (IOException | InterruptedException e) { /* 断了 */ }
            over = true;
            shut();
        }, "show");
        in = new Thread(() -> {
            byte[] b = new byte[1024];
            int[] n = {0};
            try (DataInputStream d = new DataInputStream(pipe.out)) {
                while (true) {
                    while (asleep) Thread.sleep(20);
                    b = CamWire.block(d, b, n);
                    if (b == null) return;
                    Feed f = at[b[0]];
                    long us = 0;
                    for (int i = 2; i < CamWire.HEAD; i++) us = us << 8 | b[i] & 255;
                    // 换掉了的那一路，路上还有几张
                    if (f != null) f.in(new CamWire.Frame((char) b[1], us, Arrays.copyOfRange(b, CamWire.HEAD, n[0])));
                }
            } catch (IOException | InterruptedException e) { /* 断了 */ } catch (Throwable t) { bad = t; }
        }, "phone");
        in.setDaemon(true);
        out.setDaemon(true);
        in.start();
        out.start();
    }

    /** 在空着的位置上再看一路 */
    Feed add(String id) {
        for (int i = 0; i < 4; i++) if (ids[i].isEmpty()) {
            at[i] = new Feed(id);
            ids[i] = id;
            show.pick(ids.clone(), true);
            return at[i];
        }
        throw new IllegalStateException("四路都占着");
    }

    boolean room(String id) { int n = 0; for (String s : ids) { if (s.equals(id)) return false; if (s.isEmpty()) n++; } return n > 0; }
    boolean idle() { for (String s : ids) if (!s.isEmpty()) return false; return true; }

    /** 不看这一路了 */
    void drop(Feed f) {
        for (int i = 0; i < 4; i++) if (at[i] == f) { ids[i] = ""; at[i] = null; }
        show.pick(ids.clone(), false);
    }

    private void shut() { pipe.close(); }

    @Override public void close() {
        show.close();
        asleep = false;
        try { out.join(3000); in.join(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
