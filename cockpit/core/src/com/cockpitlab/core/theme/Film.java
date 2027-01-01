package com.cockpitlab.core.theme;

/** 放视频时要算的几样，和安卓无关，电脑上能测：太大的要不要压、压成多大、几帧放一帧、每一帧该在哪一刻上屏、放着放着是不是停住了。 */
public final class Film {
    /** 车机放得稳的上限。再大的导入时先压一遍 */
    private static final int MOST = 1920 * 1088, FPS = 30;
    private static final long BITS = 20000000;
    /** 压完有多少点：和整块仪表差不多，再多也看不出来 */
    private static final int ROOM = 1600 * 900;

    private Film() { }

    /** 为什么要压，给人看的。空的就是不用。不知道的给 0 */
    public static String heavy(int w, int h, double fps, long bits) {
        if (w <= 0 || h <= 0) return "";
        if (w * (long) h > MOST) return "画面 " + w + "×" + h + "，太大";
        if (fps > FPS + 1.5) return "一秒 " + Math.round(fps) + " 帧，太多";
        return bits > BITS ? "一秒 " + bits / 1000000 + " 兆位，太密" : "";
    }

    /** 压成多大：比例不变，宽高都是 16 的倍数（有的编码器只收这样的），只缩小不放大 */
    public static int[] fit(int w, int h) {
        double k = Math.min(1, Math.sqrt(ROOM / ((double) w * h)));
        return new int[]{Math.max(16, (int) (w * k + 8) / 16 * 16), Math.max(16, (int) (h * k + 8) / 16 * 16)};
    }

    /** 压的时候一秒给多少位。背景里动的不多，这么多看不出糊 */
    public static int bits(int w, int h) { return (int) Math.min(8000000, Math.max(800000, w * (long) h * FPS / 8)); }

    /** 每几帧放一帧。高过 30 帧的隔着放，间隔一样，看着还是匀的 */
    public static int every(double fps) { return fps <= 37 ? 1 : (int) Math.max(2, Math.round(fps / FPS)); }

    /**
     * 每一帧该在哪一刻上屏，都是纳秒。片子里隔多久屏上就隔多久，并且对准屏幕刷新的那一下。
     * 片子和屏幕差一点点时，不在两次刷新之间来回跳。晚得太多就不追了，从现在重新数。
     */
    public static final class Beat {
        private static final long LOST = 300000000L, AHEAD = 40000000L;
        private boolean on;
        private long zero, tick, step, last, gap;

        /** 屏幕在 at 那一刻刷新过，每隔 every 刷一次 */
        public synchronized void screen(long at, long every) { tick = at; step = every; }

        /** us 是这一帧在片子里的时刻（微秒），now 是现在 */
        public synchronized long due(long us, long now) {
            long t = us * 1000, want = zero + t;
            if (!on || now - want > LOST || want - now > 3 * LOST) {
                on = true;
                gap = 0;
                last = onto(now + AHEAD);
                zero = last - t;
                return last;
            }
            if (step <= 0) return want;
            long was = onto(last);
            // 和上回隔得一样、差得又不多，就还隔那么多
            if (gap == 0 || Math.abs(want - was - gap * step) > step * .7) gap = Math.max(1, Math.round((want - was) / (double) step));
            return last = was + gap * step;
        }

        private long onto(long t) { return step <= 0 ? t : tick + Math.round((t - tick) / (double) step) * step; }
    }

    /**
     * 盯着一段视频有没有在走，每半秒看一次。单独一层放的（alone），有的机器上可能不出画面：还没看到过画面就停住了，先怪放法，换一种再试。
     * 车机整个卡住的那一截不算，那时候谁都不动。刚开机解码器出来得慢，也不怪放法。
     */
    public static final class Eye {
        private static final long NAP = 2000, GIVE = 4000, STALL = 10000;
        /** 送了这么多帧，系统也说显示了，就算放得好好的 */
        private static final int ENOUGH = 90;
        private final boolean alone;
        private long moved, looked;
        private int sent;
        private boolean fine;

        public Eye(boolean alone, long now) { this.alone = alone; moved = looked = now; }

        /** 走了一步：知道画面多大了，或者给了画布 */
        public void step(long now) { moved = now; }

        /** 截下来看过，不是黑的 */
        public void saw() { fine = true; }

        /** 现在放不下去的话，该不该怪放法 */
        public boolean blame() { return alone && !fine; }

        /** laid 是摆上去了，given 是给了画布，sent 是送了几帧，shown 是系统说显示了几帧，only 是片子只有一帧。空的是好好的，不空是为什么不行 */
        public String look(long now, boolean laid, boolean given, int sent, int shown, boolean only) {
            moved = Math.min(now, moved + Math.max(0, now - looked - NAP));
            looked = now;
            if (sent != this.sent || only) { this.sent = sent; moved = now; }
            if (sent > ENOUGH && shown > 0) fine = true;
            long still = now - moved;
            if (blame()) {
                if (laid && !given && still > GIVE) return "系统没给画布";
                if (sent > 0 && still > GIVE) return "放了 " + sent + " 帧就停住了";
                if (sent > ENOUGH) return "送了 " + sent + " 帧，一帧都没显示";
            }
            return still <= STALL ? "" : sent == 0 ? "视频起播超时" : "视频画面停止刷新";
        }
    }
}
