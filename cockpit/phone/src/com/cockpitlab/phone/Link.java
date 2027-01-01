package com.cockpitlab.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.CarClient;
import com.cockpitlab.core.net.Discovery;

import java.io.IOException;
import java.net.ConnectException;
import java.net.DatagramSocket;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 和车机的连接，全应用共用一份。字段只在主线程上改。 */
final class Link {
    static final int NONE = 0, BUSY = 1, ON = 2, LOST = 3;

    static final class Car {
        String id = "", name = "车机", host = "", token = "";
        int port = Discovery.HTTP_PORT;
    }

    interface Watcher { void changed(); }
    interface Job<T> { T run(CarClient c) throws Exception; }
    interface Got<T> { void got(T v); }

    final Context app;
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newCachedThreadPool();
    private final SharedPreferences sp;
    private final Object lock = new Object();
    private final List<Watcher> watchers = new ArrayList<>();
    final List<Car> cars = new ArrayList<>();

    volatile CarClient client;
    /** 有几个界面在前台。换界面时，新的先来，旧的后走 */
    private volatile int visible;
    Car car;
    int mode = NONE;
    String error = "";
    /** 车机最近一次报告的状态 */
    Map<String, Object> state = Json.map();
    private int turn;

    Link(Context app) {
        this.app = app;
        sp = app.getSharedPreferences("cars", Context.MODE_PRIVATE);
        try {
            for (Object o : Json.arr(Json.parse(sp.getString("list", "[]")))) {
                Map<String, Object> m = Json.obj(o);
                Car c = new Car();
                c.id = Json.str(m, "id", "");
                c.name = Json.str(m, "name", "车机");
                c.host = Json.str(m, "host", "");
                c.port = (int) Json.num(m, "port", Discovery.HTTP_PORT);
                c.token = Json.str(m, "token", "");
                cars.add(c);
            }
        } catch (Json.ParseError e) { cars.clear(); }
        Thread t = new Thread(this::loop, "car-state");
        t.setDaemon(true);
        t.start();
    }

    /** 这部手机的固定编号，随机生成，只用来让车机认出是同一部 */
    private String dev() {
        String d = sp.getString("dev", "");
        if (d.isEmpty()) sp.edit().putString("dev", d = UUID.randomUUID().toString()).apply();
        return d;
    }

    private void save() {
        List<Object> a = new ArrayList<>();
        for (Car c : cars) a.add(Json.map("id", c.id, "name", c.name, "host", c.host, "port", c.port, "token", c.token));
        sp.edit().putString("list", Json.write(a)).apply();
    }

    // ------------------------------------------------------------ 观察

    void watch(Watcher w) { watchers.add(w); w.changed(); }
    void unwatch(Watcher w) { watchers.remove(w); }
    void fire() { for (Watcher w : new ArrayList<>(watchers)) w.changed(); }

    /** 界面在前台时才每秒问一次车机 */
    void visible(boolean on) {
        visible += on ? 1 : -1;
        poke();
    }

    void poke() { synchronized (lock) { lock.notifyAll(); } }

    void toast(String s) { Toast.makeText(app, s, Toast.LENGTH_LONG).show(); }

