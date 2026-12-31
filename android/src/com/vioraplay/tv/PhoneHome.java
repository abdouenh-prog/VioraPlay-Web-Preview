package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;


/**
 * The phone home, drawn by Android, all on one screen: the name with favourites, search, notifications and
 * settings, a greeting, three wide bars (live TV, movies, series) with their drawing, count and an update
 * button, then "continue watching". The bars share the height the screen has. The back key leaves the app.
 */
final class PhoneHome extends FrameLayout implements HomeUi {

    private final HomeScreen.Host host;
    private final float u;
    private JSONObject L = new JSONObject();
    private int bg, panel, panel2, line, ink, muted, acc, on;

    private final LinearLayout col, bars, contRow;
    private final TextView hi, ask, annT, contHead;
    private final View bellDot;
    private final HorizontalScrollView contScroll;
    private final FrameLayout exitBox;
    private final Bar[] bar = new Bar[3];
    private final View[] barSync = new View[3], barDl = new View[3], barSpin = new View[3];
    private final FrameLayout[] barBtn = new FrameLayout[3];

    /** a section's bar: faded until it is loaded, coloured as it loads (Part) */
    private static final class Bar extends LinearLayout {
        int st = 2, pct, acc;
        View ring; // the loading ring: drawn over the faded bar in its colours
        Bar(Context c) { super(c); }
        @Override public void draw(Canvas c) {
            Part.draw(this, c, st, pct, acc, new Part.Draw() { @Override public void draw(Canvas cv) { Bar.super.draw(cv); } });
        }
    }
    private final TextView[] barName = new TextView[3], barCnt = new TextView[3], barUpd = new TextView[3];
    private final Icons.View24[] topI = new Icons.View24[4];
    private static final int[][] BAR = {{0xFF132219, 0xFF24432C}, {0xFF18120B, 0xFF45301A}, {0xFF15112B, 0xFF33286A}};
    private static final int[][] ART = {{0xFFC0392B, 0xFF3B0A12}, {0xFF2D6CDF, 0xFF0B1F4D}, {0xFF8E44AD, 0xFF2B0B3A}, {0xFF16A085, 0xFF06352C}, {0xFFD35400, 0xFF3D1500}};

    PhoneHome(Context c, HomeScreen.Host host) {
        super(c);
        this.host = host;
        Logos.init(c);
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        u = Math.min(dm.widthPixels, dm.heightPixels) / 360f;
        colors(null);
        setClickable(true);
        setFocusable(true);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);

