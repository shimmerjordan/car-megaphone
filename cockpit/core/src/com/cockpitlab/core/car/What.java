package com.cockpitlab.core.car;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 车型配置里能写哪些信号。这里的名字就是文件里 what 的写法，也是页面上用的名字。
 * 上下限是常识，超过的一定是读错了。near 是同一样东西从两个地方读来，差多少以内算一样。
 */
public enum What {
    // 行驶
    speed("实际车速", "km/h", 0, 400, 4, Is.FAST), shown("仪表车速", "km/h", 0, 400, 4, Is.FAST | Is.NEW),
    lever("换挡杆", "P R N D M"), gearNo("第几挡", "", 0, 9, 0, 0), ignition("电源", "", 0, 5, 0, 0), ready("可以行驶"),
    steerAbs("方向盘角度", "°", 0, 1200, 8, Is.FAST), steerSide("方向盘往哪边", "", -1, 1, 0, 0),
    accel("前后加速度", "m/s²", -25, 25, 0.8, Is.FAST | Is.NEW), accelY("左右加速度", "m/s²", -25, 25, 0.8, Is.FAST | Is.NEW),
    mode("驾驶模式", "std 4h snow mud sand low eco sport all rock tow"), modeAsk("要换的驾驶模式", "std 4h snow mud sand low eco sport all rock tow"),
    four("四驱", "", 2, 4, 0, 0), fourLow("低速四驱"), lockF("前桥锁"), lockR("后桥锁"), crawl("蠕行"), tank("坦克转弯"), descent("陡坡缓降"),
    brake("刹车"), epb("手刹"), espOff("车身稳定关了"), acc("自适应巡航"), accSet("巡航车速", "km/h", 0, 250, 1, 0), tja("交通拥堵辅助"),
    bsdL("左盲区"), bsdR("右盲区"), rear("后方距离", "cm", 0, 254, 0, Is.NEW), sign("限速牌", "km/h", 5, 155, 0, 0),
    // 发动机和电
    rpm("转速", "rpm", 0, 8000, 150, Is.FAST | Is.NEW), pedal("油门踏板", "%", 0, 100, 4, Is.NEW), throttle("节气门", "%", 0, 100, 5, Is.NEW), torque("发动机扭矩", "N·m", -500, 1000, 20, Is.FAST | Is.NEW),
    eng("发动机", "", 0, 9, 0, 0), hyb("动力模式", "", 0, 9, 0, 0), output("能量输出", "%", -100, 100, 4, Is.NEW), volt("电池电压", "V", 150, 600, 5, 0), amp("电池电流", "A", -600, 1000, 15, 0),
    // flow：none 仪表上不画，ev 电池在驱动，charge 停着充电（插着枪，或者发动机带着充），idle 发动机空转，back 回收，engine 发动机在带车
    regen("能量回收", "", 0, 99, 0, 0), flow("能量流向", "none ev charge idle back engine"), evLamp("EV 灯"),
    // 油、电、里程
    fuel("油量", "%", 0, 100, 2, 0), soc("电量", "%", 0, 100, 2, 0), range("燃油续航", "km", 0, 3000, 5, 0), ev("纯电续航", "km", 0, 1000, 3, 0), kwh("电池里还有", "kWh", 0, 200, 1, 0), odo("总里程", "km", 0, 2000000, 1.1, 0),
    tripKm("本次里程", "km", 0, 6000, 0.5, 0), tripMin("本次用时", "分", 0, 60000, 2, 0), tripFuel("本次油耗", "L/100 km", 0, 50, 0.3, 0), tripV("本次均速", "km/h", 0, 250, 2, 0), fuelAvg("长期油耗", "L/100 km", 0, 50, 0.3, 0), speedAvg("长期均速", "km/h", 0, 200, 2, 0),
    fuelNow("现在油耗", "", 0, 99, 1, Is.NEW), fuelIdle("现在油耗按小时算"),
    acKwh("空调用电", "kWh", 0, 500, 0.05, 0), lowKwh("低压电器用电", "kWh", 0, 500, 0.05, 0), outKwh("对外放电", "kWh", 0, 500, 0.05, 0),
    volt12("小电瓶电压", "V", 6, 18, 0.5, 0),
    // 充电
    plug("慢充枪"), chgState("充电状态", "", 0, 254, 0, 0), chgPower("充电功率", "kW", 0, 500, 1, Is.NEW), chgAmp("充电电流", "A", 0, 1000, 5, Is.NEW), chgHour("充满还要（时）", "时", 0, 99, 0, Is.NEW), chgMin("充满还要（分）", "分", 0, 59, 1, Is.NEW),
    // 温度和压力
    coolant("水温", "°C", -45, 150, 3, 0), gearOil("变速箱油温", "°C", -39, 180, 3, 0), outTemp("车外温度", "°C", -39, 80, 3, 0), cabin("车内温度", "°C", -39, 90, 3, 0), baro("气压", "kPa", 40, 115, 2, 0),
    // 车轮：左前、右前、左后、右后
    w0("左前轮速", "km/h", 0, 400, 4, Is.FAST | Is.NEW), w1("右前轮速", "km/h", 0, 400, 4, Is.FAST | Is.NEW), w2("左后轮速", "km/h", 0, 400, 4, Is.FAST | Is.NEW), w3("右后轮速", "km/h", 0, 400, 4, Is.FAST | Is.NEW),
    tp0("左前胎压", "kPa", 50, 600, 8, 0), tp1("右前胎压", "kPa", 50, 600, 8, 0), tp2("左后胎压", "kPa", 50, 600, 8, 0), tp3("右后胎压", "kPa", 50, 600, 8, 0),
    tt0("左前胎温", "°C", -40, 150, 3, 0), tt1("右前胎温", "°C", -40, 150, 3, 0), tt2("左后胎温", "°C", -40, 150, 3, 0), tt3("右后胎温", "°C", -40, 150, 3, 0),
    // 车门和灯
    dFL("左前门"), dFR("右前门"), dRL("左后门"), dRR("右后门"), dT("尾门"), dH("机盖"), wFL("左前窗"), wFR("右前窗"), wRL("左后窗"), wRR("右后窗"), roof("天窗"), belt("主驾安全带没系"), lock("车锁"),
    lampL("左转向灯泡", Is.FAST | Is.NEW), lampR("右转向灯泡", Is.FAST | Is.NEW), pos("示廓灯"), low("近光"), high("远光"),
    // 空调和加热
    acOn("前排空调"), acFan("风量", "挡", 0, 15, 0, 0), acAuto("空调自动"), acComp("压缩机"), acSync("空调同步"), acRearOn("后排空调"), acRearFan("后排风量", "挡", 0, 15, 0, 0), acRearAuto("后排自动"),
    steerHeat("方向盘加热"), steerHeatReq("要开方向盘加热"),
    // 原厂的画面
    hudSw("HUD"), hudDrv("HUD 辅助驾驶"), hudNavi("HUD 导航"), hudFw("HUD 只有车速和限速"), avmOn("360 影像"), avmView("360 视角", "front rear left right"),
    // 车上自带的高德。mapEta 是一天里的第几分钟，没在导航时写的是现在几点
    mapOn("自带的高德在导航"), mapEta("自带的高德几点到", "", 0, 1439, 1, Is.NEW);

