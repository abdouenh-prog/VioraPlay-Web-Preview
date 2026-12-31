package com.vioraplay.tv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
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

import org.json.JSONObject;

/**
 * What the phone's sign-in, settings, search and loading screens share: the size unit, the colours the page
 * sends, the words, and a sheet that rises from the bottom with a short list to choose from.
 */
abstract class PhoneScreen extends NatScreen {
    interface Pick { void done(int i); }

    final float u;
    JSONObject L = new JSONObject();
    int bg, panel, panel2, line, ink, muted, acc, on;
    private FrameLayout sheet;
    private LinearLayout sheetBox, sheetList;
    private TextView sheetTitle;

    PhoneScreen(Context c) {
        super(c);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        u = Math.min(dm.widthPixels, dm.heightPixels) / 360f;
        colors(null);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
    }

    /** BACK on the phone: a sheet first, then the screen's own steps. */
    abstract void back();

    /** The page's JSON: colours and words; true when it could be read. */
    JSONObject read(String json) {
        try {
            JSONObject j = new JSONObject(json);
            colors(j.optJSONObject("col"));
            L = j.optJSONObject("L") != null ? j.optJSONObject("L") : new JSONObject();
            return j;
        } catch (Exception e) { return null; }
    }

    void colors(JSONObject o) {
        bg = col(o, "bg", "#0b0f2a"); panel = col(o, "panel", "#141a3d"); panel2 = col(o, "panel2", "#1b2350");
        line = col(o, "line", "#2c3570"); ink = col(o, "ink", "#f3f4ff"); muted = col(o, "muted", "#a6acd2");
        acc = col(o, "acc", "#f5c542"); on = col(o, "on", "#1a1200");
    }

