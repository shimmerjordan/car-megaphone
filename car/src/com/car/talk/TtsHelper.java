package com.car.talk;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import com.car.talk.link.Log;

import java.io.File;
import java.io.FileInputStream;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 车机离线文字转语音（TTS）合成助手。
 *
 * 使用系统自带 TextToSpeech.synthesizeToFile(API 21+) 合成临时 WAV →
 * AudioDecoder 解成单声道 → 裁去首尾静音，可直接车外播报或存入音效库。
 * 若车机 ROM 未内置中文语音引擎，返回明确提示而不崩溃。
 */
public final class TtsHelper {
    private static final String TAG = "TtsHelper";
    private static final String NO_VOICE = "车机里没有能说中文的语音引擎，可以用「录一段」自己说";

    private TtsHelper() { }

    static Clip say(Context ctx, String text) throws Exception {
        if (text == null || text.trim().isEmpty()) throw new Exception("请输入文字");
        final String clean = text.trim();
        if (clean.length() > 80) throw new Exception("最多 80 个字");

        final CountDownLatch initLatch = new CountDownLatch(1);
        final int[] initStatus = {-1};
        final TextToSpeech[] holder = new TextToSpeech[1];

        holder[0] = new TextToSpeech(ctx.getApplicationContext(), new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                initStatus[0] = status;
                initLatch.countDown();
            }
        });

        File tmp = File.createTempFile("ct_tts_", ".wav", ctx.getCacheDir());
        try {
            if (!initLatch.await(5, TimeUnit.SECONDS) || initStatus[0] != TextToSpeech.SUCCESS) {
                throw new Exception(NO_VOICE);
            }
            TextToSpeech tts = holder[0];
            int lang = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.CHINESE);
            }
            tts.setSpeechRate(1.0f);

            final CountDownLatch doneLatch = new CountDownLatch(1);
            final AtomicReference<String> errRef = new AtomicReference<String>(null);
            final String uid = "ct_" + System.currentTimeMillis();

            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) { }
                @Override public void onDone(String utteranceId) {
                    if (uid.equals(utteranceId)) doneLatch.countDown();
                }
                @SuppressWarnings("deprecation")
                @Override public void onError(String utteranceId) {
                    if (uid.equals(utteranceId)) {
                        errRef.set(NO_VOICE);
                        doneLatch.countDown();
                    }
                }
                @Override public void onError(String utteranceId, int errorCode) {
                    if (uid.equals(utteranceId)) {
                        Log.w(TAG, "合成失败，错误码 " + errorCode);
                        errRef.set(NO_VOICE);
                        doneLatch.countDown();
                    }
                }
            });

            int rc = tts.synthesizeToFile(clean, new Bundle(), tmp, uid);
            if (rc != TextToSpeech.SUCCESS) {
                throw new Exception(NO_VOICE);
            }
            if (!doneLatch.await(12, TimeUnit.SECONDS)) {
                throw new Exception("车机语音引擎没有响应，请重试");
            }
            if (errRef.get() != null) throw new Exception(errRef.get());
            if (!tmp.exists() || tmp.length() < 64) {
                throw new Exception(NO_VOICE);
            }

            byte[] raw = readAll(tmp);
            Clip c = AudioDecoder.decode(ctx, "tts.wav", raw, true);
            c = new Clip(AudioDecoder.trimSilence(c.pcm, c.rate), c.rate, true);
            Log.w(TAG, "合成 " + clean.length() + " 个字，" + c.ms() + "ms");
            return c;
        } finally {
            try { if (holder[0] != null) holder[0].shutdown(); } catch (Throwable ignore) { }
            try { tmp.delete(); } catch (Throwable ignore) { }
        }
    }

    private static byte[] readAll(File f) throws Exception {
        byte[] out = new byte[(int) f.length()];
        FileInputStream in = new FileInputStream(f);
        try {
            int off = 0;
            while (off < out.length) {
                int r = in.read(out, off, out.length - off);
                if (r < 0) break;
                off += r;
            }
        } finally { in.close(); }
        return out;
    }
}
