package com.vioraplay.tv;

import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * The phone sign-in: the logo and a welcome, three tabs (Code, M3U link, Xtream, as the panel allows), the six
 * code boxes with the phone's number keys, Activate, the free trial, and "No code? Buy one · Contact us" when
 * the panel sells codes. The page signs in; the Xtream password is sent once and never kept here.
 */
final class PhoneLogin extends PhoneScreen {
    private final LoginScreen.Host host;
    private final ScrollView scroll;
    private final LinearLayout tabs, codePane, ownPane, xtBox, altBox, buyRow;
    private final TextView welcome, signIn, actLabel, activateB, orT, trialB, devB, errT, devT, langB, buyT, contactT, noCodeT, loadB, safeT;
    private final TextView[] tab = new TextView[3];
    private final TextView[] box = new TextView[6];
    private final EditText codeIn, nameIn, urlIn, srvIn, userIn, passIn;
    private final View orL, orR;
    private final TextView buyDot;
    private boolean okCode = true, okM, okX, busy;
    private int pane; // 0 code, 1 m3u, 2 xtream
    private String lang = "en";

    PhoneLogin(Context c, LoginScreen.Host host) {
        super(c);
        this.host = host;
        scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        addView(scroll, new LayoutParams(-1, -1));
        FrameLayout page = new FrameLayout(c);
        scroll.addView(page, new LayoutParams(-1, -2));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(px(22), px(64), px(22), px(26));
        page.addView(col, new LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));

