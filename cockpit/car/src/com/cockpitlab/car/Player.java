package com.cockpitlab.car;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.sig.Song;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 正在放什么。歌名、进度、封面都是播放器自己公开给系统的，有的播放器还带着歌词。不读通知的内容。
 * 安卓要求车主允许“读取通知”，才让应用看到别人的播放器。没允许的时候，{@link Song} 从仪表日志里听。
 */
final class Player implements MediaSessionManager.OnActiveSessionsChangedListener {
    /** 暂停太久就当没有在放 */
    private static final long PAUSED = 5 * 60000;
    private static final int COVER = 320, WORDS = 200000;

    private final App app;
    private final Cockpit c;
    private final MediaSessionManager m;
    private final ComponentName me;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Map<MediaSession.Token, Watch> all = new HashMap<MediaSession.Token, Watch>();
    private List<MediaController> order;
    private HandlerThread worker;
    private Handler bg;
    private boolean allowed;
    private Watch best;
    private Object shown;

    Player(App app, Cockpit c) {
        this.app = app;
        this.c = c;
        m = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
        me = new ComponentName(app, MediaListener.class);
    }

    void start() {
        worker = new HandlerThread("cover");
        worker.start();
        bg = new Handler(worker.getLooper());
        h.post(tick);
    }

    void stop() {
        h.removeCallbacksAndMessages(null);
        if (allowed) m.removeOnActiveSessionsChangedListener(this);
        allowed = false;
        for (Watch w : all.values()) w.x.unregisterCallback(w);
        all.clear();
        worker.quit();
    }

