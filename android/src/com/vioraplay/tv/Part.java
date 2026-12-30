package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.view.View;

/**
 * A home section that is not loaded yet: drawn grey and faded, and while it loads, coloured from its start
 * up to the percent reached, with a thin light at the edge. Loaded: drawn as it is.
 */
final class Part {
    private Part() { }

    interface Draw { void draw(Canvas c); }

    private static final Paint GREY = new Paint();
    static {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0);
        GREY.setColorFilter(new ColorMatrixColorFilter(m));
        GREY.setAlpha(120);
    }
    private static final Paint EDGE = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** st: 0 faded, 1 loading (pct coloured), 2 loaded */
    static void draw(View v, Canvas c, int st, int pct, int acc, Draw sup) {
        if (st == 2) { sup.draw(c); return; }
        int w = v.getWidth(), h = v.getHeight();
        int sc = c.saveLayer(0, 0, w, h, GREY);
        sup.draw(c);
        c.restoreToCount(sc);
        if (st != 1 || pct <= 0) return;
        boolean rtl = v.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        float x = w * Math.min(100, pct) / 100f;
        c.save();
        if (rtl) c.clipRect(w - x, 0, w, h); else c.clipRect(0, 0, x, h);
        sup.draw(c);
        c.restore();
        float ex = rtl ? w - x : x, lw = Math.max(2, w / 300f);
        EDGE.setColor(acc);
        EDGE.setShadowLayer(lw * 5, 0, 0, acc);
        c.drawRect(ex - lw / 2, 0, ex + lw / 2, h, EDGE);
    }

    /** A turning ring: one colour (a small button) or the app's colours going round (the player). */
    static final class Spin extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] cols;
        private final RectF r = new RectF();
        private int sw = -1;

        /** the app's colours: lime, orange, purple, pink, back to lime */
        static final int[] APP = {0xFFC8F05A, 0xFFF3B552, 0xFFFF7A8A, 0xFFA68BFF, 0xFFC8F05A};

        Spin(Context c, int... cols) {
            super(c);
            this.cols = cols;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            track.setStyle(Paint.Style.STROKE);
            track.setColor(cols.length > 1 ? 0x26FFFFFF : 0x33000000);
            if (cols.length == 1) p.setColor(cols[0]);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            float d = Math.min(w, h), st = Math.max(2, d * (cols.length > 1 ? 0.09f : 0.13f));
            p.setStrokeWidth(st); track.setStrokeWidth(st);
            r.set((w - d) / 2 + st, (h - d) / 2 + st, (w + d) / 2 - st, (h + d) / 2 - st);
            if (cols.length > 1 && sw != w) { // made once for this size, then turned with the canvas
                sw = w;
                Shader g = new SweepGradient(w / 2f, h / 2f, cols, null);
                p.setShader(g);
            }
            long t = SystemClock.uptimeMillis();
            c.drawOval(r, track);
            c.save();
            c.rotate((t % 1100) * 360f / 1100, w / 2f, h / 2f);
            float sweep = cols.length > 1 ? 290 : 90 + 60 * (float) Math.sin(t / 260.0);
            c.drawArc(r, 0, sweep, false, p);
            c.restore();
            if (isShown()) postInvalidateOnAnimation();
        }

        @Override protected void onVisibilityChanged(View v, int vis) {
            super.onVisibilityChanged(v, vis);
            if (vis == VISIBLE) invalidate();
        }
    }
}
