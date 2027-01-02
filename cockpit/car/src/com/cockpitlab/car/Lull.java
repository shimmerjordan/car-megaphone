package com.cockpitlab.car;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;

import com.cockpitlab.core.cam.VideoRest;

import java.io.File;

/** 录像程序刚停、刚崩的那十几秒，先别开显卡里的解码器，为什么见 VideoRest。哪个进程、哪个线程都能问 */
public final class Lull {
    private Lull() { }

    /** 还要等多少毫秒，0 是现在就能开。front 是鸣野的主进程在问：它比座舱起得早，座舱可能还没来得及记 */
    public static long left(Context c, boolean front) {
        return VideoRest.left(new File(c.getFilesDir(), "cockpit"), AndroidPlatform.boot(c), SystemClock.elapsedRealtime(), front ? Process.getStartElapsedRealtime() : 0);
    }
}
