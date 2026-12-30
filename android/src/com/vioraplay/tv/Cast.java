package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.videolan.libvlc.RendererDiscoverer;
import org.videolan.libvlc.RendererItem;
import org.videolan.libvlc.interfaces.ILibVLC;

import java.util.ArrayList;

/**
 * Play on a TV (phone only): the TVs and Chromecasts on the same Wi-Fi are looked for while the list is open,
 * the one chosen gets the video from VLC itself. A sheet over the player: the TVs found, and "stop" while
 * one plays.
 */
final class Cast {
    interface Pick { void on(RendererItem item, String name); } // item null: back to the phone

    private final Context c;
    private final FrameLayout root;
    private final float u;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayList<RendererDiscoverer> finders = new ArrayList<>();
    private final ArrayList<RendererItem> found = new ArrayList<>();
    private WifiManager.MulticastLock lock;
    private FrameLayout dim;
    private LinearLayout list;
    private TextView state;
    private Pick pick;
    private org.json.JSONObject L;

    Cast(Context c, FrameLayout root) {
        this.c = c;
        this.root = root;
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        u = Math.min(dm.widthPixels, dm.heightPixels) / 360f;
    }

    boolean shown() { return dim != null; }

    /** opens the list and starts looking; now: the name of the TV playing now ("" for none) */
    void show(ILibVLC vlc, String now, org.json.JSONObject words, Pick p) {
        if (dim != null || vlc == null) return;
        pick = p;
        L = words == null ? new org.json.JSONObject() : words;
        dim = new FrameLayout(c);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        dim.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { close(); } });
        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        sheet.setPadding(px(20), px(16), px(20), px(20));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF141A2E);
        float r = px(22);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(bg);
        dim.addView(sheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        sheet.addView(text(s("castT", "Play on a TV"), 17, Color.WHITE, true));
        state = text(s("castLook", "Looking for TVs on this Wi-Fi…"), 12.5f, 0xFFA6ACD2, false);
        state.setPadding(0, px(6), 0, px(10));
        sheet.addView(state);
        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        sheet.addView(list);
        if (!now.isEmpty()) {
            TextView stop = row("\u25A0  " + s("castStop", "Stop: play on the phone") + "  (" + now + ")", 0xFFFF8A8A);
            stop.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Pick k = pick; close(); k.on(null, ""); } });
            sheet.addView(stop, 2);
        }
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            lock = wm.createMulticastLock("vioraplay-cast"); // the TVs answer by multicast on the Wi-Fi
            lock.setReferenceCounted(false);
            lock.acquire();
        } catch (Throwable ignored) { lock = null; }
        try {
            for (RendererDiscoverer.Description d : RendererDiscoverer.list(vlc)) {
                final RendererDiscoverer f = new RendererDiscoverer(vlc, d.name);
                f.setEventListener(new RendererDiscoverer.EventListener() {
                    @Override public void onEvent(RendererDiscoverer.Event e) {
                        final RendererItem it = e.getItem();
                        if (it == null) return;
                        if (e.type == RendererDiscoverer.Event.ItemAdded) add(it);
                        else if (e.type == RendererDiscoverer.Event.ItemDeleted) remove(it);
                    }
                });
                if (f.start()) finders.add(f); else f.release();
            }
        } catch (Throwable ignored) { }
        ui.postDelayed(none, 8000);
    }

    private final Runnable none = new Runnable() { @Override public void run() {
        if (state != null && found.isEmpty()) state.setText(s("castNone", "No TV found. The phone and the TV (or Chromecast) must be on the same Wi-Fi."));
    } };

    private void add(final RendererItem it) {
        if (list == null) return;
        for (RendererItem x : found) if (x.name.equals(it.name)) return;
        if (!it.retain()) return;
        found.add(it);
        state.setText(s("castPick", "Choose the TV:"));
        final String name = it.displayName == null || it.displayName.isEmpty() ? it.name : it.displayName;
        TextView r = row("\uD83D\uDCFA  " + name, Color.WHITE);
        r.setTag(it.name);
        r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            it.retain(); // kept for the player; the list lets go of its own hold when it closes
            Pick k = pick;
            close();
            k.on(it, name);
        } });
        list.addView(r);
    }

    private void remove(RendererItem it) {
        if (list == null) return;
        for (int i = 0; i < list.getChildCount(); i++) if (it.name.equals(list.getChildAt(i).getTag())) { list.removeViewAt(i); break; }
        for (int i = 0; i < found.size(); i++) if (found.get(i).name.equals(it.name)) { found.remove(i).release(); break; }
    }

    void close() {
        ui.removeCallbacks(none);
        for (RendererDiscoverer f : finders) { try { f.stop(); f.release(); } catch (Throwable ignored) { } }
        finders.clear();
        for (RendererItem it : found) { try { it.release(); } catch (Throwable ignored) { } }
        found.clear();
        if (lock != null) { try { lock.release(); } catch (Throwable ignored) { } lock = null; }
        if (dim != null) root.removeView(dim);
        dim = null; list = null; state = null;
    }

    private TextView row(String s, int color) {
        TextView t = text(s, 15, color, true);
        t.setPadding(px(14), 0, px(14), 0);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(px(48));
        t.setClickable(true);
        t.setSingleLine(true);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1E2540);
        g.setCornerRadius(px(12));
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(8);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = Fonts.tv(new TextView(c));
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        if (bold) t.setTypeface(Fonts.bold());
        t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        return t;
    }

    private String s(String k, String def) { String v = L == null ? "" : L.optString(k, ""); return v.isEmpty() ? def : v; }
    private int px(float x) { return Math.round(x * u); }
}
