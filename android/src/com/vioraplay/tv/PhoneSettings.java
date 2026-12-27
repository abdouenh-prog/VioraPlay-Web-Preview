package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;

/**
 * The phone settings: the account card on top (sign out, the Device ID), then the settings in three groups,
 * App, Content and Help, each a rounded list: a value and an arrow, or a switch. The page keeps and applies them.
 */
final class PhoneSettings extends PhoneScreen {
    private final SettingsScreen.Host host;
    private final TextView title;
    private final ScrollView scroll;
    private final LinearLayout body;
    private final FrameLayoutBack backB;
    private static final HashMap<String, Integer> TINT = new HashMap<>();
    static {
        TINT.put("lang", 0xFF3A62FF); TINT.put("theme", 0xFF9B59B6); TINT.put("fast", 0xFF16A085); TINT.put("auto", 0xFFE67E22); TINT.put("dec", 0xFF5D6D7E);
        TINT.put("par", 0xFFE74C5C); TINT.put("epg", 0xFFD4A017); TINT.put("notes", 0xFF2E86DE); TINT.put("link", 0xFF16A085);
        TINT.put("clear", 0xFF7F8C8D); TINT.put("help", 0xFF4A5A70); TINT.put("fb", 0xFF2E86DE); TINT.put("buy", 0xFF27AE60);
        TINT.put("priv", 0xFF4A5A70); TINT.put("about", 0xFF4A5A70);
    }
    private static final String[] APP = {"lang", "theme", "fast", "auto", "dec"};
    private static final String[] CONTENT = {"par", "epg", "link", "notes", "clear"};

