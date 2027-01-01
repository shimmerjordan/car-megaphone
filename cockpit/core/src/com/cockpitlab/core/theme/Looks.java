package com.cockpitlab.core.theme;

import com.cockpitlab.core.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 网页画面有哪些主题和模板。名字和 web/js/center.js、web/js/templates.js 里的一样，测试会核对。 */
public final class Looks {
    private static final String[] CLUSTER = {"titan", "出击", "rouge", "红夜", "rider", "夜骑", "coast", "海岸", "suit", "机甲舱", "grim", "黑堂", "kart", "卡丁", "block", "方块", "photo", "自选背景",
            "offroad", "越野", "race", "赛道", "cat", "萌猫", "jade", "国风"};
    /** 删掉的主题换成最像的那套：前五套是 0.6 删的，stock 是 0.7 删的 */
    private static final String[] GONE = {"mecha", "suit", "neon", "coast", "gt", "race", "retro", "offroad", "swiss", "offroad", "stock", "offroad"};
    private static final String[] BOARD = {"", "只用主题", "video", "中间放视频", "navi", "导航", "music", "音乐歌词", "cams", "两侧影像", "trail", "越野数据", "scene", "大表盘", "cinema", "全屏视频", "bare", "只留车速", "own", "自己拼的"};
    private static final String[] HUD = {"clean", "清晰", "mini", "极简", "navi", "导航", "map", "地图", "lyric", "歌词", "trail", "越野", "race", "赛道", "mecha", "机甲", "cat", "萌猫", "jade", "国风", "own", "自己拼的"};
    /** 摆了地图画面的模板：投着它们的时候，离开应用不能收画面 */
    private static final String CLUSTER_MAP = "navi", HUD_MAP = "map";
    private static final String[] METER = {"auto", "自动", "output", "能量输出 %", "power", "电功率 kW", "rpm", "转速"};
    private static final String[] NAV = {"off", "不显示", "turn", "转向提示", "map", "地图画面"};

    private static final String[] PHOTO_SRC = {"one", "一张图片", "list", "图片视频轮播"};
    private static final String[] PHOTO_SKIN = {"dial", "圆表", "armor", "机甲框", "ring", "红圈表", "arc", "大弧表"};

    private static final String[] PAINT = {"", "跟车型", "#f1f2f3", "白", "#17191b", "黑", "#8b9197", "灰", "#4a5a48", "军绿", "#b9a27a", "沙", "#2c4a6e", "蓝", "#8e1f1c", "红", "#d9731f", "橙", "#e8b7c4", "粉"};
    private static final String[] SKINS = {"", "原色 / 自选图", "ridge", "山脊等高线", "rally", "落日拉力", "dune", "荒漠迷彩", "aurora", "极光"};
    /** 改了名或删掉的主题现在叫什么；没变就返回 null */
    public static String renamed(Object id) {
        for (int i = 0; i < GONE.length; i += 2) if (GONE[i].equals(id)) return GONE[i + 1];
        return null;
    }

    public static boolean mapped(boolean hud, Object template) { return (hud ? HUD_MAP : CLUSTER_MAP).equals(template); }

    public static boolean isSkin(Object id) {
        for (int i = 0; i < SKINS.length; i += 2) if (SKINS[i].equals(id)) return true;
        return false;
    }
    private static final String[] WRAP = {"full", "整车", "tile", "平铺", "door", "车门", "hood", "机盖"};

    private Looks() { }

    /** 键和画面设置里的一样：theme 仪表主题，cluster、hud 自绘模板，photoSrc、photoSkin 自选背景用什么和表的样式，clusterNav 主题里的导航怎么显示，paint 车身颜色，wrapHow 车衣怎么贴 */
    public static Map<String, Object> all() {
        return Json.map("theme", list(CLUSTER), "photoSrc", list(PHOTO_SRC), "photoSkin", list(PHOTO_SKIN), "cluster", list(BOARD), "hud", list(HUD), "clusterNav", list(NAV),
                "meter", list(METER), "paint", list(PAINT), "wrapSkin", list(SKINS), "wrapHow", list(WRAP));
    }

    private static List<Object> list(String[] a) {
        List<Object> l = new ArrayList<Object>();
        for (int i = 0; i < a.length; i += 2) l.add(Json.map("id", a[i], "name", a[i + 1]));
        return l;
    }
}
