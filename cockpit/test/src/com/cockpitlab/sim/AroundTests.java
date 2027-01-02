package com.cockpitlab.sim;

import com.cockpitlab.core.cam.AroundCore;
import com.cockpitlab.core.cam.Eyes;
import com.cockpitlab.core.cap.CamCmd;
import com.cockpitlab.core.cap.Qnx;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static com.cockpitlab.sim.T.*;

/** 环视：命令、拼包、开停、拉直，还有从假 QNX 一路走到手机。 */
final class AroundTests {
    private static final Qnx.Keep ON = () -> true;

    static void add() {
        T.SUITES.put("环视拼包", g -> AroundCore.packets((n, b) -> g.test(n, b::run)));
        T.SUITES.put("环视开停", g -> AroundCore.plan((n, b) -> g.test(n, b::run)));
        T.SUITES.put("环视原因", g -> AroundCore.clue((n, b) -> g.test(n, b::run)));
        T.SUITES.put("环视刚停", g -> AroundCore.rest((n, b) -> g.test(n, b::run), T::tmp));
        T.SUITES.put("环视拉直", g -> { AroundCore.lens((n, b) -> g.test(n, b::run)); straight(g); });
        T.SUITES.put("环视命令", AroundTests::commands);
    }

    // ------------------------------------------------------------ 命令

