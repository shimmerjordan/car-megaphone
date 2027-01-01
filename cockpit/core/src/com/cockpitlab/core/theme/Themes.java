package com.cockpitlab.core.theme;

import com.cockpitlab.core.sig.Sig;
import com.cockpitlab.core.theme.Theme.Layout;

import java.util.Arrays;
import java.util.List;

/** 内置主题。默认安全区是横向 6%–94%、纵向 14%–80%，内容都放在这个范围里，给原车指示灯留位置。 */
public final class Themes {
    private static final int INK = 0xFFF2EFE8;
    private static final int HUD_INK = 0xFFFFFFFF;
    private static final int DIM = 0xFF9AA3AB;
    private static final int AMBER = 0xFFFFA23A;
    private static final int HUD_AMBER = 0xFFFFD400;
    private static final int ICE = 0xFF8FD3E8;
    private static final int HUD_ICE = 0xFF00F0FF;
    private static final int MOSS = 0xFFA9C97A;
    private static final int HUD_MOSS = 0xFF7CFF4F;

    private Themes() { }

    public static List<Theme> builtin() {
        return Arrays.asList(rings(), plain(), trail());
    }

    /** HUD 在风挡光学叠加通道上：纯黑=不发光，因此底色保持纯黑、文字用满亮度纯色以减轻发暗与干扰 */
    private static Layout hud(int accent) {
        return new Layout(480, 240).bg(0xFF000000)
                .add(new Widget("speed", 18, 46, 236, 118).color(HUD_INK).align(0))
                .add(new Widget("nav", 268, 40, 196, 150).color(HUD_INK).accent(accent))
                .add(new Widget("limit", 180, 168, 64, 64).color(HUD_INK));
    }

    private static Layout center(int accent) {
        return new Layout(2736, 980).bg(0xFF0E1012)
                .add(new Widget("tilt", 80, 130, 1080, 480).color(INK).accent(accent))
                .add(new Widget("compass", 1260, 130, 900, 170).color(INK).accent(accent))
                .add(new Widget("speed", 1260, 350, 620, 260).color(INK).align(0))
                .add(new Widget("clock", 2260, 130, 400, 130).color(INK).align(2))
                .add(new Widget("nav", 1960, 370, 700, 240).color(INK).accent(accent))
                .add(new Widget("line", 80, 676, 2580, 2).color(0x30FFFFFF))
                .add(new Widget("value", 80, 730, 380, 170).sig(Sig.ALTITUDE).color(INK).accent(DIM))
                .add(new Widget("value", 500, 730, 340, 170).sig(Sig.OUT_TEMP).color(INK).accent(DIM))
                .add(new Widget("bar", 900, 750, 520, 130).sig(Sig.SOC).color(INK).accent(accent).range(0, 100, 20))
                .add(new Widget("bar", 1480, 750, 520, 130).sig(Sig.FUEL).color(INK).accent(accent).range(0, 100, 20))
                .add(new Widget("media", 2080, 740, 580, 150).color(INK).accent(accent));
    }

    private static Theme rings() {
        Theme t = new Theme("rings", "双环");
        t.builtin = true;
        t.layouts.put(Theme.CLUSTER, new Layout(1920, 720)
                .add(new Widget("gauge", 150, 112, 452, 452).sig(Sig.SPEED).color(INK).accent(AMBER).range(0, 220, 20))
                .add(new Widget("gauge", 1318, 112, 452, 452).sig(Sig.POWER).color(INK).accent(AMBER).range(-100, 300, 50))
                .add(new Widget("clock", 790, 112, 340, 56).color(DIM).align(1))
                .add(new Widget("nav", 690, 190, 540, 176).color(INK).accent(AMBER))
                .add(new Widget("gear", 780, 396, 360, 74).color(INK).accent(AMBER))
                .add(new Widget("bar", 650, 492, 290, 74).sig(Sig.SOC).color(INK).accent(AMBER).range(0, 100, 20))
                .add(new Widget("bar", 980, 492, 290, 74).sig(Sig.FUEL).color(INK).accent(AMBER).range(0, 100, 20)));
        t.layouts.put(Theme.HUD, hud(HUD_AMBER));
        t.layouts.put(Theme.CENTER, center(AMBER));
        return t;
    }

    private static Theme plain() {
        Theme t = new Theme("plain", "极简大字");
        t.builtin = true;
        t.layouts.put(Theme.CLUSTER, new Layout(1920, 720)
                .add(new Widget("speed", 150, 150, 700, 330).color(INK).align(0))
                .add(new Widget("bar", 150, 504, 660, 56).sig(Sig.SPEED).color(INK).accent(ICE).range(0, 180, 20).unit(false))
                .add(new Widget("gear", 900, 130, 360, 78).color(INK).accent(ICE))
                .add(new Widget("value", 900, 224, 360, 120).sig(Sig.RANGE).color(INK).accent(DIM))
                .add(new Widget("bar", 900, 370, 360, 78).sig(Sig.SOC).color(INK).accent(ICE).range(0, 100, 20))
                .add(new Widget("bar", 900, 474, 360, 78).sig(Sig.FUEL).color(INK).accent(AMBER).range(0, 100, 20))
                .add(new Widget("clock", 1330, 130, 440, 78).color(INK).align(2))
                .add(new Widget("nav", 1330, 240, 440, 150).color(INK).accent(ICE))
                .add(new Widget("media", 1330, 430, 440, 112).color(INK).accent(ICE)));
        t.layouts.put(Theme.HUD, hud(HUD_ICE));
        t.layouts.put(Theme.CENTER, center(ICE));
        return t;
    }

    private static Theme trail() {
        Theme t = new Theme("trail", "越野姿态");
        t.builtin = true;
        t.layouts.put(Theme.CLUSTER, new Layout(1920, 720)
                .add(new Widget("tilt", 140, 116, 860, 400).color(INK).accent(MOSS))
                .add(new Widget("compass", 1060, 122, 710, 132).color(INK).accent(MOSS))
                .add(new Widget("speed", 1060, 280, 380, 170).color(INK).align(0))
                .add(new Widget("gear", 1470, 280, 300, 74).color(INK).accent(MOSS))
                .add(new Widget("value", 1470, 366, 300, 100).sig(Sig.ALTITUDE).color(INK).accent(DIM))
                .add(new Widget("bar", 1060, 486, 340, 76).sig(Sig.SOC).color(INK).accent(MOSS).range(0, 100, 20))
                .add(new Widget("bar", 1430, 486, 340, 76).sig(Sig.FUEL).color(INK).accent(AMBER).range(0, 100, 20)));
        t.layouts.put(Theme.HUD, hud(HUD_MOSS));
        t.layouts.put(Theme.CENTER, center(MOSS));
        return t;
    }
}
