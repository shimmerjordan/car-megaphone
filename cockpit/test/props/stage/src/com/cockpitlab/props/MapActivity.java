package com.cockpitlab.props;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;

/** 假地图：洋红的底，中间一条青色的路，一个来回走的黄点。颜色好认，截图里一量就知道地图到没到 */
public final class MapActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(new Map(this));
    }

    private static final class Map extends View {
        private final Paint p = new Paint();
        Map(Context c) { super(c); }

        @Override protected void onDraw(Canvas g) {
            g.drawColor(0xffd010d0);
            p.setColor(0xff10d0d0);
            g.drawRect(0, getHeight() * .46f, getWidth(), getHeight() * .54f, p);
            p.setColor(0xfff0f010);
            float k = SystemClock.uptimeMillis() % 4000 / 4000f;
            g.drawCircle(getWidth() * (.3f + .4f * k), getHeight() * .5f, 40, p);
            postInvalidateDelayed(30);
        }
    }
}
