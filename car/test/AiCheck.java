package com.car.talk.link;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * AI 助手的检查：在本机开一个假的 AI 服务，正常的、出错的、说一半断掉的都过一遍。不连外面任何服务。
 * 用法: java -cp <classes>;<android-json> com.car.talk.link.AiCheck <自签证书 k.p12>
 */
public class AiCheck {
    static int fails = 0;
    static final String KEY = "sk-test-0123456789abcdefWXYZ";

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  通过  " : "  失败  ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] a) throws Exception {
        /* 中途抛了异常，假服务的线程还在，不退出就一直挂着 */
        Thread.currentThread().setUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() { @Override public void uncaughtException(Thread t, Throwable e) { e.printStackTrace(); System.exit(1); } });
        File dir = Files.createTempDirectory("ctai").toFile();
        Log.start(new File(dir, "log"), 200000);
        url();
        serve(a[0]);
        for (String base : new String[]{PLAIN, SAFE}) talk(base);
        odd();
        models();
        mind(dir);
        twin(dir);
        hide();
        tail(dir);
        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }

    // ---------------------------------------------------------------- 地址

    static String fix(String s) { try { return Ai.url(s); } catch (Ai.Bad e) { return "!" + e.getMessage(); } }

    static void url() {
        System.out.println("== 接口地址");
        String[][] t = {{" https://api.siliconflow.cn/v1/ ", "https://api.siliconflow.cn/v1"}, {"api.siliconflow.cn", "https://api.siliconflow.cn/v1"}, {"https://api.siliconflow.cn/v1/chat/completions", "https://api.siliconflow.cn/v1"},
                {"https：／／api。siliconflow。cn／v1", "https://api.siliconflow.cn/v1"}, {"https://api.deepseek.com", "https://api.deepseek.com"}, {"https://open.bigmodel.cn/api/paas/v4/", "https://open.bigmodel.cn/api/paas/v4"},
                {"192.168.1.5:11434", "http://192.168.1.5:11434/v1"}, {"http://nas.local:8000/v1/models", "http://nas.local:8000/v1"}, {"localhost:8000", "http://localhost:8000/v1"}};
        for (String[] x : t) check(fix(x[0]).equals(x[1]), x[0].trim() + " → " + fix(x[0]));
        check(fix("http://api.siliconflow.cn/v1").contains("https"), "公网地址不是 https 的不收，说明为什么");
        for (String x : new String[]{"", "你好", "ftp://api.siliconflow.cn/v1", "https://a:b@api.siliconflow.cn/v1", "https://api.siliconflow.cn/v1?key=1", "https://"}) check(fix(x).startsWith("!"), "不收「" + x + "」：" + fix(x));
        check(!Ai.home("8.8.8.8") && !Ai.home("172.32.0.1") && !Ai.home("api.siliconflow.cn") && !Ai.home("") && Ai.home("172.16.0.1") && Ai.home("10.0.0.2"), "分得清自己网络上的地址和外面的");
    }

    // ---------------------------------------------------------------- 假的 AI 服务

    static String PLAIN, SAFE;
    /** 收到的请求：路径、头、正文 */
    static final List<String[]> got = Collections.synchronizedList(new ArrayList<String[]>());
    static String[] last() { return got.get(got.size() - 1); }

    static void serve(String p12) throws Exception {
        HttpHandler h = new HttpHandler() { @Override public void handle(HttpExchange x) throws IOException { try { answer(x); } catch (IOException ignore) { } finally { x.close(); } } };
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", h);
        s.setExecutor(Executors.newCachedThreadPool());
        s.start();
        PLAIN = "http://127.0.0.1:" + s.getAddress().getPort();

        KeyStore k = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(p12)) { k.load(in, "changeit".toCharArray()); }
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(k, "changeit".toCharArray());
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        KeyStore t = KeyStore.getInstance("PKCS12");
        t.load(null, null);
        t.setCertificateEntry("a", k.getCertificate("a"));
        tm.init(t);
        SSLContext c = SSLContext.getInstance("TLS");
        c.init(km.getKeyManagers(), tm.getTrustManagers(), null);
        HttpsServer z = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        z.setHttpsConfigurator(new HttpsConfigurator(c));
        z.createContext("/", h);
        z.setExecutor(Executors.newCachedThreadPool());
        z.start();
        HttpsURLConnection.setDefaultSSLSocketFactory(c.getSocketFactory());
        SAFE = "https://127.0.0.1:" + z.getAddress().getPort();
    }

    static String delta(String field, String text) { return "data: " + new JSONObject(Collections.singletonMap("choices", new JSONArray().put(new JSONObject(Collections.singletonMap("delta", new JSONObject(Collections.singletonMap(field, text))))))) + "\n\n"; }
    static void say(OutputStream o, String s) throws IOException { o.write(s.getBytes("UTF-8")); o.flush(); }
    static void nap(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignore) { } }

    static void whole(HttpExchange x, int code, String body) throws IOException {
        byte[] b = body.getBytes("UTF-8");
        x.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
        if (b.length > 0) x.getResponseBody().write(b);
    }

    static void answer(HttpExchange x) throws IOException {
        ByteArrayOutputStream in = new ByteArrayOutputStream();
        for (int b; (b = x.getRequestBody().read()) >= 0; ) in.write(b);
        StringBuilder head = new StringBuilder();
        for (String k : x.getRequestHeaders().keySet()) head.append(k.toLowerCase()).append(": ").append(x.getRequestHeaders().getFirst(k)).append('\n');
        String path = x.getRequestURI().toString(), kind = path.split("/")[1];
        got.add(new String[]{path, head.toString(), in.toString("UTF-8")});
        if (path.contains("/models")) {
            if (kind.equals("nolist")) { whole(x, 404, "{}"); return; }
            if (kind.equals("401")) { whole(x, 401, "\"Invalid token\""); return; }
            whole(x, 200, "{\"object\":\"list\",\"data\":[{\"id\":\"Pro/zai-org/GLM-5.3-Flash\"},{\"id\":\"Qwen/Qwen3-8B\"},{\"id\":\"BAAI/bge-m3\"},{\"id\":\"deepseek-ai/DeepSeek-V4-Flash\"},{\"id\":\"FunAudioLLM/CosyVoice2-0.5B\"},{\"id\":\"black-forest-labs/FLUX.1\"},{\"id\":\"tencent/Hunyuan-MT-7B\"},{\"id\":\"deepseek-ai/DeepSeek-V4-Pro\"}]}");
            return;
        }
        if (kind.matches("\\d+")) {
            int code = Integer.parseInt(kind);
            whole(x, code, code == 401 ? "\"Invalid token " + KEY + "\"" : code == 402 ? "{\"error\":{\"message\":\"Insufficient Balance\",\"type\":\"unknown_error\"}}" : code == 403 ? "{\"code\":30001,\"message\":\"Sorry, your account balance is insufficient\",\"data\":null}"
                    : code == 404 ? "{\"error\":{\"message\":\"model not found\"}}" : code == 302 ? "" : code == 503 ? "<html>busy</html>" : "{\"message\":\"no\"}");
            return;
        }
        if (kind.equals("redirect")) { x.getResponseHeaders().add("Location", PLAIN + "/leak/v1/chat/completions"); x.sendResponseHeaders(302, -1); return; }
        if (kind.equals("whole")) { whole(x, 200, "{\n \"choices\": [{\"message\": {\"role\": \"assistant\", \"content\": \"一次给完的回答\", \"reasoning_content\": \"想\"}, \"finish_reason\": \"stop\"}]\n}"); return; }
        if (kind.equals("parts")) { whole(x, 200, "{\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"分成\"},{\"type\":\"text\",\"text\":\"两段\"}]}}]}"); return; }
        if (kind.equals("fake200")) { whole(x, 200, "{\"code\":50505,\"msg\":\"系统繁忙\"}"); return; }
        if (kind.equals("junk")) { whole(x, 200, "<html>hello</html>"); return; }
        x.getResponseHeaders().add("Content-Type", "text/event-stream");
        x.sendResponseHeaders(200, 0);
        OutputStream o = x.getResponseBody();
        switch (kind) {
            case "good": case "slow": case "nolist": {
                say(o, ": 注释\n\n" + "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":null}}]}\n\n");
                say(o, delta("reasoning_content", "让我想想"));
                byte[] b = (delta("content", "车窗关上，") + delta("content", "再换成松手播出。\n操作：page voice")).getBytes("UTF-8");
                for (int i = 0; i < b.length; i += 7) { o.write(b, i, Math.min(7, b.length - i)); o.flush(); if (kind.equals("slow")) nap(60); }      // 汉字会被切成两半
                say(o, "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: {\"choices\":[],\"usage\":{\"total_tokens\":9}}\n\ndata: [DONE]\n\n");
                break;
            }
            case "think":
                for (String s : new String[]{"<th", "ink>先看", "看情况</thi", "nk>\n\n答", "案 a<b"}) say(o, delta("content", s));
                say(o, "data: [DONE]\n\n");
                break;
            case "onlythink": say(o, delta("reasoning_content", "想啊想") + "data: [DONE]\n\n"); break;
            case "empty": say(o, "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"content_filter\"}]}\n\ndata: [DONE]\n\n"); break;
            case "broken": say(o, delta("content", "说到一半") + "data: {\"error\":{\"message\":\"overloaded\",\"code\":503}}\n\n"); break;
            case "hang": say(o, delta("content", "等着")); nap(2000); break;
            case "endless": for (int i = 0; i < 400; i++) { say(o, delta("content", "啊")); nap(20); } break;
            case "cut": say(o, delta("content", "写到上限") + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}\n\ndata: [DONE]\n\n"); break;
        }
    }

    // ---------------------------------------------------------------- 问一次

    static final StringBuilder heard = new StringBuilder(), mused = new StringBuilder();
    static JSONArray hello() throws Exception { return new JSONArray().put(new JSONObject().put("role", "user").put("content", "车外声音小")); }
    static String ask(String base, String kind) throws Exception {
        heard.setLength(0);
        mused.setLength(0);
        try { return new Ai(new Ai.Site(base + "/" + kind + "/v1", KEY, "m-1")).ask(hello(), new Ai.Ear() { @Override public void more(String s, boolean think) { (think ? mused : heard).append(s); } }); }
        catch (Ai.Bad e) { return "!" + e.getMessage(); }
    }

    static void talk(String base) throws Exception {
        String how = base.startsWith("https") ? "https" : "http";
        System.out.println("== 问一次，走 " + how);
        String want = "车窗关上，再换成松手播出。\n操作：page voice", s = ask(base, "good");
        check(s.equals(want) && heard.toString().equals(want) && mused.toString().equals("让我想想"), "一截一截来的拼对了，汉字没有断，思考过程分开");
        JSONObject b = new JSONObject(last()[2]);
        check(b.length() == 3 && b.getString("model").equals("m-1") && b.getBoolean("stream") && b.getJSONArray("messages").length() == 1, "只发模型、消息、要流式这三样");
        check(last()[1].contains("authorization: Bearer " + KEY) && last()[1].contains("user-agent: Mozilla/5.0 (Android)\n") && !last()[0].contains(KEY), "密钥在请求头里，不说是哪台车机、哪个软件");
        s = ask(base, "think");
        check(s.equals("答案 a<b") && mused.toString().equals("先看看情况"), "写在 <think> 里的思考过程，标记断成两截也认得：" + s);
        check(ask(base, "whole").equals("一次给完的回答") && ask(base, "parts").equals("分成两段"), "不会一截一截给的，一次给完也行");
        String[][] bad = {{"401", "密钥不对"}, {"402", "余额"}, {"403", "实名或充值"}, {"404", "不存在"}, {"429", "额度"}, {"503", "繁忙"}, {"400", "模型名"}, {"fake200", "系统繁忙"}, {"junk", "不兼容"}, {"broken", "overloaded"}, {"onlythink", "没有给出答案"}, {"empty", "拒绝回答"}, {"302", "会跳转"}};
        for (String[] x : bad) { s = ask(base, x[0]); check(s.startsWith("!") && s.contains(x[1]) && !s.contains(KEY) && !s.contains("<"), x[0] + " → " + s.substring(1)); }
        s = ask(base, "redirect");
        check(s.startsWith("!") && !last()[0].startsWith("/leak"), "叫它去别的地址，不跟着去，密钥不会带过去");
        check(ask(base, "cut").equals("写到上限……（内容过长，已截断）"), "写到上限的说明被截断");

        final Ai a = new Ai(new Ai.Site(base + "/hang/v1", KEY, "m-1"));
        long t = System.currentTimeMillis();
        final long[] hold = {0};
        new Thread(new Runnable() { @Override public void run() { nap(500); long x = System.currentTimeMillis(); a.stop(); hold[0] = System.currentTimeMillis() - x; } }).start();
        try { a.ask(hello(), null); s = ""; } catch (Ai.Bad e) { s = e.getMessage(); }
        t = System.currentTimeMillis() - t;
        check(s.equals("已停止") && hold[0] < 300 && (t < 1500 || how.equals("https")), "点了停，马上就停：" + s + "，" + t + " 毫秒");        // 电脑上的 https 断不开正在读的连接，车机、手机上的可以
        int read = Ai.READ_MS, most = Ai.LONG_MS;
        Ai.READ_MS = 800;
        s = ask(base, "hang");
        check(s.contains("响应超时"), "一直不出声的不等：" + s);
        Ai.READ_MS = read;
        Ai.LONG_MS = 1000;
        s = ask(base, "endless");
        check(s.startsWith("啊啊") && s.endsWith("已截断）"), "说个没完的到时间就收：" + s.length() + " 个字");
        Ai.LONG_MS = most;
    }

    /** 直接写字节，试 HttpServer 不会发的几种回法 */
    static String raw(final String reply, final int port) throws Exception {
        try (final ServerSocket ss = new ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))) {
            new Thread(new Runnable() {
                @Override public void run() {
                    try (Socket s = ss.accept()) {
                        s.getInputStream().read(new byte[4096]);
                        s.getOutputStream().write(reply.getBytes("UTF-8"));
                        s.getOutputStream().flush();
                        s.shutdownOutput();
                        nap(200);
                    } catch (IOException ignore) { }
                }
            }).start();
            try { return new Ai(new Ai.Site("http://127.0.0.1:" + ss.getLocalPort() + "/v1", "", "m")).ask(hello(), null); }
            catch (Ai.Bad e) { return "!" + e.getMessage(); }
        }
    }

    static void odd() throws Exception {
        System.out.println("== 自己电脑上跑的服务，各种回法");
        String d = "data: {\"choices\":[{\"delta\":{\"content\":\"好的\"}}]}";
        check(raw("HTTP/1.1 200 OK\r\nServer: x\r\n\r\n" + d + "\r\n\r\ndata: [DONE]\r\n\r\n", 0).equals("好的"), "没写多长、发完就断开的");
        byte[] b = (d + "\n\n").getBytes("UTF-8");
        check(raw("HTTP/1.1 200 OK\r\nTRANSFER-ENCODING: Chunked\r\n\r\n" + Integer.toHexString(b.length).toUpperCase() + ";x=1\r\n" + d + "\n\n\r\n0\r\n\r\n", 0).equals("好的"), "一块一块发，长度后面带着别的");
        check(raw("HTTP/1.0 200 OK\r\nContent-Length: " + b.length + "\r\n\r\n" + d + "\n\n多出来的", 0).equals("好的"), "写明多长的，多出来的不读");
        check(raw("SSH-2.0-OpenSSH_8.0\r\n", 0).contains("不是 AI 服务"), "那个端口上是别的东西");
        check(raw("", 0).contains("不是 AI 服务"), "什么都没回");
        int port;
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        String s;
        try { s = new Ai(new Ai.Site("http://127.0.0.1:" + port + "/v1", "", "m")).ask(hello(), null); } catch (Ai.Bad e) { s = e.getMessage(); }
        check(s.equals("连不上这个地址"), "没有开：" + s);
        try { s = new Ai(new Ai.Site("https://no-such-host.invalid/v1", KEY, "m")).ask(hello(), null); } catch (Ai.Bad e) { s = e.getMessage(); }
        check(s.contains("找不到这个地址"), "名字不对：" + s);
    }

    static void models() throws Exception {
        System.out.println("== 有哪些模型");
        List<String> l = new Ai(new Ai.Site(SAFE + "/good/v1", KEY, "")).models();
        check(l.equals(Arrays.asList("deepseek-ai/DeepSeek-V4-Flash", "deepseek-ai/DeepSeek-V4-Pro", "Pro/zai-org/GLM-5.3-Flash", "Qwen/Qwen3-8B")), "只留能聊天的：" + l);
        check(last()[1].contains("accept: application/json\n") && last()[2].isEmpty(), "只是取清单");
        check(Ai.pick(l).equals("deepseek-ai/DeepSeek-V4-Flash"), "替用户挑便宜又快的");
        check(Ai.pick(Arrays.asList("glm-4.7-flash", "glm-5.3-flash", "glm-5.4")).equals("glm-5.3-flash"), "同一种的挑新的");
        check(Ai.pick(Arrays.asList("Pro/deepseek-ai/DeepSeek-V4-Flash", "THUDM/GLM-Z1-9B-0414")).equals("THUDM/GLM-Z1-9B-0414"), "要充值才能用的放后面");
        check(Ai.pick(Arrays.asList("llama3:8b")).equals("llama3:8b") && Ai.pick(new ArrayList<String>()).isEmpty(), "都不认识就用第一个");
        check(new Ai(new Ai.Site(PLAIN + "/nolist/v1", KEY, "")).models().isEmpty(), "不给清单的不算错");
        String s = "";
        try { new Ai(new Ai.Site(PLAIN + "/401/v1", KEY, "")).models(); } catch (Ai.Bad e) { s = e.getMessage(); }
        check(s.contains("密钥不对"), "密钥不对当场说：" + s);
    }

    // ---------------------------------------------------------------- 设置和聊天

    static int bells = 0;
    static Mind make(File f, String me, final String facts) {
        return new Mind(f, me, new Mind.Ear() {
            @Override public void changed() { bells++; }
            @Override public String facts() { return facts; }
        });
    }
    static JSONObject op(String op) throws Exception { return new JSONObject().put("op", op); }
    static JSONObject wait(Mind m) throws Exception {
        for (int i = 0; i < 400 && m.busy(); i++) nap(10);
        return m.handle(new JSONObject());
    }
    static JSONObject link(Mind m, String url, String key, String model) throws Exception {
        JSONObject r = m.handle(op("link").put("url", url).put("key", key).put("model", model));
        return r.optBoolean("ok") ? wait(m) : r;
    }
    static String text(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), "UTF-8"); }

    static void mind(File dir) throws Exception {
        System.out.println("== 设置、聊天");
        File f = new File(dir, "a/mind.json");
        Mind m = make(f, "甲机", "连着 192.168.43.1，手机「小明的手机」");
        check(!m.on() && !m.handle(op("ask").put("text", "在吗")).optBoolean("ok"), "没设置就问，说没设置");
        check(link(m, "", KEY, "").optString("error").contains("接口地址") && link(m, "https://api.siliconflow.cn/v1", "", "").optString("error").contains("密钥") && link(m, "https://api.siliconflow.cn/v1", "密钥", "").optString("error").contains("无效字符"), "缺什么说什么");
        JSONObject r = link(m, PLAIN + "/401/v1", KEY, "");
        check(!m.on() && !r.optBoolean("fine") && r.optString("say").contains("密钥不对") && !f.exists(), "连不上的不存：" + r.optString("say"));
        r = link(m, PLAIN + "/good/v1/", " Bearer " + KEY + "\n", "");
        check(m.on() && r.optBoolean("fine") && r.optString("model").equals("deepseek-ai/DeepSeek-V4-Flash") && r.getJSONArray("models").length() == 4, "连上了，自己挑好模型：" + r.optString("say"));
        check(r.optString("tail").equals("WXYZ") && r.optBoolean("key") && r.optBoolean("mine") && !r.toString().contains(KEY) && !m.card().toString().contains(KEY), "界面和另一头都只看得到末尾四位");
        check(text(f).contains(KEY), "存在本机");
        r = link(m, PLAIN + "/nolist/v1", "", "");
        check(!r.optBoolean("fine") && r.optString("say").contains("请填写模型名") && m.card().optString("url").contains("/good/"), "没有清单又没填模型，说要自己填；原来那份还在用");
        r = link(m, PLAIN + "/nolist/v1", "", "my-model");
        check(r.optBoolean("fine") && r.optString("model").equals("my-model") && last()[1].contains(KEY), "密钥空着就是不改");
        r = link(m, PLAIN.replace("127.0.0.1", "localhost") + "/good/v1", "", "x");
        check(r.optBoolean("fine") && !last()[1].contains("authorization") && !r.optBoolean("key"), "换了一家，原来的密钥不会跟着发过去");
        link(m, PLAIN + "/good/v1", KEY, "");

        m.handle(op("ask").put("text", "  声音太小  ").put("acts", "page voice"));
        r = wait(m);
        JSONArray t = r.getJSONArray("turns");
        check(t.length() == 2 && t.getJSONObject(0).optString("text").equals("声音太小") && t.getJSONObject(1).optString("who").equals("ai") && t.getJSONObject(1).optString("text").contains("操作：page voice"), "一问一答");
        JSONArray sent = new JSONObject(last()[2]).getJSONArray("messages");
        String sys = sent.getJSONObject(0).optString("content");
        check(sent.length() == 2 && sys.startsWith("你是「鸣野」的助手") && sys.contains("page voice") && sys.contains("现在的情况") && !sys.contains("192.168") && !sys.contains("小明"), "说明书、能做的操作、现在的情况都带上了，地址和名字抹掉了");
        check(m.look("page voice").equals(sys), "「看看会发什么」看到的就是发出去的");
        for (int i = 0; i < 6; i++) { m.handle(op("ask").put("text", "第 " + i + " 问")); wait(m); }
        sent = new JSONObject(last()[2]).getJSONArray("messages");
        check(sent.length() == 8 && sent.getJSONObject(1).optString("role").equals("user") && sent.getJSONObject(7).optString("content").equals("第 5 问"), "只带最近几句，从问的那句开始：" + sent.length());
        m.handle(op("clear"));
        check(m.json().getJSONArray("turns").length() == 0, "清掉聊天");

        link(m, PLAIN + "/slow/v1", "", "");
        m.handle(op("ask").put("text", "慢慢说"));
        String now = "";
        boolean thought = false;
        for (int i = 0; i < 100 && now.length() < 6; i++) { nap(20); r = m.json(); now = r.optString("now"); thought |= r.optBoolean("think"); }
        check(thought && "车窗关上，再换成松手播出。".startsWith(now.substring(0, Math.min(now.length(), 12))) && r.optString("busy").equals("ask"), "先看到它在想，再一点一点看到它说：" + now);
        check(m.handle(op("ask").put("text", "插一句")).optString("error").contains("正在回答"), "没说完不能再问");
        final String[] on = {null, null};
        check(m.once(hello(), null).contains("正在处理"), "也不能替别处问");
        m.handle(op("stop"));
        t = m.json().getJSONArray("turns");
        check(!m.busy() && t.getJSONObject(1).optString("text").endsWith("……"), "点停，留下说了的那半句：" + t.getJSONObject(1).optString("text"));
        nap(900);
        check(m.json().getJSONArray("turns").length() == 2, "停了以后不会又冒出来");

        m.handle(op("clear"));
        m.handle(op("ask").put("text", "第一遍"));
        m.handle(op("stop"));
        m.handle(op("ask").put("text", "第二遍"));
        wait(m);
        sent = new JSONObject(last()[2]).getJSONArray("messages");
        check(sent.length() == 2 && sent.getJSONObject(1).optString("content").equals("第二遍"), "没答上的那句不再带着，免得连着两句都是问");

        r = m.handle(op("link").put("url", PLAIN + "/nolist/v1").put("like", "our-model"));
        check(r.optBoolean("ok") && wait(m).optString("model").equals("our-model"), "服务不给清单，用预设里的那个模型");
        m.handle(op("link").put("url", PLAIN + "/good/v1").put("like", "gone-model"));
        r = wait(m);
        check(r.optBoolean("fine") && r.optString("model").equals("deepseek-ai/DeepSeek-V4-Flash"), "预设的那个已经下架了，就另挑一个");
        m.handle(op("link").put("url", PLAIN + "/good/v1").put("like", r.getJSONArray("models").getString(0)));
        check(wait(m).optString("model").equals(r.getJSONArray("models").getString(0)), "预设的那个还在，就用它：" + r.getJSONArray("models").getString(0));

        link(m, PLAIN + "/good/v1", "", "");
        String why = m.once(hello(), new Mind.Then() { @Override public void on(String s, String bad) { on[0] = s; on[1] = bad; } });
        r = wait(m).getJSONObject("once");
        check(why.isEmpty() && r.optBoolean("done") && r.optString("text").contains("松手播出") && on[0].equals(r.optString("text")) && on[1].isEmpty() && m.json().getJSONArray("turns").length() == 3, "替别处问的，和聊天分开");
        r = link(m, PLAIN + "/503/v1", "", "x");
        check(!r.optBoolean("fine") && m.card().optString("url").contains("/good/"), "试新的没试成，原来那份照用");

        Mind again = make(f, "甲机", "");
        check(again.on() && again.card().optString("tail").equals("WXYZ") && again.at() == m.at(), "关了再开，设置还在");
        m.handle(op("off"));
        check(!m.on() && !text(f).contains(KEY) && !make(f, "甲机", "").on(), "删掉设置，密钥也从本机抹掉");
        Files.write(f.toPath(), "坏掉的".getBytes("UTF-8"));
        check(!make(f, "甲机", "").on(), "文件坏了就当没设置过");
    }

    // ---------------------------------------------------------------- 两边对一对

    static void twin(File dir) throws Exception {
        System.out.println("== 车机和手机对一对");
        Mind phone = make(new File(dir, "p.json"), "手机", ""), car = make(new File(dir, "c.json"), "车机", "");
        link(phone, PLAIN + "/good/v1", KEY, "");
        check(phone.meet(car.card()).isEmpty() && !Mind.same(phone.card(), car.card()), "用户没点过，不会自己送过去");
        check(car.take(phone.whole(), false) && car.on() && Mind.same(phone.card(), car.card()) && phone.meet(car.card()).isEmpty() && car.meet(phone.card()).isEmpty(), "点了送过去，两边是同一份");
        check(!car.json().optBoolean("mine"), "看得出是另一头填的");
        nap(5);
        link(phone, PLAIN + "/good/v1", "", "Qwen/Qwen3-8B");
        check(phone.meet(car.card()).equals("push") && car.take(phone.whole(), false) && car.card().optString("model").equals("Qwen/Qwen3-8B"), "手机上换了模型，车机跟着换");
        nap(5);
        link(car, PLAIN + "/good/v1", "", "deepseek-ai/DeepSeek-V4-Pro");
        check(car.card().optString("by").equals("手机") && phone.meet(car.card()).equals("model") && phone.follow(car.card()) && phone.meet(car.card()).isEmpty() && phone.card().optString("model").endsWith("V4-Pro"), "车机上换了模型，手机跟着换");
        nap(5);
        link(car, PLAIN + "/good/v1", "sk-another-key-000000001234", "");
        check(phone.meet(car.card()).isEmpty() && car.meet(phone.card()).isEmpty() && !Mind.same(phone.card(), car.card()), "车机上换了一把密钥，就是另一份了，不动手机的");
        check(!car.take(phone.whole(), false) && car.card().optString("tail").equals("1234") && car.take(phone.whole(), true) && car.card().optString("tail").equals("WXYZ"), "车机有自己的，要用户点了换才换");
        nap(5);
        car.handle(op("off"));
        check(phone.meet(car.card()).isEmpty() && car.meet(phone.card()).isEmpty() && phone.on(), "车机上删掉，手机的还在，也不会又塞回去");
        car.take(phone.whole(), true);
        nap(5);
        phone.handle(op("off"));
        check(phone.meet(car.card()).equals("drop") && car.drop("手机") && !car.on(), "手机上把自己填的删掉，送出去的也收回");
        check(!car.take(new JSONObject().put("url", "http://evil.example/v1").put("key", "k").put("model", "m"), true) && !car.take(new JSONObject().put("url", "https://a.example/v1").put("key", "k").put("model", ""), true) && !car.on(), "送来的不像样，不收");
    }

    static void hide() {
        System.out.println("== 发出去之前抹掉的");
        String s = Mind.hide("连 192.168.143.12:18288，网卡 02:11:22:33:44:55，邮箱 some.one@example.com，文件 /storage/emulated/0/Download/我的歌.mp3，手机「小明的手机」，车架号 LTEST4A50NF123456，电话 13800138000，在 39.904212 116.407394，车外 193.18.1.200，12-27 14:17:45 锁车：响过了，电量 63%，1.8.0");
        check(!s.matches("(?s).*(192\\.168|02:11|example|我的歌|小明|LTEST|13800|39\\.90|116\\.40).*"), "地址、邮箱、文件、名字、车架号、电话、位置都没了：" + s);
        check(s.contains("193.18.1.200") && s.contains("12-27 14:17:45 锁车：响过了，电量 63%，1.8.0"), "查问题要用的还在");
        String keep = "\n12-28 17:33:44.704 [HMI] lock cur=0,pre=1 0x15200b82 192.168.143.12 fe80::11:22ff:fe33:4455 id:17ad00000000";
        s = Mind.noId("secure/android.car.BLUETOOTH_AUTOCONNECT_DEVICES = 02:AA:BB:11:22:46,02:11:96:aa:bb:E6\nvin=LTEST4A50NF123456" + keep);
        check(s.equals("secure/android.car.BLUETOOTH_AUTOCONNECT_DEVICES = （网卡地址）,（网卡地址）\nvin=（车架号）" + keep), "日志里不留手机的蓝牙地址、车架号，别的一个字不动：" + s);
        StringBuilder kept = new StringBuilder(), lost = new StringBuilder();
        for (String x : new String[]{"gwm_login_id=Abcdef_x1", "gwm_license_plate_number=京A00000", "gwm_device_name=小明的车", "some_wifi_car_ssid=TANK_5G", "Abcdef_x1y2z3x1y2z3x1y2z3x1y2z3driver_seat_location_memory_mode_status=1", "OnlineVideo.USER_PROTOCOL_123456789012345=1", "gwm_car_owner=x1y2z3x1y2z3x1y2z3x1y2z3", "driver_seat_memory_mode1=小王", "gwm_last_seat=x1y2z3x1y2z3x1y2z3x1y2z3"})
            if (!Mind.whose(x.split("=")[0], x.split("=")[1])) kept.append(x).append(' ');
        for (String x : new String[]{"car_wireless_charge_setting_voice_prompt=1", "driver_seat_location_memory_mode_status1=1", "android.car.VOLUME_GROUP/0=22", "car.light_setting.ambient_light.multicolor_color_config=3", "gwm_settings_sentinel_mode_disabled_region_status=[0, 0, 0]", "unlock_sound=/product/media/audio/ui/Unlock.ogg", "gwm_first_boot_privacy=1", "vendor.gwm.cfg.audio.headrest.speaker.support=0"})
            if (Mind.whose(x.split("=")[0], x.split("=")[1])) lost.append(x).append(' ');
        check(kept.length() == 0, "系统设置里，账号、车牌、设备名不进日志 " + kept);
        check(lost.length() == 0, "和车有关的照样收 " + lost);
    }

    static void tail(File dir) throws Exception {
        System.out.println("== 最近的提醒和错误");
        File d = new File(dir, "log2");
        Log.start(d, 200000);
        Log.i("Scenes", "平常的");
        Log.w("Scenes", "锁车：响过了");
        Log.w("PhoneLink", "手机连上了：小明的手机");
        Log.w("LiveTalk", "push[3] 上传+还原=20ms");
        Log.w("LiveTalk", "push[4] 失败，重建");
        Log.w("Scenes", "同一句");
        Log.w("Scenes", "同一句");
        Log.e("闪退", "线程 main\njava.lang.IllegalStateException: 外面\n\tat a.b(C.java:1)\n\tat a.c(C.java:2)\n\tat a.d(C.java:3)\nCaused by: java.lang.NullPointerException: 里面\n\tat x.y(Z.java:9)\n\tat x.z(Z.java:10)");
        Log.w("TalkHost", "接口出错: " + new String(new char[300]).replace('\0', '长'));
        String s = Log.tail(20, "(?:Scenes|LiveTalk|TalkHost|闪退): (?!(?:push|play)\\[\\d+\\] (?!失败))");
        String[] l = s.split("\n");
        check(l.length == 10 && l[0].endsWith("W Scenes: 锁车：响过了") && l[1].contains("push[4] 失败") && l[2].endsWith("同一句"), "只要指定的几种，别的不带：" + l.length + " 行");
        check(s.contains("外面") && s.contains("C.java:2") && !s.contains("C.java:3") && s.contains("Caused by: java.lang.NullPointerException: 里面\n\tat x.y(Z.java:9)\n") && !s.contains("Z.java:10"), "闪退带上原因和头几行");
        check(l[l.length - 1].length() == 161 && !s.contains("小明"), "太长的截断");
        check(Log.tail(2, "(?:Scenes|TalkHost): ").split("\n").length == 2, "只要最近几行");
    }
}