    private static void commands(T.Group g) {
        String cfg = "/tmp/ck_cam[4-7]\\.cfg", set = "echo [A-Za-z]+=(?:[\\w.]+|/tmp/ck_cam[4-7]\\.h264)", to = " >>?" + cfg;
        Pattern write = Pattern.compile(set + to + "(?:;" + set + " >>" + cfg + ")*"),
                start = Pattern.compile("camcorder -n VCAP_ENCODE -s 1 -c " + cfg + " > (?:/dev/null|/tmp/ck_cam[4-7]\\.log) 2>&1 &"),
                clean = Pattern.compile("rm -f " + cfg + " /tmp/ck_cam[4-7]\\.h264 /tmp/ck_cam[4-7]\\.log /tmp/ck_cam[4-7]\\.out");

        g.test("设置和同款车上跑通过的一字不差，只有文件名和一次录多久是自己的", () -> {
            eq("QcarcamInput=4\nOutputFrameWidth=1280\nOutputFrameHeight=960\nFrameWidth=1280\nFrameHeight=960\nFPS=30\nBitrate=2000000\nNumFrames=9000\nInputFormat=3\nOutFile=/tmp/ck_cam4.h264\n"
                    + "EnableNetworkSink=1\nEnableRTP=1\nRemoteIP=193.18.1.201\nDestPort=46001\nPayLoadType=RTP_H264\nIFrameRequestPeriod=15", CamCmd.expect(4, "193.18.1.201", 46001, CamCmd.SHORT));
            eq("camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam4.cfg > /tmp/ck_cam4.log 2>&1 &", CamCmd.start(4, true).toString());
            eq("camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam7.cfg > /dev/null 2>&1 &", CamCmd.start(7, false).toString());
        });

        g.test("只造得出这几种句子，每句终端都放得下", () -> {
            for (int cam = 4; cam <= 7; cam++) for (int frames : new int[]{CamCmd.LONG, CamCmd.SHORT}) {
                List<CamCmd> l = CamCmd.write(cam, "193.18.1.201", 46001 + cam, frames);
                for (CamCmd c : l) yes(write.matcher(c.toString()).matches() && c.toString().length() < 215, "写设置：" + c);
                yes(l.get(0).toString().indexOf(" >/tmp") > 0 && l.stream().skip(1).noneMatch(c -> c.toString().contains(" >/tmp")), "只有第一句能从头写");
                yes(start.matcher(CamCmd.start(cam, frames == CamCmd.LONG).toString()).matches(), "开始：" + CamCmd.start(cam, false));
                yes(clean.matcher(CamCmd.clean(cam).toString()).matches(), "删：" + CamCmd.clean(cam));
                eq("/tmp/ck_cam" + cam + ".cfg", CamCmd.config(cam));
            }
            eq("command -v camcorder", CamCmd.find().toString());
            eq(0, CamCmd.class.getConstructors().length);
        });

        g.test("路数、地址、端口、张数不对就造不出来", () -> {
            for (int cam : new int[]{3, 8, 0, -1, 44}) {
                fails(IllegalArgumentException.class, () -> CamCmd.start(cam, false));
                fails(IllegalArgumentException.class, () -> CamCmd.clean(cam));
                fails(IllegalArgumentException.class, () -> CamCmd.write(cam, "1.2.3.4", 46001, 100));
            }
            for (String ip : new String[]{"", "1.2.3", "1.2.3.4;reboot", "1.2.3.256", "a.b.c.d", "1.2.3.4 ", "$(x)", "1.2.3.4\nx", "::1"}) fails(IllegalArgumentException.class, () -> CamCmd.write(4, ip, 46001, 100));
            for (int port : new int[]{0, 23, 1023, 65536, -5}) fails(IllegalArgumentException.class, () -> CamCmd.write(4, "1.2.3.4", port, 100));
            for (int n : new int[]{0, 29, CamCmd.LONG + 1, 100000000}) fails(IllegalArgumentException.class, () -> CamCmd.write(4, "1.2.3.4", 46001, n));
        });

        g.test("只停得了自己开的：原厂的、别的应用的、名字像的都不行", () -> {
            String ours = " 5304096 camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam5.cfg ";
            eq(5, CamCmd.mine(ours));
            eq("kill 5304096", CamCmd.kill(ours).toString());
            eq("kill -2 5304096", CamCmd.ask(ours).toString());
            eq(5, CamCmd.mine(" 5304096 /bin/camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam5.cfg"));
            for (String s : new String[]{"  380992 vt_avm ", "  380992 camcorder ", " 5304096 camcorder -n VCAP_ENCODE -s 1 -c /tmp/fe_1.cfg ", " 5304096 camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam8.cfg ",
                    " 5304096 camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam5.cfg.bak ", " 5304096 grep camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam5.cfg", " 1 5304096 camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam5.cfg",
                    " 0 camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam5.cfg", " 1 camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam5.cfg", "-1 camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam5.cfg", ours + "; reboot", ""}) {
                eq(null, CamCmd.kill(s));
                eq(null, CamCmd.ask(s));
            }
            // 别人也在录的认得出来，只用来告诉用户
            eq(false, CamCmd.other(ours));
            for (String s : new String[]{" 5304096 camcorder -n VCAP_ENCODE -s 1 -c /tmp/fe_1.cfg ", "  380992 camcorder ", " 5304096 /bin/camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam8.cfg"}) eq(true, CamCmd.other(s));
            for (String s : new String[]{"  380992 vt_avm ", "   49185 ais_server -L0 ", " 5304096 grep camcorder ", "     pid Arguments", ""}) eq(false, CamCmd.other(s));
        });

        g.test("只读名单没有因为环视放宽", () -> {
            for (String s : new String[]{"camcorder", "camcorder -n VCAP_ENCODE -s 1 -c /tmp/ck_cam4.cfg", "kill 5304096", "kill -2 5304096", "kill -9 5304096", "rm -f /tmp/ck_cam4.cfg", "echo a >/tmp/ck_cam4.cfg", "trap '' 1", "command -v camcorder",
                    "cat /tmp/ck_cam4.cfg;reboot", "cat /tmp/ck_cam4.cfg >/tmp/x", "ls -l /tmp/*", "ls -l /tmp/ck_cam*;reboot", "ls -l /tmp/ck_cam* /etc", "ls -lR /tmp/ck_cam*", "cat /tmp/ck_cam*", "ls -l /tmp/ck_cam?"}) yes(Qnx.refuse(s) != null, "不该放行：" + s);
            for (String s : new String[]{"cat /tmp/ck_cam4.cfg", "cat /tmp/ck_cam4.log", "pidin ar", CamCmd.LIST}) eq(null, Qnx.refuse(s));
            // 能收 CamCmd 的只有这一个口子
            long doors = java.util.Arrays.stream(Qnx.class.getMethods()).filter(m -> java.util.Arrays.asList(m.getParameterTypes()).contains(CamCmd.class)).count();
            eq(1L, doors);
        });

        g.test("登录、写设置、开始：登录着就一直录；看日志的另占一个名额，互不耽误", () -> {
            try (FakeQnx f = new FakeQnx(0, false); java.net.DatagramSocket in = new java.net.DatagramSocket(0, java.net.InetAddress.getLoopbackAddress())) {
                f.cam.warm = 50;
                f.cam.file = true;
                in.setSoTimeout(3000);
                Qnx log = Qnx.open("127.0.0.1", f.port(), ON), q = Qnx.open("127.0.0.1", f.port(), "cam", ON);
                eq(2, f.logins());
                eq("127.0.0.1", q.local());
                eq(0, q.run(CamCmd.find(), 3000, ON).code);
                for (CamCmd c : CamCmd.write(6, q.local(), in.getLocalPort(), 300)) eq(0, q.run(c, 3000, ON).code);
                List<String> l = new ArrayList<>();
                q.run("cat " + CamCmd.config(6), 3000, 4096, l::add, ON);
                eq(CamCmd.expect(6, "127.0.0.1", in.getLocalPort(), 300), String.join("\n", l));
                eq(0, q.run(CamCmd.start(6, true), 3000, ON).code);
                java.net.DatagramPacket p = new java.net.DatagramPacket(new byte[2000], 2000);
                for (int i = 0; i < 100; i++) in.receive(p);
                eq(1, f.recording());
                l.clear();
                q.run(CamCmd.LIST, 3000, 4096, l::add, ON);
                eq(3, l.size());
                // 实车上好好录着的，一句话也不说
                eq("", f.file(CamCmd.log(6)).trim());
                // 假的按最坏的来：退出登录它就跟着停
                q.close();
                await("跟着停", 2000, () -> f.logins() == 1 && f.recording() == 0);
                log.close();
            }
        });

        g.test("0.6.0 的两种设置：画面文件不叫 .h264，录像程序不认，马上退出", () -> {
            try (FakeQnx f = new FakeQnx(0, false)) {
                Qnx q = Qnx.open("127.0.0.1", f.port(), "cam", ON);
                for (String old : new String[]{"/dev/null", "/tmp/ck_cam5.out"}) {
                    f.file("/tmp/ck_cam5.cfg", CamCmd.expect(5, "127.0.0.1", 46002, 9000).replace("/tmp/ck_cam5.h264", old) + "\n");
                    eq(0, q.run(CamCmd.start(5, true), 3000, ON).code);
                    eq(0, f.recording());
                    yes(f.file(CamCmd.log(5)).contains("unknown codec"), "没说原因：" + f.file(CamCmd.log(5)));
                }
                q.close();
            }
        });
    }

