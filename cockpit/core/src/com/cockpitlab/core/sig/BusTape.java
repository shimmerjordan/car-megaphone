package com.cockpitlab.core.sig;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 采集要的整条报文，交给 {@link BusFeed.Tap}。和上次交出去的一样就不交；一个编号一秒最多五条。
 * 压下的那一条过一会儿补上，所以一步做完时车上是什么样，录下来的最后一条就是什么样。
 */
final class BusTape {
    private static final long GAP = 200;

    private static final class One {
        byte[] told, held;
        long at, heldAt;
    }

    private final BusFeed.Tap to;
    /** 只要这几个编号，null 是全要 */
    private final Set<Integer> only;
    private final Map<Integer, One> ones = new HashMap<Integer, One>();
    private boolean over;

    BusTape(BusFeed.Tap to, Set<Integer> only) { this.to = to; this.only = only; }

    synchronized void frame(int id, byte[] b, int off, int n, long now) {
        if (over || only != null && !only.contains(id)) return;
        One o = ones.get(id);
        if (o == null) ones.put(id, o = new One());
        byte[] x = Arrays.copyOfRange(b, off, off + n);
        if (Arrays.equals(x, o.told)) { o.held = null; return; }
        o.held = x;
        o.heldAt = now;
        if (o.told == null || now - o.at >= GAP) tell(id, o, now);
    }

    /** 压着的，隔够了就补上 */
    synchronized void flush(long now) {
        for (Map.Entry<Integer, One> e : ones.entrySet()) if (e.getValue().held != null && now - e.getValue().at >= GAP) tell(e.getKey(), e.getValue(), now);
    }

    /** 不录了：压着的都交出去，以后再来的不要 */
    synchronized void end() {
        for (Map.Entry<Integer, One> e : ones.entrySet()) if (e.getValue().held != null) tell(e.getKey(), e.getValue(), 0);
        over = true;
    }

    private void tell(int id, One o, long now) {
        o.told = o.held;
        o.held = null;
        o.at = now;
        byte[] x = o.told.clone();
        BusBody.hide(x);
        to.frame(o.heldAt, id, x, x.length);
    }
}
