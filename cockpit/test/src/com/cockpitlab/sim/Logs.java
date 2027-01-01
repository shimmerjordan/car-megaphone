package com.cockpitlab.sim;

import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.Track;
import com.cockpitlab.core.sig.Hub;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 照车型配置解析日志的一整套：规则、解析、总台。结果交给调用的人给的那一个 */
final class Logs implements Hub.Out {
    interface Sink {
        void num(Sig s, double v);
        void text(Sig s, String v);
        default void live(String k, double v) { }
        default void json(String k, Object v) { }
        default void drop(String k) { }
        default void none(String k) { }
    }

    final Track track;
    final Hub hub;
    final QnxParser parser;
    private Sink to;
    private long newest = -1;

    Logs() { this(car("tank400-hi4t-2024")); }

    Logs(CarFile f) {
        track = new Track(f);
        hub = new Hub(track, this);
        parser = new QnxParser(hub);
        hub.on(Rule.Kind.LOG);
    }

    /** 自带的一份 */
    static CarFile car(String id) {
        try { return CarFile.read(Files.readString(Path.of("cars", id + ".json"))); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    /** old 是旧日志：先攒着，{@link #caughtUp} 以后才有结果 */
    boolean feed(String s, long now, boolean old, Sink o) {
        to = o;
        if (old && s != null) newest = Math.max(newest, Hub.stamp(s));
        return parser.feed(s, now, old);
    }

    void caughtUp(long now, Sink o) { to = o; parser.caughtUp(newest, now); }
    void keepAlive(long now, Sink o) { to = o; hub.alive(Rule.Kind.LOG, now); }
    /** 断了马上又接上 */
    void again() { parser.fresh(); newest = -1; }
    /** 断了很久才接上 */
    void reset(Sink o) { to = o; hub.off(Rule.Kind.LOG); again(); hub.on(Rule.Kind.LOG); }

    @Override public void num(Sig s, double v, String src, long at) { to.num(s, v); }
    @Override public void text(Sig s, String v, String src, long at) { to.text(s, v); }
    @Override public void live(String k, Object v, long at, boolean own) { if (v instanceof Double) to.live(k, (Double) v); else to.json(k, v); }
    @Override public void drop(String k) { if (to != null) to.drop(k); }
    @Override public void none(String k, long at) { to.none(k); }
}
