package com.cockpitlab.sim;

import com.cockpitlab.core.gfx.Gfx;
import com.cockpitlab.core.sig.Sig;

import java.awt.image.BufferedImage;
import java.util.Locale;

/** 原车画面的示意图。位置是示意，不是坦克400 的真实排版，用来看有没有挡住指示灯。 */
final class Factory {
    private static final int DIM = 0xFF4A5560, INK = 0xFFAEB8C2;

    static BufferedImage draw(String role, Sim sim, int w, int h) {
        return SimPlatform.paint(w, h, true, (g, cw, ch) -> {
            if (role.equals("hud")) hud(g, sim, cw / 480f);
            else cluster(g, sim, cw / 1920f);
        });
    }

    private static double num(Sim s, Sig k) { return s.get(k) instanceof Number n ? n.doubleValue() : 0; }

    private static void cluster(Gfx g, Sim s, float k) {
        g.scale(k);
        g.rect(0, 0, 1920, 720, 0, 0xFF0B0F13);
        for (int i = 0; i < 2; i++) {
            float cx = i == 0 ? 430 : 1490;
            g.arc(cx, 360, 210, 135, 270, 10, 0xFF26303A, false);
            double f = i == 0 ? num(s, Sig.SPEED) / 220 : Math.max(0, num(s, Sig.POWER) / 300);
            g.arc(cx, 360, 210, 135, (float) (270 * Math.min(1, f)), 10, 0xFF3F7FB8, false);
            g.text(i == 0 ? String.valueOf(Math.round(num(s, Sig.SPEED))) : String.valueOf(Math.round(num(s, Sig.POWER))), cx, 395, 100, Gfx.DIGIT, 1, INK);
            g.text(i == 0 ? "km/h" : "kW", cx, 450, 30, Gfx.REGULAR, 1, DIM);
        }
        g.text("原车仪表（示意）", 960, 370, 40, Gfx.BOLD, 1, DIM);
        String gear = String.valueOf(s.get(Sig.GEAR));
        g.text(gear, 960, 78, 60, Gfx.DIGIT, 1, INK);
        boolean blink = System.currentTimeMillis() / 400 % 2 == 0;
        int turn = (int) num(s, Sig.TURN);
        arrow(g, 700, 56, -1, (turn & 2) != 0 && blink);
        arrow(g, 1220, 56, 1, (turn & 1) != 0 && blink);
        String[] n = {"安全带", "发动机", "胎压", "ABS", "车身", "电池", "车门", "远光"};
        int[] c = {0xFFE5483C, 0xFFE8A03A, 0xFFE8A03A, 0xFFE8A03A, 0xFFE8A03A, 0xFFE5483C, 0xFFE5483C, 0xFF3F7FF0};
        for (int i = 0; i < n.length; i++) {
            float x = 330 + i * 180;
            g.circle(x, 640, 17, c[i]);
            g.text(n[i], x + 28, 650, 28, Gfx.REGULAR, 0, INK);
        }
    }

    private static void arrow(Gfx g, float x, float y, int d, boolean on) {
        int c = on ? 0xFF3BD16F : 0xFF1E2B26;
        g.poly(new float[]{x + d * 40, y, x, y - 32, x, y + 32}, c);
        g.rect(d > 0 ? x - 34 : x, y - 13, 34, 26, 0, c);
    }

    private static void hud(Gfx g, Sim s, float k) {
        g.scale(k);
        g.rect(0, 0, 480, 240, 0, 0xFF06080A);
        g.text(String.format(Locale.ROOT, "%d", Math.round(num(s, Sig.SPEED))), 150, 140, 84, Gfx.DIGIT, 1, 0xFF8FA5B5);
        g.text("km/h", 150, 180, 22, Gfx.REGULAR, 1, DIM);
        g.text("原车 HUD（示意）", 340, 126, 22, Gfx.REGULAR, 1, DIM);
    }
}
