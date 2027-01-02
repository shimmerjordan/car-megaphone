package com.cockpitlab.car;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.cockpitlab.core.net.PageFiles;
import com.cockpitlab.droid.Pack;
import com.cockpitlab.droid.Part;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.HashMap;

/**
 * 显示我们自己那几页的浏览器。所有请求都在这里回答：安装包里的网页、车主导入的车模和图片。
 * 别的地址一律回“没有”，所以它碰不到网络。
 */
public final class Pages {
    /** .invalid 是保留的后缀，永远解析不出地址 */
    static final String AT = "https://cockpit.invalid/";

    interface Host {
        /** 页面自己报的错 */
        void log(String text);
        /** 画网页的进程没了，这个 WebView 不能再用 */
        void gone(boolean crashed);
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    static WebView make(Context ctx, Object bridge, final Host host) {
        final Context app = ctx.getApplicationContext();
        // 自检用的包才是能调试的，自检脚本靠它在页面里点东西、问东西
        if ((app.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) WebView.setWebContentsDebuggingEnabled(true);
        WebView w = new WebView(ctx);
        w.setBackgroundColor(Color.TRANSPARENT);
        w.setOverScrollMode(View.OVER_SCROLL_NEVER);
        w.setVerticalScrollBarEnabled(false);
        w.setHorizontalScrollBarEnabled(false);
        w.setHapticFeedbackEnabled(false);
        // 按过方向盘按键一类的实体键后，系统会给有焦点的控件盖一层 6% 的白。HUD 上就成了一块灰底
        w.setDefaultFocusHighlightEnabled(false);
        w.setLongClickable(false);
        w.setOnLongClickListener(v -> true);
        WebSettings s = w.getSettings();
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
        w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        w.addJavascriptInterface(bridge, "Bridge");
        w.setWebChromeClient(new WebChromeClient() {
            /** 视频还没出来时，系统会先放一个灰底的大三角，换成空的 */
            @Override public Bitmap getDefaultVideoPoster() { return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); }

            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) host.log(m.message() + " " + Uri.parse(String.valueOf(m.sourceId())).getLastPathSegment() + ":" + m.lineNumber());
                return true;
            }
        });
        w.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest q) { return serve(app, q); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest q) { return true; }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { host.gone(d.didCrash()); return true; }
        });
        return w;
    }

    /** 座舱的页面嵌在鸣野的界面里，在主进程，那边没有核心：只给安装包里的网页、车主放进来的图片和车模。没有的返回 null */
    public static WebResourceResponse front(Context app, String path, java.util.Map<String, String> head) {
        try {
            if (path.contains("..")) return null;
            if (path.startsWith("/web/")) return Part.answer(PageFiles.type(path), Pack.open(path.substring(1)), 0, -1, false);
            // 网页的播放器用的也是显卡里的解码器
            if (PageFiles.type(path).startsWith("video/") && Lull.left(app, true) > 0) return null;
            File f = PageFiles.find(new File(app.getFilesDir(), "cockpit"), path);
            return f == null ? null : Part.answer(PageFiles.type(path), f, head);
        } catch (java.io.IOException e) { return null; }
    }

    private static WebResourceResponse serve(Context app, WebResourceRequest q) {
        Uri u = q.getUrl();
        String p = u.getPath();
        try {
            if (u.toString().startsWith(AT) && p != null && !p.contains("..")) {
                if (p.startsWith("/web/")) return Part.answer(PageFiles.type(p), Pack.open(p.substring(1)), 0, -1, false);
                // 退出以后网页可能还来要东西，不能因此又把核心叫起来
                boolean on = App.of(app).running();
                if (p.startsWith("/cam/")) {
                    byte[] b = on ? App.of(app).cockpit().cams.peek(p.substring(5), 480) : null;
                    if (b != null) return Part.answer(PageFiles.type(p), new ByteArrayInputStream(b), 0, b.length, false);
                } else {
                    int i = p.indexOf('/', 6);
                    File f = !p.startsWith("/file/") ? PageFiles.find(new File(app.getFilesDir(), "cockpit"), p) : on && i > 0 ? App.of(app).cockpit().files.picture(p.substring(6, i), p.substring(i + 1)) : null;
                    if (f != null) return Part.answer(PageFiles.type(p), f, q.getRequestHeaders());
                }
            }
        } catch (Exception e) { /* 没有这个文件、摄像头开不了，下面都回 404 */ }
        return new WebResourceResponse("text/plain", "utf-8", 404, "None", new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
    }

    private Pages() { }
}
