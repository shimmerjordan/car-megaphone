package com.cockpitlab.sim;

import com.cockpitlab.core.Cockpit;
import com.cockpitlab.core.cap.Qnx;
import com.cockpitlab.core.car.CarFile;
import com.cockpitlab.core.car.CarShelf;
import com.cockpitlab.core.car.Rule;
import com.cockpitlab.core.car.What;
import com.cockpitlab.core.json.Json;
import com.cockpitlab.core.net.Garage;
import com.cockpitlab.core.net.PageApi;
import com.cockpitlab.core.sig.Live;
import com.cockpitlab.core.sig.LogClock;
import com.cockpitlab.core.sig.Needs;
import com.cockpitlab.core.sig.QnxFeed;
import com.cockpitlab.core.sig.QnxParser;
import com.cockpitlab.core.sig.Sig;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static com.cockpitlab.sim.T.*;

/** 实时数据这一路：日志的时刻、解析、给网页的数据表、页面接口、浏览器仿真器。日志样本都是实车上的原话。 */
final class LiveTests {
    /** 收下解析结果，值和时刻都记 */
    static class Got implements Logs.Sink {
        final Map<String, Object> v = new TreeMap<>();
        final List<String> all = new ArrayList<>();
        @Override public void num(Sig s, double x) { live(s.key, x); }
        @Override public void text(Sig s, String x) { json(s.key, x); }
        @Override public void live(String k, double x) { json(k, x); }
        @Override public void json(String k, Object x) { v.put(k, x); all.add(k + "=" + x); }
        @Override public void drop(String k) { v.remove(k); }
        @Override public void none(String k) { v.remove(k); }
    }

    private static String avas(String s) { return "Dec 29 18:31:15.557                avasSvr.1757312                 slog      0  [signalAdapter][243]" + s; }
    private static String pro(String s) { return "Dec 29 18:31:07.260                    PRO.1654907                  PRO      0  broadcast " + s + " ;  "; }
    private static String clst(String s) { return "Dec 29 18:31:07.283                    CLST.471108                 CLST      0  [ADASCANSignalLogHandle][5427]ADAS CAN signale name: " + s; }
    private static String avm(String s) { return "Dec 29 18:31:06.120               vt_avm.380992..0                 slog      0  " + s; }
    private static final String LESS = "slog2info -b PRO,CLST,GAUGE,HUD,SAFETY,vt_avm,POWM,WARNING,HMI", MORE = LESS + ",avasSvr", AGAIN = "slog2info -b PRO",
            STOOD = "[writeData][358][AVAS-OTHER]receive mode:2, gear:0, speed:0.000, speedValid:1, engineRuning:1, power mode:2, powermodValid:1";
    private static double speed(Sim s) { return s.app().truth.num(Sig.SPEED, s.app().pf.up()); }
    private static String door(int fl, int fr, int rl, int rr, int t) {
        return "Dec 29 18:25:33.876               vt_avm.380992..0                 slog      0  [VTHMI_SetVehclDoorSts][3178]DriverDoorSts:" + fl + ",LHRDoorSts:" + rl + ",PsngrDoorSts:" + fr + ",RHRDoorSts:" + rr + ",TrunkDoorSts:" + t;
    }

    static final String[] SAMPLES = {
            avas("CSA2_SteerWheelAngSign value:1"), avas("ESP_FD2_VehSpd value:23.456"), avas("R_PBOX1_LTurnLmpSts_R_PBox value:1"), pro("4194329,0 7.500000"), pro("65578,0 1 0 0 0 0 0 0 0 -1"), door(1, 0, 0, 0, 0),
            "Dec 29 18:30:20.257                avasSvr.1757312                 slog      0  [writeData][358][AVAS-OTHER]receive mode:2, gear:0, speed:0.000, speedValid:1, engineRuning:1, power mode:2, powermodValid:1",
            "Dec 29 18:31:10.197                     HMI.471110                  HMI      0  [adasDps.hpp][68] NTF_AllTartgets i=1 [t= 1 x=45 y=-3 h=0 d=1 c=6",
            "Dec 29 18:31:10.472                     HMI.471110                  HMI      0  [adasDps.hpp][34] NTF_LineAndRoad i=5 [c0=495 c1=0 c2=1104 c3=0]",
            "Dec 29 18:26:15.251                    CLST.471108                 CLST      0  [BroadcastTPMS][667]ClusterBaseServer: FL: 1, 0, 222, 1, 0, 57, 0",
            "Dec 29 19:44:24.082                    CLST.471108                 CLST      0  [BroadcastDriveMode4L][378]ClusterBaseServer: nDriveMode = 12",
            "Dec 29 18:30:43.246                    CLST.471108                 CLST      0  [BroadcastTripComputer][769]TC data: 0, 77056, 65535, 58, 0, 1, 65535, 44, 533, 1, 1, 74, 8, 103, 65535, 65535",
            "Dec 29 18:31:09.376                    CLST.471108                 CLST      0  [onTurnLampBroadcast][196]TurnLamp left:0, right:1",
            "Dec 29 18:31:08.976                     HUD.684108                  HUD*     0  ADAS pilot data received. LeftColor:0, RightColor:0, AccStatus:2, AccSpeedStatus:2, AccSpeed:87, TjaIcaStatus:1, TjaIcaAngle:0, Tjaicaicu3state:0, BSDRightRearWarning:0, BSDLeftRearWarning:1",
            "Dec 29 19:44:01.622                     HUD.684108                  HUD      0  Broadcast settings to HMI. DisplaySwitch:1, DriverDisplaySwitch:0, NaviDisplaySwitch:1, PhoneDisplaySwitch:0, RotationLevel:9, HeightLevel:9",
            "Dec 29 18:31:10.069                   GAUGE.684106                GAUGE*     0  ProcessSpeedo speedo.VehSpdCalculated 19 speedo.VehSpdMax 2600 speedo.VehSpdUnit 0 speedo.VehRunningSts 0 speedo.RedDispaly 0 speedo.VehSpdReal 62 speedo.VehSpdAnalog 19",
            "Dec 29 18:33:02.400                    CLST.471108                 CLST      0  [BroadcastODO][443]ClusterBaseServer: ODO value = 12681, uints = 0, valid = 0, hev_value = 10824",
            "Dec 30 15:47:09.550                    PRO.1650808                  PRO      0  broadcast 4194331,0 1 ;  ",
            "Dec 30 15:47:09.631                    PRO.1650808                  PRO      0  broadcast 6619681,0 2 ;  ",
            "Dec 30 15:48:04.588               vt_avm.413756..0                 slog      0  [VTVDO_DisplayOnOff][631]1",
            "Dec 30 15:48:10.200               vt_avm.413756..0                 slog      0  [AVM_DispIdInfotest][200]renderId:DISPLAY_2DRIGHT",
            "Dec 30 16:35:10.150                    PRO.1650808                  PRO      0  broadcast 3407893,0 1 ;  ",
            "Dec 30 16:35:10.150                    PRO.1650808                  PRO      0  broadcast 3407887,0 4 ;  ",
            "Dec 30 16:35:22.469                    PRO.1650808                  PRO      0  broadcast 9306201,0 0.010000 ;  ",
            "Dec 30 16:36:05.139                    PRO.1650808                  PRO      0  broadcast 3866646,0 15 ;  ",
            "Dec 30 16:36:05.345                    PRO.1650808                  PRO      0  broadcast 5505045,0 29 ;  ",
            "Dec 30 16:36:05.350                     HUD.655435                  HUD      0  Drive mode received. DriveMode, before:7, current:24",
            "Dec 30 16:36:40.500                  SAFETY.340023               SAFETY      0  [setTTStatus][3460]SafetyApplication::setTTStatus, TT id = 84, StatusPre = 0, StatusCurr = 1",
            "Dec 30 16:31:04.335                  SAFETY.340023               SAFETY      0  [setTTStatus][3460]SafetyApplication::setTTStatus, TT id = 62, StatusPre = 1, StatusCurr = 0"};

    /** 一台只接了假 QNX 的车机。日志里先有电量和挡杆 */
    static Sim linked(FakeQnx f) throws IOException {
        // 先说好由测试来写：建文件夹有时要一百多毫秒，它会抢先写几行
        f.driven = true;
        return linked(f, tmp());
    }

    private static Sim linked(FakeQnx f, File dir) throws IOException { return linked(f, dir, "1553"); }

    private static Sim linked(FakeQnx f, File dir, String build) throws IOException {
        f.driven = true;
        f.log("GAUGE.614475", "GAUGE", "ProcessNewEnergy energyPre.PowerPointer 100 energyPre.AvailPower 0 energyPre.PowerBattery_Status 1 energyPre.PowerBattery_Percent 66 energyPre.DriveHabit 100 energyPre.ChrgTime_Hour 254");
        f.log("PRO.1654907", "PRO", "broadcast 4259857,0 0 ;  ");
        Sim s = new Sim(dir, UiTests.SCREENS);
        s.qnx(f);
        s.machine.build = build;
        s.onStart = c -> c.qnxLink(true);
        s.start();
        return s;
    }

    /** 这会儿在开、停着还是充着电，用了多少电 */
    private static Map<String, Object> use(Sim s) { return Json.obj(s.app().live.get("use")); }

    /** 日志里第一条带这几个字的 */
    private static String says(Sim s, String what) {
        for (var l : s.app().box.after(0, 1000)) if (l.msg.contains(what)) return l.msg;
        return "";
    }

