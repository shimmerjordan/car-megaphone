package com.cockpitlab.core.gfx;

/**
 * 转向箭头。编号采用高德导航的转向类型：2 左转、3 右转、4 左前、5 右前、6 左后、7 右后、8 左掉头、9 直行、
 * 10 途经点、11 进环岛、12 出环岛、13 服务区、14 收费站、15 目的地、16 隧道、19 右掉头。
 * 不认识的编号画成一个圆点，不猜方向。
 */
public final class Arrow {
    private Arrow() { }

    public static String name(int code) {
        switch (code) {
            case 1: return "沿路行驶";
            case 2: return "左转";
            case 3: return "右转";
            case 4: return "左前方";
            case 5: return "右前方";
            case 6: return "左后方";
            case 7: return "右后方";
            case 8: return "左掉头";
            case 9: return "直行";
            case 10: return "途经点";
            case 11: return "进入环岛";
            case 12: return "驶出环岛";
            case 13: return "服务区";
            case 14: return "收费站";
            case 15: return "目的地";
            case 16: return "隧道";
            case 19: return "右掉头";
            default: return "未知编号 " + code;
        }
    }

    public static void draw(Gfx g, int code, float cx, float cy, float size, int color) {
        float u = size / 2, sw = size * 0.13f;
        switch (code) {
            case 2: turn(g, cx, cy, u, sw, -90, color); break;
            case 3: turn(g, cx, cy, u, sw, 90, color); break;
            case 4: turn(g, cx, cy, u, sw, -45, color); break;
            case 5: turn(g, cx, cy, u, sw, 45, color); break;
            case 6: turn(g, cx, cy, u, sw, -135, color); break;
            case 7: turn(g, cx, cy, u, sw, 135, color); break;
            case 8: uturn(g, cx, cy, u, sw, -1, color); break;
            case 19: uturn(g, cx, cy, u, sw, 1, color); break;
            case 1: case 9: case 16: turn(g, cx, cy, u, sw, 0, color); break;
            case 11: case 12: ring(g, cx, cy, u, sw, color); break;
            case 10: case 15: flag(g, cx, cy, u, sw, color); break;
            case 13: case 14: gate(g, cx, cy, u, sw, color); break;
            default: g.circle(cx, cy, u * 0.34f, color);
        }
    }

    private static void head(Gfx g, float x, float y, float deg, float k, int color) {
        double a = Math.toRadians(deg - 90);
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        g.poly(new float[]{x + c * k * 1.15f, y + s * k * 1.15f, x - s * k, y + c * k, x + s * k, y - c * k}, color);
    }

    private static void turn(Gfx g, float cx, float cy, float u, float sw, float deg, int color) {
        if (deg == 0) {
            g.line(cx, cy + u * 0.82f, cx, cy - u * 0.28f, sw, color, true);
            head(g, cx, cy - u * 0.34f, 0, u * 0.40f, color);
            return;
        }
        float side = deg > 0 ? 1 : -1, ox = cx - side * u * 0.30f;
        float py = Math.abs(deg) > 90 ? cy - u * 0.42f : cy - u * 0.10f;
        double a = Math.toRadians(deg - 90);
        float len = u * (Math.abs(deg) == 90 ? 0.62f : 0.66f);
        float ex = ox + (float) Math.cos(a) * len, ey = py + (float) Math.sin(a) * len;
        g.line(ox, cy + u * 0.82f, ox, py, sw, color, true);
        g.line(ox, py, ex, ey, sw, color, true);
        head(g, ex, ey, deg, u * 0.36f, color);
    }

    private static void uturn(Gfx g, float cx, float cy, float u, float sw, int side, int color) {
        float r = u * 0.36f, top = cy - u * 0.28f;
        g.line(cx - side * r, cy + u * 0.82f, cx - side * r, top, sw, color, true);
        g.arc(cx, top, r, 180, 180, sw, color, false);
        g.line(cx + side * r, top, cx + side * r, cy + u * 0.22f, sw, color, true);
        head(g, cx + side * r, cy + u * 0.26f, 180, u * 0.36f, color);
    }

    private static void ring(Gfx g, float cx, float cy, float u, float sw, int color) {
        float r = u * 0.40f, my = cy - u * 0.02f;
        g.arc(cx, my, r, 0, 360, sw * 0.62f, Painter.alpha(color, 0.45f), false);
        g.line(cx, cy + u * 0.86f, cx, my + r, sw, color, true);
        g.arc(cx, my, r, 0, 90, sw, color, false);
        g.line(cx + r, my, cx + r + u * 0.08f, my - u * 0.18f, sw, color, true);
        head(g, cx + r + u * 0.12f, my - u * 0.28f, 22, u * 0.32f, color);
    }

    private static void flag(Gfx g, float cx, float cy, float u, float sw, int color) {
        g.line(cx - u * 0.34f, cy - u * 0.74f, cx - u * 0.34f, cy + u * 0.80f, sw * 0.8f, color, true);
        g.poly(new float[]{cx - u * 0.34f, cy - u * 0.76f, cx + u * 0.62f, cy - u * 0.38f, cx - u * 0.34f, cy}, color);
    }

    private static void gate(Gfx g, float cx, float cy, float u, float sw, int color) {
        g.line(cx - u * 0.62f, cy - u * 0.46f, cx + u * 0.62f, cy - u * 0.46f, sw, color, true);
        g.line(cx - u * 0.48f, cy - u * 0.40f, cx - u * 0.48f, cy + u * 0.72f, sw * 0.8f, color, true);
        g.line(cx + u * 0.48f, cy - u * 0.40f, cx + u * 0.48f, cy + u * 0.72f, sw * 0.8f, color, true);
        g.line(cx, cy + u * 0.72f, cx, cy + u * 0.06f, sw * 0.8f, color, true);
        head(g, cx, cy + u * 0.02f, 0, u * 0.24f, color);
    }
}
