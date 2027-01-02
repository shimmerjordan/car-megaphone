package com.car.talk.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import com.car.talk.link.Log;
import com.car.talk.link.Own;
import com.car.talk.link.Update;
import com.car.talk.link.Wire;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 界面都在 assets/ui 里，这里只管壳：权限、选文件、返回键、音量键、状态栏颜色 */
public class MainActivity extends Activity {
    private static final int MIC = 1, NOTICE = 2, STORE = 3, PICK = 4;

    private WebView web;
    private View under;
    private FrameLayout all;
    /** 正在看车上的摄像头：画面垫在网页下面。没在看是空的。只在界面线程上换 */
    private volatile EyeView eye;
    private Hub hub;
    private boolean ready, sent;
    private final List<String> later = new ArrayList<String>();

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);      // 横着看摄像头时界面重建了（网页的进程没了、折叠屏开合），系统还记着要横着
        hub = Hub.get(this);
        WebView.setWebContentsDebuggingEnabled(true);   // 插上数据线、开了 USB 调试才看得到，排障用
        web = new WebView(this);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setTextZoom(100);
        s.setAllowFileAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Host(this), "PhoneHost");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) { Log.w("页面", m.message() + " @" + m.lineNumber()); return true; }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                WebResourceResponse x = hub.back.serve(u);
                if (x == null) x = hub.carBack.serve(u);
                if (x == null) x = hub.thumbs.serve(u);
                return x == null ? Own.serve(u) : x;
            }
            /* 只显示自带的界面，链接一律交给浏览器 */
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (ActivityNotFoundException ignore) { }
                return true;
            }
            /* 不接这一句，网页的进程一没，系统会把整个软件一起结束：正喊着的、正传着的都断 */
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { lost(d.didCrash()); return true; }
            @Override public void onPageFinished(WebView v, String url) {
                ready = true;
                for (String j : later) v.evaluateJavascript(j, null);
                later.clear();
            }
        });
        /* 界面一直铺到状态栏、导航栏底下，网页在这里自己让开。要重排得等这一轮过去：安卓 9 正排着的时候要，有时候会丢，
           以后加进来的摄像头画面也排不上。背景换来换去时也不改成系统让开：那样系统不再告诉这里，会让两次 */
        all = new FrameLayout(this);
        hub.back.dark(night());
        all.addView(under = hub.back.view(this));
        all.addView(web);
        all.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) web.getLayoutParams();
                int l = in.getSystemWindowInsetLeft(), t = in.getSystemWindowInsetTop(), r = in.getSystemWindowInsetRight(), b = in.getSystemWindowInsetBottom();
                if (p.leftMargin != l || p.topMargin != t || p.rightMargin != r || p.bottomMargin != b) {
                    p.setMargins(l, t, r, b);
                    web.post(new Runnable() { @Override public void run() { web.requestLayout(); } });
                }
                return in.consumeSystemWindowInsets();
            }
        });
        setContentView(all);
        look();
        web.loadUrl(Own.BASE + "ui/index.html?bg=" + (hub.back.on() ? 1 : 0));
        shared(getIntent());
    }

    /** 网页的进程一分钟里没了几次 */
    private static int falls;
    private static long fellAt;
    /** shown：看得见；gone：网页的进程没了，还没换新的。没人看着就等下次打开再换，省内存 */
    private boolean shown, gone;

    /** 网页的进程崩了，或者内存不够被系统收走了：换一个新的。连着不行就关掉，不一直闪 */
    private void lost(boolean crash) {
        long now = SystemClock.elapsedRealtime();
        if (now - fellAt > 60000) { falls = 0; fellAt = now; }
        falls++;
        Log.w("页面", "进程" + (crash ? "崩了" : "被系统收走了") + "，第 " + falls + " 次");
        ready = false;
        gone = true;
        if (falls > 3) finish(); else if (shown) recreate();
    }

    /** 每次打开都查一次有没有新版。自己带用户去了别的页（选文件、系统设置），回来不算重新打开 */
    @Override protected void onStart() {
        super.onStart();
        shown = true;
        if (gone) { recreate(); return; }
        hub.attach(this, !sent);
        sent = false;
        hub.changed();
        if (eye != null) eye.rest(false); else hub.back.seen(true);
    }
    @Override protected void onResume() { super.onResume(); hub.back.seen(eye == null); }
    @Override public void startActivityForResult(Intent i, int code, Bundle o) { sent = true; super.startActivityForResult(i, code, o); }
    @Override protected void onStop() {
        shown = false;
        if (eye != null) eye.rest(true);        // 锁屏、切到后台，车机那边也停
        hub.back.seen(false);
        hub.detach(this);
        super.onStop();
    }
    @Override protected void onDestroy() { if (eye != null) eye.quit(); hub.back.drop(under); web.destroy(); super.onDestroy(); }
    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); look(); hub.changed(); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); shared(i); }

    private boolean night() { return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES; }

    /** 有背景、看摄像头时网页是透明的；看摄像头时横过来，状态栏也收起来 */
    void look() {
        runOnUiThread(new Runnable() { @Override public void run() {
            boolean on = hub.back.on() || eye != null, full = eye != null && flat();
            hub.back.dark(night());
            web.setBackgroundColor(on ? 0 : night() ? 0xFF101214 : 0xFFE9EBEE);
            int edge = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION, still = View.SYSTEM_UI_FLAG_LAYOUT_STABLE,
                    hide = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            View d = getWindow().getDecorView();
            d.setSystemUiVisibility(d.getSystemUiVisibility() & ~(still | hide) | edge | (full ? hide : still));
            if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(!on);
        } });
    }

    private boolean flat() { return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE; }

    // ---------------------------------------------------------------- 看车上的摄像头

    /** op：open 开始看 / watch 换看哪几路 / tap 点了一下，没画面的马上再试 / place 画在哪 / turn 横过来、竖回来 / close 不看了。参数见 Host */
    void eye(final JSONObject b) {
        runOnUiThread(new Runnable() { @Override public void run() {
            String op = b.optString("op");
            if (op.equals("close")) { shut(); return; }
            if (op.equals("open") && eye == null) {
                eye = new EyeView(MainActivity.this, new EyeLink.Road() {
                    @Override public Wire open() throws IOException { return hub.link.second("eye"); }
                }, new EyeView.Ear() {
                    @Override public void eye(JSONObject o) { js("window.__eye&&__eye(" + o + ")"); }
                });
                all.addView(eye, 1, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
                hub.back.seen(false);
                look();
                awake();
            }
            if (eye == null) return;
            if (b.has("at")) place(b);
            if (op.equals("open") || op.equals("watch") || op.equals("tap")) {
                JSONArray a = b.optJSONArray("list");
                String[] ids = new String[EyeLink.MOST];
                for (int i = 0; i < ids.length; i++) ids[i] = a == null || a.isNull(i) ? "" : a.optString(i);
                eye.watch(ids, !op.equals("watch"));
            }
            if (op.equals("turn")) setRequestedOrientation(flat() ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } });
    }

    /** 网页里的尺寸换成屏幕上的像素。w 是网页多宽；网页四周可能让开了状态栏 */
    private void place(JSONObject b) {
        JSONArray a = b.optJSONArray("at");
        double k = web.getWidth() / Math.max(1, b.optDouble("w", 1));
        int[][] at = new int[EyeLink.MOST][4];
        for (int i = 0; a != null && i < at.length && i < a.length(); i++) {
            JSONArray r = a.optJSONArray(i);
            if (r == null || r.length() < 4) continue;
            int x = (int) Math.round(r.optDouble(0) * k), y = (int) Math.round(r.optDouble(1) * k);
            at[i] = new int[]{web.getLeft() + x, web.getTop() + y, (int) Math.round((r.optDouble(0) + r.optDouble(2)) * k) - x, (int) Math.round((r.optDouble(1) + r.optDouble(3)) * k) - y};
        }
        eye.place(at);
    }

    private void shut() {
        if (eye == null) return;
        eye.quit();
        all.removeView(eye);
        eye = null;
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        hub.back.seen(true);
        look();
        awake();
    }

    boolean watching() { return eye != null; }
    /** 刚连上车机 */
    void met() { EyeView e = eye; if (e != null) e.again(); }
    /** 会等，不能在界面线程上。没有画面返回 null */
    Bitmap shot(int only) throws IOException { EyeView e = eye; return e == null ? null : e.shot(only); }

    /** 话筒一直开着、看摄像头时屏幕不自己熄。在界面线程上 */
    private void awake() {
        if (eye != null || (hub.talker.always() || hub.singer.on()) && getSharedPreferences("phone", 0).getBoolean("awake", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void js(final String s) {
        runOnUiThread(new Runnable() { @Override public void run() { if (ready) web.evaluateJavascript(s, null); else later.add(s); } });
    }

    /** 交给系统安装器。back = 刚从「允许安装未知应用」那一页回来 */
    void install(final boolean back) {
        runOnUiThread(new Runnable() { @Override public void run() {
            String why = hub.mine.install(MainActivity.this, back);
            if (why != null) hub.toast(why);
        } });
    }

    /** 把现在这一版重新安装一次，桌面名称和图标才会换成新的。 */
    void again(boolean download) {
        hub.mine.again(this, download, new Update.Message() {
            @Override public void say(String text) { hub.toast(text); }
        });
    }

    // ---------------------------------------------------------------- 权限

    void askMic() {
        if (hub.talker.allowed()) return;
        runOnUiThread(new Runnable() { @Override public void run() {
            /* 点过「不再询问」以后系统不会再弹，只能带到设置页 */
            boolean before = getPreferences(0).getBoolean("asked", false);
            if (before && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                try { startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))); } catch (ActivityNotFoundException ignore) { }
                return;
            }
            getPreferences(0).edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC);
        } });
    }

    /** 通知栏上能看到话筒开着、能直接关。不给也能用 */
    void askNotice() {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED || getPreferences(0).getBoolean("noticed", false)) return;
        getPreferences(0).edit().putBoolean("noticed", true).apply();
        runOnUiThread(new Runnable() { @Override public void run() { requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTICE); } });
    }

    boolean canSave() {
        if (Build.VERSION.SDK_INT >= 29 || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return true;
        runOnUiThread(new Runnable() { @Override public void run() { requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, STORE); } });
        return false;
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == NOTICE) MicService.again(this);
        hub.changed();
    }

    // ---------------------------------------------------------------- 选文件

    /** @param type 几种都行的用逗号隔开。背景只能选一个，别的可以一次选几个 */
    void pick(final String type) {
        runOnUiThread(new Runnable() { @Override public void run() {
            String[] some = type.split(",");
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType(some.length > 1 ? "*/*" : type).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, some.length == 1 || type.startsWith("audio/"));
            if (some.length > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, some);
            try { startActivityForResult(i, PICK); } catch (ActivityNotFoundException e) { hub.toast("手机上没有文件选择器"); }
        } });
    }

    @Override protected void onActivityResult(int code, int result, Intent d) {
        if (code == Update.ASK) install(true);
        if (code != PICK || result != RESULT_OK || d == null) return;
        List<Uri> u = new ArrayList<Uri>();
        ClipData c = d.getClipData();
        if (c != null) for (int i = 0; i < c.getItemCount(); i++) u.add(c.getItemAt(i).getUri());
        else if (d.getData() != null) u.add(d.getData());
        picked(u, false);
    }

    /** 在别的软件里点「分享」到这里 */
    private void shared(Intent i) {
        if (i == null) return;
        List<Uri> u = new ArrayList<Uri>();
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            Uri x = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (x != null) u.add(x);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            List<Uri> x = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (x != null) u.addAll(x);
        }
        i.setAction(null);
        picked(u, true);
    }

    /** @param shared 是别的软件分享来的，不是在这里点了选的 */
    private void picked(final List<Uri> u, final boolean shared) {
        if (u.isEmpty()) return;
        new Thread(new Runnable() { @Override public void run() { js("__picked(" + hub.files.pick(u) + "," + shared + ")"); } }).start();
    }

    String view(final Intent i) {
        if (i == null) return "文件不存在";
        try { startActivity(i); return null; } catch (Exception e) { return "没有可以打开它的软件"; }
    }

    // ---------------------------------------------------------------- 按键和外观

    @Override public void onBackPressed() {
        web.evaluateJavascript("window.goBack&&goBack()", new ValueCallback<String>() { @Override public void onReceiveValue(String v) { if (!"true".equals(v)) moveTaskToBack(true); } });
    }

    /** 音量键调的是车外的音量 */
    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (volume(k)) {
            js("window.volKey&&volKey(" + (k == KeyEvent.KEYCODE_VOLUME_UP ? 1 : -1) + ")");
            return true;
        }
        return super.onKeyDown(k, e);
    }
    @Override public boolean onKeyUp(int k, KeyEvent e) { return volume(k) || super.onKeyUp(k, e); }
    /** 连着车机、正在当 K 歌话筒时，音量键归界面管 */
    private boolean volume(int k) { return (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN) && (hub.link.on() || hub.singer.on()); }

    void buzz() { runOnUiThread(new Runnable() { @Override public void run() { web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } }); }

    /** 状态栏跟着上半屏的颜色走。dark = 上面是深色，图标用白的 */
    void bar(final String top, final String bottom, final boolean dark) {
        runOnUiThread(new Runnable() { @Override public void run() {
            Window w = getWindow();
            int low;
            try { w.setStatusBarColor(Color.parseColor(top)); w.setNavigationBarColor(low = Color.parseColor(bottom)); } catch (Exception e) { return; }
            int f = w.getDecorView().getSystemUiVisibility() & ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            if (!dark) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Color.luminance(low) > .5f) f |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;       // 看摄像头时底下是黑的，浅色主题也要白的键
            w.getDecorView().setSystemUiVisibility(f);
            awake();
        } });
    }
}
