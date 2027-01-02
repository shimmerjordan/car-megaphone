package com.cockpitlab.car;

import android.os.Handler;
import android.os.Looper;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.log.BlackBox;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.theme.MediaBox;

import java.io.File;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 太大的视频（4K 的、一秒 60 帧的）在后台压小一遍，仪表上放起来才不费力。压的时候原来的照放，压好了才换掉它。
 *
 * 编码器和显卡是和原车的摄像头合用的，所以只在停着、没有开着环视的时候压，录像程序刚停的那十几秒也不压；车一动、摄像头一开就停下，以后再从头来。
 * 压不了的留着原片，这一次就不再试了。没有要压的，这里什么都不跑。
 */
final class Slim {
    /** 刚起来时车机最忙，过一会儿再看；现在不能压的，隔这么久再看一次 */
    private static final long FIRST = 60000, AGAIN = 15000, HALF = 10 * 60000;

    private final Cockpit c;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** 看过的：不用压的、压不了的。文件换了就重新看 */
    private final Set<String> fine = new HashSet<String>();
    private boolean looking, over;
    private Shrink job;
    private String name = "";
    private volatile int at;

    Slim(Cockpit c) { this.c = c; }

    private final Runnable look = new Runnable() { @Override public void run() { look(); } };

    void start() { h.postDelayed(look, FIRST); }
    /** 刚收进来一个 */
    void soon() { h.removeCallbacks(look); h.postDelayed(look, 1500); }
    void stop() { over = true; h.removeCallbacks(look); if (job != null) job.cancel(); }

    /** 正在压，后台服务先别退 */
    boolean busy() { return job != null; }
    /** 给页面看的：在压哪一个、到百分之几。没在压是 null */
    Map<String, Object> state() { return job == null ? null : Json.map("name", name, "at", at); }

    private boolean calm() { return Boolean.TRUE.equals(c.truth.parked(c.pf.up())) && !c.cams.filming() && c.cams.rest() == 0 && !c.cap.busy(); }

    private void look() {
        h.removeCallbacks(look);
        if (over) return;
        if (job != null) {
            // 要知道车动没动，日志得一直读着
            c.need(Needs.LOG, 2 * AGAIN);
            if (calm()) h.postDelayed(look, 2000); else job.cancel();
            return;
        }
        if (looking) return;
        looking = true;
        final Set<String> seen = new HashSet<String>(fine);
        new Thread(() -> {
            File big = null;
            String why = "";
            Set<String> ok = new HashSet<String>();
            File[] all = c.media.dir().listFiles();
            if (all != null) for (File f : all) {
                // 压到一半车机断了电，留下的半截
                if (f.getName().endsWith(".part") && System.currentTimeMillis() - f.lastModified() > HALF) f.delete();
                if (!MediaBox.isVideo(f.getName()) || seen.contains(key(f))) continue;
                why = Shrink.heavy(f);
                if (!why.isEmpty()) { big = f; break; }
                ok.add(key(f));
            }
            final File f = big;
            final String w = why;
            h.post(() -> { looking = false; fine.addAll(ok); if (f != null && !over) begin(f, w); });
        }, "slim-look").start();
    }

    private static String key(File f) { return f.getName() + "|" + f.length() + "|" + f.lastModified(); }

    /** 有一个要压。现在不合适就过一会儿再来 */
    private void begin(final File from, final String why) {
        if (!calm()) { h.postDelayed(look, AGAIN); return; }
        String n = from.getName(), e = MediaBox.extOf(n);
        // 压出来的都是 mp4，名字也要跟着改
        final File to = e.equals("mp4") || e.equals("m4v") ? from : new File(from.getParentFile(), c.media.uniqueName(n.substring(0, n.length() - e.length()) + "mp4", "mp4"));
        final String was = key(from);
        final long size = from.length();
        name = n;
        at = 0;
        c.box.step("图片和视频", BlackBox.name(n) + " " + why + "，在后台压小");
        job = new Shrink(from, to, new Shrink.Watch() {
            @Override public void at(int p) { at = p; }
            @Override public void done(String no) { h.post(() -> ended(from, to, was, size, no)); }
        });
        job.start();
        h.postDelayed(look, 2000);
    }

    private void ended(File from, File to, String was, long size, String no) {
        job = null;
        if (over) return;
        if (no.isEmpty()) {
            c.box.step("图片和视频", BlackBox.name(from.getName()) + " 压好了，" + (size >> 20) + " MB 变成 " + (to.length() >> 20) + " MB");
            if (!to.equals(from)) c.media.swap(from.getName(), to.getName());
            fine.add(key(to));
            c.touchMedia();
        } else {
            // 自己叫停的下次接着来，别的这一次开机就不再试
            boolean stopped = !calm();
            if (!stopped) fine.add(was);
            c.box.step("图片和视频", BlackBox.name(from.getName()) + (stopped ? " 先不压了，停好车再来" : " " + no + "，用原来的"));
        }
        soon();
    }
}
