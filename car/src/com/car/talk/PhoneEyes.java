package com.car.talk;

import com.car.talk.link.Log;
import com.car.talk.link.Wire;
import com.cockpitlab.core.cam.CamWire;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 手机看摄像头的那条连接（{"open":"eye"}）。画面由座舱的进程一段段送来，这里原样转给手机，不解开也不存。
 *
 *   手机 → 车机  {"t":"watch","list":["q4","","q6"],"fresh":true}  看哪几路，最多四路，不看的位置留空；fresh 是人刚点开的
 *                {"t":"ping"}              每 3 秒一次
 *   车机 → 手机  V 帧                       第几路 1 字节、种类 1 字节、时刻 8 字节（微秒）、内容。种类：
 *                                          L 画面怎么摆（JSON）  C K P 就是 H.264 的参数、完整的一张、接着的一张  J 一张 JPEG
 *                                          N 一句话，为什么没有画面；空的是报平安
 *                {"t":"wait","why":…}      座舱还没起来、断开了，正在等
 *                {"t":"end","why":…}       看不了，手机不用再自己连
 *
 * 手机收得慢，这里就停在发送上，旧画面由座舱那头丢掉（Cams.Show），主进程里最多攒一段。
 * 座舱的那一头藏在 Deck 后面，所以这个类在电脑上也能测。
 */
final class PhoneEyes {
    /** 画面的帧，见 {@link Wire} */
    static final int VIDEO = 'V';
    static final int MOST = 4;
    private static final int QUIET_MS = 9000, BUFFER = 128 << 10;
    /** 座舱没起来、断了，隔这么久再叫一次 */
    private static final long AGAIN = 2000;

    /** 座舱那一头 */
    interface Deck {
        /** 空的是能用；不然是为什么用不了，不用再等 */
        String off();
        boolean up();
        /** 开始看，会等它起来。没开成返回 null，原因放进 no[0] */
        Tap show(String who, String[] ids, String[] no);
    }
    /** 正在送的一路水管 */
    interface Tap {
        InputStream in();
        void pick(String[] ids, boolean fresh);
        /** 正等在 in 上的也马上放开。任何线程，可以叫几次 */
        void close();
    }

    /** 一部手机一条，再来一条就把原来的换掉 */
    private static final Map<String, PhoneEyes> ALL = new HashMap<String, PhoneEyes>();

    private final Deck deck;
    private final Wire wire;
    private final String who;
    /** 下面几样都拿着 this 用 */
    private String[] want;
    private boolean fresh, over;
    /** 已经说过再见，只等手机自己挂断 */
    private boolean bye;
    private Tap tap;

    private PhoneEyes(Deck deck, Wire wire, String who) { this.deck = deck; this.wire = wire; this.who = who; }

    /** 在这条连接自己的线程上，直到断开 */
    static void serve(Deck deck, Wire w, String id, String name) throws Exception {
        PhoneEyes me = new PhoneEyes(deck, w, tidy(name)), old;
        synchronized (ALL) { old = ALL.put(id, me); }
        if (old != null) old.shut();
        try { me.listen(); }
        finally {
            me.shut();
            synchronized (ALL) { if (ALL.get(id) == me) ALL.remove(id); }
        }
    }

    /** 车机上断开了、移除了这部手机。id 空的是全部 */
    static void drop(String id, final String why) {
        List<PhoneEyes> l = new ArrayList<PhoneEyes>();
        synchronized (ALL) { for (Map.Entry<String, PhoneEyes> e : ALL.entrySet()) if (id.length() == 0 || e.getKey().equals(id)) l.add(e.getValue()); }
        // 主线程上也会来叫，那里不能碰网络；手机收不动时，说一声也要等好几秒
        for (final PhoneEyes x : l) new Thread(new Runnable() { @Override public void run() { x.leave(why); } }, "phone-eyes-bye").start();
    }

    /**
     * 先停画面，再说一声，等手机自己挂断。马上就关的话，手机正好发来一声“还在”，它那头还没读的会被系统一起扔掉，
     * 这句话就丢了，手机还当是信号断了。不挂断的，再来两句话或者九秒没声音就关。
     */
    private void leave(String why) {
        Tap t;
        synchronized (this) { if (over) return; over = bye = true; t = tap; notifyAll(); }
        if (t != null) t.close();
        try { tell("end", why); } catch (IOException e) { wire.close(); }
    }

