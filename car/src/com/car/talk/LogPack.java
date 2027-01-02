package com.car.talk;

import android.content.Context;

import com.car.talk.link.Clean;
import com.car.talk.link.Log;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 排查问题用的一包，手机来取、上报问题时才现做：
 * 车上各处的状态、车辆信号的流水、车外系统的日志、软件的操作记录和运行记录、检查结果、车机情况、车型配置、信号记忆库、黑匣子，开过仪表盘的还有座舱的报告和日志。
 * 每个文件都先从 {@link Clean} 过：通话短信、账号密码、位置坐标、车架号不带出去。
 */
final class LogPack {
    /** 上报最多收 8 MB，手机还要加上它自己的。座舱的日志、黑匣子放到这么大为止，黑匣子从新到旧 */
    private static final long ROOM = 6500 << 10;

    private LogPack() { }

    /** 要二三十秒，车外系统要一条条问；翻车外日志另开一条连接，同时做。@param say 上报问题时写的哪里不对，没有就是空 */
    static synchronized File make(Context c, String say) throws IOException {
        /* 车机直接上报和手机导出可能同时进行。给每次发送单独的文件，前一份读完以后由调用方删除。 */
        File f = File.createTempFile("report-", ".zip", c.getCacheDir());
        CarState car = Scenes.get(c).car();
        final Context app = c.getApplicationContext();
        FutureTask<String> dump = new FutureTask<String>(new Callable<String>() { @Override public String call() { return CarDump.text(); } });
        FutureTask<String> deep = new FutureTask<String>(new Callable<String>() { @Override public String call() { return CarProbe.deepReport(app, VehicleMonitor.vendorSummary()); } });
        new Thread(dump, "car-dump").start();
        new Thread(deep, "car-probe").start();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            if (say.length() > 0) put(z, "哪里不对.txt", say + "\n");
            put(z, "车机/车辆状态.txt", car.parts());
            ByteArrayOutputStream acts = new ByteArrayOutputStream(), log = new ByteArrayOutputStream(), flow = new ByteArrayOutputStream();
            Log.copyActs(acts);
            put(z, "车机/操作记录.txt", acts.toString("UTF-8"));
            Log.copy(log);
            put(z, "车机/运行记录.txt", log.toString("UTF-8"));
            put(z, "车机/检查结果.txt", Diag.text(c));
            put(z, "车机/车机情况.txt", HeadUnit.text(c));
            put(z, "车机/车机指纹.json", CarProbe.fingerprintJson(c, Cars.now(c).id, VehicleMonitor.discoveredCount(), VehicleMonitor.toy()));
            try { put(z, "车机/深度探测.txt", deep.get(12, TimeUnit.SECONDS)); }
            catch (TimeoutException e) { deep.cancel(true); put(z, "车机/深度探测.txt", "深度探测超时未完成（12s）\n"); }
            catch (InterruptedException | ExecutionException e) { Log.w("LogPack", "深度探测没放进去: " + e); }
            for (Map.Entry<String, String> e : HeadUnit.sounds().entrySet()) put(z, "车机/声音配置/" + e.getKey(), e.getValue());
            CarState.copyFlow(flow);
            put(z, "车机/车辆信号记录.txt", flow.toString("UTF-8"));
            try { put(z, "车机/车外系统日志.txt", dump.get(30, TimeUnit.SECONDS)); }
            catch (TimeoutException e) { dump.cancel(true); put(z, "车机/车外系统日志.txt", "车外系统日志读取超时未完成（30s）\n"); }
            catch (InterruptedException | ExecutionException e) { Log.w("LogPack", "车外系统的日志没放进去: " + e); }
            try { put(z, "车机/车型配置.json", Cars.export(c, Cars.now(c).name, car.learned()).json().toString(1)); }
            catch (JSONException | IOException e) { Log.w("LogPack", "车型配置没放进去: " + e); }
            put(z, "车机/信号记忆库.json", Scenes.get(c).book().text());
            cockpit(c, z, f);
            List<File> all = new ArrayList<File>();
            for (String k : new String[]{BlackBox.LEARN, BlackBox.TRIAL, BlackBox.BOOT, BlackBox.LOCK}) all.addAll(BlackBox.list(k));
            Collections.sort(all, new Comparator<File>() { @Override public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); } });
            for (File s : all) {
                z.closeEntry();
                if (f.length() > ROOM) break;
                try (InputStream in = new FileInputStream(s)) { put(z, "车机/" + s.getName(), text(in)); }
            }
        } catch (IOException | RuntimeException e) { f.delete(); throw e; }
        return f;
    }

    /** 座舱的报告和日志。它在跑就让它现做一份；没在跑，只放它留下的日志。没开过仪表盘的什么也没有 */
    private static void cockpit(final Context c, ZipOutputStream z, File all) {
        File kept = new File(c.getFilesDir(), "cockpit/logs");
        if (!kept.isDirectory()) return;
        FutureTask<File> now = new FutureTask<File>(new Callable<File>() { @Override public File call() { return CockpitLink.get(c).report(); } });
        new Thread(now, "cockpit-report").start();
        File f = null;
        try { f = now.get(10, TimeUnit.SECONDS); } catch (TimeoutException | InterruptedException | ExecutionException e) { Log.w("LogPack", "座舱没有回答: " + e); }
        try {
            if (f == null) {
                File[] l = kept.listFiles();
                if (l != null) for (File x : l) if (all.length() < ROOM) try (InputStream in = new FileInputStream(x)) { put(z, "座舱/logs/" + x.getName(), com.cockpitlab.core.log.BlackBox.clean(text(in))); z.closeEntry(); }
                return;
            }
            try (ZipInputStream in = new ZipInputStream(new FileInputStream(f))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null && all.length() < ROOM; ) { put(z, "座舱/" + e.getName().replace("车机/", ""), text(in)); z.closeEntry(); }
            }
        } catch (IOException | RuntimeException e) { Log.w("LogPack", "座舱的日志没放进去: " + e); }
        finally { if (f != null) f.delete(); }
    }

    private static String text(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toString("UTF-8");
    }

    private static void put(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(Clean.file(name, text).getBytes("UTF-8"));
    }
}