    // ------------------------------------------------------------ 拉直

    /** 平视和后视各朝哪边、低头几度、左右多宽、是不是反的。和核心里的各写各的，两边对得上才算对 */
    private static double[] view(int seat, boolean back) {
        double[] way = {0, 180, 270, 90};
        return back && seat > 1 ? new double[]{seat == 2 ? 210 : 150, 14, 66, 1} : back && seat == 1 ? new double[]{180, 14, 80, 1} : new double[]{way[seat], new double[]{10, 18, 24, 24}[seat], 100, 0};
    }

    /** 站在镜头那里，用一台没有变形的相机直接看世界，画面上 (u, v) 那一点朝哪个方向 */
    private static double[] ray(double[] v, double u, double w) {
        double x = (v[3] == 1 ? 1 - 2 * u : 2 * u - 1) * Math.tan(Math.toRadians(v[2] / 2)), y = (1 - 2 * w) * Math.tan(Math.toRadians(v[2] / 2)) * .75, a = Math.toRadians(v[0]), p = Math.toRadians(-v[1]);
        double fwd = Math.cos(p) - y * Math.sin(p), up = Math.sin(p) + y * Math.cos(p);
        return new double[]{fwd * Math.sin(a) + x * Math.cos(a), fwd * Math.cos(a) - x * Math.sin(a), up};
    }

