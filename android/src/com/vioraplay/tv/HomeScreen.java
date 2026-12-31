package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * The TV home, drawn by Android: three big cards (live TV, movies, series) with drawings, "continue watching"
 * below, and the account, search, refresh, settings and the clock on top. The page sends what it shows.
 */
final class HomeScreen extends FrameLayout implements HomeUi {

    interface Host {
        void js(String code);
        void exit();
    }

    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float u;
    private JSONObject L = new JSONObject();
    private int bg, panel, panel2, line, ink, muted, acc, on;
    private String lang = "";

    private final LinearLayout col, cards;
    private final TextView hi, ask, ann, clockT, clockD, contHead;
    private final FrameLayout[] tops = new FrameLayout[4]; // favourites, search, notifications, settings
    private final Icons.View24[] topI = new Icons.View24[4];
    private final View bellDot;
    private final Card[] card = new Card[3];
    private final RecyclerView contList;
    private final ContAdapter contAd = new ContAdapter();
    private final ArrayList<JSONObject> cont = new ArrayList<>();
    private final FrameLayout exitBox;
    private TextView exitYes, exitNo, exitQ;
    private int lastCard;

    HomeScreen(Context c, Host host) {
        super(c);
        this.host = host;
        Logos.init(c);
        u = c.getResources().getDisplayMetrics().widthPixels / 960f;
        colors(null);
        setClickable(true);
        setFocusable(true);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);

