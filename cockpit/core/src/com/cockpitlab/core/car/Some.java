package com.cockpitlab.core.car;

import java.io.IOException;
import java.util.regex.Pattern;

/** 一组原始的数，写法有 1、-1、2-9、5,8、1+ */
final class Some {
    private static final Pattern FORM = Pattern.compile("-?\\d{1,10}(?:-\\d{1,10}|\\+)?(?:,-?\\d{1,10}(?:-\\d{1,10}|\\+)?){0,15}");
    final String text;
    private final double[] lo, hi;

    Some(Object o) throws IOException {
        // 文件里直接写数字 1 也行
        String s = o instanceof Number && ((Number) o).doubleValue() == ((Number) o).longValue() ? Long.toString(((Number) o).longValue()) : String.valueOf(o);
        text = s.replace(" ", "");
        if (!FORM.matcher(text).matches()) throw new IOException("“" + (s.length() > 20 ? s.substring(0, 20) + "…" : s) + "”要写成 1、2-9、5,8 或 1+");
        String[] p = text.split(",");
        lo = new double[p.length];
        hi = new double[p.length];
        for (int i = 0; i < p.length; i++) {
            // 打头的减号是负数，后面的才是“到”
            int k = p[i].indexOf('-', 1);
            lo[i] = Double.parseDouble((k < 0 ? p[i] : p[i].substring(0, k)).replace("+", ""));
            hi[i] = p[i].endsWith("+") ? Double.MAX_VALUE : k < 0 ? lo[i] : Double.parseDouble(p[i].substring(k + 1));
        }
    }

    boolean has(double x) {
        for (int i = 0; i < lo.length; i++) if (x >= lo[i] && x <= hi[i]) return true;
        return false;
    }
}