    /** The page's dark background with a soft light at the top. */
    Drawable backdrop() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{panel2, bg, bg});
        return g;
    }

    /* ================= the sheet ================= */
    boolean sheetShown() { return sheet != null && sheet.getVisibility() == VISIBLE; }

    void openPick(String title, String[] labels, String[] dots, int sel, final Pick done) {
        Context c = getContext();
        hideKeys();
        if (sheet == null) {
            sheet = new FrameLayout(c);
            sheet.setBackgroundColor(0x99000000);
            sheet.setClickable(true);
            sheet.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeSheet(); } });
            addView(sheet, new LayoutParams(-1, -1));
            sheetBox = new LinearLayout(c);
            sheetBox.setOrientation(LinearLayout.VERTICAL);
            sheetBox.setClickable(true);
            sheetBox.setPadding(px(18), px(10), px(18), px(18));
            sheet.addView(sheetBox, new LayoutParams(-1, -2, Gravity.BOTTOM));
            View grip = new View(c);
            grip.setBackground(box(line, 0, 3, 0));
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(px(40), px(5));
            gl.gravity = Gravity.CENTER_HORIZONTAL;
            gl.bottomMargin = px(14);
            sheetBox.addView(grip, gl);
            sheetTitle = text(c, "", 17, ink, true);
            sheetTitle.setPadding(px(4), 0, 0, px(10));
            sheetBox.addView(sheetTitle);
            ScrollView sc = new ScrollView(c);
            sheetList = new LinearLayout(c);
            sheetList.setOrientation(LinearLayout.VERTICAL);
            sc.addView(sheetList);
            sheetBox.addView(sc, new LinearLayout.LayoutParams(-1, -2));
        }
        float r = px(22);
        GradientDrawable g = new GradientDrawable();
        g.setColor(panel);
        g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheetBox.setBackground(g);
        sheetTitle.setText(title);
        sheetTitle.setTextColor(ink);
        sheetTitle.setGravity(Gravity.START);
        sheetTitle.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        sheetTitle.setPadding(px(4), 0, 0, px(10));
        sheetList.removeAllViews();
        for (int i = 0; i < labels.length; i++) {
            final int at = i;
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(14), 0, px(14), 0);
            row.setBackground(box(i == sel ? panel2 : 0, i == sel ? acc : 0, 14, i == sel ? 1.2f : 0));
            if (dots != null && dots[i] != null && !dots[i].isEmpty()) {
                View d = new View(c);
                GradientDrawable dg = new GradientDrawable();
                dg.setShape(GradientDrawable.OVAL);
                try { dg.setColor(Color.parseColor(dots[i])); } catch (Exception e) { dg.setColor(acc); }
                d.setBackground(dg);
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(px(16), px(16));
                dl.rightMargin = px(12);
                row.addView(d, dl);
            }
            TextView t = text(c, labels[i], 15, ink, i == sel);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            if (i == sel) row.addView(new Icons.View24(c, "check", acc), new LinearLayout.LayoutParams(px(20), px(20)));
            row.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeSheet(); done.done(at); } });
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(50));
            rl.bottomMargin = px(4);
            sheetList.addView(row, rl);
        }
        sheet.setVisibility(VISIBLE);
        sheet.bringToFront();
        sheetBox.setTranslationY(px(300));
        sheetBox.animate().translationY(0).setDuration(180).start();
    }

    /** Yes / no, as a sheet: the question and two buttons. */
    void ask(String q, String yes, String no, final Runnable ok) {
        openPick(q, new String[0], null, -1, null);
        // the same look as "Do you want to leave the app?": the question in the middle, No and Yes side by side
        Context c = getContext();
        sheetTitle.setGravity(Gravity.CENTER);
        sheetTitle.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        sheetTitle.setPadding(0, px(4), 0, px(4));
        LinearLayout row = new LinearLayout(c);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(48));
        rl.topMargin = px(18);
        rl.bottomMargin = px(6);
        sheetList.addView(row, rl);
        TextView n = text(c, no, 15, ink, true), y = text(c, yes, 15, on, true);
        for (TextView t : new TextView[]{n, y}) {
            t.setGravity(Gravity.CENTER);
            t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            t.setClickable(true);
            t.setFocusable(true);
        }
        n.setBackground(box(panel2, line, 14, 1));
        y.setBackground(box(acc, 0, 14, 0));
        row.addView(n, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams yl = new LinearLayout.LayoutParams(0, -1, 1);
        yl.setMarginStart(px(12));
        row.addView(y, yl);
        n.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeSheet(); } });
        y.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeSheet(); ok.run(); } });
    }

    void closeSheet() {
        if (sheet != null) sheet.setVisibility(GONE);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP) { if (sheetShown()) closeSheet(); else back(); }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /* ================= small parts ================= */
    void hideKeys() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(getWindowToken(), 0);
        View f = findFocus();
        if (f instanceof EditText) f.clearFocus();
    }

    void showKeys(final EditText e) {
        e.requestFocus();
        e.postDelayed(new Runnable() { @Override public void run() {
            InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(e, 0);
        } }, 120);
    }

    /** A round button with a line icon. */
    FrameLayout roundIcon(Context c, String icon, int fill, int stroke, int color, float size) {
        FrameLayout b = new FrameLayout(c);
        b.setBackground(circle(fill, stroke));
        b.setClickable(true);
        b.addView(new Icons.View24(c, icon, color), new LayoutParams(px(size * 0.5f), px(size * 0.5f), Gravity.CENTER));
        return b;
    }

    /** The big yellow button (filled) or its outlined twin. */
    TextView button(Context c, String s, boolean filled) {
        TextView b = text(c, s, 15.5f, filled ? on : ink, true);
        b.setGravity(Gravity.CENTER);
        b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.setBackground(filled ? box(acc, 0, 16, 0) : box(0, line, 16, 1.2f));
        b.setClickable(true);
        return b;
    }

    EditText field(Context c, String hint, boolean pass) {
        EditText e = Fonts.tv(new EditText(c));
        e.setSingleLine(true);
        e.setHint(hint);
        e.setHintTextColor(muted);
        e.setTextColor(ink);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(14.5f));
        e.setPadding(px(16), 0, px(16), 0);
        e.setIncludeFontPadding(false);
        e.setBackground(box(panel, line, 14, 1));
        e.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        if (pass) { e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD); e.setTypeface(Fonts.reg()); }
        else e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        return e;
    }

    TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView x = Fonts.tv(new TextView(c));
        x.setText(s);
        x.setTextColor(color);
        x.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        if (bold) x.setTypeface(Fonts.bold());
        x.setIncludeFontPadding(false);
        x.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        return x;
    }

    /** Text in the middle of its line. */
    <T extends TextView> T center(T t) {
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        return t;
    }

    Drawable circle(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        if (stroke != 0) g.setStroke(Math.max(1, px(1.2f)), stroke);
        return g;
    }

    Drawable box(int fill, int stroke, float radius, float strokeW) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radius));
        if (strokeW > 0 && stroke != 0) g.setStroke(Math.max(1, px(strokeW)), stroke);
        return g;
    }

    /** Lighter or darker by a share (−1 … 1). */
    static int shade(int c, float k) {
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        if (k > 0) { r += (255 - r) * k; g += (255 - g) * k; b += (255 - b) * k; }
        else { r *= 1 + k; g *= 1 + k; b *= 1 + k; }
        return Color.argb(Color.alpha(c), r, g, b);
    }

    int px(float units) { return Math.round(units * u); }
    String s(String k, String def) { String v = L.optString(k, ""); return v.isEmpty() ? def : v; }
    static int col(JSONObject o, String k, String def) {
        try { String v = o == null ? "" : o.optString(k, "").trim(); return Color.parseColor(v.isEmpty() ? def : v); }
        catch (Exception e) { return Color.parseColor(def); }
    }
    Activity act() { return getContext() instanceof Activity ? (Activity) getContext() : null; }
}