    private static void straight(T.Group g) {
        g.test("格子够密：格子中间按比例取的位置，和真的算出来差不到一个半像素", () -> {
            double[] a = new double[2], b = new double[3];
            for (int seat = 0; seat < 4; seat++) for (boolean back : new boolean[]{false, true}) {
                float[] m = AroundCore.mesh(seat, back, Eyes.Look.PLAIN, 1, 32, 24);
                double[] v = view(seat, back);
                double worst = 0;
                int out = 0, all = 0;
                for (double y = .011; y < 1; y += .013) for (double x = .009; x < 1; x += .011) {
                    double[] d = ray(v, x, y);
                    double left = AroundCore.look(seat, d[0], d[1], d[2], a);
                    Scene.pick(m, 32, 24, x, y, b);
                    all++;
                    if (left < 14) { out++; continue; }
                    worst = Math.max(worst, Math.hypot((a[0] - b[0]) * 1280, (a[1] - b[1]) * 960));
                    if (left > 80) near(1, b[2], 1e-3);
                }
                yes(worst < 1.5, Scene.NAME[seat] + (back ? "后视" : "平视") + " 差了 " + worst + " 像素");
                yes(out < all * .02, Scene.NAME[seat] + (back ? "后视" : "平视") + " 有 " + out * 100 / all + "% 在镜头外面");
            }
        });

        g.test("把弯的画面拉直，和没有变形的相机直接拍的一样", () -> {
            int w = 320, h = 240;
            for (int seat = 0; seat < 4; seat++) {
                BufferedImage bent = new Scene.Film(seat, 1280, false).shot(9);
                for (boolean back : new boolean[]{false, true}) {
                    BufferedImage got = Scene.warp(bent, AroundCore.mesh(seat, back, Eyes.Look.PLAIN, 1, 32, 24), 32, 24, w, h);
                    double[] v = view(seat, back), at = com.cockpitlab.core.cam.Lens.CAR.place(seat);
                    int same = 0, all = 0;
                    for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
                        double[] d = ray(v, (i + .5) / w, (j + .5) / h);
                        if (AroundCore.look(seat, d[0], d[1], d[2], new double[2]) < 14) continue;
                        all++;
                        if (close(Scene.color(at[0] / 100, at[1] / 100, at[2] / 100, d, seat, 9 / 30.0), got.getRGB(i, j))) same++;
                    }
                    javax.imageio.ImageIO.write(got, "png", new java.io.File("out/snap/拉直-" + Scene.NAME[seat] + (back ? "-后视" : "-平视") + ".png"));
                    // 对不上的只能是物体的边
                    yes(same > all * .94, Scene.NAME[seat] + (back ? "后视" : "平视") + " 只有 " + same * 1000 / all / 10.0 + "% 一样");
                }
            }
        });

        g.test("后视和真的后视镜一样：左边的窗里车身在右，右边的窗里车身在左；后面的来车看得见", () -> {
            for (int seat = 2; seat < 4; seat++) {
                BufferedImage m = Scene.warp(new Scene.Film(seat, 640, false).shot(0), AroundCore.mesh(seat, true, Eyes.Look.PLAIN, 1, 32, 24), 32, 24, 200, 150);
                int body = 0, car = 0;
                for (int j = 75; j < 150; j++) for (int i = 0; i < 200; i++) {
                    int c = m.getRGB(i, j), r = c >> 16 & 255, b = c & 255, gr = c >> 8 & 255;
                    boolean inner = seat == 2 ? i > 150 : i < 50;
                    if (inner && r < 75 && gr < 78 && b < 85 && b > r) body++;
                }
                for (int j = 20; j < 110; j++) for (int i = 30; i < 170; i++) { int c = m.getRGB(i, j); if (seat == 2 ? (c >> 16 & 255) > 2 * (c >> 8 & 255) : (c & 255) > 1.7 * (c >> 8 & 255)) car++; }
                yes(body > 600, Scene.NAME[seat] + "：内侧没有车身 " + body);
                yes(car > 800, Scene.NAME[seat] + "：看不到旁边的车 " + car);
            }
        });

        g.test("拉直以后还能转、翻、放大、裁：取的是同一张里的那一块", () -> {
            double[] a = new double[3], b = new double[3];
            float[] all = AroundCore.mesh(0, false, Eyes.Look.PLAIN, 1, 32, 24);
            float[] flip = AroundCore.mesh(0, false, new Eyes.Look(0, true, 1, 0, 0), 1, 32, 24), zoom = AroundCore.mesh(0, false, new Eyes.Look(0, false, 2, 1, -1), 1, 32, 24), wide = AroundCore.mesh(0, false, Eyes.Look.PLAIN, 2, 32, 24);
            for (double y = .05; y < 1; y += .1) for (double x = .05; x < 1; x += .1) {
                Scene.pick(all, 32, 24, 1 - x, y, a);
                Scene.pick(flip, 32, 24, x, y, b);
                near(0, Math.hypot((a[0] - b[0]) * 1280, (a[1] - b[1]) * 960), 1.5);
                Scene.pick(all, 32, 24, .5 + x / 2, y / 2, a);
                Scene.pick(zoom, 32, 24, x, y, b);
                near(0, Math.hypot((a[0] - b[0]) * 1280, (a[1] - b[1]) * 960), 1.5);
                Scene.pick(all, 32, 24, x, .25 + y / 2, a);
                Scene.pick(wide, 32, 24, x, y, b);
                near(0, Math.hypot((a[0] - b[0]) * 1280, (a[1] - b[1]) * 960), 1.5);
            }
        });
    }

    private static boolean close(int a, int b) {
        for (int s = 0; s < 24; s += 8) if (Math.abs((a >> s & 255) - (b >> s & 255)) > 26) return false;
        return true;
    }
}
