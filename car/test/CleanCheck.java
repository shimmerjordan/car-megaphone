package com.car.talk.link;

import java.util.Random;
import java.util.regex.Pattern;

/** 日志交出去之前的那一道：通话短信、账号密码、手机号、邮箱、位置、车架号没了，排查问题要用的一个字不少。用的都是编出来的 */
public class CleanCheck {
    static int bad;
    static void check(boolean ok, String name) { if (!ok) bad++; System.out.println((ok ? "  通过  " : "  失败  ") + name); }

    public static void main(String[] a) {
        System.out.println("== 日志交出去之前");
        /* 打过的字、歌名、文件名、手机名称、局域网地址、总里程都有用，一个字不动 */
        String keep = "01-02 08:00:00.000 W TtsHelper: 合成 \"前面的车请让一让\" 1830ms\n01-02 08:00:01.000 W PhoneLink: 手机连上了：小明的手机，版本 20000\n01-02 08:00:02.000 I CarLink: 找到 192.168.31.77 小明的坦克\n"
                + "01-02 08:00:03.000 W CarLink: 连接断了: java.net.ConnectException: failed to connect to /192.168.31.77 (port 18288) from /192.168.31.5 (port 40112) after 3000ms: isConnected failed: ECONNREFUSED\n"
                + "01-02 08:00:04.000 W AudioDecoder: 解码失败 /storage/emulated/0/Music/小明唱的 (Live) 晴天.mp3: java.io.IOException: 读不了\n01-02 08:00:05.000 W SoundLib: 存入音效 小明 3.50 秒，共 12 个\n01-02 08:00:06.000 I 点了: car/say {\"op\":\"say\",\"text\":\"小明你好\",\"vol\":30}\n"
                + "01-02 08:00:07.000 W LiveTalk: push[3] 上传+还原=41ms / 分片=200ms\n01-02 08:00:07.100 I QnxClient: telnet root 登录成功 193.18.1.200:23\n01-02 08:00:07.200 I CarState: 按 log:avasSvr [signalAdapter][#]BCM3_DoorLockSts value:#@3 判断车门锁，[1] / [2, 3]\n"
                + "01-02 08:00:07.400 W BallTalk: 片120 采集=-23.51 输出=-9.00012 0.123456\n01-02 08:00:07.500 E 闪退: 线程 main\njava.lang.IllegalStateException: x\n\tat com.car.talk.TalkHost.a(TalkHost.java:120)\n"
                + "局域网地址：[wlan0 192.168.31.5, eth0 193.18.1.201]，二维码用 [192.168.31.5]\n总里程（11600204） 23456.0，状态 0\n\"car.basic.total_odometer\": \"2：23456\"\n\n最后一行没有换行";
        for (String f : new String[]{"车机/运行记录.txt", "手机/操作记录.txt", "车机/检查结果.txt", "座舱/诊断报告.json"}) check(Clean.file(f, keep).equals(keep), f + "：排查问题要用的，一个字不动" + diff(keep, Clean.file(f, keep)));

        String s = Clean.file("车机/运行记录.txt", "01-02 08:00:00.000 W TtsHelper: 合成 \"挪车请打 13812345678\" 1830ms\n01-02 08:00:01.000 W Ai: 服务回了 401：Incorrect API key provided: sk-abcdef1234567890. some.one@example.com\n"
                + "01-02 08:00:02.000 I TalkHost: 在 39.904212 116.407394 附近，网卡 02:11:22:33:44:55，车架号 LTEST4A50NF123456\n01-02 08:00:03.000 I 点了: car/auto {\"lat\":31.2304161,\"lng\":121.4737013,\"name\":\"公司\"}\n01-02 08:00:04.000 I 点了: car/x {\"user\":\"root\",\"pass\":\"abc 123\"}\n");
        check(!Pattern.compile("13812345678|sk-abc|example|39\\.90|116\\.40|31\\.23|121\\.47|02:11|LTEST|abc 123").matcher(s).find(), "手机号、密钥、密码、邮箱、位置、车架号、网卡地址都没了\n" + s);
        check(s.contains("合成 \"挪车请打 （手机号）\" 1830ms") && s.contains("服务回了 401：Incorrect API key provided: ") && s.contains("\"name\":\"公司\"") && s.contains("\"user\":\"root\",\"pass\":\"（密码）\""), "同一行里别的还在");
        String say = "喊话\n小明这里坏了\n\n联系方式：13812345678\n";
        check(Clean.file("哪里不对.txt", say).equals(say), "用户自己写的说明和联系方式原样带上");

        tape();
        same();
        fast();
        System.out.println(bad == 0 ? "全部通过" : "有 " + bad + " 项没通过");
        System.exit(bad == 0 ? 0 : 1);
    }

