package com.cockpitlab.car;

import android.Manifest;
import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.display.DisplayManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.InputDevice;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebView;

import com.cockpitlab.core.cap.Capture;
import com.cockpitlab.core.cap.Mask;
import com.cockpitlab.core.cap.Peers;
import com.cockpitlab.core.json.Json;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** 普通应用在车机安卓上能读到的参数，全部只读。读不到的那一项自己记原因，不影响下一项。 */
final class Collect {
    private final App app;
    private final AndroidPlatform pf;

    Collect(App app, AndroidPlatform pf) { this.app = app; this.pf = pf; }

    void all(Capture.Shelf s) {
        s.put("android/displays.txt", "显示屏", 10, this::displays);
        s.put("android/window.txt", "窗口和边距", 10, this::window);
        s.put("android/build.txt", "系统版本", 10, this::build);
        s.put("android/getprop.txt", "系统属性", 15, o -> props(o));
        s.put("android/features.txt", "系统特性", 10, this::features);
        s.put("android/settings.txt", "系统设置", 20, this::settings);
        s.put("android/dimens.txt", "系统界面尺寸", 15, this::dimens);
        s.put("android/packages.txt", "装了哪些应用", 60, this::packages);
        s.put("android/launcher.txt", "桌面和入口", 20, this::launcher);
        s.put("android/services.txt", "系统服务", 15, this::services);
        s.put("android/audio.txt", "音频", 10, this::audio);
        s.put("android/input.txt", "按键和触摸", 10, this::input);
        s.put("android/sensors.txt", "传感器", 10, this::sensors);
        s.put("android/network.txt", "网络", 10, this::network);
        s.put("android/cameras.txt", "摄像头清单", 15, this::cameras);
        s.put("android/gl.txt", "显卡", 15, this::gl);
        s.put("android/codecs.txt", "解码器", 15, this::codecs);
        s.put("android/proc.txt", "内核和内存", 10, this::proc);
        s.put("android/drm.txt", "显示接口", 10, o -> tree(o, new File("/sys/class/drm"), 1, true));
        s.put("android/car-config.txt", "车型配置", 15, this::carConfig);
        for (String d : new String[]{"/vendor/etc", "/system/etc", "/product/etc", "/odm/etc", "/oem", "/system/fonts", "/system/app", "/system/priv-app", "/system/framework", "/vendor/app", "/system/media"})
            s.put("android/ls" + d + ".txt", "目录 " + d, 25, o -> walk(o, new File(d), 0, new int[]{12000}));
        configs(s);
        new PropScan(app).collect(s);
    }

    // ------------------------------------------------------------ 屏幕

