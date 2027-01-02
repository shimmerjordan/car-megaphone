package com.car.talk.phone;

import com.car.talk.link.Log;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Arrays;

/**
 * 看车上摄像头的那条连接。另一头是车机端的 PhoneEyes.java，两边说什么话写在那里。
 * 只管连上、断了再连、把一段段画面交出去；解码在 {@link EyeTape}，画在 {@link EyeView}。没用安卓的东西，电脑上也能测。
 */
final class EyeLink {
    /** 一共几个位置；画面的帧；一段画面前头多长：第几个位置 1、种类 1、时刻 8 */
    static final int MOST = 4, VIDEO = 'V', HEAD = 10;
    /** 车机最久多长时间没有一句话：座舱正在起来时要十来秒 */
    private static final int PING_MS = 3000, QUIET_MS = 15000;
    /** 没连上、断了，隔多久再连，一次比一次久 */
    private static final int[] AGAIN = {300, 1500, 3000, 6000, 15000};

    /** 开一条到车机的连接。开不成就抛，里面写着原因 */
    interface Road { Wire open() throws IOException; }

    /** 都在收画面的那个线程上叫，别在里面等 */
    interface Ear {
        /** 第 i 个位置的画面怎么摆。头一张画面之前一定先有它 */
        void lay(int i, Lay l);
        /** C 解码要用的参数，K 完整的一张，P 接着的一张 */
        void film(int i, char kind, byte[] data, long us);
        /** 这个位置为什么没有画面。空的是车机那边照常 */
        void note(int i, String why);
        /** 整条连接怎么了。空的是通了；end 是车机说看不了，不会自己再连，等人点 */
        void line(String why, boolean end);
    }

    /** 画面上 (n+1)×(m+1) 个点各取原图哪里，一行一行排，每点三个数：x、y（0 到 1）、留多少。wide 是摆好以后宽是高的几倍 */
    static final class Lay {
        final String id;
        final int n, m;
        final float wide;
        final float[] at;
        private Lay(String id, int n, int m, float wide, float[] at) { this.id = id; this.n = n; this.m = m; this.wide = wide; this.at = at; }

        /** 对不上的返回 null */
        static Lay of(String json) {
            try {
                JSONObject o = new JSONObject(json);
                int n = o.getInt("n"), m = o.getInt("m");
                double wide = o.getDouble("wide");
                JSONArray a = o.getJSONArray("at");
                if (n < 1 || m < 1 || n > 64 || m > 64 || a.length() != (n + 1) * (m + 1) * 3 || !(wide > 0.2 && wide < 5)) return null;
                float[] at = new float[a.length()];
                for (int i = 0; i < at.length; i++) at[i] = a.getInt(i) / 10000f;
                return new Lay(o.getString("id"), n, m, (float) wide, at);
            } catch (JSONException e) { return null; }
        }
    }

    private final Road road;
    private final Ear ear;
    /** 下面几样都拿着 this 用。want 是要看的，fresh 是人刚点的，news 是还没告诉车机 */
    private String[] want = {"", "", "", ""};
    private boolean fresh, news, over, parked, kicked;
    private Wire wire;
    /** 每个位置现在来的是哪一路。换了以后，上一路还在路上的不能当成这一路。只在收的线程上用 */
    private final String[] now = new String[MOST];

    EyeLink(Road road, Ear ear) { this.road = road; this.ear = ear; }

    void start(String[] ids) {
        synchronized (this) { want = four(ids); fresh = news = true; }
        new Thread(new Runnable() { @Override public void run() { work(); } }, "eye-link").start();
    }

    /** 换着看哪几路，位置不能串，不看的位置留空。tap 是人刚点的：没画面的马上再试。任何线程，不等 */
    synchronized void watch(String[] ids, boolean tap) {
        want = four(ids);
        fresh |= tap;
        news = true;
        if (wire == null && (tap || !parked)) kicked = true;
        notifyAll();
    }

    /** 车机刚连上：正歇着等重连的，马上连 */
    synchronized void again() { if (wire == null && !parked) { kicked = true; notifyAll(); } }

    /** 不看了。任何线程，不等 */
    synchronized void close() {
        over = true;
        if (wire != null) wire.close();
        notifyAll();
    }

    private static String[] four(String[] ids) {
        String[] r = Arrays.copyOf(ids, MOST);
        for (int i = 0; i < MOST; i++) if (r[i] == null) r[i] = "";
        return r;
    }

