package com.car.talk;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.car.talk.link.Log;
import com.car.talk.link.Own;

import org.json.JSONArray;

import java.util.Objects;

/**
 * 悬浮球，同时是场景音的后台服务。
 *
 * 球的颜色只表达一件事：现在车外有没有声音。
 *   深色 + 白话筒：没在响
 *   橙色话筒：正在接通车外（已经在录，第一句不会丢）
 *   整个橙色：车外正在响；是音效时图标变成方块，点一下就停
 *   整个白色：在录音，不会传到车外
 * 外圈随麦克风音量变大，说话时能看到「它听到我了」。
 *
 * 按住 = 喊话（录音试听模式下是录音，松手后弹出「听一遍 / 播给车外 / 不要了」）；
 * 点一下 = 打开界面或开麦，可选；双击 = 放指定的一段声音，可选。
 *
 * 三种样子：单个球；球的上下各带一句；卡片（球旁边四句）。句子就是首页最前面的几句，点一下就播。
 * 三种都画在同一个窗口里，拖哪里都能挪。
 *
 * 打开了仪表盘，球就一直在：除了喊话的界面自己在前面的时候，哪里都看得到它。
 * 座舱在前面时，它停在页面给它留的那一块里，不挡别的；拖走了就听用户的，放回左边那一列又归位。
 */
public class FloatBallService extends Service {

    private static final String TAG = "FloatBall";
    /** 球真的在屏幕上 */
    static volatile boolean running = false;
    private static volatile FloatBallService instance;

    static final int ORANGE = 0xFFFF6A13;
    private static final int DARK = 0xFF16191D, CELL = 0xFF2B3036, LINE = 0xFF4A515B, WHITE = 0xFFF2F3F5, INK = 0xFF14100C, YELLOW = 0xFFFFC53D;

    /** 按住多久算「按住说话」 */
    private static final long HOLD_MS = 240, DOUBLE_MS = 280;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;
    private WindowManager wm;
    private Orb orb;
    private Touch touch;
    private WindowManager.LayoutParams lp;
    private View panel;
    /** 设置里选的大小；喊话键画出来的直径，停在座舱里时要小一点；窗口的宽和高（外圈要留地方）；喊话键的圆心在窗口里的位置；外圈最多多宽 */
    private int size = 200, disc = 200, winW = 248, winH = 248;
    private float cx, cy, ring;
    /** 三种样子：one 单个球 / duo 带两句 / card 卡片 */
    private String form = "one";
    private float idleAlpha = 1;
    /** 座舱在前面时，左边那一列标签有多宽，不压着它；-1 = 座舱不在前面 */
    private int edge = -1;
    /** 座舱里给球留的一块；球正停在里面的话 dock 就是它，这时只有喊话键，整块都能按 */
    private Rect bay, dock;
    /** 悬浮窗的坐标从屏幕的哪里算起（让开系统的栏），什么时候放上去的。见 origin() */
    private int ox, oy;
    private long placed;
    /** 旁边的句子和它们的位置 */
    private final RectF[] spots = new RectF[4];
    private final String[] refs = new String[4], names = new String[4];
    private int words = 0;

    /** 服务在不在跑（悬浮球不一定显示着） */
    static boolean alive() { return instance != null; }
    static boolean canDraw(Context c) { return Settings.canDrawOverlays(c); }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        sp = getSharedPreferences("cartalk", MODE_PRIVATE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        goForeground();
        registerReceiver(wake, new IntentFilter(Intent.ACTION_SCREEN_ON));
        registerReceiver(play, new IntentFilter("com.car.talk.PLAY"));
    }

