package com.cockpitlab.core.sig;

/** 能显示在屏幕上的全部信号。maxAge 是保质期：超过这个毫秒数没有新值，就当作没有数据。 */
public enum Sig {
    SPEED("speed", "车速", "km/h", 2000, 0, 400, 0),
    GEAR("gear", "挡位", "", 3000, 0, 0, 0),
    RPM("rpm", "转速", "rpm", 2000, 0, 9000, 0),
    POWER("power", "电功率", "kW", 2000, -300, 600, 0),
    OUTPUT("output", "能量输出", "%", 2000, -100, 100, 0),
    SOC("soc", "电量", "%", 15000, 0, 100, 0),
    FUEL("fuel", "油量", "%", 15000, 0, 100, 0),
    RANGE("range", "续航", "km", 15000, 0, 3000, 0),
    COOLANT("coolant", "水温", "°C", 15000, -40, 160, 0),
    OUT_TEMP("outTemp", "车外", "°C", 30000, -60, 80, 0),
    ODO("odo", "总里程", "km", 60000, 0, 2000000, 0),
    TURN("turn", "转向灯", "", 2000, 0, 3, 0),
    IGNITION("ignition", "电源挡", "", 10000, 0, 5, 0),
    PITCH("pitch", "俯仰", "°", 1500, -90, 90, 0),
    ROLL("roll", "侧倾", "°", 1500, -90, 90, 0),
    HEADING("heading", "航向", "°", 5000, 0, 360, 0),
    ALTITUDE("altitude", "海拔", "m", 10000, -500, 9000, 0),
    SATS("sats", "卫星", "颗", 10000, 0, 100, 0),
    NAV_ICON("navIcon", "转向", "", 150000, 0, 999, 0),
    NAV_DIST("navDist", "距转向", "m", 150000, 0, 5000000, 0),
    NAV_ROAD("navRoad", "下一条路", "", 150000, 0, 0, 0),
    NAV_CUR("navCur", "当前道路", "", 150000, 0, 0, 0),
    NAV_LEFT_M("navLeft", "剩余路程", "m", 150000, 0, 20000000, 0),
    NAV_LEFT_S("navTime", "剩余时间", "s", 150000, 0, 1000000, 0),
    LIMIT("limit", "限速", "km/h", 150000, 0, 200, 0),
    CAM_DIST("camDist", "测速", "m", 150000, 0, 100000, 0),
    TITLE("title", "歌名", "", 600000, 0, 0, 0),
    ARTIST("artist", "歌手", "", 600000, 0, 0, 0);

    public final String key;
    public final String label;
    public final String unit;
    public final long maxAge;
    public final double min;
    public final double max;
    public final int decimals;

    Sig(String key, String label, String unit, long maxAge, double min, double max, int decimals) {
        this.key = key;
        this.label = label;
        this.unit = unit;
        this.maxAge = maxAge;
        this.min = min;
        this.max = max;
        this.decimals = decimals;
    }

    /** 只有文字、没有数值的信号 */
    public boolean textual() {
        return this == GEAR || this == NAV_ROAD || this == NAV_CUR || this == TITLE || this == ARTIST;
    }

    public static Sig of(String key) {
        if (key == null) return null;
        for (Sig s : values()) if (s.key.equals(key)) return s;
        return null;
    }
}
