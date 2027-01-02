package com.car.talk.link;

import java.util.Random;
import java.util.regex.Pattern;

/** 日志交出去之前的那一道：看得出是谁、人在哪、听什么、说什么的都没了，查问题要用的一个字不少。用的都是编出来的 */
public class CleanCheck {
    static int bad;
    static void check(boolean ok, String name) { if (!ok) bad++; System.out.println((ok ? "  通过  " : "  失败  ") + name); }

    /** 1.10.10 和以前的版本写下的，每一种都有 */
    static final String OLD = "12-28 17:33:40.000 W TtsHelper: 合成 \"小明你妈喊你回家吃饭\" 1830ms\n"
            + "12-28 17:33:41.000 W TtsHelper: 合成 \"第一行小明\n第二行\"小明\"又来\n第三行\" 900ms\n"
            + "12-28 17:33:42.000 W PhoneLink: 手机连上了：小明的手机，版本 11091\n12-28 17:33:42.100 W PhoneLink: 手机断开了：小明的手机\n"
            + "12-28 17:33:43.000 I CarLink: 找到 192.168.31.77 小明的坦克\n12-28 17:33:43.100 I CarLink: 连上了 小明的坦克，车机端 1.10.10\n"
            + "12-28 17:33:43.200 W CarLink: 连接断了: java.net.UnknownHostException: Unable to resolve host \"xiaoming.example.com\": No address associated with hostname\n"
            + "12-28 17:33:43.300 W CarLink: 连接断了: java.net.ConnectException: failed to connect to xiaoming.example.com/10.1.2.3 (port 18288) from /192.168.31.5 (port 40112) after 3000ms: isConnected failed: ECONNREFUSED\n"
            + "12-28 17:33:44.000 W AudioDecoder: 解码失败 /storage/emulated/0/Music/小明唱的 (Live) 晴天.mp3: java.io.IOException: 读不了\n"
            + "12-28 17:33:44.100 W MusicEngine: 打不开 /storage/1A2B-3C4D/小明/a b.flac: java.io.FileNotFoundException: /storage/1A2B-3C4D/小明/a b.flac: open failed: ENOENT\n"
            + "12-28 17:33:44.200 W Files: 传「小明的歌.mp3」: java.io.IOException: 断了\n12-28 17:33:44.300 W Backdrop: 收不下「小明.jpg」: java.io.IOException\n"
            + "12-28 17:33:45.000 W SoundLib: 存入音效 小明 3.50 秒 3.50 秒，共 12 个\n12-28 17:33:45.100 W SoundLib: 读不出 小明: java.io.IOException\n12-28 17:33:45.200 W SoundLib: 声音包里的 小明 没收进来: java.lang.Exception: 太短\n"
            + "12-28 17:33:46.000 I AutoPlay: 小明家：放完了\n12-28 17:33:46.100 W Sing: 话筒接入：「小明的手机」，共 1 支\n"
            + "12-28 17:33:47.000 I TalkHost: 提醒：「小明到家」已暂停。车外响得太多，可以在「场景」里关闭\n"
            + "12-28 17:33:48.000 I 点了: car/say {\"op\":\"say\",\"text\":\"小明你好\",\"vol\":30}\n12-28 17:33:48.100 I 点了: me/report {\"what\":\"喊话\",\"text\":\"小明这里坏了，联系 13812345678，很长很长\n"
            + "12-28 17:33:49.000 W Ai: 服务回了 401：Incorrect API key provided: sk-abcdef1234567890. some.one@example.com\n"
            + "12-28 17:33:50.000 W Update: version.json CNB 那条不行: java.net.SocketTimeoutException: failed to connect to cnb.cool/1.2.3.4 (port 443) from /2408:8207:1234:5678::9 (port 40000) after 15000ms\n"
            + "12-28 17:33:51.000 I TalkHost: 在 39.904212 116.407394 附近，网卡 02:11:22:33:44:55，车架号 LTEST4A50NF123456\n"
            + "12-28 17:33:52.000 W PhoneFiles: 手机连上来的地址 100.101.102.103，还有 172.20.10.2\n";
    static final String ACTS = "12-28 17:33:40.000 自动播放 到了一处地点：小明公司\n12-28 17:33:40.100 自动播放 上车：小明的歌\n12-28 17:33:40.200 自动播放 小明的歌：放完了\n"
            + "12-28 17:33:41.000 软件 提示：「小明的手机」请求连接，请打开「鸣野」点「允许」\n12-28 17:33:42.000 手机 提示：「小明.mp3」已传到车机\n12-28 17:33:43.000 车机 volume v=30\n";
    /** 系统日志里的写法，标签后面带着进程号 */
    static final String CAT = "12-28 17:33:43.000 I/CarLink ( 4321): 找到 192.168.31.77 小明的坦克\n12-28 17:33:43.100 I/CarLink ( 4321): 连上了 小明的坦克，车机端 1.10.10\n12-28 17:33:43.200 I/AutoPlay( 4321): 小明家：放完了\n12-28 17:33:43.300 W/TtsHelper( 4321): 合成 \"小明\" 900ms\n";
    static final Pattern WHO = Pattern.compile("小明|第二行|第三行|晴天|a b|13812345678|example|sk-abc|192\\.168|10\\.1\\.2|100\\.101|172\\.20|2408|39\\.90|116\\.40|02:11|LTEST|1A2B|40112");

