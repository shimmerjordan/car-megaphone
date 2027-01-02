package com.cockpitlab.core.cap;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 登录车外的 QNX（telnet），只读。仪表和 HUD 都跑在那边。
 *
 * 能发的命令全在 refuse() 里，不在表上的一个字也发不出去：没有写文件、没有改设置、没有管道和重定向。
 * 唯一的例外是环视摄像头，它的几句话写死在 CamCmd 里，从 run(CamCmd…) 走，别的东西进不来。
 * QNX 最多让 8 个人同时登录，车外喊话自己要用 5 个，所以读日志和采集只占 1 个，环视另占 1 个，办完就退。
 *
 * 收到的每一行按 ISO-8859-1 读成文字，一个字节对一个字，写回文件时原样不变。要给人看的时候用 human()。
 */
public final class Qnx implements Closeable {
    static final Charset LATIN = Charset.forName("ISO-8859-1"), UTF = Charset.forName("UTF-8");
    /** 终端一行最多收 255 字节，再长就断在半截 */
    static final int LINE_MAX = 250;

    /** 返回 false 表示够了，不用再读 */
    public interface Sink { boolean line(String raw) throws IOException; }

    public interface Keep { boolean on(); }

    public static class Refused extends IOException {
        Refused(String m) { super(m); }
    }

    /** 登录要密码，坦克 500 这样。不去猜 */
    public static final class Locked extends Refused {
        Locked() { super("这台车的仪表系统要密码，登录不进去"); }
    }

    // ------------------------------------------------------------ 只读名单

    private static final String PATH = "/[A-Za-z0-9._/+@=,-]*";
    private static final Pattern OK = Pattern.compile("uname -a|date|mount|df -k|ifconfig -a|netstat -(?:rn|an)|slog2info(?: -W| -b [A-Za-z0-9_]+(?:,[A-Za-z0-9_]+)*(?: -W)?)?"
            + "|pidin(?: (?:ar|channels|env|extsched|family|fds|flags|info|irqs|libs|mem|net|pmem|sched|syspage|threads|timers|ttimes))?"
            // 后面几个把图片、字库这类二进制文件转成文字打出来，补采时用。车上有哪个就用哪个
            + "|use " + PATH + "|ls -l[Rd]? " + PATH + "|ls -l /tmp/ck_cam\\*|(?:cat|od -An -v -tx1|hd -v|xxd -p|base64|openssl base64 -in) " + PATH);
    /** /dev/screen 下面这几种是纯文字快照。同目录的 requests、ctx、blt 和图像缓冲是二进制，command 能改屏幕，都不碰 */
    private static final Pattern SCREEN = Pattern.compile("/dev/screen/\\d+/(?:(?:dpy|win)-[0-9A-Za-z]+|(str-[0-9A-Za-z]+)/\\1)");

    /** 这条命令能不能发。能发返回 null，否则返回原因 */
    public static String refuse(String cmd) {
        if (!OK.matcher(cmd).matches()) return "不在只读名单里";
        int k = cmd.indexOf('/');
        if (k < 0) return null;
        String p = cmd.substring(k);
        if (p.length() > 170) return "路径太长";
        for (String seg : p.split("/")) if (seg.equals("..") || seg.equals(".")) return "路径里不能有点号目录";
        if (p.contains("//")) return "路径不对";
        if (!cmd.startsWith("ls ")) {
            if (cmd.startsWith("cat ") && SCREEN.matcher(p).matches()) return null;
            // 设备和进程的内存读了会有动作，或者没完没了
            if (under(p, "/dev") || under(p, "/proc") || under(p, "/net") || p.endsWith("/")) return "不能读设备和进程";
        }
        if (cmd.startsWith("ls -lR") && (p.equals("/") || under(p, "/proc") || under(p, "/net") || p.equals("/dev") || p.equals("/dev/"))) return "范围太大";
        return null;
    }

    private static boolean under(String p, String dir) { return p.equals(dir) || p.startsWith(dir + "/"); }

    // ------------------------------------------------------------ 连接

