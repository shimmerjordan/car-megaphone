package com.car.talk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** 手机让座舱办的事怎么转过去（PhoneDeck），整个车机存储里的文件怎么存、怎么取（PhoneDisk）。座舱是假的，它那一头的规矩在 cockpit/test 的 PhoneTests */
public class DiskCheck {
    private static void check(boolean ok, String what) { PureCheck.check(ok, what); }

    private static class Seat implements PhoneDeck.Deck {
        final AtomicInteger asked = new AtomicInteger();
        volatile String say = "{}", at = "{}";
        @Override public String phone(String json) { asked.incrementAndGet(); return say; }
        @Override public String file(String root, String path, long size) { asked.incrementAndGet(); return at; }
    }

    private static String why(JSONObject o) { return o.optBoolean("ok", true) ? "" : o.optString("error"); }
    private interface Job { Object run() throws Exception; }
    /** 抛出来的那句话，没抛就是空 */
    private static String bad(Job j) throws Exception { try { j.run(); return ""; } catch (IOException e) { return String.valueOf(e.getMessage()); } }

    private static void deck() throws Exception {
        final Seat s = new Seat();
        s.say = "{\"outs\":[1,2],\"job\":null}";
        JSONObject r = PhoneDeck.ask(s, new JSONObject().put("act", "state"));
        check(r.optBoolean("ok") && r.getJSONArray("outs").length() == 2, "座舱的回话原样转给手机");
        s.say = "{\"error\":\"第一次投要停好车\",\"why\":\"first\"}";
        r = PhoneDeck.ask(s, new JSONObject());
        check("第一次投要停好车".equals(why(r)) && "first".equals(r.optString("why")), "座舱不答应，原因一字不改");
        s.say = "{\"error\":null,\"outs\":[]}";
        check(PhoneDeck.ask(s, new JSONObject()).optBoolean("ok"), "error 写着 null 的，是办成了");
        for (String x : new String[]{"", "不是 JSON", "[]", "{"}) { s.say = x; check(why(PhoneDeck.ask(s, new JSONObject())).contains("看不懂"), "座舱的回答坏了也有话说：" + (x.isEmpty() ? "空的" : x)); }
        s.say = "{}";
        int n = s.asked.get();
        JSONArray l = new JSONArray();
        for (int i = 0; i < 5000; i++) l.put("一个不短的文件夹/一个不短的文件名 " + i + ".jpg");
        check(why(PhoneDeck.ask(s, new JSONObject().put("paths", l))).contains("分几次") && s.asked.get() == n, "一次塞来太多，不往座舱送");

        /* 座舱卡住了：最多压着四件，多的马上回绝，缓过来照常 */
        final CountDownLatch go = new CountDownLatch(1), in = new CountDownLatch(4);
        final Seat stuck = new Seat() { @Override public String phone(String json) { in.countDown(); try { go.await(); } catch (InterruptedException ignore) { } return "{}"; } };
        final List<JSONObject> got = new ArrayList<JSONObject>();
        List<Thread> t = new ArrayList<Thread>();
        for (int i = 0; i < 4; i++) { Thread x = new Thread() { @Override public void run() { JSONObject o = PhoneDeck.ask(stuck, new JSONObject()); synchronized (got) { got.add(o); } } }; x.start(); t.add(x); }
        in.await();
        check(why(PhoneDeck.ask(s, new JSONObject())).contains("还没做完"), "座舱卡住时不再往上压");
        go.countDown();
        for (Thread x : t) x.join();
        boolean all = got.size() == 4;
        for (JSONObject o : got) all &= o.optBoolean("ok");
        check(all && PhoneDeck.ask(s, new JSONObject()).optBoolean("ok"), "缓过来以后都办成了，接着能用");
    }

