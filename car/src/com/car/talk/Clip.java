package com.car.talk;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/** 一段单声道 16 位声音，带着自己的采样率。送去播放前由 Render 统一转换 */
final class Clip {
    /** 音效库、行车语统一存成这个采样率：到 48 kHz 是整 2 倍，到 8 kHz 是整 3 分之 1 */
    static final int MASTER = 24000;
    private static final AtomicInteger SEQ = new AtomicInteger();

    final byte[] pcm;
    final int rate;
    /** 是说话声：响度处理用说话那一套 */
    final boolean voice;
    /** 每段声音一个号，转换结果按它缓存 */
    final int no = SEQ.incrementAndGet();

    Clip(byte[] pcm, int rate, boolean voice) {
        this.pcm = pcm;
        this.rate = rate;
        this.voice = voice;
    }

    int ms() { return (int) (pcm.length * 500L / rate); }

    private Clip head;
    /** 只留开头 ms 毫秒的一份，本来就不长的就是自己。记着它，号不变，转换过的下一遍还用得上 */
    synchronized Clip head(int ms) {
        int n = (int) ((long) rate * ms / 1000) * 2;
        if (pcm.length <= n) return this;
        if (head == null || head.pcm.length != n) head = new Clip(Arrays.copyOf(pcm, n), rate, voice);
        return head;
    }
}
