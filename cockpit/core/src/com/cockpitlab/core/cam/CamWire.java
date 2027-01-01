package com.cockpitlab.core.cam;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

/**
 * 画面在网上的样子，一段接一段：一个字节的种类、四个字节的长度、八个字节的时刻，然后是内容。
 * 种类除了 {@link Eyes.Sink} 里那几种，还有 N（一句话，也用来报平安）、E（结束的原因）、L（后面的画面是原样的，要收的人自己照这个摆，内容是 {@link Eyes.Look} 的 JSON）。
 *
 * 给手机的几路合在一条里（见 {@link Cams.Show}），一段是：四个字节的长度，然后是这么长的一块：第几路、种类各一个字节，八个字节的时刻，内容。
 * 中间转手的人（鸣野的主进程）只认长度，这一块原样送走，不用拆开再拼。
 */
public final class CamWire {
    /** 一帧最多这么大，再大就是读乱了。鸣野那条加密连接一次最多送 4 MB，留一点给它自己的头尾 */
    private static final int MAX = (4 << 20) - 64;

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

    /** 合在一条里的那一块，内容前面有这么长 */
    public static final int HEAD = 10;

    /** 合在一条里的一段，i 是第几路 */
    static void write(DataOutputStream o, int i, Frame f) throws IOException {
        o.writeInt(HEAD + f.data.length);
        o.writeByte(i);
        o.writeByte(f.kind);
        o.writeLong(f.us);
        o.write(f.data);
    }

    /** 读合在一条里的一段，放进 into，不够大就换一块新的，n[0] 是多长。对方正常断开返回 null */
    public static byte[] block(DataInputStream in, byte[] into, int[] n) throws IOException {
        int k = in.read();
        if (k < 0) return null;
        n[0] = k << 24 | in.readUnsignedByte() << 16 | in.readUnsignedShort();
        if (n[0] < HEAD || n[0] > MAX) throw new IOException("画面读乱了");
        if (into.length < n[0]) into = new byte[Math.max(n[0], Math.min(MAX, into.length * 2))];
        in.readFully(into, 0, n[0]);
        return into;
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