    private void displays(Capture.Sheet o) throws IOException {
        DisplayManager dm = app.getSystemService(DisplayManager.class);
        for (Display d : dm.getDisplays()) {
            Point real = new Point(), size = new Point();
            d.getRealSize(real);
            d.getSize(size);
            DisplayMetrics r = new DisplayMetrics(), m = new DisplayMetrics();
            d.getRealMetrics(r);
            d.getMetrics(m);
            o.line("== 屏 " + d.getDisplayId() + " " + d.getName());
            o.line("real " + real.x + "x" + real.y + " size " + size.x + "x" + size.y + " dpi " + r.densityDpi + " density " + r.density + " xdpi " + r.xdpi + " ydpi " + r.ydpi + " app " + m.widthPixels + "x" + m.heightPixels);
            o.line("state " + d.getState() + " rotation " + d.getRotation() + " fps " + d.getRefreshRate() + " flags 0x" + Integer.toHexString(d.getFlags()) + flags(d.getFlags()) + " valid " + d.isValid());
            for (Display.Mode x : d.getSupportedModes()) o.line("mode " + x);
            o.line("hdr " + d.isHdr() + " wideColor " + d.isWideColorGamut());
            // toString 里有系统内部的完整描述：来源、地址、所属应用、固定编号
            o.line(d.toString());
            o.line("");
        }
        o.line("presentation 类：" + dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).length + " 块");
    }

    private static String flags(int f) {
        StringBuilder b = new StringBuilder(" (");
        if ((f & Display.FLAG_SUPPORTS_PROTECTED_BUFFERS) != 0) b.append("protected ");
        if ((f & Display.FLAG_SECURE) != 0) b.append("secure ");
        if ((f & Display.FLAG_PRIVATE) != 0) b.append("private ");
        if ((f & Display.FLAG_PRESENTATION) != 0) b.append("presentation ");
        if ((f & Display.FLAG_ROUND) != 0) b.append("round ");
        return b.append(")").toString();
    }

    /** 布局信息要在界面线程上量，这里排队去问 */
    private void window(Capture.Sheet o) throws Exception {
        Resources r = app.getResources();
        o.line("config " + r.getConfiguration());
        o.line("metrics " + r.getDisplayMetrics());
        o.line("uiMode " + app.getSystemService(UiModeManager.class).getCurrentModeType() + " night " + app.getSystemService(UiModeManager.class).getNightMode());
        List<String> l = app.cockpit().onUi(() -> {
            List<String> a = new ArrayList<>();
            Activity x = pf.activity;
            if (x == null) { a.add("应用不在前台，量不到窗口"); return a; }
            View v = x.getWindow().getDecorView();
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            Rect f = new Rect();
            v.getWindowVisibleDisplayFrame(f);
            a.add("decor " + v.getWidth() + "x" + v.getHeight() + " @" + at[0] + "," + at[1] + " visible " + f);
            View c = x.findViewById(android.R.id.content);
            c.getLocationOnScreen(at);
            a.add("content " + c.getWidth() + "x" + c.getHeight() + " @" + at[0] + "," + at[1]);
            WindowInsets w = v.getRootWindowInsets();
            a.add("insets " + w);
            a.add("display " + x.getWindowManager().getDefaultDisplay().getDisplayId() + " params " + x.getWindow().getAttributes());
            a.add("multiWindow " + x.isInMultiWindowMode() + " task " + x.getTaskId());
            return a;
        });
        for (String s : l) o.line(s);
    }

    /** 系统界面自己用的尺寸和开关，仿真里排版要对得上 */
    private void dimens(Capture.Sheet o) throws IOException {
        Resources r = Resources.getSystem();
        for (String[] k : new String[][]{{"dimen", "dimen"}, {"bool", "bool"}, {"integer", "integer"}, {"string", "string"}}) {
            for (Field f : fields("com.android.internal.R$" + k[0])) {
                String n = f.getName();
                if (!n.matches(".*(status_bar|navigation_bar|system_bar|car_|display|density|brightness|hud|cluster|round|cutout|config_sf|decor|vsync|refresh|multi|freeform|rotation).*")) continue;
                try {
                    int id = f.getInt(null);
                    String v = k[1].equals("dimen") ? String.valueOf(r.getDimension(id)) : k[1].equals("bool") ? String.valueOf(r.getBoolean(id)) : k[1].equals("integer") ? String.valueOf(r.getInteger(id)) : r.getString(id);
                    o.line(k[1] + " " + n + " = " + Mask.value(n, v));
                } catch (IllegalAccessException | RuntimeException e) { /* 类型对不上的跳过 */ }
            }
        }
        for (String n : new String[]{"status_bar_height", "navigation_bar_height", "navigation_bar_width"}) {
            int id = r.getIdentifier(n, "dimen", "android");
            if (id != 0) o.line("dimen " + n + " = " + r.getDimensionPixelSize(id) + " px");
        }
    }

    private static Field[] fields(String cls) {
        try { return Class.forName(cls).getDeclaredFields(); } catch (ClassNotFoundException e) { return new Field[0]; }
    }

    private void gl(Capture.Sheet o) throws IOException {
        EGLDisplay d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2], n = new int[1], x = new int[1];
        EGL14.eglInitialize(d, v, 0, v, 1);
        EGLConfig[] c = new EGLConfig[1];
        EGL14.eglChooseConfig(d, new int[]{EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE}, 0, c, 0, 1, n, 0);
        EGLContext k = EGL14.eglCreateContext(d, c[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        EGLSurface s = EGL14.eglCreatePbufferSurface(d, c[0], new int[]{EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE}, 0);
        try {
            EGL14.eglMakeCurrent(d, s, s, k);
            o.line("egl " + v[0] + "." + v[1] + " " + EGL14.eglQueryString(d, EGL14.EGL_VENDOR));
            o.line("egl ext " + EGL14.eglQueryString(d, EGL14.EGL_EXTENSIONS));
            o.line("renderer " + GLES20.glGetString(GLES20.GL_RENDERER));
            o.line("vendor " + GLES20.glGetString(GLES20.GL_VENDOR));
            o.line("version " + GLES20.glGetString(GLES20.GL_VERSION));
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, x, 0);
            o.line("max texture " + x[0]);
            o.line("ext " + GLES20.glGetString(GLES20.GL_EXTENSIONS));
        } finally {
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(d, s);
            EGL14.eglDestroyContext(d, k);
            EGL14.eglReleaseThread();
        }
    }

    // ------------------------------------------------------------ 系统

    private void build(Capture.Sheet o) throws IOException {
        for (Class<?> k : new Class<?>[]{Build.class, Build.VERSION.class}) for (Field f : k.getFields()) {
            if (!Modifier.isStatic(f.getModifiers())) continue;
            try {
                Object v = f.get(null);
                o.line(k.getSimpleName() + "." + f.getName() + " = " + Mask.value(f.getName(), v instanceof Object[] ? Arrays.toString((Object[]) v) : String.valueOf(v)));
            } catch (IllegalAccessException | RuntimeException e) { /* SERIAL 不让读，也不需要 */ }
        }
        o.line("locale " + Locale.getDefault() + " cpu " + Runtime.getRuntime().availableProcessors() + " uid " + Process.myUid());
        PackageInfo w = WebView.getCurrentWebViewPackage();
        o.line("webview " + (w == null ? "没有" : w.packageName + " " + w.versionName));
    }

    private static void props(Capture.Sheet o) throws IOException {
        for (String l : exec("getprop")) {
            int k = l.indexOf("]: [");
            o.line(k > 0 && Mask.secret(l.substring(1, k)) ? l.substring(0, k) + "]: [<已隐藏>]" : l);
        }
    }

    /** 跑系统自带的只读小工具。命令写死在代码里，不接受外面传进来的 */
    static List<String> exec(String... cmd) throws IOException {
        java.lang.Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        try {
            p.getOutputStream().close();
            List<String> a = new ArrayList<>();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            for (String l; (l = r.readLine()) != null; ) a.add(l);
            return a;
        } finally { p.destroy(); }
    }

    private void features(Capture.Sheet o) throws IOException {
        PackageManager pm = app.getPackageManager();
        List<String> a = new ArrayList<>();
        for (FeatureInfo f : pm.getSystemAvailableFeatures()) a.add(f.name == null ? "gles " + f.getGlEsVersion() : f.name + (f.version > 0 ? " " + f.version : ""));
        String[] l = pm.getSystemSharedLibraryNames();
        if (l != null) for (String s : l) a.add("library " + s);
        Collections.sort(a);
        for (String s : a) o.line(s);
    }

    private void settings(Capture.Sheet o) throws IOException {
        for (String t : new String[]{"system", "global", "secure"}) {
            o.line("== " + t);
            Map<String, String> m = table(app, t);
            if (m == null) o.line("读不了");
            else for (Map.Entry<String, String> e : m.entrySet()) o.line(e.getKey() + " = " + Mask.value(e.getKey(), e.getValue()));
        }
    }

    static Map<String, String> table(Context c, String t) {
        try (Cursor k = c.getContentResolver().query(Uri.parse("content://settings/" + t), new String[]{"name", "value"}, null, null, null)) {
            if (k == null) return null;
            Map<String, String> m = new TreeMap<>();
            while (k.moveToNext()) if (k.getString(0) != null) m.put(k.getString(0), k.getString(1));
            return m;
        } catch (RuntimeException e) { return null; }
    }

    private void packages(Capture.Sheet o) throws IOException {
        PackageManager pm = app.getPackageManager();
        List<ApplicationInfo> all = pm.getInstalledApplications(0);
        Collections.sort(all, (a, b) -> a.packageName.compareTo(b.packageName));
        o.line("共 " + all.size() + " 个");
        for (ApplicationInfo a : all) {
            boolean sys = (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            PackageInfo p = info(pm, a.packageName, PackageManager.GET_PERMISSIONS);
            o.line("");
            o.line("== " + a.packageName + " " + (p == null ? "" : p.versionName + " (" + p.versionCode + ")") + (sys ? " 系统" : " 用户装的") + (a.enabled ? "" : " 停用") + " uid " + a.uid
                    + (p != null && p.sharedUserId != null ? " " + p.sharedUserId : "") + " target " + a.targetSdkVersion + " " + a.sourceDir + " " + new File(a.sourceDir).length());
            CharSequence n = a.loadLabel(pm);
            if (!a.packageName.contentEquals(n)) o.line("  名字 " + n);
            // 用户自己装的应用只记有这么一个，不翻里面
            if (!sys) continue;
            if (p != null && p.requestedPermissions != null) {
                StringBuilder b = new StringBuilder();
                for (String x : p.requestedPermissions) if (x.contains("car") || x.contains("CAR") || x.contains("gwm") || x.contains("DISPLAY") || x.contains("OVERLAY")) b.append(' ').append(x);
                if (b.length() > 0) o.line("  要的权限" + b);
            }
            // 分开问，免得一个应用组件太多，整个超过跨进程能传的大小
            part(o, "  活动", info(pm, a.packageName, PackageManager.GET_ACTIVITIES));
            part(o, "  服务", info(pm, a.packageName, PackageManager.GET_SERVICES));
            part(o, "  广播", info(pm, a.packageName, PackageManager.GET_RECEIVERS));
            part(o, "  数据", info(pm, a.packageName, PackageManager.GET_PROVIDERS));
        }
    }

    private static PackageInfo info(PackageManager pm, String p, int f) {
        try { return pm.getPackageInfo(p, f | PackageManager.MATCH_DISABLED_COMPONENTS); }
        catch (PackageManager.NameNotFoundException | RuntimeException e) { return null; }
    }

    /** 只记对外开放的组件，和车有关的才值得看 */
    private static void part(Capture.Sheet o, String what, PackageInfo p) throws IOException {
        if (p == null) return;
        ComponentInfo[] a = p.activities != null ? p.activities : p.services != null ? p.services : p.receivers != null ? p.receivers : p.providers;
        if (a == null) return;
        for (ComponentInfo c : a) {
            if (!c.exported) continue;
            String need = c instanceof ServiceInfo ? ((ServiceInfo) c).permission : c instanceof ActivityInfo ? ((ActivityInfo) c).permission
                    : c instanceof ProviderInfo ? ((ProviderInfo) c).authority + " 读 " + ((ProviderInfo) c).readPermission : null;
            o.line(what + " " + c.name + (need == null ? "" : " 要 " + need));
        }
    }

    private void launcher(Capture.Sheet o) throws IOException {
        PackageManager pm = app.getPackageManager();
        for (String c : new String[]{Intent.CATEGORY_HOME, "android.intent.category.SECONDARY_HOME", Intent.CATEGORY_CAR_DOCK, Intent.CATEGORY_LAUNCHER, "android.car.intent.category.CLUSTER"}) {
            o.line("== " + c);
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(c), 0))
                o.line(r.activityInfo.packageName + "/" + r.activityInfo.name + " 优先级 " + r.priority + " 启动方式 " + r.activityInfo.launchMode + " " + r.loadLabel(pm));
        }
    }

    /**
     * 只列名字。绝不去拿这些服务，更不向它们发任何消息：车厂有的服务会查对方在不在白名单，不在就让整机重启。
     * 系统自带的 service list 会挨个问一遍接口名，所以也不能用。
     */
    private void services(Capture.Sheet o) throws IOException {
        try {
            String[] a = (String[]) Class.forName("android.os.ServiceManager").getMethod("listServices").invoke(null);
            if (a == null) { o.line("系统不让列"); return; }
            for (String s : a) o.line(s);
        } catch (ReflectiveOperationException e) { o.line("系统不让列：" + e); }
    }

    private void audio(Capture.Sheet o) throws IOException {
        AudioManager m = app.getSystemService(AudioManager.class);
        for (AudioDeviceInfo d : m.getDevices(AudioManager.GET_DEVICES_ALL))
            o.line((d.isSink() ? "出 " : "入 ") + d.getId() + " 类型 " + d.getType() + " " + d.getProductName() + " 采样率 " + Arrays.toString(d.getSampleRates()) + " 声道 " + Arrays.toString(d.getChannelCounts()));
        for (int i = 0; i < 12; i++) try { o.line("音量 " + i + " = " + m.getStreamVolume(i) + "/" + m.getStreamMaxVolume(i)); } catch (RuntimeException e) { /* 没有这一路 */ }
        o.line("mode " + m.getMode() + " fixed " + m.isVolumeFixed() + " rate " + m.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE));
    }

    private void input(Capture.Sheet o) throws IOException {
        for (int id : InputDevice.getDeviceIds()) { InputDevice d = InputDevice.getDevice(id); if (d != null) for (String l : d.toString().split("\n")) o.line(l); }
    }

    private void sensors(Capture.Sheet o) throws IOException {
        for (Sensor s : app.getSystemService(SensorManager.class).getSensorList(Sensor.TYPE_ALL)) o.line(s.toString());
    }

    private void network(Capture.Sheet o) throws IOException {
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            StringBuilder b = new StringBuilder(n.getName() + (n.isUp() ? " up" : " down") + " mtu " + n.getMTU());
            // 只留内网地址，公网地址能看出人在哪
            for (InetAddress a : Collections.list(n.getInetAddresses())) b.append(' ').append(a.isSiteLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.getHostAddress().startsWith("193.18.") ? a.getHostAddress() : "<其他地址>");
            o.line(b.toString());
        }
        file(o, new File("/proc/net/route"));
        file(o, new File("/proc/net/arp"));
        // 哪些应用连着 QNX、连的哪个端口。只看这张表，不去连；连车外的不记
        PackageManager pm = app.getPackageManager();
        o.line("== 和 QNX 的连接");
        for (String f : new String[]{"/proc/net/tcp", "/proc/net/tcp6"}) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
                for (String l; (l = r.readLine()) != null; ) {
                    Peers.Row p = Peers.of(l);
                    if (p != null) o.line("uid " + p.uid + " " + pm.getNameForUid(p.uid) + " " + Arrays.toString(pm.getPackagesForUid(p.uid)) + " " + p);
                }
            } catch (IOException e) { o.line("读不了：" + e.getMessage()); }
        }
        // 只要正在等别人来连的端口。正在和谁通信不用知道
        for (String f : new String[]{"/proc/net/tcp", "/proc/net/tcp6"}) {
            o.line("== " + f + " 监听");
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
                for (String l; (l = r.readLine()) != null; ) if (l.matches("\\s*\\d+: \\S+ \\S+ 0A .*")) o.line(l.trim().replaceAll("^\\d+: (\\S+) .*", "$1"));
            } catch (IOException e) { o.line("读不了：" + e.getMessage()); }
        }
    }

    /** 只问系统有哪几路、各是什么规格，不打开 */
    private void cameras(Capture.Sheet o) throws IOException {
        CameraManager m = app.getSystemService(CameraManager.class);
        String[] ids;
        try { ids = m.getCameraIdList(); } catch (CameraAccessException | RuntimeException e) { o.line("问不到：" + e); return; }
        o.line("共 " + ids.length + " 路，权限 " + (pf.granted(Manifest.permission.CAMERA) ? "有" : "没有"));
        for (String id : ids) {
            o.line("== 摄像头 " + id);
            try {
                CameraCharacteristics c = m.getCameraCharacteristics(id);
                for (CameraCharacteristics.Key<?> k : c.getKeys()) {
                    Object v = c.get(k);
                    String s = v == null ? "null" : v.getClass().isArray() ? array(v) : v.toString();
                    o.line(k.getName() + " = " + (s.length() > 1200 ? s.substring(0, 1200) + "…" : s));
                }
            } catch (CameraAccessException | RuntimeException e) { o.line("问不到：" + e); }
        }
    }

    private static String array(Object a) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0, n = Math.min(200, Array.getLength(a)); i < n; i++) b.append(i == 0 ? "" : ", ").append(Array.get(a, i));
        return b.append(']').toString();
    }

    private void codecs(Capture.Sheet o) throws IOException {
        for (MediaCodecInfo c : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) o.line((c.isEncoder() ? "编 " : "解 ") + c.getName() + " " + Arrays.toString(c.getSupportedTypes()));
    }

    private void proc(Capture.Sheet o) throws IOException {
        for (String f : new String[]{"version", "cpuinfo", "meminfo", "mounts", "cmdline", "filesystems"}) file(o, new File("/proc/" + f));
    }

    /** 看看系统属性里有哪些和车有关的，单独挑出来，省得在几千行里找 */
    private void carConfig(Capture.Sheet o) throws IOException {
        for (String l : exec("getprop")) {
            int k = l.indexOf("]: [");
            if (k > 0 && !Mask.secret(l.substring(1, k)) && l.toLowerCase(Locale.ROOT).matches(".*(car|gwm|vehicle|hud|cluster|meter|display|screen|lcd|qnx|hypervisor|config|project|model|tank|p0\\d|variant).*")) o.line(l);
        }
    }

    // ------------------------------------------------------------ 文件

    private static void file(Capture.Sheet o, File f) throws IOException {
        o.line("== " + f);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            int n = 0;
            for (String l; (l = r.readLine()) != null && n++ < 3000; ) o.line(l);
        } catch (IOException e) { o.line("读不了：" + e.getMessage()); }
    }

    private static void walk(Capture.Sheet o, File d, int depth, int[] left) throws IOException {
        File[] a = d.listFiles();
        if (a == null) { if (depth == 0) o.line("打不开"); return; }
        Arrays.sort(a);
        for (File f : a) {
            if (left[0]-- <= 0) return;
            boolean dir = f.isDirectory();
            o.line((dir ? "d " : "- ") + f.length() + " " + f.getPath());
            if (dir && depth < 5 && f.getCanonicalPath().equals(f.getAbsolutePath())) walk(o, f, depth + 1, left);
        }
    }

    /** 显示接口的小文件：接了没有、支持哪些分辨率 */
    private static void tree(Capture.Sheet o, File d, int depth, boolean read) throws IOException {
        File[] a = d.listFiles();
        if (a == null) { o.line("打不开 " + d); return; }
        for (File f : a) {
            o.line(f.getPath());
            if (read) for (String n : new String[]{"status", "modes", "enabled", "dpms"}) { File x = new File(f, n); if (x.canRead()) file(o, x); }
        }
    }

    private static final String[] WANT = {"display", "screen", "hud", "cluster", "car", "vehicle", "audio_policy", "mixer", "media_codecs", "media_profiles", "sensor", "gnss", "gps", "layout", "resolution", "panel", "signal",
            "config", "product", "variant", "overlay", "excluded", "sysconfig", "permission", "privapp", "fonts", "hwcomposer", "graphics", "thermal", "gwm", "theme", "power"};

    /** 系统分区里的配置文件，公开可读的那些 */
    private static void configs(Capture.Shelf s) {
        List<File> a = new ArrayList<>();
        for (String d : new String[]{"/vendor/etc", "/product/etc", "/odm/etc", "/oem", "/system/etc"}) find(new File(d), 0, a);
        long total = 0;
        int n = 0;
        for (File f : a) {
            if (!s.on() || n++ > 260 || (total += f.length()) > 5 << 20) return;
            s.put("android/files" + f.getPath(), "文件 " + f.getPath(), 10, o -> copy(o, f));
        }
    }

    private static void find(File d, int depth, List<File> out) {
        File[] a = d.listFiles();
        if (a == null) return;
        Arrays.sort(a);
        for (File f : a) {
            String p = f.getPath().toLowerCase(Locale.ROOT);
            if (f.isDirectory()) { if (depth < 4 && !p.contains("firmware") && !p.contains("security") && !p.contains("cacerts")) find(f, depth + 1, out); continue; }
            if (f.length() == 0 || f.length() > 300 << 10 || !f.canRead() || !p.matches(".*\\.(xml|conf|cfg|ini|json|txt|prop|rc|csv)") || p.matches(".*(wifi|wpa|cert|key|license|notice|hosts|seccomp|apns).*")) continue;
            for (String w : WANT) if (p.contains(w)) { out.add(f); break; }
        }
    }

    private static void copy(Capture.Sheet o, File f) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) { for (String l; (l = r.readLine()) != null; ) o.line(l); }
    }

    // ------------------------------------------------------------ 补采

    /** “file 路径”读一个文件，“dir 路径”列目录，“prop 0x编号”读车辆属性，“props”重新扫一遍属性 */
    boolean extra(String l, Capture.Sheet o) throws Exception {
        if (l.equals("props")) { if (o != null) new PropScan(app).sweep(o); return true; }
        if (l.matches("prop 0x[0-9a-fA-F]{8}( \\d{1,9})?")) {
            if (o != null) { String[] p = l.split(" "); new PropScan(app).one(o, (int) Long.parseLong(p[1].substring(2), 16), p.length > 2 ? Integer.parseInt(p[2]) : 0); }
            return true;
        }
        if (!l.matches("(file|dir) /[^\\s]{1,200}") || (l + "/").contains("/../")) return false;
        File f = new File(l.substring(l.indexOf('/')));
        // 只看系统分区。用户的文件、别的应用的数据、内核接口都不在这里读
        if (!f.getPath().matches("/(system|vendor|product|odm|oem|sys/class/(drm|graphics|backlight)|proc/(version|cpuinfo|meminfo|mounts|net/[a-z0-9]+))(/.*)?")) return false;
        if (o == null) return true;
        if (l.startsWith("dir ")) { walk(o, f, 0, new int[]{20000}); return true; }
        byte[] b = head(f, 8 << 20);
        // 有零字节的当二进制，原样存
        boolean text = true;
        for (int i = 0; i < b.length && i < 4096; i++) if (b[i] == 0) text = false;
        if (text) copy(o, f); else o.bytes(b, b.length);
        return true;
    }

    private static byte[] head(File f, int max) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] k = new byte[32768];
            for (int n; b.size() < max && (n = in.read(k)) > 0; ) b.write(k, 0, n);
            return b.toByteArray();
        }
    }
}
