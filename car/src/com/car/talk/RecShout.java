package com.car.talk;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import com.car.talk.link.Log;
import com.car.talk.link.Trim;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;

/**
 * 录音试听：先录下来，在车里听一遍，满意再播给车外；也可以存成音效反复用。
 *
 * 整段录完再处理，比实时喊话干净也响得多：可以先看完整段再估计底噪、定音量，
 * 播的时候麦克风是关的，不会有回声。声音效果在播放时才加，录一次可以换着效果试听。
 */
final class RecShout {
    private static final String TAG = "RecShout";
    private static final int REC_RATE = TalkHost.PAGE_RATE;
    static final int MAX_MS = Spoken.MOST_MS;
    static final int IDLE = 0, RECORDING = 1, READY = 2;

    private static volatile RecShout I;
    static RecShout get(Context c) {
        synchronized (RecShout.class) {
            if (I == null) I = new RecShout(c.getApplicationContext());
            return I;
        }
    }
    /** 实时喊话要用麦克风：正在录的就停在这里 */
    static void interrupt() {
        RecShout r = I;
        if (r != null && r.state == RECORDING) r.stop();
    }

    private final Context app;
    private volatile int state = IDLE;
    private volatile long startAt;
    private volatile String error = "";
    private volatile Clip voice;
    private volatile int[] outline = new int[0];
    private volatile int takeId = 0;
    private volatile Thread recThread;
    private volatile boolean recording;
    boolean recording() { return recording; }
    private volatile boolean previewing;
    private volatile long previewAt;
    private volatile int previewSeq = 0;

    private RecShout(Context c) { app = c; }

    int state() { return state; }
    String error() { return error; }
    boolean previewing() { return previewing; }
    Clip voice() { return voice; }
    int durMs() { Clip v = voice; return v == null ? 0 : v.ms(); }

    synchronized void start() throws Exception {
        if (state == RECORDING) return;
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw new Exception("没有麦克风权限");
        }
        if (BallTalk.isLive()) BallTalk.endCurrent();
        stopPreview();
        error = "";
        voice = null;
        startAt = System.currentTimeMillis();
        recording = true;
        state = RECORDING;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "rec-shout");
        recThread = t;
        t.start();
    }

    private void loop() {
        ByteArrayOutputStream all = new ByteArrayOutputStream(REC_RATE * 2 * 12);
        AudioRecord rec = null;
        try {
            int min = Math.max(1280, AudioRecord.getMinBufferSize(REC_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
            /* 上一次喊话刚松手时麦克风可能还没放开，等一下再试 */
            for (int i = 0; i < 10 && recording; i++) {
                rec = new AudioRecord(MediaRecorder.AudioSource.MIC, REC_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4);
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) break;
                rec.release();
                rec = null;
                Thread.sleep(100);
            }
            if (rec == null) throw new Exception("麦克风被其他软件占用");
            rec.startRecording();
            startAt = System.currentTimeMillis();
            byte[] buf = new byte[REC_RATE / 50 * 2];
            while (recording && all.size() < MAX_MS / 1000 * REC_RATE * 2) {
                int n = rec.read(buf, 0, buf.length);
                if (n < 0) throw new Exception("麦克风中断");
                if (n == 0) continue;
                LiveMeter.push(buf, n, REC_RATE);
                all.write(buf, 0, n);
            }
        } catch (Exception e) {
            error = TalkHost.plain(e, "录音出错");
            Log.w(TAG, "录音失败: " + e);
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Exception ignore) { }
                rec.release();
            }
            recording = false;
            if (state == RECORDING) finish(all.toByteArray());
        }
    }

    static final String TOO_SHORT = "太短了，按住多说一会儿";

    private void finish(byte[] raw16k) {
        Clip c = tidy(raw16k);
        if (c == null) {
            if (error.length() == 0) error = TOO_SHORT;
            state = IDLE;
            return;
        }
        outline = LiveMeter.outline(c.pcm, 120);
        voice = c;
        takeId++;
        state = READY;
        Takes.get(app).add(c, "");
    }

    /** 整理刚录下来的一段：去底噪、掐头去尾。太短或者没有声音返回 null */
    static Clip tidy(byte[] raw16k) {
        if (raw16k.length < REC_RATE * 2 * 4 / 10) return null;
        byte[] p = Trim.orAll(WavUtil.clean(raw16k, REC_RATE), REC_RATE);
        return p.length < REC_RATE / 4 ? null : new Clip(p, REC_RATE, true);
    }

    /** 加上现在选的声音效果 */
    static Clip shaped(Clip c) {
        int m = WavUtil.voiceMode;
        return m == WavUtil.VOICE_NORMAL ? c : new Clip(new VoiceFx(c.rate, m).process(c.pcm), c.rate, true);
    }

    /** 停止录音，等处理完才返回 */
    void stop() {
        recording = false;
        Thread t = recThread;
        if (t != null && t != Thread.currentThread()) {
            try { t.join(5000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    void discard() {
        if (state == RECORDING) {
            state = IDLE;
            stop();
        }
        stopPreview();
        voice = null;
        error = "";
        state = IDLE;
    }

    /** 在车里放一遍车外会听到的样子；再调一次停止 */
    void togglePreview() {
        if (previewing) { stopPreview(); return; }
        final Clip v = voice;
        if (v == null) return;
        final int seq = ++previewSeq;
        previewing = true;
        previewAt = System.currentTimeMillis();
        new Thread(Log.safe("试听录音", new Runnable() {
            @Override public void run() {
                try {
                    LocalSpeaker.playOnce(Render.out(shaped(v), 5, v.rate), v.rate, new LocalSpeaker.CancelCheck() {
                        @Override public boolean isCancelled() { return seq != previewSeq; }
                    });
                } finally {
                    if (seq == previewSeq) previewing = false;
                }
            }
        }), "rec-preview").start();
    }

    void stopPreview() {
        previewSeq++;
        previewing = false;
    }

    JSONObject json() {
        JSONObject o = new JSONObject();
        try {
            int s = state;
            o.put("state", s == RECORDING ? "rec" : s == READY ? "ready" : "idle");
            o.put("ms", s == RECORDING ? Math.min(MAX_MS, System.currentTimeMillis() - startAt) : 0);
            o.put("max", MAX_MS);
            o.put("dur", durMs());
            o.put("take", takeId);
            o.put("error", error);
            o.put("preview", previewing);
            o.put("preview_ms", previewing ? Math.min(durMs(), System.currentTimeMillis() - previewAt) : 0);
            if (s == READY) {
                JSONArray a = new JSONArray();
                for (int v : outline) a.put(v);
                o.put("outline", a);
            }
        } catch (Exception ignore) { }
        return o;
    }
}
