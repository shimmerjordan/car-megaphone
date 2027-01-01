package com.cockpitlab.sim;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.sig.Sig;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.Map;

/** 重放实车采集：把录下来的日志按原来的快慢再写一遍。时刻换成现在，内容一个字不改。到头了断一下线，从头再来。 */
final class Replay implements Runnable {
    /** 录下来的定位数值，不在 QNX 日志里 */
    interface Feed { void on(Sig k, double v, String from); }

    private final FakeQnx qnx;
    private final File f;
    private final double from;
    private final Feed feed;
    volatile boolean stop;
    private volatile long at;
    private volatile String error = "";

    /** f 是采集包里的 timeline.txt，from 是从第几秒开始 */
    Replay(FakeQnx qnx, File f, double from, Feed feed) {
        this.qnx = qnx;
        this.f = f;
        this.from = from;
        this.feed = feed;
        qnx.wipe();
        Thread t = new Thread(this, "sim-replay");
        t.setDaemon(true);
        t.start();
    }

    Map<String, Object> state() { return Json.map("id", f.getAbsoluteFile().getParentFile().getName(), "at", at / 1000, "error", error); }

    @Override public void run() {
        try {
            for (boolean again = false; !stop; again = true) {
                // 从结尾跳回开头，状态对不上了。断一下，让应用重新读一遍
                if (again) { qnx.wipe(); qnx.dropAll(); }
                try (BufferedReader r = new BufferedReader(new InputStreamReader(Files.newInputStream(f.toPath()), "UTF-8"), 1 << 18)) {
                    long zero = System.nanoTime() / 1000000 - (long) (from * 1000);
                    for (String l; !stop && (l = r.readLine()) != null; ) {
                        int a = l.indexOf(' ', 2);
                        if (a < 0 || l.length() < 4) continue;
                        long ms;
                        try { ms = Long.parseLong(l.substring(2, a)); } catch (NumberFormatException e) { continue; }
                        boolean live = ms >= from * 1000;
                        if (live) { at = ms; for (long w; !stop && (w = zero + ms - System.nanoTime() / 1000000) > 0; ) Thread.sleep(Math.min(w, 50)); }
                        if (l.charAt(0) == 'Q') qnx.replay(l.substring(a + 1), live);
                        else if (l.charAt(0) == 'G' && live) number(l.substring(a + 1));
                    }
                }
            }
        } catch (IOException e) { error = String.valueOf(e.getMessage()); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void number(String s) {
        String[] p = s.split(" ", 3);
        Sig k = p.length < 3 ? null : Sig.of(p[0]);
        if (k == null || feed == null) return;
        try { feed.on(k, Double.parseDouble(p[1]), p[2]); } catch (NumberFormatException e) { /* 文字类的不重放 */ }
    }
}
