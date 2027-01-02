package com.car.talk;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import com.car.talk.link.Clean;
import com.car.talk.link.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 自动播放：上车时、到达地点，自己放一段，和原车的「时间胶囊」「空间胶囊」是一回事。
 *   什么时候放：通电、熄火由 {@link Scenes} 告诉这里，到没到地点自己定位来看，判断都在 {@link AutoRule}；
 *   放什么：电台和播客（{@link Radio}）只在车里放，自己的声音、行车语也可以放到车外，和场景音走一条路。
 * 车里有人对着麦克风说话就先停一下；别的软件开始放音乐就让给它。位置只在车机里比对，不写进日志。
 * 播放器的事都在一条线程（h）里做。
 */
final class AutoPlay {
    private static final String TAG = "AutoPlay", FINE = Manifest.permission.ACCESS_FINE_LOCATION, LIST = "auto_list";
    /** 刚通电时网络要等一会儿；放着放着断了，这么久都接不回来才算了 */
    private static final long NET_WAIT = 90000, LOST = 300000;
    private static final int OPEN_MS = 25000, TICK = 300;

    private static AutoPlay I;
    static synchronized AutoPlay get(Context c) {
        if (I == null) I = new AutoPlay(c.getApplicationContext());
        return I;
    }

    private final Context app;
    /** 单子和别的设置放在一起，恢复默认时一起清掉；听到哪里了另外记 */
    private final SharedPreferences sp, ears;
    private final AudioManager am;
    private final Handler h;
    private volatile List<AutoRule> rules;
    /** 每一条上次怎么样了 */
    private final Map<String, String> notes = new HashMap<String, String>();

    private AutoPlay(Context c) {
        app = c;
        sp = c.getSharedPreferences("cartalk", Context.MODE_PRIVATE);
        ears = c.getSharedPreferences("auto", Context.MODE_PRIVATE);
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        HandlerThread t = new HandlerThread("auto");
        t.start();
        h = new Handler(t.getLooper());
        rules = AutoRule.list(sp.getString(LIST, "[]"));
    }

    /** 有开着的，后台就得一直在 */
    boolean any() {
        for (AutoRule a : rules) if (a.on) return true;
        return false;
    }
    /** 有开着的「到达地点」，要用定位 */
    boolean places() {
        for (AutoRule a : rules) if (a.on && AutoRule.PLACE.equals(a.when)) return true;
        return false;
    }

    /** 恢复默认设置之后 */
    void reload() {
        rules = AutoRule.list(sp.getString(LIST, "[]"));
        stop();
        locate();
    }

    // ---------------------------------------------------------------- 什么时候放

    /** 车通电、断电了 */
    void power(final boolean on) {
        h.post(new Runnable() {
            @Override public void run() {
                dark = !on;
                watch();
                if (on) fire(AutoRule.START, rules); else finish("熄火了");
            }
        });
    }