    static String left(String s) { StringBuilder b = new StringBuilder(); for (String l : s.split("\n")) if (WHO.matcher(l).find()) b.append("\n      ").append(l); return b.toString(); }
    static String lost(String s, String... want) { StringBuilder b = new StringBuilder(); for (String w : want) if (!s.contains(w)) b.append("\n      ").append(w); return b.toString(); }

    public static void main(String[] a) {
        System.out.println("== 日志交出去之前");
        String s = Clean.log(OLD), t = Clean.log(ACTS), c = Clean.text("手机 X1\n== 网络\nwlan0 /24\n\n== 系统日志里和本软件有关的\n" + CAT);
        check(left(s).isEmpty(), "以前的运行记录：打过的字、歌名、文件名、手机名称、地址、位置、密钥都没了" + left(s));
        check(left(t).isEmpty() && left(c).isEmpty(), "操作记录、系统日志里的也没了" + left(t) + left(c));
        String no = lost(s, "合成 \"…\" 1830ms", "手机连上了：…，版本 11091", "连上了 …，车机端 1.10.10", "Unable to resolve host \"…\": No address associated with hostname", "after 3000ms: isConnected failed: ECONNREFUSED",
                "解码失败 /storage/….mp3: java.io.IOException: 读不了", "打不开 /storage/….flac: java.io.FileNotFoundException: /storage/….flac: open failed: ENOENT", "存入音效 … 3.50 秒，共 12 个", "没收进来: java.lang.Exception: 太短", "AutoPlay: …：放完了",
                "提醒：「…」已暂停。车外响得太多，可以在「场景」里关闭", "点了: car/say ", " op=say", " text…", " vol=30", "点了: me/report …", "服务回了 401：Incorrect API key provided: ", "failed to connect to cnb.cool/1.2.3.4 (port 443) after 15000ms");
        no += lost(t, "到了一处地点：…", "自动播放 …：放完了", "「…」请求连接，请打开「鸣野」点「允许」", "车机 volume v=30");
        check(no.isEmpty(), "出了什么事还看得出来" + (no.isEmpty() ? "" : "，少了：" + no));
        check(OLD.split("\n").length - 2 == s.split("\n").length, "除了打的字里换的行，一行没少");

        String now = "01-02 08:00:00.000 W TtsHelper: 合成 8 个字，900ms\n01-02 08:00:01.000 W PhoneLink: 手机连上了：" + Clean.name("小明『的』\n手机") + "，版本 20000\n01-02 08:00:02.000 I CarLink: 找到 " + Clean.name("192.168.1.9 小明") + "\n";
        check(Clean.log(now).equals("01-02 08:00:00.000 W TtsHelper: 合成 8 个字，900ms\n01-02 08:00:01.000 W PhoneLink: 手机连上了：…，版本 20000\n01-02 08:00:02.000 I CarLink: 找到 …\n"), "新写的日志，名字包着，整个去掉：" + Clean.log(now).replace('\n', '|'));

        String keep = "01-02 08:00:00.000 W LiveTalk: push[3] 上传+还原=41ms / 分片=200ms\n01-02 08:00:00.100 I QnxClient: telnet root 登录成功 193.18.1.200:23\n01-02 08:00:00.200 I CarState: 按 log:avasSvr [signalAdapter][#]BCM3_DoorLockSts value:#@3 判断车门锁，[1] / [2, 3]\n"
                + "01-02 08:00:00.300 W Howl: 车内放了 31 秒，从「总线 BUS00_MEDIA」出去，最多晚 120 毫秒，缓冲 9600，断过 0 次\n01-02 08:00:00.400 W BallTalk: 片120 采集=-23.51 输出=-9.00012 0.123456\n01-02 08:00:00.500 E 闪退: 线程 main\njava.lang.IllegalStateException: x\n\tat com.car.talk.TalkHost.a(TalkHost.java:120)\n"
                + "01-02 08:00:00.600 I Update: GitHub 上最新是 1.10.10\n01-02 08:00:00.700 W Radio: lhttp.example-radio.cn 回了 404\n01-02 08:00:00.800 I FdbusClient: FDBus name_server 已连通 tcp://193.18.2.100:60001 (v5)，发现服务 31 个\n01-02 08:00:00.900 I Stage: 画面 video/avc 1920x720 OMX.qcom.video.decoder.avc\n01-02 08:00:01.000 I 点了: 手机上 volume\n";
        check(Clean.log(keep).equals(keep), "没有个人信息的，一个字不动" + diff(keep, Clean.log(keep)));

        String diag = "鸣野 2.0.0（20000） 2027-01-02 08:00:00\n局域网地址：[wlan0 192.168.31.5, eth0 193.18.1.201]，二维码用 [192.168.31.5]\n\n== 车外系统 172.16.0.2:23\n总里程（11600204） 23456.0，状态 0\n水温（11600301） 88.0，状态 0\n总里程：23456.0 km（01-02 07:59:59 变的）\n"
                + "PERF_ODOMETER = 23456.7\nglobal/some_car_ssid = 小明家\ncar.basic.remain_odometer = 512\n\"car.basic.total_odometer\": \"2：23456\"\n\n== 本软件最近的记录\n" + CAT;
        String d = Clean.text(diag);
        check(!d.contains("23456") && !d.contains("192.168") && left(d).isEmpty() && lost(d, "== 车外系统 172.16.0.2:23", "eth0 193.18.1.201", "水温（11600301） 88.0，状态 0", "remain_odometer = 512", "some_car_ssid = （不写）", "总里程（11600204） （不写），状态 0").isEmpty(), "检查结果：总里程、外面那个网的地址不写，车里几台机器的地址留着\n" + (left(d).isEmpty() ? "" : d));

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
            "Jan 02 08:00:00.126 CLST.3 slog 0 [BroadcastTripComputer][769]TC data: 570, 28395, 4, 6", "Jan 02 08:00:00.127 x.4 slog 0 contactor status 1 control=3 lock cur=0 allocation", "Jan 02 08:00:00.128 x.4 slog 0 01 02 03 04 05 06 07 08 end", "Jan 02 08:00:00.129 BMS.5 slog 0 cell 3.305112 V 25.12 C 0x15200b82"};
    static final String[] HIDE = {"Jan 02 08:00:00.123 BT.1 slog 0 phone number 13812345678", "Jan 02 08:00:00.123 HMI.1 slog 0 song name xx", "Jan 02 08:00:00.123 NAVI.1 slog 0 next road xx", "Jan 02 08:00:00.123 CLST.1 slog 0 ODO value = 23456", "Jan 02 08:00:00.123 PRO.1 slog 0 broadcast 7012373,0 23456.700000 ;", "Jan 02 08:00:00.123 x.1 slog 0 pos 116.3971281,39.9165279"};

