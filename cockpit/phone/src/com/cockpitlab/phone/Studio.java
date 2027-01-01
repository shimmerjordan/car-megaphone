package com.cockpitlab.phone;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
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

import com.cockpitlab.core.net.PageFiles;
import com.cockpitlab.core.net.Pocket;
import com.cockpitlab.droid.Pack;
import com.cockpitlab.droid.Part;
import com.cockpitlab.droid.Self;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 主界面：和车机中控页同一张网页，装在安装包里，没有网也能开。
 * 要办的事、要的图片都交给 Pocket：连着车机就去车上拿，没连就用手机里的。别的地址一律打不开。
 */
final class Studio extends FrameLayout {
    /** .invalid 是保留的后缀，永远解析不出地址 */
    private static final String AT = "https://cockpit.invalid/";
    /** 这么久还没有画出来，就告诉人怎么办 */
    private static final long LATE_MS = 15000;

    private final MainActivity a;
    private final Home home;
    private final ExecutorService hands = one("studio-act"), eyes = one("studio-state");
    private final Runnable late = this::late;
    private WebView web;
    private View sorry;
    private boolean on, ready;
    private long madeAt;
    private int remade;

    Studio(MainActivity a) {
        super(a);
        this.a = a;
        home = App.of(a).home;
        setBackgroundColor(Kit.BG);
        make();
    }