    private void fire(String when, List<AutoRule> l) {
        Calendar c = Calendar.getInstance();
        List<AutoRule> due = new ArrayList<AutoRule>();
        for (AutoRule a : l) if (a.when.equals(when)) due.add(a);
        for (AutoRule a : AutoRule.pick(due, (c.get(Calendar.DAY_OF_WEEK) + 5) % 7, c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE))) {
            Log.did("自动播放", (AutoRule.PLACE.equals(when) ? "到了一处地点：" : "上车：") + Clean.name(a.name));
            play(a, false);
        }
    }

    /** @param test 试听：不管几点，也不管开没开 */
    private void play(AutoRule a, boolean test) {
        if (AutoRule.SOUND.equals(a.what)) { note(a, Scenes.get(app).extra(a.src, a.name, a.out)); return; }
        AutoRule c = cur;
        if (!test && c != null && c.src.equals(a.src)) return;              // 正放着同一个
        begin(a);
    }

    private void note(AutoRule a, String text) {
        synchronized (notes) { notes.put(a.id, text); }
        Log.i(TAG, Clean.name(a.name) + "：" + text);
        Log.did("自动播放", Clean.name(a.name) + "：" + text);
    }

    // ---------------------------------------------------------------- 电台和播客

    /** 正在放的；空 = 没有。state: load 正在接 / on 响着 / hold 先停一下 */
    private volatile AutoRule cur;
    private volatile String state = "", title = "";
    private volatile int gen;
    private MediaPlayer mp;
    private Radio.Episode ep;
    private List<String> urls = new ArrayList<String>();
    private int at, tries;
    /** 放到什么时候为止，0 = 不限；最近一次响着是什么时候 */
    private long until, heardAt, savedAt;
    /** 麦克风开着、别的声音要紧，先停一下 */
    private boolean hush, lent;
    private AudioFocusRequest focus;

    /** 正在放什么，没有就是空 */
    String title() { return cur == null ? "" : title; }

    void stop() { h.post(new Runnable() { @Override public void run() { finish("已停止"); } }); }

    private void begin(AutoRule a) {
        finish("换成了「" + a.name + "」");
        cur = a;
        title = a.name;
        state = "load";
        tries = at = 0;
        hush = lent = false;
        heardAt = SystemClock.elapsedRealtime();
        until = 0;
        find(++gen, NET_WAIT);
        h.postDelayed(tick, TICK);
    }

    /** 等网络、找地址，都不在 h 里等 */
    private void find(final int g, final long wait) {
        final AutoRule a = cur;
        new Thread(new Runnable() {
            @Override public void run() {
                String bad = "";
                List<String> l = new ArrayList<String>();
                Radio.Episode e = null;
                try {
                    for (long end = SystemClock.elapsedRealtime() + wait; !online(); SystemClock.sleep(1000)) {
                        if (g != gen) return;
                        if (SystemClock.elapsedRealtime() > end) throw new IOException("没有网络");
                    }
                    l = Radio.urls(app.getFilesDir(), a.src);
                    if (l.isEmpty()) throw new IOException("这个台已经不在了，请换一个");
                    if (AutoRule.POD.equals(a.what)) {
                        IOException last = null;
                        Radio.Show s = null;
                        for (String u : l) try { s = Radio.show(u); break; } catch (IOException x) { last = x; }
                        if (s == null) throw last;
                        e = Radio.pick(s.list, heard());
                        l = Arrays.asList(e.url);
                    }
                } catch (IOException x) { bad = x.getMessage(); }
                final String why = bad;
                final List<String> got = l;
                final Radio.Episode one = e;
                h.post(new Runnable() {
                    @Override public void run() {
                        if (g != gen) return;
                        if (why.length() > 0) { finish("没有播放，" + why); return; }
                        urls = got;
                        ep = one;
                        if (one != null) title = a.name + "：" + one.name;
                        open(g);
                    }
                });
            }
        }, "auto-find").start();
    }

    private boolean online() {
        ConnectivityManager m = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo n = m == null ? null : m.getActiveNetworkInfo();
        return n != null && n.isConnected();
    }

    private void open(final int g) {
        drop();
        if (g != gen) return;
        final MediaPlayer p = mp = new MediaPlayer();
        final long from = SystemClock.elapsedRealtime();
        state = "load";
        try {
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() { @Override public void onPrepared(MediaPlayer x) { ready(g, p); } });
            p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() { @Override public void onCompletion(MediaPlayer x) { if (p == mp) over(g); } });
            p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer x, int what, int extra) {
                    Log.w(TAG, "播放出错 " + what + " " + extra);
                    if (p == mp) again(g);
                    return true;
                }
            });
            p.setDataSource(urls.get(at % urls.size()));
            p.prepareAsync();
            h.postDelayed(new Runnable() { @Override public void run() { if (p == mp && state.equals("load") && SystemClock.elapsedRealtime() - from >= OPEN_MS) again(g); } }, OPEN_MS + 100);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "打不开: " + e);
            again(g);
        }
    }

    /** 可以响了。启动时那句问候还没说完就等它 */
    private void ready(final int g, final MediaPlayer p) {
        if (p != mp || g != gen) return;
        if (Scenes.get(app).speaking().length() > 0) { h.postDelayed(new Runnable() { @Override public void run() { ready(g, p); } }, TICK); return; }
        if (focus == null && !take()) { finish("没有播放，其他软件正在用声音"); return; }
        int half = ep != null && ep.url.equals(ears.getString("half", "")) ? ears.getInt("half_ms", 0) : 0;
        try {
            if (half > 3000) p.seekTo(half);
            p.start();
            tries = 0;
            state = "on";
            heardAt = SystemClock.elapsedRealtime();
            if (until == 0 && cur.min > 0) until = heardAt + cur.min * 60000L;           // 响了才开始算
            note(cur, "已在车里播放");
        } catch (IllegalStateException e) { again(g); }
    }

    /** 断了：换个地址、隔一会儿再接 */
    private void again(final int g) {
        if (g != gen) return;
        keep();
        drop();
        state = "load";
        at++;
        if (SystemClock.elapsedRealtime() - heardAt > LOST || tries >= 12) { Radio.fresh(app.getFilesDir()); finish("没有播放，连不上"); return; }       // 也许地址换过了
        long wait = tries++ < urls.size() ? 500 : Math.min(30000, 2000L << Math.min(4, tries - urls.size()));
        h.postDelayed(new Runnable() { @Override public void run() { if (g == gen) open(g); } }, wait);
    }

    /** 放完了。电台没有放完的时候，是断了 */
    private void over(int g) {
        if (g != gen) return;
        if (ep == null) { again(g); return; }
        List<String> l = heard();
        l.remove(ep.url);
        l.add(ep.url);
        while (l.size() > 100) l.remove(0);
        ears.edit().putString("heard", new JSONArray(l).toString()).remove("half").remove("half_ms").apply();
        drop();
        ep = null;
        if (cur.min < 0) { finish("放完了"); return; }
        state = "load";
        find(++gen, 5000);
    }

    private List<String> heard() {
        List<String> l = new ArrayList<String>();
        try {
            JSONArray a = new JSONArray(ears.getString("heard", "[]"));
            for (int i = 0; i < a.length(); i++) l.add(a.getString(i));
        } catch (JSONException ignore) { }
        return l;
    }

    /** 播客听到哪里了，下次接着放 */
    private void keep() {
        if (mp == null || ep == null || !state.matches("on|hold")) return;
        try { ears.edit().putString("half", ep.url).putInt("half_ms", mp.getCurrentPosition()).apply(); } catch (IllegalStateException ignore) { }
        savedAt = SystemClock.elapsedRealtime();
    }

    private void drop() {
        MediaPlayer p = mp;
        mp = null;
        if (p != null) p.release();
    }

    private void finish(String why) {
        AutoRule a = cur;
        if (a == null) return;
        keep();
        boolean on = state.matches("on|hold");
        gen++;
        drop();
        cur = null;
        ep = null;
        state = title = "";
        h.removeCallbacks(tick);
        if (focus != null) am.abandonAudioFocusRequest(focus);
        focus = null;
        note(a, on ? "已播放，" + why : why);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (cur == null) return;
            long now = SystemClock.elapsedRealtime();
            if (state.equals("on")) heardAt = now;
            if (until > 0 && now >= until) { finish("到时间了"); return; }
            boolean mic = TalkHost.get(app).micBusy();
            if (mic != hush) { hush = mic; pause(); }
            if (ep != null && now - savedAt > 10000) keep();
            h.postDelayed(this, TICK);
        }
    };

    /** 该停就停一下，该响就接着响 */
    private void pause() {
        if (mp == null || !state.matches("on|hold")) return;
        try {
            if (hush || lent) { mp.pause(); state = "hold"; }
            else { mp.start(); state = "on"; }
        } catch (IllegalStateException e) { again(gen); }
    }

    private boolean take() {
        AudioManager.OnAudioFocusChangeListener l = new AudioManager.OnAudioFocusChangeListener() {
            @Override public void onAudioFocusChange(int c) {
                if (cur == null || focus == null) return;
                if (c == AudioManager.AUDIOFOCUS_LOSS) { finish("其他软件开始播放了"); return; }
                try { if (mp != null) mp.setVolume(c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ? 0.3f : 1, c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ? 0.3f : 1); } catch (IllegalStateException ignore) { }
                boolean was = lent;
                lent = c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
                if (was != lent) pause();
            }
        };
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener(l, h)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build();
        if (am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_FAILED) return true;
        focus = null;
        return false;
    }

    // ---------------------------------------------------------------- 到达地点

    private final AutoRule.Near near = new AutoRule.Near();
    /** 熄火了，不用看位置；正在看 */
    private boolean dark, watching;

    private final LocationListener gps = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            if (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos() > 15000000000L) return;       // 以前存着的
            List<AutoRule> on = new ArrayList<AutoRule>();
            for (AutoRule a : rules) if (a.on) on.add(a);
            fire(AutoRule.PLACE, near.move(on, l.getLatitude(), l.getLongitude(), l.hasAccuracy() ? l.getAccuracy() : 50, SystemClock.elapsedRealtime()));
        }
        @Override public void onStatusChanged(String p, int s, Bundle b) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    /** 刚启动、刚给了权限、单子改了：该看位置就看着 */
    void locate() { h.post(new Runnable() { @Override public void run() { watch(); } }); }

    @SuppressWarnings("MissingPermission")
    private void watch() {
        LocationManager m = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        boolean want = m != null && !dark && places() && can().equals("ok");
        if (want == watching) return;
        try {
            if (!want) m.removeUpdates(gps);
            else for (String p : providers(m)) m.requestLocationUpdates(p, 2000, 5, gps, h.getLooper());
            watching = want;
            Log.i(TAG, want ? "开始看有没有到地点" : "不看位置了");
        } catch (RuntimeException e) { Log.w(TAG, "定位用不了: " + e); }
    }

    private static List<String> providers(LocationManager m) {
        List<String> l = new ArrayList<String>();
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) if (m.getAllProviders().contains(p) && m.isProviderEnabled(p)) l.add(p);
        return l;
    }

    /** 能不能定位。ok / ask 没有权限 / old 装着的那一版没有这项权限，要重新安装一次 / off 系统里关着，或者没有定位 */
    private String can() {
        if (app.checkSelfPermission(FINE) != PackageManager.PERMISSION_GRANTED) {
            try {
                PackageInfo i = app.getPackageManager().getPackageInfo(app.getPackageName(), PackageManager.GET_PERMISSIONS);
                return i.requestedPermissions != null && Arrays.asList(i.requestedPermissions).contains(FINE) ? "ask" : "old";
            } catch (PackageManager.NameNotFoundException e) { return "ask"; }
        }
        LocationManager m = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        return m == null || providers(m).isEmpty() ? "off" : "ok";
    }

    /** 现在在哪里，最多等 25 秒 */
    @SuppressWarnings("MissingPermission")
    private JSONObject here() throws Exception {
        String c = can();
        if (!c.equals("ok")) throw new IOException(c.equals("off") ? "车机的定位没有打开" : "没有定位权限");
        final LocationManager m = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        final Location[] got = new Location[1];
        for (String p : providers(m)) {
            Location l = m.getLastKnownLocation(p);
            if (l != null && SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos() < 60000000000L && l.getAccuracy() <= 100) got[0] = l;
        }
        if (got[0] == null) {
            final CountDownLatch wait = new CountDownLatch(1);
            LocationListener once = new LocationListener() {
                @Override public void onLocationChanged(Location l) { if (l.getAccuracy() <= 100) { got[0] = l; wait.countDown(); } }
                @Override public void onStatusChanged(String p, int s, Bundle b) { }
                @Override public void onProviderEnabled(String p) { }
                @Override public void onProviderDisabled(String p) { }
            };
            for (String p : providers(m)) m.requestLocationUpdates(p, 0, 0, once, h.getLooper());
            try { wait.await(25, TimeUnit.SECONDS); } finally { m.removeUpdates(once); }
        }
        if (got[0] == null) throw new IOException("还没有定位到，请到空旷的地方再试");
        return TalkHost.ok().put("lat", got[0].getLatitude()).put("lng", got[0].getLongitude()).put("acc", Math.round(got[0].getAccuracy()));
    }

    // ---------------------------------------------------------------- 页面

    /**
     * op: 空 = 看 / save 存下 item，编号空的是新加的 / drop 删掉 id / on 开关 id / test 试听 item / stop 停
     * find 找电台、播客（kind、q），q 是空的就给自带的 / here 现在在哪里。后两样要等一会儿
     */
    JSONObject call(JSONObject b) throws Exception {
        String op = b.optString("op"), id = b.optString("id");
        try {
            switch (op) {
                case "save": {
                    JSONObject o = b.getJSONObject("item");
                    boolean fresh = o.optString("id").length() == 0;
                    if (fresh) o.put("id", "a" + Long.toString(System.currentTimeMillis(), 36));
                    AutoRule a = AutoRule.of(o);
                    List<AutoRule> l = new ArrayList<AutoRule>(rules);
                    int i = find(l, a.id);
                    if (i >= 0) l.set(i, a);
                    else if (l.size() >= AutoRule.MOST) throw new IOException("最多存 " + AutoRule.MOST + " 条，请先删掉用不着的");
                    else l.add(a);
                    save(l);
                    break;
                }
                case "drop": {
                    List<AutoRule> l = new ArrayList<AutoRule>(rules);
                    int i = find(l, id);
                    if (i >= 0) l.remove(i);
                    save(l);
                    if (cur != null && cur.id.equals(id)) stop();
                    break;
                }
                case "on": {
                    List<AutoRule> l = new ArrayList<AutoRule>(rules);
                    int i = find(l, id);
                    if (i >= 0) l.set(i, AutoRule.of(l.get(i).json().put("on", b.optBoolean("on"))));
                    save(l);
                    if (!b.optBoolean("on") && cur != null && cur.id.equals(id)) stop();
                    break;
                }
                case "test": {
                    JSONObject o = b.getJSONObject("item");
                    if (o.optString("id").length() == 0) o.put("id", "test");
                    /* 试听不看地点选没选 */
                    final AutoRule a = AutoRule.of(o.put("when", AutoRule.START));
                    h.post(new Runnable() { @Override public void run() { play(a, true); } });
                    break;
                }
                case "stop": stop(); break;
                case "find": {
                    String kind = AutoRule.POD.equals(b.optString("kind")) ? AutoRule.POD : AutoRule.RADIO, q = b.optString("q").trim();
                    if (q.length() > 0) return TalkHost.ok().put("list", Radio.find(kind, q));
                    Radio.fresh(app.getFilesDir());
                    return TalkHost.ok().put("list", Radio.list(app.getFilesDir(), kind));
                }
                case "here": return here();
            }
        } catch (IOException e) { return TalkHost.errObj(TalkHost.plain(e, "操作失败，请重试")); }
        return json();
    }

    /** 给 AI 看的一句：不写台名，也不写地点 */
    String brief() {
        StringBuilder s = new StringBuilder();
        for (AutoRule a : rules) {
            String n;
            synchronized (notes) { n = notes.get(a.id); }
            s.append(s.length() == 0 ? "" : "；").append(AutoRule.PLACE.equals(a.when) ? "到达地点放" : "上车时放").append(AutoRule.RADIO.equals(a.what) ? "电台" : AutoRule.POD.equals(a.what) ? "播客" : "声音")
                    .append(a.on ? "，开着" : "，关着").append(n == null ? "" : "，上次：" + n);
        }
        if (s.length() == 0) return "没有添加";
        String c = places() ? can() : "ok";
        return s + (c.equals("ok") ? "" : c.equals("off") ? "。车机的定位没有打开" : c.equals("ask") ? "。没有定位权限" : "。要重新安装一次才能定位");
    }

    private static int find(List<AutoRule> l, String id) {
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(id)) return i;
        return -1;
    }

    private void save(List<AutoRule> l) {
        JSONArray a = new JSONArray();
        for (AutoRule r : l) a.put(r.json());
        sp.edit().putString(LIST, a.toString()).apply();
        rules = l;
        locate();
        TalkHost.get(app).applyBall();          // 后台服务要不要一直在
    }

    private JSONObject json() throws JSONException {
        JSONArray a = new JSONArray();
        AutoRule c = cur;
        synchronized (notes) { for (AutoRule r : rules) a.put(r.json().put("note", notes.containsKey(r.id) ? notes.get(r.id) : "")); }
        return TalkHost.ok().put("list", a).put("most", AutoRule.MOST).put("can", can())
                .put("now", c == null ? JSONObject.NULL : new JSONObject().put("id", c.id).put("title", title).put("state", state));
    }
}