    static void tape() {
        StringBuilder b = new StringBuilder("## 08:00:00.000 开机记录，鸣野 2.0.0，系统 1553\n");
        for (int i = 0; i < CAR.length; i++) b.append(CAR[i]).append('\n').append(HIDE[i % HIDE.length]).append('\n');
        b.append("## 08:00:01.000 认出了 锁车\nJan 02 08:00:02.000 HMI.1 slog 0 show 你好 01 02 03 04 05 06 07 08 09 0a 0b 0c 0d\n");
        String s = Clean.file("车机/boot_log_0102_080000.txt", b.toString()), no = lost(s, CAR);
        check(no.isEmpty() && !s.contains("23456") && !s.contains("138123") && !s.contains("song") && !s.contains("NAVI") && !s.contains("116.39") && s.contains("show … …"), "黑匣子：车的行一字不差，电话、歌名、路名、位置、总里程整行去掉" + no);
        check(s.contains("## 08:00:01.000 认出了 锁车") && s.contains("去掉了 " + CAR.length + " 行"), "我们自己插的话还在，写明去掉了几行");
        String flow = "01-02 08:00:00.000 PRO broadcast 7012373,0 23456.7 ;\n01-02 08:00:00.100 CLST ODO value = 23456\n01-02 08:00:00.200 avasSvr 锁 value:3\n";
        check(Clean.file("车机/车辆信号记录.txt", flow).equals("01-02 08:00:00.200 avasSvr 锁 value:3\n"), "以前存的流水里，总里程去掉，别的不动");
        String say = "喊话\n小明这里坏了\n\n联系方式：13812345678\n";
        check(Clean.file("哪里不对.txt", say).equals(say), "用户自己写的说明和联系方式原样带上");
    }