    private final Socket s;
    private final InputStream in;
    private final OutputStream out;
    /** 已经收到、还没用掉的干净字节，协商和 IAC 都去掉了 */
    private final byte[] clean = new byte[16384];
    private int at, end;
    private final byte[] net = new byte[16384];
    private int iac, verb;
    private int n;
    private String nice = "";
    private volatile boolean closed;
    private final Slot slot;

    private Qnx(Socket s, Slot slot) throws IOException {
        this.s = s;
        this.slot = slot;
        in = s.getInputStream();
        out = s.getOutputStream();
    }

    /** 那边一共只有八个名额，我们每样事最多占一个：上一个放掉了，下一个才登 */
    private static final class Slot {
        /** 断开以后，那边过一小会儿才真的放出名额 */
        static final long FREE = 300, WAIT = 8000;
        int used;
        long freed = System.nanoTime() - FREE * 1000000;

        synchronized void take(Keep keep) throws IOException {
            long from = System.nanoTime();
            // 等太久就不等了：宁可多占一个，也不能从此连不上
            while (used > 0 && System.nanoTime() - from < WAIT * 1000000 || System.nanoTime() - freed < FREE * 1000000) {
                if (!keep.on()) throw new IOException("已停止");
                try { wait(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("已停止"); }
            }
            used++;
        }

        synchronized void free() { used--; freed = System.nanoTime(); notifyAll(); }
    }

    private static final java.util.Map<String, Slot> SLOTS = new java.util.HashMap<String, Slot>();

    private static Slot slot(String at) {
        synchronized (SLOTS) {
            Slot s = SLOTS.get(at);
            if (s == null) SLOTS.put(at, s = new Slot());
            return s;
        }
    }

    public static Qnx open(String host, int port, Keep keep) throws IOException { return open(host, port, "", keep); }

    /** 连上并登录。车机刚醒时头一两次常常连不上，所以试三次。use 是拿来做什么：读日志和采集是空的，摄像头是 cam，两样各排各的队 */
    public static Qnx open(String host, int port, String use, Keep keep) throws IOException {
        IOException last = null;
        Slot slot = slot(host + ":" + port + use);
        for (int i = 0; i < 3 && keep.on(); i++) {
            slot.take(keep);
            Socket s = new Socket();
            try {
                s.setTcpNoDelay(true);
                s.connect(new InetSocketAddress(host, port), 3000);
                Qnx q = new Qnx(s, slot);
                q.login(keep);
                return q;
            } catch (IOException e) {
                close(s);
                slot.free();
                last = e;
                if (e instanceof Refused) throw e;
            }
            nap(800L * (i + 1), keep);
        }
        throw last != null ? last : new IOException("已停止");
    }

    private static void close(Socket s) {
        try { s.close(); } catch (IOException e) { /* 对面已经断了 */ }
    }

