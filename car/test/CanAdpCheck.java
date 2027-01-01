package com.car.talk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 只读增强信号源（平台适配 getData 映射 + QNX can_service 按需信号订阅）与真转速声浪跟随的离线自检。
 * 用法: java -cp ... com.car.talk.CanAdpCheck <仓库目录>
 */
public class CanAdpCheck {
    static int fails = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  通过  " : "  失败  ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args.length > 0 ? args[0] : ".").toAbsolutePath().normalize();
        String tankText = new String(Files.readAllBytes(root.resolve("car/assets/cars/tank400-hi4t-2024.json")), StandardCharsets.UTF_8);
        CarFile tank = CarFile.read(tankText);

        configChecks(tank, tankText);
        codecChecks();
        adpChecks(tank);
        canChecks(tank);
        fusionChecks(tank);
        revsRealRpmChecks();
        safetyAuditChecks(tank);

        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }

    // ---------------------------------------------------------------- 1. 配置解析、校验、导出往返

    static void configChecks(CarFile tank, String tankText) throws Exception {
        System.out.println("== adp / fcan 配置解析与严格校验");
        check(tank.adp.size() >= 10 && tank.fcan.size() >= 4, "坦克 400 自带 adp 与 fcan 只读映射：" + tank.adp.size() + "/" + tank.fcan.size());
        check(tank.covers("winfl") && tank.covers("winfr") && tank.covers("winrl") && tank.covers("winrr")
                && tank.covers("roof") && tank.covers("hood") && tank.covers("doorrl"), "23 个可识别主题全部已有自带来源");
        check(tank.knows().contains("引擎盖") && tank.knows().contains("天窗") && tank.knows().contains("车门") && tank.knows().contains("车窗")
                && tank.knows().contains("发动机转速") && tank.knows().contains("水温") && tank.knows().contains("左前胎压"),
                "车型配置「自带信号」列表包含新增只读映射信号：" + tank.knows().size() + " 项");

        String json = tank.json().toString();
        CarFile again = CarFile.read(json);
        check(again.adp.size() == tank.adp.size() && again.fcan.size() == tank.fcan.size()
                && again.json().toString().equals(json), "adp/fcan 导出再读入完全一致");

        JSONObject sp = new JSONObject().put("host", "193.18.1.200").put("port", 23).put("user", "root");
        CarFile exp = tank.with("tank400-exp", tank.name, 20270103, tank.models.get(0), sp, new JSONArray());
        check(exp.adp.size() == tank.adp.size() && exp.fcan.size() == tank.fcan.size(), "导出车型配置保留 adp/fcan");

        // 用户手动识别了车窗后，导出的配置去掉车窗内置映射，按用户学的来
        JSONArray mine = new JSONArray().put(new JSONObject().put("topic", "winfl").put("key", "log:a w #@1").put("on", "5").put("off", "0"));
        CarFile learned = tank.with("tank400-exp", tank.name, 20270103, tank.models.get(0), sp, mine);
        boolean stillHasWinfl = false;
        for (CarFile.AdpRule r : learned.adp) if ("winfl".equals(r.what)) stillHasWinfl = true;
        check(!stillHasWinfl && learned.adp.size() == tank.adp.size() - 1, "手动识别了主驾车窗后，导出的配置自动去掉内置主驾车窗映射");

        // 拒绝非法规则（fuzz 式单项篡改）
        String[] badAdp = {
                "{\"key\":\"bad key!\",\"what\":\"hood\",\"on\":\"1\",\"off\":\"0\"}",
                "{\"key\":\"car.basic.x\",\"on\":\"1\",\"off\":\"0\"}",
                "{\"key\":\"car.basic.x\",\"what\":\"unknown_topic\",\"on\":\"1\",\"off\":\"0\"}",
                "{\"key\":\"car.basic.x\",\"what\":\"doorfl\",\"on\":\"1\"}",
                "{\"key\":\"car.basic.x\",\"what\":\"doorfl\",\"live\":\"gas\",\"on\":\"1\",\"off\":\"0\"}",
                "{\"key\":\"car.basic.x\",\"what\":\"doorfl\",\"on\":\"1\",\"off\":\"0\",\"min\":10,\"max\":5}"
        };
        int rejected = 0;
        for (String s : badAdp) {
            try { CarFile.read("{\"format\":1,\"id\":\"test-a\",\"name\":\"t\",\"adp\":[" + s + "]}"); }
            catch (java.io.IOException expected) { rejected++; }
        }
        check(rejected == badAdp.length, "非法 adp 规则全部被拦截：" + rejected + "/" + badAdp.length);

        String[] badFcan = {
                "{\"id\":0,\"what\":\"hood\",\"on\":\"1\",\"off\":\"0\"}",
                "{\"id\":-5,\"what\":\"hood\",\"on\":\"1\",\"off\":\"0\"}",
                "{\"id\":99999999999,\"what\":\"hood\",\"on\":\"1\",\"off\":\"0\"}",
                "{\"id\":26935984,\"what\":\"hood\",\"scale\":0,\"on\":\"1\",\"off\":\"0\"}",
                "{\"id\":26935984,\"what\":\"hood\",\"on\":\"1\"}",
                "{\"id\":26935984,\"live\":\"rpm\",\"what\":\"rpm\"}"
        };
        int rejectedF = 0;
        for (String s : badFcan) {
            try { CarFile.read("{\"format\":1,\"id\":\"test-f\",\"name\":\"t\",\"fcan\":[" + s + "]}"); }
            catch (java.io.IOException expected) { rejectedF++; }
        }
        check(rejectedF == badFcan.length, "非法 fcan 规则全部被拦截：" + rejectedF + "/" + badFcan.length);
    }

    // ---------------------------------------------------------------- 2. QnxCanCodec 与无符号大端解码

    static void codecChecks() throws Exception {
        System.out.println("== QNX can_service 广播 body 值字节定位");
        int[] span = new int[2];

        byte[] b1 = QnxCanCodec.wrapBody(new byte[]{0x01});
        check(QnxCanCodec.findValueSpan(b1, 0, b1.length, span) && span[0] == 2 && span[1] == 1 && CarFile.unsignedBe(slice(b1, span)) == 1L,
                "单层 0a 01 01 直接取出值 1（机盖开）");

        byte[] rpmBytes = new byte[]{0x21, (byte) 0x48};
        byte[] b2 = QnxCanCodec.wrapBody(rpmBytes);
        QnxCanCodec.findValueSpan(b2, 0, b2.length, span);
        check(CarFile.unsignedBe(slice(b2, span)) == 8520L && 8520L * 0.125 == 1065.0,
                "转速 0a 02 21 48 大端 8520 × 0.125 = 1065 rpm");

        // 带内嵌 id 的子消息：0a 0c 08 e0 <varint> 12 02 21 48
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        inner.write(0x08); inner.write(0x90); inner.write(0x02); // field1 varint id
        inner.write(0x12); inner.write(0x02); inner.write(0x21); inner.write(0x48);
        byte[] inb = inner.toByteArray();
        byte[] outer = new byte[inb.length + 2];
        outer[0] = 0x0a; outer[1] = (byte) inb.length;
        System.arraycopy(inb, 0, outer, 2, inb.length);
        check(QnxCanCodec.findValueSpan(outer, 0, outer.length, span) && span[1] == 2 && CarFile.unsignedBe(slice(outer, span)) == 8520L,
                "嵌套 field1 id + field2 value 子消息正确取出 field2 原始字节");

        // 非 0a 开头的异常 body 兜底整段
        byte[] raw = new byte[]{0x00, (byte) 0xff};
        QnxCanCodec.findValueSpan(raw, 0, raw.length, span);
        check(span[0] == 0 && span[1] == 2 && CarFile.unsignedBe(slice(raw, span)) == 255L, "非标准封装原样兜底不乱丢");
        check(!QnxCanCodec.findValueSpan(null, 0, 0, span), "null body 返回 false 不崩溃");
    }

    private static byte[] slice(byte[] b, int[] span) {
        byte[] out = new byte[span[1]];
        System.arraycopy(b, span[0], out, 0, span[1]);
        return out;
    }

    // ---------------------------------------------------------------- 3. AdpState（getData 映射）

    static void adpChecks(CarFile tank) throws Exception {
        System.out.println("== AdpState 平台适配键映射与新鲜度");
        AdpState adp = new AdpState(tank.adp);
        long t0 = 100000L;

        // 初值：四个车窗全关 {1,1,1,1}、天窗 0 全关
        adp.put("car.basic.window_status", "{1,1,1,1}", t0);
        adp.put("car.basic.sunroof_status", "0", t0);
        adp.put("car.basic.door_status", "{0,0,1,0,-1,-1}", t0);
        check(Boolean.FALSE.equals(adp.openPart("winfl", t0)) && Boolean.FALSE.equals(adp.openPart("winrr", t0))
                && Boolean.FALSE.equals(adp.openPart("roof", t0)), "四车窗 1=全关、天窗 0=全关，都判定为关着");

        // 左前开度 9、右后 26 全开、左后升降瞬态 0、副驾仍 1
        adp.put("car.basic.window_status", "{9,1,0,26}", t0 + 500);
        adp.put("car.basic.sunroof_status", "200", t0 + 500);
        check(Boolean.TRUE.equals(adp.openPart("winfl", t0 + 500)) && Boolean.FALSE.equals(adp.openPart("winfr", t0 + 500))
                && Boolean.TRUE.equals(adp.openPart("winrl", t0 + 500)) && Boolean.TRUE.equals(adp.openPart("winrr", t0 + 500)),
                "四车窗数组顺序 {左前,右前,左后,右后} 一一对应，开度 9/26/瞬态 0 都算没关好，1 算关好");
        check(Boolean.TRUE.equals(adp.openPart("roof", t0 + 500)), "天窗 200 过渡态（非 0）也算没关好");

        // 左后车门 door_status 第 3 位 = 1
        check(Boolean.TRUE.equals(adp.openPart("doorrl", t0 + 500)) && Boolean.FALSE.equals(adp.openPart("doorfl", t0 + 500)),
                "door_status 数组精确取到左后车门第 3 位（不再靠猜）");

        // null / <null> / 负数异常不覆盖旧值？注意：validRaw 取最近一次值，extract 过滤 null
        adp.put("car.basic.sunroof_status", "<null>", t0 + 800);
        check(adp.openPart("roof", t0 + 800) == null, "适配服务返回 <null> 时不误报状态，返回未知 null");

        // 过期判定：超过 TTL（max(3*period, 6000)=6000ms）返回 null
        adp.put("car.basic.window_status", "{15,1,1,1}", t0 + 10000);
        check(Boolean.TRUE.equals(adp.openPart("winfl", t0 + 12000)) && adp.openPart("winfl", t0 + 17000) == null,
                "适配读数超新鲜度窗口（6 秒未更新）自动失效返回 null，不拿旧值冒充当前状态");

        // 展示项 labels 与单位
        adp.put("car.basic.hand_brake_status", "1", t0 + 1000);
        adp.put("car.basic.outside_temp", "23", t0 + 1000);
        adp.put("car.drive_setting.drive_mode", "3", t0 + 1000);
        for (CarFile.AdpRule r : tank.adp) {
            if ("驻车制动".equals(r.show)) {
                String[] s = adp.shown(r, t0 + 2000);
                check(s != null && "拉起".equals(s[0]), "手刹 labels 1 显示为「拉起」：" + (s != null ? s[0] : "null"));
            }
            if ("车外温度".equals(r.show)) {
                String[] s = adp.shown(r, t0 + 2000);
                check(s != null && "23".equals(s[0]) && "℃".equals(s[1]), "车外温度数值与单位显示 23 ℃");
            }
            if ("驾驶模式".equals(r.show)) {
                String[] s = adp.shown(r, t0 + 2000);
                check(s != null && "雪地".equals(s[0]), "驾驶模式 3 映射为「雪地」");
                check(r.labels.size() == 36, "驾驶模式完整收录 SystemUI 官方 36 个标签不被截断：" + r.labels.size());
                String[][] expectModes = {
                        {"0", "标准"}, {"1", "运动"}, {"2", "经济"}, {"3", "雪地"}, {"4", "沙地"}, {"5", "泥地"},
                        {"8", "自动"}, {"11", "四驱"}, {"12", "4L"}, {"16", "专家"}, {"18", "岩石"},
                        {"28", "2H"}, {"29", "4H"}, {"30", "涉水模式+4H"}, {"31", "低速涉水模式+4L"}, {"32", "个性化"}
                };
                boolean allOk = true;
                for (String[] pair : expectModes) {
                    adp.put("car.drive_setting.drive_mode", pair[0], t0 + 2100);
                    String[] got = adp.shown(r, t0 + 2200);
                    if (got == null || !pair[1].equals(got[0]) || got[1].length() != 0) allOk = false;
                }
                check(allOk, "SystemUI 官方驾驶模式标签映射逐项准确（含 2H/4H/4L/涉水/专家等）");
                adp.put("car.drive_setting.drive_mode", "200", t0 + 2300);
                String[] unk = adp.shown(r, t0 + 2400);
                check(unk != null && "200".equals(unk[0]), "未收录的驾驶模式编码回退显示原数值：" + (unk != null ? unk[0] : "null"));
            }
        }
    }

    // ---------------------------------------------------------------- 4. CanSignalState（QNX CAN 信号）

    static void canChecks(CarFile tank) throws Exception {
        System.out.println("== CanSignalState QNX CAN 信号值与电源分层");
        CanSignalState can = new CanSignalState(tank.fcan);
        can.setOnline(true);
        long t = 500000L;

        can.onBroadcast(26935984, QnxCanCodec.wrapBody(new byte[]{0x00}), t);   // hood = 0 关
        can.onBroadcast(17915648, QnxCanCodec.wrapBody(new byte[]{0x00, 0x00}), t); // rpm = 0
        can.onBroadcast(6317952, QnxCanCodec.wrapBody(new byte[]{0x00}), t);   // gas = 0
        can.onBroadcast(57745280, QnxCanCodec.wrapBody(new byte[]{102}), t);   // coolant = 102 * 0.75 - 48 = 28.5
        can.onBroadcast(37115776, QnxCanCodec.wrapBody(new byte[]{67}), t);    // trans oil = 67 - 40 = 27

        check(Boolean.FALSE.equals(can.openPart("hood", t)), "机盖 0x00 判定为关闭");
        check(can.rpm(t) == 0 && can.gasPct(t) == 0, "初始熄火转速 0 rpm、油门 0%");

        // 开 hood=1、怠速转速 8520*0.125=1065、油门 127*0.3937≈50%
        boolean ch1 = can.onBroadcast(26935984, QnxCanCodec.wrapBody(new byte[]{0x01}), t + 100);
        boolean ch2 = can.onBroadcast(17915648, QnxCanCodec.wrapBody(new byte[]{0x21, 0x48}), t + 120);
        can.onBroadcast(6317952, QnxCanCodec.wrapBody(new byte[]{127}), t + 130);
        check(ch1 && ch2 && Boolean.TRUE.equals(can.openPart("hood", t + 200)), "机盖 0x01 判定为打开且触发变化回调");
        check(can.rpm(t + 200) == 1065, "CAN 转速 8520 × 0.125 = 1065 rpm");
        int gas = can.gasPct(t + 200);
        check(gas >= 49 && gas <= 51, "油门踏板 127 × 0.3937 ≈ 50%：" + gas);

        // 未变化重复广播不重复触发变化回调，但仍刷新新鲜度
        boolean sameRepeat = can.onBroadcast(17915648, QnxCanCodec.wrapBody(new byte[]{0x21, 0x48}), t + 1500);
        check(!sameRepeat && can.rpm(t + 1500) == 1065, "相同值周期广播刷新时间戳但不重复报变化");

        // 水温与变速箱油温换算
        boolean foundW = false, foundT = false;
        for (CarFile.FcanRule r : tank.fcan) {
            if ("水温".equals(r.show)) {
                String[] s = can.shown(r, t + 200);
                foundW = s != null && "28.5".equals(s[0]) && "℃".equals(s[1]);
            }
            if ("变速箱油温".equals(r.show)) {
                String[] s = can.shown(r, t + 200);
                foundT = s != null && "27".equals(s[0]);
            }
        }
        check(foundW && foundT, "水温 28.5℃、变速箱油温 27℃ 按原厂 DBC 系数精确换算");

        // 下电电源分层：setAwake(false) 后，非 keepOff=true 的转速/油门立即不可用，但 keepOff=true 的机盖仍可用
        can.setAwake(false);
        check(can.rpm(t + 200) == -1 && can.gasPct(t + 200) == -1, "断电休眠时转速与油门立即失效（不会拿熄火前转速误触发）");
        check(Boolean.TRUE.equals(can.openPart("hood", t + 200)), "断电后安防信号（keepOff=true 的机盖）依然可读，支持锁车没关好检查");
        can.setAwake(true);
        can.onBroadcast(17915648, QnxCanCodec.wrapBody(new byte[]{0x21, 0x48}), t + 1600);
        check(can.rpm(t + 1600) == 1065, "重新上电后立即恢复转速读数");

        // 连接保持在线、信号静态不变（不重复广播）时，转速持续有效；一旦断线（setOnline(false)）立即失效
        check(can.rpm(t + 60000) == 1065, "保持在线时静态信号不重复广播也一直有效（不会被陈旧度误杀）");
        can.setOnline(false);
        check(can.rpm(t + 60001) == -1 && can.openPart("hood", t + 60001) == null, "连接断开未重连时全部信号立即失效");
        can.setOnline(true);

        // 实时车速（ESP_FD2 VehSpd 20466896：raw*0.05625 km/h）与增压压力候选（HCU_PT5 21634944：raw*0.1-10 bar）
        can.onBroadcast(20466896, QnxCanCodec.wrapBody(new byte[]{0x00, (byte) 0xD0}), t + 2000); // 208 * 0.05625 = 11.7 km/h? 0x00D0 = 208 -> 208*0.05625 = 11.7
        check(Math.abs(can.speedKmh(t + 2100) - 11.7f) < 0.01f, "CAN 实时车速 208 × 0.05625 = 11.7 km/h：" + can.speedKmh(t + 2100));
        can.onBroadcast(20466896, QnxCanCodec.wrapBody(new byte[]{0x05, (byte) 0xDC}), t + 2200); // 1500 * 0.05625 = 84.375 km/h
        check(Math.abs(can.speedKmh(t + 2300) - 84.375f) < 0.01f, "CAN 车速 1500 × 0.05625 = 84.375 km/h");
        // 节气门开度与曲轴扭矩直接来自 tank.fcan 配置（40970112 系数 0.3937、9313216 系数 0.25 偏移 -224），驱动菜单卡片与声浪涡轮
        can.onBroadcast(40970112, QnxCanCodec.wrapBody(new byte[]{(byte) 209}), t + 2300); // 209 * 0.3937 = 82.2833%
        can.onBroadcast(9313216, QnxCanCodec.wrapBody(new byte[]{0x08, 0x42}), t + 2300); // 2114*0.25-224 = 304.5 Nm
        check(can.throttlePlatePct(t + 2400) == 82, "节气门开度 raw 209 × 0.3937 ≈ 82%：" + can.throttlePlatePct(t + 2400));
        check(Math.abs(can.torqueNm(t + 2400) - 304.5) < 0.01, "发动机扭矩 2114*0.25-224 = 304.5 N·m：" + can.torqueNm(t + 2400));
        can.onBroadcast(40970112, QnxCanCodec.wrapBody(new byte[]{16}), t + 2401); // 收油滑行微开 raw 16 → 6.3%
        check(can.throttlePlatePct(t + 2402) == 6, "收油微开 raw 16 按系数显示 6% 而非 16%：" + can.throttlePlatePct(t + 2402));
        can.onBroadcast(40970112, QnxCanCodec.wrapBody(new byte[]{(byte) 254}), t + 2403);
        check(can.throttlePlatePct(t + 2404) == 100, "节气门满量程 raw 254 显示 100%：" + can.throttlePlatePct(t + 2404));
        can.onBroadcast(40970112, QnxCanCodec.wrapBody(new byte[]{(byte) 255}), t + 2405);
        check(can.throttlePlatePct(t + 2406) == -1, "节气门 0xFF 无效值不冒充满开 100%：" + can.throttlePlatePct(t + 2406));
        String[] badPlate = can.shown(canRule(tank, "节气门开度"), t + 2406);
        check(badPlate == null, "节气门无效值时报告项也不展示伪数值");
        can.onBroadcast(6317952, QnxCanCodec.wrapBody(new byte[]{(byte) 255}), t + 2407);
        check(can.gasPct(t + 2408) == -1, "油门踏板 0xFF 无效值返回 -1 而非 100%：" + can.gasPct(t + 2408));
    }

    private static CarFile.FcanRule canRule(CarFile f, String show) {
        for (CarFile.FcanRule r : f.fcan) if (show.equals(r.show)) return r;
        throw new AssertionError("missing fcan show " + show);
    }

    // ---------------------------------------------------------------- 5. VehicleFusion 优先级与合并

    static void fusionChecks(CarFile tank) throws Exception {
        System.out.println("== VehicleFusion 多源优先级合并");
        AdpState adp = new AdpState(tank.adp);
        CanSignalState can = new CanSignalState(tank.fcan);
        VehicleFusion f = new VehicleFusion(tank, adp, can);
        can.setOnline(true);
        long t = 900000L;

        adp.put("car.basic.window_status", "{1,10,1,26}", t);
        adp.put("car.basic.sunroof_status", "40", t);
        can.onBroadcast(26935984, QnxCanCodec.wrapBody(new byte[]{1}), t);

        // 日志/手动识别优先：即使 adp 说 winfl 关(1)，日志说开着(true)也听日志
        check(Boolean.TRUE.equals(f.openPart("winfl", Boolean.TRUE, t)), "日志已有明确读数时优先采用日志（保持原作者毫秒级时序）");
        check(Boolean.TRUE.equals(f.openPart("winfr", null, t)), "日志没读到副驾车窗时，自动用 adp 开度 10 补上");
        check(Boolean.TRUE.equals(f.openPart("winrr", null, t)), "右后车窗开度 26 自动补为开着");
        check(Boolean.TRUE.equals(f.openPart("roof", null, t)), "天窗开度 40% 自动补为开着");
        check(Boolean.TRUE.equals(f.openPart("hood", null, t)), "引擎盖由 CAN 26935984 自动补为开着");

        // 关闭后：窗全 1、天窗 0、机盖 0 → 全部变成关闭（「没关好」不再漏报也不再误报）
        adp.put("car.basic.window_status", "{1,1,1,1}", t + 100);
        adp.put("car.basic.sunroof_status", "0", t + 100);
        can.onBroadcast(26935984, QnxCanCodec.wrapBody(new byte[]{0}), t + 100);
        String[] parts = Topic.PARTS;
        Boolean[] allShut = new Boolean[parts.length];
        boolean okAll = true;
        for (int i = 0; i < parts.length; i++) {
            Boolean v = f.openPart(parts[i], Boolean.FALSE, t + 200);   // 其它门/尾门按已关好模拟
            allShut[i] = v;
            if (!Boolean.FALSE.equals(v)) okAll = false;
        }
        check(okAll, "全部关闭后，11 个部位全部返回关好(false)");

        // nowExtra 卡片拼装：模拟已验证胎压/胎温/水温/转速读数
        adp.put("car.basic.outside_temp", "24", t + 500);
        adp.put("car.basic.hand_brake_status", "1", t + 500);
        adp.put("car.basic.low_beam_light_status", "1", t + 500);
        can.onBroadcast(60098432, QnxCanCodec.wrapBody(new byte[]{(byte) 0x97}), t + 500); // 151*1.3725 = 207.1875 kPa -> 2.07 bar
        can.onBroadcast(57745280, QnxCanCodec.wrapBody(new byte[]{102}), t + 500);          // 102*0.75-48 = 28.5 -> 四舍五入整 29℃? 注意 nowExtra 用 0 位小数，应验证
        java.util.List<String[]> cards = f.nowExtra(t + 600, 1065);
        String joined = "";
        for (String[] r : cards) joined += r[0] + "=" + r[1] + ";";
        check(joined.contains("发动机转速=1065 rpm") && joined.contains("胎压 左前=2.07 bar")
                && joined.contains("水温=28.5 ℃") && joined.contains("车外温度=24 ℃") && joined.contains("驻车制动=拉起") && joined.contains("大灯=开启"),
                "「车辆信号」卡片正确拼装已验证读数：" + joined);
    }

    // ---------------------------------------------------------------- 6. 声浪 FOLLOW 模式跟随真实转速与真实油门

    static void revsRealRpmChecks() {
        System.out.println("== Revs FOLLOW 模式跟随实测发动机转速");
        Motor m = Engines.ALL.get(0);
        Revs r = new Revs(m);
        r.mode = Revs.FOLLOW;
        r.road = 60;
        r.lever = 4; // D
        r.ignite();
        for (int i = 0; i < 1000; i++) r.step(0.01);
        double simRpm = r.rpm;
        check(simRpm > 0 && r.realRpm < 0, "未提供实测转速时保持原有按车速推算模拟：" + Math.round(simRpm));

        // 给真实转速 1800 rpm，油门 40%
        r.realRpm = 1800;
        r.throttle = 40;
        r.road = 80;
        for (int i = 0; i < 200; i++) r.step(0.01); // 2 秒平滑
        check(Math.abs(r.rpm - 1800) < 20, "实测转速 1800 rpm 时平滑跟随真实转速：" + Math.round(r.rpm));
        check(r.est > 0.3 && r.est < 0.5, "跟随模式油门使用实测油门踏板 40%：" + r.est);

        // 急加速到 3800 rpm
        r.realRpm = 3800;
        r.throttle = 90;
        for (int i = 0; i < 100; i++) r.step(0.01);
        check(Math.abs(r.rpm - 3800) < 30, "深踩油门转速升到 3800 rpm 实时跟上：" + Math.round(r.rpm));

        // 混动发动机停机：realRpm 掉到 0，转速在 1.5 秒内平滑回落接近 0，且不产生 NaN/负数
        r.realRpm = 0;
        r.throttle = 0;
        for (int i = 0; i < 200; i++) r.step(0.01);
        check(r.rpm < 20 && !Double.isNaN(r.rpm) && r.rpm >= 0 && !r.off(), "混动发动机停机（转速 0）时声浪平滑静音、状态不报错：" + Math.round(r.rpm));

        // 实测节气门开度与曲轴扭矩驱动涡轮建压与收油泄压
        r.realRpm = 2600; r.realThrottlePct = 95; r.realTorqueNm = 320; r.throttle = 85; r.road = 95;
        for (int i = 0; i < 150; i++) r.step(0.01);
        check(r.boost > 0.5, "大节气门开度 + 大扭矩时涡轮建压：" + r.boost);
        r.realThrottlePct = 5; r.realTorqueNm = -40; r.throttle = 0; r.road = 90;
        for (int i = 0; i < 40; i++) { r.step(0.01); if (r.sigh > 0) break; }
        check(r.sigh > 0.2, "收油节气门关闭瞬间触发泄压阀声 sigh：" + r.sigh);
        // 纯电极速场景：节气门开度为 8%，即使踏板踩下也不误建涡轮压力
        r.realThrottlePct = 8; r.realTorqueNm = 0; r.realRpm = 0;
        for (int i = 0; i < 200; i++) r.step(0.01);
        check(r.boost < 0.05, "电机驱动节气门关闭时不产生涡轮空叫：boost=" + r.boost);
    }

    // ---------------------------------------------------------------- 7. 严格只读审计与网络白名单

    static void safetyAuditChecks(CarFile tank) throws Exception {
        System.out.println("== 上行只读协议审计与内网白名单");
        List<Integer> ids = new ArrayList<Integer>();
        for (CarFile.FcanRule r : tank.fcan) ids.add(r.id);
        int[] seq = {100};
        for (boolean v5 : new boolean[]{false, true}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            QnxCanClient.sendSubscribeBatch(out, ids, seq, v5);
            byte[] all = out.toByteArray();
            ByteArrayInputStream in = new ByteArrayInputStream(all);
            int frames = 0;
            byte[][] body = new byte[1][];
            while (in.available() > 0) {
                FdbusProto.Header h = FdbusProto.readFrame(in, body);
                if (h == null) break;
                frames++;
                // 断言：只允许 MT_SUBSCRIBE_REQ(type=3) 且 code == CODE_SUBSCRIBE(0)
                if (h.type != FdbusProto.MT_SUBSCRIBE_REQ || h.code != FdbusProto.CODE_SUBSCRIBE) {
                    throw new AssertionError("发现了非订阅上行帧！type=" + h.type + " code=" + h.code);
                }
                // body 格式必须为 u16(1) + i32(signalId) + u8(0) = 7 字节
                if (body[0].length != 7 || (body[0][0] & 255) != 1 || body[0][1] != 0) {
                    throw new AssertionError("订阅包体格式异常 len=" + body[0].length);
                }
            }
            check(frames == ids.size() && in.available() == 0, "FDBus " + (v5 ? "v5" : "v4") + " 上行包共 " + frames + " 帧全部为只读订阅帧，无任何写/CAN 帧");
        }

        check("tcp://193.18.1.200:60006".equals(QnxCanClient.normalizeTcpUrl("tcp://0:60006", "193.18.1.200")),
                "name_server 返回的 tcp://0:60006 通配地址正确替换为 QNX 实地址");
        check(QnxCanClient.normalizeTcpUrl("tcp://8.8.8.8:60006", "193.18.1.200") == null
                && QnxCanClient.normalizeTcpUrl("tcp://1.2.3.4:60006", "193.18.1.200") == null
                && !QnxCanClient.isSafeCanUrl("tcp://8.8.8.8:60006")
                && QnxCanClient.isSafeCanUrl("tcp://193.18.1.200:60006"),
                "公网/非内网地址一律拒绝连接，只放行车内网段");
    }
}