        col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(28), 0, px(28), 0);
        addView(col, new LayoutParams(-1, -1));
        col.setClipChildren(false);
        col.setClipToPadding(false);

        /* top bar */
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(top, new LinearLayout.LayoutParams(-1, px(60)));
        ImageView logo = new ImageView(c);
        logo.setImageResource(R.mipmap.ic_launcher);
        top.addView(logo, new LinearLayout.LayoutParams(px(30), px(30)));
        TextView name = text(c, "VioraPlayer", 19, Color.WHITE, true);
        name.setPadding(px(9), 0, 0, 0);
        top.addView(name);
        LinearLayout gr = new LinearLayout(c);
        gr.setOrientation(LinearLayout.VERTICAL);
        gr.setPadding(px(24), 0, px(12), 0);
        top.addView(gr, new LinearLayout.LayoutParams(0, -2, 1));
        hi = text(c, "", 12, Color.WHITE, false);
        hi.setSingleLine(true);
        gr.addView(hi);
        ask = text(c, "", 17, Color.WHITE, true);
        ask.setSingleLine(true);
        ask.setPadding(0, px(3), 0, 0);
        gr.addView(ask);
        String[] ic = {"heart", "search", "bell", "gear"};
        final String[] go = {"favs", "search", "notes", "settings"};
        View bd = null;
        for (int i = 0; i < 4; i++) {
            FrameLayout b = new FrameLayout(c);
            b.setFocusable(true);
            b.setClickable(true);
            topI[i] = new Icons.View24(c, ic[i], i == 0 ? 0xFFFF7A8A : Color.WHITE);
            b.addView(topI[i], new LayoutParams(px(18), px(18), Gravity.CENTER));
            if (i == 2) {
                bd = new View(c);
                GradientDrawable dd = new GradientDrawable();
                dd.setShape(GradientDrawable.OVAL);
                dd.setColor(0xFFFF5D6C);
                bd.setBackground(dd);
                LayoutParams dl = new LayoutParams(px(9), px(9), Gravity.TOP | Gravity.END);
                dl.setMargins(0, px(7), px(8), 0);
                b.addView(bd, dl);
            }
            final String g = go[i];
            b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                host.js("window.nativeHome&&nativeHome('go','" + g + "')");
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(40), px(40));
            lp.setMarginStart(px(9));
            top.addView(b, lp);
            tops[i] = b;
        }
        bellDot = bd;
        LinearLayout clk = new LinearLayout(c);
        clk.setOrientation(LinearLayout.VERTICAL);
        clk.setGravity(Gravity.END);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
        cl.setMarginStart(px(16));
        top.addView(clk, cl);
        clockT = text(c, "", 20, Color.WHITE, true);
        clockT.setTextAlignment(TEXT_ALIGNMENT_VIEW_END);
        clk.addView(clockT);
        clockD = text(c, "", 12, Color.WHITE, false);
        clockD.setTextAlignment(TEXT_ALIGNMENT_VIEW_END);
        clockD.setPadding(0, px(3), 0, 0);
        clk.addView(clockD);

        ann = text(c, "", 12.5f, Color.WHITE, false);
        ann.setSingleLine(true);
        ann.setEllipsize(TextUtils.TruncateAt.END);
        ann.setPadding(px(14), px(8), px(14), px(8));
        ann.setVisibility(GONE);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.bottomMargin = px(8);
        col.addView(ann, al);

        /* the three cards */
        cards = new LinearLayout(c);
        cards.setClipChildren(false);
        LinearLayout.LayoutParams csl = new LinearLayout.LayoutParams(-1, 0, 1);
        csl.topMargin = px(6);
        col.addView(cards, csl);
        float[] w = {1f, 1f, 1f};
        final String[] target = {"live", "movies", "series"};
        for (int i = 0; i < 3; i++) {
            card[i] = new Card(c, i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, w[i]);
            if (i > 0) lp.setMarginStart(px(16));
            cards.addView(card[i], lp);
            final String g = target[i];
            final int k = i;
            card[i].setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                lastCard = k;
                host.js("window.nativeHome&&nativeHome('go','" + g + "')");
            } });
        }

        /* continue watching */
        contHead = text(c, "", 13, Color.WHITE, true);
        contHead.setPadding(0, px(14), 0, px(6));
        col.addView(contHead);
        contList = new RecyclerView(c);
        contList.setLayoutManager(new LinearLayoutManager(c, RecyclerView.HORIZONTAL, false));
        contList.setHasFixedSize(true);
        contList.setItemAnimator(null);
        contList.setOverScrollMode(OVER_SCROLL_NEVER);
        contList.setClipToPadding(false);
        contList.setPadding(px(2), px(3), px(40), px(3));
        contList.setAdapter(contAd);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(152));
        rl.bottomMargin = px(10);
        col.addView(contList, rl);

        /* "leave the app?" */
        exitBox = new FrameLayout(c);
        exitBox.setBackgroundColor(0xB3000000);
        exitBox.setVisibility(GONE);
        exitBox.setClickable(true);
        addView(exitBox, new LayoutParams(-1, -1));

        ui.post(tick);
        post(new Runnable() { @Override public void run() { card[0].requestFocus(); } });
    }

    /** New content from the page. */
    @Override public void update(String json) {
        JSONObject j;
        try { j = new JSONObject(json); } catch (Exception e) { return; }
        if (j.optJSONObject("L") != null) L = j.optJSONObject("L");
        lang = j.optString("lang", "");
        colors(j.optJSONObject("col"));
        setLayoutDirection(j.optBoolean("rtl") ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        setBackgroundColor(bg);

        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setColors(new int[]{0xFF18291F, bg});
        glow.setGradientCenter(getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 0.85f : 0.15f, 0f);
        glow.setGradientRadius(px(620));
        setBackground(glow);
        hi.setText(s("hi", ""));
        hi.setTextColor(muted);
        ask.setText(s("ask", "What will you watch?"));
        ask.setTextColor(ink);
        bellDot.setVisibility(j.optInt("unread") > 0 ? VISIBLE : GONE);
        for (FrameLayout b : tops) b.setBackground(circle());
        clockT.setTextColor(ink);
        clockD.setTextColor(muted);
        String a = j.optString("ann"), ac = j.optBoolean("warn") ? j.optString("acct") : "";
        String msg = !ac.isEmpty() ? "\u26A0  " + ac : a.isEmpty() ? "" : "\uD83D\uDCE2  " + a;
        ann.setText(msg);
        ann.setTextColor(!ac.isEmpty() ? 0xFFFFB4B4 : ink);
        ann.setBackground(box(panel, !ac.isEmpty() ? 0xFFE5484D : line, 10, 1));
        ann.setVisibility(msg.isEmpty() ? GONE : VISIBLE);

        JSONArray cn = j.optJSONArray("c");
        String[] names = {s("live", "Live TV"), s("movies", "Movies"), s("series", "Series")};
        boolean loading = j.optInt("loading") == 1; // the lists are still being read: a light passes over the cards
        JSONArray ua = j.optJSONArray("u"), sa = j.optJSONArray("st"), pa = j.optJSONArray("pc");
        for (int i = 0; i < 3; i++) {
            card[i].set(names[i], cn == null ? "" : cn.optString(i).split(" \u00B7 ")[0], ua != null ? ua.optString(i) : j.optString("upd"));
            card[i].state(sa == null ? 2 : sa.optInt(i, 2), pa == null ? 0 : pa.optInt(i));
            Shine.set(card[i], false); // no light over the cards: the coloured ring on the button says it loads
        }

        cont.clear();
        JSONArray ct = j.optJSONArray("cont");
        if (ct != null) for (int i = 0; i < ct.length(); i++) if (ct.optJSONObject(i) != null) cont.add(ct.optJSONObject(i));
        contHead.setText("\u25B6  " + s("cont", "Continue watching"));
        contHead.setTextColor(muted);
        boolean hasC = !cont.isEmpty();
        contHead.setVisibility(hasC ? VISIBLE : GONE);
        contList.setVisibility(hasC ? VISIBLE : GONE);
        ((LinearLayout.LayoutParams) cards.getLayoutParams()).bottomMargin = hasC ? 0 : px(28);
        contAd.notifyDataSetChanged();
        buildExit();
        tick.run();
        View f = findFocus();
        if (f == null || f == this) card[Math.max(0, Math.min(2, lastCard))].requestFocus();
    }

    /** Back on the home: focus the card that was opened. */
    @Override public void part(int i, int st, int pct, String line) {
        if (i < 0 || i > 2) return;
        card[i].set(card[i].title.getText().toString(), line, "");
        card[i].state(st, pct);
    }

    @Override public void focusMain() {
        View f = findFocus();
        if (f == null || f == this) card[Math.max(0, Math.min(2, lastCard))].requestFocus();
        else f.requestFocus();
    }

    private void colors(JSONObject col) {
        bg = col(col, "bg", "#0b0f2a"); panel = col(col, "panel", "#141a3d"); panel2 = col(col, "panel2", "#1b2350");
        line = col(col, "line", "#2c3570"); ink = col(col, "ink", "#f3f4ff"); muted = col(col, "muted", "#a6acd2");
        acc = col(col, "acc", "#f5c542"); on = col(col, "on", "#1a1200");
    }

    private final Runnable tick = new Runnable() { @Override public void run() {
        Locale lc = lang.equals("ar") ? new Locale("ar") : lang.equals("fr") ? Locale.FRANCE : Locale.UK;
        Date d = new Date();
        clockT.setText(new SimpleDateFormat("HH:mm", Locale.ROOT).format(d));
        clockD.setText(new SimpleDateFormat("EEE d MMM", lc).format(d));
        ui.removeCallbacks(this);
        ui.postDelayed(this, 20000);
    } };

    /* ================= keys ================= */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean back = k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int toRight = rtl ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        int toLeft = rtl ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;

        if (exitBox.getVisibility() == VISIBLE) {
            if (back) { if (!down) hideExit(); return true; }
            if (down && (k == toRight || k == toLeft)) { (exitYes.hasFocus() ? exitNo : exitYes).requestFocus(); return true; }
            if (down && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)) return true;
            return super.dispatchKeyEvent(e);
        }
        if (back) { if (!down) showExit(); return true; }
        if (!down) return super.dispatchKeyEvent(e);
        View f = findFocus();
        if ((f == null || f == this) && k >= KeyEvent.KEYCODE_DPAD_UP && k <= KeyEvent.KEYCODE_DPAD_CENTER) { card[lastCard].requestFocus(); return true; }
        int ci = -1, ti = -1, ri = -1;
        for (int i = 0; i < 3; i++) { if (f == card[i]) ci = i; if (f == card[i].ref) ri = i; }
        for (int i = 0; i < 4; i++) if (f == tops[i]) ti = i;
        boolean inCont = f != null && f.getParent() == contList;
        if (ci >= 0) {
            if (k == toRight) { if (ci < 2) card[ci + 1].requestFocus(); return true; }
            if (k == toLeft) { if (ci > 0) card[ci - 1].requestFocus(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP) { lastCard = ci; tops[0].requestFocus(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) { lastCard = ci; card[ci].ref.requestFocus(); return true; }
        } else if (ri >= 0) {
            if (k == toRight) { if (ri < 2) card[ri + 1].ref.requestFocus(); return true; }
            if (k == toLeft) { if (ri > 0) card[ri - 1].ref.requestFocus(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP) { card[ri].requestFocus(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) { lastCard = ri; if (!cont.isEmpty()) focusCont(0); return true; }
        } else if (ti >= 0) {
            if (k == toRight) { if (ti < 3) tops[ti + 1].requestFocus(); return true; }
            if (k == toLeft) { if (ti > 0) tops[ti - 1].requestFocus(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP) return true;
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) { card[lastCard].requestFocus(); return true; }
        } else if (inCont) {
            int p = contList.getChildAdapterPosition(f);
            if (k == toRight) { if (p + 1 < cont.size()) focusCont(p + 1); return true; }
            if (k == toLeft) { if (p > 0) focusCont(p - 1); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP) { card[lastCard].requestFocus(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void focusCont(final int pos) {
        final LinearLayoutManager lm = (LinearLayoutManager) contList.getLayoutManager();
        View v = contList.hasPendingAdapterUpdates() ? null : lm.findViewByPosition(pos);
        if (v != null) { v.requestFocus(); return; }
        lm.scrollToPositionWithOffset(pos, px(40));
        contList.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                contList.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                View x = lm.findViewByPosition(pos);
                if (x != null) x.requestFocus();
            }
        });
        contList.requestLayout();
    }

    /* ================= leave the app ================= */
    private void buildExit() {
        exitBox.removeAllViews();
        Context c = getContext();
        LinearLayout b = new LinearLayout(c);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER_HORIZONTAL);
        b.setPadding(px(28), px(24), px(28), px(24));
        b.setBackground(box(panel, line, 18, 1));
        exitBox.addView(b, new LayoutParams(px(420), -2, Gravity.CENTER));
        exitQ = text(c, s("exitQ", "Do you want to leave the app?"), 18, ink, true);
        exitQ.setGravity(Gravity.CENTER);
        exitQ.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.addView(exitQ);
        LinearLayout r = new LinearLayout(c);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(42));
        rl.topMargin = px(20);
        b.addView(r, rl);
        exitYes = button(c, s("yes", "Yes"));
        exitNo = button(c, s("no", "No"));
        r.addView(exitYes, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -1, 1);
        nl.setMarginStart(px(12));
        r.addView(exitNo, nl);
        exitYes.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { hideExit(); host.exit(); } });
        exitNo.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { hideExit(); } });
    }

    private void showExit() {
        if (exitYes == null) buildExit();
        View f = findFocus();
        for (int i = 0; i < 3; i++) if (f == card[i]) lastCard = i;
        exitBox.setVisibility(VISIBLE);
        exitBox.bringToFront();
        exitYes.requestFocus();
    }

    private void hideExit() {
        exitBox.setVisibility(GONE);
        card[lastCard].requestFocus();
    }

    boolean exitShown() { return exitBox.getVisibility() == VISIBLE; }

    /* ================= the cards ================= */
    /** A section: its drawing, name, count with the last update, and an update button the down key reaches. */
    private final class Card extends FrameLayout {
        final int kind;
        final TextView title, count;
        final FrameLayout ref;
        final View sync, dl, spin;
        int st = 2, pct;
        final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[][] G = {{0xFF24432C, 0xFF132219}, {0xFF45301A, 0xFF18120B}, {0xFF33286A, 0xFF15112B}};

        Card(Context c, int kind) {
            super(c);
            this.kind = kind;
            setFocusable(true);
            setClickable(true);
            setWillNotDraw(false);
            int a = HomeArt.ACC[kind];
            GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, G[kind]);
            d.setCornerRadius(px(22));
            d.setStroke(Math.max(1, px(1)), (a & 0x00FFFFFF) | 0x44000000);
            setBackground(d);
            setClipToOutline(true);
            LinearLayout v = new LinearLayout(c);
            v.setOrientation(LinearLayout.VERTICAL);
            v.setGravity(Gravity.CENTER_HORIZONTAL);
            v.setPadding(px(12), px(16), px(12), px(14));
            addView(v, new LayoutParams(-1, -1));
            v.addView(new HomeArt(c, kind), new LinearLayout.LayoutParams(-1, 0, 1));
            title = text(c, "", 23, Color.WHITE, true);
            title.setSingleLine(true);
            title.setGravity(Gravity.CENTER);
            title.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            title.setPadding(0, px(8), 0, 0);
            v.addView(title, new LinearLayout.LayoutParams(-1, -2));
            count = text(c, "", 12.5f, a, true);
            count.setSingleLine(true);
            count.setEllipsize(TextUtils.TruncateAt.END);
            count.setGravity(Gravity.CENTER);
            count.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            count.setPadding(0, px(5), 0, 0);
            v.addView(count, new LinearLayout.LayoutParams(-1, -2));
            ref = new FrameLayout(c);
            ref.setFocusable(true);
            ref.setClickable(true);
            sync = new Icons.View24(c, "sync", 0xFF111111);
            ref.addView(sync, new LayoutParams(px(18), px(18), Gravity.CENTER));
            dl = new Icons.View24(c, "download", Color.WHITE);
            ref.addView(dl, new LayoutParams(px(18), px(18), Gravity.CENTER));
            spin = new Part.Spin(c, Part.Spin.APP);
            ref.addView(spin, new LayoutParams(px(18), px(18), Gravity.CENTER));
            final String gk = kind == 0 ? "live" : kind == 1 ? "movies" : "series";
            ref.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View x, boolean f) { paintRef(f); } });
            paintRef(false);
            ref.setOnClickListener(new OnClickListener() { @Override public void onClick(View x) {
                host.js("window.nativeHome&&nativeHome('refresh'," + JSONObject.quote(gk) + ")");
            } });
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(px(50), px(32));
            rl.topMargin = px(9);
            v.addView(ref, rl);
        }

        void state(int s, int p) {
            st = s; pct = p;
            // while it loads the colour moving over the card says it: no ring on the button
            sync.setVisibility(s != 0 ? VISIBLE : GONE);
            dl.setVisibility(s == 0 ? VISIBLE : GONE);
            spin.setVisibility(GONE);
            count.setTextColor(s == 0 ? 0xFFB8C0C8 : HomeArt.ACC[kind]);
            paintRef(ref.isFocused());
            invalidate();
        }

        private void paintRef(boolean f) {
            ref.setBackground(box(st == 0 ? 0x33FFFFFF : HomeArt.ACC[kind], f ? Color.WHITE : 0, 14, f ? 3 : 0));
            ref.animate().scaleX(f ? 1.12f : 1f).scaleY(f ? 1.12f : 1f).setDuration(120).start();
        }

        void set(String name, String cnt, String upd) {
            title.setText(name);
            android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(cnt);
            if (!upd.isEmpty()) {
                int st = b.length();
                b.append(cnt.isEmpty() ? "" : "  \u00B7  ").append(upd);
                b.setSpan(new android.text.style.ForegroundColorSpan(0xFF8A96A3), st, b.length(), 0);
            }
            count.setText(b);
        }

        @Override protected void onFocusChanged(boolean f, int dir, android.graphics.Rect prev) {
            super.onFocusChanged(f, dir, prev);
            animate().scaleX(f ? 1.03f : 1f).scaleY(f ? 1.03f : 1f).setDuration(120).start();
            invalidate();
        }

        @Override public void draw(Canvas c) {
            Part.draw(this, c, st, pct, HomeArt.ACC[kind], new Part.Draw() { @Override public void draw(Canvas cv) { Card.super.draw(cv); } });
            if (isFocused()) { // the ring keeps its colour on a faded card
                float w = px(3);
                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(w);
                ring.setColor(HomeArt.ACC[kind]);
                c.drawRoundRect(w / 2, w / 2, getWidth() - w / 2, getHeight() - w / 2, px(22), px(22), ring);
            }
        }
    }

    /* ================= continue watching ================= */
    private final class ContAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return cont.size(); }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int ty) {
            Context c = p.getContext();
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setPadding(px(4), px(4), px(4), px(4));
            StateListDrawable st = new StateListDrawable();
            st.addState(new int[]{android.R.attr.state_focused}, box((acc & 0x00FFFFFF) | 0x26000000, acc, 12, 2.5f));
            st.addState(new int[]{}, new GradientDrawable());
            card.setBackground(st);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(px(176), -1);
            lp.setMarginEnd(px(8));
            card.setLayoutParams(lp);
            FrameLayout pw = new FrameLayout(c);
            pw.setBackground(box(panel2, 0, 9, 0));
            pw.setClipToOutline(true);
            card.addView(pw, new LinearLayout.LayoutParams(-1, px(96)));
            TextView ph = text(c, "", 12, Color.WHITE, true);
            ph.setGravity(Gravity.CENTER);
            ph.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            ph.setPadding(px(8), 0, px(8), 0);
            ph.setMaxLines(2);
            pw.addView(ph, new LayoutParams(-1, -1));
            ImageView img = new ImageView(c);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pw.addView(img, new LayoutParams(-1, -1));
            View shade = new View(c);
            shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xCC000000, 0x00000000}));
            pw.addView(shade, new LayoutParams(-1, px(40), Gravity.BOTTOM));
            Prog pb = new Prog(c);
            LayoutParams bl = new LayoutParams(-1, px(4), Gravity.BOTTOM);
            bl.setMargins(px(8), 0, px(8), px(6));
            pw.addView(pb, bl);
            TextView name = text(c, "", 12.5f, ink, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(px(2), px(6), px(2), 0);
            card.addView(name);
            TextView sub = text(c, "", 11, muted, false);
            sub.setSingleLine(true);
            sub.setPadding(px(2), px(3), px(2), 0);
            card.addView(sub);
            card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = contList.getChildAdapterPosition(v);
                if (pos >= 0 && pos < cont.size()) host.js("window.nativeHome&&nativeHome('cont'," + JSONObject.quote(cont.get(pos).optString("id")) + ")");
            } });
            return new RecyclerView.ViewHolder(card) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            LinearLayout card = (LinearLayout) h.itemView;
            JSONObject o = cont.get(i);
            FrameLayout pw = (FrameLayout) card.getChildAt(0);
            ((TextView) pw.getChildAt(0)).setText(o.optString("title"));
            Logos.show((ImageView) pw.getChildAt(1), o.optString("poster"), px(176));
            ((Prog) pw.getChildAt(3)).set(o.optInt("p") / 1000f);
            ((TextView) card.getChildAt(1)).setText(o.optString("title"));
            ((TextView) card.getChildAt(2)).setText(o.optString("sub"));
        }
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
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) c.drawRoundRect(w - w * v, 0, w, h, r, r, p);
            else c.drawRoundRect(0, 0, w * v, h, r, r, p);
        }
    }

    /* ================= helpers ================= */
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
    private TextView button(Context c, String s) {
        TextView b = text(c, s, 15, ink, true);
        b.setGravity(Gravity.CENTER);
        b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.setFocusable(true);
        b.setClickable(true);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 11, 0));
        st.addState(new int[]{}, box(panel2, line, 11, 1));
        b.setBackground(st);
        b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{on, ink}));
        return b;
    }
    private Drawable circle() {
        StateListDrawable st = new StateListDrawable();
        GradientDrawable f = new GradientDrawable();
        f.setShape(GradientDrawable.OVAL);
        f.setColor(0x33FFFFFF);
        f.setStroke(Math.max(2, px(2.5f)), acc);
        GradientDrawable n = new GradientDrawable();
        n.setShape(GradientDrawable.OVAL);
        n.setColor(panel);
        n.setStroke(Math.max(1, px(1)), line);
        st.addState(new int[]{android.R.attr.state_focused}, f);
        st.addState(new int[]{}, n);
        return st;
    }
    private Drawable box(int fill, int stroke, float radius, float strokeW) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radius));
        if (strokeW > 0 && stroke != 0) g.setStroke(Math.max(1, px(strokeW)), stroke);
        return g;
    }
}
