package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.HashMap;

/**
 * The app's line icons: one thin line with round ends, drawn on a 24 x 24 grid and scaled to any size.
 * The same set is used by the Android screens (settings, and later the home and the sign-in).
 */
final class Icons {
    private Icons() { }

    private static String circle(float cx, float cy, float r) {
        return "M" + (cx - r) + " " + cy + "a" + r + " " + r + " 0 1 0 " + (2 * r) + " 0a" + r + " " + r + " 0 1 0 " + (-2 * r) + " 0";
    }
    private static String rect(float x, float y, float w, float h, float r) {
        return "M" + (x + r) + " " + y + "h" + (w - 2 * r) + "a" + r + " " + r + " 0 0 1 " + r + " " + r + "v" + (h - 2 * r)
                + "a" + r + " " + r + " 0 0 1 " + (-r) + " " + r + "h" + (2 * r - w) + "a" + r + " " + r + " 0 0 1 " + (-r) + " " + (-r)
                + "v" + (2 * r - h) + "a" + r + " " + r + " 0 0 1 " + r + " " + (-r) + "z";
    }

    private static final HashMap<String, String> DATA = new HashMap<>();
    static {
        DATA.put("globe", circle(12, 12, 9) + "M3 12h18M12 3c3 3.2 3 14.8 0 18M12 3c-3 3.2-3 14.8 0 18");
        DATA.put("palette", "M12 3a9 9 0 1 0 0 18c1.2 0 1.8-.9 1.4-2-.5-1.3.4-2.5 1.8-2.5H18a3 3 0 0 0 3-3C21 7 17 3 12 3z"
                + circle(7.5f, 11, 1) + circle(10.5f, 7.2f, 1) + circle(15, 7.8f, 1));
        DATA.put("tv", rect(3, 6, 18, 12, 2) + "M8 21h8M9 2.5l3 3.5 3-3.5");
        DATA.put("size", "M4 18L9 6l5 12M5.8 14h6.4M15 18l3-7 3 7M15.9 16h4.2");
        DATA.put("edge", "M4 9V5h4M20 9V5h-4M4 15v4h4M20 15v4h-4" + rect(8.5f, 8.5f, 7, 7, 1));
        DATA.put("bolt", "M13 2L5 13h6l-1 9 8-11h-6z");
        DATA.put("chip", rect(7, 7, 10, 10, 1.5f) + "M9 3v4M15 3v4M9 17v4M15 17v4M3 9h4M3 15h4M17 9h4M17 15h4");
        DATA.put("next", "M5 5v14l9-7zM18 5v14");
        DATA.put("cal", rect(3.5f, 5, 17, 15, 2) + "M3.5 10h17M8 3v4M16 3v4M8 14h3");
        DATA.put("lock", rect(5, 10.5f, 14, 10, 2) + "M8 10.5V7a4 4 0 0 1 8 0v3.5M12 14.5v2.5");
        DATA.put("trash", "M4 7h16M9 7V4h6v3M6.5 7l1 13h9l1-13M10 11v5M14 11v5");
        DATA.put("help", "M4 5h16v11H9l-5 4zM12 13v0.01M10 9a2 2 0 1 1 2.8 1.8c-0.5 0.3-0.8 0.7-0.8 1.2");
        DATA.put("bell", "M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5a2.2 2.2 0 0 0 4 0");
        DATA.put("msg", rect(3, 5, 18, 14, 2) + "M3.5 6l8.5 7 8.5-7");
        DATA.put("dev", rect(7, 3, 10, 18, 2) + "M11 18h2");
        DATA.put("info", circle(12, 12, 9) + "M12 11v6M12 7.5v0.01");
        DATA.put("user", circle(12, 8.5f, 4) + "M4.5 20c1.4-3.8 4.2-5.5 7.5-5.5s6.1 1.7 7.5 5.5");
        DATA.put("out", "M12 3v8M6.4 6.4a8 8 0 1 0 11.2 0");
        DATA.put("close", "M6 6l12 12M18 6L6 18");
        DATA.put("back", "M15 5l-7 7 7 7");
        DATA.put("chev", "M9 6l6 6-6 6");
        DATA.put("play", circle(12, 12, 9) + "M10 8.5v7l5.5-3.5z");
        DATA.put("link", "M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1");
        DATA.put("cart", "M3 4h2l2.4 11h10.2L20 8H6.2" + circle(9, 19.5f, 1.3f) + circle(17, 19.5f, 1.3f));
        DATA.put("doc", "M7 3h7l4 4v14H7zM14 3v4h4M10 12h5M10 16h5");
        DATA.put("check", "M5 12.5l4.5 4.5L19 7.5");
        DATA.put("search", circle(11, 11, 6.5f) + "M16 16l4.5 4.5");
        DATA.put("refresh", "M20 11a8 8 0 1 0-2.3 5.7M20 4v7h-7");
        DATA.put("download", "M12 4v11M7 10.5l5 5 5-5M5 20h14");
        DATA.put("sync", "M20 11a8 8 0 0 0-14-5l-2 2M4 4v4h4M4 13a8 8 0 0 0 14 5l2-2M20 20v-4h-4"); // two arrows going round: update
        DATA.put("gear", circle(12, 12, 3) + "M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3M5.3 5.3l2.1 2.1M16.6 16.6l2.1 2.1M5.3 18.7l2.1-2.1M16.6 7.4l2.1-2.1");
        DATA.put("home", "M4 11l8-7 8 7v9h-5v-6h-6v6H4z");
        DATA.put("film", rect(3.5f, 5, 17, 14, 2) + "M3.5 9h17M8 5l2 4M13 5l2 4");
        DATA.put("stack", rect(4, 8, 16, 12, 2) + "M7 5h10M9 2.5h6");
        DATA.put("heart", "M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z");
        DATA.put("full", "M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5");
        DATA.put("grid", rect(4, 4, 7, 7, 1.5f) + rect(13, 4, 7, 7, 1.5f) + rect(4, 13, 7, 7, 1.5f) + rect(13, 13, 7, 7, 1.5f));
        DATA.put("list", "M9 6h11M9 12h11M9 18h11M4.5 6h0.01M4.5 12h0.01M4.5 18h0.01");
        DATA.put("cast", "M3 9V6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-5M3 13a7 7 0 0 1 7 7M3 17a3 3 0 0 1 3 3M3 20.5h.5");
        DATA.put("pip", rect(3, 5, 18, 14, 2) + rect(12, 11, 7, 6, 1));
        // the picture: fill the screen (arrows out to the corners) / back inside it (arrows in)
        DATA.put("fill", rect(2, 4, 20, 16, 2.5f) + "M10 10L6.5 7.5M6.5 10.5V7.5h3M14 14l3.5 2.5M17.5 13.5v3h-3");
        DATA.put("fit", rect(2, 4, 20, 16, 2.5f) + "M6.5 7.5L10 10M7 10.5h3v-3M17.5 16.5L14 14M17 13.5h-3v3");
        DATA.put("pause", "M9 6v12M15 6v12");
        DATA.put("tri", "M8 5.5v13l10.5-6.5z");
        DATA.put("cc", rect(3, 5, 18, 14, 2) + "M10.5 10.2a2.2 2.2 0 1 0 0 3.6M17 10.2a2.2 2.2 0 1 0 0 3.6");
        DATA.put("audio", "M4 9.5h3.5L12 6v12l-4.5-3.5H4zM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11");
        DATA.put("speed", "M4 17a8 8 0 1 1 16 0M12 17l4-5");
        DATA.put("rew", "M4.5 12a7.5 7.5 0 1 0 2.2-5.3M4.5 4v4.5H9");
        DATA.put("fwd", "M19.5 12a7.5 7.5 0 1 1-2.2-5.3M19.5 4v4.5H15");
        DATA.put("chevd", "M6 9l6 6 6-6");
        DATA.put("sort", "M4 7h16M7 12h10M10 17h4");
    }
    private static final HashMap<String, Path> CACHE = new HashMap<>();

