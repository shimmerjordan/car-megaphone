package com.cockpitlab.core.cap;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 请 QNX 录环视画面的那几句话。整个应用只有这里会在 QNX 上留下东西，别的命令照旧只读（见 Qnx.refuse）。
 *
 * 句子都写死，能变的只有第几路、端口、收画面的地址、录多少张，而且先查过才放进去。
 * 写的文件只有 /tmp/ck_cam 开头的，在内存里，断电就没了。停的只有用我们自己的设置文件启动的录像程序，原厂的一个不碰。
 *
 * 设置和启动的写法照同款车上跑通过的来，只有文件名和一次录多久是自己的。画面文件必须叫 .h264：设置里没有写编码格式，程序多半是看名字认的。
 */
public final class CamCmd {
    /** 环视四个镜头在 QNX 里的编号 */
    public static final int FIRST = 4, LAST = 7;
    /**
     * 一次录多少张，30 张是一秒：五分钟；三小时。开一次、停一次都可能拖慢整台车机，所以能录久就录久。
     * 同款车上跑通过的是一直录，可应用万一突然没了，就没人去停它，所以有个头。画面文件会变大的才录短的，它写在那边的内存里。
     * 换新的要几路一起停，画面会断一阵，所以不知道会不会变大的也先录长的
     */
    public static final int SHORT = 9000, LONG = 324000;
    /** 列出我们留在那边的文件 */
    public static final String LIST = "ls -l /tmp/ck_cam*";
    private static final String AT = "/tmp/ck_cam";
    private static final Pattern IP = Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");
    private static final Pattern MINE = Pattern.compile("\\s*([1-9]\\d{0,9})\\s+(?:/[\\w./-]*/)?camcorder -n VCAP_ENCODE -s 1 -c " + AT + "([" + FIRST + "-" + LAST + "])\\.cfg\\s*");
    private static final Pattern ANY = Pattern.compile("\\s*\\d+\\s+(?:/[\\w./-]*/)?camcorder(?:\\s.*)?");

    final String text;

    private CamCmd(String text) { this.text = text; }

    private static int ok(int cam) {
        if (cam < FIRST || cam > LAST) throw new IllegalArgumentException("没有第 " + cam + " 路");
        return cam;
    }

    public static String config(int cam) { return AT + ok(cam) + ".cfg"; }

    /** 录像程序自己写的画面文件。我们不读它，只看它多大 */
    public static String file(int cam) { return AT + ok(cam) + ".h264"; }

    /** 录像程序自己说了什么 */
    public static String log(int cam) { return AT + ok(cam) + ".log"; }

    /** 设置文件里的每一行 */
    static String[] lines(int cam, String to, int port, int frames) {
        Matcher m = IP.matcher(to);
        boolean good = m.matches();
        for (int i = 1; good && i <= 4; i++) good = Integer.parseInt(m.group(i)) < 256;
        if (!good) throw new IllegalArgumentException("地址不对：" + to);
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("端口不对：" + port);
        if (frames < 30 || frames > LONG) throw new IllegalArgumentException("张数不对：" + frames);
        return new String[]{"QcarcamInput=" + ok(cam), "OutputFrameWidth=1280", "OutputFrameHeight=960", "FrameWidth=1280", "FrameHeight=960", "FPS=30", "Bitrate=2000000",
                "NumFrames=" + frames, "InputFormat=3", "OutFile=" + file(cam), "EnableNetworkSink=1", "EnableRTP=1", "RemoteIP=" + to, "DestPort=" + port, "PayLoadType=RTP_H264", "IFrameRequestPeriod=15"};
    }

    /** 写好以后 cat 出来应该是什么样 */
    public static String expect(int cam, String to, int port, int frames) {
        StringBuilder b = new StringBuilder();
        for (String s : lines(cam, to, port, frames)) b.append(b.length() == 0 ? "" : "\n").append(s);
        return b.toString();
    }

    /** 写设置文件。终端一行放不下，分几句 */
    public static List<CamCmd> write(int cam, String to, int port, int frames) {
        List<CamCmd> l = new ArrayList<CamCmd>();
        StringBuilder b = new StringBuilder();
        String f = config(cam), sep = "";
        for (String s : lines(cam, to, port, frames)) {
            // 等号后面的数字和 > 之间要空一格，挨着会被当成文件编号
            String one = "echo " + s + (l.isEmpty() && b.length() == 0 ? " >" : " >>") + f;
            if (b.length() + one.length() > 190) { l.add(new CamCmd(b.toString())); b.setLength(0); sep = ""; }
            b.append(sep).append(one);
            sep = ";";
        }
        l.add(new CamCmd(b.toString()));
        return l;
    }

    /** 开始录。log 是把它说的话留一份，平常都留：没有画面时只有它自己知道为什么 */
    public static CamCmd start(int cam, boolean log) {
        return new CamCmd("camcorder -n VCAP_ENCODE -s 1 -c " + config(cam) + " > " + (log ? log(cam) : "/dev/null") + " 2>&1 &");
    }

    /** 这台车上有没有这个录像程序：有就打出它在哪，没有返回值不是 0 */
    public static CamCmd find() { return new CamCmd("command -v camcorder"); }

    /** pidin ar 里的这一行是不是我们开的录像程序：是第几路，不是返回 0 */
    public static int mine(String line) {
        Matcher m = MINE.matcher(line);
        return m.matches() ? Integer.parseInt(m.group(2)) : 0;
    }

    /** 这一行是几号进程，不是我们开的返回 0。进程号一路往上加，先开的小 */
    public static long pid(String line) {
        Matcher m = MINE.matcher(line);
        return m.matches() ? Long.parseLong(m.group(1)) : 0;
    }

    /** pidin ar 里的这一行是不是别人开的录像程序。只告诉用户，不去停 */
    public static boolean other(String line) { return ANY.matcher(line).matches() && mine(line) == 0; }

    /**
     * 请 pidin ar 里这一行说的程序自己停。不是我们开的返回 null，外面没有别的办法指定要停谁。
     * 没有强行停（-9）：编码用到一半被掐断，两边合用的显卡和编码器会跟着卡住，实车上碰到过
     */
    public static CamCmd kill(String line) { return stop(line, "kill "); }

    /** 也是请它自己停，和在终端里按 Ctrl-C 一样：这一类程序多半会收拾好再退 */
    public static CamCmd ask(String line) { return stop(line, "kill -2 "); }

    private static CamCmd stop(String line, String how) {
        Matcher m = MINE.matcher(line);
        return !m.matches() || m.group(1).equals("1") ? null : new CamCmd(how + m.group(1));
    }

    /** 删掉这一路的临时文件。.out 是 0.6.0 留下的 */
    public static CamCmd clean(int cam) { return new CamCmd("rm -f " + config(cam) + " " + file(cam) + " " + log(cam) + " " + AT + cam + ".out"); }

    @Override public String toString() { return text; }
}
