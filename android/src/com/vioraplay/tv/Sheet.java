package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/**
 * One small window over the TV screens, drawn by Android: a title, some text, a list of choices, a box to
 * type in (PIN, message, phone) and buttons. The page says what is in it and what each button does; this
 * window only shows it and sends back what was pressed (and what was typed).
 */
final class Sheet extends FrameLayout {

    interface Host {
        void js(String code);
        void closed();
    }

    private final Host host;
    private final float u;
    private int bg, panel, panel2, line, ink, muted, acc, on;
    private final LinearLayout box;
    private int id;
    private boolean lock;
    private EditText input;
    private final ArrayList<View> order = new ArrayList<>(); // what takes the focus, top to bottom
    private View back; // the view the focus comes back to when this window closes

    Sheet(Context c, Host host) {
        super(c);
        this.host = host;
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        // a TV: sized to the 960-wide screen; a phone held upright: the window takes most of its width
        u = dm.widthPixels < dm.heightPixels ? dm.widthPixels / 440f : dm.widthPixels / 960f;
        setBackgroundColor(Color.argb(175, 0, 0, 0));
        setClickable(true);
        setVisibility(GONE);
        box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(22), px(20), px(22), px(20));
        addView(box, new LayoutParams(px(400), -2, Gravity.CENTER));
    }

    boolean shown() { return getVisibility() == VISIBLE; }

    void show(String json, View focusBack) {
        JSONObject j;
        try { j = new JSONObject(json); } catch (Exception e) { return; }
        if (!shown()) back = focusBack;
        id = j.optInt("id");
        lock = j.optBoolean("lock");
        colors(j.optJSONObject("col"));
        box.removeAllViews();
        order.clear();
        input = null;
        box.setBackground(box(panel, line, 20, 1));
        boolean wide = j.optBoolean("wide") || j.optInt("wide") == 1 || j.has("input") && "area".equals(j.optJSONObject("input").optString("kind"));
        ((LayoutParams) box.getLayoutParams()).width = px(wide ? 480 : 400);
        Context c = getContext();

        String ic = j.optString("icon", "");
        if (!ic.isEmpty()) {
            FrameLayout ib = new FrameLayout(c);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(acc);
            ib.setBackground(g);
            ib.addView(new Icons.View24(c, ic, on), new LayoutParams(px(22), px(22), Gravity.CENTER));
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(px(44), px(44));
            il.gravity = Gravity.CENTER_HORIZONTAL;
            il.bottomMargin = px(12);
            box.addView(ib, il);
        }
        String title = j.optString("title", "");
        if (!title.isEmpty()) {
            TextView h = text(title, 17, ink, true);
            if (!ic.isEmpty()) { h.setGravity(Gravity.CENTER); h.setTextAlignment(TEXT_ALIGNMENT_GRAVITY); }
            box.addView(h, new LinearLayout.LayoutParams(-1, -2));
        }
        String body = j.optString("body", "");
        if (!body.isEmpty()) {
            ScrollView sv = new ScrollView(c);
            sv.setVerticalScrollBarEnabled(true);
            TextView b = text(body, 13, muted, false);
            b.setLineSpacing(0, 1.25f);
            if (!ic.isEmpty()) { b.setGravity(Gravity.CENTER); b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY); }
            sv.addView(b);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.topMargin = px(title.isEmpty() ? 0 : 10);
            box.addView(sv, bl);
            // a long text scrolls: it can take the focus so the arrows move it
            sv.post(new Runnable() { @Override public void run() {
                int max = px(250);
                if (sv.getHeight() > max) { sv.getLayoutParams().height = max; sv.requestLayout(); }
                if (sv.getChildAt(0).getHeight() > max) { sv.setFocusable(true); sv.setBackground(null); }
            } });
        }
        String meta = j.optString("meta", "");
        if (!meta.isEmpty()) {
            TextView m = text(meta, 11, muted, false);
            m.setPadding(0, px(8), 0, 0);
            box.addView(m);
        }

        JSONArray opts = j.optJSONArray("opts");
        if (opts != null) for (int i = 0; i < opts.length(); i++) {
            JSONObject o = opts.optJSONObject(i);
            if (o == null) continue;
            final String v = o.optString("v");
            View r = option(o.optString("l"), o.optBoolean("on"));
            r.setOnClickListener(new OnClickListener() { @Override public void onClick(View x) { send("opt", v); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(42));
            lp.topMargin = px(i == 0 ? 14 : 6);
            box.addView(r, lp);
            order.add(r);
        }

        JSONObject in = j.optJSONObject("input");
        if (in != null) {
            final String kind = in.optString("kind", "text");
            input = Fonts.tv(new EditText(c));
            input.setTextColor(ink);
            input.setHintTextColor(muted);
            input.setHint(in.optString("ph", ""));
            input.setText(in.optString("val", ""));
            input.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(kind.equals("pin") ? 22 : 14));
            input.setPadding(px(14), px(10), px(14), px(10));
            int max = in.optInt("max", kind.equals("pin") ? 4 : 200);
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
            StateListDrawable st = new StateListDrawable();
            st.addState(new int[]{android.R.attr.state_focused}, box(panel2, acc, 12, 2));
            st.addState(new int[]{}, box(panel2, line, 12, 1.5f));
            input.setBackground(st);
            int h = px(46);
            if (kind.equals("pin")) {
                input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                input.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
                input.setGravity(Gravity.CENTER);
                input.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
                input.setLetterSpacing(0.6f);
                input.setTypeface(Fonts.bold());
                h = px(54);
            } else if (kind.equals("tel")) {
                input.setInputType(InputType.TYPE_CLASS_PHONE);
                input.setTextDirection(TEXT_DIRECTION_LTR);
            } else if (kind.equals("area")) {
                input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                input.setGravity(Gravity.TOP | Gravity.START);
                input.setMinLines(4);
                h = px(120);
            } else input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            input.setSingleLine(!kind.equals("area"));
            input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) {
                    hideKeys();
                    int i = order.indexOf(input);
                    if (i >= 0 && i + 1 < order.size()) order.get(order.size() - 1).requestFocus();
                    return true;
                }
            });
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(-1, h);
            il.topMargin = px(14);
            box.addView(input, il);
            order.add(input);
        }

        JSONArray btns = j.optJSONArray("btns");
        int n = btns == null ? 0 : btns.length();
        LinearLayout row = null;
        for (int i = 0; i < n; i++) {
            JSONObject b = btns.optJSONObject(i);
            if (b == null) continue;
            final String k = b.optString("k");
            TextView bt = button(b.optString("l"), b.optString("s", ""), b.optString("ic", ""));
            bt.setOnClickListener(new OnClickListener() { @Override public void onClick(View x) { send(k, input == null ? "" : input.getText().toString()); } });
            if (n == 2) {
                // two buttons side by side
                if (row == null) {
                    row = new LinearLayout(c);
                    LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(44));
                    rl.topMargin = px(16);
                    box.addView(row, rl);
                }
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, -1, 1);
                if (i > 0) bl.setMarginStart(px(10));
                row.addView(bt, bl);
            } else {
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, px(44));
                bl.topMargin = px(i == 0 ? 16 : 8);
                box.addView(bt, bl);
            }
            order.add(bt);
        }

        String foot = j.optString("foot", "");
        if (!foot.isEmpty()) {
            TextView f = text(foot, 11.5f, muted, false);
            f.setGravity(Gravity.CENTER);
            f.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            f.setPadding(0, px(12), 0, 0);
            box.addView(f, new LinearLayout.LayoutParams(-1, -2));
        }

        setVisibility(VISIBLE);
        bringToFront();
        // the first thing to answer: the current choice, the box to type in, or the main button
        View first = null;
        if (opts != null) for (int i = 0; i < opts.length(); i++) if (opts.optJSONObject(i) != null && opts.optJSONObject(i).optBoolean("on")) first = order.get(i);
        if (first == null && input != null) first = input;
        if (first == null) for (int i = 0; i < n; i++) if ("p".equals(btns.optJSONObject(i).optString("s"))) first = order.get(order.size() - n + i);
        if (first == null && !order.isEmpty()) first = order.get(0);
        if (first != null) first.requestFocus();
        else requestFocus();
    }

    void hide() {
        if (!shown()) return;
        hideKeys();
        setVisibility(GONE);
        box.removeAllViews();
        order.clear();
        input = null;
        View b = back;
        back = null;
        if (b != null && b.isAttachedToWindow() && b.getVisibility() == VISIBLE) b.requestFocus();
        host.closed();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (!down && !lock) { send("close", ""); hide(); }
            return true;
        }
        View f = findFocus();
        if (f == input && input != null && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER)) {
            if (!down) showKeys();
            return true;
        }
        int dir = k == KeyEvent.KEYCODE_DPAD_UP ? FOCUS_UP : k == KeyEvent.KEYCODE_DPAD_DOWN ? FOCUS_DOWN
                : k == KeyEvent.KEYCODE_DPAD_LEFT ? FOCUS_LEFT : k == KeyEvent.KEYCODE_DPAD_RIGHT ? FOCUS_RIGHT : 0;
        if (dir != 0) {
            if (down) {
                if (f instanceof ScrollView && (dir == FOCUS_UP || dir == FOCUS_DOWN)) {
                    ScrollView sv = (ScrollView) f;
                    int y = sv.getScrollY(), max = sv.getChildAt(0).getHeight() - sv.getHeight();
                    if (dir == FOCUS_DOWN && y < max) { sv.smoothScrollBy(0, px(60)); return true; }
                    if (dir == FOCUS_UP && y > 0) { sv.smoothScrollBy(0, -px(60)); return true; }
                }
                View nx = android.view.FocusFinder.getInstance().findNextFocus(box, f, dir);
                if (nx != null) nx.requestFocus(dir);
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void send(String k, String v) {
        host.js("window.nativeSheet&&nativeSheet(" + id + "," + JSONObject.quote(k) + "," + JSONObject.quote(v) + ")");
    }

    private void showKeys() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null && input != null) { input.requestFocus(); im.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT); }
    }
    private void hideKeys() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(getWindowToken(), 0);
    }

    /* ================= drawing ================= */
    private View option(String label, boolean sel) {
        LinearLayout r = new LinearLayout(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(14), 0, px(14), 0);
        r.setFocusable(true);
        r.setClickable(true);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 11, 0));
        st.addState(new int[]{}, box(panel2, sel ? acc : line, 11, sel ? 1.5f : 1));
        r.setBackground(st);
        TextView t = text(label, 13.5f, ink, true);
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

    private TextView button(String s, String style, String icon) {
        TextView b = text(s, 14, ink, true);
        b.setGravity(Gravity.CENTER);
        b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.setFocusable(true);
        b.setClickable(true);
        int red = Color.parseColor("#ff7b86");
        boolean p = style.equals("p"), d = style.equals("d");
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(d ? red : acc, Color.WHITE, 11, p || d ? 2 : 0));
        st.addState(new int[]{}, p ? box(acc, 0, 11, 0) : box(panel2, d ? red : line, 11, 1));
        b.setBackground(st);
        int fg = p ? on : d ? red : ink;
        b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{d ? Color.parseColor("#2b0610") : on, fg}));
        return b;
    }

    private void colors(JSONObject col) {
        bg = col(col, "bg", "#0b0f2a"); panel = col(col, "panel", "#141a3d"); panel2 = col(col, "panel2", "#1b2350");
        line = col(col, "line", "#2c3570"); ink = col(col, "ink", "#f3f4ff"); muted = col(col, "muted", "#a6acd2");
        acc = col(col, "acc", "#f5c542"); on = col(col, "on", "#1a1200");
    }
    private int px(float units) { return Math.round(units * u); }
    private static int col(JSONObject o, String k, String def) {
        try { String v = o == null ? "" : o.optString(k, "").trim(); return Color.parseColor(v.isEmpty() ? def : v); }
        catch (Exception e) { return Color.parseColor(def); }
    }
    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = Fonts.tv(new TextView(getContext()));
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        if (bold) t.setTypeface(Fonts.bold());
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
