package com.cockpitlab.phone;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/** 颜色和小零件，和车机上的界面同一套。 */
final class Kit {
    static final int BG = 0xFF0F1113, BAR = 0xFF16191C, PANEL = 0xFF1B1F23, FILL = 0xFF2A3036, LINE = 0xFF2E343A;
    static final int INK = 0xFFF2EFE8, SUB = 0xFFA3ABB2, OFF = 0xFF7A838B, LIVE = 0xFFFF8B2B, GOOD = 0xFF6CCB92, RED = 0xFFFF6A5E, DARK = 0xFF14120E;
    static final int PLAIN = 0, MAIN = 1, HOT = 2, BAD = 3;
    static final int FULL = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    /** 数字用 B612，空客为驾驶舱仪表做的字体，和车机上一致 */
    static Typeface digits = Typeface.DEFAULT_BOLD;
    private static float k = 1;

    static void init(Context c) {
        k = c.getResources().getDisplayMetrics().density;
        try { digits = Typeface.createFromAsset(c.getAssets(), "fonts/B612-Bold.ttf"); }
        catch (RuntimeException e) { digits = Typeface.DEFAULT_BOLD; }
    }

    static int dp(float v) { return Math.round(v * k); }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.12f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView title(Context c, String s) { return text(c, s, 20, INK, true); }

    static TextView oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static GradientDrawable box(int color, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(r));
        return d;
    }

    static Drawable press(int color, float r) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), box(color, r), box(0xFFFFFFFF, r));
    }

    static TextView button(Context c, String s, int kind, View.OnClickListener go) {
        TextView t = text(c, s, 16, INK, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(50));
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(go);
        paint(t, kind, true);
        return t;
    }

    /** 占满整块屏。弹过窗以后系统会把两条栏放回来，所以每次回到前面都要再说一遍 */
    static void full(View v) {
        v.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    /** 没有底色的小按钮 */
    static TextView flat(Context c, String s, View.OnClickListener go) {
        TextView t = button(c, s, PLAIN, go);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, box(0xFFFFFFFF, 6)));
        t.setTextColor(SUB);
        return t;
    }

    /** 每个按钮现在的样子。没变就不重设：每秒重设一次，界面一直停不下来，按下去的效果也会断 */
    private static final Map<View, Integer> LOOK = new WeakHashMap<>();

    private static boolean same(View v, int look) {
        Integer was = LOOK.put(v, look);
        return was != null && was == look;
    }

    static void paint(TextView t, int kind, boolean on) {
        if (same(t, on ? kind : -1 - kind)) return;
        t.setBackground(press(!on ? PANEL : kind == MAIN ? INK : kind == HOT ? LIVE : FILL, 6));
        t.setTextColor(!on ? OFF : kind == MAIN || kind == HOT ? DARK : kind == BAD ? RED : INK);
        t.setEnabled(on);
    }

    /** 选项小块。选中用亮边框 */
    static void chip(TextView t, boolean on) {
        if (same(t, on ? 101 : 100)) return;
        GradientDrawable d = box(on ? FILL : PANEL, 6);
        d.setStroke(dp(on ? 1.5f : 0), INK);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), d, box(0xFFFFFFFF, 6)));
        t.setTextColor(on ? INK : SUB);
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams at(int w, int h, float weight, float left, float top, float right, float bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h), weight);
        p.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return p;
    }

    static LinearLayout.LayoutParams wide(float top) { return at(FULL, WRAP, 0, 0, top, 0, 0); }
    static LinearLayout.LayoutParams share(float left) { return at(0, WRAP, 1, left, 0, 0, 0); }

    static View line(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(FULL, Math.max(1, dp(0.75f))));
        return v;
    }

    /** 可滚动的一页，返回装内容的那一列 */
    static LinearLayout page(ScrollView s) {
        LinearLayout l = col(s.getContext());
        l.setPadding(dp(18), dp(10), dp(18), dp(28));
        s.addView(l, new ViewGroup.LayoutParams(FULL, WRAP));
        s.setFillViewport(true);
        return l;
    }

    static void show(View v, boolean on) { v.setVisibility(on ? View.VISIBLE : View.GONE); }

    /** 文字没变就不动它，免得每秒重排一次 */
    static void set(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }

    static String size(long n) {
        if (n < 1024) return n + " B";
        if (n < 1024 * 1024) return String.format(Locale.CHINA, "%.0f KB", n / 1024.0);
        if (n < 1024L * 1024 * 1024) return String.format(Locale.CHINA, "%.1f MB", n / 1048576.0);
        return String.format(Locale.CHINA, "%.2f GB", n / 1073741824.0);
    }

    static boolean apk(String name) { return name.toLowerCase(Locale.ROOT).endsWith(".apk"); }
}
