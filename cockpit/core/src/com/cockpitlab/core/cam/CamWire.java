package com.cockpitlab.core.cam;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

/**
 * 画面在网上的样子，一段接一段：一个字节的种类、四个字节的长度、八个字节的时刻，然后是内容。
 * 种类除了 {@link Eyes.Sink} 里那几种，还有 N（一句话，也用来报平安）、E（结束的原因）、L（后面的画面是原样的，要收的人自己照这个摆，内容是 {@link Eyes.Look} 的 JSON）。
 */
public final class CamWire {
    /** 一帧最多这么大，再大就是读乱了 */
    private static final int MAX = 4 << 20;

    public static final class Frame {
        public final char kind;
        public final long us;
        public final byte[] data;
        public Frame(char kind, long us, byte[] data) { this.kind = kind; this.us = us; this.data = data; }
        public String text() {
            try { return new String(data, "UTF-8"); } catch (java.io.UnsupportedEncodingException e) { return ""; }
        }
    }

    public static Frame text(char kind, String s) {
        try { return new Frame(kind, 0, s.getBytes("UTF-8")); } catch (java.io.UnsupportedEncodingException e) { return new Frame(kind, 0, new byte[0]); }
    }

    public static void write(DataOutputStream o, Frame f) throws IOException {
        o.writeByte(f.kind);
        o.writeInt(f.data.length);
        o.writeLong(f.us);
        o.write(f.data);
    }

    /** 对方正常断开返回 null */
    public static Frame read(DataInputStream in) throws IOException {
        int k = in.read();
        if (k < 0) return null;
        int n = in.readInt();
        if (n < 0 || n > MAX || "CKPJNEL".indexOf(k) < 0) throw new IOException("画面读乱了");
        long us = in.readLong();
        byte[] b = new byte[n];
        try { in.readFully(b); } catch (EOFException e) { return null; }
        return new Frame((char) k, us, b);
    }

    private CamWire() { }
}
