package com.cockpitlab.core.cap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 停车采集、核对数据时照着做的动作。每一步只变一样东西，这样日志里跟着变的就是它。
 * 全程 P 挡，或者踩住刹车；没有一步需要车动。
 */
public final class Steps {
    private Steps() { }

    public static final class Step {
        /** 分析时认它，改文案不改它 */
        public final String id;
        public final String group, text, hint;
        /** 大于 0 表示不用按，到时间自己往下走 */
        public final int auto;
        Step(String id, String group, String text, String hint, int auto) { this.id = id; this.group = group; this.text = text; this.hint = hint; this.auto = auto; }
    }

    private static final String FOOT = "刹车一直踩住，前后不要站人";
    private static final String MODE = "切完等两秒再按。车不让切就跳过";

    private static final String[][] ALL = {
            {"still.a", "静止", "先别动任何东西", "P 挡，手刹拉好，门关好，安全带系上", "8"},

            {"brake.on", "刹车和挡位", "踩住刹车，别松", FOOT},
            {"gear.r", "刹车和挡位", "踩着刹车，挂 R", FOOT},
            {"gear.n", "刹车和挡位", "踩着刹车，挂 N", FOOT},
            {"gear.d", "刹车和挡位", "踩着刹车，挂 D", FOOT},
            {"gear.p", "刹车和挡位", "踩着刹车，挂回 P", FOOT},
            {"brake.off", "刹车和挡位", "确认是 P 挡，松开刹车", "手刹也要拉着"},
            {"throttle", "刹车和挡位", "P 挡，轻点一下油门", "看仪表上的转速或功率有没有动"},

            {"belt.off", "安全带和车门", "解开主驾安全带", ""},
            {"belt.on", "安全带和车门", "系上主驾安全带", ""},
            {"door.open", "安全带和车门", "打开主驾车门", "先看一眼后面有没有车"},
            {"door.close", "安全带和车门", "关上主驾车门", ""},

            {"turn.left", "灯光", "打左转灯", "让它闪几下再按"},
            {"turn.right", "灯光", "打右转灯", "让它闪几下再按"},
            {"turn.off", "灯光", "关掉转向灯", ""},
            {"hazard.on", "灯光", "打开双闪", ""},
            {"hazard.off", "灯光", "关掉双闪", ""},
            {"lamp.low", "灯光", "打开近光灯", ""},
            {"lamp.high", "灯光", "打开远光灯", "前面没有人和车再开"},
            {"lamp.auto", "灯光", "灯光恢复成平时的样子", "一般是自动"},

            {"power.ev", "动力和驾驶模式", "切到纯电", MODE},
            {"power.hev", "动力和驾驶模式", "切到混动", MODE},
            {"power.smart", "动力和驾驶模式", "切到智慧，或者平时用的那个", MODE},
            {"drive.next", "动力和驾驶模式", "换一个驾驶模式", "比如标准换成运动"},
            {"drive.back", "动力和驾驶模式", "换回原来的驾驶模式", ""},

            {"hud.off", "HUD", "关掉 HUD", "在车机设置里。本来就关着的话跳过这一组"},
            {"hud.on", "HUD", "打开 HUD", ""},
            {"hud.height", "HUD", "把 HUD 调高一点，再调回来", ""},
            {"hud.light", "HUD", "把 HUD 调亮一点，再调回来", ""},

            {"cluster.page", "仪表", "用方向盘按键把仪表的每一页都翻一遍", "慢一点，每页停两秒"},
            {"cluster.theme", "仪表", "换一个仪表主题", "没有这个设置就跳过"},
            {"cluster.back", "仪表", "换回原来的仪表主题", ""},

            {"nav.on", "导航和音乐", "随便开始一个导航", "等仪表或 HUD 上出现箭头再按"},
            {"nav.off", "导航和音乐", "结束导航", ""},
            {"music.on", "导航和音乐", "放一首歌", ""},
            {"music.off", "导航和音乐", "暂停", ""},

            {"still.b", "静止", "好了，别动，等它录完", "", "5"},
    };

    private static final String NO = "没有就跳过", LAST = "换好等两秒再按。车不让换就跳过";

