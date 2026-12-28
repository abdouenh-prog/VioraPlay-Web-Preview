package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The phone search: a box at the top with the phone's keyboard, chips (All, Channels, Movies, Series) and the
 * results under them: channel rows, then rows of posters; one kind alone shows all of it. The page searches.
 */
final class PhoneSearch extends PhoneScreen {
    private final SearchScreen.Host host;
    private final EditText field;
    private final FrameLayout backB, clearB;
    private final LinearLayout findBox, chips, body;
    private final ScrollView scroll;
    private final Icons.View24 findIc;
    private final TextView[] chip = new TextView[4];
    private int kind; // 0 all, 1 channels, 2 movies, 3 series
    private JSONObject last;
    private boolean fav; // the favourites: the same lists, without the search box
    private final TextView favT;
    private final Runnable sendQ = new Runnable() { @Override public void run() { send("q", field.getText().toString().trim()); } };

    PhoneSearch(Context c, SearchScreen.Host host) {
        super(c);
        this.host = host;
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        addView(col, new LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(16), px(14), px(16), px(10));
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));
        backB = roundIcon(c, "back", 0, line, ink, 40);
        backB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { back(); } });
        top.addView(backB, new LinearLayout.LayoutParams(px(40), px(40)));
        findBox = new LinearLayout(c);
        findBox.setGravity(Gravity.CENTER_VERTICAL);
        findBox.setPadding(px(14), 0, px(6), 0);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(0, px(46), 1);
        fl.leftMargin = px(10);
        top.addView(findBox, fl);
        favT = text(c, "", 20, ink, true);
        favT.setPadding(px(14), 0, 0, 0);
        favT.setVisibility(GONE);
        top.addView(favT, new LinearLayout.LayoutParams(0, px(46), 1));
        favT.setGravity(Gravity.CENTER_VERTICAL);
        findIc = new Icons.View24(c, "search", muted);
        findBox.addView(findIc, new LinearLayout.LayoutParams(px(18), px(18)));
        field = Fonts.tv(new EditText(c));
        field.setSingleLine(true);
        field.setBackground(null);
        field.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(15));
        field.setPadding(px(10), 0, px(4), 0);
        field.setIncludeFontPadding(false);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        findBox.addView(field, new LinearLayout.LayoutParams(0, -1, 1));
        clearB = new FrameLayout(c);
        clearB.setClickable(true);
        clearB.addView(new Icons.View24(c, "close", muted), new LayoutParams(px(16), px(16), Gravity.CENTER));
        clearB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { field.setText(""); showKeys(field); } });
        findBox.addView(clearB, new LinearLayout.LayoutParams(px(36), px(36)));
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable s) {
                clearB.setVisibility(s.length() > 0 ? VISIBLE : INVISIBLE);
                removeCallbacks(sendQ);
                postDelayed(sendQ, s.length() == 0 ? 0 : 280);
            }
        });
        field.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { removeCallbacks(sendQ); sendQ.run(); hideKeys(); return true; }
        });
        field.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean f) { paintFind(); } });
        clearB.setVisibility(INVISIBLE);

        HorizontalScrollView cs = new HorizontalScrollView(c);
        cs.setHorizontalScrollBarEnabled(false);
        chips = new LinearLayout(c);
        chips.setPadding(px(16), px(2), px(16), px(8));
        cs.addView(chips);
        col.addView(cs, new LinearLayout.LayoutParams(-1, -2));
        for (int i = 0; i < 4; i++) {
            final int at = i;
            TextView x = text(c, "", 13, ink, true);
            x.setGravity(Gravity.CENTER);
            x.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            x.setPadding(px(16), 0, px(16), 0);
            x.setClickable(true);
            x.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { setKind(at); } });
            LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(-2, px(36));
            xl.rightMargin = px(8);
            chips.addView(x, xl);
            chip[i] = x;
        }
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, px(4), 0, px(30));
        scroll.addView(body);
        col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        scroll.setOnTouchListener(new OnTouchListener() { @Override public boolean onTouch(View v, android.view.MotionEvent e) { if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) hideKeys(); return false; } });
    }

    @Override void update(String json) {
        JSONObject j = read(json);
        if (j == null) return;
        setBackground(backdrop());
        backB.setBackground(circle(0, line));
        field.setTextColor(ink);
        field.setHintTextColor(muted);
        field.setHint(s("ph", "Search"));
        paintFind();
        String[] names = {s("all", "All"), s("channels", "Channels"), s("movies", "Movies"), s("series", "Series")};
        for (int i = 0; i < 4; i++) chip[i].setText(names[i]);
        boolean wasFav = fav;
        fav = j.optBoolean("fav");
        favT.setTextColor(ink);
        favT.setText(s("title", ""));
        favT.setVisibility(fav ? VISIBLE : GONE);
        findBox.setVisibility(fav ? GONE : VISIBLE);
        if (fav != wasFav) { kind = 0; hideKeys(); }
        String q = j.optString("q", "");
        if (!fav && !q.equals(field.getText().toString().trim())) { paintChips(); return; } // an older answer: wait for the newer one
        last = j;
        build();
    }

    @Override void focusMain() {
        if (!fav && field.getText().length() == 0) showKeys(field); else requestFocus();
    }

    private void setKind(int k) {
        kind = k;
        build();
        scroll.scrollTo(0, 0);
    }

    private void paintFind() {
        findBox.setBackground(box(panel, field.hasFocus() ? acc : line, 23, field.hasFocus() ? 1.5f : 1));
    }

    private void paintChips() {
        for (int i = 0; i < 4; i++) {
            boolean sel = i == kind;
            chip[i].setBackground(box(sel ? acc : 0, sel ? acc : line, 18, 1));
            chip[i].setTextColor(sel ? on : ink);
        }
    }

    private void build() {
        paintChips();
        body.removeAllViews();
        Context c = getContext();
        JSONObject j = last;
        if (j == null) return;
        boolean empty = !fav && j.optString("q", "").isEmpty();
        chips.setVisibility(empty ? GONE : VISIBLE);
        if (empty) { recent(c, j); return; }
        JSONArray ch = j.optJSONArray("ch"), mv = j.optJSONArray("mv"), se = j.optJSONArray("se");
        int nch = j.optInt("nch"), nmv = j.optInt("nmv"), nse = j.optInt("nse");
        if (nch + nmv + nse == 0) { note(c, s("none", "No results")); return; }
        if ((kind == 0 || kind == 1) && ch != null && ch.length() > 0) {
            head(c, s("channels", "Channels"), nch, kind == 0 ? 1 : -1);
            int n = kind == 0 ? Math.min(3, ch.length()) : ch.length();
            for (int i = 0; i < n; i++) body.addView(chRow(c, ch.optJSONObject(i)));
        }
        if ((kind == 0 || kind == 2) && mv != null && mv.length() > 0) {
            head(c, s("movies", "Movies"), nmv, kind == 0 ? 2 : -1);
            posters(c, mv, kind == 0);
        }
        if ((kind == 0 || kind == 3) && se != null && se.length() > 0) {
            head(c, s("series", "Series"), nse, kind == 0 ? 3 : -1);
            posters(c, se, kind == 0);
        }
        if (body.getChildCount() == 0) note(c, s("none", "No results"));
    }

    private void recent(Context c, JSONObject j) {
        JSONArray r = j.optJSONArray("recent");
        if (r == null || r.length() == 0) { note(c, s("typeQ", s("start", "Type to search"))); return; }
        LinearLayout h = new LinearLayout(c);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(px(18), px(14), px(18), px(8));
        TextView t = text(c, s("recent", "Recent searches"), 16, ink, true);
        h.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView cl = text(c, s("clearRecent", "Clear"), 13, acc, true);
        cl.setPadding(px(8), px(6), 0, px(6));
        cl.setClickable(true);
        cl.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("clearRecent", ""); } });
        h.addView(cl);
        body.addView(h);
        for (int i = 0; i < r.length(); i++) {
            final String q = r.optString(i);
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(18), 0, px(18), 0);
            row.setClickable(true);
            row.addView(new Icons.View24(c, "search", muted), new LinearLayout.LayoutParams(px(16), px(16)));
            TextView x = text(c, q, 15, ink, false);
            x.setSingleLine(true);
            x.setEllipsize(TextUtils.TruncateAt.END);
            x.setPadding(px(14), 0, 0, 0);
            row.addView(x, new LinearLayout.LayoutParams(0, -2, 1));
            row.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { field.setText(q); field.setSelection(q.length()); hideKeys(); } });
            body.addView(row, new LinearLayout.LayoutParams(-1, px(48)));
        }
    }

    private void note(Context c, String m) {
        TextView t = text(c, m, 14, muted, false);
        t.setGravity(Gravity.CENTER);
        t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        t.setPadding(px(30), px(60), px(30), 0);
        body.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    private void head(Context c, String name, int n, final int goKind) {
        LinearLayout h = new LinearLayout(c);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(px(18), px(16), px(18), px(10));
        h.addView(text(c, name, 16, ink, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView more = text(c, String.format(java.util.Locale.US, "%,d", n) + (goKind > 0 ? "  ›" : ""), 13, goKind > 0 ? acc : muted, true);
        if (goKind > 0) {
            more.setClickable(true);
            more.setPadding(px(10), px(4), 0, px(4));
            more.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { setKind(goKind); } });
        }
        h.addView(more);
        body.addView(h);
    }

    private View chRow(Context c, final JSONObject o) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(18), 0, px(18), 0);
        r.setClickable(true);
        r.setLayoutParams(new LinearLayout.LayoutParams(-1, px(62)));
        FrameLayout lg = new FrameLayout(c);
        String name = o.optString("t");
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{tint(name), shade(tint(name), -0.45f)});
        g.setCornerRadius(px(10));
        lg.setBackground(g);
        lg.setClipToOutline(true);
        TextView ab = text(c, initials(name), 12.5f, Color.WHITE, true);
        ab.setGravity(Gravity.CENTER);
        ab.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        lg.addView(ab, new LayoutParams(-1, -1));
        String p = o.optString("p");
        if (!p.isEmpty()) {
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setPadding(px(4), px(4), px(4), px(4));
            lg.addView(iv, new LayoutParams(-1, -1));
            Logos.show(iv, p, px(44));
        }
        r.addView(lg, new LinearLayout.LayoutParams(px(44), px(44)));
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(px(14), 0, px(10), 0);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView n = text(c, name, 15, ink, true);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(n);
        String sub = o.optString("s") + (o.optString("no").isEmpty() ? "" : (o.optString("s").isEmpty() ? "" : " · ") + o.optString("no"));
        TextView st = text(c, sub, 12, muted, false);
        st.setSingleLine(true);
        st.setEllipsize(TextUtils.TruncateAt.END);
        st.setPadding(0, px(5), 0, 0);
        t.addView(st);
        r.addView(roundPlay(c), new LinearLayout.LayoutParams(px(26), px(26)));
        r.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { open(o.optString("id")); } });
        return r;
    }

    private View roundPlay(Context c) {
        FrameLayout b = new FrameLayout(c);
        b.setBackground(circle(0, muted));
        b.addView(new Icons.View24(c, "tri", muted).fill(true), new LayoutParams(px(10), px(10), Gravity.CENTER));
        return b;
    }

    /** All: one row that slides sideways. One kind: a grid of three. */
    private void posters(Context c, JSONArray a, boolean row) {
        int w = row ? px(104) : (getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels) - px(36);
        if (row) {
            HorizontalScrollView hs = new HorizontalScrollView(c);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setClipToPadding(false);
            hs.setPadding(px(18), 0, px(8), 0);
            LinearLayout r = new LinearLayout(c);
            hs.addView(r);
            for (int i = 0; i < Math.min(12, a.length()); i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(104), -2);
                lp.rightMargin = px(10);
                r.addView(poster(c, a.optJSONObject(i), px(104)), lp);
            }
            body.addView(hs, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        int gap = px(10), cw = (w - gap * 2) / 3;
        LinearLayout r = null;
        for (int i = 0; i < a.length(); i++) {
            if (i % 3 == 0) {
                r = new LinearLayout(c);
                r.setPadding(px(18), 0, px(18), px(14));
                body.addView(r, new LinearLayout.LayoutParams(-1, -2));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cw, -2);
            if (i % 3 < 2) lp.rightMargin = gap;
            r.addView(poster(c, a.optJSONObject(i), cw), lp);
        }
    }

    private View poster(Context c, final JSONObject o, int w) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        FrameLayout art = new FrameLayout(c);
        String name = o.optString("t");
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{tint(name), shade(tint(name), -0.6f)});
        g.setCornerRadius(px(12));
        art.setBackground(g);
        art.setClipToOutline(true);
        TextView ft = text(c, name.toUpperCase(java.util.Locale.ROOT), 11.5f, Color.WHITE, true);
        ft.setGravity(Gravity.BOTTOM);
        ft.setMaxLines(3);
        ft.setPadding(px(9), 0, px(9), px(10));
        art.addView(ft, new LayoutParams(-1, -1));
        String p = o.optString("p");
        if (!p.isEmpty()) ft.setText(""); // no title painted on the box while the poster loads
        if (!p.isEmpty()) {
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.addView(iv, new LayoutParams(-1, -1));
            Logos.show(iv, p, w);
        }
        card.addView(art, new LinearLayout.LayoutParams(-1, Math.round(w * 1.42f)));
        TextView n = text(c, name, 12.5f, ink, true);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        n.setPadding(0, px(8), 0, 0);
        card.addView(n);
        if (!o.optString("s").isEmpty()) {
            TextView y = text(c, o.optString("s"), 11, muted, false);
            y.setPadding(0, px(4), 0, 0);
            card.addView(y);
        }
        card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { open(o.optString("id")); } });
        return card;
    }

    private void open(String id) {
        hideKeys();
        send("open", id);
    }

    private void send(String ev, String a) {
        host.js("window.nativeSrch&&nativeSrch(" + JSONObject.quote(ev) + "," + JSONObject.quote(a) + ")");
    }

    @Override void back() {
        hideKeys();
        if (kind != 0 && field.getText().length() > 0) { setKind(0); return; }
        send("back", "");
    }

    private static final int[] PAL = {0xFFB03A2E, 0xFF2E5FB0, 0xFF7D3C98, 0xFF138D75, 0xFFCA6F1E, 0xFF2471A3, 0xFF943126, 0xFF1E8449};
    private static int tint(String s) { return PAL[Math.abs(s.hashCode()) % PAL.length]; }
    private static String initials(String n) {
        String[] w = n.trim().split("\\s+");
        if (w.length == 0 || w[0].isEmpty()) return "?";
        String a = w[0].substring(0, 1) + (w.length > 1 && !w[1].isEmpty() ? w[1].substring(0, 1) : (w[0].length() > 1 ? w[0].substring(1, 2) : ""));
        return a.toUpperCase(java.util.Locale.ROOT);
    }
}