        // a small screen still reaches everything; on a normal one it all fits and nothing moves
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        addView(scroll, new LayoutParams(-1, -1));
        col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, px(6), 0, px(12));
        scroll.addView(col, new ScrollView.LayoutParams(-1, -2));

        /* the name and the four round buttons */
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(16), 0, px(16), 0);
        col.addView(top, new LinearLayout.LayoutParams(-1, px(52)));
        ImageView logo = new ImageView(c);
        logo.setImageResource(R.mipmap.ic_launcher);
        top.addView(logo, new LinearLayout.LayoutParams(px(32), px(32)));
        TextView name = text(c, "VioraPlayer", 19, Color.WHITE, true);
        name.setPadding(px(8), 0, px(4), 0);
        name.setSingleLine(true);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        String[] ic = {"heart", "search", "bell", "gear"};
        final String[] go = {"favs", "search", "notes", "settings"};
        View bd = null;
        for (int i = 0; i < 4; i++) {
            FrameLayout b = new FrameLayout(c);
            b.setBackground(ring(0x14FFFFFF, 0x1FFFFFFF));
            b.setClickable(true);
            b.setFocusable(true);
            b.setContentDescription(go[i]);
            topI[i] = new Icons.View24(c, ic[i], i == 0 ? 0xFFFF7A8A : Color.WHITE);
            b.addView(topI[i], new LayoutParams(px(18), px(18), Gravity.CENTER));
            if (i == 2) {
                bd = new View(c);
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setColor(0xFFFF5D6C);
                d.setStroke(px(2), 0xFF0B0F13);
                bd.setBackground(d);
                LayoutParams dl = new LayoutParams(px(10), px(10), Gravity.TOP | Gravity.END);
                dl.setMargins(0, px(6), px(7), 0);
                b.addView(bd, dl);
            }
            final String g = go[i];
            b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                host.js("window.nativeHome&&nativeHome('go'," + JSONObject.quote(g) + ")");
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(36), px(36));
            lp.setMarginStart(px(6));
            top.addView(b, lp);
        }
        bellDot = bd;

        /* the greeting */
        hi = text(c, "", 13, muted, false);
        hi.setPadding(px(18), px(4), px(18), 0);
        col.addView(hi);
        ask = text(c, "", 22, Color.WHITE, true);
        ask.setPadding(px(18), px(4), px(18), px(10));
        col.addView(ask);

        annT = text(c, "", 12.5f, ink, false);
        annT.setPadding(px(14), px(10), px(14), px(10));
        annT.setVisibility(GONE);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.setMargins(px(16), 0, px(16), px(10));
        col.addView(annT, al);

        /* the three bars: they share the room the screen has */
        bars = new LinearLayout(c);
        bars.setOrientation(LinearLayout.VERTICAL);
        bars.setPadding(px(16), 0, px(16), 0);
        col.addView(bars, new LinearLayout.LayoutParams(-1, 0, 1));
        final String[] k = {"live", "movies", "series"};
        for (int i = 0; i < 3; i++) {
            Bar b = new Bar(c);
            b.acc = HomeArt.ACC[i];
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(px(20), px(8), px(8), px(8));
            b.setClickable(true);
            b.setFocusable(true);
            b.setClipToOutline(true);
            LinearLayout tx = new LinearLayout(c);
            tx.setOrientation(LinearLayout.VERTICAL);
            b.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
            barName[i] = text(c, "", 21, Color.WHITE, true);
            barName[i].setSingleLine(true);
            tx.addView(barName[i]);
            barCnt[i] = text(c, "", 12.5f, HomeArt.ACC[i], true);
            barCnt[i].setSingleLine(true);
            barCnt[i].setEllipsize(TextUtils.TruncateAt.END);
            barCnt[i].setPadding(0, px(5), 0, 0);
            tx.addView(barCnt[i]);
            barUpd[i] = text(c, "", 11, 0xFF8A96A3, false);
            barUpd[i].setSingleLine(true);
            barUpd[i].setPadding(0, px(3), 0, 0);
            tx.addView(barUpd[i]);
            FrameLayout rb = new FrameLayout(c);
            rb.setBackground(box(HomeArt.ACC[i], 0, 14, 0));
            rb.setClickable(true);
            rb.setFocusable(true);
            rb.setContentDescription("refresh");
            barSync[i] = new Icons.View24(c, "sync", 0xFF111111);
            rb.addView(barSync[i], new LayoutParams(px(18), px(18), Gravity.CENTER));
            barDl[i] = new Icons.View24(c, "download", Color.WHITE);
            rb.addView(barDl[i], new LayoutParams(px(18), px(18), Gravity.CENTER));
            barSpin[i] = new Part.Spin(c, Part.Spin.APP);
            b.ring = barSpin[i];
            rb.addView(barSpin[i], new LayoutParams(px(18), px(18), Gravity.CENTER));
            barBtn[i] = rb;
            final String gk = k[i];
            rb.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                host.js("window.nativeHome&&nativeHome('refresh'," + JSONObject.quote(gk) + ")");
            } });
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(px(46), px(30));
            rl.topMargin = px(9);
            tx.addView(rb, rl);
            b.addView(new HomeArt(c, i), new LinearLayout.LayoutParams(px(112), -1));
            final String g = k[i];
            b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                host.js("window.nativeHome&&nativeHome('go'," + JSONObject.quote(g) + ")");
            } });
            // as tall as its words and button need, plus a share of the room left (a short screen scrolls a little, nothing is cut)
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2, 1);
            if (i > 0) lp.topMargin = px(11);
            bars.addView(b, lp);
            bar[i] = b;
        }

        /* continue watching */
        contHead = text(c, "", 15, ink, true);
        contHead.setPadding(px(18), px(16), px(18), px(9));
        col.addView(contHead);
        contScroll = new HorizontalScrollView(c);
        contScroll.setHorizontalScrollBarEnabled(false);
        contScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        contScroll.setClipToPadding(false);
        contScroll.setPadding(px(18), 0, px(8), 0);
        contRow = new LinearLayout(c);
        contScroll.addView(contRow);
        col.addView(contScroll, new LinearLayout.LayoutParams(-1, -2));

        exitBox = new FrameLayout(c);
        exitBox.setBackgroundColor(0xB3000000);
        exitBox.setVisibility(GONE);
        exitBox.setClickable(true);
        exitBox.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { exitBox.setVisibility(GONE); } });
        addView(exitBox, new LayoutParams(-1, -1));
    }

    /** New content from the page. */
    @Override public void update(String json) {
        JSONObject j;
        try { j = new JSONObject(json); } catch (Exception e) { return; }
        if (j.optJSONObject("L") != null) L = j.optJSONObject("L");
        colors(j.optJSONObject("col"));
        boolean rtl = "ar".equals(j.optString("lang"));
        setLayoutDirection(rtl ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        // the page's colour, with a soft green light at the top
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setColors(new int[]{0xFF18291F, bg});
        glow.setGradientCenter(0.5f, 0f);
        glow.setGradientRadius(px(330));
        setBackground(glow);
        Context c = getContext();
        bellDot.setVisibility(j.optInt("unread") > 0 ? VISIBLE : GONE);
        hi.setText(s("hi", ""));
        hi.setVisibility(s("hi", "").isEmpty() ? GONE : VISIBLE);
        ask.setText(s("ask", "What will you watch?"));

        boolean loading = j.optInt("loading") == 1; // the lists are still being read: a light passes over the bars
        String[] nm = {s("live", "Live TV"), s("movies", "Movies"), s("series", "Series")};
        JSONArray cn = j.optJSONArray("c");
        for (int i = 0; i < 3; i++) {
            barName[i].setText(nm[i]);
            barCnt[i].setText(cn == null ? "" : cn.optString(i).split(" \u00B7 ")[0]); // "21,851 channels", without the categories
            JSONArray ua = j.optJSONArray("u");
            barUpd[i].setText(ua != null ? ua.optString(i) : j.optString("upd"));
            JSONArray sa = j.optJSONArray("st"), pa = j.optJSONArray("pc");
            GradientDrawable d = new GradientDrawable(rtl ? GradientDrawable.Orientation.RIGHT_LEFT : GradientDrawable.Orientation.LEFT_RIGHT, BAR[i]);
            d.setCornerRadius(px(24));
            d.setStroke(Math.max(1, px(1)), (HomeArt.ACC[i] & 0x00FFFFFF) | 0x44000000);
            bar[i].setBackground(d);
            bar[i].setPadding(rtl ? px(8) : px(20), px(8), rtl ? px(20) : px(8), px(8));
            Shine.set(bar[i], false); // no light over the bars: the coloured ring says it loads
            paintPart(i, sa == null ? 2 : sa.optInt(i, 2), pa == null ? 0 : pa.optInt(i));
        }

        String a = j.optString("ann"), ac = j.optBoolean("warn") ? j.optString("acct") : "";
        String msg = !ac.isEmpty() ? "\u26A0  " + ac : a.isEmpty() ? "" : "\uD83D\uDCE2  " + a;
        annT.setText(msg);
        annT.setTextColor(!ac.isEmpty() ? 0xFFFFB4B4 : ink);
        annT.setBackground(box(panel, !ac.isEmpty() ? 0xFFE5484D : line, 12, 1));
        annT.setVisibility(msg.isEmpty() ? GONE : VISIBLE);

        /* continue watching */
        contRow.removeAllViews();
        JSONArray ct = j.optJSONArray("cont");
        int n = ct == null ? 0 : ct.length();
        contHead.setText(s("cont", "Continue watching"));
        contHead.setTextColor(ink);
        contHead.setVisibility(n > 0 ? VISIBLE : GONE);
        contScroll.setVisibility(n > 0 ? VISIBLE : GONE);
        for (int i = 0; i < n; i++) {
            final JSONObject o = ct.optJSONObject(i);
            if (o == null) continue;
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setClickable(true);
            card.setFocusable(true);
            FrameLayout pw = new FrameLayout(c);
            int[] g = ART[i % ART.length];
            GradientDrawable pd = new GradientDrawable(GradientDrawable.Orientation.TL_BR, g);
            pd.setCornerRadius(px(12));
            pw.setBackground(pd);
            pw.setClipToOutline(true);
            TextView ph = text(c, o.optString("title"), 12, Color.WHITE, true);
            ph.setGravity(Gravity.BOTTOM);
            ph.setPadding(px(8), 0, px(8), px(14));
            ph.setMaxLines(2);
            pw.addView(ph, new LayoutParams(-1, -1));
            ImageView img = new ImageView(c);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pw.addView(img, new LayoutParams(-1, -1));
            Logos.show(img, o.optString("poster"), px(104));
            View sh = new View(c);
            sh.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xB3000000, 0x00000000}));
            pw.addView(sh, new LayoutParams(-1, px(40), Gravity.BOTTOM));
            Prog pb = new Prog(c);
            pb.set(o.optInt("p") / 1000f);
            LayoutParams bl = new LayoutParams(-1, px(3), Gravity.BOTTOM);
            bl.setMargins(px(8), 0, px(8), px(7));
            pw.addView(pb, bl);
            card.addView(pw, new LinearLayout.LayoutParams(-1, px(118)));
            TextView tt = text(c, o.optString("title"), 11.5f, ink, true);
            tt.setSingleLine(true);
            tt.setEllipsize(TextUtils.TruncateAt.END);
            tt.setPadding(0, px(6), 0, 0);
            card.addView(tt);
            TextView sb = text(c, o.optString("sub"), 10.5f, muted, false);
            sb.setSingleLine(true);
            sb.setPadding(0, px(3), 0, 0);
            card.addView(sb);
            card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                host.js("window.nativeHome&&nativeHome('cont'," + JSONObject.quote(o.optString("id")) + ")");
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(104), -2);
            lp.setMarginEnd(px(10));
            contRow.addView(card, lp);
        }
        buildExit();
    }

    @Override public void focusMain() { }

    @Override public void part(int i, int st, int pct, String line) {
        if (i < 0 || i > 2) return;
        barCnt[i].setText(line);
        if (st != 2) barUpd[i].setText("");
        paintPart(i, st, pct);
    }

    private void paintPart(int i, int st, int pct) {
        bar[i].st = st; bar[i].pct = pct;
        // while it loads the colour moving over the bar says it: no ring on the button
        barSync[i].setVisibility(st != 0 ? VISIBLE : GONE);
        barDl[i].setVisibility(st == 0 ? VISIBLE : GONE);
        barSpin[i].setVisibility(GONE);
        barBtn[i].setBackground(box(st == 0 ? 0x33FFFFFF : HomeArt.ACC[i], 0, 14, 0));
        barCnt[i].setTextColor(st == 2 ? HomeArt.ACC[i] : st == 1 ? HomeArt.ACC[i] : 0xFFB8C0C8);
        bar[i].invalidate();
    }

    /* ================= keys ================= */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (exitBox.getVisibility() == VISIBLE) exitBox.setVisibility(GONE);
                else showExit();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    boolean exitShown() { return exitBox.getVisibility() == VISIBLE; }

    private void showExit() {
        buildExit();
        exitBox.setVisibility(VISIBLE);
        exitBox.bringToFront();
    }

    private void buildExit() {
        exitBox.removeAllViews();
        Context c = getContext();
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setClickable(true);
        b.setPadding(px(22), px(14), px(22), px(22));
        GradientDrawable d = new GradientDrawable();
        d.setColor(panel);
        float r = px(26);
        d.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        b.setBackground(d);
        exitBox.addView(b, new LayoutParams(-1, -2, Gravity.BOTTOM));
        View grab = new View(c);
        grab.setBackground(box(line, 0, 2, 0));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(px(40), px(4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.bottomMargin = px(18);
        b.addView(grab, gl);
        TextView q = text(c, s("exitQ", "Do you want to leave the app?"), 17, ink, true);
        q.setGravity(Gravity.CENTER);
        q.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.addView(q, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = new LinearLayout(c);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(48));
        rl.topMargin = px(20);
        b.addView(row, rl);
        TextView no = text(c, s("no", "No"), 15, ink, true), yes = text(c, s("yes", "Yes"), 15, on, true);
        for (TextView t : new TextView[]{no, yes}) {
            t.setGravity(Gravity.CENTER);
            t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            t.setClickable(true);
            t.setFocusable(true);
        }
        no.setBackground(box(panel2, line, 14, 1));
        yes.setBackground(box(acc, 0, 14, 0));
        row.addView(no, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams yl = new LinearLayout.LayoutParams(0, -1, 1);
        yl.setMarginStart(px(12));
        row.addView(yes, yl);
        no.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { exitBox.setVisibility(GONE); } });
        yes.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { exitBox.setVisibility(GONE); host.exit(); } });
    }

    private final class Prog extends View {
        float v;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Prog(Context c) { super(c); }
        void set(float x) { v = Math.max(0, Math.min(1, x)); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2;
            p.setColor(0x40FFFFFF);
            c.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(acc);
            c.drawRoundRect(0, 0, w * v, h, r, r, p);
        }
    }

    /* ================= helpers ================= */
    private void colors(JSONObject col) {
        bg = col(col, "bg", "#0b0f2a"); panel = col(col, "panel", "#141a3d"); panel2 = col(col, "panel2", "#1b2350");
        line = col(col, "line", "#2c3570"); ink = col(col, "ink", "#f3f4ff"); muted = col(col, "muted", "#a6acd2");
        acc = col(col, "acc", "#f5c542"); on = col(col, "on", "#1a1200");
    }
    private int px(float units) { return Math.round(units * u); }
    private String s(String k, String def) { String v = L.optString(k, ""); return v.isEmpty() ? def : v; }
    private static int col(JSONObject o, String k, String def) {
        try { String v = o == null ? "" : o.optString(k, "").trim(); return Color.parseColor(v.isEmpty() ? def : v); }
        catch (Exception e) { return Color.parseColor(def); }
    }
    private TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView t = Fonts.tv(new TextView(c));
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        if (bold) t.setTypeface(Fonts.bold());
        t.setIncludeFontPadding(false);
        t.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        return t;
    }
    private Drawable ring(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        g.setStroke(Math.max(1, px(1.5f)), stroke);
        return g;
    }
    private Drawable box(int fill, int stroke, float radius, float strokeW) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radius));
        if (strokeW > 0 && stroke != 0) g.setStroke(Math.max(1, px(strokeW)), stroke);
        return g;
    }

}
