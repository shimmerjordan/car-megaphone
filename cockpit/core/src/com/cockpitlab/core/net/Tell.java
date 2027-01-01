package com.cockpitlab.core.net;

import com.cockpitlab.core.json.Json;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 上报日志：把日志包传给作者，换回一个编号。只在用户点了“发给作者”以后才发。
 *
 * 收件的地址和凭证不写在源码里，打包时加密放进安装包（assets/tell，见 tools/tell.py），用应用自己的签名证书打开。
 * 凭证只能添新文件，看不到、改不了、删不掉里面的东西。用别的签名打的包打不开它，界面上就只有“发给别人”。
 */
public final class Tell {
    /** 再大多半不是日志了 */
    public static final int MOST = 8 << 20;
    /** 没有容易看混的字，念得出来、抄得下来 */
    private static final String ABC = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    private final String to, pass;

    public Tell(String to, String pass) { this.to = to; this.pass = pass; }

    // ------------------------------------------------------------ 打开

    /** certs 是应用的签名证书，换过签名的有好几张。都打不开就是 null */
    public static Tell open(byte[] box, List<byte[]> certs) {
        for (byte[] k : certs) {
            try {
                String[] s = unseal(box, k).split("\n");
                if (s.length == 2) return new Tell(s[0], s[1]);
            } catch (GeneralSecurityException e) { return null; }
        }
        return null;
    }

    /** 和 tools/tell.py 的 seal 是一对：16 字节的盐，16 字节的校验，后面是内容。不对就返回空的 */
    static String unseal(byte[] box, byte[] secret) throws GeneralSecurityException {
        if (box.length < 33) return "";
        byte[] key = mac(Arrays.copyOf(box, 16), secret), body = Arrays.copyOfRange(box, 32, box.length);
        if (!MessageDigest.isEqual(Arrays.copyOfRange(box, 16, 32), Arrays.copyOf(mac(key, new byte[]{'2'}, body), 16))) return "";
        for (int i = 0; i < body.length; i += 32) {
            int n = i / 32;
            byte[] pad = mac(key, new byte[]{'1', (byte) (n >> 24), (byte) (n >> 16), (byte) (n >> 8), (byte) n});
            for (int k = i; k < body.length && k < i + 32; k++) body[k] ^= pad[k - i];
        }
        return new String(body, java.nio.charset.Charset.forName("UTF-8"));
    }

    private static byte[] mac(byte[] key, byte[]... parts) throws GeneralSecurityException {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        for (byte[] p : parts) m.update(p);
        return m.doFinal();
    }

    // ------------------------------------------------------------ 发送

    /** 返回编号，像 R1231-7KQM，用户拿它来问。要在后台线程上调用 */
    public String send(byte[] zip) throws IOException {
        if (zip.length > MOST) throw new IOException("日志包太大，请用“发给别人”");
        for (int i = 0; i < 3; i++) {
            Date now = new Date();
            String id = "R" + new SimpleDateFormat("MMdd", Locale.US).format(now) + "-" + four();
            if (put(zip, id, "r/" + new SimpleDateFormat("yyyyMMdd", Locale.US).format(now) + "/" + id + ".zip")) return id;
        }
        throw new IOException("没有收下，过一会儿再试");
    }

    private static String four() {
        SecureRandom r = new SecureRandom();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 4; i++) s.append(ABC.charAt(r.nextInt(ABC.length())));
        return s.toString();
    }

    private static String field(String cut, String name, String v) {
        return "--" + cut + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + v + "\r\n";
    }

    /** 返回 false 表示这个编号有人用了，换一个 */
    private boolean put(byte[] zip, String id, String key) throws IOException {
        String cut = "----cockpit" + id;
        byte[] head = (field(cut, "key", key) + field(cut, "token", pass) + "--" + cut + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + id
                + ".zip\"\r\nContent-Type: application/zip\r\n\r\n").getBytes("UTF-8"), tail = ("\r\n--" + cut + "--\r\n").getBytes("UTF-8");
        int code;
        Map<String, Object> r;
        HttpURLConnection c = (HttpURLConnection) new URL(to).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setDoOutput(true);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setFixedLengthStreamingMode(head.length + zip.length + tail.length);
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + cut);
            c.setRequestProperty("User-Agent", "app-report");
            try {
                OutputStream o = c.getOutputStream();
                try { o.write(head); o.write(zip); o.write(tail); } finally { o.close(); }
            } catch (java.net.SocketException e) { /* 那边没等收完就回绝了，下面看它说什么 */ }
            code = c.getResponseCode();
            r = read(code < 400 ? c.getInputStream() : c.getErrorStream());
        } catch (javax.net.ssl.SSLException e) { throw new IOException("连接不安全，已停下。看看日期时间对不对，或者换个网络"); }
        // 不把系统给的原话抛出去：里面有收件的地址，而日志会交到别人手里
        catch (IOException e) { throw new IOException("没有传上去，换个网络再试"); }
        finally { c.disconnect(); }
        // 被 Wi-Fi 的登录页拦住也是 200，要看它是不是真收下了
        if (code == 200 && key.equals(Json.str(r, "key", ""))) return true;
        if (code == 614) return false;
        throw new IOException(code == 200 ? "没有传上去，这个网络可能要先登录" : code == 401 ? "上报的凭证过期了，先更新应用" : code == 413 ? "日志包太大，请用“发给别人”" : "没有收下（" + code + "），过一会儿再试");
    }

    private static Map<String, Object> read(InputStream in) throws IOException {
        if (in == null) return Json.map();
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; o.size() < 65536 && (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return Json.parseObj(o.toString("UTF-8"));
        } catch (Json.ParseError e) { return Json.map(); }
        finally { in.close(); }
    }
}