    /** FAST 一直在变，主的一停就换备用的；NEW 只认新写下的，旧日志里的不是现在的样子 */
    interface Is { int FAST = 1, NEW = 2; }

    /** 给人看的名字和单位 */
    public final String name, unit;
    public final double min, max, near;
    public final boolean fast, fresh;
    /** 只能是这几个词。不是文字的没有 */
    public final List<String> words;

    What(String name, String unit, double min, double max, double near, int is, String... words) {
        this.name = name;
        this.unit = unit;
        this.min = min;
        this.max = max;
        this.near = near;
        fast = (is & Is.FAST) != 0;
        fresh = (is & Is.NEW) != 0;
        this.words = words.length == 0 ? null : Arrays.asList(words);
    }

    What(String name, String words) { this(name, "", 0, 0, 0, 0, words.split(" ")); }

    /** 只有是和不是 */
    What(String name) { this(name, 0); }
    What(String name, int is) { this(name, "", 0, 1, 0, is); }

    private static final Map<String, What> ALL = new HashMap<String, What>();
    static { for (What w : values()) ALL.put(w.name(), w); }

    /** 不认识返回 null */
    public static What of(String key) { return ALL.get(key); }

    /** 只有是和不是，1 和 0 */
    public boolean yes() { return words == null && min == 0 && max == 1; }

    /** 两处读来的算不算一样 */
    public boolean same(double a, double b) { return Math.abs(a - b) <= near + Math.min(10 * near, Math.max(Math.abs(a), Math.abs(b)) * 0.03); }
}
