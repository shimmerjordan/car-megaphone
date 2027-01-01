package com.cockpitlab.core.cam;

import com.cockpitlab.core.json.Json;

import java.util.List;
import java.util.Map;

/**
 * 摄像头和小窗，由平台给。车机上是安卓给普通应用的摄像头接口，仿真器里是画出来的假画面。
 * 环视那四路（q4 到 q7）的画面不从平台来，平台要显示、要重新编码时，用 Back.raw 去拿压好的，自己解。
 * 没有特别说明的，都在界面线程上调用。
 */
public interface Eyes {
    /** 三种小窗：打转向时弹在中控上、弹在仪表上、一直开着的悬浮窗；NOTE 是中控上的一条提示 */
    String CENTER = "center", CLUSTER = "cluster", FLOAT = "float", NOTE = "note";
    /** 小窗里放什么：一路摄像头、小仪表、一句话 */
    String CAM = "cam", GAUGE = "gauge", TEXT = "text";

    final class Cam {
        public final String id, name;
        public final int w, h;
        public Cam(String id, String name, int w, int h) { this.id = id; this.name = name; this.w = w; this.h = h; }
    }

    /** 一路画面怎么摆：先拉直（只有环视能），再转、再翻，再从里面取一块放大 */
    final class Look {
        /** 原样；平视：朝那个镜头的正前方看，拉直；后视：左右两路朝车后看，像后视镜一样是反的 */
        public static final String RAW = "raw", FLAT = "flat", BACK = "back";
        public static final Look PLAIN = new Look(0, false, 1, 0, 0);
        public final String view;
        /** 顺时针转多少度，只有 0、90、180、270 */
        public final int turn;
        /** 左右翻过来，像照镜子 */
        public final boolean flip;
        /** 放大几倍，和取景中心往哪边挪，-1 到 1 是能挪的全部范围 */
        public final float zoom, x, y;

        public Look(int turn, boolean flip, float zoom, float x, float y) { this(RAW, turn, flip, zoom, x, y); }

        public Look(String view, int turn, boolean flip, float zoom, float x, float y) {
            this.view = FLAT.equals(view) ? FLAT : BACK.equals(view) ? BACK : RAW;
            this.turn = ((turn / 90 % 4) + 4) % 4 * 90;
            this.flip = flip;
            this.zoom = in(zoom, 1, 4);
            this.x = in(x, -1, 1);
            this.y = in(y, -1, 1);
        }

        private static float in(float v, float a, float b) { return Float.isNaN(v) ? Math.max(a, 0) : Math.max(a, Math.min(b, v)); }

        public static Look of(Map<String, Object> m) {
            return new Look(Json.str(m, "view", RAW), (int) Json.num(m, "turn", 0), Json.bool(m, "flip", false), (float) Json.num(m, "zoom", 1), (float) Json.num(m, "x", 0), (float) Json.num(m, "y", 0));
        }

        public Look with(String v) { return new Look(v, turn, flip, zoom, x, y); }

        public Map<String, Object> map() { return Json.map("view", view, "turn", turn, "flip", flip, "zoom", r(zoom), "x", r(x), "y", r(y)); }

        private static double r(float v) { return Math.round(v * 100) / 100.0; }

        public boolean lies() { return turn == 90 || turn == 270; }

        /** 原来什么样就什么样，什么也没调过 */
        public boolean plain() { return equals(PLAIN); }

        /** 摆好以后，四个角各取原图的哪一点。顺序：左上、右上、左下、右下；原图左上角是 0,0 */
        public float[] corners() { return corners(1); }

