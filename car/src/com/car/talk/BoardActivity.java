package com.car.talk;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import com.car.talk.link.AppVersion;
import com.car.talk.link.Log;
import com.car.talk.link.Own;
import com.car.talk.link.Update;

import java.util.ArrayList;
import java.util.List;

/**
 * 界面外壳：一个 WebView，显示 assets/ui 里的页面，所有功能都在 TalkHost。
 *
 * 页面走一个虚拟的 https 地址，由 TalkHost.serve() 从安装包里取文件；其它地址一律不放行，
 * 所以带原生接口的这个 WebView 不会加载任何外来内容。
 * 背景铺在 WebView 下面（见 Backdrop），WebView 自己是透明的；用户说了不用背景时，WebView 才有底色。
 * MV 的画面夹在中间（见 Stage），大屏打开时才有。
 */
public class BoardActivity extends Activity {
    private static final String TAG = "BoardActivity";
    private static final int REQ_PERM = 1001;

    private WebView web;
    private View under, film;
    private TalkHost host;
    private static volatile boolean foreground;
    /** 界面是否在最前面 */
    static boolean isForeground() { return foreground; }

    /** 打开就到座舱那一边 */
    static Intent cockpit(Context c) { return new Intent(c, BoardActivity.class).putExtra("side", "cockpit").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); }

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
                return host.serve(r.getUrl().toString());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
        });
        FrameLayout all = new FrameLayout(this);
        host.back.dark(host.dark());
        all.addView(under = host.back.view(this));
        all.addView(film = Stage.get().view(this, host));
        all.addView(web);
        applyTheme();
        setContentView(all);
        host.attach(this);
        /* 换安装包后个别车机仍会显示旧页面：清缓存，并让地址每次启动都不同 */
        web.clearCache(true);
        web.loadUrl(Own.BASE + "ui/index.html?v=" + AppVersion.CODE + "." + android.os.Process.myPid()
                + "&dark=" + (host.dark() ? 1 : 0) + "&bg=" + (host.back.on() ? 1 : 0));
        AdbGuard.ensureAdbOn(this);
    }

    /** 窗口底色和状态栏跟着深浅色走 */
    void applyTheme() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (web == null) return;
                boolean dark = host.dark();
                int bg = dark ? 0xFF101214 : 0xFFE9EBEE;
                host.back.dark(dark);
                web.setBackgroundColor(host.back.on() || host.staged() ? 0 : bg);
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
                getWindow().setStatusBarColor(bg);
                getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        });
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        applyTheme();
        evalJs("window.refresh && refresh()");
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
        evalJs("window.refresh && refresh()");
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
        if (!sent) host.update().open();
        sent = false;
        host.back.seen(true);
        Stage.get().seen(true);
    }

    /** 看不见了就不放背景视频，省电 */
    @Override protected void onStop() {
        Stage.get().seen(false);
        host.back.seen(false);
        super.onStop();
    }

    @Override public void startActivityForResult(Intent i, int code, Bundle o) {
        sent = true;
        super.startActivityForResult(i, code, o);
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        beat = SystemClock.elapsedRealtime();
        web.postDelayed(eye, 3000);
        checkStore();
        /* 回到前台（如退出 360 环视或休眠唤醒）时若动态背景曾因解码器忙停掉，自动重置重试并拉起 */
        host.back.seen(true);
        /* 从系统的悬浮窗授权页回来时，球在这里补上 */
        host.applyBall();
        FloatBallService.setBallVisible(false);
        evalJs("window.refresh && refresh()");
    }

    @Override protected void onPause() {
        foreground = false;
        web.removeCallbacks(eye);
        host.away();
        FloatBallService.setBallVisible(true);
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
        web.evaluateJavascript("window.goBack ? goBack() : false", new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) { if (!"true".equals(v)) moveTaskToBack(true); }
        });
    }

    @Override protected void onDestroy() {
        host.detach(this);
        host.back.drop(under);
        Stage.get().drop(film);
        if (stuck != null) stuck.dismiss();
        WebView w = web;
        web = null;
        w.destroy();
        super.onDestroy();
    }
}