    // ------------------------------------------------------------ 收

    private void work() {
        for (int fails = 0; ; fails++) {
            String why = "画面断了，正在重连";
            boolean end = false;
            Wire w = null;
            try {
                w = road.open();
                w.timeout(QUIET_MS);
                synchronized (this) {
                    if (over) return;
                    wire = w;
                    news = true;
                    kicked = false;
                }
                tell(w);
                Arrays.fill(now, null);
                for (boolean first = true; ; ) {
                    Wire.Msg m = w.read();
                    if (m.type == VIDEO) {
                        if (first) { first = false; fails = 0; ear.line("", false); }
                        take(m.data);
                    } else if (m.type == Wire.JSON) {
                        JSONObject o = new JSONObject(m.text());
                        end = "end".equals(o.optString("t"));
                        // 安卓的 optString 碰到 null 会给出 "null" 四个字母
                        String s = o.isNull("why") ? "" : o.optString("why");
                        if (end) { why = s.length() > 0 ? s : "车机不送画面了"; break; }
                        if ("wait".equals(o.optString("t"))) { first = true; ear.line(s.length() > 0 ? s : "等车机送画面", false); }
                    }
                }
            } catch (IOException | JSONException | RuntimeException e) {
                synchronized (this) { if (over) return; }       // 不看了，自己断开的，不用记
                if (w == null) why = say(e);
                if (fails < 2) Log.w("EyeLink", "看摄像头的连接：" + e);
            } finally {
                synchronized (this) { wire = null; notifyAll(); }
                if (w != null) w.close();
            }
            synchronized (this) { if (over) return; }
            ear.line(why, end);
            if (!rest(end ? 0 : AGAIN[Math.min(fails, AGAIN.length - 1)])) return;
            if (end) fails = -1;
        }
    }

    private static String say(Exception e) {
        String s = e.getMessage();
        return s != null && s.matches(".*[\\u4e00-\\u9fa5].*") ? s : "连不上车机，正在重试";
    }

    /** 歇一会儿，0 是一直歇到有人点。返回 false 是不看了 */
    private synchronized boolean rest(long ms) {
        parked = ms == 0;
        long end = System.nanoTime() / 1000000 + ms;
        try {
            for (long left; !over && !kicked && (left = ms == 0 ? 60000 : end - System.nanoTime() / 1000000) > 0; ) wait(left);
        } catch (InterruptedException e) { return false; }
        parked = kicked = false;
        return !over;
    }

    private void take(byte[] b) {
        if (b.length < HEAD || b[0] < 0 || b[0] >= MOST) return;
        int i = b[0];
        byte[] data = Arrays.copyOfRange(b, HEAD, b.length);
        switch (b[1]) {
            case 'L': {
                Lay l = Lay.of(text(data));
                now[i] = l == null ? null : l.id;
                if (l != null && mine(i)) ear.lay(i, l);
                break;
            }
            case 'N': ear.note(i, text(data)); break;
            case 'C': case 'K': case 'P': {
                long us = 0;
                for (int k = 2; k < HEAD; k++) us = us << 8 | b[k] & 255;
                if (mine(i)) ear.film(i, (char) b[1], data, us);
                break;
            }
            default:        // 以后的车机多送了什么，不认得就不理
        }
    }
    private synchronized boolean mine(int i) { return now[i] != null && now[i].equals(want[i]); }

    private static String text(byte[] b) { try { return new String(b, "UTF-8"); } catch (IOException e) { return ""; } }

    // ------------------------------------------------------------ 说

    /** 要看哪几路，还有每三秒一声“还在”。发不出去就断开，收的那边会知道 */
    private void tell(final Wire w) {
        new Thread(new Runnable() { @Override public void run() {
            try {
                while (true) {
                    JSONObject o = new JSONObject();
                    synchronized (EyeLink.this) {
                        if (!over && wire == w && !news) EyeLink.this.wait(PING_MS);
                        if (over || wire != w) return;
                        if (news) {
                            o.put("t", "watch").put("list", new JSONArray(Arrays.asList(want))).put("fresh", fresh);
                            news = fresh = false;
                        } else o.put("t", "ping");
                    }
                    w.send(Wire.JSON, o.toString());
                }
            } catch (IOException | JSONException | InterruptedException e) { w.close(); }
        } }, "eye-tell").start();
    }
}
