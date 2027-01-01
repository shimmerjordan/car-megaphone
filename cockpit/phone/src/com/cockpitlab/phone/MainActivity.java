package com.cockpitlab.phone;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ValueCallback;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 主界面是一张网页（Studio），没连车机也能用。连接、文件、摄像头、采集这几页盖在它上面，返回就收起。 */
public final class MainActivity extends Activity implements Link.Watcher {
    private static final int PICK = 1, PHOTOS = 4, CHOOSE = 5;

    private Link link;
    private Home home;
    private Studio studio;
    private ConnectPage connect;
    private FilesPage files;
    private CamPage cams;
    private CapturePage capture;
    private LogPage log;
    /** 盖在主界面上的，最上面的在最前 */
    private final Deque<Page> stack = new ArrayDeque<>();
    private Page now;
    private TextView title, status, lost;
    private LinearLayout over;
    private FrameLayout body;
    private int mode = -1;
    /** 从别的应用分享进来、还没连上车机时先放着 */
    private List<Uri> waiting = new ArrayList<>();
    /** 页面在等用户选图 */
    private ValueCallback<Uri[]> chosen;
    Dialog pin;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Kit.init(this);
        turn(getResources().getConfiguration());
        link = App.of(this).link;
        home = App.of(this).home;
        connect = new ConnectPage(this);
        files = new FilesPage(this);
        cams = new CamPage(this);
        capture = new CapturePage(this);
        log = new LogPage(this);

