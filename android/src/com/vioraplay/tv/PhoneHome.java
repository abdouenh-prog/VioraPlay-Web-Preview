package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/**
 * The phone home, drawn by Android: a big picture of a film or series on top (it changes by itself and with a
 * swipe), three coloured tiles (live TV, movies, series) with their counts, then "continue watching".
 * Favourites, search, notifications and settings sit on top. There is no bar at the bottom: the back key leaves the app.
 * The page sends what it shows, in the same form as the TV home, with a few more fields.
 */
final class PhoneHome extends FrameLayout implements HomeUi {

    private final HomeScreen.Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float u;
    private JSONObject L = new JSONObject();
    private int bg, panel, panel2, line, ink, muted, acc, on;

    private final ScrollView scroll;
    private final LinearLayout col;
    private final FrameLayout hero;
    private final ImageView heroImg;
    private final View heroArt;
    private final TextView heroTag, heroTitle, heroMeta, playB, annT;
    private final FrameLayout favB;
    private final Icons.View24 favI, bellI;
    private final View bellDot;
    private final LinearLayout dots, shorts, contRow;
    private final TextView contHead;
    private final HorizontalScrollView contScroll;
    private final FrameLayout exitBox;
    private final ArrayList<JSONObject> feat = new ArrayList<>();
    private int fi;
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

        scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        addView(scroll, new LayoutParams(-1, -1));
        col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col, new ScrollView.LayoutParams(-1, -2));
        // the whole home on one screen: the big picture gives up the height the sections and
        // "continue watching" need below it (never shorter than 290 dp, never taller than 400)
        col.addOnLayoutChangeListener(new OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) { fitHero(); }
        });

        /* the big picture */
        hero = new FrameLayout(c);
        col.addView(hero, new LinearLayout.LayoutParams(-1, px(400)));
        heroArt = new View(c);
        hero.addView(heroArt, new LayoutParams(-1, -1));
        heroImg = new ImageView(c);
        heroImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(heroImg, new LayoutParams(-1, -1));
        View shade = new View(c);
        shade.setTag("shade");
        hero.addView(shade, new LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(18), px(8), px(18), 0);
        hero.addView(top, new LayoutParams(-1, px(54)));
        ImageView logo = new ImageView(c);
        logo.setImageResource(R.mipmap.ic_launcher);
        top.addView(logo, new LinearLayout.LayoutParams(px(30), px(30)));
        TextView name = text(c, "VioraPlayer", 18, Color.WHITE, true);
        name.setPadding(px(9), 0, 0, 0);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        String[] ic = {"heart", "search", "bell", "gear"};
        final String[] go = {"favs", "search", "notes", "settings"};
        Icons.View24 bi = null;
        View bd = null;
        for (int i = 0; i < 4; i++) {
            FrameLayout b = new FrameLayout(c);
            b.setBackground(ring(0x59000000, 0x33FFFFFF));
            b.setClickable(true);
            b.setFocusable(true);
            b.setContentDescription(go[i]);
            Icons.View24 iv = new Icons.View24(c, ic[i], Color.WHITE);
            b.addView(iv, new LayoutParams(px(19), px(19), Gravity.CENTER));
            if (i == 2) {
                bi = iv;
                bd = new View(c);
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setColor(0xFFFF5D6C);
                d.setStroke(px(2), 0xFF0B0F2A);
                bd.setBackground(d);
                LayoutParams dl = new LayoutParams(px(10), px(10), Gravity.TOP | Gravity.END);
                dl.setMargins(0, px(7), px(8), 0);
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
        bellI = bi;
        bellDot = bd;

        LinearLayout hx = new LinearLayout(c);
        hx.setOrientation(LinearLayout.VERTICAL);
        hx.setPadding(px(20), 0, px(20), px(18));
        hero.addView(hx, new LayoutParams(-1, -2, Gravity.BOTTOM));
        heroTag = text(c, "", 11, acc, true);
        heroTag.setLetterSpacing(0.09f);
        hx.addView(heroTag);
        heroTitle = text(c, "", 25, Color.WHITE, true);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(TextUtils.TruncateAt.END);
        heroTitle.setPadding(0, px(5), 0, px(4));
        hx.addView(heroTitle);
        heroMeta = text(c, "", 12.5f, 0xFFDFE2FF, false);
        heroMeta.setSingleLine(true);
        heroMeta.setEllipsize(TextUtils.TruncateAt.END);
        hx.addView(heroMeta);
        LinearLayout hb = new LinearLayout(c);
        LinearLayout.LayoutParams hbl = new LinearLayout.LayoutParams(-1, px(44));
        hbl.topMargin = px(14);
        hx.addView(hb, hbl);
        playB = text(c, "", 14.5f, on, true);
        playB.setGravity(Gravity.CENTER);
        playB.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        playB.setClickable(true);
        playB.setFocusable(true);
        playB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { sendFeat("play"); } });
        hb.addView(playB, new LinearLayout.LayoutParams(0, -1, 1));
        favB = new FrameLayout(c);
        favB.setClickable(true);
        favB.setFocusable(true);
        favB.setBackground(box(0x29FFFFFF, 0, 13, 0));
        favI = new Icons.View24(c, "heart", Color.WHITE);
        favB.addView(favI, new LayoutParams(px(21), px(21), Gravity.CENTER));
        favB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
            if (fi < feat.size()) {
                JSONObject o = feat.get(fi);
                try { o.put("fav", !o.optBoolean("fav")); } catch (Exception ignored) { }
                paintFav(o.optBoolean("fav"));
            }
            sendFeat("fav");
        } });
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(px(44), -1);
        fl.setMarginStart(px(10));
        hb.addView(favB, fl);

        dots = new LinearLayout(c);
        LayoutParams dl = new LayoutParams(-2, px(6), Gravity.TOP | Gravity.END);
        dl.setMargins(0, px(62), px(20), 0);
        hero.addView(dots, dl);

        final GestureDetector gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return false; }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || Math.abs(vx) < Math.abs(vy) * 1.3f || feat.size() < 2) return false;
                showFeat(fi + (vx < 0 ? 1 : -1), true);
                return true;
            }
        });
        hero.setOnTouchListener(new OnTouchListener() { @Override public boolean onTouch(View v, MotionEvent e) { gd.onTouchEvent(e); return false; } });

        /* the four shortcuts */
        shorts = new LinearLayout(c);
        shorts.setPadding(px(18), px(18), px(18), 0);
        col.addView(shorts, new LinearLayout.LayoutParams(-1, -2));

        annT = text(c, "", 12.5f, ink, false);
        annT.setPadding(px(14), px(10), px(14), px(10));
        annT.setVisibility(GONE);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.setMargins(px(18), px(14), px(18), 0);
        col.addView(annT, al);

        /* continue watching */
        contHead = text(c, "", 15, ink, true);
        contHead.setPadding(px(18), px(22), px(18), px(10));
        col.addView(contHead);
        contScroll = new HorizontalScrollView(c);
        contScroll.setHorizontalScrollBarEnabled(false);
        contScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        contScroll.setClipToPadding(false);
        contScroll.setPadding(px(18), 0, px(8), 0);
        contRow = new LinearLayout(c);
        contScroll.addView(contRow);
        col.addView(contScroll, new LinearLayout.LayoutParams(-1, -2));
        View pad = new View(c);
        col.addView(pad, new LinearLayout.LayoutParams(-1, px(28)));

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
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setBackgroundColor(bg);
        Context c = getContext();
        View shade = hero.findViewWithTag("shade");
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x8C05071A, 0x0005071A, 0x00000000, (bg & 0x00FFFFFF) | 0x99000000, bg}));
        heroTag.setTextColor(acc);
        playB.setTextColor(on);
        playB.setBackground(box(acc, 0, 13, 0));
        bellDot.setVisibility(j.optInt("unread") > 0 ? VISIBLE : GONE);

        boolean loading = j.optInt("loading") == 1;
        Shine.set(hero, loading);
        String keep = fi < feat.size() ? feat.get(fi).optString("id") : "";
        feat.clear();
        JSONArray fa = j.optJSONArray("feat");
        if (fa != null) for (int i = 0; i < fa.length(); i++) if (fa.optJSONObject(i) != null) feat.add(fa.optJSONObject(i));
        int at = 0;
        for (int i = 0; i < feat.size(); i++) if (feat.get(i).optString("id").equals(keep)) at = i;
        dots.removeAllViews();
        for (int i = 0; i < feat.size() && feat.size() > 1; i++) {
            View d = new View(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(6), px(6));
            lp.setMarginStart(px(5));
            dots.addView(d, lp);
        }
        showFeat(at, false);

        /* the three sections: coloured tiles with their count */
        shorts.removeAllViews();
        String[] k = {"live", "movies", "series"}, ic = {"tv", "film", "stack"};
        String[] nm = {s("live", "Live TV"), s("movies", "Movies"), s("series", "Series")};
        int[][] cl = {{0xFF3A62FF, 0xFF1B2A8F}, {0xFFF39C12, 0xFF8A3D00}, {0xFF9B59B6, 0xFF3D1460}};
        JSONArray cnt = j.optJSONArray("cnt");
        for (int i = 0; i < 3; i++) {
            LinearLayout b = new LinearLayout(c);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setPadding(px(12), px(12), px(10), px(12));
            b.setClickable(true);
            b.setFocusable(true);
            b.setContentDescription(nm[i]);
            GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, cl[i]);
            d.setCornerRadius(px(18));
            b.setBackground(d);
            b.setElevation(px(4));
            b.addView(new Icons.View24(c, ic[i], Color.WHITE), new LinearLayout.LayoutParams(px(26), px(26)));
            b.addView(new View(c), new LinearLayout.LayoutParams(1, 0, 1));
            TextView t = text(c, nm[i], 15.5f, Color.WHITE, true);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            b.addView(t);
            TextView n2 = text(c, cnt == null ? "" : cnt.optString(i), 11, 0xD9FFFFFF, false);
            n2.setSingleLine(true);
            n2.setPadding(0, px(3), 0, 0);
            b.addView(n2);
            final String g = k[i];
            b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                host.js("window.nativeHome&&nativeHome('go'," + JSONObject.quote(g) + ")");
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(112), 1);
            if (i > 0) lp.setMarginStart(px(10));
            shorts.addView(b, lp);
            if (loading) Shine.on(b); // the lists are still being read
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
            Logos.show(img, o.optString("poster"), px(96));
            View sh = new View(c);
            sh.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xB3000000, 0x00000000}));
            pw.addView(sh, new LayoutParams(-1, px(40), Gravity.BOTTOM));
            Prog pb = new Prog(c);
            pb.set(o.optInt("p") / 1000f);
            LayoutParams bl = new LayoutParams(-1, px(3), Gravity.BOTTOM);
            bl.setMargins(px(8), 0, px(8), px(7));
            pw.addView(pb, bl);
            card.addView(pw, new LinearLayout.LayoutParams(-1, px(128)));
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
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(96), -2);
            lp.setMarginEnd(px(10));
            contRow.addView(card, lp);
        }
        buildExit();
    }

    @Override public void focusMain() { }

    /* ================= the big picture ================= */
    private void showFeat(int i, boolean byHand) {
        ui.removeCallbacks(next);
        int n = feat.size();
        if (n == 0) {
            heroImg.setImageDrawable(null);
            heroArt.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF1D2660, bg}));
            heroTag.setText("");
            heroTitle.setText("VioraPlayer");
            heroMeta.setText("");
            playB.setVisibility(GONE);
            favB.setVisibility(GONE);
            return;
        }
        fi = ((i % n) + n) % n;
        JSONObject o = feat.get(fi);
        int[] g = ART[fi % ART.length];
        heroArt.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, g));
        Logos.show(heroImg, o.optString("p"), px(360));
        heroTag.setText(o.optString("tag").toUpperCase());
        heroTitle.setText(o.optString("t"));
        heroMeta.setText(o.optString("meta"));
        playB.setVisibility(VISIBLE);
        favB.setVisibility(VISIBLE);
        playB.setText("\u25B6  " + o.optString("btn", s("play", "Play")));
        paintFav(o.optBoolean("fav"));
        for (int k = 0; k < dots.getChildCount(); k++) {
            View d = dots.getChildAt(k);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) d.getLayoutParams();
            lp.width = px(k == fi ? 16 : 6);
            d.setLayoutParams(lp);
            d.setBackground(box(k == fi ? acc : 0x80FFFFFF, 0, 3, 0));
        }
        if (byHand) heroImg.setAlpha(0.4f);
        heroImg.animate().alpha(1f).setDuration(300).start();
        if (n > 1) ui.postDelayed(next, 8000);
    }

    private final Runnable next = new Runnable() { @Override public void run() {
        if (isShown()) showFeat(fi + 1, false); else ui.postDelayed(this, 8000);
    } };

    private void paintFav(boolean f) {
        favI.color(f ? 0xFFFF5D6C : Color.WHITE);
        favI.fill(f);
    }

    private void sendFeat(String ev) {
        if (fi >= feat.size()) return;
        host.js("window.nativeHome&&nativeHome('feat'," + JSONObject.quote(feat.get(fi).optString("id")) + "," + JSONObject.quote(ev) + ")");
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

    private void fitHero() {
        int room = scroll.getHeight();
        if (room <= 0 || hero.getHeight() <= 0) return;
        int rest = col.getPaddingTop() + col.getPaddingBottom(); // what is under the big picture (the column itself may be stretched)
        for (int i = 0; i < col.getChildCount(); i++) {
            View ch = col.getChildAt(i);
            if (ch == hero || ch.getVisibility() == GONE) continue;
            rest += ch.getHeight();
            if (ch.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) ch.getLayoutParams();
                rest += m.topMargin + m.bottomMargin;
            }
        }
        int want = Math.max(px(290), Math.min(px(400), room - rest));
        if (Math.abs(want - hero.getHeight()) <= 2) return;
        final int w = want;
        post(new Runnable() { @Override public void run() {
            ViewGroup.LayoutParams lp = hero.getLayoutParams();
            if (lp.height == w) return;
            lp.height = w;
            hero.setLayoutParams(lp);
        } });
    }

}