    static String diff(String a, String b) {
        String[] x = a.split("\n"), y = b.split("\n");
        for (int i = 0; i < x.length; i++) if (i >= y.length || !x[i].equals(y[i])) return "\n      " + x[i] + "\n      " + (i < y.length ? y[i] : "没了");
        return "";
    }

    static final String[] CAR = {"Jan 02 08:00:00.123 avasSvr.1736797 slog 0 [signalAdapter][1662]BCM3_DoorLockSts value:3", "Jan 02 08:00:00.124 HMI.1 slog 0 [WarningPageCtr.cpp][88] doorWarn=1 seatWarn=0", "Jan 02 08:00:00.125 PRO.2 slog 0 broadcast 3276821,133 -0.078060 ;",
            "Jan 02 08:00:00.126 CLST.3 slog 0 [BroadcastTripComputer][769]TC data: 570, 28395, 4, 6", "Jan 02 08:00:00.127 x.4 slog 0 contactor status 1 control=3 lock cur=0 allocation", "Jan 02 08:00:00.128 x.4 slog 0 01 02 03 04 05 06 07 08 09 0a 0b 0c 0d end", "Jan 02 08:00:00.129 BMS.5 slog 0 cell 3.305112 V 25.12 C 0x15200b82",
            "Jan 02 08:00:00.130 CLST.1 slog 0 ODO value = 23456", "Jan 02 08:00:00.131 PRO.1 slog 0 broadcast 7012373,0 23456.700000 ;", "Jan 02 08:00:00.132 HMI.1 slog 0 song name 晴天", "Jan 02 08:00:00.133 NAVI.1 slog 0 next road xx"};
    static final String[] HIDE = {"Jan 02 08:00:00.123 BT.1 slog 0 phone number 13812345678", "Jan 02 08:00:00.123 BT.1 slog 0 incoming_call xx", "Jan 02 08:00:00.123 MSG.1 slog 0 sms from xx", "Jan 02 08:00:00.123 x.1 slog 0 account=xx", "Jan 02 08:00:00.123 x.1 slog 0 pos 116.3971281,39.9165279"};

    static void tape() {
        StringBuilder b = new StringBuilder("## 08:00:00.000 开机记录，鸣野 2.0.0，系统 1553\n"), want = new StringBuilder(b);
        for (int i = 0; i < CAR.length; i++) { b.append(CAR[i]).append('\n').append(HIDE[i % HIDE.length]).append('\n'); want.append(CAR[i]).append('\n'); }
        String end = "## 08:00:01.000 认出了 锁车\nJan 02 08:00:02.000 HMI.1 slog 0 show 你好 ";
        b.append(end).append("13812345678\n");
        want.append(end).append("（手机号）\n## 通话短信、账号、位置有关的去掉了 ").append(CAR.length).append(" 行\n");
        String s = Clean.file("车机/boot_log_0102_080000.txt", b.toString());
        check(s.equals(want.toString()), "黑匣子：车的行一字不差，歌名、路名、总里程也在；通话短信、账号、位置整行去掉，写明去掉了几行" + diff(want.toString(), s));
        String flow = "01-02 08:00:00.000 PRO broadcast 7012373,0 23456.7 ;\n01-02 08:00:00.100 CLST ODO value = 23456\n01-02 08:00:00.200 avasSvr 锁 value:3\n";
        check(Clean.file("车机/车辆信号记录.txt", flow).equals(flow) && Clean.heard(CAR[7]).equals(CAR[7]) && Clean.heard(CAR[8]).equals(CAR[8]), "流水里的总里程也在");
        check(Clean.heard(CAR[9]).isEmpty() && Clean.heard(CAR[10]).isEmpty() && Clean.heard(HIDE[0]).isEmpty(), "一直在记的流水，不记歌曲、导航的行");
    }

