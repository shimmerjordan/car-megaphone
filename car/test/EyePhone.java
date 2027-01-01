package com.car.talk.phone;

import com.car.talk.link.Wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 假手机：用的是手机端真的那条连接（EyeLink），只是不解码，光记下来收到了什么。给 EyeCheck 用 */
public final class EyePhone implements EyeLink.Ear {
    public interface Road { Wire open() throws IOException; }

    /** 一个位置收到的 */
    public static final class Feed {
        public volatile String id = "", note = "";
        public volatile int lays, heads, keys, rest, bad;
        public volatile float wide;
        public volatile long last = -1, at;
        public final List<String> notes = Collections.synchronizedList(new ArrayList<String>());
        public int pictures() { return keys + rest; }
    }

    private final EyeLink link;
    public final Feed[] at = new Feed[4];
    public volatile String line = "";
    public volatile boolean end;
    /** 整条连接说过的话，依次 */
    public final List<String> lines = Collections.synchronizedList(new ArrayList<String>());
    /** 先不收了，像信号不好的手机 */
    public volatile boolean asleep;
    public volatile int opened;

    public EyePhone(final Road road) {
        for (int i = 0; i < 4; i++) at[i] = new Feed();
        link = new EyeLink(new EyeLink.Road() { @Override public Wire open() throws IOException { opened++; return road.open(); } }, this);
    }

    public void start(String... ids) { link.start(ids); }
    public void watch(boolean tap, String... ids) { link.watch(ids, tap); }
    public void again() { link.again(); }
    public void close() { asleep = false; link.close(); }

    /** 画面里写着第几张，后面每个字节都照它算得出来。对不上就是传坏了、串了 */
    public static byte[] picture(int i, long n, int size) {
        byte[] b = new byte[Math.max(9, size)];
        for (int k = 0; k < 8; k++) b[k] = (byte) (n >> 8 * k);
        for (int k = 8; k < b.length; k++) b[k] = (byte) (i * 31 + n * 7 + k);
        return b;
    }

    private void nap() { while (asleep) try { Thread.sleep(20); } catch (InterruptedException e) { return; } }

    @Override public void lay(int i, EyeLink.Lay l) { at[i].id = l.id; at[i].wide = l.wide; at[i].lays++; }
    @Override public void film(int i, char kind, byte[] data, long us) {
        nap();
        Feed f = at[i];
        if (kind == 'C') { f.heads++; return; }
        long n = 0;
        for (int k = 0; k < 8; k++) n |= (data[k] & 255L) << 8 * k;
        boolean ok = us == n * 1000 && n > f.last;
        for (int k = 8; k < data.length && ok; k++) ok = data[k] == (byte) (Integer.parseInt(f.id.substring(1)) * 31 + n * 7 + k);
        if (!ok) f.bad++;
        f.last = n;
        f.at = System.currentTimeMillis();
        if (kind == 'K') f.keys++; else f.rest++;
    }
    @Override public void note(int i, String why) { at[i].note = why; at[i].notes.add(why); }
    @Override public void line(String why, boolean end) { line = why; this.end = end; lines.add((end ? "end " : "") + why); }

    /** 摆法的表对不对：合格的说宽是高的几倍，不合格的是 -1 */
    public static float lay(String json) { EyeLink.Lay l = EyeLink.Lay.of(json); return l == null ? -1 : l.wide; }
}
