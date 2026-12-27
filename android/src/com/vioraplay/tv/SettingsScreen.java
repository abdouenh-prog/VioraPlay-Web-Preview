package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Color;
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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * The TV settings, drawn by Android: the account on a band at the top (Device ID, sign out), then one square
 * per setting with a line icon and its value; settings that are on show a filled icon. A choice (language,
 * colour, size, edges) opens a small list here; the page keeps and applies the settings.
 */
final class SettingsScreen extends FrameLayout {

    interface Host {
        void js(String code);
    }

    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float u;
    private JSONObject L = new JSONObject();
    private int bg, panel, panel2, line, ink, muted, acc, on;
    private String lang = "en";

    private final TextView title, clockT, clockD, acctT, acctS, devPill, outPill;
    private final View backB;
    private final Icons.View24 backIc, avatar, devIc, outIc;
    private final LinearLayout strip, grid;
    private final ScrollView scroll;
    private final ArrayList<Tile> tiles = new ArrayList<>();
    private final FrameLayout over;
    private final LinearLayout box;
    private Runnable overDone;

    SettingsScreen(Context c, Host host) {
        super(c);
        this.host = host;
        u = c.getResources().getDisplayMetrics().widthPixels / 960f;
        colors(null);
        setClickable(true);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(28), 0, px(28), 0);
        addView(col, new LayoutParams(-1, -1));

