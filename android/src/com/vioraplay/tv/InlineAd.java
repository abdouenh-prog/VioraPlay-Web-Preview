package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;

/** An ad inside the films / series screens: a strip across the poster grid every few rows, and one on a title's page
 *  above "More like this". It is an AdMob banner when the panel has one first in its order, else (or when AdMob has
 *  nothing) one of your own ads. The engine decides who gets them (nobody on an ad-free code). */
final class InlineAd {
    interface Link { void open(String url); }

    /** what the engine sent, null when there are no ads inside the lists */
    final int every;
    final boolean grid, details;
    private final JSONArray house;
    private final String unit;
    private int next;
    private static boolean started;

    private InlineAd(JSONObject j) {
        every = Math.max(2, j.optInt("every", 5));
        grid = j.optBoolean("grid");
        details = j.optBoolean("details");
        house = j.optJSONArray("house") == null ? new JSONArray() : j.optJSONArray("house");
        unit = j.optString("unit").trim();
        next = (int) (Math.random() * Math.max(1, house.length()));
    }

    static InlineAd from(JSONObject j) {
        if (j == null) return null;
        InlineAd a = new InlineAd(j);
        if (!a.grid && !a.details) return null;
        if (a.unit.isEmpty() && a.house.length() == 0) return null;
        return a;
    }

    /** something to show: on a TV only your own ads (AdMob banners are for phones) */
    boolean has(boolean tv) { return tv ? house.length() > 0 : true; }

    /** where the ads go between the posters: one after each block of (columns × every) titles, never after the last one */
    static final class Slots {
        private int n, k, ads;
        void set(int count, int cols, int everyRows) {
            n = count;
            k = everyRows > 0 ? cols * everyRows : 0;
            ads = k > 0 ? count / k : 0;
            if (ads > 0 && count % k == 0) ads--;
        }
        int count() { return n + ads; }
        boolean isAd(int p) { return k > 0 && p < ads * (k + 1) && p % (k + 1) == k; }
        /** the title at this place in the list (when it is not an ad) */
        int item(int p) { if (k == 0) return p; return p < ads * (k + 1) ? p - p / (k + 1) : p - ads; }
        /** the place in the list of this title */
        int pos(int i) { if (k == 0) return i; return i + Math.min(i / k, ads); }
    }

    /** a new ad card, height h pixels; the next one of your own ads each time */
    View make(Context c, int h, int panel, int ink, int muted, int acc, int on, boolean tv, Link link) {
        final FrameLayout box = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable();
        g.setColor(panel); g.setCornerRadius(h * 0.16f);
        box.setBackground(g);
        box.setClipToOutline(true);
        if (house.length() > 0) fillHouse(box, c, h, ink, muted, acc, on, tv, link);
        if (!unit.isEmpty() && !tv) admob(box, c, h, ink, muted, acc, on, link);
        return box;
    }

