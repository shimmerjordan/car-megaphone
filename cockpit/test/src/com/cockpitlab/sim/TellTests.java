package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.Track;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.HttpServer;
import com.cockpitlab.core.net.Reports;
import com.cockpitlab.core.sig.KeyPlan;
import com.cockpitlab.core.sig.Sig;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static com.cockpitlab.sim.T.*;

/** 诊断包里有什么、没有什么，采集包怎么发给作者。传上去那一段是鸣野的，见 car/test/TellCheck.java */
final class TellTests {
    private static Map<String, String> unzip(byte[] b) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b))) { for (ZipEntry e; (e = z.getNextEntry()) != null; ) m.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8)); }
        return m;
    }

    static void add() {
        SUITES.put("上报", g -> {
            g.test("采集包发给作者：打包、发送、给编号", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                File d = new File(c.pf.dir(), "captures"), big = new File(d, "大的.zip"), left = new File(c.pf.dir(), "tell.zip");
                yes(d.isDirectory() || d.mkdirs(), "建不了文件夹");
                byte[] pack = new byte[300000];
                new java.util.Random(4).nextBytes(pack);
                Files.write(new File(d, "一包.zip").toPath(), pack);
                try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(big, "rw")) { f.setLength((7 << 20) + 1); }
                eq(false, c.reports.state().get("on"));
                eq("这个安装包不能直接上报", fails(HttpServer.Halt.class, () -> c.reports.send("一包.zip")).getMessage());
                byte[][] got = {null};
                CountDownLatch go = new CountDownLatch(1);
                s.machine.mail = f -> {
                    try { go.await(); } catch (InterruptedException e) { throw new IOException(e); }
                    got[0] = Files.readAllBytes(f.toPath());
                    return "R0102-7KQM";
                };
                eq(true, c.reports.state().get("on"));
                eq("没有这个包", fails(HttpServer.Halt.class, () -> c.reports.send("没有.zip")).getMessage());
                yes(fails(HttpServer.Halt.class, () -> c.reports.send("大的.zip")).getMessage().contains("太大"), "太大的也发了");
                c.box.info("测试", "黑匣子里的一句");
                c.reports.send("一包.zip");
                eq("正在发", fails(HttpServer.Halt.class, () -> c.reports.send("一包.zip")).getMessage());
                go.countDown();
                await("发完", 8000, () -> !Json.bool(c.reports.state(), "busy", false));
                eq("", c.reports.state().get("why"));
                eq("R0102-7KQM", c.reports.state().get("id"));
                yes(!left.exists(), "打好的包没有收走");
                Map<String, String> z = unzip(got[0]);
                eq("【座舱】采集\n", z.get(Reports.SAY));
                yes(z.get(Reports.CAR).startsWith("鸣野 " + c.pf.version()), z.get(Reports.CAR));
                yes(Json.parseObj(z.get("report.json")).containsKey("environment"), "没有报告");
                yes(z.entrySet().stream().anyMatch(e -> e.getKey().startsWith("logs/") && e.getValue().contains("黑匣子里的一句")), "没有日志 " + z.keySet());
                eq(new String(pack, StandardCharsets.UTF_8), z.get(Reports.PACK + "一包.zip"));
                // 发不出去：说得出原因，编号不留上一次的，包也收走
                s.machine.mail = f -> { throw new IOException("上传失败，请换个网络"); };
                c.reports.send("一包.zip");
                await("失败", 8000, () -> !Json.bool(c.reports.state(), "busy", false));
                eq("上传失败，请换个网络", c.reports.state().get("why"));
                eq("", c.reports.state().get("id"));
                yes(!left.exists(), "没发出去的包没有收走");
                s.crash("测试完");
            });
            g.test("日志包里没有位置、路名、里程、局域网地址和自己的文件名", () -> {
                Sim s = UiTests.sim();
                Cockpit c = s.app();
                c.onUi(() -> {
                    long up = c.pf.up();
                    c.sig.put(Sig.ODO, 45678.0, "测试", 1, up);
                    c.sig.put(Sig.HEADING, 123.4, "测试", 1, up);
                    c.sig.put(Sig.ALTITUDE, 987.6, "测试", 1, up);
                    return null;
                });
                c.feedText(Sig.NAV_ROAD, "某某小区东路", "导航", 10);
                Files.write(new File(c.pf.shared(), "我家门口.jpg").toPath(), new byte[9]);
                c.desk.act(Json.map("do", "delete", "root", "shared", "paths", java.util.List.of("我家门口.jpg")), "手机");
                Files.write(new File(c.media.dir(), "我家门口.png").toPath(), new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0, 0, 0, 0, 0});
                c.onUi(() -> { c.touchMedia(); return null; });
                c.box.info("测试", "192.168.31.7：连上了，仪表在 193.18.1.200");
                // 0.4.0 及以前留下的日志，文件名没有包起来
                c.box.info("文件", "小米 14 传来 我家门口.jpg，9 B");
                c.box.info("文件", "小米 14 删除了 旅行/\"夏天\" 我家门口.jpg");
                c.box.info("安装", "小米 14 请求安装 我家门口.apk：已打开安装界面");
                c.box.warn("画面", "读不出 /storage/emulated/0/Download/看 我家门口.jpg: open failed\n  at a.b(C.java:1)");
                Map<String, String> z = unzip(c.reports.zip());
                yes(z.values().stream().anyMatch(v -> v.contains("局域网地址：连上了，仪表在 193.18.1.200")) && z.values().stream().anyMatch(v -> v.contains("传来『…』")), "日志不对");
                for (String keep : new String[]{"小米 14 传来『…』", "小米 14 删除了『…』", "小米 14 请求安装『…』", "读不出 /storage/…: open failed\\n  at a.b(C.java:1)"})
                    yes(z.values().stream().anyMatch(v -> v.contains(keep)), "日志里少了“" + keep + "”");
                for (Map.Entry<String, String> e : z.entrySet()) for (String bad : new String[]{"45678", "123.4", "987.6", "192.168.31.7", "我家门口", "某某小区"})
                    yes(!e.getValue().contains(bad), e.getKey() + " 里有“" + bad + "”：" + e.getValue().substring(Math.max(0, e.getValue().indexOf(bad) - 80), Math.min(e.getValue().length(), e.getValue().indexOf(bad) + 40)));
                s.quit();
            });
            g.test("每个来源的原始数也进报告，只有总里程不写，写两处差多少", () -> {
                CarFile car = UiTests.sim().app().cars.now();
                Track t = new Track(car);
                int odo = 0;
                double v = 45678;
                for (Rule r : car.all()) if (r.what == What.odo) { t.hit(r, v, v, 1000, false); t.hit(r, v, v, 2000, false); v += 12; odo++; }
                    else if (r.what == What.range) t.hit(r, 321, 321, 1000, false);
                yes(odo >= 3, "总里程只有 " + odo + " 个来源");
                t.compare(9000);
                String s = Json.write(t.facts(9000));
                yes(!s.contains("456") && s.contains("odo ") && s.contains("已隐藏") && s.contains("，差 24") && s.contains("321"), s.substring(0, 900));
                KeyPlan p = new KeyPlan(car, "");
                for (long now = 1000; now < 120000; now += 110) { KeyPlan.Ask a = p.next(now, false, KeyPlan.ALL); if (a != null) p.heard(a, "45678", false, now); }
                Map<String, Object> f = p.facts();
                yes(Json.str(f, "car.basic.total_odometer", "").endsWith("：已隐藏"), "总里程：" + f.get("car.basic.total_odometer"));
                yes(Json.str(f, "car.basic.remain_odometer", "").endsWith("：45678"), "别的也没写：" + f.get("car.basic.remain_odometer"));
            });
        });
    }
}
