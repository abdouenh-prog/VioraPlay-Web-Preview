package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * The TV sign-in screen, drawn by Android: a QR code for the phone on one side (the customer page, where the
 * customer adds their own list and links this TV), and on the other the 6-digit code, then the M3U link,
 * the Xtream login, the Device ID and the free trial. The page still does the signing in.
 */
final class LoginScreen extends NatScreen {

    interface Host {
        void js(String code);
        void exit();
    }

    private final Host host;
    private final float u;
    private JSONObject L = new JSONObject();
    private int bg, panel, panel2, line, ink, muted, acc, on;

    private final LinearLayout body, left, form, own, langs, ownTabs;
    private final View divider;
    private final TextView orDot, qrT, qrP, qrU, actH, actP, err, activateB, devText, ownH, ownSafe, ownLoadB, tabM, tabX;
    private final TextView devB, m3uB, xtB, trialB;
    private final LinearLayout altRow;
    private final TextView[] box = new TextView[6];
    private final EditText codeIn, nameIn, urlIn, srvIn, userIn, passIn;
    private final LinearLayout m3uBox, xtBox;
    private final Qr qr;
    private boolean busy;
    private String ownMode = "m3u";
    private boolean okM, okX;

    LoginScreen(Context c, Host host) {
        super(c);
        this.host = host;
        u = c.getResources().getDisplayMetrics().widthPixels / 960f;
        colors(null);
        setClickable(true);
        setFocusable(false);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(34), 0, px(34), 0);
        addView(col, new LayoutParams(-1, -1));