    private static ExecutorService one(String name) { return Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, name); t.setDaemon(true); return t; }); }

    /** 这部手机的网页内核是哪一版 */
    static String kernel(Context c) {
        try {
            PackageInfo p = Build.VERSION.SDK_INT >= 26 ? WebView.getCurrentWebViewPackage() : null;
            return p == null ? "没有找到" : p.packageName + " " + p.versionName;
        } catch (RuntimeException e) { return "没有找到"; }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void make() {
        madeAt = SystemClock.uptimeMillis();
        try { web = new WebView(a); }
        catch (RuntimeException e) { home.report.error("网页内核打不开：" + e); sorry(); return; }
        web.setBackgroundColor(Kit.BG);
        web.setOverScrollMode(OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setHapticFeedbackEnabled(false);
        web.setLongClickable(false);
        web.setOnLongClickListener(v -> true);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        // 系统里把字调大了，页面不能跟着变，不然全排乱
        s.setTextZoom(100);
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true);
        web.addJavascriptInterface(new Bridge(), "Bridge");
        web.setWebChromeClient(new WebChromeClient() {
            /** 视频还没出来时，系统会先放一个灰底的大三角，换成空的 */
            @Override public Bitmap getDefaultVideoPoster() { return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); }

            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) home.report.error(m.message() + " " + Uri.parse(String.valueOf(m.sourceId())).getLastPathSegment() + ":" + m.lineNumber());
                return true;
            }

            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> back, FileChooserParams p) {
                a.choose(p.getAcceptTypes(), p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE, back);
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest q) { return serve(q); }

            /** 页面里的外部网址，交给手机的浏览器 */
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest q) {
                Uri u = q.getUrl();
                if (!u.toString().startsWith(AT) && ("https".equals(u.getScheme()) || "http".equals(u.getScheme())))
                    try { a.startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException e) { App.of(a).link.toast("手机上没有浏览器"); }
                return true;
            }

            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                home.report.error("网页内核" + (d.didCrash() ? "崩了" : "被系统收走了"));
                drop();
                if (SystemClock.uptimeMillis() - madeAt < 20000 && ++remade > 2) sorry(); else post(Studio.this::make);
                return true;
            }
        });
        addView(web, new LayoutParams(-1, -1));
        // 模拟器里画不出 WebGL 和大画布，让页面用别的画法
        web.loadUrl(AT + "web/center.html?phone=1" + (Build.HARDWARE.matches("goldfish|ranchu") ? "&soft=23" : ""));
        if (on) web.onResume(); else web.onPause();
        if (!ready) { removeCallbacks(late); postDelayed(late, LATE_MS); }
    }

    private void drop() {
        if (web == null) return;
        removeView(web);
        web.destroy();
        web = null;
    }

    /** 盖住了、应用不在前面，都停下来 */
    void show(boolean want) {
        if (on == want) return;
        on = want;
        if (!want) home.rest();
        if (web == null) return;
        if (want) { web.onResume(); web.resumeTimers(); nudge(); } else { web.onPause(); web.pauseTimers(); }
    }

    /** 连上了、断开了，不等页面下一次来问 */
    void nudge() { if (web != null && ready && on) web.evaluateJavascript("poll()", null); }

    /** 返回键先给页面。no 是页面不要，那就照系统的来 */
    void back(final Runnable no) {
        if (web == null || !ready) { no.run(); return; }
        web.evaluateJavascript("goBack()", r -> { if (!"true".equals(r)) no.run(); });
    }

    void end() {
        removeCallbacks(late);
        hands.shutdownNow();
        eyes.shutdownNow();
        // 计时器是整个应用共用的，停着的话下一个界面就不动了
        if (web != null) web.resumeTimers();
        drop();
    }

    private void late() { if (!ready && on) sorry(); }

    /** 网页内核太旧或者坏了。连接和传文件不靠它，照样能用 */
    private void sorry() {
        if (sorry != null) return;
        LinearLayout l = Kit.col(a);
        l.setPadding(Kit.dp(24), Kit.dp(24), Kit.dp(24), Kit.dp(24));
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setBackgroundColor(Kit.BG);
        l.addView(Kit.title(a, "画面没有打开"));
        l.addView(Kit.text(a, "多半是手机的网页内核太旧。在应用商店里更新“Android System WebView”，再打开试试。\n现在的内核：" + kernel(a), 15, Kit.SUB, false), Kit.wide(8));
        l.addView(Kit.button(a, "再试一次", Kit.MAIN, v -> { removeView(sorry); sorry = null; remade = 0; drop(); make(); }), Kit.wide(20));
        l.addView(Kit.button(a, "连接车机", Kit.PLAIN, v -> a.go("link")), Kit.wide(8));
        l.addView(Kit.button(a, "传文件", Kit.PLAIN, v -> a.go("files")), Kit.wide(8));
        addView(sorry = l, new LayoutParams(-1, -1));
    }

    private final class Bridge {
        @JavascriptInterface public String pull(double after) { return home.pocket().pull((long) after); }
        @JavascriptInterface public void ready() {
            post(() -> {
                ready = true;
                removeCallbacks(late);
                if (sorry != null) { removeView(sorry); sorry = null; }
                Self.shown(a);
            });
        }
        /** 有这一样，页面才给“保存到相册”。真正存是 ask 里的 savePic */
        @JavascriptInterface public void savePic() { }
        @JavascriptInterface public void log(String s) { home.report.error(s); }
        @JavascriptInterface public void ask(final int n, final String json) {
            // 每秒问一次的状况单独排队，免得它等网络时把点的按钮也堵住
            (json.startsWith("{\"act\":\"state\"") ? eyes : hands).execute(() -> {
                // 这两个字符在 JSON 里合法，在老内核的脚本里是换行
                final String r = home.pocket().call(json).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
                post(() -> { if (web != null) web.evaluateJavascript("got(" + n + "," + r + ")", null); });
            });
        }
    }

    // ------------------------------------------------------------ 页面要的文件

    private WebResourceResponse serve(WebResourceRequest q) {
        Uri u = q.getUrl();
        String p = u.getPath();
        try {
            if (u.toString().startsWith(AT) && p != null && !p.contains("..")) {
                if (p.startsWith("/web/")) return Part.answer(PageFiles.type(p), Pack.open(a, p.substring(1)), 0, -1, false);
                long from = Part.from(q.getRequestHeaders());
                Pocket.Got g = home.pocket().file(p, Math.max(0, from));
                if (g != null) return Part.answer(g.type, g.in, g.from, g.total, from >= 0 && g.total > 0);
            }
        } catch (Exception e) { /* 没有这个文件、和车机断了，都回 404 */ }
        return new WebResourceResponse("text/plain", "utf-8", 404, "None", new HashMap<>(), new ByteArrayInputStream(new byte[0]));
    }
}