    PhoneSettings(Context c, SettingsScreen.Host host) {
        super(c);
        this.host = host;
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        addView(col, new LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(16), px(14), px(16), px(10));
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));
        backB = new FrameLayoutBack(c);
        top.addView(backB, new LinearLayout.LayoutParams(px(40), px(40)));
        backB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { back(); } });
        title = text(c, "Settings", 22, ink, true);
        title.setPadding(px(14), 0, 0, 0);
        top.addView(title);
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(px(16), px(4), px(16), px(30));
        scroll.addView(body);
        col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    /** The back arrow in a ring. */
    private final class FrameLayoutBack extends android.widget.FrameLayout {
        final Icons.View24 ic;
        FrameLayoutBack(Context c) {
            super(c);
            setClickable(true);
            ic = new Icons.View24(c, "back", ink);
            addView(ic, new LayoutParams(px(20), px(20), Gravity.CENTER));
        }
        void paint() { setBackground(circle(0, line)); ic.color(ink); }
    }

    @Override void update(String json) {
        JSONObject j = read(json);
        if (j == null) return;
        Context c = getContext();
        setBackground(backdrop());
        backB.paint();
        title.setText(s("title", "Settings"));
        title.setTextColor(ink);
        final int y = scroll.getScrollY();
        body.removeAllViews();

        /* the account */
        JSONObject a = j.optJSONObject("acct");
        if (a == null) a = new JSONObject();
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(14), px(14), px(14), px(12));
        card.setBackground(box(panel, line, 20, 1));
        body.addView(card, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row);
        android.widget.FrameLayout av = roundIcon(c, "user", acc, 0, on, 46);
        av.setClickable(false);
        row.addView(av, new LinearLayout.LayoutParams(px(46), px(46)));
        LinearLayout who = new LinearLayout(c);
        who.setOrientation(LinearLayout.VERTICAL);
        who.setPadding(px(12), 0, px(8), 0);
        row.addView(who, new LinearLayout.LayoutParams(0, -2, 1));
        TextView nm = text(c, a.optString("t"), 16, ink, true);
        nm.setSingleLine(true);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        who.addView(nm);
        TextView sub = text(c, "●  " + a.optString("s"), 12, 0xFF34C759, false);
        sub.setMaxLines(2);
        sub.setPadding(0, px(5), 0, 0);
        who.addView(sub);
        android.widget.FrameLayout out = roundIcon(c, "out", 0, line, ink, 40);
        out.setContentDescription(s("signOut", "Sign out"));
        out.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
            ask(s("signQ", "Sign out of this device?"), s("signOut", "Sign out"), s("no", "No"), new Runnable() { @Override public void run() { send("signout", ""); } });
        } });
        row.addView(out, new LinearLayout.LayoutParams(px(40), px(40)));
        final String dev = a.optString("dev");
        if (!dev.isEmpty()) {
            LinearLayout dr = new LinearLayout(c);
            dr.setGravity(Gravity.CENTER_VERTICAL);
            dr.setPadding(px(12), 0, px(12), 0);
            dr.setBackground(box(panel2, 0, 12, 0));
            dr.setClickable(true);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, px(38));
            dl.topMargin = px(12);
            card.addView(dr, dl);
            dr.addView(new Icons.View24(c, "dev", muted), new LinearLayout.LayoutParams(px(16), px(16)));
            TextView dt = text(c, s("devId", "Device ID"), 12.5f, muted, false);
            dt.setPadding(px(9), 0, 0, 0);
            dr.addView(dt, new LinearLayout.LayoutParams(0, -2, 1));
            TextView dv = text(c, dev, 12.5f, ink, true);
            dr.addView(dv);
            dr.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { send("copy", ""); } });
        }

        /* the settings, in groups */
        JSONArray tiles = j.optJSONArray("tiles");
        HashMap<String, JSONObject> by = new HashMap<>();
        java.util.ArrayList<String> order = new java.util.ArrayList<>();
        for (int i = 0; tiles != null && i < tiles.length(); i++) {
            JSONObject t = tiles.optJSONObject(i);
            if (t == null) continue;
            String k = t.optString("k");
            if (k.equals("tvsize") || k.equals("tvedge")) continue; // TV only
            by.put(k, t);
            order.add(k);
        }
        java.util.ArrayList<String> app = new java.util.ArrayList<>(), content = new java.util.ArrayList<>(), help = new java.util.ArrayList<>();
        for (String k : order) {
            if (indexOf(APP, k) >= 0) app.add(k);
            else if (indexOf(CONTENT, k) >= 0) content.add(k);
            else help.add(k);
        }
        group(c, s("gApp", "App"), app, by);
        group(c, s("gContent", "Content"), content, by);
        group(c, s("gHelp", "Help"), help, by);
        scroll.post(new Runnable() { @Override public void run() { scroll.scrollTo(0, y); } });
    }

    private void group(Context c, String name, java.util.ArrayList<String> keys, HashMap<String, JSONObject> by) {
        if (keys.isEmpty()) return;
        TextView h = text(c, name.toUpperCase(java.util.Locale.ROOT), 11.5f, muted, true);
        h.setLetterSpacing(0.08f);
        h.setPadding(px(6), px(22), 0, px(9));
        body.addView(h);
        LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(box(panel, line, 18, 1));
        body.addView(list, new LinearLayout.LayoutParams(-1, -2));
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                View r = new View(c);
                r.setBackgroundColor(line);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, Math.max(1, px(0.8f)));
                rl.leftMargin = px(62);
                list.addView(r, rl);
            }
            list.addView(item(c, by.get(keys.get(i))), new LinearLayout.LayoutParams(-1, px(56)));
        }
    }

    private View item(Context c, final JSONObject t) {
        final String k = t.optString("k");
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(14), 0, px(14), 0);
        r.setClickable(true);
        r.setBackground(box(0, 0, 18, 0));
        Integer tint = TINT.get(k);
        android.widget.FrameLayout ic = new android.widget.FrameLayout(c);
        ic.setBackground(box(tint == null ? 0xFF4A5A70 : tint, 0, 9, 0));
        ic.addView(new Icons.View24(c, t.optString("ic", "info"), 0xFFFFFFFF), new LayoutParams(px(18), px(18), Gravity.CENTER));
        r.addView(ic, new LinearLayout.LayoutParams(px(32), px(32)));
        TextView n = text(c, t.optString("t"), 15, ink, false);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        n.setPadding(px(14), 0, px(8), 0);
        r.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        final boolean sw = k.equals("auto") || k.equals("epg") || k.equals("par");
        if (sw) {
            final Switch s = new Switch(c, t.optBoolean("on"));
            r.addView(s, new LinearLayout.LayoutParams(px(46), px(28)));
            r.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { s.flip(); send(k, ""); } });
        } else {
            String v = t.optString("v");
            if (k.equals("notes") && !v.isEmpty()) {
                TextView b = text(c, v, 11.5f, 0xFFFFFFFF, true);
                b.setGravity(Gravity.CENTER);
                b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
                b.setMinWidth(px(22));
                b.setPadding(px(7), 0, px(7), 0);
                b.setBackground(box(0xFFE74C5C, 0, 11, 0));
                r.addView(b, new LinearLayout.LayoutParams(-2, px(22)));
            } else {
                TextView vt = text(c, v, 13.5f, muted, false);
                vt.setSingleLine(true);
                vt.setMaxWidth(px(130));
                vt.setEllipsize(TextUtils.TruncateAt.END);
                r.addView(vt);
            }
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(px(16), px(16));
            cl.leftMargin = px(8);
            r.addView(new Icons.View24(c, "chev", muted), cl);
            r.setOnClickListener(new OnClickListener() { @Override public void onClick(View x) { press(t); } });
        }
        return r;
    }

    private void press(JSONObject t) {
        final String k = t.optString("k");
        final JSONArray ch = t.optJSONArray("ch");
        if (ch == null || ch.length() == 0) { send(k, ""); return; }
        String[] lab = new String[ch.length()], dots = new String[ch.length()];
        int sel = -1;
        String cur = t.optString("cur");
        for (int i = 0; i < ch.length(); i++) {
            JSONObject o = ch.optJSONObject(i);
            lab[i] = o == null ? "" : o.optString("l");
            dots[i] = o == null ? "" : o.optString("c");
            if (o != null && o.optString("v").equals(cur)) sel = i;
        }
        openPick(t.optString("t"), lab, dots, sel, new Pick() { @Override public void done(int i) {
            JSONObject o = ch.optJSONObject(i);
            if (o != null) send(k, o.optString("v"));
        } });
    }

    private void send(String ev, String a) {
        host.js("window.nativeSet&&nativeSet(" + JSONObject.quote(ev) + "," + JSONObject.quote(a) + ")");
    }

    @Override void back() { send("back", ""); }

    private static int indexOf(String[] a, String k) { for (int i = 0; i < a.length; i++) if (a[i].equals(k)) return i; return -1; }

    /** On / off, drawn: a yellow track with a dark knob on the right when on. */
    private final class Switch extends View {
        boolean onNow;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        Switch(Context c, boolean v) { super(c); onNow = v; }
        void flip() { onNow = !onNow; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth();
            r.set(0, 0, w, h);
            p.setStyle(Paint.Style.FILL);
            p.setColor(onNow ? acc : panel2);
            c.drawRoundRect(r, h / 2, h / 2, p);
            if (!onNow) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(1, px(1))); p.setColor(line); c.drawRoundRect(r, h / 2, h / 2, p); p.setStyle(Paint.Style.FILL); }
            float k = h / 2 - px(4);
            p.setColor(onNow ? on : 0xFF9AA0C8);
            c.drawCircle(onNow ? w - h / 2 : h / 2, h / 2, k, p);
        }
    }
}
