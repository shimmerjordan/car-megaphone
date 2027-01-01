package com.cockpitlab.core.sig;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.What;

import java.util.List;
import java.util.Map;

/** 座舱自己读总线时，{@link BusFeed} 要的东西都从 {@link Cockpit} 来 */
public final class CabinBus implements BusHost {
    private final Cockpit c;
    private final BusNotes notes;

    public CabinBus(Cockpit c) {
        this.c = c;
        notes = new BusNotes(c.pf.dir(), "");
    }

    @Override public long up() { return c.pf.up(); }
    @Override public String boot() { return c.pf.bootId(); }
    @Override public String build() { return c.pf.build(); }
    @Override public List<String> at() { return c.busAt(); }
    @Override public Hub hub() { return c.hub(); }
    @Override public BusNotes notes() { return notes; }

    @Override public boolean needed(int what) { return c.needed(what); }
    /** 页面上的数字，一秒变十次就够了 */
    @Override public long often() { return 100; }
    @Override public boolean safe() { return c.guard.safeMode(); }
    @Override public boolean busy() { return c.cap.busy(); }

    @Override public long link() { return c.live.link(); }
    @Override public boolean parked() { return c.heatingParked(); }

    @Override public boolean moving(boolean own) {
        SignalStore.Val v = c.truth.get(Sig.SPEED, c.pf.up());
        return v != null && v.num >= 3 && (own || !BusFeed.SRC.equals(v.src));
    }

    @Override public String gear() { return c.truth.text(Sig.GEAR, c.pf.up()); }

    @Override public double ignition() {
        SignalStore.Val v = c.truth.last(Sig.IGNITION);
        return v == null ? Double.NaN : v.num;
    }

    @Override public double[] engine() {
        Rule r = c.hub().holds(What.eng);
        Object x = r != null && r.kind == Rule.Kind.LOG ? c.live.get(What.eng.name()) : null;
        return x instanceof Number ? new double[]{((Number) x).doubleValue(), c.live.at(What.eng.name())} : null;
    }

    @Override public void beat(long now) { c.live.beat(now); }
    @Override public void why(Map<String, Object> m) { c.live.json("why", m, c.pf.up()); }
    @Override public void state(String text, String action, Runnable go) { c.source(BusFeed.LABEL, text, action, go); }
    @Override public void info(String s) { c.box.info(BusFeed.LABEL, s); }
    @Override public void warn(String s) { c.box.warn(BusFeed.LABEL, s); }
    @Override public void step(String s) { c.box.step(BusFeed.LABEL, s); }
    @Override public void crash(Throwable e) { c.box.crash(BusFeed.LABEL, e); }
}
