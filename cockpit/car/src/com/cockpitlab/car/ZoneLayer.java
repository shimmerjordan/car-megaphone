package com.cockpitlab.car;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.widget.FrameLayout;

/** 网页底下的一块原生画面（视频、摄像头）：自己的透明度、边缘淡化和上下次序。只影响这一块，不碰底下的原厂画面。 */
final class ZoneLayer extends FrameLayout {
    /** 越大越靠上，和网页里组件的次序一致 */
    private int z;
    private float edge, solid = 1;
    private boolean across, down;
    private final Paint mask = new Paint();
    private Shader wide, tall;

    ZoneLayer(Context context) {
        super(context);
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    /** opacity 0–100，feather 是短边的百分之几（0–50），sides：lr 只淡左右，tb 只淡上下，空的四边都淡 */
    void look(float opacity, float feather, String sides) {
        edge = Math.max(0, Math.min(50, feather)) / 100f;
        solid = Math.max(0, Math.min(100, opacity)) / 100f;
        // 要淡边的，透明度自己在 dispatchDraw 里算：交给系统的话，画面、遮罩、图层各淡一遍，五成只剩一成多
        setAlpha(edge > 0 ? 1 : solid);
        across = !"tb".equals(sides);
        down = !"lr".equals(sides);
        shade(getWidth(), getHeight());
        invalidate();
    }

    /** 里面只有一块画面，不会自己压着自己：透明时直接画淡一点，不用先画到别处再贴过来 */
    @Override public boolean hasOverlappingRendering() { return false; }

    /** 放进 root，或者换个位置、换个次序。网页总在最上面 */
    static void put(FrameLayout root, ZoneLayer l, int z, int x, int y, int w, int h) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h);
        p.leftMargin = x;
        p.topMargin = y;
        if (l.getParent() == root && l.z == z) { l.setLayoutParams(p); return; }
        l.z = z;
        int i = 0;
        for (int n = 0; n < root.getChildCount(); n++) if (root.getChildAt(n) instanceof ZoneLayer && root.getChildAt(n) != l && ((ZoneLayer) root.getChildAt(n)).z <= z) i++;
        // 次序其实没变就别动它：拿出来再放回去，画布会没了，里面的要从头来
        if (root.indexOfChild(l) == i) { l.setLayoutParams(p); return; }
        root.removeView(l);
        root.addView(l, i, p);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        shade(w, h);
    }

    private void shade(int w, int h) {
        wide = tall = null;
        if (edge <= 0 || w <= 0 || h <= 0) return;
        float d = Math.min(w, h) * edge;
        if (across) wide = ramp(w, 0, d / w);
        if (down) tall = ramp(0, h, d / h);
    }

    private static Shader ramp(int x, int y, float k) {
        return new LinearGradient(0, 0, x, y, new int[]{Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT}, new float[]{0, k, 1 - k, 1}, Shader.TileMode.CLAMP);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (wide == null && tall == null) { super.dispatchDraw(canvas); return; }
        int w = getWidth(), h = getHeight(), count = canvas.saveLayerAlpha(0, 0, w, h, Math.round(solid * 255));
        super.dispatchDraw(canvas);
        for (Shader s : new Shader[]{wide, tall}) if (s != null) { mask.setShader(s); canvas.drawRect(0, 0, w, h, mask); }
        canvas.restoreToCount(count);
    }
}