    /** 核对数据用的：每样东西开一次、关一次，总线上跟着变、又变回去的那几位就是它 */
    private static final String[][] EACH = {
            {"still.a", "静止", "先别动任何东西", "P 挡，手刹拉好，门窗都关好，灯是平时的样子", "10"},

            {"win.fl.open", "车窗", "主驾车窗开到底", "开到底再按"},
            {"win.fl.close", "车窗", "主驾车窗关严", ""},
            {"win.fr.open", "车窗", "副驾车窗开到底", ""},
            {"win.fr.close", "车窗", "副驾车窗关严", ""},
            {"win.rl.open", "车窗", "左后车窗开到底", ""},
            {"win.rl.close", "车窗", "左后车窗关严", ""},
            {"win.rr.open", "车窗", "右后车窗开到底", ""},
            {"win.rr.close", "车窗", "右后车窗关严", ""},

            {"shade.open", "天窗", "打开遮阳帘", "没有天窗，跳过这一组"},
            {"roof.tilt", "天窗", "天窗后面翘起来", NO},
            {"roof.open", "天窗", "天窗全打开", ""},
            {"roof.close", "天窗", "天窗关严", ""},
            {"shade.close", "天窗", "关上遮阳帘", ""},

            {"door.fl.open", "车门", "打开主驾车门", "先看一眼后面有没有车"},
            {"door.fl.close", "车门", "关上主驾车门", ""},
            {"door.fr.open", "车门", "打开副驾车门", "够不着就下车去开，手机带着"},
            {"door.fr.close", "车门", "关上副驾车门", ""},
            {"door.rl.open", "车门", "打开左后车门", ""},
            {"door.rl.close", "车门", "关上左后车门", ""},
            {"door.rr.open", "车门", "打开右后车门", ""},
            {"door.rr.close", "车门", "关上右后车门", ""},
            {"trunk.open", "车门", "打开尾门", ""},
            {"trunk.close", "车门", "关上尾门", ""},
            {"hood.open", "车门", "打开机盖", "松开、翘起一点就行，不用撑起来"},
            {"hood.close", "车门", "机盖扣严", ""},
            {"lock.on", "车门", "坐回车里关好门，按上锁键", "车门上的那个"},
            {"lock.off", "车门", "按解锁键", ""},

            {"belt.fl.off", "安全带", "解开主驾安全带", ""},
            {"belt.fl.on", "安全带", "系上主驾安全带", ""},
            {"belt.fr.on", "安全带", "扣上副驾安全带", "座位上没有人，只插上扣子就行"},
            {"belt.fr.off", "安全带", "松开副驾安全带", ""},

            {"steer.left", "方向盘和踏板", "方向盘往左打半圈，停住", "车不动时有点重，慢慢转"},
            {"steer.right", "方向盘和踏板", "往右打，过了中间再打半圈，停住", ""},
            {"steer.mid", "方向盘和踏板", "回正", ""},
            {"brake.on", "方向盘和踏板", "踩住刹车", ""},
            {"brake.off", "方向盘和踏板", "松开刹车", "确认是 P 挡，手刹拉着"},
            {"gas.full", "方向盘和踏板", "油门慢慢踩到底，停一秒，松开", "P 挡，手刹拉着。发动机会响，不想做就跳过"},

            {"lamp.pos", "灯光", "只开示廓灯", ""},
            {"lamp.low", "灯光", "打开近光灯", ""},
            {"lamp.high", "灯光", "打开远光灯", "前面没有人和车再开"},
            {"lamp.fog.front", "灯光", "打开前雾灯，等两秒，关掉", NO},
            {"lamp.fog.rear", "灯光", "打开后雾灯，等两秒，关掉", NO},
            {"lamp.auto", "灯光", "灯光恢复成平时的样子", "一般是自动"},
            {"turn.left", "灯光", "打左转灯", "让它闪几下再按"},
            {"turn.right", "灯光", "打右转灯", "让它闪几下再按"},
            {"turn.off", "灯光", "关掉转向灯", ""},

            {"ac.on", "空调", "打开空调，风量调到 1", ""},
            {"ac.fan", "空调", "风量调到 5", ""},
            {"ac.cold", "空调", "主驾温度调到最低", ""},
            {"ac.hot", "空调", "主驾温度调到最高", ""},
            {"ac.auto", "空调", "按“自动”", ""},
            {"ac.loop", "空调", "换成内循环，等两秒，换回来", ""},
            {"ac.glass", "空调", "打开前挡除雾，等两秒，关掉", ""},
            {"ac.rear.on", "空调", "打开后排空调", NO},
            {"ac.rear.off", "空调", "关掉后排空调", ""},
            {"ac.off", "空调", "关掉空调", ""},

            {"seat.high", "座椅和方向盘加热", "主驾座椅加热开到最大", NO},
            {"seat.low", "座椅和方向盘加热", "座椅加热调到最小", ""},
            {"seat.off", "座椅和方向盘加热", "关掉座椅加热", ""},
            {"vent.high", "座椅和方向盘加热", "主驾座椅通风开到最大", NO},
            {"vent.low", "座椅和方向盘加热", "座椅通风调到最小", ""},
            {"vent.off", "座椅和方向盘加热", "关掉座椅通风", ""},
            {"seat.right", "座椅和方向盘加热", "副驾座椅加热开到最大，等两秒，关掉", NO},
            {"wheel.on", "座椅和方向盘加热", "打开方向盘加热", NO},
            {"wheel.off", "座椅和方向盘加热", "关掉方向盘加热", ""},

            {"power.ev", "动力", "切到纯电", LAST},
            {"power.hev", "动力", "切到混动", LAST},
            {"power.smart", "动力", "切到智慧，或者平时用的那个", LAST},
            {"regen.low", "动力", "能量回收调到最弱", LAST},
            {"regen.mid", "动力", "能量回收调到中间", LAST},
            {"regen.high", "动力", "能量回收调到最强", LAST},
            {"regen.back", "动力", "能量回收换回原来的", ""},

            {"mode.4h", "驾驶模式", "换到标准四驱", LAST},
            {"mode.snow", "驾驶模式", "换到雪地", LAST},
            {"mode.mud", "驾驶模式", "换到泥地", LAST},
            {"mode.sand", "驾驶模式", "换到沙地", LAST},
            {"mode.std", "驾驶模式", "换回标准", LAST},
            {"esp.off", "驾驶模式", "关掉车身稳定（ESP）", "没有单独的开关就跳过"},
            {"esp.on", "驾驶模式", "打开车身稳定", ""},

            {"low.on", "低速四驱和差速锁", "踩住刹车挂 N，换到 4L", "平时不用，跳过这一组"},
            {"rear.on", "低速四驱和差速锁", "锁上后桥", ""},
            {"rear.off", "低速四驱和差速锁", "松开后桥", ""},
            {"front.on", "低速四驱和差速锁", "锁上前桥", "车上没有前桥锁就跳过"},
            {"front.off", "低速四驱和差速锁", "松开前桥", ""},
            {"crawl.on", "低速四驱和差速锁", "按一下蠕行开关", "刹车一直踩住，挡位还在 N。没有就跳过"},
            {"crawl.off", "低速四驱和差速锁", "再按一下，关掉蠕行", ""},
            {"low.off", "低速四驱和差速锁", "换回原来的四驱，挂回 P", "刹车踩住"},

            {"charge.plug", "充电", "插上充电枪", "旁边没有充电桩，跳过这一组"},
            {"charge.run", "充电", "等它开始充，过三分钟再按", ""},
            {"charge.stop", "充电", "停止充电", "在车上、桩上或者手机上停"},
            {"charge.out", "充电", "拔掉充电枪", ""},

            {"photo", "照片", "给仪表拍几张：水温、车外温度、胎压、油耗、续航", "用手机拍，录完和包一起发到群里。不想拍就跳过"},

            {"still.b", "静止", "好了，别动，等它录完", "", "8"},
    };

    private static final List<Step> PARK = list(ALL), CHECK = list(EACH);

    private static List<Step> list(String[][] l) {
        List<Step> a = new ArrayList<Step>();
        for (String[] s : l) a.add(new Step(s[0], s[1], s[2], s[3], s.length > 4 ? Integer.parseInt(s[4]) : 0));
        return Collections.unmodifiableList(a);
    }

    public static List<Step> park() { return PARK; }
    public static List<Step> check() { return CHECK; }
}
