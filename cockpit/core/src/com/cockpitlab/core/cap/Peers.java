package com.cockpitlab.core.cap;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从 /proc/net/tcp 里挑出和 QNX 连着的那几条：哪个应用、哪个端口。只读这张表，自己不去连。车外的地址一概不记。 */
public final class Peers {
    private Peers() { }

    /** 01 是连着的。地址按四个字节倒着写，12C1 结尾就是 193.18 开头 */
    private static final Pattern ROW = Pattern.compile("\\s*\\d+: (?:0{16}FFFF0000|)([0-9A-F]{4})12C1:([0-9A-F]{4}) (?:0{16}FFFF0000|)([0-9A-F]{4})12C1:([0-9A-F]{4}) 01 \\S+ \\S+ \\S+\\s+(\\d+) .*");

    public static final class Row {
        public final int uid, port, theirs;
        public final String host;
        Row(int uid, int port, String host, int theirs) { this.uid = uid; this.port = port; this.host = host; this.theirs = theirs; }
        @Override public String toString() { return "本机 " + port + " ↔ " + host + ":" + theirs; }
    }

    /** 不是和 QNX 的连接就是 null */
    public static Row of(String line) {
        Matcher m = ROW.matcher(line);
        if (!m.matches()) return null;
        int h = Integer.parseInt(m.group(3), 16);
        return new Row(Integer.parseInt(m.group(5)), Integer.parseInt(m.group(2), 16), "193.18." + (h & 255) + "." + (h >> 8), Integer.parseInt(m.group(4), 16));
    }
}
