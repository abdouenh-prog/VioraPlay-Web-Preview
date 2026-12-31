package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * The places of a title's page while its details come: grey blocks where the story and the actors will be,
 * with a soft light going across them. Everything stays where it is when the details arrive.
 * kind 0: lines of text (the last one shorter); kind 1: a row of round photos with a name under each.
 */
final class Skel extends View {
    private final int kind, base;
    private final float u;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Matrix m = new Matrix();
    private LinearGradient g;
    private int gw = -1;

    Skel(Context c, int kind, int base, float u) {
        super(c);
        this.kind = kind; this.base = base; this.u = u;
        fill.setColor(base);
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (gw != w) { // a light band as wide as a third of the view, going across it
            gw = w;
            int lt = (base & 0x00FFFFFF) | 0x00000000, on = 0x22FFFFFF;
            g = new LinearGradient(0, 0, w / 3f, 0, new int[]{lt, on, lt}, null, Shader.TileMode.CLAMP);
            light.setShader(g);
        }
        long t = SystemClock.uptimeMillis() % 1400;
        float x = -w / 3f + (w * 4 / 3f) * t / 1400f;
        m.setTranslate(x, 0);
        g.setLocalMatrix(m);
        float rad = 6 * u;
        if (kind == 0) {
            float lh = 14 * u, gap = 10 * u;
            int n = Math.max(1, (int) ((h + gap) / (lh + gap)));
            for (int i = 0; i < n; i++) {
                float y = i * (lh + gap), ww = i == n - 1 && n > 1 ? w * 0.55f : w * (i % 2 == 0 ? 1f : 0.93f);
                r.set(0, y, ww, y + lh);
                c.drawRoundRect(r, rad, rad, fill);
                c.drawRoundRect(r, rad, rad, light);
            }
        } else {
            float one = 82 * u, ph = 66 * u;
            int n = (int) (w / one);
            for (int i = 0; i < n; i++) {
                float cx = i * one + one / 2f;
                c.drawCircle(cx, ph / 2f, ph / 2f, fill);
                c.drawCircle(cx, ph / 2f, ph / 2f, light);
                r.set(cx - 28 * u, ph + 9 * u, cx + 28 * u, ph + 20 * u);
                c.drawRoundRect(r, rad, rad, fill);
                c.drawRoundRect(r, rad, rad, light);
                r.set(cx - 20 * u, ph + 26 * u, cx + 20 * u, ph + 35 * u);
                c.drawRoundRect(r, rad, rad, fill);
            }
        }
        if (getVisibility() == VISIBLE && isShown()) postInvalidateDelayed(32);
    }
}