    static Path path(String name) {
        Path p = CACHE.get(name);
        if (p != null) return p;
        String d = DATA.get(name);
        try { p = d == null ? new Path() : androidx.core.graphics.PathParser.createPathFromPathData(d); }
        catch (Exception e) { p = new Path(); }
        CACHE.put(name, p);
        return p;
    }

    /** One icon as a view: its line colour can change (for example when its tile has the focus). */
    static final class View24 extends View {
        private String name;
        private int color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tmp = new Path();
        private final Matrix m = new Matrix();

        View24(Context c, String name, int color) {
            super(c);
            this.name = name;
            this.color = color;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }
        void set(String name, int color) { this.name = name; this.color = color; invalidate(); }
        void color(int color) { if (this.color != color) { this.color = color; invalidate(); } }
        /** Filled shapes (the play triangle, a chosen heart) instead of a line. */
        View24 fill(boolean f) { paint.setStyle(f ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE); invalidate(); return this; }

        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) / 24f;
            if (s <= 0) return;
            m.reset();
            m.postScale(s, s);
            m.postTranslate((getWidth() - 24 * s) / 2f, (getHeight() - 24 * s) / 2f);
            tmp.reset();
            path(name).transform(m, tmp);
            paint.setColor(color);
            paint.setStrokeWidth(1.8f * s);
            c.drawPath(tmp, paint);
        }
    }
}