        /* top: the name and the languages */
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(top, new LinearLayout.LayoutParams(-1, px(76)));
        ImageView logo = new ImageView(c);
        logo.setImageResource(R.mipmap.ic_launcher);
        top.addView(logo, new LinearLayout.LayoutParams(px(32), px(32)));
        TextView name = text(c, "VioraPlayer", 20, Color.WHITE, true);
        name.setPadding(px(10), 0, 0, 0);
        top.addView(name);
        top.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
        langs = new LinearLayout(c);
        langs.setPadding(px(3), px(3), px(3), px(3));
        top.addView(langs);
        String[][] ls = {{"en", "EN"}, {"ar", "عربي"}, {"fr", "FR"}};
        for (final String[] l : ls) {
            TextView b = text(c, l[1], 11.5f, Color.WHITE, true);
            b.setTag(l[0]);
            b.setGravity(Gravity.CENTER);
            b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            b.setPadding(px(11), 0, px(11), 0);
            b.setFocusable(true);
            b.setClickable(true);
            b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("lang", l[0]); } });
            langs.addView(b, new LinearLayout.LayoutParams(-2, px(26)));
        }

        /* the two halves */
        body = new LinearLayout(c);
        body.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        body.addView(left, new LinearLayout.LayoutParams(0, -2, 0.82f));
        qr = new Qr(c);
        left.addView(qr, new LinearLayout.LayoutParams(px(200), px(200)));
        qrT = text(c, "", 17, Color.WHITE, true);
        qrT.setGravity(Gravity.CENTER);
        qrT.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        LinearLayout.LayoutParams ql = new LinearLayout.LayoutParams(-1, -2);
        ql.topMargin = px(16);
        left.addView(qrT, ql);
        qrP = text(c, "", 12.5f, Color.WHITE, false);
        qrP.setGravity(Gravity.CENTER);
        qrP.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        qrP.setLineSpacing(px(3), 1f);
        qrP.setPadding(px(20), px(7), px(20), 0);
        left.addView(qrP, new LinearLayout.LayoutParams(-1, -2));
        qrU = text(c, "", 13.5f, Color.WHITE, true);
        qrU.setGravity(Gravity.CENTER);
        qrU.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        qrU.setPadding(0, px(9), 0, 0);
        left.addView(qrU, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout mid = new FrameLayout(c);
        body.addView(mid, new LinearLayout.LayoutParams(px(70), px(330)));
        divider = new View(c);
        mid.addView(divider, new LayoutParams(Math.max(1, px(1)), -1, Gravity.CENTER));
        orDot = text(c, "", 10.5f, Color.WHITE, true);
        orDot.setGravity(Gravity.CENTER);
        orDot.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        mid.addView(orDot, new LayoutParams(px(34), px(34), Gravity.CENTER));

        FrameLayout right = new FrameLayout(c);
        body.addView(right, new LinearLayout.LayoutParams(0, -2, 1f));

        /* ---- the code ---- */
        form = new LinearLayout(c);
        form.setOrientation(LinearLayout.VERTICAL);
        right.addView(form, new LayoutParams(-1, -2));
        actH = text(c, "", 22, Color.WHITE, true);
        form.addView(actH);
        actP = text(c, "", 13, Color.WHITE, false);
        actP.setPadding(0, px(7), 0, px(18));
        form.addView(actP);
        FrameLayout boxes = new FrameLayout(c);
        form.addView(boxes, new LinearLayout.LayoutParams(-2, px(60)));
        boxes.setLayoutDirection(LAYOUT_DIRECTION_LTR); // a code reads left to right in every language
        LinearLayout brow = new LinearLayout(c);
        boxes.addView(brow, new LayoutParams(-2, -1));
        for (int i = 0; i < 6; i++) {
            TextView b = text(c, "", 27, Color.WHITE, true);
            b.setGravity(Gravity.CENTER);
            b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(px(50), -1);
            if (i > 0) bl.setMarginStart(px(9));
            brow.addView(b, bl);
            box[i] = b;
        }
        codeIn = Fonts.tv(new EditText(c));
        codeIn.setBackground(null);
        codeIn.setTextColor(Color.TRANSPARENT);
        codeIn.setCursorVisible(false);
        codeIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        codeIn.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        codeIn.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        codeIn.setSingleLine(true);
        codeIn.setLongClickable(false);
        boxes.addView(codeIn, new LayoutParams(-1, -1));
        codeIn.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable s) {
                paintBoxes();
                if (s.length() > 0) setErr("");
                if (s.length() == 6) activateB.requestFocus();
            }
        });
        codeIn.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean f) { paintBoxes(); } });
        codeIn.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { activateB.requestFocus(); goCode(); return true; }
        });

        activateB = button(c, "", true);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, px(46));
        al.topMargin = px(16);
        form.addView(activateB, al);
        activateB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { goCode(); } });

        altRow = new LinearLayout(c);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(42));
        rl.topMargin = px(10);
        form.addView(altRow, rl);
        m3uB = alt(c, "🔗");
        m3uB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { openOwn("m3u"); } });
        xtB = alt(c, "🖥");
        xtB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { openOwn("xt"); } });
        devB = alt(c, "🆔");
        devB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (!busy) { busy(true); send("dev", ""); } } });

        trialB = text(c, "", 14, Color.WHITE, true);
        trialB.setGravity(Gravity.CENTER_VERTICAL);
        trialB.setPadding(px(16), 0, px(16), 0);
        trialB.setFocusable(true);
        trialB.setClickable(true);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, px(44));
        tl.topMargin = px(12);
        form.addView(trialB, tl);
        trialB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (!busy) { busy(true); send("trial", ""); } } });

        err = text(c, "", 12.5f, Color.parseColor("#ff7b86"), true);
        err.setLineSpacing(px(2), 1f);
        err.setPadding(0, px(12), 0, 0);
        form.addView(err);

        /* ---- the customer's own list: M3U link or Xtream login ---- */
        own = new LinearLayout(c);
        own.setOrientation(LinearLayout.VERTICAL);
        own.setVisibility(GONE);
        right.addView(own, new LayoutParams(-1, -2));
        ownH = text(c, "", 21, Color.WHITE, true);
        own.addView(ownH);
        ownTabs = new LinearLayout(c);
        LinearLayout.LayoutParams otl = new LinearLayout.LayoutParams(-2, px(32));
        otl.topMargin = px(12);
        own.addView(ownTabs, otl);
        tabM = tab(c);
        tabM.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { ownTab("m3u"); } });
        tabX = tab(c);
        tabX.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { ownTab("xt"); } });
        nameIn = field(c, own, false);
        m3uBox = new LinearLayout(c);
        m3uBox.setOrientation(LinearLayout.VERTICAL);
        own.addView(m3uBox);
        urlIn = field(c, m3uBox, true);
        urlIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        xtBox = new LinearLayout(c);
        xtBox.setOrientation(LinearLayout.VERTICAL);
        own.addView(xtBox);
        srvIn = field(c, xtBox, true);
        srvIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout up = new LinearLayout(c);
        xtBox.addView(up);
        userIn = field(c, up, true);
        ((LinearLayout.LayoutParams) userIn.getLayoutParams()).width = 0;
        ((LinearLayout.LayoutParams) userIn.getLayoutParams()).weight = 1;
        passIn = field(c, up, true);
        ((LinearLayout.LayoutParams) passIn.getLayoutParams()).width = 0;
        ((LinearLayout.LayoutParams) passIn.getLayoutParams()).weight = 1;
        ((LinearLayout.LayoutParams) passIn.getLayoutParams()).setMarginStart(px(10));
        passIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passIn.setTypeface(Fonts.reg());
        ownLoadB = button(c, "", true);
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, px(46));
        ol.topMargin = px(16);
        own.addView(ownLoadB, ol);
        ownLoadB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { goOwn(); } });
        ownSafe = text(c, "", 11.5f, Color.WHITE, false);
        ownSafe.setPadding(0, px(10), 0, 0);
        ownSafe.setLineSpacing(px(2), 1f);
        own.addView(ownSafe);

        /* bottom: this TV's Device ID */
        devText = text(c, "", 12, Color.WHITE, false);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, px(48));
        devText.setGravity(Gravity.CENTER_VERTICAL);
        devText.setFocusable(true);
        devText.setClickable(true);
        devText.setPadding(px(12), 0, px(12), 0);
        devText.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("copy", ""); } });
        col.addView(devText, dl);

        paint();
    }

    /* ================= what the page sends ================= */
    void update(String json) {
        JSONObject j;
        try { j = new JSONObject(json); } catch (Exception e) { return; }
        L = j.optJSONObject("L") != null ? j.optJSONObject("L") : new JSONObject();
        colors(j.optJSONObject("col"));
        boolean rtl = j.optBoolean("rtl");
        setLayoutDirection(rtl ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        String lang = j.optString("lang", "en");
        for (int i = 0; i < langs.getChildCount(); i++) {
            TextView b = (TextView) langs.getChildAt(i);
            boolean cur = lang.equals(b.getTag());
            StateListDrawable st = new StateListDrawable();
            st.addState(new int[]{android.R.attr.state_focused}, box(Color.WHITE, 0, 13, 0));
            st.addState(new int[]{}, cur ? box(acc, 0, 13, 0) : box(Color.TRANSPARENT, 0, 13, 0));
            b.setBackground(st);
            b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{Color.BLACK, cur ? on : muted}));
        }
        String qrBits = j.optString("qr", "");
        boolean hasQr = qrBits.length() > 20;
        qr.set(j.optInt("qrN", 0), qrBits);
        left.setVisibility(hasQr ? VISIBLE : GONE);
        divider.getParent();
        ((View) divider.getParent()).setVisibility(hasQr ? VISIBLE : GONE);
        body.setPadding(hasQr ? 0 : px(190), 0, hasQr ? 0 : px(190), 0);
        qrT.setText(s("qrT", ""));
        qrP.setText(s("qrP", ""));
        qrU.setText(j.optString("qrU", ""));
        orDot.setText(s("or", "OR"));

        boolean code = j.optBoolean("code", true);
        actH.setText(s("actH", ""));
        actP.setText(s(code ? "actP" : "actPNo", ""));
        ((View) codeIn.getParent()).setVisibility(code ? VISIBLE : GONE);
        activateB.setVisibility(code ? VISIBLE : GONE);
        activateB.setText("🔑  " + s("activate", "Activate"));
        okM = j.optBoolean("m3u");
        okX = j.optBoolean("xt");
        boolean dev = j.optBoolean("dev");
        m3uB.setText("🔗  " + s("m3u", "M3U"));
        xtB.setText("🖥  " + s("xt", "Xtream"));
        devB.setText("🆔  " + s("devBtn", "Device ID"));
        m3uB.setVisibility(okM ? VISIBLE : GONE);
        xtB.setVisibility(okX ? VISIBLE : GONE);
        devB.setVisibility(dev ? VISIBLE : GONE);
        boolean first = true;
        for (int i = 0; i < altRow.getChildCount(); i++) {
            View v = altRow.getChildAt(i);
            if (v.getVisibility() != VISIBLE) continue;
            ((LinearLayout.LayoutParams) v.getLayoutParams()).setMarginStart(first ? 0 : px(10));
            first = false;
        }
        altRow.setVisibility(okM || okX || dev ? VISIBLE : GONE);
        String tr = j.optString("trial", "");
        trialB.setText("🎁  " + tr + (s("trialS", "").isEmpty() ? "" : "   ·   " + s("trialS", "")));
        trialB.setVisibility(tr.isEmpty() ? GONE : VISIBLE);
        devText.setText(s("devId", "Device ID") + "   " + j.optString("devIdV", "") + (s("tapCopy", "").isEmpty() ? "" : "   ·   " + s("tapCopy", "")));

        ownSafe.setText(s("ownSafe", ""));
        ownLoadB.setText(s("ownLoad", "Load my list"));
        tabM.setText(s("m3uLink", "M3U link"));
        tabX.setText(s("xtLogin", "Xtream login"));
        ownTabs.setVisibility(okM && okX ? VISIBLE : GONE);
        hint(nameIn, s("plNamePh", "My TV"));
        hint(urlIn, "https://…/get.php?…");
        hint(srvIn, s("xtSrv", "Server") + "  ·  http://…:8080");
        hint(userIn, s("xtUser", "Username"));
        hint(passIn, s("xtPass", "Password"));
        if (nameIn.getText().length() == 0) nameIn.setText(j.optString("ownName", ""));
        if (urlIn.getText().length() == 0) urlIn.setText(j.optString("ownUrl", ""));
        if (srvIn.getText().length() == 0) srvIn.setText(j.optString("xtS", ""));
        if (userIn.getText().length() == 0) userIn.setText(j.optString("xtU", ""));
        if (own.getVisibility() == VISIBLE) ownTab(ownMode);

        busy(false);
        setErr(j.optString("err", ""));
        paint();
        if (findFocus() == null) focusMain();
    }

    /** A message from the page (a wrong code, a list that would not open): shown under the buttons. */
    void error(String msg) {
        busy(false);
        setErr(msg);
    }

    void focusMain() {
        if (own.getVisibility() == VISIBLE) { (ownMode.equals("xt") ? srvIn : urlIn).requestFocus(); return; }
        if (codeIn.getVisibility() == VISIBLE && ((View) codeIn.getParent()).getVisibility() == VISIBLE) { codeIn.requestFocus(); return; }
        for (View v : new View[]{m3uB, xtB, devB, trialB}) if (v.getVisibility() == VISIBLE) { v.requestFocus(); return; }
        langs.getChildAt(0).requestFocus();
    }

    /* ================= keys ================= */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean back = k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE;
        if (back) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (own.getVisibility() == VISIBLE) closeOwn();
                else host.exit();
            }
            return true;
        }
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        /* the remote's number keys type the code wherever the focus is on the code part */
        boolean digit = k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9, numpad = k >= KeyEvent.KEYCODE_NUMPAD_0 && k <= KeyEvent.KEYCODE_NUMPAD_9;
        if ((digit || numpad) && form.getVisibility() == VISIBLE && ((View) codeIn.getParent()).getVisibility() == VISIBLE && !(findFocus() instanceof EditText && findFocus() != codeIn)) {
            if (down && codeIn.length() < 6) {
                if (!codeIn.hasFocus()) codeIn.requestFocus();
                codeIn.append(String.valueOf(digit ? k - KeyEvent.KEYCODE_0 : k - KeyEvent.KEYCODE_NUMPAD_0));
            }
            return true;
        }
        if (codeIn.hasFocus() && k == KeyEvent.KEYCODE_DEL) {
            if (down && codeIn.length() > 0) codeIn.getText().delete(codeIn.length() - 1, codeIn.length());
            return true;
        }
        int dir = k == KeyEvent.KEYCODE_DPAD_UP ? FOCUS_UP : k == KeyEvent.KEYCODE_DPAD_DOWN ? FOCUS_DOWN
                : k == KeyEvent.KEYCODE_DPAD_LEFT ? FOCUS_LEFT : k == KeyEvent.KEYCODE_DPAD_RIGHT ? FOCUS_RIGHT : 0;
        View f = findFocus();
        if (dir != 0) {
            // in a text field the arrows first move inside the text; the code boxes have no cursor to move
            if (f instanceof EditText && f != codeIn && (dir == FOCUS_LEFT || dir == FOCUS_RIGHT) && super.dispatchKeyEvent(e)) return true;
            if (down) {
                View n = android.view.FocusFinder.getInstance().findNextFocus(this, f, dir);
                if (n != null) n.requestFocus(dir);
            }
            return true;
        }
        if (f == codeIn && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            // OK on the boxes: with the code complete it signs in, else the TV's keyboard opens
            if (!down) {
                if (codeIn.length() >= 5) { activateB.requestFocus(); goCode(); }
                else {
                    android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (im != null) im.showSoftInput(codeIn, 0);
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /* ================= actions ================= */
    private void goCode() {
        if (busy) return;
        String c = codeIn.getText().toString();
        if (!c.matches("\\d{5,6}")) { setErr(s("enterCode", "")); codeIn.requestFocus(); return; }
        busy(true);
        send("code", c);
    }

    private void goOwn() {
        if (busy) return;
        try {
            JSONObject o = new JSONObject();
            o.put("mode", ownMode);
            o.put("name", nameIn.getText().toString().trim());
            if (ownMode.equals("xt")) {
                o.put("srv", srvIn.getText().toString().trim());
                o.put("user", userIn.getText().toString().trim());
                o.put("pass", passIn.getText().toString());
            } else o.put("url", urlIn.getText().toString().trim());
            busy(true);
            send("own", o.toString());
        } catch (Exception ignored) { }
    }

    private void openOwn(String mode) {
        if (busy) return;
        form.setVisibility(GONE);
        own.setVisibility(VISIBLE);
        setErr("");
        ownTab(mode);
        (ownMode.equals("xt") ? srvIn : urlIn).requestFocus();
    }

    private void closeOwn() {
        own.setVisibility(GONE);
        form.setVisibility(VISIBLE);
        passIn.setText("");
        (ownMode.equals("xt") ? xtB : m3uB).requestFocus();
    }

    private void ownTab(String m) {
        if (m.equals("xt") && !okX && okM) m = "m3u";
        if (m.equals("m3u") && !okM && okX) m = "xt";
        ownMode = m;
        boolean x = m.equals("xt");
        m3uBox.setVisibility(x ? GONE : VISIBLE);
        xtBox.setVisibility(x ? VISIBLE : GONE);
        ownH.setText(x ? s("xtLogin", "Xtream login") : s("ownT", "Add your M3U link"));
        tabM.setSelected(!x);
        tabX.setSelected(x);
    }

    private void send(String ev, String a) {
        host.js("window.nativeLogin&&nativeLogin('" + ev + "'," + JSONObject.quote(a) + ")");
    }

    private void busy(boolean b) {
        busy = b;
        activateB.setText(b ? s("connecting", "…") : "🔑  " + s("activate", "Activate"));
        ownLoadB.setText(b ? s("connecting", "…") : s("ownLoad", "Load my list"));
        activateB.setAlpha(b ? 0.75f : 1f);
        ownLoadB.setAlpha(b ? 0.75f : 1f);
    }

    private void setErr(String m) {
        err.setText(m);
        err.setVisibility(m == null || m.isEmpty() ? GONE : VISIBLE);
        if (own.getVisibility() == VISIBLE && m != null && !m.isEmpty()) {
            // the message shows under the form that is open
            if (err.getParent() != own) { ((LinearLayout) err.getParent()).removeView(err); own.addView(err); }
        } else if (err.getParent() != form) { ((LinearLayout) err.getParent()).removeView(err); form.addView(err); }
    }

    /* ================= drawing ================= */
    private void paint() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{mix(panel2, bg, 0.35f), bg});
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(getResources().getDisplayMetrics().widthPixels * 0.7f);
        g.setGradientCenter(0.5f, 0f);
        setBackground(g);
        langs.setBackground(box(panel, line, 16, 1));
        divider.setBackgroundColor(line);
        GradientDrawable od = new GradientDrawable();
        od.setShape(GradientDrawable.OVAL);
        od.setColor(panel);
        od.setStroke(Math.max(1, px(1)), line);
        orDot.setBackground(od);
        orDot.setTextColor(muted);
        qrP.setTextColor(muted);
        qrU.setTextColor(acc);
        actH.setTextColor(ink);
        actP.setTextColor(muted);
        devText.setTextColor(muted);
        ownH.setTextColor(ink);
        ownSafe.setTextColor(muted);
        styleButton(activateB, true);
        styleButton(ownLoadB, true);
        for (TextView b : new TextView[]{m3uB, xtB, devB}) styleButton(b, false);
        StateListDrawable ds = new StateListDrawable();
        ds.addState(new int[]{android.R.attr.state_focused}, box(panel2, acc, 10, 1.5f));
        ds.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0));
        devText.setBackground(ds);
        StateListDrawable ts = new StateListDrawable();
        ts.addState(new int[]{android.R.attr.state_focused}, box(Color.parseColor("#2fbf71"), 0, 12, 0));
        ts.addState(new int[]{}, box(Color.argb(40, 47, 191, 113), Color.argb(110, 47, 191, 113), 12, 1));
        trialB.setBackground(ts);
        trialB.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{Color.parseColor("#06281a"), Color.parseColor("#5fe39a")}));
        for (TextView t : new TextView[]{tabM, tabX}) {
            StateListDrawable st = new StateListDrawable();
            st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 9, 0));
            st.addState(new int[]{android.R.attr.state_selected}, box(panel2, acc, 9, 1.5f));
            st.addState(new int[]{}, box(panel2, line, 9, 1));
            t.setBackground(st);
            t.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {android.R.attr.state_selected}, {}}, new int[]{on, ink, muted}));
        }
        for (EditText e : new EditText[]{nameIn, urlIn, srvIn, userIn, passIn}) {
            StateListDrawable st = new StateListDrawable();
            st.addState(new int[]{android.R.attr.state_focused}, box(panel2, acc, 11, 2));
            st.addState(new int[]{}, box(panel2, line, 11, 1.5f));
            e.setBackground(st);
            e.setTextColor(ink);
            e.setHintTextColor(muted);
        }
        paintBoxes();
        qr.invalidate();
    }

    private void paintBoxes() {
        String v = codeIn.getText().toString();
        boolean f = codeIn.hasFocus();
        int cur = Math.min(v.length(), 5);
        for (int i = 0; i < 6; i++) {
            box[i].setText(i < v.length() ? String.valueOf(v.charAt(i)) : (f && i == cur ? "|" : ""));
            box[i].setTextColor(i < v.length() ? ink : acc);
            boolean hi = f && i == cur;
            box[i].setBackground(box(hi ? mix(acc, panel2, 0.12f) : panel2, hi ? acc : line, 12, hi ? 2 : 1.5f));
        }
    }

    private void styleButton(TextView b, boolean primary) {
        StateListDrawable st = new StateListDrawable();
        if (primary) {
            GradientDrawable fo = (GradientDrawable) box(acc, Color.WHITE, 12, 3);
            st.addState(new int[]{android.R.attr.state_focused}, fo);
            st.addState(new int[]{}, box(acc, 0, 12, 0));
            b.setTextColor(on);
        } else {
            st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 12, 0));
            st.addState(new int[]{}, box(panel2, line, 12, 1));
            b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{on, ink}));
        }
        b.setBackground(st);
    }

    /** The QR code, drawn from the dark and light squares the page worked out. */
    private final class Qr extends View {
        private int n;
        private String bits = "";
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Qr(Context c) { super(c); }
        void set(int n, String bits) { this.n = n; this.bits = bits; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), r = w * 0.08f;
            p.setColor(Color.WHITE);
            c.drawRoundRect(new RectF(0, 0, w, getHeight()), r, r, p);
            if (n <= 0 || bits.length() < n * n) return;
            float pad = w * 0.07f, cell = (w - pad * 2) / n;
            p.setColor(Color.BLACK);
            p.setAntiAlias(false);
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
                if (bits.charAt(y * n + x) == '1') c.drawRect(pad + x * cell, pad + y * cell, pad + (x + 1) * cell + 0.5f, pad + (y + 1) * cell + 0.5f, p);
            p.setAntiAlias(true);
        }
    }

    /* ================= small helpers ================= */
    private TextView alt(Context c, String ic) {
        TextView b = text(c, ic, 13.5f, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.setFocusable(true);
        b.setClickable(true);
        b.setSingleLine(true);
        altRow.addView(b, new LinearLayout.LayoutParams(0, -1, 1));
        return b;
    }
    private TextView tab(Context c) {
        TextView t = text(c, "", 12.5f, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        t.setPadding(px(14), 0, px(14), 0);
        t.setFocusable(true);
        t.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -1);
        if (ownTabs.getChildCount() > 0) lp.setMarginStart(px(8));
        ownTabs.addView(t, lp);
        return t;
    }
    private EditText field(Context c, LinearLayout parent, boolean ltr) {
        EditText e = Fonts.tv(new EditText(c));
        e.setSingleLine(true);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(13.5f));
        e.setPadding(px(14), 0, px(14), 0);
        e.setGravity(Gravity.CENTER_VERTICAL);
        e.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        if (ltr) { e.setTextDirection(TEXT_DIRECTION_LTR); }
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable s) { if (err.getVisibility() == VISIBLE) setErr(""); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(44));
        lp.topMargin = px(12);
        parent.addView(e, lp);
        return e;
    }
    private static void hint(EditText e, String h) { e.setHint(h); }
    private TextView button(Context c, String s, boolean bold) {
        TextView b = text(c, s, 15, Color.WHITE, bold);
        b.setGravity(Gravity.CENTER);
        b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.setFocusable(true);
        b.setClickable(true);
        return b;
    }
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
        TextView t = Fonts.tv(new TextView(c));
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