    static String say(Throwable e) {
        if (e instanceof CarClient.ApiError) return e.getMessage();
        if (e instanceof SocketTimeoutException) return "车机没有回应";
        if (e instanceof ConnectException || e instanceof NoRouteToHostException) return "连不上这个地址";
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    // ------------------------------------------------------------ 找车、连接、配对

    List<Discovery.Found> scan(final int ms) throws IOException {
        final Map<String, Discovery.Found> all = Collections.synchronizedMap(new LinkedHashMap<String, Discovery.Found>());
        List<Thread> ts = new ArrayList<>();
        for (final DatagramSocket s : Nets.sockets(app)) {
            Thread t = new Thread(() -> {
                try { for (Discovery.Found f : Discovery.scan(ms, null, s)) all.put(f.id, f); }
                catch (IOException e) { /* 这个网络用不了，别的还在找 */ }
            });
            ts.add(t);
            t.start();
        }
        try { for (Thread t : ts) t.join(ms + 1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        synchronized (all) { return new ArrayList<>(all.values()); }
    }

    /** 打个招呼，确认对面是座舱工坊。id 不为空时还要是同一台车 */
    private CarClient open(String host, int port, String token, String id) throws IOException {
        Network n = Nets.near(app, host);
        IOException first = null;
        for (int i = n == null ? 1 : 0; i < 2; i++) {
            CarClient c = new CarClient(host, port, token, Nets.opener(i == 0 ? n : null));
            try {
                String got = Json.str(c.hello(), "id", "");
                if (id != null && !id.equals(got)) throw new IOException("这个地址现在是另一台车机");
                return c;
            } catch (IOException e) { if (first == null) first = e; }
        }
        throw first;
    }

    private CarClient reach(Car r) throws IOException {
        IOException first;
        try { return open(r.host, r.port, r.token, r.id); } catch (IOException e) { first = e; }
        // 车机换了 IP：在网里重新找同一个编号
        for (Discovery.Found f : scan(2200)) if (f.id.equals(r.id)) {
            CarClient c = open(f.host, f.port, r.token, r.id);
            r.host = f.host;
            r.port = f.port;
            return c;
        }
        throw first;
    }

    void connect(final Car r) {
        final int me = ++turn;
        car = r;
        client = null;
        mode = BUSY;
        error = "";
        state = Json.map();
        fire();
        io.execute(() -> {
            CarClient c = null;
            String why = "";
            try { c = reach(r); } catch (IOException | RuntimeException e) { why = say(e); }
            final CarClient ok = c;
            final String bad = why;
            ui.post(() -> { if (me == turn) { if (ok != null) on(r, ok); else { mode = NONE; error = r.name + "：" + bad; fire(); } } });
        });
    }

    private void on(Car r, CarClient c) {
        cars.remove(r);
        cars.add(0, r);
        save();
        car = r;
        client = c;
        mode = ON;
        error = "";
        fire();
        poke();
    }

    void leave() {
        turn++;
        client = null;
        mode = NONE;
        error = "";
        state = Json.map();
        fire();
    }

    void forget(Car r) {
        cars.remove(r);
        save();
        if (car == r) leave(); else fire();
    }

    /** 看看这个地址上是不是座舱工坊，返回它的自我介绍 */
    void probe(final String host, final int port, final Got<Map<String, Object>> ok, final Got<String> bad) {
        io.execute(() -> {
            try {
                final Map<String, Object> h = open(host, port, null, null).hello();
                ui.post(() -> ok.got(h));
            } catch (IOException | RuntimeException e) { ui.post(() -> bad.got(say(e))); }
        });
    }

    void pair(final String host, final int port, final String pin, final Got<String> bad) {
        io.execute(() -> {
            try {
                final CarClient c = open(host, port, null, null);
                Map<String, Object> h = c.hello();
                c.pair(pin, Build.MODEL, dev());
                final Car r = new Car();
                r.id = Json.str(h, "id", "");
                r.name = Json.str(h, "name", "车机");
                r.host = host;
                r.port = port;
                r.token = c.token();
                ui.post(() -> {
                    turn++;
                    for (Car x : new ArrayList<>(cars)) if (x.id.equals(r.id)) cars.remove(x);
                    state = Json.map();
                    on(r, c);
                });
            } catch (IOException | RuntimeException e) { ui.post(() -> bad.got(say(e))); }
        });
    }

    // ------------------------------------------------------------ 状态轮询

    private void loop() {
        int miss = 0;
        while (true) {
            final CarClient me;
            synchronized (lock) {
                try { while (visible <= 0 || client == null) lock.wait(); } catch (InterruptedException e) { return; }
                me = client;
            }
            if (me == null) continue;
            long nap = 1000;
            try {
                final Map<String, Object> s = me.get("/api/state", 6000);
                miss = 0;
                for (Object o : Json.arr(s.get("outs"))) if (Json.str(Json.obj(o), "state", "").equals("trial")) nap = 400;
                // 正在删除、复制的时候问得勤一点，进度才走得动
                if (!Json.bool(Json.obj(s.get("job")), "over", true)) nap = 400;
                ui.post(() -> { if (client == me) { state = s; mode = ON; error = ""; fire(); } });
            } catch (CarClient.ApiError e) {
                if (e.code == 401) ui.post(() -> { if (client == me) gone(); });
                else ui.post(() -> { if (client == me) { error = say(e); fire(); } });
            } catch (IOException | RuntimeException e) {
                final String why = say(e);
                if (++miss >= 2) ui.post(() -> { if (client == me) { mode = LOST; error = why; fire(); } });
                if (miss % 4 == 0) relocate(me);
            }
            synchronized (lock) { try { lock.wait(nap); } catch (InterruptedException e) { return; } }
        }
    }

    private void relocate(final CarClient old) {
        final Car r = car;
        if (r == null) return;
        try {
            final CarClient c = reach(r);
            ui.post(() -> { if (client == old) on(r, c); });
        } catch (IOException | RuntimeException e) { /* 还是连不上，继续等 */ }
    }

    /** 车机上点了“移除”，这份口令没用了 */
    private void gone() {
        Car r = car;
        if (r != null) { cars.remove(r); save(); }
        leave();
        error = "车机上已经移除了这部手机，重新配对就能用";
        fire();
    }

    // ------------------------------------------------------------ 办事

    /** 在后台线程上和车机说话，结果回到主线程。bad 为 null 时直接弹提示 */
    <T> void ask(final Job<T> j, final Got<T> ok, final Got<Exception> bad) {
        final CarClient c = client;
        if (c == null) { toast("还没有连上车机"); return; }
        io.execute(() -> {
            try {
                final T v = j.run(c);
                ui.post(() -> { if (ok != null) ok.got(v); });
            } catch (final Exception e) { ui.post(() -> { if (bad != null) bad.got(e); else toast(say(e)); }); }
        });
    }

    void act(Got<Exception> bad, final Object... kv) {
        ask(c -> c.post("/api/do", Json.map(kv)), m -> {
            poke();
            String s = Json.str(m, "msg", "");
            if (!s.isEmpty()) toast(s);
        }, bad);
    }

    List<Object> list(String key) { return Json.arr(state.get(key)); }
}
