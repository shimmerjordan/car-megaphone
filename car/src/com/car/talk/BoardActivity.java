package com.car.talk;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Debug;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Log;
import com.car.talk.link.Own;
import com.car.talk.link.Update;
import com.cockpitlab.car.Gate;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 界面外壳：一个 WebView，显示 assets/ui 里的页面，所有功能都在 TalkHost。
 *
 * 页面走一个虚拟的 https 地址，由 TalkHost.serve() 从安装包里取文件；其它地址一律不放行，
 * 所以带原生接口的这个 WebView 不会加载任何外来内容。
 * 背景铺在 WebView 下面（见 Backdrop），WebView 自己是透明的；用户说了不用背景时，WebView 才有底色。
 * MV 的画面夹在中间（见 Stage），大屏打开时才有。再上面一层是座舱的摄像头画面（见 EyeLayer），看影像时才有。
 */
public class BoardActivity extends Activity {
    private static final String TAG = "BoardActivity";
    private static final int REQ_PERM = 1001;

    private WebView web;
    private View under, film;
    private EyeLayer eyes;
    private TalkHost host;
    private static volatile boolean foreground;
    /** 在看座舱那一边；它的页面把背景整个盖住了 */
    private static volatile boolean deck;
    /** 座舱左边那一列标签有多宽 */
    private static volatile int edge;
    /** 座舱里给悬浮球留的一块；页面的左上角在屏幕的哪里 */
    private static volatile Rect bay;
    private static volatile int[] corner = {0, 0};
    /** 界面是否在最前面 */
    static boolean isForeground() { return foreground; }
    /** 喊话的界面在最前面：上面什么按钮都有，不用悬浮球 */
    static boolean talking() { return foreground && !deck; }
    /** 座舱在最前面时，它左边那一列有多宽；不在前面是 -1 */
    static int edge() { return foreground && deck ? edge : -1; }
    /** 座舱在最前面时，悬浮球停在屏幕的哪一块；不在前面、没有留，是 null */
    static Rect bay() { return foreground && deck ? bay : null; }
    static int[] corner() { return corner; }