    /** an upright card w × h (a TV title's page, beside its details): the picture on top, the words under it; your own ads only */
    View makeTall(Context c, int w, int h, int panel, int ink, int muted) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(panel); g.setCornerRadius(w * 0.05f);
        box.setBackground(g);
        box.setClipToOutline(true);
        final JSONObject x = house.optJSONObject(next++ % Math.max(1, house.length()));
        if (x == null) return box;
        Fonts.init(c);
        Logos.init(c);
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(0x22000000);
        box.addView(iv, new LinearLayout.LayoutParams(-1, Math.round(w * 0.5625f)));
        Logos.show(iv, x.optString("img"), w);
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(w * 0.06f);
        tx.setPadding(pad, pad, pad, pad);
        box.addView(tx, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView tag = Fonts.tv(new TextView(c));
        tag.setText("AD");
        tag.setTextColor(0xFF1A1200);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_PX, w * 0.042f);
        tag.setTypeface(Fonts.bold());
        tag.setLetterSpacing(0.08f);
        tag.setPadding(Math.round(w * 0.025f), Math.round(w * 0.006f), Math.round(w * 0.025f), Math.round(w * 0.006f));
        GradientDrawable tg = new GradientDrawable(); tg.setColor(0xFFF2C14E); tg.setCornerRadius(w * 0.02f);
        tag.setBackground(tg);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.bottomMargin = Math.round(w * 0.025f);
        tx.addView(tag, tl);
        TextView tt = Fonts.tv(new TextView(c));
        tt.setText(x.optString("title"));
        tt.setTextColor(ink);
        tt.setTextSize(TypedValue.COMPLEX_UNIT_PX, w * 0.058f);
        tt.setTypeface(Fonts.bold());
        tt.setMaxLines(2);
        tt.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(tt);
        String url = x.optString("link"), host = url.replaceFirst("(?i)^https?://(www\\.)?", "").replaceFirst("[/?#].*$", "");
        if (!host.isEmpty()) {
            TextView ht = Fonts.tv(new TextView(c));
            ht.setText(host);
            ht.setTextColor(muted);
            ht.setTextSize(TypedValue.COMPLEX_UNIT_PX, w * 0.045f);
            ht.setSingleLine(true);
            ht.setEllipsize(TextUtils.TruncateAt.END);
            ht.setPadding(0, Math.round(w * 0.015f), 0, 0);
            tx.addView(ht);
        }
        return box;
    }

    private void admob(final FrameLayout box, final Context c, final int h, final int ink, final int muted, final int acc, final int on, final Link link) {
        try {
            if (!started) { started = true; MobileAds.initialize(c, s -> { }); }
            final AdView v = new AdView(c);
            v.setAdSize(h >= dp(c, 100) ? AdSize.LARGE_BANNER : AdSize.BANNER);
            v.setAdUnitId(unit);
            v.setVisibility(View.INVISIBLE);
            v.setAdListener(new AdListener() {
                @Override public void onAdLoaded() {
                    // the banner takes the card's place
                    for (int i = box.getChildCount() - 1; i >= 0; i--) if (box.getChildAt(i) != v) box.removeViewAt(i);
                    box.setBackgroundColor(Color.TRANSPARENT);
                    v.setVisibility(View.VISIBLE);
                }
                @Override public void onAdFailedToLoad(LoadAdError e) { box.removeView(v); }
            });
            box.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            v.loadAd(new AdRequest.Builder().build());
        } catch (Throwable ignored) { }
    }

    private void fillHouse(FrameLayout box, Context c, int h, int ink, int muted, int acc, int on, boolean tv, final Link link) {
        final JSONObject x = house.optJSONObject(next++ % house.length());
        if (x == null) return;
        Fonts.init(c);
        Logos.init(c);
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(row, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(0x22000000);
        row.addView(iv, new LinearLayout.LayoutParams(Math.round(h * 1.7f), -1));
        Logos.show(iv, x.optString("img"), Math.round(h * 1.7f));
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(h * 0.16f);
        tx.setPadding(pad, 0, pad / 2, 0);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        TextView tag = Fonts.tv(new TextView(c));
        tag.setText("AD");
        tag.setTextColor(0xFF1A1200);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_PX, h * 0.11f);
        tag.setIncludeFontPadding(false);
        tag.setTypeface(Fonts.bold());
        tag.setLetterSpacing(0.08f);
        tag.setPadding(Math.round(h * 0.07f), Math.round(h * 0.03f), Math.round(h * 0.07f), Math.round(h * 0.03f));
        GradientDrawable tg = new GradientDrawable(); tg.setColor(0xFFF2C14E); tg.setCornerRadius(h * 0.06f);
        tag.setBackground(tg);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.bottomMargin = Math.round(h * 0.05f);
        tx.addView(tag, tl);
        TextView tt = Fonts.tv(new TextView(c));
        tt.setText(x.optString("title"));
        tt.setTextColor(ink);
        tt.setTextSize(TypedValue.COMPLEX_UNIT_PX, h * 0.15f);
        tt.setIncludeFontPadding(false);
        tt.setLineSpacing(0, 1.05f);
        tt.setTypeface(Fonts.bold());
        tt.setMaxLines(2);
        tt.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(tt);
        final String url = x.optString("link");
        String host = url.replaceFirst("(?i)^https?://(www\\.)?", "").replaceFirst("[/?#].*$", "");
        if (!host.isEmpty()) {
            TextView ht = Fonts.tv(new TextView(c));
            ht.setText(host);
            ht.setTextColor(muted);
            ht.setTextSize(TypedValue.COMPLEX_UNIT_PX, h * 0.12f);
            ht.setIncludeFontPadding(false);
            ht.setPadding(0, Math.round(h * 0.05f), 0, 0);
            ht.setSingleLine(true);
            ht.setEllipsize(TextUtils.TruncateAt.END);
            tx.addView(ht);
        }
        if (url.isEmpty() || link == null) return; // on a TV the ad is only shown: the remote passes over it
        TextView go = Fonts.tv(new TextView(c));
        go.setText("\u203A");
        go.setTextColor(on);
        go.setTypeface(Fonts.bold());
        go.setTextSize(TypedValue.COMPLEX_UNIT_PX, h * 0.3f);
        go.setGravity(Gravity.CENTER);
        go.setIncludeFontPadding(false);
        GradientDrawable gg = new GradientDrawable(); gg.setColor(acc); gg.setCornerRadius(h);
        go.setBackground(gg);
        int gs = Math.round(h * 0.42f);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(gs, gs);
        gl.setMarginEnd(pad);
        row.addView(go, gl);
        box.setClickable(true);
        box.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (link != null) link.open(url); } });
    }

    private static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
}