        /** 要放进去的框比画面宽多少倍。不是 1 就把多出来的裁掉，不压扁 */
        public float[] corners(float wider) {
            float[] r = new float[8];
            float hu = 0.5f / zoom * Math.min(1, wider), hv = 0.5f / zoom / Math.max(1, wider), ru = 0.5f - hu, rv = 0.5f - hv;
            for (int i = 0; i < 4; i++) {
                float u = 0.5f + x * ru + ((i & 1) == 0 ? -hu : hu), v = 0.5f + y * rv + (i < 2 ? -hv : hv);
                if (flip) u = 1 - u;
                // 画面顺时针转了 turn 度，要取原图上的点就反着转回去
                r[i * 2] = turn == 0 ? u : turn == 90 ? v : turn == 180 ? 1 - u : 1 - v;
                r[i * 2 + 1] = turn == 0 ? v : turn == 90 ? 1 - u : turn == 180 ? 1 - v : u;
            }
            return r;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Look)) return false;
            Look l = (Look) o;
            return view.equals(l.view) && turn == l.turn && flip == l.flip && zoom == l.zoom && x == l.x && y == l.y;
        }

        @Override public int hashCode() { return view.hashCode() + turn + (flip ? 1 : 0) + Float.floatToIntBits(zoom) * 31 + Float.floatToIntBits(x) * 7 + Float.floatToIntBits(y); }
    }

    /** 一个小窗。x、y、w、h 是像素，从那块屏能用的部分的左上角算 */
    final class Pane {
        public final String where, what, cam, title;
        public final Look look;
        public final int display, x, y, w, h;

        public Pane(String where, String what, String cam, String title, Look look, int display, int x, int y, int w, int h) {
            this.where = where;
            this.what = what;
            this.cam = cam;
            this.title = title;
            this.look = look;
            this.display = display;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        /** 只是挪了地方。挪地方不用重开 */
        public boolean same(Pane p) { return p != null && what.equals(p.what) && cam.equals(p.cam) && title.equals(p.title) && look.equals(p.look) && display == p.display && w == p.w && h == p.h; }
    }

    interface Sink {
        /** 一段画面。kind：C 解码要用的参数，K 完整的一帧，P 只有变化的一帧，J 一张 JPEG。us 是微秒时刻。任何线程 */
        void frame(char kind, byte[] data, long us);
        /** 不会再有画面了 */
        void end(String why);
    }

    interface Watch {
        /** 马上给一张完整的 */
        void fresh();
        void close();
    }

    /** 小窗那边发生的事，在界面线程上回来 */
    interface Back {
        void moved(String where, int x, int y);
        /** 被人关掉了 */
        void closed(String where);
        /** 开着开着出了问题，已经收掉 */
        void failed(String where, String why);
        /** 小窗、网页画面里的一块出了第一张画面。任何线程 */
        void shown(String where);
        /** 摄像头真的出画面了，或者出了问题。why 为 null 是出画面了。任何线程 */
        void cam(String id, String why);
        /** 环视的一路，压好的 H.264，种类和 Sink 的一样。不是环视的返回 null。任何线程 */
        Watch raw(String id, Sink to);
        /** 环视这一路要拉直时，画面上 (n+1)×(m+1) 个点各取原图哪里，每点三个数：x、y、留多少。原样就能用的返回 null。wider 见 Look.corners */
        float[] mesh(String id, Look look, float wider, int n, int m);
    }

    void back(Back b);

    /** 现在能打开的摄像头，任何线程 */
    List<Cam> list();

    /** 用不了的原因，能用返回 null。任何线程 */
    String trouble();

    /** 请车上的人允许使用摄像头。返回给用户看的话，已经在问了返回 null */
    String ask();

    /** 看一路，任何线程。w 是想要的宽度；plain 是只要一张张的 JPEG，慢一些也行 */
    Watch watch(String cam, Look look, int w, boolean plain, Sink to) throws Exception;

    /** 环视的这一路马上就要在屏上看，先把解码开起来。一会儿没用上就自己收。任何线程 */
    void soon(String cam);

    /** 中控屏上小窗能用的大小 */
    int[] room();

    /** 开不了中控上的小窗的原因，不缺返回 null。open 为真时顺便打开对应的设置页 */
    String missing(boolean open);

    /** 开一个小窗，已经开着就换成新的样子。where 是 Cams.spot 给的，就画进网页画面里的那一块 */
    void pane(Pane p) throws Exception;

    void shut(String where);

    /** 告诉一个小窗、网页画面里的一块，为什么没有画面；好了是空的 */
    void told(String where, String text);

    /** 车机网口的计数：/proc/net 下面的 dev、snmp。环视没有画面时，看包到没到这边。读不到是空的。任何线程 */
    default String net(String name) { return AroundClue.proc(name); }
}