        langB = text(c, "EN  ▾", 12.5f, ink, true);
        langB.setGravity(Gravity.CENTER);
        langB.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        langB.setPadding(px(14), 0, px(14), 0);
        langB.setClickable(true);
        langB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { pickLang(); } });
        LayoutParams ll = new LayoutParams(-2, px(34), Gravity.TOP | Gravity.RIGHT);
        ll.topMargin = px(16);
        ll.rightMargin = px(16);
        page.addView(langB, ll);

        ImageView logo = new ImageView(c);
        logo.setImageResource(R.mipmap.ic_launcher);
        col.addView(logo, new LinearLayout.LayoutParams(px(78), px(78)));
        welcome = text(c, "Welcome", 25, ink, true);
        welcome.setPadding(0, px(18), 0, 0);
        col.addView(center(welcome));
        signIn = text(c, "", 13.5f, muted, false);
        signIn.setPadding(0, px(8), 0, px(24));
        col.addView(center(signIn));

        tabs = new LinearLayout(c);
        tabs.setPadding(px(4), px(4), px(4), px(4));
        col.addView(tabs, new LinearLayout.LayoutParams(-1, px(50)));
        for (int i = 0; i < 3; i++) {
            final int at = i;
            TextView t = text(c, "", 13.5f, ink, true);
            t.setGravity(Gravity.CENTER);
            t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            t.setClickable(true);
            t.setSingleLine(true);
            t.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { setPane(at); } });
            tabs.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
            tab[i] = t;
        }

        /* ---- the code ---- */
        codePane = new LinearLayout(c);
        codePane.setOrientation(LinearLayout.VERTICAL);
        col.addView(codePane, new LinearLayout.LayoutParams(-1, -2));
        actLabel = text(c, "", 13.5f, ink, true);
        actLabel.setPadding(0, px(24), 0, px(12));
        codePane.addView(actLabel);
        FrameLayout boxes = new FrameLayout(c);
        boxes.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        codePane.addView(boxes, new LinearLayout.LayoutParams(-1, px(58)));
        LinearLayout brow = new LinearLayout(c);
        boxes.addView(brow, new LayoutParams(-1, -1));
        for (int i = 0; i < 6; i++) {
            TextView b = text(c, "", 24, ink, true);
            b.setGravity(Gravity.CENTER);
            b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) bl.leftMargin = px(8);
            brow.addView(b, bl);
            box[i] = b;
        }
        codeIn = new EditText(c);
        codeIn.setBackground(null);
        codeIn.setTextColor(0);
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
                if (s.length() == 6) hideKeys();
            }
        });
        codeIn.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean f) { paintBoxes(); } });
        codeIn.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { goCode(); return true; }
        });
        activateB = button(c, "Activate", true);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, px(52));
        al.topMargin = px(20);
        codePane.addView(activateB, al);
        activateB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { goCode(); } });

        /* ---- a link or an Xtream login ---- */
        ownPane = new LinearLayout(c);
        ownPane.setOrientation(LinearLayout.VERTICAL);
        ownPane.setPadding(0, px(22), 0, 0);
        col.addView(ownPane, new LinearLayout.LayoutParams(-1, -2));
        nameIn = field(c, "", false);
        nameIn.setInputType(InputType.TYPE_CLASS_TEXT);
        ownPane.addView(nameIn, fieldLp());
        urlIn = field(c, "http://", false);
        ownPane.addView(urlIn, fieldLp());
        xtBox = new LinearLayout(c);
        xtBox.setOrientation(LinearLayout.VERTICAL);
        ownPane.addView(xtBox, new LinearLayout.LayoutParams(-1, -2));
        srvIn = field(c, "http://", false);
        xtBox.addView(srvIn, fieldLp());
        userIn = field(c, "", false);
        userIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        xtBox.addView(userIn, fieldLp());
        passIn = field(c, "", true);
        passIn.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        xtBox.addView(passIn, fieldLp());
        loadB = button(c, "", true);
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(-1, px(52));
        lb.topMargin = px(8);
        ownPane.addView(loadB, lb);
        loadB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { goOwn(); } });
        safeT = text(c, "", 11.5f, muted, false);
        safeT.setGravity(Gravity.CENTER);
        safeT.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        safeT.setPadding(px(8), px(12), px(8), 0);
        ownPane.addView(safeT, new LinearLayout.LayoutParams(-1, -2));
        TextView.OnEditorActionListener go = new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { if (a == EditorInfo.IME_ACTION_DONE) { goOwn(); return true; } return false; }
        };
        passIn.setOnEditorActionListener(go);
        urlIn.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        urlIn.setOnEditorActionListener(go);

        errT = text(c, "", 13, 0xFFFF6B6B, false);
        errT.setGravity(Gravity.CENTER);
        errT.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        errT.setPadding(px(6), px(12), px(6), 0);
        errT.setVisibility(GONE);
        col.addView(errT, new LinearLayout.LayoutParams(-1, -2));

        /* ---- or: the free trial, the Device ID ---- */
        altBox = new LinearLayout(c);
        altBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(altBox, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout or = new LinearLayout(c);
        or.setGravity(Gravity.CENTER_VERTICAL);
        or.setPadding(0, px(20), 0, px(16));
        altBox.addView(or, new LinearLayout.LayoutParams(-1, -2));
        orL = new View(c);
        or.addView(orL, new LinearLayout.LayoutParams(0, Math.max(1, px(0.8f)), 1));
        orT = text(c, "or", 12, muted, false);
        orT.setPadding(px(12), 0, px(12), 0);
        or.addView(orT);
        orR = new View(c);
        or.addView(orR, new LinearLayout.LayoutParams(0, Math.max(1, px(0.8f)), 1));
        trialB = button(c, "", false);
        altBox.addView(trialB, new LinearLayout.LayoutParams(-1, px(50)));
        trialB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (!busy) send("trial", ""); } });
        devB = button(c, "", false);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, px(50));
        dl.topMargin = px(10);
        altBox.addView(devB, dl);
        devB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (!busy) { busy(true); send("dev", ""); } } });

        buyRow = new LinearLayout(c);
        buyRow.setGravity(Gravity.CENTER);
        buyRow.setPadding(0, px(22), 0, 0);
        col.addView(buyRow, new LinearLayout.LayoutParams(-1, -2));
        noCodeT = text(c, "", 13, muted, false);
        buyRow.addView(noCodeT);
        buyT = text(c, "", 13, acc, true);
        buyT.setPadding(px(6), px(6), px(4), px(6));
        buyT.setClickable(true);
        buyT.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("buy", ""); } });
        buyRow.addView(buyT);
        buyDot = text(c, "·", 13, muted, false);
        buyRow.addView(buyDot);
        contactT = text(c, "", 13, acc, true);
        contactT.setPadding(px(4), px(6), px(6), px(6));
        contactT.setClickable(true);
        contactT.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("contact", ""); } });
        buyRow.addView(contactT);

        devT = text(c, "", 11.5f, muted, false);
        devT.setPadding(0, px(14), 0, 0);
        devT.setAlpha(0.8f);
        col.addView(center(devT));
        setPane(0);
    }

    private LinearLayout.LayoutParams fieldLp() {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, px(50));
        l.bottomMargin = px(10);
        return l;
    }

    @Override void update(String json) {
        JSONObject j = read(json);
        if (j == null) return;
        setBackground(backdrop());
        lang = j.optString("lang", "en");
        langB.setText((lang.equals("ar") ? "عربي" : lang.toUpperCase(java.util.Locale.ROOT)) + "  ▾");
        langB.setTextColor(ink);
        langB.setBackground(box(panel, line, 17, 1));
        welcome.setText(s("welcome", "Welcome"));
        welcome.setTextColor(ink);
        signIn.setText(s("signIn", "Sign in to start watching"));
        signIn.setTextColor(muted);
        okCode = j.optBoolean("code", true);
        okM = j.optBoolean("m3u");
        okX = j.optBoolean("xt");
        tab[0].setText(s("codeTab", "Code"));
        tab[1].setText(s("m3uLink", "M3U link"));
        tab[2].setText("Xtream");
        tab[0].setVisibility(okCode ? VISIBLE : GONE);
        tab[1].setVisibility(okM ? VISIBLE : GONE);
        tab[2].setVisibility(okX ? VISIBLE : GONE);
        tabs.setVisibility((okCode ? 1 : 0) + (okM ? 1 : 0) + (okX ? 1 : 0) > 1 ? VISIBLE : GONE);
        tabs.setBackground(box(panel, line, 16, 1));
        actLabel.setText(s("actCode", "Activation code"));
        actLabel.setTextColor(ink);
        activateB.setBackground(box(acc, 0, 16, 0));
        activateB.setTextColor(on);
        nameIn.setHint(s("plNamePh", "Name (optional)"));
        urlIn.setHint(s("m3uLink", "M3U link"));
        srvIn.setHint(s("xtSrv", "Server"));
        userIn.setHint(s("xtUser", "Username"));
        passIn.setHint(s("xtPass", "Password"));
        for (EditText e : new EditText[]{nameIn, urlIn, srvIn, userIn, passIn}) { e.setTextColor(ink); e.setHintTextColor(muted); e.setBackground(box(panel, line, 14, 1)); }
        if (nameIn.getText().length() == 0) nameIn.setText(j.optString("ownName", ""));
        if (urlIn.getText().length() == 0) urlIn.setText(j.optString("ownUrl", ""));
        if (srvIn.getText().length() == 0) srvIn.setText(j.optString("xtS", ""));
        if (userIn.getText().length() == 0) userIn.setText(j.optString("xtU", ""));
        loadB.setBackground(box(acc, 0, 16, 0));
        loadB.setTextColor(on);
        safeT.setText(s("ownSafe", ""));
        safeT.setTextColor(muted);
        orT.setText(s("or", "or"));
        orT.setTextColor(muted);
        orL.setBackgroundColor(line);
        orR.setBackgroundColor(line);
        String tr = j.optString("trial", "");
        trialB.setText("▶  " + tr);
        trialB.setVisibility(tr.isEmpty() ? GONE : VISIBLE);
        boolean dev = j.optBoolean("dev");
        devB.setText(s("devBtn", "Device ID"));
        devB.setVisibility(dev ? VISIBLE : GONE);
        for (TextView b : new TextView[]{trialB, devB}) { b.setTextColor(ink); b.setBackground(box(0, line, 16, 1.2f)); }
        boolean cust = j.optBoolean("cust");
        buyRow.setVisibility(cust ? VISIBLE : GONE);
        boolean sup = j.optBoolean("sup", true); // no support link in the panel: no "Contact us"
        contactT.setVisibility(sup ? VISIBLE : GONE);
        buyDot.setVisibility(sup ? VISIBLE : GONE);
        noCodeT.setText(s("noCode", "No code?"));
        noCodeT.setTextColor(muted);
        buyT.setText(s("buyOne", "Buy one"));
        buyT.setTextColor(acc);
        contactT.setText(s("contact", "Contact us"));
        contactT.setTextColor(acc);
        String dv = j.optString("devIdV", "");
        devT.setText(dv.isEmpty() ? "" : s("devId", "Device ID") + "  " + dv);
        devT.setTextColor(muted);
        if (pane == 0 && !okCode) setPane(okM ? 1 : 2);
        else if (pane == 1 && !okM || pane == 2 && !okX) setPane(okCode ? 0 : okM ? 1 : 2);
        else setPane(pane);
        busy(false);
        setErr(j.optString("err", ""));
    }

    @Override void error(String msg) {
        busy(false);
        setErr(msg);
    }

    @Override void focusMain() { requestFocus(); }

    private void setPane(int p) {
        pane = p;
        for (int i = 0; i < 3; i++) {
            boolean sel = i == p;
            tab[i].setBackground(sel ? box(acc, 0, 12, 0) : null);
            tab[i].setTextColor(sel ? on : muted);
        }
        codePane.setVisibility(p == 0 ? VISIBLE : GONE);
        altBox.setVisibility(p == 0 && (trialB.getVisibility() == VISIBLE || devB.getVisibility() == VISIBLE) ? VISIBLE : GONE);
        ownPane.setVisibility(p == 0 ? GONE : VISIBLE);
        urlIn.setVisibility(p == 1 ? VISIBLE : GONE);
        xtBox.setVisibility(p == 2 ? VISIBLE : GONE);
        loadB.setText(s("ownLoad", "Load"));
        setErr("");
        paintBoxes();
    }

    private void paintBoxes() {
        String v = codeIn.getText().toString();
        boolean f = codeIn.hasFocus();
        for (int i = 0; i < 6; i++) {
            box[i].setText(i < v.length() ? v.substring(i, i + 1) : "");
            box[i].setTextColor(ink);
            boolean cur = f && (i == v.length() || i == 5 && v.length() == 6);
            box[i].setBackground(box(panel, cur ? acc : line, 14, cur ? 1.6f : 1));
        }
    }

    private void goCode() {
        if (busy) return;
        String v = codeIn.getText().toString();
        if (v.length() < 6) { showKeys(codeIn); return; }
        hideKeys();
        busy(true);
        send("code", v);
    }

    private void goOwn() {
        if (busy) return;
        hideKeys();
        try {
            JSONObject o = new JSONObject();
            o.put("mode", pane == 2 ? "xt" : "m3u");
            o.put("name", nameIn.getText().toString().trim());
            if (pane == 2) {
                o.put("srv", srvIn.getText().toString().trim());
                o.put("user", userIn.getText().toString().trim());
                o.put("pass", passIn.getText().toString());
            } else o.put("url", urlIn.getText().toString().trim());
            busy(true);
            send("own", o.toString());
            passIn.setText(""); // sent once, never kept
        } catch (Exception ignored) { }
    }

    private void pickLang() {
        final String[] v = {"en", "ar", "fr"};
        String[] lab = {"English", "العربية", "Français"};
        int sel = 0;
        for (int i = 0; i < v.length; i++) if (v[i].equals(lang)) sel = i;
        openPick("🌐", lab, null, sel, new Pick() { @Override public void done(int i) { send("lang", v[i]); } });
    }

    private void busy(boolean b) {
        busy = b;
        activateB.setText(b ? s("connecting", "Connecting…") : s("activate", "Activate"));
        loadB.setText(b ? s("connecting", "Connecting…") : s("ownLoad", "Load"));
        activateB.setAlpha(b ? 0.7f : 1f);
        loadB.setAlpha(b ? 0.7f : 1f);
    }

    private void setErr(String m) {
        errT.setText(m);
        errT.setVisibility(m.isEmpty() ? GONE : VISIBLE);
    }

    private void send(String ev, String a) {
        host.js("window.nativeLogin&&nativeLogin('" + ev + "'," + JSONObject.quote(a) + ")");
    }

    /** BACK on the sign-in screen: the keyboard first, then leaving the app. */
    @Override void back() {
        hideKeys();
        host.exit();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        // a tap on the boxes opens the number keys
        if (e.getAction() == android.view.MotionEvent.ACTION_UP && pane == 0 && codePane.isShown()) {
            int[] at = new int[2];
            ((View) codeIn.getParent()).getLocationOnScreen(at);
            View b = (View) codeIn.getParent();
            if (e.getRawX() >= at[0] && e.getRawX() <= at[0] + b.getWidth() && e.getRawY() >= at[1] && e.getRawY() <= at[1] + b.getHeight()) {
                boolean r = super.dispatchTouchEvent(e);
                showKeys(codeIn);
                return r;
            }
        }
        return super.dispatchTouchEvent(e);
    }
}