    /** 自动化软件发来的「放一段」：name = 声音的名字，scene = 场景的编号。设置里没打开就不理 */
    private final BroadcastReceiver play = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (!sp.getBoolean("ext_play", false)) return;
            String n = i.getStringExtra("name"), s = i.getStringExtra("scene");
            if (n != null && n.length() > 0 && n.length() < 60) TalkHost.get(c).playNamed(n);
            if (s != null) Scenes.get(c).poke(s);
        }
    };

    /** 车机睡过一觉，和车外的连接多半断了：一亮屏就重新接好 */
    private final BroadcastReceiver wake = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { TalkHost.get(c).standby(); }
    };

    /** @param intent boot = 开机拉起的：没开「开机显示悬浮球」就只跑场景音 */
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        if (Rescue.away(this)) { stopForeground(true); stopSelf(startId); return START_NOT_STICKY; }
        if (intent != null && STOP_ROAR.equals(intent.getAction()) && Howl.playing()) {
            Howl.get(this).emergency();
            goForeground();
            redraw();
        }
        boolean boot = intent != null && intent.getBooleanExtra("boot", false);
        boolean deck = CockpitLink.get(this).on(), ball = wanted() && (!boot || deck || sp.getBoolean("autostart", false));
        boolean scenes = Scenes.get(this).anyOn();
        if (scenes) Scenes.get(this).start();
        boolean phone = PhoneLink.wanted(this), key = VrKeyReceiver.isEnabled(this);
        PhoneLink.get(this).sync();
        /* 刚开机时桌面还没铺好，立刻加悬浮窗偶尔会失败；场景音不等它 */
        if (ball && orb == null && canDraw(this)) {
            if (boot) ui.postDelayed(new Runnable() { @Override public void run() { if (orb == null && wanted()) addBall(); } }, 1500);
            else addBall();
        }
        if (!wanted()) removeBall();
        /* 带上编号：后面又有人来叫的话就停不掉。不带的话，它还没亮出通知就被停了，系统会说软件「已停止运行」 */
        if (!ball && !deck && !scenes && !phone && !key && !Howl.playing()) { stopForeground(true); stopSelf(startId); }
        else TalkHost.get(this).standby();
        return START_STICKY;
    }

    private boolean wanted() { return sp.getBoolean("ball", true); }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        unregisterReceiver(wake);
        unregisterReceiver(play);
        ui.removeCallbacksAndMessages(null);
        removeBall();
        super.onDestroy();
    }

    /** 不登记前台服务的话，界面关掉几分钟后系统会把它停掉，锁车就不响了 */
    private void goForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel("cartalk_ball", "后台运行", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        boolean roar = Howl.playing();
        Notification.Builder notice = new Notification.Builder(this, "cartalk_ball")
                .setSmallIcon(Own.icon(this))
                .setContentTitle(roar ? "鸣野 · 声浪正在播放" : "鸣野正在运行")
                .setContentText(roar ? "点「停止声浪」可立即关闭" : "悬浮球、场景音、手机连接、方向盘按键、仪表盘需要后台运行")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, BoardActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .setOnlyAlertOnce(true).setOngoing(true);
        if (roar) notice.addAction(0, "停止声浪", PendingIntent.getService(this, 1,
                new Intent(this, FloatBallService.class).setAction(STOP_ROAR), PendingIntent.FLAG_IMMUTABLE));
        startForeground(20261129, notice.build());
    }

    // ---------------------------------------------------------------- 球

    /** 大小按屏幕短边算：1080 高的车机上喊话键是 160 / 200 / 250 像素，约 21 / 27 / 33 毫米 */
    private void measure() {
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        String t = sp.getString("ball_sz", "m");
        size = disc = Math.round(Math.min(m.widthPixels, m.heightPixels) * ("s".equals(t) ? 0.148f : "l".equals(t) ? 0.231f : 0.185f));
        idleAlpha = Math.max(3, Math.min(10, sp.getInt("ball_op", 10))) / 10f;
        form = sp.getString("ball_form", "one");
        words = dock != null ? 0 : "duo".equals(form) ? 2 : "card".equals(form) ? 4 : 0;
        try {
            JSONArray q = TalkHost.get(this).quick();
            words = Math.min(words, q.length());
            for (int i = 0; i < words; i++) {
                refs[i] = q.getJSONObject(i).getString("ref");
                names[i] = q.getJSONObject(i).getString("name");
            }
        } catch (Exception e) { words = 0; }

        if (dock != null) {
            winW = dock.width();
            winH = dock.height();
            int most = Math.min(winW, winH);
            disc = Math.min(size, Math.round(most * 0.88f));
            ring = Math.min(disc * 0.12f, (most - disc) / 2f);
            cx = winW / 2f;
            cy = winH / 2f;
            return;
        }
        float R = disc / 2f;
        ring = disc * 0.12f;
        cx = cy = R + ring;
        winW = winH = Math.round(disc + ring * 2);
        if (words == 0) return;
        if ("duo".equals(form)) {              // 上下各一个小球，都贴着屏幕边那一侧排开
            float r = disc * 0.36f, gap = disc * 0.05f;
            cy = r * 2 + gap + R;
            spots[0] = new RectF(cx - r, 0, cx + r, r * 2);
            spots[1] = new RectF(cx - r, cy + R + gap, cx + r, cy + R + gap + r * 2);
            winH = Math.round(cy + R + gap + r * 2);
        } else {                               // 左边喊话键，右边两行两列
            float w = disc * 0.92f, h = disc * 0.46f, gap = disc * 0.07f;
            float x = cx + R + ring, y = cy - gap / 2 - h;
            for (int i = 0; i < 4; i++) spots[i] = new RectF(x + i % 2 * (w + gap), y + i / 2 * (h + gap), x + i % 2 * (w + gap) + w, y + i / 2 * (h + gap) + h);
            winW = Math.round(spots[1].right + ring);
        }
    }

    private int screenW() { return getResources().getDisplayMetrics().widthPixels; }
    private int screenH() { return getResources().getDisplayMetrics().heightPixels; }

    private static WindowManager.LayoutParams overlay(int w, int h) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        return p;
    }

    private void addBall() {
        Orb o = new Orb(this);
        Touch t = new Touch();
        o.setOnTouchListener(t);
        lp = overlay(0, 0);
        guess();
        stand();
        placed = SystemClock.uptimeMillis();
        try {
            wm.addView(o, lp);
        } catch (Exception e) {
            Log.w(TAG, "悬浮球加不上: " + e);
            return;
        }
        orb = o;
        touch = t;
        running = true;
        o.setVisibility(BoardActivity.talking() ? View.GONE : View.VISIBLE);
        redraw();
        Log.w(TAG, "悬浮球已显示，直径 " + disc + "px");
    }

    private void removeBall() {
        running = false;
        if (touch != null) touch.gone();
        touch = null;
        ui.removeCallbacks(tick);
        closePanel();
        pop.run();
        if (orb != null) try { wm.removeView(orb); } catch (Exception ignore) { }
        orb = null;
    }

    private SharedPreferences pos() { return getSharedPreferences("cartalk_ball_pos", MODE_PRIVATE); }

    /** 该有多大、站在哪里：上次拖到哪里就还在哪里。座舱里没拖过的，停在给它留的那一块 */
    private void stand() {
        SharedPreferences pos = pos();
        boolean known = pos.getInt("screen_w", 0) == screenW() && pos.getInt("screen_h", 0) == screenH(), deck = (edge = BoardActivity.edge()) >= 0;
        String k = deck ? "own_" : "";
        bay = BoardActivity.bay();
        dock = known && pos.contains(k + "x") ? null : bay;
        measure();
        lp.width = winW;
        lp.height = winH;
        if (dock != null) {
            lp.x = dock.left - ox;
            lp.y = dock.top - oy;
            return;
        }
        /* 头一次放左边，离主驾的手最近；座舱左边是标签，没有给它留地方就先放右下 */
        int x = deck ? screenW() : 0, y = deck ? screenH() : (screenH() - winH) / 2;
        lp.x = known ? pos.getInt(k + "x", x) : x;
        lp.y = known ? pos.getInt(k + "y", y) : y;
        clampToEdge();
    }

    private void clampToEdge() {
        /* 喊话键离屏幕边 12 像素，外圈可以伸出去，小叉不行，大号的要再让一点；卡片有底板，整块离边 12 像素 */
        boolean card = "card".equals(form) && words > 0;
        int side = card ? 12 : Math.round(Math.max(12, disc / 2f * (SHUT_AT + SHUT_R - 1) + 2) - (winW - disc) / 2f), end = card || words > 0 ? 12 : side;
        lp.x = lp.x + winW / 2 > screenW() / 2 ? screenW() - winW - side : Math.max(0, edge) + side;
        lp.y = Math.max(end, Math.min(lp.y, screenH() - oy - winH - end));
    }

    private void place() {
        placed = SystemClock.uptimeMillis();
        try { wm.updateViewLayout(orb, lp); } catch (Exception ignore) { }
    }

    /** 座舱的页面让开了系统的栏，悬浮窗也一样：先当它们从同一个地方算起，一上来就放得对。不是的话 origin() 量得出来 */
    private void guess() {
        if (BoardActivity.bay() == null) return;
        ox = BoardActivity.corner()[0];
        oy = BoardActivity.corner()[1];
    }

    /**
     * 悬浮窗的坐标从哪里算起，系统不说，放上去以后看它真正停在屏幕的哪里才知道。系统的栏收起、出来时会变：变了就重新放。
     * 刚放好的半秒里不量：栏还在收，页面已经铺满了，悬浮窗的起点要再过一会儿才挪，这时量到的是旧的，会让球多跳一下
     */
    private void origin() {
        if (touch.down || SystemClock.uptimeMillis() - placed < 500) return;
        int[] at = new int[2];
        orb.getLocationOnScreen(at);
        int x = at[0] - lp.x, y = at[1] - lp.y;
        if (x == ox && y == oy) return;
        ox = x;
        oy = y;
        stand();
        place();
    }

    /** 照新的大小换窗口，喊话键的高度不动，还贴着原来那一边 */
    private void resize() {
        float y = lp.y + cy;
        boolean right = lp.x + winW / 2 > screenW() / 2;
        measure();
        lp.width = winW;
        lp.height = winH;
        lp.x = right ? screenW() : 0;
        lp.y = Math.round(y - cy);
        clampToEdge();
    }

    /** 大小、样子、句子改了就地换 */
    static void restyle() {
        final FloatBallService s = instance;
        if (s != null) s.ui.post(new Runnable() {
            @Override public void run() {
                if (s.orb == null) return;
                if (s.dock != null) s.stand(); else s.resize();
                s.place();
                s.orb.setAlpha(s.idleAlpha);
                s.orb.invalidate();
            }
        });
    }

    /** 喊话的界面开着时球收起来，退到后台、换到座舱再出现 */
    static void follow() {
        final FloatBallService s = instance;
        if (s != null) s.ui.post(new Runnable() {
            @Override public void run() {
                if (s.orb == null) return;
                boolean show = !BoardActivity.talking();
                if (show && (s.edge != BoardActivity.edge() || !Objects.equals(s.bay, BoardActivity.bay()))) {
                    s.guess();
                    s.stand();
                    s.place();
                }
                if (!show && s.touch != null) s.touch.gone();
                s.orb.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) s.redraw(); else s.closePanel();
            }
        });
    }

    // ---------------------------------------------------------------- 状态与绘制

    private static final int SHUT = -3, NONE = -2, MIC = -1;
    private static final int IDLE = 0, WAIT = 1, TALK = 2, SOUND = 3, REC = 4, ROAR = 5;
    private static final String STOP_ROAR = "com.car.talk.STOP_ROAR";

    private int state() {
        if (RecShout.get(this).state() == RecShout.RECORDING) return REC;
        BallTalk t = BallTalk.CURRENT;
        /* 松手播出时还在录，车外没有声音，和录音一样是白的 */
        if (BallTalk.isLive() && t != null) return t.deferred() ? REC : t.isStarted() ? TALK : WAIT;
        if (Howl.playing()) return ROAR;
        if (Morph.busy()) return WAIT;          // 松手了，正在变声
        return ExtPlayer.get().busy() || Scenes.get(this).speaking().length() > 0 ? SOUND : IDLE;          // 车里的提醒也能点一下停
    }

    /** 正在放的是旁边的第几句；不是就返回 -1 */
    private int playing() {
        ExtPlayer.Job j = ExtPlayer.get().current();
        for (int i = 0; j != null && i < words; i++) if (refs[i].equals(j.id)) return i;
        return -1;
    }

    private final Runnable tick = new Runnable() {
        private String shown = "";
        @Override public void run() {
            if (orb == null || orb.getVisibility() != View.VISIBLE) return;
            origin();
            int s = state();
            MusicEngine m = MusicEngine.peek();
            String now = s + "|" + (m != null && m.claims());
            boolean moving = s != IDLE && s != ROAR;
            if (!now.equals(shown)) orb.setContentDescription(s == ROAR ? "停止声浪" : "鸣野悬浮球");
            if (moving || !now.equals(shown)) {
                orb.setAlpha(s == IDLE ? idleAlpha : 1);
                orb.invalidate();
            }
            shown = now;
            ui.postDelayed(this, moving ? 33 : 250);
        }
    };

    /** 马上重画一次，不等下一次轮询 */
    private void redraw() {
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    private final class Orb extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF r = new RectF();
        private float level;
        /** 手指按着哪里：MIC 喊话键，SHUT 右上角的小叉，0~3 旁边的句子，NONE 没按 */
        int pressed = NONE;

        Orb(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            setContentDescription("鸣野悬浮球");
        }

        @Override protected void onDraw(Canvas c) {
            float R = disc / 2f;
            int s = state(), on = s == SOUND ? playing() : -1;
            boolean card = "card".equals(form) && words > 0;
            if (card) {
                r.set(1.5f, 1.5f, getWidth() - 1.5f, getHeight() - 1.5f);
                fill.setColor(DARK);
                c.drawRoundRect(r, disc * 0.2f, disc * 0.2f, fill);
                line.setColor(LINE);
                line.setStrokeWidth(3);
                c.drawRoundRect(r, disc * 0.2f, disc * 0.2f, line);
            }
            for (int i = 0; i < words; i++) word(c, spots[i], names[i], card, i == on, i == pressed);

            /* 上得快下得慢，外圈才不会一闪一闪 */
            float lv = s == IDLE || s == SOUND || s == ROAR ? 0 : LiveMeter.level();
            level = lv > level ? lv : level * 0.8f;
            if (level > 0.03f) {
                fill.setColor(s == REC ? 0x80FFFFFF : 0x80FF6A13);
                c.drawCircle(cx, cy, R + ring * level, fill);
            }
            float k = pressed == MIC ? 0.94f : 1;
            c.save();
            c.scale(k, k, cx, cy);
            Bitmap pic = s == IDLE || s == SOUND && on >= 0 ? BallPic.get(FloatBallService.this) : null;
            boolean loud = s == TALK || s == SOUND && on < 0;
            fill.setColor(s == ROAR ? 0xFFBC2636 : loud ? ORANGE : s == REC ? WHITE : card ? CELL : DARK);
            c.drawCircle(cx, cy, R, fill);
            if (pic != null) {
                r.set(cx - R, cy - R, cx + R, cy + R);
                c.drawBitmap(pic, null, r, smooth);
            }
            if (s == IDLE || s == WAIT || on >= 0) {
                MusicEngine m = MusicEngine.peek();
                boolean song = m != null && m.claims();
                float w = s == WAIT || song ? R * 0.07f : 3;
                line.setColor(s == WAIT || song ? ORANGE : LINE);
                line.setStrokeWidth(w);
                c.drawCircle(cx, cy, R - w / 2, line);
            }
            int ink = loud || s == REC ? INK : s == WAIT ? ORANGE : WHITE;
            if (s == ROAR) {
                fill.setColor(WHITE);
                r.set(cx - R * .23f, cy - R * .56f, cx + R * .23f, cy - R * .10f);
                c.drawRoundRect(r, R * .06f, R * .06f, fill);
                text.setColor(WHITE);
                text.setTextSize(R * .41f);
                c.drawText("停声浪", cx, cy + R * .48f, text);
            } else if (loud && s == SOUND) {
                fill.setColor(ink);
                r.set(cx - R * 0.3f, cy - R * 0.3f, cx + R * 0.3f, cy + R * 0.3f);
                c.drawRoundRect(r, R * 0.07f, R * 0.07f, fill);
            } else if (pic == null) {
                mic(c, cx, cy, R * 1.02f, ink);
            }
            c.restore();
            if (closable()) shut(c, R);
        }

        /** 右上角的小叉 */
        private void shut(Canvas c, float R) {
            float q = R * SHUT_R * (pressed == SHUT ? 0.9f : 1), x = cx + R * SHUT_AT, y = cy - R * SHUT_AT, a = q * 0.36f;
            fill.setColor(pressed == SHUT ? LINE : DARK);
            c.drawCircle(x, y, q, fill);
            line.setColor(LINE);
            line.setStrokeWidth(3);
            c.drawCircle(x, y, q - 1.5f, line);
            line.setColor(WHITE);
            line.setStrokeWidth(q * 0.17f);
            c.drawLine(x - a, y - a, x + a, y + a, line);
            c.drawLine(x - a, y + a, x + a, y - a, line);
        }

        /** 旁边的一句。小球里放不下长的，四个字以上分两行 */
        private void word(Canvas c, RectF b, String n, boolean card, boolean on, boolean down) {
            fill.setColor(on ? ORANGE : down ? LINE : card ? CELL : DARK);
            float rad = card ? disc * 0.08f : b.width() / 2;
            c.drawRoundRect(b, rad, rad, fill);
            if (!card) {
                line.setColor(LINE);
                line.setStrokeWidth(3);
                r.set(b.left + 1.5f, b.top + 1.5f, b.right - 1.5f, b.bottom - 1.5f);
                c.drawRoundRect(r, rad, rad, line);
            }
            text.setColor(on ? INK : WHITE);
            boolean two = !card && n.length() > 3;
            float px = card ? disc * 0.17f : b.width() * 0.23f;
            text.setTextSize(px);
            float wide = b.width() - disc * 0.06f;
            String a = two ? n.substring(0, (n.length() + 1) / 2) : n;
            if (text.measureText(a) > wide) text.setTextSize(Math.max(px * 0.6f, px * wide / text.measureText(a)));
            while (text.measureText(a) > wide && a.length() > 1) a = a.substring(0, a.length() - 1);
            Paint.FontMetrics f = text.getFontMetrics();
            float mid = b.centerY() - (f.ascent + f.descent) / 2, row = text.getTextSize() * 0.6f;
            if (two) {
                String z = n.substring((n.length() + 1) / 2);
                while (text.measureText(z) > wide && z.length() > 1) z = z.substring(0, z.length() - 1);
                c.drawText(a, b.centerX(), mid - row, text);
                c.drawText(z, b.centerX(), mid + row, text);
            } else c.drawText(a, b.centerX(), mid, text);
        }

        private void mic(Canvas c, float cx, float cy, float u, int color) {
            fill.setColor(color);
            line.setColor(color);
            line.setStrokeWidth(u * 0.09f);
            r.set(cx - u * 0.17f, cy - u * 0.52f, cx + u * 0.17f, cy + u * 0.1f);
            c.drawRoundRect(r, u * 0.17f, u * 0.17f, fill);
            r.set(cx - u * 0.32f, cy - u * 0.38f, cx + u * 0.32f, cy + u * 0.26f);
            c.drawArc(r, 8, 164, false, line);
            c.drawLine(cx, cy + u * 0.26f, cx, cy + u * 0.46f, line);
            c.drawLine(cx - u * 0.17f, cy + u * 0.48f, cx + u * 0.17f, cy + u * 0.48f, line);
        }
    }

    // ---------------------------------------------------------------- 小叉

    /** 小叉的圆心离喊话键的圆心多远（横竖一样）、有多大，都是喊话键半径的几倍。一半压在球上，不超出给外圈留的地方 */
    private static final float SHUT_AT = 0.8f, SHUT_R = 0.34f;

    /** 闲着、没停在座舱那一格里才有小叉：响着的时候整个球都是停止 */
    private boolean closable() { return dock == null && state() == IDLE; }

    /** 开车时容易点错，先问一句，顺便说清楚以后在哪里打开。再点一下小叉就不问了 */
    private void crossed() {
        boolean asking = panel != null;
        closePanel();
        pop.run();
        if (asking) return;
        board("关掉悬浮球？\n要再打开：设置 → 悬浮球与按键", new String[]{"关掉", "不关"}, WHITE, 0, new Picked() {
            @Override public void on(int which) {
                closePanel();
                if (which != 0) return;
                Log.did("悬浮球", "点小叉关掉了");
                sp.edit().putBoolean("ball", false).apply();
                removeBall();
                TalkHost.get(FloatBallService.this).applyBall();
            }
        });
        ui.postDelayed(hidePanel, 8000);
    }

    // ---------------------------------------------------------------- 手势

    private final class Touch implements View.OnTouchListener {
        private float downX, downY;
        private int startX, startY;
        private boolean moved, held, stopRoar;
        /** 手指还在上面 */
        boolean down;
        private long lastTap;

        private final Runnable hold = new Runnable() {
            @Override public void run() {
                held = true;
                orb.pressed = MIC;          // 按住小叉那里也是喊话
                beginHold();
                redraw();
            }
        };
        private final Runnable tap = new Runnable() { @Override public void run() { onTap(); redraw(); } };

        /** 球收起来了，手指按着的那一下不会再有松手：按松手算 */
        void gone() {
            ui.removeCallbacks(hold);
            ui.removeCallbacks(tap);
            orb.pressed = NONE;
            if (held) endHold();
            held = down = false;
            moved = true;           // 万一松手还是来了，别再当成点了一下
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            if (v != orb) return true;          // 球刚收掉，系统还可能送来最后一下
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    moved = held = false;
                    down = true;
                    orb.pressed = hit(e.getX(), e.getY());
                    stopRoar = orb.pressed == MIC && state() == ROAR;
                    orb.invalidate();
                    if (stopRoar) {
                        ui.removeCallbacks(tap);
                        lastTap = 0;
                        return true;
                    }
                    /* 车外正在响时按住：松手播出可以接着说下一句，别的方式松手就停 */
                    if ((orb.pressed == MIC || orb.pressed == SHUT) && (state() == IDLE || state() == WAIT && Morph.busy() || state() == SOUND && !(ExtPlayer.get().busy() && TalkHost.get(FloatBallService.this).recMode()))) ui.postDelayed(hold, HOLD_MS);
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    if (held) return true;
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!moved && Math.max(Math.abs(dx), Math.abs(dy)) > disc / 9f) {
                        moved = true;
                        ui.removeCallbacks(hold);
                        orb.pressed = NONE;
                        orb.invalidate();
                    }
                    if (moved) {
                        lp.x = startX + (int) dx;
                        lp.y = startY + (int) dy;
                        place();
                    }
                    return true;
                }

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    down = false;
                    ui.removeCallbacks(hold);
                    int on = orb.pressed;
                    orb.pressed = NONE;
                    orb.invalidate();
                    if (held) endHold();
                    else if (moved) dropped();
                    else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        if (stopRoar) {
                            if (Howl.playing()) Howl.get(FloatBallService.this).emergency();
                            Log.did("悬浮球", "紧急关闭声浪");
                            redraw();
                        } else if (on == SHUT) crossed();
                        else if (on == MIC) tapped();
                        else if (on >= 0) { Log.did("悬浮球", "点第 " + (on + 1) + " 句"); TalkHost.get(FloatBallService.this).tap(refs[on]); redraw(); }
                    }
                    return true;

                default:
                    return false;
            }
        }

        private int hit(float x, float y) {
            float R = disc / 2f;
            if (closable() && Math.hypot(x - cx - R * SHUT_AT, y - cy + R * SHUT_AT) <= R * SHUT_R * 1.15f) return SHUT;
            if (Math.hypot(x - cx, y - cy) <= disc / 2f + disc * 0.06f) return MIC;
            for (int i = 0; i < words; i++) if (spots[i].contains(x, y)) return i;
            return words == 0 ? MIC : NONE;
        }

        private void tapped() {
            boolean twice = sp.getString("ball_dbl", "").length() > 0 && state() == IDLE;
            if (!twice) { tap.run(); return; }
            long now = System.currentTimeMillis();
            ui.removeCallbacks(tap);
            if (now - lastTap < DOUBLE_MS) {
                lastTap = 0;
                Log.did("悬浮球", "点两下");
                TalkHost.get(FloatBallService.this).playQuick();
            } else {
                lastTap = now;
                ui.postDelayed(tap, DOUBLE_MS);
            }
        }

        private void dropped() {
            float x = lp.x + cx, y = lp.y + cy;
            if (bay != null && (x < edge || Math.hypot(x + ox - bay.exactCenterX(), y + oy - bay.exactCenterY()) < size)) {          // 放回左边那一列、放在原处附近：归位
                pos().edit().remove("own_x").remove("own_y").apply();
                stand();
            } else {
                if (dock != null) { dock = null; resize(); } else clampToEdge();
                String k = edge >= 0 ? "own_" : "";
                pos().edit().putInt(k + "x", lp.x).putInt(k + "y", lp.y).putInt("screen_w", screenW()).putInt("screen_h", screenH()).apply();
            }
            place();
            orb.invalidate();
        }
    }

    private void onTap() {
        int s = state();
        boolean turning = s == WAIT && !BallTalk.isLive();
        Log.did("悬浮球", "点一下" + (turning ? "，正在变声" : s == TALK || s == WAIT ? "，正在喊话" : s == SOUND ? ExtPlayer.get().busy() ? "，车外正在响" : "，车里正在响" : s == REC ? "，正在录" : ""));
        BallTalk t = BallTalk.CURRENT;
        if (turning) { TalkHost.get(this).stopSound(); return; }
        if (BallTalk.isLive() && t != null && "phone".equals(t.src()) || s == TALK || s == WAIT) { TalkHost.get(this).stopTalk(); return; }
        if (s == ROAR) { Howl.get(this).emergency(); return; }
        if (s == SOUND) { TalkHost.get(this).stopSound(); return; }
        if (s == REC) { endHold(); return; }
        TalkHost h = TalkHost.get(this);
        if ("talk".equals(sp.getString("ball_tap", "open"))) {
            if (h.recMode()) beginHold(); else h.talk(BallTalk.LATCH, "ball");
        } else {
            startActivity(BoardActivity.home(this));
        }
    }

    private void beginHold() {
        Log.did("悬浮球", "按住");
        closePanel();
        TalkHost h = TalkHost.get(this);
        if (!h.recMode()) { h.talk(BallTalk.HOLD, "ball"); return; }
        try { h.record(); }
        catch (Exception e) { h.notice(e.getMessage()); }
    }

    private void endHold() {
        Log.did("悬浮球", "松手");
        BallTalk.endCurrent();
        final RecShout r = RecShout.get(this);
        if (r.state() != RecShout.RECORDING) return;
        new Thread(new Runnable() {
            @Override public void run() {
                r.stop();                 // 等降噪处理完
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (r.state() == RecShout.READY) openPanel();
                        else TalkHost.get(FloatBallService.this).notice(r.error());
                    }
                });
            }
        }, "ball-rec-stop").start();
    }

    // ---------------------------------------------------------------- 录好以后

    private final Runnable hidePanel = new Runnable() {
        @Override public void run() {
            if (RecShout.get(FloatBallService.this).previewing()) ui.postDelayed(this, 5000); else closePanel();
        }
    };
    /** 听的时候「听一遍」变成「停」 */
    private final Runnable paintPanel = new Runnable() {
        @Override public void run() {
            if (panel == null) return;
            hear.setText(RecShout.get(FloatBallService.this).previewing() ? "停" : "试听");
            ui.postDelayed(this, 200);
        }
    };
    private TextView hear;

    private void openPanel() {
        closePanel();
        if (orb == null || orb.getVisibility() != View.VISIBLE) return;
        final RecShout rec = RecShout.get(this);
        LinearLayout row = board(String.format(java.util.Locale.US, "已录 %.1f 秒", rec.durMs() / 1000f), new String[]{"试听", "播到车外", "取消"}, ORANGE, 1, new Picked() {
            @Override public void on(int which) {
                ui.removeCallbacks(hidePanel);
                if (which == 0) { rec.togglePreview(); ui.postDelayed(hidePanel, 30000); return; }
                closePanel();
                if (which == 1) TalkHost.get(FloatBallService.this).sendTake();
                else rec.discard();
            }
        });
        if (row == null) return;
        hear = (TextView) row.getChildAt(0);
        ui.post(paintPanel);
        ui.postDelayed(hidePanel, 30000);        // 不理它就收起来，录音留着，打开界面还能用
    }

    private interface Picked { void on(int which); }

    /** 球旁边的一块：上面是字，下面一排按钮。hot 是最显眼的那个，底色是 color。返回那一排，放不上去是 null */
    private LinearLayout board(String text, String[] names, int color, int hot, final Picked go) {
        int bw = Math.round(size * 1.05f), bh = Math.round(size * 0.68f), pad = Math.round(size * 0.12f);
        LinearLayout box = new LinearLayout(this), row = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        box.setBackground(round(0xFF1B1E22, size * 0.16f));
        TextView t = label(text, 0xFFB4BAC2, size * 0.15f);
        t.setPadding(pad / 2, 0, 0, pad);
        t.setGravity(Gravity.LEFT);
        box.addView(t);
        for (int i = 0; i < names.length; i++) {
            final int which = i;
            TextView b = label(names[i], i == hot ? INK : WHITE, size * 0.18f);
            b.setBackground(round(i == hot ? color : 0xFF2B3036, size * 0.1f));
            b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { go.on(which); } });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(bw, bh);
            if (i > 0) p.leftMargin = pad / 2;
            row.addView(b, p);
        }
        box.addView(row);
        box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        if (!beside(box, pad / 2)) return null;
        panel = box;
        return row;
    }

    private void closePanel() {
        ui.removeCallbacks(hidePanel);
        ui.removeCallbacks(paintPanel);
        if (panel == null) return;
        try { wm.removeView(panel); } catch (Exception ignore) { }
        panel = null;
        RecShout.get(this).stopPreview();
    }

    /** 放在球旁边，朝屏幕中间那一侧。调用前先量好大小 */
    private boolean beside(View v, int gap) {
        WindowManager.LayoutParams p = overlay(v.getMeasuredWidth(), v.getMeasuredHeight());
        p.x = lp.x + winW / 2 > screenW() / 2 ? lp.x - p.width - gap : lp.x + winW + gap;
        p.y = Math.max(12, Math.min(lp.y + Math.round(cy) - p.height / 2, screenH() - oy - p.height - 12));
        try { wm.addView(v, p); return true; }
        catch (Exception e) { Log.w(TAG, "加不上: " + e); return false; }
    }

    // ---------------------------------------------------------------- 提醒

    private View bubble;
    private final Runnable pop = new Runnable() {
        @Override public void run() {
            ui.removeCallbacks(this);
            if (bubble != null) try { wm.removeView(bubble); } catch (Exception ignore) { }
            bubble = null;
        }
    };

    /** 球旁边冒一个黄色的泡，带小叉，点一下就收，不点 6 秒后自己收。球没显示着就返回 false */
    static boolean bubble(final String text) {
        final FloatBallService s = instance;
        if (s == null || !running || BoardActivity.isForeground()) return false;
        s.ui.post(new Runnable() { @Override public void run() { s.blow(text); } });
        return true;
    }

    private void blow(String text) {
        pop.run();
        if (orb == null) return;
        int pad = Math.round(size * 0.14f), dot = Math.round(size * 0.3f);
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(pad, pad, Math.round(pad * 0.6f), pad);
        box.setBackground(round(YELLOW, size * 0.16f));
        TextView mark = label("!", YELLOW, dot * 0.72f), t = label(text.replaceFirst("。", "\n"), INK, size * 0.17f);
        mark.setBackground(round(INK, dot / 2f));
        mark.setIncludeFontPadding(false);
        box.addView(mark, new LinearLayout.LayoutParams(dot, dot));
        t.setGravity(Gravity.LEFT);
        t.setMaxWidth(Math.min(Math.round(size * 3.8f), screenW() - winW - dot - Math.round(size * 0.42f) - pad * 4));
        t.setPadding(pad, 0, 0, 0);
        box.addView(t);
        TextView x = label("×", INK, size * 0.34f);
        x.setIncludeFontPadding(false);
        box.addView(x, new LinearLayout.LayoutParams(Math.round(size * 0.42f), LinearLayout.LayoutParams.MATCH_PARENT));
        /* 小叉不大，开车时点不准，点在泡上哪里都算 */
        box.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { pop.run(); } });
        box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        if (!beside(box, pad / 2)) return;
        bubble = box;
        ui.postDelayed(pop, 6000);
    }

    private TextView label(String text, int color, float px) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private static GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }
}