    /** 只在可疑的位置上比，和整行从头比到尾的结果要一样 */
    static void same() {
        Pattern all = Pattern.compile("(?i)phone|contact(?!or)|caller|(?<![a-z])call(?:s|er|ing|_?(?:num|name|log))?(?![a-z])|(?:incoming|outgoing|missed)_?call|(?<![a-z])dial(?:ed|ing|_?num)?(?![a-z])|(?<!u)sms(?!g)"
                + "|lyric|song|artist|album|track_?(?:name|title)|music|(?<!im)media|title|navi|(?<!b)road|street|(?<![a-z])poi(?![a-z])|poi_?(?:name|info)|destination|latitude|longitude|(?<![a-z])(?:lat|lon|lng|gps)(?![a-z])|(?<!al)location"
                + "|ssid|wifi|passw|token|account|user_?name|e-?mail|nickname|iccid|imei|imsi|(?<![a-z])vin(?![a-z])|(?<![a-z])odo(?:meter)?(?![a-z])|mileage|broadcast 7012373,");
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

    /** 黑匣子一份几十万行，车机上不能算太久 */
    static void fast() {
        StringBuilder b = new StringBuilder();
        Random r = new Random(3);
        int rows = 300000;
        for (int i = 0; i < rows; i++) b.append(CAR[r.nextInt(CAR.length)]).append(' ').append(r.nextInt(100000)).append('\n');
        String s = b.toString();
        Clean.tape(s.substring(0, 2000000), true);
        long t = System.nanoTime();
        String o = Clean.tape(s, true);
        long ms = (System.nanoTime() - t) / 1000000;
        check(o.equals(s) && ms < 2500, rows / 10000 + " 万行黑匣子用了 " + ms + " 毫秒");
    }
}
