package com.car.talk.link;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;

/** 在独立的 JVM 里拦下所有 HTTPS。只使用内存中的响应，不能连外网。 */
public final class DownloadCheck {
    private static final String API = Down.API + "asset", WEB = Down.WEB + "asset", CNB = Down.CNB + "asset";
    private static final String SHA = "bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721";
    private static final AtomicInteger cnb = new AtomicInteger(), api = new AtomicInteger(), web = new AtomicInteger(), closed = new AtomicInteger();
    private static volatile String mode, range;
    private static volatile CountDownLatch waiting;
    /** 网上有什么：地址里带着前一个的，回答后一个；都对不上就是 404。asked 是问过的地址 */
    private static volatile String[] shelf = {};
    private static final java.util.Queue<String> asked = new java.util.concurrent.ConcurrentLinkedQueue<>();

    private static void shelf(String... all) { setup("shelf"); shelf = all; asked.clear(); }
    /** update.json 那样的 */
    private static String json(String ver) {
        return "{\"ver\":\"" + ver + "\",\"car\":" + one("car", ver) + ",\"phone\":" + one("phone", ver) + "}";
    }
    private static String one(String who, String ver) { return "{\"name\":\"" + Update.apk(who, ver) + "\",\"size\":6,\"sha\":\"" + SHA + "\",\"digest\":\"sha256:" + SHA + "\"}"; }
    private static String newest(boolean beta, String now) {
        try { return Update.newest(new Down(), "car", beta, now).optString("ver"); } catch (IOException e) { return "没问到"; }
    }

    private static void setup(String value) {
        mode = value;
        range = null;
        cnb.set(0); api.set(0); web.set(0); closed.set(0);
        waiting = new CountDownLatch(1);
    }

