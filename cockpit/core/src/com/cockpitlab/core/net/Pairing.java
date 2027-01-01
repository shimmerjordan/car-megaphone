package com.cockpitlab.core.net;

import com.cockpitlab.core.guard.Prefs;
import com.cockpitlab.core.json.Json;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 配对：车机屏幕上显示 6 位数字，手机输入一次后换到长期口令。车机只存口令的哈希。 */
public final class Pairing {
    private static final long OPEN_MS = 180000;
    private static final long LOCK_MS = 30000;
    private static final int MAX_PEERS = 8;

    private final Prefs prefs;
    private final SecureRandom rnd = new SecureRandom();
    private String pin;
    private long until, lockedUntil;
    private int misses;
    /** 每个口令最近一次来访的时间，按口令的哈希记 */
    private final Map<String, Long> seen = new HashMap<String, Long>();

    public Pairing(Prefs prefs) { this.prefs = prefs; }

    public synchronized String open(long up) {
        pin = String.format("%06d", rnd.nextInt(1000000));
        until = up + OPEN_MS;
        misses = 0;
        return pin;
    }

    public synchronized void shut() { pin = null; }

    /** 正在显示的配对码，过期返回 null */
    public synchronized String pin(long up) {
        if (pin != null && up > until) pin = null;
        return pin;
    }

    public synchronized long left(long up) { return pin == null ? 0 : Math.max(0, (until - up) / 1000); }

    /** dev 是手机自己生成的固定编号，同一部手机重新配对时替换掉旧的那条 */
    public synchronized String pair(String got, String name, String dev, long up, long wall) throws HttpServer.Halt {
        if (up < lockedUntil) throw new HttpServer.Halt(429, "输错太多次，" + ((lockedUntil - up) / 1000 + 1) + " 秒后再试");
        String want = pin(up);
        if (want == null) throw new HttpServer.Halt(403, "车机上没有打开配对。请在车机「调试」页点“显示配对码”");
        if (!same(want, got == null ? "" : got)) {
            if (++misses >= 5) {
                lockedUntil = up + LOCK_MS;
                open(up);
                throw new HttpServer.Halt(429, "输错太多次，配对码已更换，30 秒后再试");
            }
            throw new HttpServer.Halt(403, "配对码不对，还能试 " + (5 - misses) + " 次");
        }
        byte[] b = new byte[24];
        rnd.nextBytes(b);
        String token = hex(b);
        List<Object> peers = new ArrayList<Object>();
        String d = dev == null || dev.length() > 40 ? "" : dev;
        for (Object o : peers()) if (d.isEmpty() || !d.equals(Json.str(Json.obj(o), "dev", ""))) peers.add(o);
        while (peers.size() >= MAX_PEERS) peers.remove(0);
        String n = name == null || name.trim().isEmpty() ? "手机" : name.trim();
        peers.add(Json.map("name", n.length() > 30 ? n.substring(0, 30) : n, "hash", sha(token), "at", wall, "dev", d));
        seen.put(sha(token), up);
        prefs.set("peers", peers);
        pin = null;
        return token;
    }

    /** 口令对应的手机名；不认识返回 null */
    public synchronized String who(String token, long up) {
        if (token == null || token.length() != 48) return null;
        String h = sha(token);
        for (Object o : peers()) {
            Map<String, Object> p = Json.obj(o);
            if (!same(Json.str(p, "hash", ""), h)) continue;
            seen.put(h, up);
            return Json.str(p, "name", "手机");
        }
        return null;
    }

    public synchronized List<Object> peers() { return new ArrayList<Object>(Json.arr(prefs.raw("peers"))); }

    /** 这部手机现在连着没有。看日志时最多 8 秒才来一次 */
    public synchronized boolean online(Object peer, long up) {
        Long at = seen.get(Json.str(Json.obj(peer), "hash", ""));
        return at != null && up - at < 12000;
    }

    public synchronized boolean online(long up) {
        for (Object o : peers()) if (online(o, up)) return true;
        return false;
    }

    public synchronized void remove(int i) {
        List<Object> p = peers();
        if (i >= 0 && i < p.size()) { p.remove(i); prefs.set("peers", p); }
    }

    private static boolean same(String a, String b) {
        try { return MessageDigest.isEqual(a.getBytes("UTF-8"), b.getBytes("UTF-8")); }
        catch (java.io.UnsupportedEncodingException e) { return false; }
    }

    static String sha(String s) {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    public static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }
}