    // ------------------------------------------------------------ 谁在放

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            h.postDelayed(this, 2000);
            if (!allowed) {
                try {
                    m.addOnActiveSessionsChangedListener(Player.this, me, h);
                    allowed = true;
                    onActiveSessionsChanged(m.getActiveSessions(me));
                } catch (SecurityException e) {
                    c.song.shut(Player.this::ask);
                    return;
                }
            }
            renew();
        }
    };

    void ask() {
        if (!app.platform().open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) c.ui.toast("车机上没有这个设置页，要用电脑授权");
    }

    boolean allowed() { return allowed; }

    /** 面板上的上一首、播放或暂停、下一首。主线程上调；办成了返回空的，不成说原因 */
    String press(String what) {
        if (!allowed) return "要允许“读取通知”才能切歌";
        Watch w = best;
        // 停了很久的不算在放，要接着放还是找它
        if (w == null && order != null) for (MediaController x : order) if (w == null) w = all.get(x.getSessionToken());
        if (w == null) return "没有在放歌";
        MediaController.TransportControls t = w.x.getTransportControls();
        switch (what) {
            case "prev": t.skipToPrevious(); return "";
            case "next": t.skipToNext(); return "";
            case "play": if (w.rank() > 1) t.pause(); else t.play(); return "";
            default: return "没有这个动作：" + what;
        }
    }

    @Override public void onActiveSessionsChanged(List<MediaController> now) {
        order = now;
        Map<MediaSession.Token, Watch> old = new HashMap<MediaSession.Token, Watch>(all);
        all.clear();
        if (now != null) for (MediaController x : now) {
            if (app.getPackageName().equals(x.getPackageName())) continue;
            Watch w = old.remove(x.getSessionToken());
            all.put(x.getSessionToken(), w != null ? w : new Watch(x));
        }
        for (Watch w : old.values()) w.x.unregisterCallback(w);
        soon();
    }

    private void soon() { h.removeCallbacks(now); h.postDelayed(now, 60); }
    private boolean odd;
    /** 别的应用给的歌名里可能夹着它自己的类型，一读就出错：这一首不显示，别把整个座舱带倒 */
    private void renew() {
        try { show(); }
        catch (RuntimeException e) {
            best = null;
            shown = null;
            c.song.none("这个播放器的歌名读不出来");
            if (!odd) c.box.crash("歌名", e);
            odd = true;
        }
    }
    private final Runnable now = this::renew;

    private final class Watch extends MediaController.Callback {
        final MediaController x;
        MediaMetadata d;
        PlaybackState p;
        Bundle extra;
        String words, keys;

        Watch(MediaController x) {
            this.x = x;
            try { d = x.getMetadata(); p = x.getPlaybackState(); extra = x.getExtras(); } catch (RuntimeException e) { /* 播放器给的东西读不出来，等它下次再报 */ }
            x.registerCallback(this, h);
        }

        @Override public void onMetadataChanged(MediaMetadata v) { d = v; words = keys = null; soon(); }
        @Override public void onPlaybackStateChanged(PlaybackState v) { p = v; if (best == this) c.song.moved(); soon(); }
        @Override public void onExtrasChanged(Bundle v) { extra = v; words = keys = null; soon(); }

        int rank() {
            if (p == null || title().isEmpty()) return 0;
            switch (p.getState()) {
                case PlaybackState.STATE_PLAYING: case PlaybackState.STATE_FAST_FORWARDING: case PlaybackState.STATE_REWINDING: return 3;
                case PlaybackState.STATE_BUFFERING: case PlaybackState.STATE_CONNECTING: case PlaybackState.STATE_SKIPPING_TO_NEXT:
                case PlaybackState.STATE_SKIPPING_TO_PREVIOUS: case PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM: return 2;
                case PlaybackState.STATE_PAUSED: return p.getLastPositionUpdateTime() > 0 && SystemClock.elapsedRealtime() - p.getLastPositionUpdateTime() > PAUSED ? 0 : 1;
                default: return 0;
            }
        }

        String text(String... keys) {
            if (d != null) for (String k : keys) { String s = d.getString(k); if (s != null && !s.trim().isEmpty()) return s.trim(); }
            return "";
        }

        String title() { return text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE); }

        /** 播放器自己带的歌词：键名里有 lyric 或 lrc 的，或者副标题里就是一整份。内容是不是歌词由核心去认 */
        String words() {
            if (words != null) return words;
            words = "";
            try {
                if (d != null) for (String k : d.keySet()) if (named(k)) { CharSequence s = d.getText(k); if (take(s)) return words; }
                if (extra != null) for (String k : extra.keySet()) if (named(k)) { Object s = extra.get(k); if (s instanceof CharSequence && take((CharSequence) s)) return words; }
                String s = text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                if (s.contains("[") && s.contains(":")) take(s);
            } catch (RuntimeException e) { /* 里面有别的应用自己的类型，读不出来就算了 */ }
            return words;
        }

        /** 它给了哪几样，只有名字，没有内容。记日志用 */
        String keys() {
            if (keys != null) return keys;
            StringBuilder b = new StringBuilder();
            try {
                if (d != null) for (String k : d.keySet()) b.append(b.length() == 0 ? "" : " ").append(k.substring(k.lastIndexOf('.') + 1));
                if (extra != null && !extra.isEmpty()) b.append("，另有 ").append(TextUtils.join(" ", extra.keySet()));
            } catch (RuntimeException e) { /* 同上 */ }
            return keys = b.length() > 400 ? b.substring(0, 400) + "…" : b.toString();
        }

        private boolean named(String k) {
            String s = k.toLowerCase(Locale.ROOT);
            return s.contains("lyric") || s.equals("lrc") || s.endsWith(".lrc");
        }

        private boolean take(CharSequence s) {
            if (s == null || s.length() < 8 || s.length() > WORDS) return false;
            words = s.toString();
            return true;
        }
    }

    private void show() {
        Watch w = null;
        int top = 0;
        if (order != null) for (MediaController x : order) { Watch q = all.get(x.getSessionToken()); int r = q == null ? 0 : q.rank(); if (r > top) { top = r; w = q; } }
        best = w;
        if (w == null) { shown = null; c.song.none("没有在放歌"); return; }
        Song.Now n = new Song.Now();
        n.player = w.x.getPackageName();
        n.keys = w.keys();
        n.id = n.player + "/" + w.text(MediaMetadata.METADATA_KEY_MEDIA_ID);
        n.title = w.title();
        n.artist = w.text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_AUTHOR);
        n.album = w.text(MediaMetadata.METADATA_KEY_ALBUM);
        n.words = w.words();
        n.dur = Math.max(0, w.d.getLong(MediaMetadata.METADATA_KEY_DURATION));
        n.play = top > 1;
        n.pos = w.p.getPosition();
        n.age = w.p.getLastPositionUpdateTime() > 0 ? Math.max(0, SystemClock.elapsedRealtime() - w.p.getLastPositionUpdateTime()) : -1;
        n.speed = top < 3 ? 0 : w.p.getPlaybackSpeed() > 0 ? w.p.getPlaybackSpeed() : 1;
        // 没有编号的播放器，编号里只有包名，不能拿来认同一首歌
        if (n.id.endsWith("/")) n.id = "";
        c.song.now(n);
        if (w.d != shown) { shown = w.d; art(w.d); }
    }

    // ------------------------------------------------------------ 封面

    private void art(final MediaMetadata d) {
        bg.removeCallbacksAndMessages(null);
        bg.postDelayed(() -> {
            byte[] b = null;
            try {
                Bitmap p = null;
                for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON}) if (p == null) p = d.getBitmap(k);
                for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI}) if (p == null) p = load(d.getString(k));
                if (p != null) b = small(p);
            } catch (Exception | OutOfMemoryError e) { /* 没有封面照样显示歌名 */ }
            final byte[] out = b;
            h.post(() -> { if (shown == d) c.song.cover(out); });
        }, 250);
    }

    /** 只认车机里的图片，网址不去下 */
    private Bitmap load(String at) throws Exception {
        if (at == null || !(at.startsWith("content://") || at.startsWith("file://"))) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = app.getContentResolver().openInputStream(Uri.parse(at))) { BitmapFactory.decodeStream(in, null, o); }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int k = 1;
        while (Math.max(o.outWidth, o.outHeight) / (k * 2) >= COVER) k *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = k;
        try (InputStream in = app.getContentResolver().openInputStream(Uri.parse(at))) { return BitmapFactory.decodeStream(in, null, o); }
    }

    private static byte[] small(Bitmap p) {
        float k = Math.min(1, COVER / (float) Math.max(p.getWidth(), p.getHeight()));
        Bitmap s = p.getConfig() == Bitmap.Config.HARDWARE ? p.copy(Bitmap.Config.ARGB_8888, false) : p;
        if (k < 1) s = Bitmap.createScaledBitmap(s, Math.max(1, Math.round(p.getWidth() * k)), Math.max(1, Math.round(p.getHeight() * k)), true);
        ByteArrayOutputStream o = new ByteArrayOutputStream(24000);
        s.compress(Bitmap.CompressFormat.JPEG, 85, o);
        return o.toByteArray();
    }
}