    /** 只在可疑的位置上比，和整行从头比到尾的结果要一样 */
    static void same() {
        Pattern all = Pattern.compile("(?i)phone|contact(?!or)|caller|(?<![a-z])call(?:s|er|ing|_?(?:num|name|log))?(?![a-z])|(?:incoming|outgoing|missed)_?call|(?<![a-z])dial(?:ed|ing|_?num)?(?![a-z])|(?<!u)sms(?!g)"
                + "|lyric|song|artist|album|track_?(?:name|title)|music|(?<!im)media|title|navi|(?<!b)road|street|(?<![a-z])poi(?![a-z])|poi_?(?:name|info)|destination|latitude|longitude|(?<![a-z])(?:lat|lon|lng|gps)(?![a-z])|(?<!al)location"
                + "|ssid|wifi|passw|token|account|user_?name|e-?mail|nickname|iccid|imei|imsi|(?<![a-z])vin(?![a-z])");
        String[] w = ("phone contact contactor caller call calls calling call_num recall incoming_call missedcall outgoing dial dialed redial diagram sms usms smsg lyric song songs artist art album track trackname track_title music immedia media title subtitle navi nav broad road street stream poi point poi_info"
                + " destination dest latitude lat latch longitude lon long lng gps location allocation lock ssid wifi passw pass token account access username user_name user e-mail email mail nickname iccid imei imsi vin vine ODO odometer diode mileage mile broadcast 7012373, 7012374, value 3 = _ : lock cur").split(" ");
        String[] gap = {" ", "", "_", "-", ":", "=", "1"};
        Random r = new Random(11);
        int hit = 0;
        for (int i = 0; i < 200000; i++) {
            StringBuilder b = new StringBuilder("x");
            for (int k = 1 + r.nextInt(3); k > 0; k--) { String x = w[r.nextInt(w.length)]; b.append(gap[r.nextInt(gap.length)]).append(r.nextInt(4) == 0 ? x.toUpperCase() : x); }
            boolean want = all.matcher(b).find();
            if (want) hit++;
            if (Clean.heard(b.toString()).isEmpty() != want) { check(false, "「" + b + "」该" + (want ? "去掉" : "留下")); return; }
        }
        check(hit > 20000 && hit < 190000, "二十万个拼出来的词，和从头比到尾的结果一样，该去掉的 " + hit + " 个");
    }

    /** 一包里的黑匣子加起来几十万行，车机上不能算太久。一份最多 3 MB（BlackBox.MAX），所以一份一份地算，和真的一样 */
    static void fast() {
        Random r = new Random(3);
        int rows = 300000, files = 8;
        long all = 0;
        boolean same = true;
        for (int f = 0; f <= files; f++) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < rows / files; i++) b.append(CAR[r.nextInt(CAR.length)]).append(' ').append(r.nextInt(100000)).append('\n');
            String s = b.toString();
            long t = System.nanoTime();
            String o = Clean.tape(s);
            if (f > 0) all += System.nanoTime() - t;        // 头一份让 Java 热起来，不算时间
            same &= o.equals(s);
        }
        long ms = all / 1000000;
        check(same && ms < 2500, rows / 10000 + " 万行黑匣子用了 " + ms + " 毫秒");
    }
}