    private static void disk() throws Exception {
        final Seat s = new Seat();
        final File dir = Files.createTempDirectory("disk").toFile();
        final JSONObject ask = new JSONObject().put("root", "disk").put("path", "a.txt");
        final PhoneDisk.Whose mine = new PhoneDisk.Whose() { @Override public boolean here() { return true; } }, other = new PhoneDisk.Whose() { @Override public boolean here() { return false; } };
        for (final long size : new long[]{-1, 5}) check("手机没有连着车机，连上再传".equals(bad(new Job() { public Object run() throws Exception { return PhoneDisk.find(s, other, ask, size); } })) && s.asked.get() == 0, "配对过、但没连着的手机，" + (size < 0 ? "取" : "存") + "不了车机里的文件，问都不去问座舱");
        s.at = "{\"error\":\"U 盘已经拔掉了\"}";
        check("U 盘已经拔掉了".equals(bad(new Job() { public Object run() throws Exception { return PhoneDisk.find(s, mine, ask, -1); } })), "座舱说不行，手机听到的是同一句");
        for (String x : new String[]{"", "{}", "{\"path\":\"\"}", "{\"path\":\"/x\"}", "{\"path\":null,\"part\":null}", "{\"path\":\"/x\",\"part\":null}", "{\"error\":null}"}) { s.at = x; check(bad(new Job() { public Object run() throws Exception { return PhoneDisk.find(s, mine, ask, 5); } }).contains("看不懂"), "没说清存到哪，就不存：" + x); }

        final byte[] data = new byte[200000];
        new java.util.Random(1).nextBytes(data);
        final File f = new File(dir, "a.txt"), part = new File(dir, "a.txt.part");
        s.at = new JSONObject().put("path", f.getPath()).put("part", part.getPath()).put("name", "a.txt").toString();
        final JSONObject at = PhoneDisk.find(s, mine, ask, data.length);
        check("a.txt".equals(PhoneDisk.take(at, new ByteArrayInputStream(data), data.length)) && Arrays.equals(Files.readAllBytes(f.toPath()), data) && !part.exists(), "存好了，一个字节不差");
        InputStream in = PhoneDisk.open(new JSONObject().put("path", f.getPath()));
        byte[] back = new byte[data.length];
        new java.io.DataInputStream(in).readFully(back);
        in.close();
        check(Arrays.equals(back, data), "取回来是一样的");
        /* 核对过以后，别处放进来一个同名的 */
        check("a (2).txt".equals(PhoneDisk.take(at, new ByteArrayInputStream(data, 0, 10), 10)) && f.length() == data.length && new File(dir, "a (2).txt").length() == 10, "同名的不覆盖，换个名字");
        check("a (3).txt".equals(PhoneDisk.take(at, new ByteArrayInputStream(data, 0, 7), 7)), "再来一个，接着往后排");
        /* 传到一半断了 */
        final JSONObject two = new JSONObject().put("path", new File(dir, "b.txt").getPath()).put("part", new File(dir, "b.txt.part").getPath());
        String w = bad(new Job() { public Object run() throws Exception { return PhoneDisk.take(two, new ByteArrayInputStream(data, 0, 70000), data.length); } });
        String w2 = bad(new Job() { public Object run() throws Exception { return PhoneDisk.take(two, new InputStream() {
            @Override public int read() throws IOException { throw new IOException("手机已停止传输"); }
            @Override public int read(byte[] b, int off, int len) throws IOException { return read(); }
        }, data.length); } });
        check(w.contains("中断") && w2.contains("停止") && dir.list().length == 3, "传到一半断了，一点也不留下");
        /* 文件夹没了、不让写 */
        final JSONObject gone = new JSONObject().put("path", new File(dir, "没有/b.txt").getPath()).put("part", new File(dir, "没有/b.txt.part").getPath());
        check("系统不让存到这里".equals(bad(new Job() { public Object run() throws Exception { return PhoneDisk.take(gone, new ByteArrayInputStream(data), data.length); } })), "存不进去，说的是人话");
        check("系统不让读这个文件".equals(bad(new Job() { public Object run() throws Exception { return PhoneDisk.open(gone); } })), "读不出来，说的是人话");
        for (File x : dir.listFiles()) x.delete();
        check(dir.delete(), "测试的文件夹收拾干净");

        check("cockpit/web/art/thumb/hud-jade-mid.webp".equals(PhoneDisk.thumb("hud-jade-mid")), "缩略图在安装包里的位置");
        boolean ok = true;
        for (final String x : new String[]{"", "../../shell", "a/b", "a.b", "A", "图", "a b", "a\n", new String(new char[41]).replace('\0', 'a')}) ok &= bad(new Job() { public Object run() throws Exception { return PhoneDisk.thumb(x); } }).equals("没有这张图");
        check(ok, "缩略图的名字走不到别处去");
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== 手机让座舱办的事、整个车机存储里的文件");
        deck();
        disk();
        if (PureCheck.fails > 0) throw new AssertionError(PureCheck.fails + " 项没过");
    }
}