        FrameLayout root = new FrameLayout(this);
        root.addView(studio = new Studio(this), new FrameLayout.LayoutParams(Kit.FULL, Kit.FULL));
        over = Kit.col(this);
        over.setBackgroundColor(Kit.BG);
        over.setClickable(true);
        LinearLayout head = Kit.row(this), names = Kit.col(this);
        head.setPadding(Kit.dp(18), Kit.dp(10), Kit.dp(18), Kit.dp(8));
        TextView back = Kit.flat(this, "‹", v -> onBackPressed());
        back.setTextSize(30);
        back.setPadding(0, 0, 0, Kit.dp(6));
        back.setTextColor(Kit.INK);
        back.setContentDescription("返回");
        head.addView(back, Kit.at(44, 50, 0, -10, 0, 4, 0));
        title = Kit.oneLine(Kit.text(this, "", 22, Kit.INK, true));
        status = Kit.oneLine(Kit.text(this, "", 14, Kit.SUB, false));
        names.addView(title);
        names.addView(status);
        head.addView(names, Kit.share(0));
        over.addView(head);
        lost = Kit.text(this, "", 14, Kit.DARK, true);
        lost.setBackgroundColor(Kit.RED);
        lost.setPadding(Kit.dp(18), Kit.dp(8), Kit.dp(18), Kit.dp(8));
        over.addView(lost, Kit.wide(0));
        body = new FrameLayout(this);
        over.addView(body, Kit.at(Kit.FULL, 0, 1, 0, 0, 0, 0));
        Kit.show(over, false);
        root.addView(over, new FrameLayout.LayoutParams(Kit.FULL, Kit.FULL));
        setContentView(root);
        take(getIntent());
        if (b == null && link.mode == Link.NONE && !link.cars.isEmpty()) link.connect(link.cars.get(0));
    }

    /** 手机上只竖着用；平板、展开的折叠屏随便转 */
    private void turn(Configuration c) {
        setRequestedOrientation(c.smallestScreenWidthDp < 600 ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); turn(c); }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); take(i); changed(); }

    @Override protected void onStart() {
        super.onStart();
        home.front = this;
        link.visible(true);
        App.of(this).updates.visible(true);
        link.watch(this);
        if (now != null && !now.shown) { now.shown = true; now.show(); }
    }

    @Override protected void onStop() {
        super.onStop();
        link.unwatch(this);
        App.of(this).updates.visible(false);
        link.visible(false);
        studio.show(false);
        if (home.front == this) home.front = null;
        if (now != null) { now.shown = false; now.hide(); }
    }

    @Override protected void onDestroy() {
        if (pin != null) pin.dismiss();
        studio.end();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (now != null) {
            if (now.back()) return;
            stack.poll();
            changed();
        } else studio.back(super::onBackPressed);
    }

    // ------------------------------------------------------------ 盖在主界面上的几页

    /** 主界面点了哪一样 */
    void go(String page) {
        switch (page) {
            case "link": push(connect); break;
            case "files": push(files); break;
            case "cams": push(cams); break;
            case "capture": push(capture); break;
            case "log": push(log); break;
            case "remote":
                if (on()) startActivity(new Intent(this, RemoteActivity.class)); else push(connect);
                break;
            default: break;
        }
    }

    private void push(Page p) {
        // 除了连接，别的都要先连上
        Page q = p.needsCar() && !on() ? connect : p;
        stack.remove(q);
        stack.push(q);
        changed();
    }

    private boolean on() { return link.mode == Link.ON || link.mode == Link.LOST; }

    @Override public void changed() {
        boolean on = on(), moved = mode != link.mode;
        // 是来连接的，连上了就回到刚才的地方
        if (moved && link.mode == Link.ON && mode != Link.LOST) stack.remove(connect);
        mode = link.mode;
        if (on && !waiting.isEmpty()) {
            stack.clear();
            stack.push(files);
            // 先清空再传：开始传会马上再刷新一次界面，又走到这里
            List<Uri> l = waiting;
            waiting = new ArrayList<>();
            App.of(this).transfers.upload(l, "inbox", "");
        }
        if (!on) stack.removeIf(Page::needsCar);
        if (on && pin != null) { pin.dismiss(); pin = null; }
        Page top = stack.peek();
        show(top);
        // 盖住了就藏起来，读屏才不会读到底下的字
        studio.setVisibility(top == null ? View.VISIBLE : View.INVISIBLE);
        studio.show(top == null && home.front == this);
        if (moved) studio.nudge();
        if (top == null) return;
        Kit.set(title, top.title());
        String s = on ? link.car.name : link.mode == Link.BUSY ? "正在连" + link.car.name : waiting.isEmpty() ? "没有连车机" : "连上后就传 " + waiting.size() + " 个文件";
        Kit.set(status, s);
        Kit.show(lost, link.mode == Link.LOST);
        Kit.set(lost, link.mode == Link.LOST ? "和车机断开了，正在重连。" + link.error : "");
        // 断线后画面是旧的，压暗一点，别把旧数据当成现在的
        body.setAlpha(link.mode == Link.LOST ? 0.4f : 1);
        top.update();
    }

    private void show(Page p) {
        if (p == now) return;
        if (now != null && now.shown) { now.shown = false; now.hide(); }
        View had = getCurrentFocus();
        if (had != null) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(had.getWindowToken(), 0);
        now = p;
        body.removeAllViews();
        Kit.show(over, p != null);
        if (p == null) return;
        body.addView(p.view());
        p.update();
        p.shown = true;
        p.show();
    }

    // ------------------------------------------------------------ 选文件、收分享

    void pick() {
        askNotify();
        open(files("*/*", true), PICK, "手机上没有文件选择器");
    }

    void pickPhotos() { photos(PHOTOS, true); }

    /** 页面要选图片或视频。只要图片就开相册，视频常放在别处，开文件选择器 */
    void choose(String[] types, boolean many, ValueCallback<Uri[]> back) {
        chosen(null);
        chosen = back;
        boolean pics = types != null && types.length > 0;
        if (pics) for (String t : types) if (!t.startsWith("image/")) pics = false;
        if (pics) photos(CHOOSE, many);
        else open(files("*/*", many).putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"}), CHOOSE, "手机上没有文件选择器");
    }

    /** 选好了，或者没选。页面在等，一定要答一次 */
    private void chosen(Uri[] l) {
        ValueCallback<Uri[]> c = chosen;
        chosen = null;
        if (c != null) c.onReceiveValue(l);
    }

    private static Intent files(String type, boolean many) { return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many); }

    private void photos(int code, boolean many) {
        Intent old = files("image/*", many);
        if (Build.VERSION.SDK_INT >= 33) {
            Intent i = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
            if (many) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, Math.min(60, MediaStore.getPickImagesMaxLimit()));
            try { startActivityForResult(i, code); return; } catch (ActivityNotFoundException e) { /* 用旧的那种 */ }
        }
        open(old, code, "手机上没有相册选择器");
    }

    private void open(Intent i, int code, String none) {
        try { startActivityForResult(i, code); }
        catch (ActivityNotFoundException e) { link.toast(none); if (code == CHOOSE) chosen(null); }
    }

    @Override protected void onActivityResult(int code, int result, Intent i) {
        super.onActivityResult(code, result, i);
        List<Uri> l = new ArrayList<>();
        if (result == RESULT_OK && i != null) {
            if (i.getClipData() != null) for (int k = 0; k < i.getClipData().getItemCount(); k++) l.add(i.getClipData().getItemAt(k).getUri());
            else if (i.getData() != null) l.add(i.getData());
        }
        if (code == CHOOSE) chosen(l.isEmpty() ? null : l.toArray(new Uri[0]));
        else if (l.isEmpty()) return;
        else if (code == PHOTOS) capture.photos(l);
        else if (code == PICK) App.of(this).transfers.upload(l, files.root(), files.path());
    }

    private void take(Intent i) {
        if (i == null || i.getAction() == null || !i.getAction().startsWith("android.intent.action.SEND")) return;
        List<Uri> l = new ArrayList<>();
        ClipData c = i.getClipData();
        if (c != null) for (int k = 0; k < c.getItemCount(); k++) if (c.getItemAt(k).getUri() != null) l.add(c.getItemAt(k).getUri());
        if (l.isEmpty() && i.getAction().equals(Intent.ACTION_SEND)) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) l.add(u);
        } else if (l.isEmpty()) {
            ArrayList<Uri> a = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (a != null) l.addAll(a);
        }
        // 处理过就清掉，转屏重建时不会再传一遍
        setIntent(new Intent(this, MainActivity.class));
        if (l.isEmpty()) { link.toast("分享过来的不是文件"); return; }
        waiting.addAll(l);
        if (!on() && !stack.contains(connect)) stack.push(connect);
    }

    private void askNotify() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
    }

    /** 现在能不能往手机的公共文件夹里存。不能就弹窗问，问完要再点一次 */
    boolean askStorage() {
        if (Build.VERSION.SDK_INT >= 29 || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return true;
        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 3);
        return false;
    }

    /** 开始一件要在后台做的事之前 */
    void askBoth() { askNotify(); askStorage(); }
}