    /** 打开就到座舱那一边 */
    static Intent cockpit(Context c) { return new Intent(c, BoardActivity.class).putExtra("side", "cockpit").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); }
    /** 悬浮球上点一下：在看座舱就换到喊话那一边，别的时候打开界面，上次在哪边还在哪边 */
    static Intent home(Context c) {
        Intent i = new Intent(c, BoardActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        return foreground && deck ? i.putExtra("side", "talk") : i;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Rescue.back(this);
        host = TalkHost.get(this);
        store = canRead();
        askPermissions();

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);                             // 字号由页面按屏幕算，不跟系统字号再放大一次
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        WebView.setWebContentsDebuggingEnabled(true);   // 上车排障用
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(host, TalkHost.NAME);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest r) { r.deny(); }
            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                Log.w(TAG, "页面: " + m.message() + " @" + m.lineNumber());
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return host.serve(r.getUrl().toString(), r.getRequestHeaders());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
            /* 不接这一句，网页的进程一没，系统会把整个软件一起结束：正喊着的、车外响着的都断，悬浮球也没了 */
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { if (v == web) lost(d.didCrash()); return true; }
        });
        FrameLayout all = new FrameLayout(this);
        host.back.dark(host.dark());
        all.addView(under = host.back.view(this));
        all.addView(film = Stage.get().view(this, host));
        all.addView(eyes = new EyeLayer(this, host.deck));
        all.addView(web);
        applyTheme();
        setContentView(all);
        host.attach(this);
        /* 换安装包后个别车机仍会显示旧页面：清缓存，并让地址每次启动都不同 */
        web.clearCache(true);
        deck = false;                                   // 新的页面从喊话那一边开始，到了座舱它会说
        String side = getIntent().getStringExtra("side");
        web.loadUrl(Own.BASE + "ui/index.html?v=" + AppVersion.CODE + "." + android.os.Process.myPid()
                + "&dark=" + (host.dark() ? 1 : 0) + "&bg=" + (host.back.on() ? 1 : 0) + (side == null ? "" : "&side=" + Uri.encode(side)));
        AdbGuard.ensureAdbOn(this);
    }

    /** 网页的进程三分钟里没了几次 */
    private static int falls;
    private static long fellAt;
    /** 看得见，盖着系统的弹窗也算 */
    private boolean shown;

    /** 网页的进程崩了，或者内存不够被系统收走了：换一个新的。连着几次就先回到喊话，座舱的页面重得多；再不行就停下来说明白，不一直闪 */
    private void lost(boolean crash) {
        long now = SystemClock.elapsedRealtime();
        if (now - fellAt > 180000) { falls = 0; fellAt = now; }
        falls++;
        Log.w(TAG, "页面的进程" + (crash ? "崩了" : "被系统收走了") + "，第 " + falls + " 次");
        WebView w = web;
        web = null;
        w.removeCallbacks(eye);
        ((ViewGroup) w.getParent()).removeView(w);
        w.destroy();
        if (falls >= 3) { getIntent().removeExtra("side"); host.talkFirst(); }
        if (falls > 5) sorry();
        /* 没人看着就先不换，内存紧的时候省一份；onStart 再换 */
        else if (shown) recreate();
    }

    /** 网页连着打不开。别的都还在跑，说清楚，等人来点。这一页不能再靠网页 */
    private void sorry() {
        boolean dark = host.dark();
        int ink = dark ? 0xFFF2F4F6 : 0xFF15181B;
        DisplayMetrics m = getResources().getDisplayMetrics();
        float u = Math.min(m.widthPixels, m.heightPixels) / 1080f;
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setBackgroundColor(dark ? 0xFF101214 : 0xFFE9EBEE);
        l.addView(line("界面打不开", 52 * u, ink));
        l.addView(line("悬浮球、场景音、手机喊话都还能用。等车机空一点再试。", 32 * u, dark ? 0xFFA9B0B8 : 0xFF565D65));
        TextView go = line("重新打开", 36 * u, dark ? 0xFF15181B : 0xFFFFFFFF);
        GradientDrawable pad = new GradientDrawable();
        pad.setColor(ink);
        pad.setCornerRadius(24 * u);
        go.setBackground(pad);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Math.round(420 * u), Math.round(128 * u));
        p.topMargin = Math.round(56 * u);
        l.addView(go, p);
        go.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { falls = 0; recreate(); } });
        setContentView(l);
    }
    private TextView line(String s, float px, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Math.round(px * 0.3f), 0, Math.round(px * 0.3f));
        return t;
    }

    /** 窗口底色和状态栏跟着深浅色走 */
    void applyTheme() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (web == null) return;
                boolean dark = host.dark();
                int bg = dark ? 0xFF101214 : 0xFFE9EBEE;
                host.back.dark(dark);
                web.setBackgroundColor(host.back.on() || host.staged() || deck ? 0 : bg);
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
                getWindow().setStatusBarColor(bg);
                bars();
            }
        });
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        applyTheme();
        evalJs("window.refresh && refresh()");
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String side = i.getStringExtra("side");
        if (side != null) evalJs("window.goSide && goSide(" + JSONObject.quote(side) + ")");
    }

    // ---------------------------------------------------------------- 座舱那一边

    /** 页面换了边。left = 左边那一列有多宽，room = 页面里给悬浮球留的一块。在座舱里背景的视频先停着，把力气留给仪表和摄像头 */
    void side(final boolean yes, final int left, final Rect room) {
        runOnUiThread(new Runnable() { @Override public void run() {
            if (web == null) return;
            int[] at = new int[2];
            web.getLocationOnScreen(at);
            if (room != null) room.offset(at[0], at[1]);
            corner = at;
            bay = room;
            deck = yes;
            edge = left;
            if (!yes) { eyes.clear(); full(false); }
            if (!foreground) return;
            host.deck.front(yes);
            host.back.seen(!deck);
            FloatBallService.follow();
            applyTheme();
        } });
    }

    /** 整屏：系统的状态栏和底栏都收起来，从屏幕边上划一下临时出来 */
    void full(final boolean yes) {
        runOnUiThread(new Runnable() { @Override public void run() { whole = yes; bars(); } });
    }
    private boolean whole;
    private void bars() {
        int light = host.dark() ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        getWindow().getDecorView().setSystemUiVisibility(whole ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION : light);
    }

    void eyes(final JSONArray want) {
        runOnUiThread(new Runnable() { @Override public void run() { if (web != null) eyes.set(deck ? want : new JSONArray()); } });
    }

    /** 座舱起来了、没了。没了的时候，那几格会停在最后一张上，看着像还在动：写上字盖住 */
    void deckChanged() {
        runOnUiThread(new Runnable() { @Override public void run() {
            if (web == null) return;
            if (host.deck.up()) eyes.again();
            else for (String s : eyes.slots()) eyeSaid(s, "座舱断开了，正在重新来");
        } });
    }

    /** 座舱说 slot 那一格摄像头怎么样了，空的是有画面 */
    void eyeSaid(final String slot, final String text) {
        runOnUiThread(new Runnable() { @Override public void run() {
            if (web == null) return;
            if (Gate.ANEW.equals(text)) eyes.anew(slot);
            web.evaluateJavascript("window.deckEye && deckEye(" + JSONObject.quote(slot) + "," + JSONObject.quote(text) + ")", null);
        } });
    }

    void evalJs(final String js) {
        runOnUiThread(new Runnable() {
            @Override public void run() { if (web != null) web.evaluateJavascript(js, null); }
        });
    }

    private boolean tapped, store, sent;

    private void askPermissions() {
        List<String> ask = new ArrayList<String>();
        for (String p : new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE}) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) ask.add(p);
        }
        if (Scenes.get(this).wantsEnergy()) ask.add(VehicleMonitor.ENERGY);
        if (!ask.isEmpty()) requestPermissions(ask.toArray(new String[0]), REQ_PERM);
    }

    /** 用户在页面上点了「去允许」 */
    void requestPermission() {
        runOnUiThread(new Runnable() { @Override public void run() { tapped = true; askPermissions(); } });
    }

    /** 去给一项权限，见 {@link Perms}：能弹窗问的就弹窗，不能的带去系统设置里那一页 */
    void ask(final String id) {
        runOnUiThread(new Runnable() { @Override public void run() {
            String[] p = Perms.ask(id);
            if (p != null) { tapped = true; requestPermissions(p, REQ_PERM); return; }
            sent = true;
            String why = Perms.page(BoardActivity.this, id);
            if (why != null) host.notice(why);
        } });
    }

    void askPedals() {
        runOnUiThread(new Runnable() { @Override public void run() {
            if (!"ask".equals(VehicleMonitor.pedalAccess(BoardActivity.this))) return;
            tapped = true;
            requestPermissions(new String[]{VehicleMonitor.PEDALS}, REQ_PERM);
        } });
    }

    /** 自动播放要看到没到地点，点了「去允许」 */
    void askPlace() {
        runOnUiThread(new Runnable() { @Override public void run() { tapped = true; requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_PERM); } });
    }

    /** 把本机正在用的这一版交给系统安装器，更新桌面名称和可申请的权限。 */
    void again(boolean download) {
        host.update().again(this, download, new Update.Message() {
            @Override public void say(String text) { host.notice(text); }
        });
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(code, perms, grants);
        VehicleMonitor.retry();
        AutoPlay.get(this).locate();
        evalJs("window.permPull && permPull()");
        evalJs("window.refresh && refresh()");
        host.deck.perms();
        checkStore();
        /* 选过「不再询问」后系统不再弹窗，点了没反应；带去应用信息页，在那里打开 */
        boolean shut = false;
        for (int i = 0; i < perms.length && i < grants.length; i++) {
            if (VehicleMonitor.PEDALS.equals(perms[i]) && grants[i] == PackageManager.PERMISSION_GRANTED) VehicleMonitor.pedalsGranted();
            shut |= grants[i] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(perms[i]);
        }
        if (tapped && shut) host.openAppInfo(getPackageName());
        tapped = false;
    }

    /** 交给系统安装器。back = 刚从「允许安装未知应用」那一页回来 */
    void install(final boolean back) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                String why = host.update().install(BoardActivity.this, back);
                if (why != null) host.notice(why);
            }
        });
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        /* 这时界面还没算回到前台，排到后面再装：没成的原因才会显示在界面里，而不是系统那种小字 */
        if (code == Update.ASK) getWindow().getDecorView().post(new Runnable() { @Override public void run() { install(true); } });
    }

    /** 存储权限可能在弹窗里给，也可能在系统设置里给。刚拿到时，存储卡上的音效和歌才看得到 */
    private void checkStore() {
        boolean now = canRead();
        if (now && !store) host.findFiles();
        store = now;
    }

    private boolean canRead() {
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /** 每次打开都查一次有没有新版。自己带用户去了系统的某一页，回来不算重新打开 */
    @Override protected void onStart() {
        super.onStart();
        shown = true;
        if (web == null) { recreate(); return; }
        if (!sent) host.update().open();
        sent = false;
        host.back.seen(!deck);
        Stage.get().seen(true);
    }

    /** 看不见了就不放背景视频，省电 */
    @Override protected void onStop() {
        shown = false;
        Stage.get().seen(false);
        host.back.seen(false);
        super.onStop();
    }

    /** 车机内存紧张：座舱里换走了还留着的页先拿掉 */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_RUNNING_LOW) return;
        evalJs("window.deckTrim && deckTrim()");
        long now = SystemClock.elapsedRealtime();
        if (level == TRIM_MEMORY_UI_HIDDEN || trimAt != 0 && now - trimAt < 60000) return;
        trimAt = now;
        Runtime r = Runtime.getRuntime();
        ActivityManager.MemoryInfo all = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(all);
        Log.w(TAG, "车机内存紧张（" + level + "）：还剩 " + (all.availMem >> 20) + " MB，自己用着 " + ((r.totalMemory() - r.freeMemory() >> 20) + (Debug.getNativeHeapAllocatedSize() >> 20)) + " MB");
    }
    private static long trimAt;

    @Override public void startActivityForResult(Intent i, int code, Bundle o) {
        sent = true;
        super.startActivityForResult(i, code, o);
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        beat = SystemClock.elapsedRealtime();
        if (web != null) web.postDelayed(eye, 3000);
        checkStore();
        /* 回到前台（如退出 360 环视或休眠唤醒）时若动态背景曾因解码器忙停掉，自动重置重试并拉起 */
        host.back.seen(!deck);
        host.deck.front(deck);
        /* 从系统的悬浮窗授权页回来时，球在这里补上 */
        host.applyBall();
        FloatBallService.follow();
        host.deck.perms();
        evalJs("window.permPull && permPull()");
        evalJs("window.refresh && refresh()");
    }

    @Override protected void onPause() {
        foreground = false;
        if (web != null) web.removeCallbacks(eye);
        host.away();
        host.deck.front(false);
        FloatBallService.follow();
        super.onPause();
    }

    /** 页面最近一次应声是什么时候 */
    private long beat;
    private AlertDialog stuck;
    /** 这么久没应声，就是卡死了，页面上的按钮都没用了 */
    private static final long STUCK_MS = 12000;

    /** 隔一会儿叫页面一声。没人应，就用系统的弹窗问要不要退出，不自作主张 */
    private final Runnable eye = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            if (now - beat > STUCK_MS && (stuck == null || !stuck.isShowing())) askQuit(now - beat);
            web.evaluateJavascript("1", new ValueCallback<String>() {
                @Override public void onReceiveValue(String v) {
                    beat = SystemClock.elapsedRealtime();
                    if (stuck != null) stuck.dismiss();
                    stuck = null;
                }
            });
            web.postDelayed(this, 3000);
        }
    };

    private void askQuit(long ms) {
        Log.w(TAG, "页面 " + ms + " 毫秒没应声了");
        final DialogInterface.OnClickListener l = new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                if (which == DialogInterface.BUTTON_NEUTRAL) { beat = SystemClock.elapsedRealtime(); return; }
                boolean factory = which == DialogInterface.BUTTON_NEGATIVE;
                Rescue.go(BoardActivity.this, factory, factory);
            }
        };
        stuck = new AlertDialog.Builder(this).setTitle("软件没有响应").setMessage("可以退出后重新打开。\n车外一直响、停不下来时，用紧急恢复原厂：关闭所有自动功能，录音保留。")
                .setPositiveButton("退出", l).setNegativeButton("紧急恢复原厂", l).setNeutralButton("继续等待", l).setCancelable(false).show();
    }

    /** 返回键先关页面里开着的弹层；没有就退到后台，音乐和喊话不断 */
    @Override public void onBackPressed() {
        // “界面打不开”那一页没有网页可问，直接退出去：悬浮球在这一页上是收着的，出去才看得见
        if (web == null) moveTaskToBack(true);
        else web.evaluateJavascript("window.goBack ? goBack() : false", new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) { if (!"true".equals(v)) moveTaskToBack(true); }
        });
    }

    @Override protected void onDestroy() {
        host.detach(this);
        deck = false;
        host.back.drop(under);
        Stage.get().drop(film);
        if (stuck != null) stuck.dismiss();
        WebView w = web;
        web = null;
        if (w != null) w.destroy();
        super.onDestroy();
    }
}