    static void add() {
        SUITES.put("实时数据", g -> {
            g.test("日志时刻：晚到的认得出，改时钟、跨年不受影响", () -> {
                LogClock c = new LogClock();
                eq(1000L, c.at("Dec 29 18:25:33.876 a", 1000));
                eq(1200L, c.at("Dec 29 18:25:34.076 a", 1200));
                eq(0L, c.lag());
                // 晚到两秒：算出来还是写下的时刻
                near(1700, c.at("Dec 29 18:25:34.576 a", 3700), 12);
                near(2000, c.lag(), 12);
                // 认不出时刻的当成刚写的
                eq(5000L, c.at("没有时刻", 5000));
                eq(5000L, c.at("Foo 29 18:25:34.576 a", 5000));
                eq(5000L, c.at("Dec 2x 18:25:34.576 a", 5000));
                // 日期个位数时前面是空格
                c.reset();
                eq(10L, c.at("Dec  9 23:59:59.990 a", 10));
                eq(30L, c.at("Dec 10 00:00:00.010 a", 30));
                // 跨年时算出来会倒退一年，要重新对
                c.reset();
                eq(10L, c.at("Dec 31 23:59:59.990 a", 10));
                eq(30L, c.at("Jan  1 00:00:00.010 a", 30));
                eq(0L, c.lag());
                // 那边把时钟往回拨半秒：慢慢跟上，不会一直算旧
                c.reset();
                c.at("Dec 29 18:00:01.000 a", 1000);
                for (int i = 1; i < 1200; i++) c.at(String.format(Locale.US, "Dec 29 18:%02d:%02d.500 a", i / 60, i % 60), 1000 + i * 1000L);
                yes(c.lag() < 5, "二十分钟还没跟上，差 " + c.lag());
            });
            g.test("日志解析：每扇门各认各的，不报机盖", () -> {
                String[] key = {"dFL", "dFR", "dRL", "dRR", "dT"}, avas = {"BCM1_DrvDoorSts", "BCM1_PassengerDoorSts", "BCM1_LRDoorSts", "BCM1_RRDoorSts", "BCM1_TrunkSts"};
                // PRO 那一行：四个门隔一个数排一个，尾门不在里面。车上只开过左前门，别的三扇先不给画面
                for (int i = 0; i < 4; i++) {
                    Logs p = new Logs();
                    Got o = new Got();
                    int[] d = new int[8];
                    d[i * 2] = 1;
                    StringBuilder b = new StringBuilder("65578,0");
                    for (int x : d) b.append(' ').append(x);
                    yes(p.feed(pro(b + " -1"), 2000, false, o), "没认出第 " + i + " 扇门");
                    eq("{dFL=" + (i == 0 ? 1.0 : 0.0) + "}", o.v.toString());
                }
                // 环视的程序五扇都写。低速提示音的程序一扇一行，也只对过左前门
                for (int i = 0; i < 5; i++) {
                    Logs p = new Logs();
                    Got o = new Got();
                    p.feed(door(i == 0 ? 1 : 0, i == 1 ? 1 : 0, i == 2 ? 1 : 0, i == 3 ? 1 : 0, i == 4 ? 1 : 0), 2000, false, o);
                    for (int k = 0; k < 5; k++) eq(k == i ? 1.0 : 0.0, o.v.get(key[k]));
                    Got one = new Got();
                    yes(new Logs().feed(avas(avas[i] + " value:1"), 2000, false, one), avas[i] + " 没认出来");
                    eq(i == 0 ? "{dFL=1.0}" : "{}", one.v.toString());
                    p.feed(door(0, 0, 0, 0, 0), 2100, false, o);
                    eq(0.0, o.v.get(key[i]));
                    yes(!o.v.containsKey("dH"), "报了机盖");
                }
                // 日志断在半行：一个都不改
                Got o = new Got();
                yes(!new Logs().feed("Dec 29 18:31:07.260                    PRO.1654907                  PRO      0  broadcast 65578,0 1 0 0", 2000, false, o), "半行也认了");
                eq("{}", o.v.toString());
            });
            g.test("行车电脑：本次的里程、用时、油耗、均速，长期的和眼下的油耗，没有数的不报", () -> {
                Got o = new Got();
                Logs p = new Logs();
                String t = "Dec 29 18:30:43.246                    CLST.471108                 CLST      0  [BroadcastTripComputer][769]TC data: ";
                p.feed(t + "0, 77060, 65535, 58, 28, 1, 65535, 44, 533, 0, 13, 75, 43, 101, 65535, 65535", 1000, false, o);
                eq("{ev=101.0, fuelAvg=5.8, fuelIdle=1.0, fuelNow=2.8, range=533.0, speedAvg=44.0, tripKm=0.0, tripMin=13.0}", o.v.toString());
                p.feed(t + "426, 77486, 68, 58, 142, 0, 52, 44, 490, 2, 7, 76, 1, 88, 65535, 65535", 3000, false, o);
                eq("{ev=88.0, fuelAvg=5.8, fuelIdle=0.0, fuelNow=14.2, range=490.0, speedAvg=44.0, tripFuel=6.8, tripKm=42.6, tripMin=127.0, tripV=52.0}", o.v.toString());
                // 又没有数了：原来的收回，不留着
                p.feed(t + "0, 77060, 65535, 65535, 65535, 0, 65535, 65535, 533, 0, 13, 75, 43, 101, 65535, 65535", 5000, false, o);
                eq("{ev=101.0, fuelIdle=0.0, range=533.0, tripKm=0.0, tripMin=13.0}", o.v.toString());
                // 断在半行：后面还有数的才是完整的，断口上那个不要
                for (String[] s : new String[][]{{"426, 77486, 68, 58, 142, 0, 52, 44, 490, 2, 1", "{fuelAvg=5.8, fuelIdle=0.0, fuelNow=14.2, range=490.0, speedAvg=44.0, tripFuel=6.8, tripKm=42.6, tripV=52.0}"},
                        {"426, 77486, 68, 58, 142, 0, 52, 44, 49", "{fuelAvg=5.8, fuelIdle=0.0, fuelNow=14.2, speedAvg=44.0, tripFuel=6.8, tripKm=42.6, tripV=52.0}"}, {"42", "{}"}}) {
                    o = new Got();
                    new Logs().feed(t + s[0], 1000, false, o);
                    eq(s[1], o.v.toString());
                }
            });
            g.test("四个轮子的轮速：先听 PRO 的，它停了再听另一个；历史和离谱的不要", () -> {
                String[] name = {"ABS1_FLWheelSpd", "ABS1_FRWheelSpd", "ABS2_RLWheelSpd", "ABS2_RRWheelSpd"};
                for (int i = 0; i < 4; i++) {
                    Got o = new Got();
                    Logs p = new Logs();
                    yes(p.feed(pro((65544 + i) + ",133 10.462500 133 0"), 1000, false, o), "轮速没认出来");
                    eq("{w" + i + "=10.4625}", o.v.toString());
                    yes(p.feed(avas(name[i] + " value:9.900000"), 1100, false, o), name[i] + " 没认出来");
                    eq("{w" + i + "=10.4625}", o.v.toString());
                    p.feed(avas(name[i] + " value:9.900000"), 2300, false, o);
                    eq("{w" + i + "=9.9}", o.v.toString());
                    p.feed(pro((65544 + i) + ",133 0.056250 133 0"), 2400, false, o);
                    eq("{w" + i + "=0.0}", o.v.toString());
                    o = new Got();
                    p.feed(pro((65544 + i) + ",133 10.462500 133 0"), 1000, true, o);
                    p.feed(pro((65544 + i) + ",133 460.8 133 0"), 1000, false, o);
                    p.feed(avas("ABS1_WssFLEdgesSum value:77"), 1000, false, o);
                    eq("{}", o.v.toString());
                }
            });
            g.test("日志里没有转速：看着像的那个编号和仪表对不上，不收", () -> {
                Logs p = new Logs();
                Got o = new Got();
                p.feed(pro("65566,0 959.25"), 1000, true, o);
                p.caughtUp(1000, o);
                p.feed(pro("65566,0 959.25"), 1002, false, o);
                eq("{}", o.v.toString());
            });
            g.test("日志解析：方向、胎压、模式、HUD 开关", () -> {
                Logs p = new Logs();
                Got o = new Got();
                p.feed(pro("4194329,0 7.500000"), 1000, false, o);
                p.feed(avas("CSA2_SteerWheelAngSign value:1"), 1010, false, o);
                eq(-7.5, o.v.get("steer"));
                p.feed(avas("CSA2_SteerWheelAngSign value:0"), 1020, false, o);
                eq(7.5, o.v.get("steer"));
                for (String s : SAMPLES) p.feed(s, 9000, false, o);
                eq(222.0, o.v.get("tp0"));
                eq(7.0, o.v.get("tt0"));
                eq("4h", o.v.get("mode"));
                eq(103.0, o.v.get("ev"));
                eq(533.0, o.v.get("range"));
                eq(1.0, o.v.get("hudSw"));
                eq(0.0, o.v.get("hudDrv"));
                eq(1.0, o.v.get("acc"));
                eq(1.0, o.v.get("bsdL"));
                eq(0.0, o.v.get("bsdR"));
                eq(1.0, o.v.get("steerHeat"));
                eq(1.0, o.v.get("steerHeatReq"));
                eq(1.0, o.v.get("avmOn"));
                eq("right", o.v.get("avmView"));
                eq(1.0, o.v.get("acOn"));
                eq(4.0, o.v.get("acFan"));
                eq(0.01, o.v.get("acKwh"));
                eq(1.0, o.v.get("lockR"));
                eq(0.0, o.v.get("evLamp"));
            });
            g.test("日志解析：1230实车驾驶模式全表、加热空调与环视、安全指示灯", () -> {
                Logs p = new Logs();
                Got o = new Got();
                // 4H / 2H / 雪地 / 泥地 / 沙地 / 4L。头尾两列是按下去要换的，中间是换好了的
                int[][] modes = {{10, 28, 6, 23}, {15, 29, 8, 24}, {12, 2, 12, 5}, {11, 3, 5, 6}, {13, 4, 7, 7}, {0, 5, 9, 8}};
                String[] names = {"std", "4h", "snow", "mud", "sand", "low"};
                for (int i = 0; i < names.length; i++) {
                    long at = 1000 + i * 5000;
                    o.v.clear();
                    p.feed(pro("3866646,0 " + modes[i][0]), at, false, o);
                    eq("{modeAsk=" + names[i] + "}", o.v.toString());
                    o.v.clear();
                    p.feed("Dec 30 16:36:05.159                    CLST.467011                 CLST      0  [BroadcastDriveMode4L][378]ClusterBaseServer: nDriveMode = " + modes[i][2], at + 10, false, o);
                    yes(!o.v.containsKey("mode"), "还没换好就报了 " + o.v);
                    p.feed(pro("5505045,0 " + modes[i][1]), at + 200, false, o);
                    eq(names[i], o.v.get("mode"));
                    // 抬头显示也写一遍，没有 PRO 的时候听它的
                    Got hud = new Got();
                    new Logs().feed("Dec 30 16:36:05.350                     HUD.655435                  HUD      0  Drive mode received. DriveMode, before:23, current:" + modes[i][3], at, false, hud);
                    eq("{mode=" + names[i] + "}", hud.v.toString());
                }
                // 方向盘加热与前后空调
                p.feed(pro("4194331,0 1"), 2000, false, o);
                eq(1.0, o.v.get("steerHeat"));
                p.feed(pro("4194331,0 0"), 2100, false, o);
                eq(0.0, o.v.get("steerHeat"));
                p.feed(pro("6619681,0 2"), 2200, false, o);
                eq(1.0, o.v.get("steerHeatReq"));
                p.feed(pro("6619681,0 1"), 2300, false, o);
                eq(0.0, o.v.get("steerHeatReq"));
                p.feed(pro("3407893,0 1"), 2400, false, o);
                p.feed(pro("3407880,0 1"), 2400, false, o);
                p.feed(pro("3407881,0 1"), 2400, false, o);
                p.feed(pro("3407887,0 6"), 2400, false, o);
                p.feed(pro("3407898,0 1"), 2400, false, o);
                p.feed(pro("3407900,0 4"), 2400, false, o);
                p.feed(pro("3407906,0 1"), 2400, false, o);
                p.feed(pro("3407926,0 1"), 2400, false, o);
                p.feed(pro("9306201,0 1.250000"), 2400, false, o);
                eq(1.0, o.v.get("acOn"));
                eq(1.0, o.v.get("acAuto"));
                eq(1.0, o.v.get("acComp"));
                eq(6.0, o.v.get("acFan"));
                eq(1.0, o.v.get("acRearOn"));
                eq(4.0, o.v.get("acRearFan"));
                eq(1.0, o.v.get("acSync"));
                eq(1.0, o.v.get("acRearAuto"));
                eq(1.25, o.v.get("acKwh"));
                // 360 环视开/关与四视角
                p.feed("Dec 30 15:48:04.588               vt_avm.413756..0                 slog      0  [VTVDO_DisplayOnOff][631]1", 3000, false, o);
                eq(1.0, o.v.get("avmOn"));
                for (String[] pair : new String[][]{{"FRONT", "front"}, {"REAR", "rear"}, {"LEFT", "left"}, {"RIGHT", "right"}}) {
                    p.feed("Dec 30 15:48:10.200               vt_avm.413756..0                 slog      0  [AVM_DispIdInfotest][200]renderId:DISPLAY_2D" + pair[0], 3100, false, o);
                    eq(pair[1], o.v.get("avmView"));
                }
                p.feed("Dec 30 15:48:50.715               vt_avm.413756..0                 slog      0  [VTVDO_DisplayOnOff][631]0", 3200, false, o);
                eq(0.0, o.v.get("avmOn"));
                // SAFETY 转向灯兜底（38=左, 39=右）
                p.feed("Dec 30 16:37:50.304                  SAFETY.340023               SAFETY      0  [setTTStatus][3460]SafetyApplication::setTTStatus, TT id = 39, StatusPre = 0, StatusCurr = 1", 4000, false, o);
                eq(1.0, o.v.get("turn"));
                p.feed("Dec 30 16:37:50.304                  SAFETY.340023               SAFETY      0  [setTTStatus][3460]SafetyApplication::setTTStatus, TT id = 38, StatusPre = 0, StatusCurr = 1", 4010, false, o);
                eq(3.0, o.v.get("turn"));
            });
            g.test("小电瓶：仪表系统自己量的那个数，不信总线上没核对过的", () -> {
                Logs p = new Logs();
                Got o = new Got();
                String t = "Jan 01 12:00:00.000                    POWM.421955                 POWM      0  [setVoltageValue][82]voltage value changed from ";
                p.feed(t + "-1.000000 to 12.500000", 1000, false, o);
                eq("{volt12=12.5}", o.v.toString());
                p.feed(t + "12.240000 to 14.500000", 2000, false, o);
                eq("{volt12=14.5}", o.v.toString());
                // 半夜没电了也要看得到；不像话的不留
                p.feed(t + "12.000000 to 9.800000", 3000, false, o);
                eq("{volt12=9.8}", o.v.toString());
                p.feed(t + "9.800000 to -1.000000", 4000, false, o);
                eq("{}", o.v.toString());
                // 别的程序也写“changed from … to …”，不归它
                p.feed("Jan 01 12:00:00.000                    HUD.421955                 HUD      0  voltage value changed from 12.240000 to 14.500000", 5000, false, o);
                eq("{}", o.v.toString());
                CarFile f = Logs.car(CarShelf.FIRST);
                for (Rule x : f.bus) if (x.what == What.volt12) yes(x.guess && Math.abs(x.num(11114) - 14.114) < .001, "总线上的小电瓶还没核对过");
            });
            g.test("充电：慢充、快充都认得，充完、拔了就收回", () -> {
                Logs p = new Logs();
                Got o = new Got();
                String g1 = "Jan 01 12:00:00.000                   GAUGE.684106                GAUGE      0  ProcessNewEnergy energyPre.", g2 = g1 + "PowerPointer 100 energyPre.AvailPower 0 energyPre.PowerBattery_Status 1 energyPre.PowerBattery_Percent 40 energyPre.DriveHabit 255 energyPre.ChrgTime_Hour ",
                        gun = "Jan 01 12:00:00.000                 WARNING.340025              WARNING      0  [callbackchimeData][634]CChimeClient:OBC2_317 CAN timeoutflag:";
                // 没插枪：那几个固定的数不是真的
                p.feed(g1 + "ChrgTime_Min 255 energyPre.ChargeCurrent 61438 energyPre.ChargePower 61438 energyPre.ChargeStatus 255 energyPre.EnergyFlow_Data 0 energyPre.EStabilizerBar_Status 255", 1000, false, o);
                p.feed(g2 + "255", 1000, false, o);
                eq("{flow=none, output=0.0, soc=40.0}", o.v.toString());
                // 插上慢充枪
                p.feed(gun + "0, sts_flag:0, OBC_ConnectSts:1 !", 2000, false, o);
                p.feed(g1 + "ChrgTime_Min 35 energyPre.ChargeCurrent 18 energyPre.ChargePower 6 energyPre.ChargeStatus 1 energyPre.EnergyFlow_Data 16 energyPre.EStabilizerBar_Status 255", 2000, false, o);
                p.feed(g2 + "2", 2000, false, o);
                eq("{chgAmp=18.0, chgHour=2.0, chgMin=35.0, chgPower=6.0, chgState=1.0, flow=charge, output=0.0, plug=1.0, soc=40.0}", o.v.toString());
                // 充完了，枪还插着。车载充电机睡着了，写着超时，插没插还是对的
                p.feed(g1 + "ChrgTime_Min 255 energyPre.ChargeCurrent 61438 energyPre.ChargePower 61438 energyPre.ChargeStatus 3 energyPre.EnergyFlow_Data 0 energyPre.EStabilizerBar_Status 255", 3000, false, o);
                p.feed(g2 + "255", 3000, false, o);
                p.feed(gun + "1, sts_flag:0, OBC_ConnectSts:1 !", 3100, false, o);
                eq("{chgState=3.0, flow=none, output=0.0, plug=1.0, soc=40.0}", o.v.toString());
                p.feed(gun + "1, sts_flag:0, OBC_ConnectSts:0 !", 4000, false, o);
                p.feed(g1 + "ChrgTime_Min 255 energyPre.ChargeCurrent 61438 energyPre.ChargePower 61438 energyPre.ChargeStatus 255 energyPre.EnergyFlow_Data 0 energyPre.EStabilizerBar_Status 255", 4000, false, o);
                eq("{flow=none, output=0.0, plug=0.0, soc=40.0}", o.v.toString());
                // 快充：慢充枪那个数一直是 0，靠充电状态认
                p.feed(g1 + "ChrgTime_Min 40 energyPre.ChargeCurrent 170 energyPre.ChargePower 58 energyPre.ChargeStatus 1 energyPre.EnergyFlow_Data 19 energyPre.EStabilizerBar_Status 255", 5000, false, o);
                eq("{chgAmp=170.0, chgMin=40.0, chgPower=58.0, chgState=1.0, flow=charge, output=0.0, plug=0.0, soc=40.0}", o.v.toString());
            });
            g.test("发动机停着：熄了火、锁了车也认得，不然插着枪充电认不出来", () -> {
                // PRO 的编号和发动机自己的编号：刚通电、没转、在启动、转着、断电、熄火以后、正在停
                int[][] a = {{4, 0, 0}, {0, 1, 0}, {1, 2, 1}, {2, 3, 2}, {6, 4, 0}, {7, 5, 0}, {8, 6, 8}};
                for (int[] x : a) {
                    Got o = new Got();
                    new Logs().feed(pro("4915229,0 " + x[0]), 1000, false, o);
                    eq("{eng=" + (double) x[2] + "}", o.v.toString());
                    o = new Got();
                    new Logs().feed(avas("ECM_PT7_EngState_PHEV value:" + x[1]), 1000, false, o);
                    eq("{eng=" + (double) x[2] + "}", o.v.toString());
                    for (Rule r : Logs.car(CarShelf.FIRST).bus) if (r.what == What.eng) eq((double) x[2], r.num(x[1]));
                }
            });
            g.test("能量往哪边走：两套编号说的是一回事", () -> {
                int[][] a = {{0, 0}, {15, 41}, {10, 12}, {16, 23}, {18, 48}, {19, 49}, {11, 21}, {23, 53}, {6, 20}, {8, 3}, {3, 32}, {20, 50}, {21, 51}, {22, 52}};
                for (int[] x : a) {
                    Got one = new Got(), two = new Got();
                    new Logs().feed("Jan 01 12:00:00.000                   GAUGE.684106                GAUGE      0  ProcessNewEnergy energyPre.EnergyFlow_Data " + x[0] + " energyPre.EStabilizerBar_Status 255", 1000, false, one);
                    new Logs().feed(pro("6488088,0 " + x[1]), 1000, false, two);
                    yes(one.v.size() == 1, x[0] + " 没认出来");
                    eq(one.v.toString(), two.v.toString());
                }
            });
            g.test("转向灯：灯泡一亮一灭，还原成开着没有", () -> {
                Logs p = new Logs();
                Got o = new Got();
                long t = 10000;
                for (int i = 0; i < 6; i++, t += 710) {
                    p.feed(avas("R_PBOX1_LTurnLmpSts_R_PBox value:1"), t, false, o);
                    eq(1.0, o.v.get("blink"));
                    eq(2.0, o.v.get("turn"));
                    p.feed(avas("R_PBOX1_LTurnLmpSts_R_PBox value:0"), t + 355, false, o);
                    eq(0.0, o.v.get("blink"));
                    eq(2.0, o.v.get("turn"));
                }
                p.feed(avas("EPB value:0"), t + 600, false, o);
                eq(0.0, o.v.get("turn"));
            });
            g.test("只读几份日志：方向盘往哪边、刹车、挡位、电源都还有；不知道往哪边就不报", () -> {
                Logs p = new Logs();
                Got o = new Got();
                p.again();
                p.feed(pro("4194329,0 37.500000"), 1000, false, o);
                yes(!o.v.containsKey("steer"), "不知道左右就报了 " + o.v);
                p.feed(clst("SteerWheelAngSign, value: 1"), 1010, false, o);
                eq(-37.5, o.v.get("steer"));
                p.feed(clst("SteerWheelAngSign, value: 0"), 1020, false, o);
                eq(37.5, o.v.get("steer"));
                p.feed(clst("BrkPedalSts_BCM, value: 1"), 1030, false, o);
                eq(1.0, o.v.get("brake"));
                p.feed(clst("Other_Sts, value: 1"), 1040, false, o);
                p.feed(avm("[VTHMI_SetVehclGearSts][3618]7"), 1050, false, o);
                eq("R", o.v.get("gear"));
                p.feed(avm("[VTHMI_SetVehclGearSts][3618]"), 1060, false, o);
                eq("R", o.v.get("gear"));
                p.feed(avm("[signalAdapter][1032]PEPS2_SysPowerMod value:0"), 1070, false, o);
                eq(2.0, o.v.get("ignition"));
                yes(!o.v.containsKey("tgt") && !o.v.containsKey("lane"), "还在报周围的车");
            });
            g.test("刚接上：旧日志里最后是 0 才算停着，没有挡位不报 0，P 挡在跑就重新认", () -> {
                Logs p = new Logs();
                Got o = new Got();
                // 一份接一份来的，写得最晚的才算
                String[] was = {pro("65537,0 0.000000"), "Dec 29 18:31:05.557                avasSvr.1757312                 slog      0  [signalAdapter][243]ESP_FD2_VehSpd value:12.5",
                        avm("[VTHMI_SetVehclGearSts][3618]5"), avm("[signalAdapter][1032]PEPS2_SysPowerMod value:2")};
                for (int n = 2; n <= 4; n++) {
                    p.again();
                    o.v.clear();
                    for (int i = 0; i < n; i++) p.feed(was[i], 1000, true, o);
                    eq("{}", o.v.toString());
                    p.caughtUp(1000, o);
                    eq(n == 2 ? null : 0.0, o.v.get("speed"));
                    yes(p.hub.settled() == (n == 4), "挡位、车速、电源知道了 " + n + " 样");
                }
                yes(!p.hub.calm(2000) && p.hub.calm(4500), "刚换过挡");
                // 断了再接：挡位重新听，没有挡位的 0 不报，跑起来的照报
                p.again();
                o.v.clear();
                p.feed(pro("65537,0 0.000000"), 9000, false, o);
                p.keepAlive(1000, o);
                yes(!o.v.containsKey("speed") && !o.v.containsKey("gear"), "没有准信就报了 " + o.v);
                p.feed(pro("65537,0 2.400000"), 9500, false, o);
                eq(2.4, o.v.get("speed"));
                // 实在等不到挡位，有什么算什么
                p.hub.settled(true);
                p.feed(pro("65537,0 0.000000"), 9900, false, o);
                eq(0.0, o.v.get("speed"));
                // P 挡跑到 20：换挡那一行漏了，等它再说一遍
                p.feed(pro("4259857,0 0"), 10000, false, o);
                p.feed(pro("65537,0 20.000000"), 11000, false, o);
                eq("P", o.v.get("gear"));
                p.feed(pro("65537,0 20.000000"), 12000, false, o);
                o.v.clear();
                p.keepAlive(12100, o);
                yes(!p.hub.settled() && !o.v.containsKey("gear"), "还当它是 P 挡 " + o.v);
                p.feed("Dec 29 18:30:20.257                avasSvr.1757312                 slog      0  [writeData][358][AVAS-OTHER]receive mode:2, gear:5, speed:20.000, speedValid:1, engineRuning:1, power mode:2, powermodValid:1", 12200, false, o);
                yes(p.hub.settled() && "D".equals(o.v.get("gear")), "说过一遍还不认 " + o.v);
            });
            g.test("车速：先听 PRO 的，它停了 0.4 秒换另一个程序，又说了就换回来；历史的不算", () -> {
                Logs p = new Logs();
                Got o = new Got();
                p.feed(pro("4259857,0 5"), 1000, true, o);
                p.feed(avas("ESP_FD2_VehSpd value:23.4"), 1000, true, o);
                p.caughtUp(1000, o);
                eq("{gear=D}", o.v.toString());
                p.feed(pro("3342356,0 22.0"), 2000, false, o);
                p.feed(avas("ESP_FD2_VehSpd value:23.4"), 2030, false, o);
                eq(22.0, o.v.get("speed"));
                p.feed(avas("ESP_FD2_VehSpd value:25.5"), 2500, false, o);
                eq(25.5, o.v.get("speed"));
                p.feed(pro("3342356,0 0.1"), 2600, false, o);
                eq(0.0, o.v.get("speed"));
            });
            g.test("残缺、乱七八糟的日志不出错", () -> {
                Logs p = new Logs();
                LogClock c = new LogClock();
                Live l = new Live("x");
                Got o = new Got() {
                    @Override public void live(String k, double x) { l.put(k, x, 1); }
                    @Override public void json(String k, Object x) { l.json(k, x, 1); }
                };
                Random r = new Random(7);
                long t = 1000;
                for (String s : SAMPLES) for (int i = 0; i <= s.length(); i++) { c.at(s.substring(0, i), ++t); p.feed(s.substring(0, i), t, i % 2 == 0, o); p.feed(s.substring(i), t, false, o); }
                for (int n = 0; n < 20000; n++) {
                    char[] b = SAMPLES[r.nextInt(SAMPLES.length)].toCharArray();
                    for (int k = r.nextInt(6); k >= 0; k--) b[r.nextInt(b.length)] = "0123456789 -.,:=[]abcXYZ\u4e2d\0".charAt(r.nextInt(26));
                    c.at(new String(b), ++t);
                    p.feed(new String(b), t, false, o);
                }
                // 坏数字到不了页面
                String s1 = l.diff(0, 1, 0);
                yes(l.keys().size() > 20 && !s1.contains("NaN") && !s1.contains("Infinity"), s1);
                Json.parseObj(s1);
                l.put("a", Double.NaN, 1);
                l.put("a", Double.POSITIVE_INFINITY, 1);
                eq(null, l.get("a"));
            });
            g.test("只有编号不一样的几行：头一次见到的用不上，后面的照样各认各的", () -> {
                Logs p = new Logs();
                Got o = new Got();
                for (int id : new int[]{99, 61, 38, 84, 99, 62}) p.feed("Dec 30 16:36:40.500                  SAFETY.340023               SAFETY      0  [setTTStatus][3460]SafetyApplication::setTTStatus, TT id = " + id + ", StatusPre = 0, StatusCurr = 1", 1000, false, o);
                eq("{blink=1.0, evLamp=1.0, lockR=1.0, ready=1.0, turn=2.0}", new TreeMap<>(o.v).toString());
            });
            g.test("积压的旧车速不能盖掉新的定位车速", () -> {
                com.cockpitlab.core.sig.SignalStore t = new com.cockpitlab.core.sig.SignalStore();
                yes(t.put(Sig.SPEED, 60, QnxParser.SRC, 12, 10000), "第一个没收");
                yes(!t.put(Sig.SPEED, 58, "定位", 5, 11000), "日志还新鲜，定位的不该收");
                yes(t.put(Sig.SPEED, 50, "定位", 5, 12600), "日志过期了，定位的该收");
                yes(!t.put(Sig.SPEED, 59, QnxParser.SRC, 12, 10100), "两秒半以前的车速盖掉了新的");
                near(50, t.num(Sig.SPEED, 12700), 0);
                yes(t.put(Sig.SPEED, 49, QnxParser.SRC, 12, 12650), "日志追上来了该收");
            });
            g.test("数据表：只给变了的，断开的来源要清掉", () -> {
                Live l = new Live("r1");
                l.put("speed", 12.5, 100);
                l.put("fuel", 73, 100);
                l.text("title", "歌", 100);
                Map<String, Object> m = Json.parseObj(l.diff(0, 120, 0));
                eq(true, m.get("clear"));
                eq("r1", m.get("run"));
                eq(3, Json.obj(m.get("v")).size());
                long seq = (long) Json.num(m, "seq", 0);
                eq("", l.diff(seq, 130, 0));
                // 同一个值再来：车速每次都给，别的四分之一秒内不重复给
                l.put("fuel", 73, 200);
                l.put("speed", 12.5, 200);
                m = Json.parseObj(l.diff(seq, 210, 0));
                eq("[speed]", Json.obj(m.get("v")).keySet().toString());
                eq(null, m.get("clear"));
                seq = (long) Json.num(m, "seq", 0);
                l.drop("title");
                l.drop("fuel");
                m = Json.parseObj(l.diff(seq, 220, 0));
                eq(true, m.get("clear"));
                yes(!Json.obj(m.get("v")).containsKey("title"), "断开的还在");
                eq("[73,0]", Json.write(Json.obj(m.get("v")).get("fuel")));
                // 日志心跳单独变，一秒说一次
                seq = (long) Json.num(m, "seq", 0);
                l.alive(5000);
                eq("", l.diff(seq, 5000, 4500));
                yes(!l.diff(seq, 5000, 3000).isEmpty(), "心跳没送出去");
                // 日志断了，总线或者适配服务还在说话：心跳照样送，由它们管的数还算数，日志来的不算
                l.give("steer", 30.0, 5000, true);
                l.put("range", 400, 5000);
                l.beat(20000);
                m = Json.parseObj(l.diff((long) Json.num(Json.parseObj(l.diff(0, 5000, 0)), "seq", 0), 20000, 5000));
                eq("5000 20000", (long) Json.num(m, "link", 0) + " " + (long) Json.num(m, "beat", 0));
                eq(20000L, l.pulse());
                yes(l.holds("steer", 21000, 3000) && !l.holds("range", 21000, 3000) && !l.holds("steer", 24000, 3000), "还算不算数弄错了");
                l.settings(Json.map("theme", "cat"));
                m = Json.parseObj(l.diff(seq, 5000, 5000));
                eq("cat", Json.obj(m.get("set")).get("theme"));
                // 应用重启后序号从头来，页面拿着旧序号也能全部收到
                eq(true, Json.parseObj(new Live("r2").diff(999999, 1, 0)).get("clear"));
            });
            g.test("数据表：断电记住油量里程，不记车速；本次行程", () -> {
                File f = new File(tmp(), "last.json");
                Live l = new Live("a");
                l.put("speed", 60, 100);
                l.put("fuel", 73.3, 100);
                l.put("odo", 12681, 100);
                l.trip(100, 1_000_000);
                l.put("odo", 12691.5, 200);
                l.trip(200, 1_600_000);
                near(10.5, ((Number) l.get("trip")).doubleValue(), 1e-6);
                near(600, ((Number) l.get("tripT")).doubleValue(), 1);
                l.save(f);
                Live n = new Live("b");
                n.load(f);
                eq(73.3, n.get("fuel"));
                eq(0L, n.at("fuel"));
                eq(null, n.get("speed"));
                // 停半小时算同一段，停三小时算新的
                n.put("odo", 12691.5, 300);
                n.trip(300, 1_600_000 + 1800_000);
                near(10.5, ((Number) n.get("trip")).doubleValue(), 1e-6);
                n.trip(400, 1_600_000 + 1800_000 + 3 * 3600_000L);
                near(0, ((Number) n.get("trip")).doubleValue(), 1e-6);
                Files.writeString(f.toPath(), "{坏的");
                Live k = new Live("c");
                k.load(f);
                eq(null, k.get("fuel"));
            });
        });

        SUITES.put("页面接口", g -> {
            Sim s = new Sim(tmp(), UiTests.SCREENS);
            Cockpit c = s.start();
            PageApi api = new PageApi(c);
            Garage garage = new Garage(c);
            api.extra((a, m) -> a.equals("facts") ? Json.map("x", 1) : garage.act(a, m));
            g.test("状态、设置、演示", () -> {
                Map<String, Object> m = ask(api, "state");
                eq(2, Json.arr(m.get("outs")).size());
                eq(1, m.get("x"));
                eq("tank400", Json.obj(m.get("set")).get("car"));
                ask(api, "web", "set", Json.map("theme", "cat", "hudZoom", 1.2, "paint", "#ff8800", "没有的", 1));
                Map<String, Object> w = c.web();
                eq("cat", w.get("theme"));
                eq("#ff8800", w.get("paint"));
                yes(!w.containsKey("没有的"), "收了不认识的设置");
                // 类型不对、带路径的都不收
                ask(api, "web", "set", Json.map("theme", 5, "car", "../../x", "hudZoom", "大"));
                eq("cat", c.web().get("theme"));
                eq("tank400", c.web().get("car"));
                near(1.2, ((Number) c.web().get("hudZoom")).doubleValue(), 1e-9);
                eq("auto", c.web().get("meter"));
                c.web(Json.map("wrap", "mine"));
                for (String id : new String[]{"ridge", "rally", "dune", "aurora", ""}) {
                    eq(id, c.web(Json.map("wrapSkin", id)).get("wrapSkin"));
                    eq("mine", c.web().get("wrap"));
                }
                c.web(Json.map("wrapSkin", "ridge"));
                eq("ridge", c.web(Json.map("wrapSkin", "invalid")).get("wrapSkin"));
                eq("", c.web(Json.map("wrap", "uploaded")).get("wrapSkin"));
                ask(api, "web", "set", Json.map("meter", "power"));
                eq("power", c.web().get("meter"));
                ask(api, "web", "set", Json.map("meter", "rpm"));
                eq("rpm", c.web().get("meter"));
                ask(api, "demo", "on", true, "scene", "trail");
                eq("trail", c.web().get("demo"));
                ask(api, "demo", "on", false);
                eq("", c.web().get("demo"));
            });
            g.test("改了哪几项设置，日志里写得出来；拖滑条只写最后停在哪", () -> {
                long[] from = {c.box.lastSeq()};
                java.util.function.Supplier<List<String>> said = () -> {
                    List<String> l = new ArrayList<>();
                    for (var x : c.box.after(from[0], 500)) if (x.tag.equals("遥控")) l.add(x.msg);
                    from[0] = c.box.lastSeq();
                    return l;
                };
                ask(api, "web", "set", Json.map("theme", "titan"));
                eq(List.of("中控：改画面设置：theme=titan"), said.get());
                // 一次改几样是一行。没变的、没收下的不写
                ask(api, "web", "set", Json.map("theme", "titan", "cluster", "", "hud", "race", "hudMid", true, "没有的", "我的小名", "paint", "带 空格"));
                eq(List.of("中控：改画面设置：hud=race，hudMid=true"), said.get());
                for (int i = 1; i <= 40; i++) ask(api, "web", "set", Json.map("hudZoom", 1 + i / 100.0));
                for (int i = 1; i <= 5; i++) ask(api, "web", "set", Json.map("hudX", i));
                ask(api, "demo", "on", false);
                eq(List.of("中控：改画面设置：hudZoom=1.4，hudX=5", "中控：切换数据"), said.get());
                // 排法里有车主起的名字，自己放进来的车型也是
                ask(api, "web", "set", Json.map("hud", "own", "hudLayout", Json.map("name", "小雨的车", "items", List.of(Json.map("k", "speed", "x", 10, "y", 10, "w", 100, "h", 60)))));
                ask(api, "web", "set", Json.map("car", "my.xiaoyu", "hud", null, "hudLayout", null));
                eq(List.of("中控：改画面设置：hud=own，hudLayout=1 块", "中控：改画面设置：car=『my.xiaoyu』，hud=clean，hudLayout=没有"), said.get());
                ask(api, "web", "set", Json.map("car", "tank400", "theme", "cat", "hudZoom", 1.2, "hudX", 0, "hudMid", false));
            });
            g.test("背景动不了时，设置页写得出原因；没投仪表就不写", () -> {
                c.wallNote("车机带不动");
                Map<String, Object> m = ask(api, "state");
                eq("", m.get("wall"));
                Object at = Json.obj(Json.arr(m.get("outs")).get(0)).get("pick");
                m = ask(api, "project", "out", "cluster", "display", at, "parked", true);
                eq(null, m.get("error"));
                eq("车机带不动", ask(api, "state").get("wall"));
                c.wallNote("");
                eq("", ask(api, "state").get("wall"));
                eq(null, ask(api, "stop", "out", "cluster").get("error"));
            });
            g.test("说错话时给出原因，不会崩", () -> {
                for (String q : new String[]{"", "{", "[]", "null", "{}", "{\"act\":5}", "{\"act\":\"没有\"}", "{\"act\":\"project\"}", "{\"act\":\"project\",\"out\":\"x\",\"display\":9}", "{\"act\":\"save\"}", "{\"act\":\"takeCar\",\"path\":\"C:/x\"}"}) {
                    Map<String, Object> m = Json.parseObj(api.call(q));
                    yes(m.get("error") instanceof String && !((String) m.get("error")).isEmpty(), q + " → " + m);
                }
            });
            g.test("车型文件：分块存、断了要重来、只收 .car、删掉后换回自带的", () -> {
                byte[] car = car("我的车", "my-car", 200000);
                int cut = 90000;
                eq(true, ask(api, "save", "kind", "model", "id", "a1", "at", 0, "data", b64(car, 0, cut)).get("ok"));
                yes(ask(api, "save", "kind", "model", "id", "a1", "at", 5, "data", b64(car, cut, car.length)).containsKey("error"), "中间断了还照收");
                eq(0, Json.arr(ask(api, "cars").get("cars")).size());
                eq(true, ask(api, "save", "kind", "model", "id", "a1", "at", cut, "last", true, "data", b64(car, cut, car.length)).get("ok"));
                File f = new File(Garage.dir(c), "cars/a1/model.bin");
                yes(java.util.Arrays.equals(car, Files.readAllBytes(f.toPath())), "存下来的不一样");
                Map<String, Object> one = Json.obj(Json.arr(ask(api, "cars").get("cars")).get(0));
                eq("我的车", one.get("name"));
                for (String id : new String[]{"", "../x", "A", "a b", "a".repeat(33)}) yes(ask(api, "save", "kind", "model", "id", id, "at", 0, "data", "").containsKey("error"), "收了这个名字：" + id);
                yes(ask(api, "save", "kind", "model", "id", "a2", "at", 70L << 20, "data", "AAAA").containsKey("error"), "太大也收");
                yes(ask(api, "save", "kind", "photo", "at", 0, "data", "不是").containsKey("error"), "坏内容也收");
                // 从 Download 里导入
                c.pf.shared().mkdirs();
                File in = new File(c.pf.shared(), "朋友的车.car"), bad = new File(c.pf.shared(), "假的.car");
                Files.write(in.toPath(), car);
                Files.writeString(bad.toPath(), "不是车");
                Files.write(new File(c.pf.shared(), "x.txt").toPath(), car);
                List<Object> l = Json.arr(ask(api, "carFiles").get("files"));
                eq(2, l.size());
                yes(ask(api, "takeCar", "path", bad.getPath()).containsKey("error"), "假的也收");
                yes(ask(api, "takeCar", "path", new File(c.pf.shared(), "x.txt").getPath()).containsKey("error"), "不在名单上的也收");
                eq(2, Json.arr(ask(api, "takeCar", "path", in.getPath()).get("cars")).size());
                ask(api, "web", "set", Json.map("car", "my.my-car"));
                eq("my.my-car", c.web().get("car"));
                eq(1, Json.arr(ask(api, "dropCar", "id", "my-car").get("cars")).size());
                eq("tank400", c.web().get("car"));
            });
            s.quit();
        });

        SUITES.put("实车数据连接", g -> {
            Qnx.Keep on = () -> true;
            g.test("跟在 Ctrl+C 后面的字被吞掉：再要一次记号，登录不断", () -> {
                try (FakeQnx f = new FakeQnx(0, true)) {
                    f.swallow = 150;
                    Qnx q = Qnx.open("127.0.0.1", f.port(), on);
                    f.hangOn = "pidin fds";
                    long from = System.nanoTime();
                    Qnx.Done d = q.run("pidin fds", 300, 2000, null, on);
                    yes(d.cut != null && d.cut.contains("没读完"), "没有超时 " + d.cut);
                    yes(System.nanoTime() - from < 2_000_000_000L * SLOW, "叫停太慢");
                    // 跟着读，换接三次以上
                    List<String> a = new ArrayList<>();
                    long to = System.nanoTime() + 3_000_000_000L * SLOW;
                    q.follow(l -> a.add(l), 300, 5000, () -> System.nanoTime() < to);
                    yes(f.ran.stream().filter(x -> x.equals("slog2info -W")).count() >= 3, "没有换接 " + f.ran);
                    yes(a.size() > 10, "只收到 " + a.size());
                    eq(0, q.run("date", 3000, 1000, null, on).code);
                    eq(1, f.logins());
                    q.close();
                }
            });
            g.test("倒日志时不理 Ctrl+C：等它自己写完，登录不断", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.stubborn = true;
                    f.bulk = 5000;
                    f.pace = 300000;
                    Qnx q = Qnx.open("127.0.0.1", f.port(), on);
                    int[] n = {0};
                    Qnx.Done d = q.run("slog2info", 300, 12 << 20, l -> { n[0]++; return true; }, on);
                    yes(d.cut != null && d.cut.contains("没读完"), "没有超时 " + d.cut);
                    yes(n[0] > 0 && n[0] < 4000, "收到 " + n[0] + " 行");
                    eq(0, q.run("date", 3000, 1000, null, on).code);
                    q.close();
                }
            });
            g.test("刚连上只看要用的几份，不等几万行别的日志", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.bulk = 30000;
                    f.pace = 300000;
                    Sim s = linked(f);
                    await("油量、电量、挡杆都有了", 4000, () -> s.app().live.get("soc") != null && s.app().live.get("gear") != null);
                    await("跟着读", 3000, () -> f.ran.contains(MORE + " -W"));
                    eq(List.of("uname -a", MORE, AGAIN, MORE + " -W"), f.ran);
                    // 每 30 秒那一行来了，挡位、车速、电源都有了准信：不再看话最多的那一份
                    Thread.sleep(3200);
                    f.log("avasSvr.1753217", "slog", STOOD);
                    await("换成少的几份", 3000, () -> f.ran.contains(LESS + " -W"));
                    f.log("avasSvr.1753217", "slog", "[signalAdapter][243]ESP_FD2_VehSpd value:33.5");
                    f.log("PRO.1654907", "PRO", "broadcast 65537,0 21.500000 ;  ");
                    await("车速", 2000, () -> speed(s) == 21.5);
                    Thread.sleep(300);
                    eq(21.5, speed(s));
                    eq(1, f.logins());
                    yes(says(s, "看了旧日志：").matches(".*行，认得 [1-9]\\d* 行，用了 \\d+ 毫秒"), says(s, "看了旧日志："));
                    s.quit();
                }
            });
            g.test("没核对过的车机版本：没见过 PRO 写车速，就一直带着话多的那一份；见过就换，下次记得", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    File dir = tmp();
                    f.log("avasSvr.1753217", "slog", STOOD);
                    Sim s = linked(f, dir, "1600");
                    await("跟着读", 4000, () -> f.ran.contains(MORE + " -W"));
                    f.log("PRO.1654907", "PRO", "broadcast 4259857,0 5 ;  ");
                    for (int i = 0; i < 80; i++) { f.log("avasSvr.1753217", "slog", "[signalAdapter][222]ESP_FD2_VehSpd value:40.500000"); f.log("CLST.471108", "CLST", "SIM_ONLY alive"); Thread.sleep(50); }
                    eq(40.5, speed(s));
                    eq(List.of("uname -a", MORE, AGAIN, MORE + " -W"), f.ran);
                    eq("正常，这台车机的系统版本还没核对过", s.app().sources().get(QnxFeed.LABEL).state);
                    f.log("PRO.1654907", "PRO", "broadcast 65537,0 41.000000 ;  ");
                    f.log("CLST.471108", "CLST", "SIM_ONLY alive");
                    await("换成少的几份", 3000, () -> f.ran.contains(LESS + " -W"));
                    await("记下了", 2000, () -> "1600 tank400-hi4t-2024".equals(s.app().prefs.str("logSpeed", "")));
                    s.quit();
                    f.wipe();
                    f.ran.clear();
                    f.log("avasSvr.1753217", "slog", STOOD);
                    Sim n = linked(f, dir, "1600");
                    await("记得", 4000, () -> f.ran.contains(LESS + " -W"));
                    yes(!f.ran.contains(MORE + " -W"), "又从头来 " + f.ran);
                    n.quit();
                    // 车机升级了，重新看
                    f.ran.clear();
                    Sim u = linked(f, dir, "1700");
                    await("跟着读", 4000, () -> f.ran.contains(MORE + " -W"));
                    u.quit();
                }
            });
            g.test("不认 -b 的车：倒全部，慢也等它倒完，不断线，只试一次", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.noPick = true;
                    f.bulk = 14000;
                    f.pace = 300000;
                    Sim s = linked(f);
                    await("跟着读", 15000, () -> f.ran.contains("slog2info -W"));
                    yes(s.app().live.get("soc") != null, "没有电量");
                    yes(!says(s, "这次改成跟全部的日志").isEmpty(), "没有说一声");
                    yes(says(s, "看了全部旧日志：").matches(".*用了 ([5-9]|1\\d)\\d{3} 毫秒"), says(s, "看了全部旧日志："));
                    eq("", says(s, "断了"));
                    f.bulk = 0;
                    f.dropAll();
                    await("断了再连上", 9000, () -> f.ran.stream().filter(x -> x.equals("slog2info -W")).count() == 2);
                    // 看旧的试过一次，跟着读试过一次，以后都不再试
                    eq(2L, f.ran.stream().filter(x -> x.startsWith("slog2info -b")).count());
                    s.quit();
                }
            });
            g.test("挑着跟不管用：不认、不出声、倒一遍就完，都改成跟全部的；先倒旧的，旧车速不算", () -> {
                for (String how : new String[]{"refuse", "mute", "end", "old"}) try (FakeQnx f = new FakeQnx(0, false)) {
                    f.mix = how;
                    String ago = new java.text.SimpleDateFormat("MMM dd HH:mm:ss.SSS", Locale.US).format(new java.util.Date(System.currentTimeMillis() - 60000));
                    f.replay(ago + "                    PRO.1654907                  PRO      0  broadcast 65537,0 44.500000 ;  ", false);
                    Sim s = linked(f);
                    boolean old = how.equals("old");
                    await("跟着读", 3000, () -> f.ran.contains(MORE + " -W"));
                    List<Double> seen = new ArrayList<>();
                    for (long to = System.nanoTime() + 11_000_000_000L * SLOW; System.nanoTime() < to && (old ? seen.size() < 20 : speed(s) != 21.5 || !f.ran.contains("slog2info -W")); Thread.sleep(50)) {
                        f.log("PRO.1654907", "PRO", "broadcast 65537,0 21.500000 ;  ");
                        f.log("CLST.471108", "CLST", "SIM_ONLY alive");
                        seen.add(speed(s));
                    }
                    eq(21.5, speed(s));
                    yes(!seen.contains(44.5), how + "：旧车速当成新的了 " + seen);
                    eq(how + !old, how + f.ran.contains("slog2info -W"));
                    eq(how + !old, how + !says(s, "这次改成跟全部的日志").isEmpty());
                    eq(1, f.logins());
                    s.quit();
                }
            });
            g.test("那边的钟没对好、往回拨过：两三秒就认出新的，不把旧的 0 一直当真", () -> {
                // 一到六月和七到十二月，1 月 1 日一个像以前、一个像以后
                java.util.Calendar oct = java.util.Calendar.getInstance();
                oct.set(java.util.Calendar.MONTH, java.util.Calendar.OCTOBER);
                long fall = oct.getTimeInMillis() - System.currentTimeMillis();
                for (String how : new String[]{"开机头几秒没对好", "拨回两分钟", "拨回八小时"}) try (FakeQnx f = new FakeQnx(0, false)) {
                    boolean boot = how.startsWith("开机");
                    long now = boot ? fall : 0;
                    f.skew = boot ? now : how.equals("拨回两分钟") ? 120000 : 8 * 3600000L;
                    if (boot) f.replay("Jan 01 08:00:02.367                 vt_avm.380992               vt_avm      0  vt_avm slog register SUCCESS", false);
                    f.log("PRO.1654907", "PRO", "broadcast 65537,0 0.000000 ;  ");
                    Sim s = linked(f);
                    await("跟着读", 4000, () -> f.ran.contains(MORE + " -W"));
                    f.skew = now;
                    long from = System.nanoTime();
                    List<String> seen = new ArrayList<>();
                    while (speed(s) != 21.5 && System.nanoTime() - from < 9_000_000_000L * SLOW) {
                        f.log("PRO.1654907", "PRO", "broadcast 65537,0 21.500000 ;  ");
                        f.log("PRO.1654907", "PRO", "broadcast 4259857,0 5 ;  ");
                        f.log("CLST.471108", "CLST", "SIM_ONLY alive");
                        seen.add(speed(s) + "");
                        Thread.sleep(50);
                    }
                    yes(speed(s) == 21.5 && System.nanoTime() - from < 3_500_000_000L * SLOW, how + "：" + (System.nanoTime() - from) / 1000000 + " 毫秒还是 " + speed(s) + " " + seen.size());
                    eq("D", s.app().truth.text(Sig.GEAR, s.app().pf.up()));
                    // 挡位、车速、电源都听到了，换成少的几份：这一下不再跳
                    f.log("avasSvr.1753217", "slog", STOOD.replace("gear:0", "gear:5"));
                    from = System.nanoTime();
                    while (how.equals("拨回两分钟") && System.nanoTime() - from < 4_500_000_000L * SLOW) {
                        f.log("PRO.1654907", "PRO", "broadcast 65537,0 33.500000 ;  ");
                        f.log("CLST.471108", "CLST", "SIM_ONLY alive");
                        Thread.sleep(50);
                        if (System.nanoTime() - from > 1_000_000_000L * SLOW) eq(33.5, speed(s));
                    }
                    if (how.equals("拨回两分钟")) yes(f.ran.contains(LESS + " -W"), "没有换跟法 " + f.ran);
                    eq("", says(s, "断了"));
                    eq(1, f.logins());
                    s.quit();
                }
            });
            g.test("跟着读的时候钟往回拨：当成日志晚到，重新接，十来秒里接上", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.log("avasSvr.1753217", "slog", STOOD);
                    Sim s = linked(f);
                    double[] v = {21.5};
                    Runnable go = () -> { f.log("PRO.1654907", "PRO", "broadcast 65537,0 " + v[0] + "00000 ;  "); f.log("CLST.471108", "CLST", "SIM_ONLY alive"); };
                    await("有车速", 6000, () -> { go.run(); Thread.sleep(40); return speed(s) == 21.5; });
                    f.skew = -60000;
                    v[0] = 33.5;
                    long from = System.nanoTime();
                    int old = 0;
                    while (speed(s) != 33.5 && System.nanoTime() - from < 20_000_000_000L * SLOW) { go.run(); if (speed(s) == 21.5) old++; Thread.sleep(50); }
                    eq(33.5, speed(s));
                    yes(System.nanoTime() - from < 13_000_000_000L * SLOW, "太慢 " + (System.nanoTime() - from) / 1000000);
                    yes(old < 70, "旧车速留了 " + old * 50 + " 毫秒");
                    yes(says(s, "日志晚到").contains("重新接"), "没有说");
                    s.quit();
                }
            });
            g.test("那几个程序自己不写了：先跟全部的，它们又写了就接着挑", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.log("avasSvr.1753217", "slog", STOOD);
                    f.log("vt_avm.380992..0", "slog", "[signalAdapter][1032]PEPS2_SysPowerMod value:2");
                    Sim s = linked(f);
                    await("挑着跟", 4000, () -> f.ran.contains(LESS + " -W"));
                    await("没声音，跟全部的", 9000 * SLOW, () -> f.ran.contains("slog2info -W"));
                    // 别的程序还在写：连接好好的，不算断
                    for (int i = 0; i < 35; i++) { f.log("eth.1", "slog", "SIM_ONLY other"); Thread.sleep(100); }
                    int n = f.ran.size();
                    f.log("PRO.1654907", "PRO", "broadcast 4194329,0 7.500000 ;  ");
                    await("接着挑", 3000, () -> f.ran.size() > n && f.ran.get(f.ran.size() - 1).equals(LESS + " -W"));
                    eq("", says(s, "这次改成跟全部的日志"));
                    eq("", says(s, "断了"));
                    eq(1, f.logins());
                    s.quit();
                }
            });
            g.test("熄了火插着枪充电：慢充看枪，快充看充电状态，几秒就认得；拔了马上算完", () -> {
                try (FakeQnx slow = new FakeQnx(0, false); FakeQnx fast = new FakeQnx(0, false)) {
                    FakeQnx[] f = {slow, fast};
                    Sim[] s = new Sim[2];
                    for (int i = 0; i < 2; i++) {
                        f[i].log("vt_avm.380992..0", "slog", "[signalAdapter][1032]PEPS2_SysPowerMod value:0");
                        f[i].log("PRO.1654907", "PRO", "broadcast 4915229,0 7 ;  ");
                        f[i].log("PRO.1654907", "PRO", "broadcast 7340033,0 350.000000 ;  ");
                        f[i].log("WARNING.340025", "WARNING", "[callbackchimeData][634]CChimeClient:OBC2_317 CAN timeoutflag:0, sts_flag:0, OBC_ConnectSts:" + (1 - i) + " !");
                        s[i] = linked(f[i]);
                    }
                    long from = System.nanoTime();
                    long[] at = new long[2];
                    for (int n = 0; n < 90 && (at[0] == 0 || at[1] == 0); n++) {
                        for (int i = 0; i < 2; i++) {
                            f[i].log("PRO.1654907", "PRO", "broadcast 3997716,0 -" + (i == 0 ? 18 : 170) + "." + n % 5 * 2 + "00000 ;  ");
                            f[i].log("GAUGE.614475", "GAUGE", "ProcessNewEnergy energyPre.ChrgTime_Min " + (i == 0 ? 35 : 40) + " energyPre.ChargeCurrent " + (i == 0 ? 18 : 170) + " energyPre.ChargePower " + (i == 0 ? 6 : 59) + " energyPre.ChargeStatus 1 energyPre.EnergyFlow_Data " + (i == 0 ? 16 : 19) + " energyPre.EStabilizerBar_Status 255");
                            f[i].log("GAUGE.614475", "GAUGE", "ProcessNewEnergy energyPre.PowerPointer 100 energyPre.AvailPower 0 energyPre.PowerBattery_Status 1 energyPre.PowerBattery_Percent 66 energyPre.DriveHabit 255 energyPre.ChrgTime_Hour " + (i == 0 ? 2 : 0));
                            if (at[i] == 0 && "charge".equals(Json.str(use(s[i]), "k", ""))) at[i] = (System.nanoTime() - from) / 1000000;
                        }
                        Thread.sleep(200);
                    }
                    yes(at[0] > 0 && at[1] > 0, "没认出来：慢充 " + use(s[0]) + "，快充 " + use(s[1]));
                    yes(Math.max(at[0], at[1]) < 9000 * SLOW, "认得慢：" + at[0] + " 和 " + at[1]);
                    for (int i = 0; i < 2; i++) {
                        eq(List.of(1.0, i == 0 ? 155.0 : 40.0), List.of(Json.num(use(s[i]), "gun", 0), Json.num(use(s[i]), "full", 0)));
                        eq("0", "" + s[i].app().live.get("eng"));
                    }
                    slow.log("WARNING.340025", "WARNING", "[callbackchimeData][634]CChimeClient:OBC2_317 CAN timeoutflag:0, sts_flag:0, OBC_ConnectSts:0 !");
                    fast.log("GAUGE.614475", "GAUGE", "ProcessNewEnergy energyPre.ChrgTime_Min 255 energyPre.ChargeCurrent 61438 energyPre.ChargePower 61438 energyPre.ChargeStatus 255 energyPre.EnergyFlow_Data 0 energyPre.EStabilizerBar_Status 255");
                    await("拔了枪", 3000, () -> "park".equals(Json.str(use(s[0]), "k", "")) && "park".equals(Json.str(use(s[1]), "k", "")));
                    for (Sim x : s) x.quit();
                }
            });
        });

        // 两组一起跑，快一半
        SUITES.put("实车数据断了再接", g -> {
            Qnx.Keep on = () -> true;
            g.test("采集的时候日志照常读：采集读到一行借一行；它断了就收起来，采完自己再接", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.log("avasSvr.1753217", "slog", STOOD);
                    f.log("vt_avm.380992..0", "slog", "[VTHMI_SetVehclDoorSts][3178]DriverDoorSts:1,LHRDoorSts:0,PsngrDoorSts:0,RHRDoorSts:0,TrunkDoorSts:0");
                    Sim s = linked(f);
                    Cockpit c = s.app();
                    await("连上了", 5000, () -> "正常".equals(c.sources().get(QnxFeed.LABEL).state) && Long.valueOf(1).equals(c.live.get("dFL")));
                    c.qnxFeed.pause(true);
                    eq("正在采集，采完再连", c.sources().get(QnxFeed.LABEL).state);
                    await("让出登录", 4000, () -> f.logins() == 0);
                    // 采集自己登录，跟着读全部的
                    boolean[] go = {true};
                    Qnx q = Qnx.open("127.0.0.1", f.port(), on);
                    Thread cap = new Thread(() -> {
                        try { q.follow(l -> { c.qnxFeed.lent(l); return true; }, 60000, 45000, () -> go[0]); } catch (IOException e) { /* 下面看得出来 */ }
                    });
                    cap.start();
                    await("跟着读", 3000, () -> f.ran.get(f.ran.size() - 1).equals("slog2info -W"));
                    Thread.sleep(300);
                    f.log("eth.1", "slog", "SIM_ONLY other");
                    Thread.sleep(200);
                    eq("正在采集，采完再连", c.sources().get(QnxFeed.LABEL).state);
                    f.log("PRO.1654907", "PRO", "broadcast 4259857,0 5 ;  ");
                    f.log("PRO.1654907", "PRO", "broadcast 65537,0 21.500000 ;  ");
                    await("车速照常", 2000, () -> speed(s) == 21.5 && "D".equals(c.truth.text(Sig.GEAR, c.pf.up())));
                    eq("正在采集，日志照常读", c.sources().get(QnxFeed.LABEL).state);
                    eq(1L, c.live.get("dFL"));
                    // 叫停的那一下断在半截的一行，数不全
                    c.qnxFeed.lent("Dec 29 18:31:07.260                    PRO.1654907                  PRO      0  broadcast 65537,0 2^C");
                    eq(21.5, speed(s));
                    f.log("PRO.1654907", "PRO", "broadcast 65537,0 0.000000 ;  ");
                    long from = System.nanoTime(), link = c.live.link();
                    while (System.nanoTime() - from < 2_600_000_000L) { f.log("PRO.1654907", "PRO", "broadcast 3276821,133 0.010000 ;  "); Thread.sleep(200); }
                    yes(speed(s) == 0 && c.live.link() > link + 2000, "停着没有续 " + speed(s));
                    eq(1, f.logins());
                    // 采集那边断了
                    go[0] = false;
                    cap.join(8000);
                    q.close();
                    s.machine.advance(6000);
                    await("收起来", 3000, () -> "正在采集，采完再连".equals(c.sources().get(QnxFeed.LABEL).state));
                    // 这时候关的门，采完重新接，旧日志里有
                    f.log("vt_avm.380992..0", "slog", "[VTHMI_SetVehclDoorSts][3178]DriverDoorSts:0,LHRDoorSts:0,PsngrDoorSts:0,RHRDoorSts:0,TrunkDoorSts:0");
                    Thread.sleep(300);
                    eq(1L, c.live.get("dFL"));
                    eq(0, f.logins());
                    c.qnxFeed.pause(false);
                    await("自己接上", 5000, () -> Long.valueOf(0).equals(c.live.get("dFL")) && "正常".equals(c.sources().get(QnxFeed.LABEL).state));
                    eq("D", c.truth.text(Sig.GEAR, c.pf.up()));
                    c.qnxFeed.lent("Dec 29 18:31:07.260                    PRO.1654907                  PRO      0  broadcast 65537,0 77.000000 ;  ");
                    yes(speed(s) != 77, "没在采集也收");
                    s.quit();
                }
            });
            g.test("PRO 重起过：跟着读的看不到它，二十秒听不见就重看一遍旧日志，登录不断", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.late = true;
                    f.log("avasSvr.1753217", "slog", STOOD);
                    f.log("CLST.471108", "CLST", "SIM_ONLY alive");
                    f.log("vt_avm.380992..0", "slog", "[signalAdapter][1032]PEPS2_SysPowerMod value:2");
                    Sim s = linked(f);
                    Cockpit c = s.app();
                    await("连上了", 5000, () -> f.ran.contains(LESS + " -W") && "P".equals(c.truth.text(Sig.GEAR, c.pf.up())));
                    f.log("PRO.77", "PRO", "broadcast 4259857,0 5 ;  ");
                    for (int i = 0; i < 10; i++) { f.log("CLST.471108", "CLST", "SIM_ONLY alive"); Thread.sleep(50); }
                    eq("P", c.truth.text(Sig.GEAR, c.pf.up()));
                    int ran = f.ran.size();
                    // 两边的钟一起拨快
                    f.skew += 21000;
                    s.machine.advance(21000);
                    await("重新听到挡位", 4000, () -> { f.log("CLST.471108", "CLST", "SIM_ONLY alive"); return "D".equals(c.truth.text(Sig.GEAR, c.pf.up())); });
                    eq(List.of(MORE, AGAIN), f.ran.subList(ran, ran + 2));
                    eq("", says(s, "断了"));
                    eq(1, f.logins());
                    s.quit();
                }
            });
            g.test("换车型配置：马上照新的读。没写平时跟哪几个程序，就跟全部的；没有挡位可听，等够四十秒也算数", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    File dir = tmp(), cars = new File(dir, "app/cars");
                    yes(cars.mkdirs(), "建不了 " + cars);
                    Files.writeString(new File(cars, "my-car.json").toPath(), Json.write(Json.map("format", 1, "id", "my-car", "name", "试车", "lines",
                            List.of(Json.map("what", "speed", "prog", "DASH", "line", "speed now {v}"), Json.map("what", "epb", "prog", "DASH", "line", "hand brake {v}")))));
                    Sim s = linked(f, dir);
                    Cockpit c = s.app();
                    await("连上了", 5000, () -> "P".equals(c.truth.text(Sig.GEAR, c.pf.up())) && f.ran.contains(MORE + " -W"));
                    f.log("DASH.1", "DASH", "hand brake 1");
                    int ran = f.ran.size();
                    c.onUi(() -> { c.useCar("my-car"); return null; });
                    yes(c.truth.text(Sig.GEAR, c.pf.up()) == null && c.live.get("soc") == null, "上一份读到的还在");
                    await("跟全部的", 6000, () -> f.ran.get(f.ran.size() - 1).equals("slog2info -W"));
                    eq(List.of("uname -a", "slog2info", "slog2info -W"), f.ran.subList(ran, f.ran.size()));
                    eq(1L, c.live.get("epb"));
                    eq("正常，这台车机的系统版本还没核对过", c.sources().get(QnxFeed.LABEL).state);
                    f.log("PRO.1654907", "PRO", "broadcast 4259857,0 5 ;  ");
                    f.log("DASH.1", "DASH", "speed now 33");
                    await("车速", 2000, () -> speed(s) == 33);
                    yes(c.truth.text(Sig.GEAR, c.pf.up()) == null, "还在照上一份读");
                    f.log("DASH.1", "DASH", "speed now 0");
                    Thread.sleep(300);
                    eq(33.0, speed(s));
                    f.skew += 41000;
                    s.machine.advance(41000);
                    await("等够了", 3000, () -> { f.log("DASH.1", "DASH", "speed now 0"); return speed(s) == 0; });
                    // 换回来
                    c.onUi(() -> { c.useCar("tank400-hi4t-2024"); return null; });
                    await("又照原来的读", 6000, () -> "D".equals(c.truth.text(Sig.GEAR, c.pf.up())));
                    eq(null, c.live.get("epb"));
                    eq(1, f.logins());
                    s.quit();
                }
            });
            g.test("没人要就断开歇着，有人要马上接着读；歇过的挡位和车门重新听", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.log("vt_avm.380992..0", "slog", "[VTHMI_SetVehclDoorSts][3178]DriverDoorSts:1,LHRDoorSts:0,PsngrDoorSts:0,RHRDoorSts:0,TrunkDoorSts:0");
                    Sim s = linked(f);
                    Cockpit c = s.app();
                    await("连上了", 4000, () -> c.live.get("dFL") != null && "P".equals(c.truth.text(Sig.GEAR, c.pf.up())));
                    eq(1, f.logins());
                    c.onUi(() -> { c.onBackground(); return null; });
                    Thread.sleep(1300);
                    eq(1, f.logins());
                    s.machine.advance(Needs.KEEP);
                    await("退出登录", 4000, () -> f.logins() == 0);
                    eq("没有画面要用，先歇着", c.sources().get(QnxFeed.LABEL).state);
                    yes(c.truth.last(Sig.GEAR) == null && c.live.get("gear") == null, "挡位还留着");
                    Thread.sleep(1200);
                    eq(0, f.logins());
                    // 歇着的时候门关上了，挡位换了，日志里都还有
                    s.machine.advance(Needs.KEEP * 2);
                    f.log("vt_avm.380992..0", "slog", "[VTHMI_SetVehclDoorSts][3178]DriverDoorSts:0,LHRDoorSts:0,PsngrDoorSts:0,RHRDoorSts:0,TrunkDoorSts:0");
                    f.log("PRO.1654907", "PRO", "broadcast 4259857,0 5 ;  ");
                    long from = System.nanoTime();
                    // 手机来更新：先等到知道车停没停
                    yes(c.truth.parked(c.pf.up()) == null, "歇着还知道车停没停");
                    c.rouse();
                    eq(false, c.truth.parked(c.pf.up()));
                    eq("停好车、挂 P 挡后", c.holdUpdate());
                    yes(System.nanoTime() - from < 4_000_000_000L * SLOW, "醒得太慢");
                    await("门关着", 2000, () -> Long.valueOf(0).equals(c.live.get("dFL")));
                    // 手机看着，一直读；不看了又歇
                    s.machine.advance(Needs.KEEP);
                    Thread.sleep(1500);
                    eq(1, f.logins());
                    s.machine.advance(Needs.PHONE);
                    await("又歇了", 4000, () -> f.logins() == 0);
                    c.onUi(() -> { c.onForeground(); return null; });
                    await("回到应用，马上接着读", 4000, () -> "D".equals(c.truth.text(Sig.GEAR, c.pf.up())));
                    s.quit();
                }
            });
            g.test("还没找准水平：投着画面就先开着定位和姿态找，不管画面用不用", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    Sim s = linked(f);
                    Cockpit c = s.app();
                    SimPlatform pf = s.platform();
                    c.onUi(() -> { c.foregroundOnly(false); c.project("cluster", c.target("cluster").id, true); c.confirm("cluster"); c.onBackground(); return null; });
                    for (int i = 0; i < 24; i++) { c.stat("cluster", Json.map("need", "")); c.feed(Sig.SPEED, 0, QnxParser.SRC, QnxParser.PRIO); s.machine.advance(1500); Thread.sleep(60); }
                    yes(pf.gps && pf.tilt, "没接着找 " + pf.gps + " " + pf.tilt);
                    c.onUi(() -> { c.stopByHand("cluster", "不看了"); return null; });
                    for (int i = 0; i < 24; i++) { s.machine.advance(1500); Thread.sleep(60); }
                    yes(!pf.gps && !pf.tilt, "没有画面了还开着 " + pf.gps + " " + pf.tilt);
                    s.quit();
                }
            });
            g.test("投着的画面用得到才开定位和姿态；日志说不出车速，定位顶上；手机来看就全开", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    File dir = tmp();
                    new File(dir, "app").mkdirs();
                    new com.cockpitlab.core.guard.Prefs(new File(dir, "app/settings.json")).set("levelAuto", PoseTests.found());
                    Sim s = linked(f, dir);
                    Cockpit c = s.app();
                    SimPlatform pf = s.platform();
                    // 快进的时候日志的时刻跟不上，车速直接给
                    Runnable speed = () -> c.feed(Sig.SPEED, 0, QnxParser.SRC, QnxParser.PRIO);
                    await("连上了", 4000, () -> "P".equals(c.truth.text(Sig.GEAR, c.pf.up())));
                    yes(pf.gps && pf.tilt, "应用开着，没有全开");
                    c.onUi(() -> { c.foregroundOnly(false); c.project("cluster", c.target("cluster").id, true); c.confirm("cluster"); c.onBackground(); return null; });
                    c.stat("cluster", Json.map("need", "tilt"));
                    // 一直有车速，过半分钟只剩姿态开着
                    for (int i = 0; i < 24; i++) { speed.run(); s.machine.advance(1500); Thread.sleep(120); }
                    yes(pf.tilt && !pf.gps, "定位没关 " + pf.gps + " " + pf.tilt);
                    eq(1, f.logins());
                    c.stat("cluster", Json.map("need", "gps rpm"));
                    await("定位马上开", 2000, () -> pf.gps);
                    for (int i = 0; i < 24; i++) { speed.run(); s.machine.advance(1500); Thread.sleep(120); }
                    yes(pf.gps && !pf.tilt, "姿态没关 " + pf.gps + " " + pf.tilt);
                    c.stat("cluster", Json.map("need", ""));
                    for (int i = 0; i < 24; i++) { speed.run(); s.machine.advance(1500); Thread.sleep(120); }
                    yes(!pf.gps && !pf.tilt, "都没关 " + pf.gps + " " + pf.tilt);
                    // 日志里没有车速了
                    s.machine.advance(6000);
                    await("定位顶上", 3000, () -> pf.gps);
                    yes(!pf.tilt, "姿态也开了");
                    for (int i = 0; i < 24; i++) { speed.run(); s.machine.advance(1500); Thread.sleep(120); }
                    yes(!pf.gps, "又有了，定位没关");
                    // 车在走，定位先开着：日志断了两秒就由它接上。停稳一分多钟再关
                    for (int i = 0; i < 24; i++) { c.feed(Sig.SPEED, 40, QnxParser.SRC, QnxParser.PRIO); s.machine.advance(1500); Thread.sleep(60); }
                    yes(pf.gps, "开着车定位没开");
                    c.pose.fix(38, 90, 50);
                    eq(40.0, speed(s));
                    s.machine.advance(2500);
                    c.pose.fix(38, 90, 50);
                    eq(38.0, speed(s));
                    for (int i = 0; i < 70; i++) { speed.run(); s.machine.advance(1500); Thread.sleep(60); }
                    yes(!pf.gps, "停了一分多钟，定位没关");
                    // 手机打开实时画面
                    c.need(Needs.ALL, Needs.PHONE);
                    await("全开", 3000, () -> pf.tilt && c.needed(Needs.BUS));
                    s.quit();
                }
            });
            g.test("刚醒还不知道挡位：定位说的 0 不算停好，要更新、要记水平的先等一下", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    Sim s = linked(f);
                    Cockpit c = s.app();
                    await("连上了", 4000, () -> c.truth.text(Sig.GEAR, c.pf.up()) != null);
                    c.onUi(() -> { c.onBackground(); return null; });
                    s.machine.advance(Needs.KEEP);
                    await("歇着", 4000, () -> f.logins() == 0);
                    f.wipe();
                    s.machine.advance(5000);
                    c.onUi(() -> { c.onForeground(); return null; });
                    c.feed(Sig.SPEED, 0, "定位", 5);
                    eq(null, c.truth.parked(c.pf.up()));
                    eq("过几秒", c.holdUpdate());
                    eq("正在看车停好没有，过几秒再点", c.pose.levelNow());
                    await("连上了", 4000, () -> f.ran.get(f.ran.size() - 1).equals(MORE + " -W"));
                    c.feed(Sig.SPEED, 0, "定位", 5);
                    eq(null, c.truth.parked(c.pf.up()));
                    f.log("avasSvr.1753217", "slog", STOOD);
                    await("停好了", 3000, () -> Boolean.TRUE.equals(c.truth.parked(c.pf.up())));
                    eq("", c.holdUpdate());
                    s.quit();
                }
            });
            g.test("仪表系统要密码的车（坦克 500）：说清楚读不了什么，别的数照常有", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    f.askPassword = true;
                    Sim s = linked(f);
                    await("说要密码", 8000, () -> s.app().sources().get(QnxFeed.LABEL).state.equals("这台车的仪表系统要密码，读不了日志。别处读得到的数照常有"));
                    s.quit();
                }
            });
            g.test("连不上、断了：用中文说，原话只写进日志", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    Sim s = linked(f);
                    await("连上了", 4000, () -> s.app().live.get("gear") != null);
                    f.dropAll();
                    await("断了", 4000, () -> !says(s, "断了：").isEmpty());
                    for (var l : s.app().box.after(0, 1000)) if (l.msg.startsWith("实车数据：")) yes(!l.msg.matches(".*[a-z]{3}.*"), l.msg);
                    s.quit();
                }
                Sim s = new Sim(tmp(), UiTests.SCREENS);
                s.onStart = c -> c.qnxLink(true);
                s.start();
                await("连不上", 20000, () -> s.app().sources().get(QnxFeed.LABEL).state.equals("连不上仪表系统。车机刚开机时要等一会儿，会自动再试"));
                await("日志里有原话", 1000, () -> says(s, "连不上：").contains("onnect"));
                s.quit();
            });
            g.test("后起的程序看不到：听不见就重新接，越等越久", () -> {
                String p = pro("4194329,0 7.500000"), a = clst("EPB, value: 0"), x = "Dec 29 18:31:10.197                     HMI.471110                  HMI      0  x";
                QnxFeed.Ears e = new QnxFeed.Ears(0, List.of("PRO", "CLST"));
                for (int t = 100; t < 100000; t += 100) yes(!e.deaf(t % 200 == 0 ? p : a, t), "都在说话也重接 " + t);
                // PRO 不说了：20 秒后重接一次，再过 40 秒、80 秒
                List<Integer> at = new ArrayList<>();
                for (int t = 100000; t < 260000; t += 100) if (e.deaf(t % 200 == 0 ? x : a, t)) at.add(t / 1000);
                eq(List.of(119, 159, 239), at);
                // 又都说话了，重新从 20 秒算起
                for (int t = 260000; t < 270000; t += 100) yes(!e.deaf(t % 200 == 0 ? p : a, t), "说话了还重接");
                at.clear();
                for (int t = 270000; t < 300000; t += 100) if (e.deaf(x, t)) at.add(t / 1000);
                eq(List.of(289), at);
                try (FakeQnx f = new FakeQnx(0, true)) {
                    f.late = true;
                    Qnx q = Qnx.open("127.0.0.1", f.port(), on);
                    await("有日志了", 3000, () -> true);
                    Thread.sleep(300);
                    boolean[] seen = {false, false};
                    long from = System.nanoTime();
                    q.follow(l -> {
                        long ms = (System.nanoTime() - from) / 1000000;
                        if (ms > 300 && !seen[1]) { seen[1] = true; f.log("PRO.77", "PRO", "broadcast 1,0 1 ;  "); q.again(); }
                        if (ms > 300) f.log("PRO.77", "PRO", "broadcast 1,0 2 ;  ");
                        if (l.contains("PRO.77")) seen[0] = true;
                        return true;
                    }, 60000, 5000, () -> !seen[0] && System.nanoTime() - from < 4_000_000_000L);
                    yes(seen[0], "重接以后还是看不到后起的程序");
                    q.close();
                }
            });
        });

        SUITES.put("网页仿真", g -> {
            File caps = tmp();
            cap(caps, "试车0101", 700);
            cap(caps, "太短", 5);
            FakeQnx q = new FakeQnx(0, false);
            Sim s = new Sim(tmp(), UiTests.SCREENS);
            s.qnx(q);
            s.bus(new FakeBus());
            WebSim w = new WebSim(s, q, new File("web"), caps);
            int port = w.start(0);
            s.onStart = c -> { c.foregroundOnly(false); c.bus.notes.set("busGood", 3); c.qnxLink(true); };
            s.start();
            String at = "http://127.0.0.1:" + port;
            g.test("只给本机的仿真页面用，读不到别的文件", () -> {
                String me = "127.0.0.1:" + port;
                eq(200, code(port, "/web/sim.html", null, me));
                eq(200, code(port, "/web/sim.html", "http://" + me, me));
                eq(403, code(port, "/web/sim.html", "http://evil.example", me));
                eq(403, code(port, "/live", "null", me));
                eq(403, code(port, "/live", null, "evil.example:" + port));
                eq(404, code(port, "/web/none.js", null, me));
                for (String p : new String[]{"/web/../tools/build.py", "/web/..%2ftools/build.py", "/web/C:/Windows/win.ini", "/cars/../../x", "/tools/build.py", "/keys/password.txt"}) {
                    int k = code(port, p, null, me);
                    yes(k == 400 || k == 404, p + " → " + k);
                }
            });
            g.test("虚拟车开起来，页面跟着变", () -> {
                doit(at, "{\"do\":\"scene\",\"id\":\"highway\"}");
                Map<String, Object> v = until(at, "车速上来", 25000, x -> num(x, "speed") > 20 && x.containsKey("gear") && x.containsKey("odo"));
                yes(String.valueOf(((List<?>) v.get("gear")).get(0)).startsWith("D"), "挡位 " + v.get("gear"));
                for (String k : new String[]{"power", "output", "steer", "soc", "fuel", "odo", "volt", "eng", "hyb", "mode", "four", "dFL"}) yes(v.containsKey(k), "没有 " + k);
                until(at, "动力表动了", 15000, x -> num(x, "output") > 3);
                until(at, "发动机转起来，转速和油门从总线上来", 25000, x -> num(x, "eng") == 2 && num(x, "rpm") > 1000 && num(x, "pedal") > 1 && num(x, "torque") > 5);
            });
            g.test("虚拟车自己开一个小时：红灯会停，不会停着不走", () -> {
                try (FakeQnx f = new FakeQnx(0, false)) {
                    VirtualCar v = new VirtualCar(f);
                    v.cut(true);
                    for (String id : new String[]{"city", "highway", "trail"}) {
                        v.scene(id);
                        double most = 0, still = 0, sum = 0;
                        int stops = 0;
                        for (int i = 1; i <= 90000; i++) {
                            v.step(0.04);
                            if (i % 10 > 0) continue;
                            double kmh = ((Number) v.truth().get("speed")).doubleValue();
                            sum += kmh / 9000;
                            if (kmh > 0.5) still = 0; else if ((still += 0.4) > 2 && still <= 2.4) stops++;
                            most = Math.max(most, still);
                        }
                        yes(most < 15, id + " 停了 " + Math.round(most) + " 秒");
                        yes(stops > 5 == !id.equals("highway"), id + " 停了 " + stops + " 次");
                        yes(sum > (id.equals("city") ? 35 : id.equals("highway") ? 80 : 12), id + " 平均只有 " + Math.round(sum) + " km/h");
                    }
                }
            });
            g.test("日志卡住：车速先用定位的，几秒后改听总线，积压的旧车速不顶替；放开后接回来", () -> {
                doit(at, "{\"do\":\"cut\",\"on\":true}");
                T.await("不用日志的车速", 6000, () -> List.of("定位", "总线").contains(from(s)));
                T.await("换成总线的车速", 12000, () -> "总线".equals(from(s)));
                doit(at, "{\"do\":\"cut\",\"on\":false}");
                T.await("日志接回来", 15000, () -> QnxParser.SRC.equals(from(s)));
            });
            g.test("开门、松安全带、方向盘加热与空调", () -> {
                doit(at, "{\"do\":\"scene\",\"id\":\"park\"}");
                doit(at, "{\"set\":{\"dFR\":1,\"dT\":1,\"belt\":1,\"steerHeat\":1,\"acOn\":1,\"acFan\":4}}");
                until(at, "右前门、尾门、加热、空调开了", 8000, x -> num(x, "dFR") == 1 && num(x, "dT") == 1 && num(x, "dFL") == 0 && num(x, "belt") == 1 && num(x, "steerHeat") == 1 && num(x, "acOn") == 1 && num(x, "acFan") == 4);
                doit(at, "{\"set\":{\"dFR\":0,\"dT\":0,\"belt\":0,\"steerHeat\":0,\"acOn\":0}}");
                until(at, "关上了", 8000, x -> num(x, "dFR") == 0 && num(x, "dT") == 0 && num(x, "belt") == 0 && num(x, "steerHeat") == 0 && num(x, "acOn") == 0);
            });
            g.test("重放采集：值按录的来，虚拟的导航和定位不混进来", () -> {
                doit(at, "{\"do\":\"scene\",\"id\":\"city\"}");
                until(at, "有导航", 8000, x -> x.containsKey("navIcon"));
                List<Object> l = Json.arr(Json.parse(post(at + "/sim/do", "{\"do\":\"caps\"}")));
                eq(1, l.size());
                eq("试车0101", Json.obj(l.get(0)).get("id"));
                eq(404, tryPost(at + "/sim/do", "{\"do\":\"replay\",\"id\":\"../x\"}"));
                doit(at, "{\"do\":\"replay\",\"id\":\"试车0101\",\"from\":0}");
                Map<String, Object> v = until(at, "录的车速", 12000, x -> num(x, "speed") == 33.5);
                yes(!v.containsKey("navIcon") && !v.containsKey("pitch") && !v.containsKey("title"), "混进了虚拟车的数据 " + v.keySet());
                doit(at, "{\"do\":\"stopReplay\"}");
            });
            g.test("重放到头：断一下线，应用重新连上，从头再来", () -> {
                doit(at, "{\"do\":\"scene\",\"id\":\"park\"}");
                File d = new File(tmp(), "两段"), f = new File(d, "timeline.txt");
                yes(d.mkdirs(), "建不了 " + d);
                StringBuilder b = new StringBuilder();
                // 前一段要长过重新连上的时间
                for (int i = 0; i < 400; i++) b.append("Q ").append(i * 20).append(' ').append(pro("65537,0 " + (i < 350 ? "33.500000" : "44.500000"))).append('\n');
                Files.writeString(f.toPath(), b);
                Replay r = new Replay(q, f, 0, null);
                try {
                    until(at, "后一段的车速", 15000, x -> num(x, "speed") == 44.5);
                    until(at, "又回到前一段", 15000, x -> num(x, "speed") == 33.5);
                    eq("两段", r.state().get("id"));
                    eq("", r.state().get("error"));
                } finally { r.stop = true; }
                // 录下的车速是挂着 P 跑的，应用不再信这个 P。重新上电，挡位会再说一遍
                doit(at, "{\"set\":{\"power\":0}}");
                Thread.sleep(300);
                doit(at, "{\"set\":{\"power\":1}}");
            });
            g.test("网页要几块摄像头：照它的大小给，只热着的没有画面，不要了就收掉", () -> {
                doit(at, "{\"do\":\"scene\",\"id\":\"park\"}");
                T.await("停好了", 9000, () -> Boolean.TRUE.equals(s.app().truth.parked(s.app().pf.up())));
                eq("true", String.valueOf(Json.parseObj(post(at + "/call", "{\"act\":\"camSet\",\"set\":{\"ring\":true}}")).get("ok")));
                T.await("打开环视", 9000, () -> Json.bool(Json.obj(cams(at).get("ring")), "on", false));
                String one = "/cam/slot?where=slot%3Acluster%2F", me = "127.0.0.1:" + port;
                doit(at, "{\"do\":\"cam\",\"out\":\"cluster\",\"list\":[{\"slot\":\"a\",\"seat\":\"left\",\"w\":480,\"h\":270},{\"slot\":\"b\",\"seat\":\"rear\",\"w\":0,\"h\":0}]}");
                T.await("有画面", 15000, () -> code(port, one + "a", null, me) == 200);
                var img = javax.imageio.ImageIO.read(open(at + one + "a").getInputStream());
                eq("480x270", img.getWidth() + "x" + img.getHeight());
                eq("", s.platform().eyes.said.get("slot:cluster/a"));
                eq(404, code(port, one + "b", null, me));
                doit(at, "{\"do\":\"cam\",\"out\":\"cluster\",\"list\":[]}");
                eq(404, code(port, one + "a", null, me));
                eq(0, s.platform().eyes.panes().size());
                post(at + "/call", "{\"act\":\"camSet\",\"set\":{\"ring\":false}}");
            });
            g.test("应用崩溃：画面留着最后一帧，自己重启", () -> {
                doit(at, "{\"do\":\"crash\"}");
                yes(!s.running(), "没停");
                eq(503, tryPost(at + "/call", "{\"act\":\"state\"}"));
                T.await("自己起来", 8000, s::running);
                yes(Json.parseObj(post(at + "/call", "{\"act\":\"state\"}")).containsKey("version"), "起来后不回话");
            });
            s.quit();
            q.close();
        });
    }

    // ------------------------------------------------------------ 小工具

    /** 现在的车速是谁给的 */
    private static String from(Sim s) {
        com.cockpitlab.core.sig.SignalStore.Val v = s.app().truth.get(Sig.SPEED, s.app().pf.up());
        return v == null ? "" : v.src;
    }

    static Map<String, Object> ask(PageApi api, String act, Object... kv) throws Exception {
        Map<String, Object> m = Json.map(kv);
        m.put("act", act);
        return Json.parseObj(api.call(Json.write(m)));
    }

    private static String b64(byte[] b, int from, int to) { return Base64.getEncoder().encodeToString(java.util.Arrays.copyOfRange(b, from, to)); }

    /** 最小的车型文件 */
    static byte[] car(String name, String id, int pad) throws IOException {
        byte[] j = Json.write(Json.map("mesh", List.of(Json.map("part", "body", "mat", "paint")), "template", Json.map("id", id, "name", name))).getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write("CAR2".getBytes(StandardCharsets.US_ASCII));
        for (int i = 0; i < 4; i++) o.write(j.length >> i * 8);
        o.write(j);
        byte[] r = new byte[pad];
        new Random(1).nextBytes(r);
        o.write(r);
        return o.toByteArray();
    }

    /** 假的采集：每二十毫秒一行，车速一直是 33.5 */
    private static void cap(File dir, String name, int lines) throws IOException {
        File d = new File(dir, name);
        yes(d.mkdirs(), "建不了 " + d);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < lines; i++) b.append("Q ").append(i * 20).append(' ').append(pro("65537,0 33.500000")).append('\n');
        Files.writeString(new File(d, "timeline.txt").toPath(), b);
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) URI.create(url).toURL().openConnection(java.net.Proxy.NO_PROXY);
        h.setConnectTimeout(3000);
        h.setReadTimeout(15000);
        return h;
    }

    /** 自己写请求：地址原样送出去，还能冒充别的网站 */
    private static int code(int port, String path, String origin, String host) throws IOException {
        try (java.net.Socket k = new java.net.Socket("127.0.0.1", port)) {
            k.setSoTimeout(5000);
            k.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\n" + (origin == null ? "" : "Origin: " + origin + "\r\n") + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            String l = new BufferedReader(new InputStreamReader(k.getInputStream(), StandardCharsets.UTF_8)).readLine();
            return l == null ? 0 : Integer.parseInt(l.split(" ")[1]);
        }
    }

    private static HttpURLConnection send(String url, String body) throws IOException {
        HttpURLConnection h = open(url);
        h.setDoOutput(true);
        h.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        return h;
    }

    private static int tryPost(String url, String body) throws IOException {
        HttpURLConnection h = send(url, body);
        try { return h.getResponseCode(); } finally { h.disconnect(); }
    }

    private static String post(String url, String body) throws IOException { return new String(send(url, body).getInputStream().readAllBytes(), StandardCharsets.UTF_8); }

    private static void doit(String at, String body) throws Exception { eq(true, Json.parseObj(post(at + "/sim/do", body)).get("ok")); }

    private static Map<String, Object> cams(String at) throws IOException { return Json.obj(Json.parseObj(post(at + "/call", "{\"act\":\"state\"}")).get("cams")); }

    /** 页面收到的某个数，没有返回 NaN */
    private static double num(Map<String, Object> v, String k) { return v.get(k) instanceof List<?> l && l.get(0) instanceof Number n ? n.doubleValue() : Double.NaN; }

    /** 像页面一样接着 /live，把变化攒起来，直到条件成立 */
    private static Map<String, Object> until(String at, String what, long ms, java.util.function.Predicate<Map<String, Object>> ok) throws Exception {
        HttpURLConnection h = open(at + "/live?after=0");
        long end = System.nanoTime() + ms * 1000000 * SLOW;
        Map<String, Object> all = new TreeMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
            for (String l; System.nanoTime() < end && (l = r.readLine()) != null; ) {
                if (!l.startsWith("data: ")) continue;
                Map<String, Object> m = Json.parseObj(l.substring(6));
                if (m.containsKey("clear")) all.clear();
                all.putAll(Json.obj(m.get("v")));
                if (ok.test(all)) return all;
            }
        } finally { h.disconnect(); }
        throw new AssertionError("等了 " + ms + " 毫秒还没有：" + what + "，收到 " + all);
    }
}
