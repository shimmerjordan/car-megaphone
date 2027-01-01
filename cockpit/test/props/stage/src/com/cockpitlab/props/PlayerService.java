package com.cockpitlab.props;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.SystemClock;

/** 假播放器：不出声，只告诉系统在放什么、放到哪、封面是什么颜色、歌词是什么 */
public final class PlayerService extends Service {
    private MediaSession s;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        Note.on(this, 2);
        if (s == null) s = new MediaSession(this, "自检");
        Bitmap b = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawColor(i.getIntExtra("color", 0xff20c040));
        MediaMetadata.Builder m = new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, i.getStringExtra("title")).putString(MediaMetadata.METADATA_KEY_ARTIST, i.getStringExtra("artist"))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, i.getIntExtra("dur", 200) * 1000L).putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, b);
        String w = i.getStringExtra("words");
        if (w != null) m.putString("android.media.metadata.LYRIC", w.replace("|", "\n"));
        s.setMetadata(m.build());
        s.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE)
                .setState(i.getBooleanExtra("play", true) ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, i.getIntExtra("pos", 0) * 1000L, 1, SystemClock.elapsedRealtime()).build());
        s.setActive(true);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (s != null) s.release();
        super.onDestroy();
    }
}