    private static class Fake extends HttpURLConnection {
        final String host;
        final boolean primary;
        final String scenario;
        volatile boolean stopped;
        Fake(URL url) {
            super(url);
            host = url.getHost();
            primary = host.equals("api.github.com") || host.equals("cnb.cool") && scenarioIsCnbSlow();
            scenario = mode;
            if (host.equals("cnb.cool")) cnb.incrementAndGet();
            else if (host.equals("api.github.com")) api.incrementAndGet();
            else web.incrementAndGet();
        }
        private static boolean scenarioIsCnbSlow() { return "cnb-slow".equals(mode); }
        @Override public void connect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public void disconnect() { stopped = true; closed.incrementAndGet(); }
        @Override public int getResponseCode() {
            range = getRequestProperty("Range");
            if (scenario.equals("shelf")) { asked.add(url.toString()); return answer() == null ? 404 : 200; }
            if (host.equals("cnb.cool") && scenario.equals("release")) return 404;
            return scenario.startsWith("range") ? 206 : 200;
        }
        private String answer() {
            for (int i = 0; i < shelf.length; i += 2) if (url.toString().contains(shelf[i])) return shelf[i + 1];
            return null;
        }
        @Override public String getHeaderField(String field) {
            if (field.equals("Content-Range")) return scenario.equals("range-bad") ? "bytes 3-5/7" : "bytes 3-5/6";
            return null;
        }
        @Override public InputStream getInputStream() throws IOException {
            if ((primary && scenario.equals("slow")) || (host.equals("cnb.cool") && scenario.equals("cnb-slow"))) {
                waiting.countDown();
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!stopped && System.nanoTime() < end) try { Thread.sleep(5); }
                catch (InterruptedException e) { throw new IOException(e); }
                throw new IOException("cancelled");
            }
            String bytes = scenario.equals("shelf") ? answer() : "abcdef";
            if (scenario.startsWith("range")) bytes = "def";
            if (scenario.equals("ignore-truncated")) bytes = "ab";
            if (scenario.equals("release") || scenario.equals("cnb-release")) {
                if (host.equals("api.github.com")) bytes = "{\"tag_name\":\"v1.10.6\",\"assets\":[]}";
                else bytes = "{\"ver\":\"1.10.6\",\"phone\":{\"name\":\"CarTalk-phone-1.10.6.apk\",\"size\":6,\"sha\":\"" + SHA + "\"}}";
            }
            return new ByteArrayInputStream(bytes.getBytes(StandardCharsets.UTF_8));
        }
    }

    static void check(boolean ok, String note) {
        if (!ok) throw new AssertionError(note);
        System.out.println("  通过  " + note);
    }

    private static String text(File f) throws Exception { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
    private static void partial(File f) throws Exception { Files.write(f.toPath(), "abc".getBytes(StandardCharsets.UTF_8)); }
    private static void reject(File f) throws Exception {
        try { new Down().get(API, WEB, f, 6); throw new AssertionError("错误的附件被接受"); }
        catch (IOException expected) { check(text(f).equals("abc"), "范围或长度错误时保留已有进度 " + mode); }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("== 更新与下载");
        URL.setURLStreamHandlerFactory(proto -> new URLStreamHandler() {
            @Override protected HttpURLConnection openConnection(URL u) {
                if (!Down.ours(u)) throw new AssertionError("不应连接站外");
                return new Fake(u);
            }
        });
        check(Update.legacy(true, 10801) && !Update.legacy(true, 10810) && !Update.legacy(false, 10801)
                && !Update.legacy(true, 0), "旧包热更新才提示换包，1.8.1 及已覆盖安装的用户不受影响");
        check(Down.ours(new URL(API)) && Down.ours(new URL("https://release-assets.githubusercontent.com/a"))
                && Down.ours(new URL(CNB)) && Down.ours(new URL("https://asset.cnb.cool/assets/t/abc"))
                && !Down.ours(new URL("https://github.com.example.org/a")) && !Down.ours(new URL("http://github.com/a"))
                && !Down.ours(new URL("https://github.com:8080/a")) && !Down.ours(new URL("https://cnb.cool.example.org/a"))
                && !Down.ours(new URL("http://cnb.cool/a")) && !Down.ours(new URL("https://cnb.cool:8080/a")), "更新只允许官方和 CNB 镜像 HTTPS 地址");
        File part = File.createTempFile("download-check", ".part");
        try {
            setup("normal");
            new Down().get(API, WEB, part, 6);
            check(api.get() == 1 && web.get() == 0 && Down.sha(part).equals(SHA), "首选入口畅通只取一次，文件摘要正确");
            setup("slow");
            Files.write(part.toPath(), new byte[0]);
            long t = System.nanoTime();
            new Down().get(API, WEB, part, 6);
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t);
            check(web.get() == 1 && elapsed < 4000 && closed.get() >= 2 && text(part).equals("abcdef"),
                    "主入口首字节卡住，副入口接手，两个连接都释放，耗时 " + elapsed + "ms");
            setup("range");
            partial(part);
            new Down().get(API, WEB, part, 6);
            check("bytes=3-".equals(range) && text(part).equals("abcdef"), "206 响应从正确位置续传");
            setup("range-bad"); partial(part); reject(part);
            setup("ignore-truncated"); reject(part);
            setup("ignore");
            new Down().get("", WEB, part, 6);
            check(text(part).equals("abcdef"), "没有 API 地址且只返回整包也不重复追加");
            setup("cnb-release");
            JSONObject cf = Update.find(new Down(), "phone", "1.10.6");
            check(cf.getString("ver").equals("1.10.6") && cnb.get() == 1 && api.get() == 0 && web.get() == 0, "CNB 镜像畅通时优先走 CNB，不连 GitHub");
            setup("cnb-slow");
            Files.write(part.toPath(), new byte[0]);
            long ct = System.nanoTime();
            new Down().get(part, 6, CNB, API, WEB);
            long celapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ct);
            check(cnb.get() == 1 && api.get() == 1 && web.get() == 0 && celapsed < 4000 && text(part).equals("abcdef"),
                    "CNB 首字节卡住时自动回退 GitHub，耗时 " + celapsed + "ms");
            setup("release");
            JSONObject f = Update.find(new Down(), "phone", "1.10.6");
            check(f.getString("ver").equals("1.10.6") && cnb.get() == 1 && api.get() == 1 && web.get() == 1, "CNB 404 且接口缺少附件时从官方发布清单取得同版安装信息");
            boolean wrong = false;
            try { Update.find(new Down(), "phone", "1.10.7"); } catch (IOException ok) { wrong = true; }
            check(wrong, "指定版本不符时拒绝安装");

            System.out.println("== 内测的那条线");
            String STABLE = "releases/latest", TEST = "beta-latest";
            shelf(STABLE, json("1.10.11"), TEST, json("1.99.3"));
            check(newest(false, "1.10.10").equals("1.10.11") && asked.stream().noneMatch(x -> x.contains("beta")), "装着正式版的只问正式版，问都不问内测的");
            check(newest(true, "1.99.2").equals("1.99.3"), "装着内测版的，正式版还是旧的时候拿内测的新版");
            shelf(STABLE, json("2.0.0"), TEST, json("1.99.3"));
            check(newest(true, "1.99.3").equals("2.0.0"), "正式版发布了，装着内测版的换成正式版");
            shelf(STABLE, json("1.99.3"), TEST, json("1.99.3"));
            check(newest(false, "1.10.10").equals("没问到"), "内测版被误标成最新的，装着正式版的也不要它");
            shelf(STABLE, json("1.10.10"));
            check(newest(true, "1.99.3").equals("没问到"), "内测的没问到、正式的又没有新的：照实说没问到，不说已是最新");
            shelf(TEST, json("1.99.4"));
            check(newest(true, "1.99.3").equals("1.99.4"), "正式的没问到，内测的有新的：照样更新");
            shelf("releases/tags/" + TEST, "{\"tag_name\":\"beta-latest\",\"body\":\"说明\",\"assets\":[" + one("car", "1.99.9") + "," + one("phone", "1.99.9") + "," + one("phone", "1.99.10") + "," + one("car", "1.99.10") + "]}");
            JSONObject top = Update.find(new Down(), "car", TEST);
            check(top.getString("ver").equals("1.99.10") && top.getJSONObject("car").getString("name").equals(Update.apk("car", "1.99.10")) && top.getJSONObject("phone").getString("name").equals(Update.apk("phone", "1.99.10")),
                    "从接口问内测的：前几次的安装包还在，拿最新的那一版");
            shelf("releases/download/" + TEST + "/beta.json", json("1.99.3"));
            check(Update.find(new Down(), "car", "1.99.3").getString("ver").equals("1.99.3"), "内测版重新下载自己：也在那一个发布里找");
            check(Update.page("phone", "1.99.3").endsWith("/releases/download/beta-latest/car-megaphone-phone-1.99.3.apk") && Update.page("phone", "1.10.10").endsWith("/releases/download/v1.10.10/car-megaphone-phone-1.10.10.apk"), "扫码下载手机端的地址，两种版本各在各的地方");
            /* 左边就是 tools/version_test.sh 里发布页上的样子 */
            check(Update.plain("【网盘/\\~ab12\\~:/<https://a.example/s/0c>】\r\n\r\n1. 谢谢@\u200b甲、@\u200b乙\n\n2. 看<https://b.example/c/d_e>。再说\n\n说完了\n\n- 一\n- 二\n\n2.0.0 内测 1 的改动：\n\n- 三\n")
                    .equals("【网盘/~ab12~:/https://a.example/s/0c】\n1. 谢谢@甲、@乙\n2. 看https://b.example/c/d_e。再说\n说完了\n- 一\n- 二\n\n2.0.0 内测 1 的改动：\n- 三")
                    && Update.plain("- 甲 < 乙\n- 丙").equals("- 甲 < 乙\n- 丙"), "从发布页取来的说明，弹窗里显示原来的字");
            check(AppVersion.show("1.99.3").equals("2.0.0 内测 3") && AppVersion.show("1.99.12").equals("2.0.0 内测 12") && AppVersion.beta("1.99.3") && !AppVersion.beta("1.10.99") && !AppVersion.beta("2.0.0") && !AppVersion.beta("1.99.3.1"), "内测版给人看的写法");

            setup("slow");
            Down download = new Down();
            Files.write(part.toPath(), new byte[0]);
            AtomicInteger cancelled = new AtomicInteger();
            Thread thread = new Thread(() -> {
                try { download.get(API, WEB, part, 6); } catch (IOException e) { cancelled.incrementAndGet(); }
            });
            thread.start();
            check(waiting.await(2, TimeUnit.SECONDS), "模拟连接已开始");
            download.cancel();
            thread.join(1500);
            check(!thread.isAlive() && web.get() == 0 && part.length() == 0 && cancelled.get() == 1, "取消后不再重试，也没有第二个写文件的线程");
        } finally { Files.deleteIfExists(part.toPath()); }
        System.out.println("全部通过");
    }
}
