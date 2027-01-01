package com.cockpitlab.screens;

import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 在安卓模拟器里造几块独立的副屏，和真车的仪表、HUD 一样，只显示应用投过来的内容。
 * 系统自带的“模拟辅助显示设备”会把中控画面镜像过去，中控上又叠着副屏的小窗，互相触发重画，能把系统拖到卡死，所以不用。
 *
 * 由 cockpit/tools/emu.py 通过 adb shell 启动：app_process / com.cockpitlab.screens.Screens cluster:1920x720/160 hud:480x240/160
 * 本机套接字 cockpit-screens，一行一条命令：list | shot 名字 | raw 名字 | quit。raw 是不压缩的 RGBA，自检里数像素用
 */
public final class Screens {
    private static final class One implements ImageReader.OnImageAvailableListener {
        final String role;
        final int w, h;
        final ImageReader reader;
        VirtualDisplay display;
        private Image last;
        private int frames;

        One(String role, int w, int h) {
            this.role = role;
            this.w = w;
            this.h = h;
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
        }

        @Override public synchronized void onImageAvailable(ImageReader r) {
            Image i = r.acquireLatestImage();
            if (i == null) return;
            if (last != null) last.close();
            last = i;
            frames++;
        }

        synchronized Bitmap shot() {
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            if (last == null) { b.eraseColor(0xFF000000); return b; }
            b.copyPixelsFromBuffer(raw());
            return b;
        }

        synchronized ByteBuffer raw() {
            ByteBuffer dst = ByteBuffer.allocate(w * h * 4);
            if (last == null) return dst;
            Image.Plane p = last.getPlanes()[0];
            ByteBuffer src = p.getBuffer();
            byte[] row = new byte[w * 4];
            for (int y = 0; y < h; y++) {
                src.position(y * p.getRowStride());
                src.get(row);
                dst.put(row);
            }
            src.rewind();
            dst.rewind();
            return dst;
        }

        synchronized String line() { return role + " " + display.getDisplay().getDisplayId() + " " + w + "x" + h + " " + frames; }
    }

    private static final List<One> ALL = new ArrayList<One>();

    public static void main(String[] a) throws Exception {
        Looper.prepareMainLooper();
        HandlerThread t = new HandlerThread("frames");
        t.start();
        Handler on = new Handler(t.getLooper());
        // shell 身份没有应用上下文，系统只核对包名和身份是不是一致
        ContextWrapper shell = new ContextWrapper(null) { @Override public String getPackageName() { return "com.android.shell"; } };
        Class<?> g = Class.forName("android.hardware.display.DisplayManagerGlobal");
        Object dm = g.getMethod("getInstance").invoke(null);
        java.lang.reflect.Method make = g.getMethod("createVirtualDisplay", android.content.Context.class, MediaProjection.class, String.class,
                int.class, int.class, int.class, Surface.class, int.class, VirtualDisplay.Callback.class, Handler.class, String.class);
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
        for (String s : a) {
            String[] p = s.split("[:x/]");
            One o = new One(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            o.reader.setOnImageAvailableListener(o, on);
            // 猛龙实车上几块副屏都叫这个名字，应用不能靠名字分辨仪表和 HUD
            o.display = (VirtualDisplay) make.invoke(dm, shell, null, "HDMI 屏幕", o.w, o.h, Integer.parseInt(p[3]), o.reader.getSurface(), flags, null, null, null);
            if (o.display == null) throw new IllegalStateException("造不出 " + s);
            ALL.add(o);
            System.out.println(o.line());
        }
        LocalServerSocket ss = new LocalServerSocket("cockpit-screens");
        while (true) {
            LocalSocket s = ss.accept();
            try { serve(s); }
            catch (Exception e) { System.out.println(e); }
            finally { s.close(); }
        }
    }

    private static void serve(LocalSocket s) throws Exception {
        String l = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8")).readLine();
        OutputStream o = s.getOutputStream();
        if (l == null) return;
        if (l.equals("quit")) { s.close(); System.exit(0); }
        for (One x : ALL) {
            if (l.equals("list")) o.write((x.line() + "\n").getBytes("UTF-8"));
            else if (l.equals("shot " + x.role)) x.shot().compress(Bitmap.CompressFormat.PNG, 100, o);
            else if (l.equals("raw " + x.role)) o.write(x.raw().array());
        }
        o.flush();
    }
}