        /* top: back, title, clock */
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(top, new LinearLayout.LayoutParams(-1, px(70)));
        FrameLayout bb = new FrameLayout(c);
        bb.setFocusable(true);
        bb.setClickable(true);
        bb.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("back", ""); } });
        backIc = new Icons.View24(c, "back", Color.WHITE);
        bb.addView(backIc, new LayoutParams(px(18), px(18), Gravity.CENTER));
        backB = bb;
        top.addView(bb, new LinearLayout.LayoutParams(px(34), px(34)));
        title = text(c, "Settings", 22, Color.WHITE, true);
        title.setPadding(px(14), 0, px(14), 0);
        top.addView(title);
        top.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
        LinearLayout clk = new LinearLayout(c);
        clk.setOrientation(LinearLayout.VERTICAL);
        clk.setGravity(Gravity.END);
        top.addView(clk);
        clockT = text(c, "", 18, Color.WHITE, true);
        clockT.setTextAlignment(TEXT_ALIGNMENT_VIEW_END);
        clk.addView(clockT);
        clockD = text(c, "", 11, Color.WHITE, false);
        clockD.setTextAlignment(TEXT_ALIGNMENT_VIEW_END);
        clockD.setPadding(0, px(3), 0, 0);
        clk.addView(clockD);

        /* the account band */
        strip = new LinearLayout(c);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(px(20), 0, px(20), 0);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, px(76));
        sl.topMargin = px(4);
        col.addView(strip, sl);
        FrameLayout av = new FrameLayout(c);
        avatar = new Icons.View24(c, "user", Color.WHITE);
        av.addView(avatar, new LayoutParams(px(22), px(22), Gravity.CENTER));
        GradientDrawable avb = new GradientDrawable();
        avb.setShape(GradientDrawable.OVAL);
        avb.setStroke(Math.max(1, px(1.5f)), Color.argb(80, 255, 255, 255));
        av.setBackground(avb);
        strip.addView(av, new LinearLayout.LayoutParams(px(44), px(44)));
        LinearLayout at = new LinearLayout(c);
        at.setOrientation(LinearLayout.VERTICAL);
        at.setPadding(px(16), 0, px(12), 0);
        strip.addView(at, new LinearLayout.LayoutParams(0, -2, 1));
        acctT = text(c, "", 15, Color.WHITE, true);
        acctT.setSingleLine(true);
        acctT.setEllipsize(TextUtils.TruncateAt.END);
        at.addView(acctT);
        acctS = text(c, "", 11.5f, Color.WHITE, false);
        acctS.setPadding(0, px(4), 0, 0);
        acctS.setSingleLine(true);
        at.addView(acctS);
        devIc = new Icons.View24(c, "dev", Color.WHITE);
        devPill = pill(c, devIc);
        devPill.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("copy", ""); } });
        outIc = new Icons.View24(c, "out", Color.WHITE);
        outPill = pill(c, outIc);
        outPill.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { askOut(); } });

        /* the squares */
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, px(14), 0, px(14));
        scroll.setSmoothScrollingEnabled(true);
        col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        grid = new LinearLayout(c);
        grid.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(grid, new LayoutParams(-1, -2));

        /* a small list of choices, or the sign-out question, over everything */
        over = new FrameLayout(c);
        over.setBackgroundColor(Color.argb(170, 0, 0, 0));
        over.setVisibility(GONE);
        over.setClickable(true);
        addView(over, new LayoutParams(-1, -1));
        box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(20), px(18), px(20), px(18));
        over.addView(box, new LayoutParams(px(360), -2, Gravity.CENTER));

        paint();
        tick.run();
    }

    /* ================= what the page sends ================= */
    void update(String json) {
        JSONObject j;
        try { j = new JSONObject(json); } catch (Exception e) { return; }
        L = j.optJSONObject("L") != null ? j.optJSONObject("L") : new JSONObject();
        lang = j.optString("lang", "en");
        colors(j.optJSONObject("col"));
        setLayoutDirection(j.optBoolean("rtl") ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        backIc.setScaleX(j.optBoolean("rtl") ? -1 : 1);
        title.setText(s("title", "Settings"));
        JSONObject a = j.optJSONObject("acct");
        acctT.setText(a == null ? "" : a.optString("t"));
        acctS.setText(a == null ? "" : a.optString("s"));
        devPill.setText(a == null ? "" : a.optString("dev"));
        outPill.setText(s("signOut", "Sign out"));

        String focusKey = null;
        View f = findFocus();
        for (Tile t : tiles) if (t.view == f) focusKey = t.key;
        boolean onPill = f == devPill || f == outPill || f == backB;

        tiles.clear();
        grid.removeAllViews();
        JSONArray arr = j.optJSONArray("tiles");
        LinearLayout row = null;
        int n = arr == null ? 0 : arr.length();
        for (int i = 0; i < n; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (tiles.size() % 6 == 0) {
                row = new LinearLayout(getContext());
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(102));
                if (!tiles.isEmpty()) rl.topMargin = px(10);
                grid.addView(row, rl);
            }
            Tile t = new Tile(getContext(), o);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -1, 1);
            if (tiles.size() % 6 > 0) tl.setMarginStart(px(10));
            row.addView(t.view, tl);
            tiles.add(t);
        }
        // the last row keeps the same square size
        if (row != null) for (int k = tiles.size() % 6; k > 0 && k < 6; k++) {
            View sp = new View(getContext());
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -1, 1);
            tl.setMarginStart(px(10));
            row.addView(sp, tl);
        }
        paint();
        tick.run();
        if (over.getVisibility() == VISIBLE) return;
        if (onPill) return;
        for (Tile t : tiles) if (t.key.equals(focusKey)) { t.view.requestFocus(); return; }
        if (findFocus() == null) focusMain();
    }

    void focusMain() {
        if (over.getVisibility() == VISIBLE && box.getChildCount() > 1) { box.getChildAt(1).requestFocus(); return; }
        if (!tiles.isEmpty()) tiles.get(0).view.requestFocus();
        else backB.requestFocus();
    }

    /** One square: a line icon in a circle, the name and the value. */
    private final class Tile {
        final String key;
        final LinearLayout view;
        final JSONObject o;
        final Icons.View24 ic;
        final FrameLayout circle;
        final boolean act;

        Tile(Context c, final JSONObject o) {
            this.o = o;
            key = o.optString("k");
            act = o.optBoolean("on", false);
            view = new LinearLayout(c) {
                @Override protected void onFocusChanged(boolean g, int d, android.graphics.Rect r) { super.onFocusChanged(g, d, r); paintTile(); }
            };
            view.setOrientation(LinearLayout.VERTICAL);
            view.setGravity(Gravity.CENTER);
            view.setFocusable(true);
            view.setClickable(true);
            circle = new FrameLayout(c);
            ic = new Icons.View24(c, o.optString("ic", "info"), muted);
            circle.addView(ic, new LayoutParams(px(22), px(22), Gravity.CENTER));
            view.addView(circle, new LinearLayout.LayoutParams(px(42), px(42)));
            TextView t = text(c, o.optString("t"), 12.5f, ink, true);
            t.setGravity(Gravity.CENTER);
            t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(px(6), px(9), px(6), 0);
            view.addView(t, new LinearLayout.LayoutParams(-1, -2));
            String v = o.optString("v", "");
            TextView vt = text(c, v.isEmpty() ? " " : v, 10.5f, muted, false);
            vt.setGravity(Gravity.CENTER);
            vt.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            vt.setSingleLine(true);
            vt.setEllipsize(TextUtils.TruncateAt.END);
            vt.setPadding(px(6), px(4), px(6), 0);
            view.addView(vt, new LinearLayout.LayoutParams(-1, -2));
            view.setOnClickListener(new OnClickListener() { @Override public void onClick(View x) { press(Tile.this); } });
            paintTile();
        }

        void paintTile() {
            boolean f = view.isFocused();
            view.setBackground(f ? box(panel2, Color.WHITE, 18, 3) : box(panel, line, 18, 1));
            GradientDrawable cb = new GradientDrawable();
            cb.setShape(GradientDrawable.OVAL);
            cb.setColor(act ? acc : panel2);
            circle.setBackground(cb);
            ic.color(act ? on : f ? ink : muted);
        }
    }

    private void press(Tile t) {
        final JSONArray ch = t.o.optJSONArray("ch");
        if (ch == null || ch.length() == 0) { send(t.key, ""); return; }
        final String key = t.key;
        final View back = t.view;
        String cur = t.o.optString("cur", "");
        box.removeAllViews();
        box.setBackground(box(panel, line, 18, 1));
        TextView h = text(getContext(), t.o.optString("t"), 16, ink, true);
        h.setPadding(px(4), 0, 0, px(12));
        box.addView(h);
        View first = null;
        for (int i = 0; i < ch.length(); i++) {
            JSONObject c = ch.optJSONObject(i);
            if (c == null) continue;
            final String v = c.optString("v");
            boolean sel = v.equals(cur);
            View r = option(c.optString("l"), sel, c.optString("c", ""));
            r.setOnClickListener(new OnClickListener() { @Override public void onClick(View x) { closeOver(back); send(key, v); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(44));
            lp.topMargin = px(6);
            box.addView(r, lp);
            if (first == null || sel) first = r;
        }
        overDone = new Runnable() { @Override public void run() { back.requestFocus(); } };
        over.setVisibility(VISIBLE);
        if (first != null) first.requestFocus();
    }

    private void askOut() {
        box.removeAllViews();
        box.setBackground(box(panel, line, 18, 1));
        TextView h = text(getContext(), s("signQ", "Sign out of this TV?"), 16, ink, true);
        h.setGravity(Gravity.CENTER);
        h.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        h.setPadding(0, px(4), 0, px(16));
        box.addView(h, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout r = new LinearLayout(getContext());
        box.addView(r, new LinearLayout.LayoutParams(-1, px(42)));
        TextView no = choiceBtn(s("no", "No"), false);
        TextView yes = choiceBtn(s("yes", "Yes"), true);
        r.addView(no, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams yl = new LinearLayout.LayoutParams(0, -1, 1);
        yl.setMarginStart(px(10));
        r.addView(yes, yl);
        no.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeOver(outPill); } });
        yes.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeOver(null); send("signout", ""); } });
        overDone = new Runnable() { @Override public void run() { outPill.requestFocus(); } };
        over.setVisibility(VISIBLE);
        no.requestFocus();
    }

    private void closeOver(View focus) {
        over.setVisibility(GONE);
        box.removeAllViews();
        if (focus != null) focus.requestFocus();
        overDone = null;
    }

    boolean overShown() { return over.getVisibility() == VISIBLE; }

    /* ================= keys ================= */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (!down) {
                if (over.getVisibility() == VISIBLE) { Runnable r = overDone; over.setVisibility(GONE); box.removeAllViews(); if (r != null) r.run(); overDone = null; }
                else send("back", "");
            }
            return true;
        }
        int dir = k == KeyEvent.KEYCODE_DPAD_UP ? FOCUS_UP : k == KeyEvent.KEYCODE_DPAD_DOWN ? FOCUS_DOWN
                : k == KeyEvent.KEYCODE_DPAD_LEFT ? FOCUS_LEFT : k == KeyEvent.KEYCODE_DPAD_RIGHT ? FOCUS_RIGHT : 0;
        if (dir != 0) {
            if (down) {
                View root = over.getVisibility() == VISIBLE ? box : this;
                View f = findFocus();
                View n = null;
                if (over.getVisibility() != VISIBLE) {
                    // up from the first row of squares: the account band; up from the band: back
                    int ti = -1, nt = tiles.size();
                    for (int i = 0; i < nt; i++) if (tiles.get(i).view == f) ti = i;
                    if (ti >= 0) {
                        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
                        int c = ti % 6, to = ti;
                        if (dir == FOCUS_UP) { if (ti < 6) n = devPill; else to = ti - 6; }
                        else if (dir == FOCUS_DOWN) { int r = ti / 6 + 1; if (r * 6 < nt) to = Math.min(r * 6 + c, nt - 1); }
                        else {
                            boolean fwd = (dir == FOCUS_RIGHT) != rtl;
                            if (fwd && c < 5 && ti + 1 < nt) to = ti + 1;
                            else if (!fwd && c > 0) to = ti - 1;
                        }
                        if (n == null) n = tiles.get(to).view;
                    }
                    else if (dir == FOCUS_UP && (f == devPill || f == outPill)) n = backB;
                    else if (dir == FOCUS_DOWN && f == backB) n = devPill;
                    else if (dir == FOCUS_DOWN && (f == devPill || f == outPill) && !tiles.isEmpty()) n = tiles.get(0).view;
                    else if ((dir == FOCUS_LEFT || dir == FOCUS_RIGHT) && f == backB) n = backB;
                }
                if (n == null) n = android.view.FocusFinder.getInstance().findNextFocus((android.view.ViewGroup) root, f, dir);
                if (n != null) {
                    n.requestFocus(dir);
                    if (scroll.indexOfChild(grid) >= 0 && isIn(n, grid)) {
                        android.graphics.Rect r = new android.graphics.Rect();
                        n.getDrawingRect(r);
                        grid.offsetDescendantRectToMyCoords(n, r);
                        int y = scroll.getScrollY(), h = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
                        if (r.top < y) scroll.smoothScrollTo(0, r.top - px(4));
                        else if (r.bottom > y + h) scroll.smoothScrollTo(0, r.bottom - h + px(4));
                    }
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private static boolean isIn(View v, View parent) {
        for (Object p = v.getParent(); p instanceof View; p = ((View) p).getParent()) if (p == parent) return true;
        return false;
    }

    private void send(String ev, String a) {
        host.js("window.nativeSet&&nativeSet(" + JSONObject.quote(ev) + "," + JSONObject.quote(a) + ")");
    }

    private final Runnable tick = new Runnable() { @Override public void run() {
        Locale lc = lang.equals("ar") ? new Locale("ar") : lang.equals("fr") ? Locale.FRANCE : Locale.UK;
        Date d = new Date();
        clockT.setText(new SimpleDateFormat("HH:mm", Locale.ROOT).format(d));
        clockD.setText(new SimpleDateFormat("EEE d MMM", lc).format(d));
        ui.removeCallbacks(this);
        if (isAttachedToWindow()) ui.postDelayed(this, 20000);
    } };
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); tick.run(); }
    @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); ui.removeCallbacks(tick); }

    /* ================= drawing ================= */
    private void paint() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{mix(panel2, bg, 0.35f), bg});
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(getResources().getDisplayMetrics().widthPixels * 0.7f);
        g.setGradientCenter(0.5f, 0f);
        setBackground(g);
        StateListDrawable bs = new StateListDrawable();
        GradientDrawable bf = new GradientDrawable(); bf.setShape(GradientDrawable.OVAL); bf.setColor(acc);
        GradientDrawable bn = new GradientDrawable(); bn.setShape(GradientDrawable.OVAL); bn.setStroke(Math.max(1, px(1.5f)), line);
        bs.addState(new int[]{android.R.attr.state_focused}, bf);
        bs.addState(new int[]{}, bn);
        backB.setBackground(bs);
        backIc.color(backB.isFocused() ? on : muted);
        backB.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean f) { backIc.color(f ? on : muted); } });
        title.setTextColor(ink);
        clockT.setTextColor(ink);
        clockD.setTextColor(muted);
        GradientDrawable sb = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{mix(Color.parseColor("#3A62FF"), panel, 0.35f), panel});
        sb.setCornerRadius(px(18));
        sb.setStroke(Math.max(1, px(1)), line);
        strip.setBackground(sb);
        acctT.setTextColor(ink);
        acctS.setTextColor(muted);
        stylePill(devPill, devIc, ink, false);
        stylePill(outPill, outIc, Color.parseColor("#ff7b86"), true);
        for (Tile t : tiles) t.paintTile();
    }

    private TextView pill(Context c, Icons.View24 icon) {
        LinearLayout wrap = new LinearLayout(c);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-2, px(38));
        wl.setMarginStart(px(12));
        strip.addView(wrap, wl);
        final TextView t = text(c, "", 12, Color.WHITE, true) ;
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setFocusable(true);
        t.setClickable(true);
        t.setPaddingRelative(px(38), 0, px(16), 0);
        t.setTag(icon);
        FrameLayout fl = new FrameLayout(c);
        fl.addView(t, new LayoutParams(-2, -1));
        fl.addView(icon, new LayoutParams(px(16), px(16), Gravity.CENTER_VERTICAL | Gravity.START));
        ((LayoutParams) icon.getLayoutParams()).setMarginStart(px(15));
        wrap.addView(fl, new LinearLayout.LayoutParams(-2, -1));
        return t;
    }
    private void stylePill(final TextView t, final Icons.View24 icon, final int fg, boolean red) {
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(red ? Color.parseColor("#ff7b86") : acc, 0, 19, 0));
        st.addState(new int[]{}, box(Color.TRANSPARENT, red ? Color.argb(110, 255, 107, 129) : Color.argb(60, 255, 255, 255), 19, 1));
        t.setBackground(st);
        t.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{red ? Color.parseColor("#2b0610") : on, fg}));
        icon.color(t.isFocused() ? (red ? Color.parseColor("#2b0610") : on) : fg);
        final int onC = red ? Color.parseColor("#2b0610") : on;
        t.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean f) { icon.color(f ? onC : fg); } });
    }
    private View option(String label, boolean sel, String dot) {
        LinearLayout r = new LinearLayout(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(14), 0, px(14), 0);
        r.setFocusable(true);
        r.setClickable(true);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 11, 0));
        st.addState(new int[]{}, box(panel2, sel ? acc : line, 11, sel ? 1.5f : 1));
        r.setBackground(st);
        if (!dot.isEmpty()) {
            View d = new View(getContext());
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            try { dg.setColor(Color.parseColor(dot)); } catch (Exception ignored) { }
            dg.setStroke(Math.max(1, px(1.5f)), Color.WHITE);
            d.setBackground(dg);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(px(16), px(16));
            dl.setMarginEnd(px(12));
            r.addView(d, dl);
        }
        final TextView t = text(getContext(), label, 13.5f, ink, true);
        t.setDuplicateParentStateEnabled(true);
        t.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{on, ink}));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (sel) {
            final Icons.View24 chk = new Icons.View24(getContext(), "check", acc);
            r.addView(chk, new LinearLayout.LayoutParams(px(18), px(18)));
            r.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean f) { chk.color(f ? on : acc); } });
        }
        return r;
    }
    private TextView choiceBtn(String s, boolean primary) {
        TextView b = text(getContext(), s, 14, ink, true);
        b.setGravity(Gravity.CENTER);
        b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.setFocusable(true);
        b.setClickable(true);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(primary ? Color.parseColor("#ff7b86") : acc, 0, 11, 0));
        st.addState(new int[]{}, box(panel2, line, 11, 1));
        b.setBackground(st);
        b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{primary ? Color.parseColor("#2b0610") : on, ink}));
        return b;
    }

    /* ================= small helpers ================= */
    private void colors(JSONObject col) {
        bg = col(col, "bg", "#0b0f2a"); panel = col(col, "panel", "#141a3d"); panel2 = col(col, "panel2", "#1b2350");
        line = col(col, "line", "#2c3570"); ink = col(col, "ink", "#f3f4ff"); muted = col(col, "muted", "#a6acd2");
        acc = col(col, "acc", "#f5c542"); on = col(col, "on", "#1a1200");
    }
    private static int mix(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) * t + Color.red(b) * (1 - t)), Math.round(Color.green(a) * t + Color.green(b) * (1 - t)), Math.round(Color.blue(a) * t + Color.blue(b) * (1 - t)));
    }
    private int px(float units) { return Math.round(units * u); }
    private String s(String k, String def) { String v = L.optString(k, ""); return v.isEmpty() ? def : v; }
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
    private Drawable box(int fill, int stroke, float radius, float strokeW) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radius));
        if (strokeW > 0 && stroke != 0) g.setStroke(Math.max(1, px(strokeW)), stroke);
        return g;
    }
}
