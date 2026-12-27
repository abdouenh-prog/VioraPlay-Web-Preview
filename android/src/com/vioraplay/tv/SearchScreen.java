package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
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
 * The TV search, drawn by Android: a keyboard for the remote on the left (the box above it also opens the
 * TV's own keyboard), and the results on the right in rows: movies, series, channels. The page searches;
 * this screen sends what is typed and shows what comes back.
 */
final class SearchScreen extends FrameLayout {

    interface Host {
        void js(String code);
    }

    private static final String KEYS = "abcdefghijklmnopqrstuvwxyz1234567890";

    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float u;
    private JSONObject L = new JSONObject();
    private int bg, panel, panel2, line, ink, muted, acc, on;
    private String lang = "en";

    private final TextView title, clockT, clockD, hint;
    private final View backB;
    private final Icons.View24 backIc;
    private final EditText field;
    private final ArrayList<View> keys = new ArrayList<>(); // 36 letters and digits, then space, delete, clear
    private final LinearLayout results;
    private final ScrollView scroll;
    /** the rows of results, each a list of items that take the focus */
    private final ArrayList<ArrayList<View>> rows = new ArrayList<>();
    private final ArrayList<HorizontalScrollView> rowScroll = new ArrayList<>();
    private String shownQ = "";
    private boolean muteWatch;

    SearchScreen(Context c, Host host) {
        super(c);
        this.host = host;
        u = c.getResources().getDisplayMetrics().widthPixels / 960f;
        Logos.init(c);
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
        title = text(c, "Search", 22, Color.WHITE, true);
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

        LinearLayout body = new LinearLayout(c);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, 0, 1);
        bl.bottomMargin = px(18);
        col.addView(body, bl);

        /* left: the box and the keyboard */
        LinearLayout kb = new LinearLayout(c);
        kb.setOrientation(LinearLayout.VERTICAL);
        body.addView(kb, new LinearLayout.LayoutParams(px(286), -1));
        FrameLayout fw = new FrameLayout(c);
        kb.addView(fw, new LinearLayout.LayoutParams(-1, px(46)));
        field = new EditText(c);
        field.setSingleLine(true);
        field.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(15));
        field.setPaddingRelative(px(40), 0, px(14), 0);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setShowSoftInputOnFocus(false);
        field.setTypeface(Typeface.DEFAULT_BOLD);
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int x, int y) { }
            public void onTextChanged(CharSequence a, int b, int x, int y) { }
            public void afterTextChanged(Editable e) { if (!muteWatch) { ui.removeCallbacks(doSend); ui.postDelayed(doSend, 350); } }
        });
        field.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { hideKeys(); if (!rows.isEmpty() && !rows.get(0).isEmpty()) focusRow(0, 0); else keys.get(0).requestFocus(); return true; }
        });
        fw.addView(field, new LayoutParams(-1, -1));
        Icons.View24 si = new Icons.View24(c, "search", Color.WHITE);
        si.setTag("sic");
        LayoutParams sil = new LayoutParams(px(18), px(18), Gravity.CENTER_VERTICAL | Gravity.START);
        sil.setMarginStart(px(14));
        fw.addView(si, sil);

        LinearLayout grid = new LinearLayout(c);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
        gl.topMargin = px(12);
        kb.addView(grid, gl);
        for (int r = 0; r < 6; r++) {
            LinearLayout row = new LinearLayout(c);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(38));
            if (r > 0) rl.topMargin = px(6);
            grid.addView(row, rl);
            for (int k = 0; k < 6; k++) {
                final char ch = KEYS.charAt(r * 6 + k);
                TextView key = keyView(String.valueOf(ch).toUpperCase(Locale.ROOT));
                key.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { type(String.valueOf(ch)); } });
                LinearLayout.LayoutParams kl = new LinearLayout.LayoutParams(0, -1, 1);
                if (k > 0) kl.setMarginStart(px(6));
                row.addView(key, kl);
                keys.add(key);
            }
        }
        LinearLayout last = new LinearLayout(c);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, px(38));
        ll.topMargin = px(6);
        grid.addView(last, ll);
        TextView sp = keyView("␣");
        sp.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { type(" "); } });
        last.addView(sp, new LinearLayout.LayoutParams(0, -1, 2));
        TextView del = keyView("⌫");
        del.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { backspace(); } });
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(0, -1, 2);
        dl.setMarginStart(px(6));
        last.addView(del, dl);
        TextView clr = keyView("Clear");
        clr.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { setQuery(""); } });
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -1, 2);
        cl.setMarginStart(px(6));
        last.addView(clr, cl);
        keys.add(sp); keys.add(del); keys.add(clr);
        hint = text(c, "", 11, Color.WHITE, false);
        hint.setPadding(px(2), px(12), px(2), 0);
        kb.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        /* right: the results */
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout.LayoutParams scl = new LinearLayout.LayoutParams(0, -1, 1);
        scl.setMarginStart(px(24));
        body.addView(scroll, scl);
        results = new LinearLayout(c);
        results.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(results, new LayoutParams(-1, -2));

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
        title.setText(s("title", "Search"));
        field.setHint(s("ph", "Movies, series, channels…"));
        hint.setText(s("hint", "Use the keys, or press OK on the box for the TV keyboard."));
        ((TextView) keys.get(38)).setText(s("clear", "Clear"));
        String q = j.optString("q", "");
        // results for an older query (still typing): keep waiting for the newer ones
        if (!q.equals(field.getText().toString().trim())) { paint(); return; }
        shownQ = q;
        View f = findFocus();
        boolean inResults = f != null && isIn(f, results);
        build(j);
        paint();
        if (inResults || f == null) {
            if (!rows.isEmpty()) focusRow(0, 0);
            else if (f == null || inResults) focusMain();
        }
    }

    private View lastOpen;
    void focusMain() {
        // back from a movie or a channel opened here: the focus goes back to it
        View v = lastOpen;
        lastOpen = null;
        if (v != null && v.isAttachedToWindow() && isIn(v, results)) { v.requestFocus(); return; }
        keys.get(0).requestFocus();
    }

    private void build(JSONObject j) {
        rows.clear();
        rowScroll.clear();
        results.removeAllViews();
        if (shownQ.isEmpty()) {
            JSONArray rc = j.optJSONArray("recent");
            if (rc != null && rc.length() > 0) {
                section(s("recent", "Recent searches"), -1);
                ArrayList<View> items = new ArrayList<>();
                LinearLayout row = hrow(items);
                for (int i = 0; i < rc.length(); i++) {
                    final String r = rc.optString(i);
                    TextView chip = chip(r);
                    chip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { setQuery(r); keys.get(0).requestFocus(); } });
                    add(row, chip, items, -2, px(36));
                }
                TextView clear = chip(s("clearRecent", "Clear"));
                clear.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("clearRecent", ""); } });
                add(row, clear, items, -2, px(36));
            } else {
                TextView e = text(getContext(), s("start", "Find a movie, a series or a channel."), 14, muted, false);
                e.setPadding(px(4), px(8), 0, 0);
                results.addView(e);
            }
            return;
        }
        int found = 0;
        found += posters(j.optJSONArray("mv"), s("movies", "Movies"), j.optInt("nmv"));
        found += posters(j.optJSONArray("se"), s("series", "Series"), j.optInt("nse"));
        JSONArray ch = j.optJSONArray("ch");
        if (ch != null && ch.length() > 0) {
            found++;
            section(s("channels", "Channels"), j.optInt("nch"));
            ArrayList<View> items = new ArrayList<>();
            LinearLayout row = hrow(items);
            for (int i = 0; i < ch.length(); i++) {
                JSONObject o = ch.optJSONObject(i);
                if (o != null) add(row, channel(o), items, px(178), px(52));
            }
        }
        if (found == 0) {
            TextView e = text(getContext(), s("none", "No results"), 15, muted, true);
            e.setPadding(px(4), px(8), 0, 0);
            results.addView(e);
        }
    }

    private int posters(JSONArray a, String head, int total) {
        if (a == null || a.length() == 0) return 0;
        section(head, total);
        ArrayList<View> items = new ArrayList<>();
        LinearLayout row = hrow(items);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) add(row, poster(o), items, px(74), -2);
        }
        return 1;
    }

    private void section(String head, int total) {
        TextView h = text(getContext(), total > 0 ? head + "  ·  " + total : head, 13.5f, ink, true);
        h.setPadding(px(2), results.getChildCount() == 0 ? 0 : px(10), 0, px(6));
        results.addView(h);
    }

    private LinearLayout hrow(ArrayList<View> items) {
        HorizontalScrollView hs = new HorizontalScrollView(getContext());
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setPadding(px(3), px(3), px(3), px(3));
        LinearLayout row = new LinearLayout(getContext());
        hs.addView(row);
        results.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        rows.add(items);
        rowScroll.add(hs);
        return row;
    }

    private void add(LinearLayout row, View v, ArrayList<View> items, int w, int h) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        if (!items.isEmpty()) lp.setMarginStart(px(10));
        row.addView(v, lp);
        items.add(v);
    }

    private View poster(final JSONObject o) {
        LinearLayout v = new LinearLayout(getContext());
        v.setOrientation(LinearLayout.VERTICAL);
        v.setFocusable(true);
        v.setClickable(true);
        FrameLayout art = new FrameLayout(getContext());
        art.setBackground(box(panel2, 0, 10, 0));
        art.setClipToOutline(true);
        TextView ph = text(getContext(), o.optString("t"), 11, muted, true);
        ph.setGravity(Gravity.CENTER);
        ph.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        ph.setPadding(px(6), 0, px(6), 0);
        art.addView(ph, new LayoutParams(-1, -1));
        ImageView im = new ImageView(getContext());
        im.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(im, new LayoutParams(-1, -1));
        String p = o.optString("p", "");
        if (!p.isEmpty()) Logos.show(im, p, px(100));
        final View ring = new View(getContext());
        art.addView(ring, new LayoutParams(-1, -1));
        v.addView(art, new LinearLayout.LayoutParams(-1, px(104)));
        TextView t = text(getContext(), o.optString("t"), 11, ink, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(px(2), px(6), px(2), 0);
        v.addView(t, new LinearLayout.LayoutParams(-1, -2));
        TextView y = text(getContext(), o.optString("s", " "), 10, muted, false);
        y.setPadding(px(2), px(3), px(2), 0);
        v.addView(y, new LinearLayout.LayoutParams(-1, -2));
        v.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View x, boolean f) {
            ring.setBackground(f ? box(Color.TRANSPARENT, Color.WHITE, 10, 3) : null);
        } });
        v.setOnClickListener(new OnClickListener() { @Override public void onClick(View x) { send("open", o.optString("id")); } });
        return v;
    }

    private View channel(final JSONObject o) {
        LinearLayout v = new LinearLayout(getContext());
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setFocusable(true);
        v.setClickable(true);
        v.setPadding(px(10), 0, px(10), 0);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(panel2, Color.WHITE, 12, 2.5f));
        st.addState(new int[]{}, box(panel, line, 12, 1));
        v.setBackground(st);
        FrameLayout lg = new FrameLayout(getContext());
        lg.setBackground(box(panel2, 0, 8, 0));
        TextView no = text(getContext(), o.optString("no"), 10.5f, muted, true);
        no.setGravity(Gravity.CENTER);
        no.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        lg.addView(no, new LayoutParams(-1, -1));
        ImageView im = new ImageView(getContext());
        im.setScaleType(ImageView.ScaleType.FIT_CENTER);
        im.setPadding(px(4), px(4), px(4), px(4));
        lg.addView(im, new LayoutParams(-1, -1));
        String p = o.optString("p", "");
        if (!p.isEmpty()) Logos.show(im, p, px(40));
        v.addView(lg, new LinearLayout.LayoutParams(px(38), px(38)));
        LinearLayout tx = new LinearLayout(getContext());
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPaddingRelative(px(10), 0, 0, 0);
        v.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        TextView t = text(getContext(), o.optString("t"), 12, ink, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(t);
        TextView g = text(getContext(), o.optString("s"), 10, muted, false);
        g.setSingleLine(true);
        g.setEllipsize(TextUtils.TruncateAt.END);
        g.setPadding(0, px(4), 0, 0);
        tx.addView(g);
        v.setOnClickListener(new OnClickListener() { @Override public void onClick(View x) { send("open", o.optString("id")); } });
        return v;
    }

    /* ================= typing ================= */
    private void type(String s) {
        String q = field.getText().toString();
        if (q.length() >= 40) return;
        setQuery(q + s);
    }
    private void backspace() {
        String q = field.getText().toString();
        if (!q.isEmpty()) setQuery(q.substring(0, q.length() - 1));
    }
    private void setQuery(String q) {
        field.setText(q);
        field.setSelection(field.getText().length());
    }
    private final Runnable doSend = new Runnable() { @Override public void run() { send("q", field.getText().toString().trim()); } };

    /* ================= keys ================= */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        View f = findFocus();
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (!down) send("back", "");
            return true;
        }
        if (f == field && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER)) {
            if (!down) showKeys();
            return true;
        }
        int dir = k == KeyEvent.KEYCODE_DPAD_UP ? FOCUS_UP : k == KeyEvent.KEYCODE_DPAD_DOWN ? FOCUS_DOWN
                : k == KeyEvent.KEYCODE_DPAD_LEFT ? FOCUS_LEFT : k == KeyEvent.KEYCODE_DPAD_RIGHT ? FOCUS_RIGHT : 0;
        if (dir != 0) {
            if (down) move(f, dir);
            return true;
        }
        if (f != field) {
            if (k == KeyEvent.KEYCODE_DEL) { if (down) backspace(); return true; }
            int uc = e.getUnicodeChar();
            if (uc > ' ' && k != KeyEvent.KEYCODE_DPAD_CENTER && k != KeyEvent.KEYCODE_ENTER) {
                if (down) type(String.valueOf((char) uc).toLowerCase(Locale.ROOT));
                return true;
            }
            if (k == KeyEvent.KEYCODE_SPACE) { if (down) type(" "); return true; }
        }
        return super.dispatchKeyEvent(e);
    }

    private void move(View f, int dir) {
        int ki = keys.indexOf(f);
        if (f == backB) { if (dir == FOCUS_DOWN) field.requestFocus(); return; }
        if (f == field) {
            if (dir == FOCUS_UP) backB.requestFocus();
            else if (dir == FOCUS_DOWN) keys.get(0).requestFocus();
            else if (dir == FOCUS_RIGHT && !rows.isEmpty()) focusRow(0, 0);
            else if (dir == FOCUS_LEFT || dir == FOCUS_RIGHT) {
                int s = field.getSelectionStart();
                field.setSelection(Math.max(0, Math.min(field.length(), s + (dir == FOCUS_LEFT ? -1 : 1))));
            }
            return;
        }
        if (ki >= 0) {
            int r = ki < 36 ? ki / 6 : 6, c = ki < 36 ? ki % 6 : (ki - 36) * 2; // the last row: three wide keys
            if (dir == FOCUS_UP) { if (r == 0) field.requestFocus(); else keys.get(r == 6 ? 30 + Math.min(5, c) : (r - 1) * 6 + c).requestFocus(); }
            else if (dir == FOCUS_DOWN) { if (r == 5) keys.get(36 + Math.min(2, c / 2)).requestFocus(); else if (r < 5) keys.get((r + 1) * 6 + c).requestFocus(); }
            else if (dir == FOCUS_LEFT) { if (r < 6 && c > 0) keys.get(ki - 1).requestFocus(); else if (r == 6 && ki > 36) keys.get(ki - 1).requestFocus(); }
            else {
                boolean edge = r < 6 ? c == 5 : ki == 38;
                if (!edge) keys.get(ki + 1).requestFocus();
                else if (!rows.isEmpty()) focusRow(Math.min(rows.size() - 1, r * rows.size() / 7), 0);
            }
            return;
        }
        for (int r = 0; r < rows.size(); r++) {
            int i = rows.get(r).indexOf(f);
            if (i < 0) continue;
            if (dir == FOCUS_LEFT) { if (i > 0) focusRow(r, i - 1); else keys.get(Math.min(5, r * 2) * 6 + 5).requestFocus(); }
            else if (dir == FOCUS_RIGHT) { if (i + 1 < rows.get(r).size()) focusRow(r, i + 1); }
            else if (dir == FOCUS_UP) { if (r > 0) focusRow(r - 1, closest(r, i, r - 1)); else backB.requestFocus(); }
            else if (r + 1 < rows.size()) focusRow(r + 1, closest(r, i, r + 1));
            return;
        }
        focusMain();
    }

    /** the item in row `to` nearest, on screen, to item i of row `from` */
    private int closest(int from, int i, int to) {
        View a = rows.get(from).get(i);
        int[] la = new int[2];
        a.getLocationOnScreen(la);
        int cx = la[0] + a.getWidth() / 2, best = 0, bd = Integer.MAX_VALUE;
        ArrayList<View> r = rows.get(to);
        for (int k = 0; k < r.size(); k++) {
            int[] lb = new int[2];
            r.get(k).getLocationOnScreen(lb);
            int d = Math.abs(lb[0] + r.get(k).getWidth() / 2 - cx);
            if (d < bd) { bd = d; best = k; }
        }
        return best;
    }

    private void focusRow(int r, int i) {
        if (r < 0 || r >= rows.size() || rows.get(r).isEmpty()) return;
        View v = rows.get(r).get(Math.max(0, Math.min(i, rows.get(r).size() - 1)));
        v.requestFocus();
        HorizontalScrollView hs = rowScroll.get(r);
        int x = v.getLeft(), w = hs.getWidth();
        if (x - px(20) < hs.getScrollX()) hs.smoothScrollTo(Math.max(0, x - px(20)), 0);
        else if (v.getRight() + px(20) > hs.getScrollX() + w) hs.smoothScrollTo(v.getRight() + px(20) - w, 0);
        int top = hs.getTop(), bot = hs.getBottom();
        // keep the section's title in view too
        int idx = results.indexOfChild(hs);
        if (idx > 0) top = results.getChildAt(idx - 1).getTop();
        int y = scroll.getScrollY(), h = scroll.getHeight();
        if (top < y) scroll.smoothScrollTo(0, top);
        else if (bot > y + h) scroll.smoothScrollTo(0, bot - h);
    }

    private static boolean isIn(View v, View parent) {
        for (Object p = v.getParent(); p instanceof View; p = ((View) p).getParent()) if (p == parent) return true;
        return false;
    }

    private void showKeys() {
        field.setShowSoftInputOnFocus(true);
        field.requestFocus();
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
    }
    private void hideKeys() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(field.getWindowToken(), 0);
        field.setShowSoftInputOnFocus(false);
    }

    private void send(String ev, String a) {
        if (ev.equals("back") || ev.equals("open")) hideKeys();
        if (ev.equals("open")) lastOpen = findFocus();
        host.js("window.nativeSrch&&nativeSrch(" + JSONObject.quote(ev) + "," + JSONObject.quote(a) + ")");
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
    @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); ui.removeCallbacks(tick); ui.removeCallbacks(doSend); }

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
        hint.setTextColor(muted);
        StateListDrawable fs = new StateListDrawable();
        fs.addState(new int[]{android.R.attr.state_focused}, box(panel2, acc, 14, 2));
        fs.addState(new int[]{}, box(panel, line, 14, 1.5f));
        field.setBackground(fs);
        field.setTextColor(ink);
        field.setHintTextColor(muted);
        View si = ((View) field.getParent()).findViewWithTag("sic");
        if (si instanceof Icons.View24) ((Icons.View24) si).color(acc);
        for (View k : keys) styleKey((TextView) k);
    }

    private TextView keyView(String s) {
        TextView t = text(getContext(), s, 14, ink, true);
        t.setGravity(Gravity.CENTER);
        t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        t.setFocusable(true);
        t.setClickable(true);
        styleKey(t);
        return t;
    }
    private void styleKey(TextView t) {
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 9, 0));
        st.addState(new int[]{}, box(panel, line, 9, 1));
        t.setBackground(st);
        t.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{on, ink}));
    }
    private TextView chip(String s) {
        TextView t = text(getContext(), s, 12.5f, ink, true);
        t.setGravity(Gravity.CENTER);
        t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        t.setPadding(px(16), 0, px(16), 0);
        t.setFocusable(true);
        t.setClickable(true);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 18, 0));
        st.addState(new int[]{}, box(panel, line, 18, 1));
        t.setBackground(st);
        t.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{on, ink}));
        return t;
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
