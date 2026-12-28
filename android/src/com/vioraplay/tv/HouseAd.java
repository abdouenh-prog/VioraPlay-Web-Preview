package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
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

import org.json.JSONObject;

/**
 * Your own full-screen ad (from the panel): the picture, its title, a count-down and "Skip" when allowed.
 * The remote works: OK on "Skip" or "Open", back closes once skipping is allowed.
 */
final class HouseAd extends FrameLayout {
    interface Host { void open(String link); void closed(); }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Host host;
    private final TextView left, skip, open;
    private int secs, skipIn;
    private boolean done;

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    HouseAd(Context c, JSONObject ad, int secs, int skipAfter, Host host) {
        super(c);
        this.host = host;
        this.secs = secs;
        this.skipIn = skipAfter;
        setBackgroundColor(0xF2000000);
        setClickable(true);
        setFocusable(false);
        final String link = ad.optString("link");

        ImageView img = new ImageView(c);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LayoutParams ip = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        ip.setMargins(dp(24), dp(64), dp(24), dp(96));
        addView(img, ip);
        int w = getResources().getDisplayMetrics().widthPixels;
        Logos.show(img, ad.optString("img"), Math.min(1280, w));
        if (!link.isEmpty()) img.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { host.open(link); } });

        // the top: "Ad · 12" and the skip button
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(18), dp(14), dp(18), 0);
        left = Fonts.tv(new TextView(c));
        left.setTextColor(0xFFEEF6F3);
        left.setTextSize(14);
        top.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        skip = button(c, false);
        skip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (skipIn <= 0) close(); } });
        top.addView(skip);
        addView(top, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // the bottom: the tag, the title, "Open"
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), 0, dp(18), dp(22));
        TextView tag = Fonts.tv(new TextView(c));
        tag.setText(Lang.t("ad"));
        tag.setTextColor(0xFF151515);
        tag.setTextSize(12);
        tag.setPadding(dp(8), dp(3), dp(8), dp(3));
        GradientDrawable tg = new GradientDrawable(); tg.setColor(0xFFF2C14E); tg.setCornerRadius(dp(6));
        tag.setBackground(tg);
        row.addView(tag);
        TextView title = Fonts.tv(new TextView(c));
        title.setText(ad.optString("title"));
        title.setTextColor(0xFFEEF6F3);
        title.setTextSize(16);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(12), 0, dp(12), 0);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        open = button(c, true);
        open.setText(Lang.t("open"));
        open.setVisibility(link.isEmpty() ? GONE : VISIBLE);
        open.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { host.open(link); } });
        row.addView(open);
        addView(row, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        draw();
        ui.postDelayed(tick, 1000);
        post(new Runnable() { @Override public void run() { (open.getVisibility() == VISIBLE ? open : skip).requestFocus(); } });
    }

    private TextView button(Context c, boolean main) {
        final TextView b = Fonts.tv(new TextView(c));
        b.setTextSize(15);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(9), dp(18), dp(9));
        b.setFocusable(true);
        b.setClickable(true);
        final GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        final int bg = main ? 0xFFC6F25B : 0x33FFFFFF;
        g.setColor(bg);
        b.setTextColor(main ? 0xFF06170D : 0xFFEEF6F3);
        b.setBackground(g);
        b.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean f) {
            g.setStroke(f ? dp(3) : 0, Color.WHITE);
            b.setScaleX(f ? 1.06f : 1f); b.setScaleY(f ? 1.06f : 1f);
        } });
        return b;
    }

    private final Runnable tick = new Runnable() { @Override public void run() {
        secs--; skipIn = Math.max(0, skipIn - 1);
        if (secs <= 0) { close(); return; }
        draw();
        ui.postDelayed(this, 1000);
    } };

    private void draw() {
        left.setText(Lang.t("ad") + " · " + secs);
        skip.setText(skipIn > 0 ? Lang.t("skipIn", "n", String.valueOf(skipIn)) : Lang.t("skip"));
        skip.setAlpha(skipIn > 0 ? 0.6f : 1f);
    }

    boolean back() { if (skipIn <= 0) close(); return true; }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) { if (e.getAction() == KeyEvent.ACTION_UP) back(); return true; }
        return super.dispatchKeyEvent(e);
    }

    void close() {
        if (done) return;
        done = true;
        ui.removeCallbacks(tick);
        host.closed();
    }
}