    /** 现在有几部手机在看 */
    static int count() { synchronized (ALL) { return ALL.size(); } }

    /** 手机自己起的名字，要写在车机的屏幕上 */
    static String tidy(String name) {
        String s = name == null ? "" : name.replaceAll("[\\p{Cntrl}\\u200b-\\u200f\\u2028-\\u202e\\u2066-\\u2069]", "").trim();
        return s.length() == 0 ? "手机" : s.length() > 20 ? s.substring(0, 20) : s;
    }

    private void listen() throws Exception {
        wire.timeout(QUIET_MS);
        // 攒得多了，手机看到的就是好一会儿以前的
        wire.socket().setSendBufferSize(BUFFER);
        new Thread(new Runnable() { @Override public void run() { pump(); } }, "phone-eyes").start();
        for (int left = 2; ; ) {
            Wire.Msg m = wire.read();
            synchronized (this) { if (bye && --left <= 0) return; }
            if (m.type != Wire.JSON) continue;
            JSONObject o = new JSONObject(m.text());
            if ("watch".equals(o.optString("t"))) watch(ids(o.optJSONArray("list")), o.optBoolean("fresh"));
        }
    }

    /** 只收看着像编号的，同一路只算一次 */
    static String[] ids(JSONArray a) {
        String[] r = new String[MOST];
        for (int i = 0; i < MOST; i++) {
            String s = a == null || a.isNull(i) ? "" : a.optString(i);
            r[i] = s.matches("[\\w.-]{1,40}") ? s : "";
            for (int k = 0; k < i; k++) if (r[k].equals(r[i])) r[i] = "";
        }
        return r;
    }

    private static boolean none(String[] ids) { for (String s : ids) if (s.length() > 0) return false; return true; }

    private synchronized void watch(String[] ids, boolean now) {
        want = ids;
        fresh |= now;
        if (tap != null) { tap.pick(ids, now); fresh = false; }
        notifyAll();
    }

    private synchronized void shut() {
        over = true;
        if (tap != null) tap.close();
        wire.close();
        notifyAll();
    }

    private void tell(String t, String why) throws IOException {
        try { wire.send(Wire.JSON, new JSONObject().put("t", t).put("why", why).toString()); } catch (JSONException e) { throw new IOException(e); }
    }

    /** 一直转，手机走了才停 */
    private void pump() {
        byte[] b = new byte[64 << 10];
        int[] n = {0};
        try {
            for (Tap t; (t = open()) != null; ) {
                DataInputStream in = new DataInputStream(new BufferedInputStream(t.in(), 8192));
                try {
                    while (true) {
                        byte[] got;
                        // 读不到是座舱没了，发不出去是手机没了，两样不能混
                        try { got = CamWire.block(in, b, n); } catch (IOException e) { got = null; }
                        if (got == null) break;
                        b = got;
                        wire.send(VIDEO, b, n[0]);
                    }
                } finally {
                    synchronized (this) { tap = null; }
                    t.close();
                    try { in.close(); } catch (IOException ignore) { }
                }
                rest("座舱断开了，正在重新接上");
            }
        } catch (IOException | InterruptedException e) {
            // 手机走了
        } catch (RuntimeException e) {
            Log.e("PhoneEyes", "转画面出错: " + e);
        }
        synchronized (this) { if (bye) return; }
        shut();
    }

    /** 等手机说要看，再把座舱叫起来。手机走了返回 null */
    private Tap open() throws IOException, InterruptedException {
        while (true) {
            String[] ids;
            synchronized (this) {
                while (!over && (want == null || none(want))) wait();
                if (over) return null;
                ids = want;
                fresh = false;
            }
            String off = deck.off(), no[] = {null};
            if (off.length() > 0) { leave(off); return null; }
            if (!deck.up()) tell("wait", "正在启动座舱");
            Tap t = deck.show(who, ids, no);
            synchronized (this) {
                if (t != null && over) { t.close(); return null; }
                if (t != null) {
                    tap = t;
                    // 等它起来的时候，手机又换了
                    if (want != ids) { t.pick(want, fresh); fresh = false; }
                    return t;
                }
            }
            rest(no[0] == null ? "座舱还没启动好" : no[0]);
        }
    }

    private void rest(String why) throws IOException, InterruptedException {
        synchronized (this) { if (over) return; }
        tell("wait", why);
        synchronized (this) { if (!over) wait(AGAIN); }
    }
}