    static void nap(long ms, Keep keep) {
        long to = System.nanoTime() + ms * 1000000;
        try { while (keep.on() && System.nanoTime() < to) Thread.sleep(50); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void login(Keep keep) throws IOException {
        StringBuilder b = new StringBuilder();
        String got = expect(b, "login:|#\\s*$|in use|refused", 25000, keep);
        if (got == null) throw new IOException("QNX 没有应答" + tail(b));
        if (got.equals("in use")) throw new Refused("QNX 的登录名额满了。关掉车外喊话，等半分钟再试");
        if (got.equals("refused")) throw new Refused("QNX 不让登录" + tail(b));
        if (got.equals("login:")) {
            b.setLength(0);
            write("root\n");
            got = expect(b, "#\\s*$|[Pp]assword:|incorrect|denied|in use", 12000, keep);
            if (got == null) throw new IOException("QNX 登录后没有回应" + tail(b));
            if (got.equals("in use")) throw new Refused("QNX 的登录名额满了。关掉车外喊话，等半分钟再试");
            if (!got.startsWith("#")) throw new Locked();
        }
        // 降低优先级，不和仪表抢。个别系统没有 nice，那就按普通优先级
        nice = "nice -n 5 ";
        if (run("uname -a", 6000, 4096, null, keep).code != 0) nice = "";
    }

    private static String tail(StringBuilder b) {
        String t = b.toString().replaceAll("[\\x00-\\x1f]+", " ").trim();
        return t.isEmpty() ? "" : "，只收到“" + human(t.length() > 80 ? t.substring(t.length() - 80) : t) + "”";
    }

    /** 等到出现某个样子，返回匹配到的那一段（去掉空白）；超时返回 null */
    private String expect(StringBuilder b, String regex, long ms, Keep keep) throws IOException {
        Pattern p = Pattern.compile(regex);
        long to = System.nanoTime() + ms * 1000000;
        while (keep.on()) {
            Matcher m = p.matcher(b);
            // 提示符后面还可能有字在路上，稍等一下再认
            if (m.find() && (!m.group().startsWith("#") || !fill(120))) return m.group().trim();
            if (at < end) { b.append(new String(clean, at, end - at, LATIN)); at = end; continue; }
            if (System.nanoTime() > to) return null;
            fill(200);
        }
        throw new IOException("已停止");
    }

    private void write(String t) throws IOException {
        out.write(t.getBytes(LATIN));
        out.flush();
    }

    // ------------------------------------------------------------ 收字节，顺手应付 telnet 协商

    /** 最多等 ms 毫秒。收到能用的字节返回 true */
    private boolean fill(int ms) throws IOException {
        if (at < end) return true;
        s.setSoTimeout(Math.max(1, ms));
        int k;
        try { k = in.read(net); }
        catch (SocketTimeoutException e) { return false; }
        if (k < 0) throw new IOException("QNX 断开了连接");
        at = end = 0;
        ByteArrayOutputStream say = null;
        for (int i = 0; i < k; i++) {
            int c = net[i] & 0xff;
            if (iac == 0) {
                if (c == 255) iac = 1; else clean[end++] = (byte) c;
            } else if (iac == 1) {
                if (c == 255) { clean[end++] = (byte) 255; iac = 0; }
                else if (c >= 251 && c <= 254) { verb = c; iac = 2; }
                else iac = c == 250 ? 3 : 0;
            } else if (iac == 2) {
                // DO/DONT 都回 WONT，WILL/WONT 都回 DONT：什么特性也不要，只要最朴素的字符流
                if (say == null) say = new ByteArrayOutputStream();
                say.write(255);
                say.write(verb >= 253 ? 252 : 254);
                say.write(c);
                iac = 0;
            } else if (iac == 3) { if (c == 255) iac = 4; }
            else iac = c == 240 ? 0 : 3;
        }
        if (say != null) { out.write(say.toByteArray()); out.flush(); }
        return at < end;
    }

    private final ByteArrayOutputStream part = new ByteArrayOutputStream();

    /** 读一行，不含换行。ms 毫秒没有新内容返回 null，已经收到的半行留着 */
    private String line(int ms) throws IOException {
        while (true) {
            while (at < end) {
                byte c = clean[at++];
                if (c == '\n' || part.size() > 65536) {
                    if (c != '\n') part.write(c);
                    return take();
                }
                part.write(c);
            }
            if (!fill(ms)) return null;
        }
    }

    private String take() {
        String t = new String(part.toByteArray(), LATIN);
        part.reset();
        int e = t.length();
        while (e > 0 && t.charAt(e - 1) == '\r') e--;
        return t.substring(0, e);
    }

    // ------------------------------------------------------------ 跑一条命令

    public static final class Done {
        /** 命令的返回值；-1 表示被中途叫停，没有等到 */
        public final int code, lines;
        public final long bytes;
        /** 没读全的原因，读全了是 null */
        public final String cut;
        /** 前几行，看一眼结果用 */
        public final String head;
        Done(int code, int lines, long bytes, String cut, String head) { this.code = code; this.lines = lines; this.bytes = bytes; this.cut = cut; this.head = head; }
    }

    /**
     * 跑一条只读命令，一行一行交给 sink（可以为 null）。
     * 超过 maxBytes 或 ms 毫秒就按 Ctrl+C 叫停，连接还能接着用；叫不停才断开。
     */
    public synchronized Done run(String cmd, long ms, long maxBytes, Sink sink, Keep keep) throws IOException {
        String why = refuse(cmd);
        if (why != null) throw new Refused("“" + cmd + "”" + why);
        return read(send(cmd), ms, maxBytes, sink, keep);
    }

    /** 环视摄像头用的那几句。样子都写死在 CamCmd 里，造不出别的来 */
    public synchronized Done run(CamCmd c, long ms, Keep keep) throws IOException {
        // 末尾是 & 的已经断开了，再加分号就是语法错误
        return read(put(c.text + (c.text.endsWith("&") ? " " : ";")), ms, 1 << 16, null, keep);
    }

    /** 我们这一头的地址，请那边把画面发到这里 */
    public String local() { return s.getLocalAddress().getHostAddress(); }

    private Done read(String begin, long ms, long maxBytes, Sink sink, Keep keep) throws IOException {
        String stop = "CKEND_" + n + "_";
        long to = System.nanoTime() + ms * 1000000, bytes = 0;
        int lines = 0;
        boolean on = false;
        String cut = null;
        StringBuilder head = new StringBuilder();
        while (true) {
            String l = line(250);
            if (l != null) {
                // 命令回显里写的是 CK""BEG，这里等的是 echo 真的打出来的那一行
                if (!on) { if (l.endsWith(begin)) on = true; }
                else {
                    int k = l.lastIndexOf(stop);
                    String body = k < 0 ? l : l.substring(0, k);
                    if (k != 0) {
                        lines++;
                        bytes += body.length() + 1;
                        if (head.length() < 300) head.append(body).append('\n');
                        if (sink != null && !sink.line(body)) cut = "够了";
                        else if (bytes > maxBytes) cut = "太长，只留前面 " + (maxBytes >> 10) + " KB";
                    }
                    if (k >= 0) return new Done(num(l.substring(k + stop.length())), lines, bytes, cut, head.toString().trim());
                }
            }
            if (cut == null && !keep.on()) cut = "已停止";
            else if (cut == null && System.nanoTime() > to) cut = "超过 " + ms / 1000 + " 秒，没读完";
            if (cut != null) return new Done(halt(stop, keep.on() ? 15000 : 5000, null), lines, bytes, cut, head.toString().trim());
        }
    }

    /**
     * 按 Ctrl+C 叫停，等到收尾记号为止，返回命令的返回值。
     * 记号是紧跟着 Ctrl+C 敲进去的，车上有时会把它当成没敲完的字一起清掉：命令停了，记号却不来。所以隔一会儿再要一次。
     * 5 秒没有新日志、记号也不来，才算断了。日志一直在来，说明它不理 Ctrl+C，等它自己写完，最多等 max 毫秒。
     */
    private int halt(String stop, long max, Sink rest) throws IOException {
        long from = System.nanoTime(), heard = from, ask = from;
        for (int i = 0; ; ) {
            if (System.nanoTime() >= ask) {
                if (i % 2 == 0) out.write(3);
                out.write(("\necho CK\"\"END_" + n + "_130\n").getBytes(LATIN));
                out.flush();
                ask = System.nanoTime() + (i++ == 0 ? 400000000L : 1000000000L);
            }
            String l = line(100);
            long now = System.nanoTime();
            if (l != null) {
                int k = l.lastIndexOf(stop);
                if (k >= 0) return num(l.substring(k + stop.length()));
                // 叫停以后屏幕上还有提示符和 ^C，只留真的日志
                if (STAMP.matcher(l).lookingAt()) { heard = now; if (rest != null) rest.line(l); }
            }
            if (now - heard > 5000000000L || now - from > max * 1000000) { close(); throw new IOException("QNX 叫不停，已断开"); }
        }
    }

    private static int num(String t) {
        int e = 0;
        while (e < t.length() && Character.isDigit(t.charAt(e))) e++;
        try { return Integer.parseInt(t.substring(0, e)); } catch (NumberFormatException x) { return -1; }
    }

    /** 命令前后各打一个记号。引号是为了让回显的那一行和真的输出长得不一样。返回开头的记号 */
    private String send(String cmd) throws IOException {
        // 跟着读日志不降优先级：读慢了，环形缓冲会把没读到的盖掉
        return put((cmd.endsWith(" -W") ? "" : nice) + cmd + " 2>&1;");
    }

    private String put(String body) throws IOException {
        n++;
        String t = "echo CK\"\"BEG_" + n + ";" + body + "echo CK\"\"END_" + n + "_$?\n";
        if (t.length() > LINE_MAX) throw new Refused("命令太长");
        write(t);
        return "CKBEG_" + n;
    }

    private volatile boolean anew;

    /** 跟着读的时候，请它马上重新接一次 */
    public void again() { anew = true; }

    /** 跟着读的一段是怎么完的：该重新接了，那边自己停了，太久没有新的，收的人说够了 */
    public enum End { AGAIN, STOPPED, QUIET, ENOUGH }

    /** 每个程序开始写日志时的第一行。跟着读的时候，不管多久以前的都会先补一遍，不算听到了声音 */
    public static final String BORN = "-----ONLINE-----";

    /**
     * 跟着日志往下读一段：到 keep 说停、有人要 again()、满了 renew 毫秒，或者太久没有新的为止。first 是头一行最多等多久，quiet 是后面的。
     * 除了 ENOUGH，回来以后这个连接还能接着用。断线抛 IOException。
     */
    public synchronized End tail(String cmd, Sink sink, long renew, long first, long quiet, Keep keep) throws IOException {
        String why = refuse(cmd);
        if (why != null) throw new Refused("“" + cmd + "”" + why);
        String begin = send(cmd), stop = "CKEND_" + n + "_";
        long from = System.nanoTime(), last = from, wait = first;
        boolean on = false;
        anew = false;
        while (true) {
            String l = line(200);
            long now = System.nanoTime();
            if (l != null) {
                if (!on) { last = now; if (l.endsWith(begin)) on = true; continue; }
                if (l.contains(stop)) return End.STOPPED;
                if (!sink.line(l)) return End.ENOUGH;
                if (!l.contains(BORN)) { last = now; wait = quiet; }
            }
            boolean mute = now - last > wait * 1000000;
            if (!mute && keep.on() && !anew && now - from <= renew * 1000000) continue;
            try { halt(stop, 5000, sink); }
            catch (IOException e) { throw mute ? new IOException(wait / 1000 + " 秒没有新日志") : e; }
            return mute ? End.QUIET : End.AGAIN;
        }
    }

    /**
     * 一直跟着全部的日志往下读，直到 keep 说停。每 renew 毫秒重新接一次：slog2info 只跟着它启动时已经在的程序，后起的程序要重接才看得到。
     * 断线抛 IOException，由调用的人决定重连。
     */
    public synchronized void follow(Sink sink, long renew, long quiet, Keep keep) throws IOException {
        while (keep.on()) {
            End e = tail("slog2info -W", sink, renew, quiet, quiet, keep);
            if (e == End.ENOUGH) return;
            if (e == End.STOPPED) throw new IOException("日志自己停了");
            if (e == End.QUIET) throw new IOException(quiet / 1000 + " 秒没有新日志");
        }
    }

    private static final Pattern STAMP = Pattern.compile("[A-Z][a-z]{2} +\\d{1,2} \\d\\d:\\d\\d:\\d\\d");

    /** 退出登录，把名额还回去 */
    @Override public void close() {
        synchronized (this) { if (closed) return; closed = true; }
        try {
            s.setSoTimeout(300);
            out.write(3);
            out.write("\nexit\n".getBytes(LATIN));
            out.flush();
            long to = System.nanoTime() + 1000000000L;
            while (System.nanoTime() < to && in.read(net) >= 0) { /* 等对面先关，免得名额挂在半关闭状态 */ }
        } catch (IOException e) { /* 本来就要断 */ }
        close(s);
        slot.free();
    }

    // ------------------------------------------------------------ 编码

    /** 正常文字 → 按单字节读出来的样子 */
    static String raw(String s) { return new String(s.getBytes(UTF), LATIN); }

    /** 按单字节读出来的 → 给人看的文字 */
    public static String human(String raw) { return new String(raw.getBytes(LATIN), UTF); }
}
