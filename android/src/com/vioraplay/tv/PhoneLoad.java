package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** The phone's "loading your playlist": the logo in a ring that fills, the percentage, the steps with their counts. */
final class PhoneLoad extends PhoneScreen {
    private final Ring ring;
    private final TextView pctT, title, foot;
    private final LinearLayout steps;
    private int pct = -1;
    private float spin;
    private final Runnable turn = new Runnable() { @Override public void run() { spin = (spin + 9) % 360; ring.invalidate(); if (pct < 0 && spinning) postDelayed(this, 30); } };

    PhoneLoad(Context c) {
        super(c);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(px(30), 0, px(30), 0);
        addView(col, new LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        FrameLayoutBox rb = new FrameLayoutBox(c);
        ring = new Ring(c);
        rb.addView(ring, new LayoutParams(-1, -1));
        ImageView logo = new ImageView(c);
        logo.setImageResource(R.mipmap.ic_launcher);
        rb.addView(logo, new LayoutParams(px(64), px(64), Gravity.CENTER));
        col.addView(rb, new LinearLayout.LayoutParams(px(124), px(124)));
        pctT = text(c, "", 26, ink, true);
        pctT.setPadding(0, px(22), 0, 0);
        col.addView(center(pctT));
        title = text(c, "", 14, muted, false);
        title.setPadding(0, px(8), 0, px(30));
        col.addView(center(title));
        steps = new LinearLayout(c);
        steps.setOrientation(LinearLayout.VERTICAL);
        col.addView(steps, new LinearLayout.LayoutParams(-1, -2));
        foot = text(c, "", 11.5f, muted, false);
        foot.setGravity(Gravity.CENTER);
        foot.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        foot.setAlpha(0.75f);
        LayoutParams fl = new LayoutParams(-1, -2, Gravity.BOTTOM);
        fl.bottomMargin = px(34);
        foot.setPadding(px(24), 0, px(24), 0);
        addView(foot, fl);
    }

    @Override void update(String json) {
        JSONObject j = read(json);
        if (j == null) return;
        setBackground(backdrop());
        pct = j.optInt("pct", -1);
        pctT.setText(pct >= 0 ? pct + "%" : "");
        pctT.setVisibility(pct >= 0 ? VISIBLE : GONE);
        pctT.setTextColor(ink);
        String sub = j.optString("sub");
        title.setText(j.optString("title"));
        title.setTextColor(muted);
        foot.setText(sub.contains("MB") ? sub : j.optString("foot", sub));
        foot.setTextColor(muted);
        ring.invalidate();
        if (pct < 0 && !spinning) { spinning = true; post(turn); }
        else if (pct >= 0) { spinning = false; removeCallbacks(turn); }
        JSONArray st = j.optJSONArray("steps");
        int n = st == null ? 0 : st.length();
        steps.removeAllViews();
        for (int i = 0; i < n; i++) {
            JSONObject s = st.optJSONObject(i);
            if (s != null) steps.addView(row(getContext(), s, i < n - 1));
        }
        requestFocus();
    }
    private boolean spinning;

    @Override protected void onDetachedFromWindow() { removeCallbacks(turn); spinning = false; super.onDetachedFromWindow(); }

    private View row(Context c, JSONObject s, boolean rule) {
        String st = s.optString("st"); // d done, n now, w waiting
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.VERTICAL);
        LinearLayout in = new LinearLayout(c);
        in.setGravity(Gravity.CENTER_VERTICAL);
        in.setPadding(0, px(13), 0, px(13));
        r.addView(in);
        View mark;
        if (st.equals("d")) mark = new Icons.View24(c, "check", 0xFF34C759);
        else {
            mark = new View(c);
            mark.setBackground(st.equals("n") ? circle(acc, 0) : circle(0, muted));
        }
        int ms = st.equals("d") ? 18 : 8;
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(px(ms), px(ms));
        ml.leftMargin = px(st.equals("d") ? 0 : 5);
        ml.rightMargin = px(st.equals("d") ? 14 : 19);
        in.addView(mark, ml);
        TextView l = text(c, s.optString("l"), 14.5f, ink, st.equals("n"));
        l.setSingleLine(true);
        l.setEllipsize(TextUtils.TruncateAt.END);
        in.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = text(c, s.optString("i"), 13, st.equals("d") ? 0xFF34C759 : st.equals("n") ? acc : muted, false);
        v.setSingleLine(true);
        v.setMaxWidth(px(150));
        v.setEllipsize(TextUtils.TruncateAt.END);
        in.addView(v);
        if (st.equals("w")) r.setAlpha(0.55f);
        if (rule) { View x = new View(c); x.setBackgroundColor(line); r.addView(x, new LinearLayout.LayoutParams(-1, Math.max(1, px(0.8f)))); }
        return r;
    }

    /** Nothing to go back to while the list loads. */
    @Override void back() { }

    /** A square box for the ring and the logo in its middle. */
    private static final class FrameLayoutBox extends android.widget.FrameLayout { FrameLayoutBox(Context c) { super(c); } }

    /** The ring: a thin track and the share loaded in yellow; a turning arc while the size is not known. */
    private final class Ring extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        Ring(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); }
        @Override protected void onDraw(Canvas c) {
            float w = px(5), m = w / 2 + 1;
            r.set(m, m, getWidth() - m, getHeight() - m);
            p.setStrokeWidth(w);
            p.setColor(line);
            c.drawOval(r, p);
            p.setColor(acc);
            if (pct >= 0) c.drawArc(r, -90, 360f * Math.min(100, pct) / 100f, false, p);
            else c.drawArc(r, spin - 90, 90, false, p);
        }
    }
}
