package com.vioraplay.tv;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

/** A soft light that keeps passing across a card or the big picture while the lists are still loading.
 *  Laid over a view as its foreground: on(view) to start, off(view) to take it away. */
final class Shine extends Drawable {
    private static final long RUN = 1300, REST = 500;   // one pass, then a short rest
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long t0 = SystemClock.uptimeMillis();
    private int w = -1;

    static void on(View v) {
        if (v.getForeground() instanceof Shine) return;
        v.setClipToOutline(true); // the light stays inside the card's round corners
        v.setForeground(new Shine());
    }
    static void off(View v) { if (v.getForeground() instanceof Shine) v.setForeground(null); }
    static void set(View v, boolean on) { if (on) on(v); else off(v); }

    /** never longer than this: a light left on by mistake does not cost the box its speed for ever */
    private static final long MAX = 60000;

    @Override public void draw(Canvas c) {
        int bw = getBounds().width(), bh = getBounds().height();
        if (bw <= 0 || bh <= 0) return;
        long age = SystemClock.uptimeMillis() - t0;
        if (age > MAX) return; // done: no next frame either
        float band = Math.max(bw * 0.45f, bh * 0.35f);
        if (w != bw) { // made once for this size; it is moved by moving the canvas, never changed, so nothing new is made each frame
            w = bw;
            p.setShader(new LinearGradient(0, 0, band, 0, new int[]{0x00FFFFFF, 0x47FFFFFF, 0x00FFFFFF}, new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
        }
        long t = age % (RUN + REST);
        if (t < RUN) {
            float f = t / (float) RUN;
            f = f * f * (3 - 2 * f); // eased
            float x = -band - bh * 0.4f + (bw + band + bh * 0.8f) * f;
            c.save();
            c.clipRect(getBounds());
            c.translate(getBounds().left + x, getBounds().top);
            c.skew(-0.35f, 0);
            c.drawRect(-bh, 0, band + bh, bh, p);
            c.restore();
        }
        invalidateSelf(); // the next frame
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
