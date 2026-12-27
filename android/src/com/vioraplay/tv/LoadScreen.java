package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** "Preparing your TV", drawn by Android: the logo, the steps ticking off one by one, a bar and the size. */
final class LoadScreen extends FrameLayout {
    private final float u;
    private int bg, panel, panel2, line, ink, muted, acc;
    private final LinearLayout steps;
    private final TextView sub, pctT;
    private final Bar bar;

    LoadScreen(Context c) {
        super(c);
        u = c.getResources().getDisplayMetrics().widthPixels / 960f;
        colors(null);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        addView(box, new LayoutParams(px(460), -2, Gravity.CENTER));
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.bottomMargin = px(26);
        box.addView(head, hl);
        ImageView logo = new ImageView(c);
        logo.setImageResource(R.mipmap.ic_launcher);
        head.addView(logo, new LinearLayout.LayoutParams(px(40), px(40)));
        TextView name = text(c, "VioraPlayer", 24, Color.WHITE, true);
        name.setPadding(px(10), 0, px(10), 0);
        head.addView(name);
        steps = new LinearLayout(c);
        steps.setOrientation(LinearLayout.VERTICAL);
        box.addView(steps, new LinearLayout.LayoutParams(-1, -2));
        bar = new Bar(c);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, px(6));
        bl.topMargin = px(14);
        box.addView(bar, bl);
        LinearLayout hint = new LinearLayout(c);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(-1, -2);
        il.topMargin = px(8);
        box.addView(hint, il);
        sub = text(c, "", 12, muted, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        hint.addView(sub, new LinearLayout.LayoutParams(0, -2, 1));
        pctT = text(c, "", 12, muted, true);
        hint.addView(pctT);
    }

    void update(String json) {
        JSONObject j;
        try { j = new JSONObject(json); } catch (Exception e) { return; }
        colors(j.optJSONObject("col"));
        setLayoutDirection(j.optBoolean("rtl") ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setColors(new int[]{panel2, bg});
        g.setGradientCenter(0.5f, 0f);
        g.setGradientRadius(px(600));
        setBackground(g);
        sub.setText(j.optString("sub"));
        sub.setTextColor(muted);
        int pct = j.optInt("pct", -1);
        pctT.setText(pct >= 0 ? pct + "%" : "");
        pctT.setTextColor(muted);
        bar.set(pct);
        JSONArray st = j.optJSONArray("steps");
        int n = st == null ? 0 : st.length();
        while (steps.getChildCount() > n) steps.removeViewAt(steps.getChildCount() - 1);
        for (int i = 0; i < n; i++) {
            JSONObject s = st.optJSONObject(i);
            if (s == null) continue;
            if (i >= steps.getChildCount()) steps.addView(row(getContext()));
            LinearLayout r = (LinearLayout) steps.getChildAt(i);
            String state = s.optString("st"); // d done, n now, w waiting
            ((Mark) r.getChildAt(0)).set(state);
            ((TextView) r.getChildAt(1)).setText(s.optString("l"));
            ((TextView) r.getChildAt(1)).setTextColor(ink);
            ((TextView) r.getChildAt(2)).setText(s.optString("i"));
            ((TextView) r.getChildAt(2)).setTextColor(muted);
            r.setBackground(box(panel, state.equals("n") ? acc : line, 12, state.equals("n") ? 1.5f : 1));
            r.setAlpha(state.equals("w") ? 0.5f : 1f);
        }
        requestFocus();
    }

    private LinearLayout row(Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(14), 0, px(14), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(50));
        lp.bottomMargin = px(9);
        r.setLayoutParams(lp);
        r.addView(new Mark(c), new LinearLayout.LayoutParams(px(26), px(26)));
        TextView l = text(c, "", 14, ink, false);
        l.setPadding(px(12), 0, px(8), 0);
        l.setSingleLine(true);
        r.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        TextView i = text(c, "", 13, muted, false);
        i.setSingleLine(true);
        i.setMaxWidth(px(200));
        i.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(i);
        return r;
    }

    /** Keys wait while the list is prepared. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) { return true; }

    /** ✓ done, a turning arc for the step running now, an empty ring for those waiting. */
    private final class Mark extends View {
        String st = "w";
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Mark(Context c) { super(c); }
        void set(String s) { st = s; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f, cx = w / 2, cy = h / 2;
            if (st.equals("d")) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFF2FBF71);
                c.drawCircle(cx, cy, r, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(r * 0.22f);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor(0xFF04160B);
                c.drawLine(cx - r * 0.38f, cy + r * 0.02f, cx - r * 0.08f, cy + r * 0.32f, p);
                c.drawLine(cx - r * 0.08f, cy + r * 0.32f, cx + r * 0.42f, cy - r * 0.3f, p);
            } else if (st.equals("n")) {
                float sw = r * 0.22f;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(sw);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor((acc & 0x00FFFFFF) | 0x40000000);
                c.drawCircle(cx, cy, r - sw / 2, p);
                p.setColor(acc);
                float a = (System.currentTimeMillis() % 1000) * 0.36f;
                c.drawArc(new RectF(cx - r + sw / 2, cy - r + sw / 2, cx + r - sw / 2, cy + r - sw / 2), a, 90, false, p);
                postInvalidateOnAnimation();
            } else {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1, px(2)));
                p.setColor(line);
                c.drawCircle(cx, cy, r - px(1), p);
            }
        }
    }

    private final class Bar extends View {
        int pct = -1;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bar(Context c) { super(c); }
        void set(int x) { pct = x; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            p.setShader(null);
            p.setColor(panel2);
            c.drawRoundRect(0, 0, w, h, r, r, p);
            float a, b;
            if (pct >= 0) { a = 0; b = w * Math.min(100, pct) / 100f; }
            else { float t = (System.currentTimeMillis() % 1400) / 1400f; a = (w * 1.3f) * t - w * 0.3f; b = a + w * 0.3f; postInvalidateOnAnimation(); }
            a = Math.max(0, a); b = Math.min(w, b);
            if (b <= a) return;
            if (rtl) { float x = w - b; b = w - a; a = x; }
            p.setShader(new LinearGradient(a, 0, b, 0, 0xFFE0981C, acc, Shader.TileMode.CLAMP));
            c.drawRoundRect(a, 0, b, h, r, r, p);
        }
    }

    private void colors(JSONObject col) {
        bg = col(col, "bg", "#0b0f2a"); panel = col(col, "panel", "#141a3d"); panel2 = col(col, "panel2", "#1b2350");
        line = col(col, "line", "#2c3570"); ink = col(col, "ink", "#f3f4ff"); muted = col(col, "muted", "#a6acd2");
        acc = col(col, "acc", "#f5c542");
    }
    private int px(float units) { return Math.round(units * u); }
    private static int col(JSONObject o, String k, String def) {
        try { String v = o == null ? "" : o.optString(k, "").trim(); return Color.parseColor(v.isEmpty() ? def : v); }
        catch (Exception e) { return Color.parseColor(def); }
    }
    private TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setIncludeFontPadding(false);
        t.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        return t;
    }
    private GradientDrawable box(int fill, int stroke, float radius, float strokeW) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radius));
        if (strokeW > 0 && stroke != 0) g.setStroke(Math.max(1, px(strokeW)), stroke);
        return g;
    }
}
