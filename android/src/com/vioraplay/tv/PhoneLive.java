package com.vioraplay.tv;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The live TV screen for phones, drawn by Android: the picture on top, the channel playing under it, then
 * "All ▾" (opens the list of categories from the bottom), "Favourites" and "Recent", then the channels.
 * A tap plays a channel; a tap on the one playing, the full-screen button or turning the phone shows it
 * full screen, where a swipe on the left changes the brightness and on the right the volume.
 * It uses the same channel list as the TV screen (kept in a file by LiveScreen).
 */
final class PhoneLive extends LiveBase {

    interface Host extends LiveScreen.Host {
        /** 0 upright, 1 lying down, 2 as the phone is held. */
        void orient(int how);
        void pauseToggle();
        boolean paused();
        boolean pip();
    }

    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float u;
    private final SharedPreferences prefs;
    private LiveScreen.Data d;
    private final ArrayList<String> favs = new ArrayList<>(), recent = new ArrayList<>();
    private JSONObject L;
    private int bg, panel, panel2, line, ink, muted, acc, on;

    private final ArrayList<String> groups = new ArrayList<>();
    private int mode = 0;          // 0 a category (or All), 1 favourites, 2 recent
    private String cat = "all";    // the category of mode 0
    private int[] shown = new int[0];
    private int playing = -1;
    private String query = "";
    private boolean full, fullBySensor, sensorArmed = true;
    private String[] tryUrls; private int tryAt;

    final FrameLayout videoBox;
    private final LinearLayout page, chips, searchRow, sheetBox;
    private final FrameLayout videoSlot, ctl, sheet;
    private final TextView msg, nowName, nowGroup, liveTag, allChip, favChip, recChip, ctlName, gestT, sheetHead;
    private final FrameLayout heartB, ctlPlay;
    private final Icons.View24 heartI, ctlPlayI;
    private final EditText search, sheetFind;
    private final RecyclerView list, sheetList;
    private final ChAdapter chAd = new ChAdapter();
    private final CatAdapter catAd = new CatAdapter();
    private final ArrayList<String> sheetCats = new ArrayList<>();
    private final LinearLayout ctlTop, ctlMid, strip;
    private final HorizontalScrollView stripScroll;
    private final View empty;
    private final OrientationEventListener sensor;

    PhoneLive(Context c, Host host, FrameLayout videoBox, String cfg) {
        super(c);
        this.host = host;
        this.videoBox = videoBox;
        Logos.init(c);
        prefs = c.getSharedPreferences("live", Context.MODE_PRIVATE);
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        u = Math.min(dm.widthPixels, dm.heightPixels) / 360f;
        String openId = "";
        try {
            JSONObject j = new JSONObject(cfg);
            L = j.optJSONObject("L");
            openId = j.optString("open", "");
            JSONArray f = j.optJSONArray("favs"), r = j.optJSONArray("recent");
            if (f != null) for (int i = 0; i < f.length(); i++) favs.add(f.optString(i));
            if (r != null) for (int i = 0; i < r.length(); i++) recent.add(r.optString(i));
            JSONObject col = j.optJSONObject("col");
            bg = col(col, "bg", "#0b0f2a"); panel = col(col, "panel", "#141a3d"); panel2 = col(col, "panel2", "#1b2350");
            line = col(col, "line", "#2c3570"); ink = col(col, "ink", "#f3f4ff"); muted = col(col, "muted", "#a6acd2");
            acc = col(col, "acc", "#f5c542"); on = col(col, "on", "#1a1200");
        } catch (Exception e) { L = new JSONObject(); }
        if (L == null) L = new JSONObject();
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setBackgroundColor(bg);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);

        page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        addView(page, new LayoutParams(-1, -1));

        /* the picture */
        videoSlot = new FrameLayout(c) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(Math.round(MeasureSpec.getSize(w) * 9 / 16f), MeasureSpec.EXACTLY));
            }
        };
        videoSlot.setBackgroundColor(Color.BLACK);
        page.addView(videoSlot, new LinearLayout.LayoutParams(-1, -2));
        msg = text(c, s("pick", "Choose a channel"), 13.5f, 0xFFC9CDEE, false);
        msg.setGravity(Gravity.CENTER);
        msg.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        msg.setPadding(px(24), 0, px(24), 0);
        videoSlot.addView(msg, new LayoutParams(-1, -1));

        /* the channel playing */
        LinearLayout info = new LinearLayout(c);
        info.setGravity(Gravity.CENTER_VERTICAL);
        info.setPadding(px(18), px(12), px(18), px(4));
        page.addView(info, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout ix = new LinearLayout(c);
        ix.setOrientation(LinearLayout.VERTICAL);
        info.addView(ix, new LinearLayout.LayoutParams(0, -2, 1));
        liveTag = text(c, "\u25CF  " + s("liveTag", "LIVE"), 10, Color.WHITE, true);
        liveTag.setPadding(px(7), px(3), px(7), px(3));
        liveTag.setBackground(box(0xFFFF3B4E, 0, 6, 0));
        ix.addView(liveTag, new LinearLayout.LayoutParams(-2, -2));
        nowName = text(c, "", 20, ink, true);
        nowName.setSingleLine(true);
        nowName.setEllipsize(TextUtils.TruncateAt.END);
        nowName.setPadding(0, px(7), 0, 0);
        ix.addView(nowName);
        nowGroup = text(c, "", 12.5f, muted, false);
        nowGroup.setSingleLine(true);
        nowGroup.setEllipsize(TextUtils.TruncateAt.END);
        nowGroup.setPadding(0, px(4), 0, 0);
        ix.addView(nowGroup);
        heartB = new FrameLayout(c);
        heartB.setBackground(circle(panel2, line));
        heartB.setClickable(true);
        heartB.setContentDescription("fav");
        heartI = new Icons.View24(c, "heart", ink);
        heartB.addView(heartI, new LayoutParams(px(21), px(21), Gravity.CENTER));
        heartB.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (playing >= 0) toggleFav(playing); } });
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(px(46), px(46));
        hl.setMarginStart(px(12));
        info.addView(heartB, hl);

        /* All ▾ · Favourites · Recent, or the search box */
        FrameLayout bar = new FrameLayout(c);
        page.addView(bar, new LinearLayout.LayoutParams(-1, px(58)));
        chips = new LinearLayout(c);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.setPadding(px(18), 0, px(18), 0);
        bar.addView(chips, new LayoutParams(-1, -1));
        allChip = chip(c, "");
        favChip = chip(c, "\u2661  " + s("fav", "Favourites"));
        recChip = chip(c, "\u21BA  " + s("recentS", "Recent"));
        chips.addView(allChip, new LinearLayout.LayoutParams(-2, px(38)));
        LinearLayout.LayoutParams cl2 = new LinearLayout.LayoutParams(-2, px(38));
        cl2.setMarginStart(px(8));
        chips.addView(favChip, cl2);
        LinearLayout.LayoutParams cl3 = new LinearLayout.LayoutParams(-2, px(38));
        cl3.setMarginStart(px(8));
        chips.addView(recChip, cl3);
        allChip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
            if (mode != 0) { mode = 0; showList(true); }
            openSheet();
        } });
        favChip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { mode = 1; showList(true); } });
        recChip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { mode = 2; showList(true); } });

        searchRow = new LinearLayout(c);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(px(18), px(8), px(18), px(8));
        searchRow.setVisibility(GONE);
        bar.addView(searchRow, new LayoutParams(-1, -1));
        search = field(c, s("search", "Search channels…"));
        searchRow.addView(search, new LinearLayout.LayoutParams(0, -1, 1));
        TextView sx = text(c, "\u2715", 16, muted, true);
        sx.setGravity(Gravity.CENTER);
        sx.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        sx.setClickable(true);
        sx.setContentDescription("closeSearch");
        sx.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeSearch(); } });
        searchRow.addView(sx, new LinearLayout.LayoutParams(px(42), -1));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int x, int y) { }
            public void onTextChanged(CharSequence a, int b, int x, int y) { }
            public void afterTextChanged(Editable e) { ui.removeCallbacks(doSearch); ui.postDelayed(doSearch, 250); }
        });
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { hideKeys(); return true; }
        });

        /* the channels */
        FrameLayout lw = new FrameLayout(c);
        page.addView(lw, new LinearLayout.LayoutParams(-1, 0, 1));
        list = new RecyclerView(c);
        list.setLayoutManager(new LinearLayoutManager(c));
        list.setItemAnimator(null);
        list.setHasFixedSize(true);
        list.setOverScrollMode(OVER_SCROLL_NEVER);
        list.setPadding(0, 0, 0, px(16));
        list.setClipToPadding(false);
        list.setAdapter(chAd);
        lw.addView(list, new LayoutParams(-1, -1));
        TextView none = text(c, s("none", "No results"), 14, muted, false);
        none.setGravity(Gravity.CENTER);
        none.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        empty = none;
        empty.setVisibility(GONE);
        lw.addView(empty, new LayoutParams(-1, px(140)));

        /* the video, moved into this screen while it is open */
        ViewGroup old = (ViewGroup) videoBox.getParent();
        if (old != null) old.removeView(videoBox);
        addView(videoBox, new LayoutParams(0, 0));
        videoBox.setVisibility(GONE);

        /* the buttons over the picture */
        ctl = new FrameLayout(c);
        ctl.setClickable(true);
        addView(ctl, new LayoutParams(0, 0));
        View topShade = new View(c);
        topShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x99000000, 0x00000000}));
        ctl.addView(topShade, new LayoutParams(-1, px(70)));
        View botShade = new View(c);
        botShade.setTag("bot");
        botShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xB3000000, 0x00000000}));
        ctl.addView(botShade, new LayoutParams(-1, px(110), Gravity.BOTTOM));
        ctlTop = new LinearLayout(c);
        ctlTop.setGravity(Gravity.CENTER_VERTICAL);
        ctlTop.setPadding(px(12), px(8), px(12), 0);
        ctl.addView(ctlTop, new LayoutParams(-1, px(52)));
        ctlTop.addView(round(c, "back", "back"), new LinearLayout.LayoutParams(px(36), px(36)));
        ctlName = text(c, "", 15, Color.WHITE, true);
        ctlName.setSingleLine(true);
        ctlName.setEllipsize(TextUtils.TruncateAt.END);
        ctlName.setPadding(px(10), 0, px(6), 0);
        ctlTop.addView(ctlName, new LinearLayout.LayoutParams(0, -2, 1));
        String[] tk = {"pip", "full", "search"};
        for (String k : tk) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(36), px(36));
            lp.setMarginStart(px(8));
            ctlTop.addView(round(c, k, k), lp);
        }
        ctlMid = new LinearLayout(c);
        ctlMid.setGravity(Gravity.CENTER);
        ctl.addView(ctlMid, new LayoutParams(-1, px(70), Gravity.CENTER));
        FrameLayout prev = round(c, "next", "prev");
        prev.setScaleX(-1);
        ctlMid.addView(prev, new LinearLayout.LayoutParams(px(44), px(44)));
        ctlPlay = new FrameLayout(c);
        ctlPlay.setBackground(circle(0x40FFFFFF, 0));
        ctlPlay.setClickable(true);
        ctlPlay.setContentDescription("pause");
        ctlPlayI = new Icons.View24(c, "pause", Color.WHITE);
        ctlPlay.addView(ctlPlayI, new LayoutParams(px(26), px(26), Gravity.CENTER));
        ctlPlay.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
            host.pauseToggle();
            ui.postDelayed(new Runnable() { @Override public void run() { paintPlay(); } }, 150);
            showCtl();
        } });
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(px(58), px(58));
        pl.setMargins(px(34), 0, px(34), 0);
        ctlMid.addView(ctlPlay, pl);
        ctlMid.addView(round(c, "next", "next"), new LinearLayout.LayoutParams(px(44), px(44)));
        stripScroll = new HorizontalScrollView(c);
        stripScroll.setHorizontalScrollBarEnabled(false);
        stripScroll.setClipToPadding(false);
        stripScroll.setPadding(px(18), 0, px(18), 0);
        strip = new LinearLayout(c);
        stripScroll.addView(strip);
        LayoutParams sl = new LayoutParams(-1, px(46), Gravity.BOTTOM);
        sl.bottomMargin = px(16);
        ctl.addView(stripScroll, sl);
        gestT = text(c, "", 14, Color.WHITE, true);
        gestT.setPadding(px(16), px(10), px(16), px(10));
        gestT.setBackground(box(0xB3000000, 0, 14, 0));
        gestT.setVisibility(GONE);
        ctl.addView(gestT, new LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP));
        ctl.setOnTouchListener(touch);

        /* the categories, from the bottom */
        sheet = new FrameLayout(c);
        sheet.setBackgroundColor(0x8C05071A);
        sheet.setClickable(true);
        sheet.setVisibility(GONE);
        sheet.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeSheet(); } });
        addView(sheet, new LayoutParams(-1, -1));
        sheetBox = new LinearLayout(c);
        sheetBox.setOrientation(LinearLayout.VERTICAL);
        sheetBox.setClickable(true);
        sheetBox.setPadding(0, px(10), 0, 0);
        sheet.addView(sheetBox, new LayoutParams(-1, (int) (Math.max(dm.widthPixels, dm.heightPixels) * 0.7f), Gravity.BOTTOM));
        View grab = new View(c);
        grab.setBackground(box(line, 0, 2, 0));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(px(40), px(4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.bottomMargin = px(12);
        sheetBox.addView(grab, gl);
        LinearLayout sh = new LinearLayout(c);
        sh.setGravity(Gravity.CENTER_VERTICAL);
        sh.setPadding(px(18), 0, px(18), px(10));
        sheetBox.addView(sh, new LinearLayout.LayoutParams(-1, -2));
        TextView st = text(c, s("cats", "Categories"), 18, ink, true);
        sh.addView(st, new LinearLayout.LayoutParams(0, -2, 1));
        sheetHead = text(c, "", 12, muted, false);
        sh.addView(sheetHead);
        sheetFind = field(c, s("findCat", "Find a category"));
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, px(42));
        fl.setMargins(px(18), 0, px(18), px(8));
        sheetBox.addView(sheetFind, fl);
        sheetFind.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int x, int y) { }
            public void onTextChanged(CharSequence a, int b, int x, int y) { }
            public void afterTextChanged(Editable e) { fillSheet(); }
        });
        sheetList = new RecyclerView(c);
        sheetList.setLayoutManager(new LinearLayoutManager(c));
        sheetList.setItemAnimator(null);
        sheetList.setAdapter(catAd);
        sheetBox.addView(sheetList, new LinearLayout.LayoutParams(-1, 0, 1));

        paintColors();

        d = LiveScreen.load(c);
        if (d == null) d = LiveScreen.parse("");
        groups.addAll(d.groups.keySet());
        mode = prefs.getInt("pmode", 0);
        cat = prefs.getString("pcat", "all");
        if (!cat.equals("all") && !d.groups.containsKey(cat)) cat = "all";
        if (!openId.isEmpty() && d.byId.containsKey(openId)) { recent.remove(openId); recent.add(0, openId); mode = 0; cat = "all"; }
        showList(false);
        String cur = recent.isEmpty() ? null : recent.get(0);
        final int start = cur != null && d.byId.containsKey(cur) ? d.byId.get(cur) : -1;
        post(new Runnable() { @Override public void run() {
            if (start >= 0) {
                play(start);
                int pos = indexIn(shown, start);
                if (pos > 2) ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(pos, px(80));
            }
        } });

        sensor = new OrientationEventListener(c) {
            @Override public void onOrientationChanged(int a) {
                if (a == ORIENTATION_UNKNOWN || playing < 0 || !autoRotate()) return;
                boolean land = (a > 60 && a < 120) || (a > 240 && a < 300), port = a < 25 || a > 335;
                if (port) sensorArmed = true;
                if (land && !full && sensorArmed && sheet.getVisibility() != VISIBLE) { fullBySensor = true; setFull(true); }
                else if (port && full && fullBySensor) setFull(false);
            }
        };
        if (sensor.canDetectOrientation()) sensor.enable();
    }

    /* ================= the lists ================= */
    private void showList(boolean top) {
        query = "";
        if (mode == 1 || mode == 2) {
            List<String> src = mode == 1 ? favs : recent;
            ArrayList<Integer> a = new ArrayList<>();
            for (String i : src) { Integer k = d.byId.get(i); if (k != null) a.add(k); }
            shown = new int[a.size()];
            for (int i = 0; i < shown.length; i++) shown[i] = a.get(i);
        } else if (cat.equals("all")) {
            shown = new int[d.n];
            for (int i = 0; i < d.n; i++) shown[i] = i;
        } else {
            int[] g = d.groups.get(cat);
            shown = g == null ? new int[0] : g;
        }
        prefs.edit().putInt("pmode", mode).putString("pcat", cat).apply();
        chAd.notifyDataSetChanged();
        if (top) list.scrollToPosition(0);
        empty.setVisibility(shown.length == 0 ? VISIBLE : GONE);
        paintChips();
    }

    private final Runnable doSearch = new Runnable() { @Override public void run() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) { showList(true); return; }
        query = q;
        ArrayList<Integer> a = new ArrayList<>();
        for (int i = 0; i < d.n && a.size() < 2000; i++) if (d.name[i].toLowerCase(Locale.ROOT).contains(q)) a.add(i);
        shown = new int[a.size()];
        for (int i = 0; i < shown.length; i++) shown[i] = a.get(i);
        chAd.notifyDataSetChanged();
        list.scrollToPosition(0);
        empty.setVisibility(shown.length == 0 ? VISIBLE : GONE);
    } };

    private void openSearch() {
        if (full) setFull(false);
        chips.setVisibility(INVISIBLE);
        searchRow.setVisibility(VISIBLE);
        search.requestFocus();
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.showSoftInput(search, 0);
    }

    private void closeSearch() {
        hideKeys();
        search.setText("");
        searchRow.setVisibility(GONE);
        chips.setVisibility(VISIBLE);
        requestFocus();
        showList(true);
    }

    private void paintChips() {
        String name = cat.equals("all") ? s("all", "All") : cat;
        allChip.setText(name + "  \u25BE");
        chipOn(allChip, mode == 0);
        chipOn(favChip, mode == 1);
        chipOn(recChip, mode == 2);
    }

    /* ================= the categories, from the bottom ================= */
    private void openSheet() {
        sheetFind.setText("");
        fillSheet();
        sheetHead.setText(groups.size() + " " + s("catsN", "categories"));
        sheet.setVisibility(VISIBLE);
        sheet.bringToFront();
        sheetBox.setTranslationY(px(300));
        sheetBox.animate().translationY(0).setDuration(180).start();
        int at = sheetCats.indexOf(cat);
        if (at > 3) ((LinearLayoutManager) sheetList.getLayoutManager()).scrollToPositionWithOffset(at, px(120));
    }

    private void fillSheet() {
        String q = sheetFind.getText().toString().trim().toLowerCase(Locale.ROOT);
        sheetCats.clear();
        if (q.isEmpty()) sheetCats.add("all");
        for (String g : groups) if (q.isEmpty() || g.toLowerCase(Locale.ROOT).contains(q)) sheetCats.add(g);
        catAd.notifyDataSetChanged();
    }

    private void closeSheet() {
        hideKeys();
        sheet.setVisibility(GONE);
        requestFocus();
    }

    /* ================= playing ================= */
    private void play(int k) {
        if (k < 0 || k >= d.n) return;
        int was = playing;
        playing = k;
        String id = d.id[k];
        recent.remove(id);
        recent.add(0, id);
        while (recent.size() > 40) recent.remove(recent.size() - 1);
        host.js("window.nativeLive&&nativeLive('play'," + JSONObject.quote(id) + ",0)");
        nowName.setText(d.name[k]);
        nowGroup.setText((k + 1) + "  ·  " + d.group[k]);
        ctlName.setText((k + 1) + "  " + d.name[k]);
        paintHeart();
        tryUrls = LiveScreen.tries(d.url[k]);
        tryAt = 0;
        startTry();
        int pw = indexIn(shown, was), pn = indexIn(shown, k);
        if (pw >= 0) chAd.notifyItemChanged(pw);
        if (pn >= 0) chAd.notifyItemChanged(pn);
        if (full) fillStrip();
        paintPlay();
        showCtl();
    }

    private void startTry() {
        msg.setText(s("loading", "Loading…"));
        msg.setVisibility(VISIBLE);
        videoBox.setVisibility(VISIBLE);
        placeVideo();
        host.play(tryUrls[tryAt]);
        ui.removeCallbacks(slow);
        ui.postDelayed(slow, tryAt == tryUrls.length - 1 ? 30000 : 12000);
    }

    private final Runnable slow = new Runnable() { @Override public void run() { failed(); } };

    @Override void onReady() { ui.removeCallbacks(slow); msg.setVisibility(GONE); paintPlay(); }

    @Override void failed() {
        ui.removeCallbacks(slow);
        if (tryUrls != null && tryAt + 1 < tryUrls.length) { tryAt++; startTry(); return; }
        host.stop();
        videoBox.setVisibility(GONE);
        msg.setText(s("err", "Stream unavailable") + "\n" + s("errD", ""));
        msg.setVisibility(VISIBLE);
        msg.bringToFront();
    }

    private void zap(int dir) {
        if (shown.length == 0) return;
        int p = indexIn(shown, playing);
        p = p < 0 ? 0 : (p + dir + shown.length) % shown.length;
        play(shown[p]);
    }

    private void toggleFav(int k) {
        String id = d.id[k];
        boolean was = favs.remove(id);
        if (!was) favs.add(0, id);
        host.js("window.nativeLive&&nativeLive('fav'," + JSONObject.quote(id) + "," + (was ? 0 : 1) + ")");
        if (mode == 1 && query.isEmpty()) showList(false);
        else { int p = indexIn(shown, k); if (p >= 0) chAd.notifyItemChanged(p); }
        if (k == playing) paintHeart();
    }

    private void paintHeart() {
        boolean f = playing >= 0 && favs.contains(d.id[playing]);
        heartI.color(f ? 0xFFFF5D6C : ink);
        heartI.fill(f);
    }

    private void paintPlay() { ctlPlayI.set(host.paused() ? "tri" : "pause", Color.WHITE); ctlPlayI.fill(host.paused()); }

    /* ================= full screen ================= */
    private void setFull(boolean f) {
        if (full == f) return;
        full = f;
        if (!f) { fullBySensor = false; sensorArmed = false; }
        if (f) { hideKeys(); if (sheet.getVisibility() == VISIBLE) closeSheet(); }
        host.orient(f ? 1 : 0);
        Activity a = getContext() instanceof Activity ? (Activity) getContext() : null;
        if (a != null) {
            if (f) a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            else a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
        if (f) fillStrip();
        placeVideo();
        showCtl();
    }

    boolean isFull() { return full; }

    /** Back from the small window: the picture returns to its place. */
    void afterPip() { placeVideo(); }

    private boolean inPip() {
        return android.os.Build.VERSION.SDK_INT >= 24 && getContext() instanceof Activity && ((Activity) getContext()).isInPictureInPictureMode();
    }

    private void placeVideo() {
        if (inPip()) return; // the small window shows the picture alone
        LayoutParams lp;
        if (full) lp = new LayoutParams(-1, -1);
        else {
            android.graphics.Rect r = new android.graphics.Rect(0, 0, videoSlot.getWidth(), videoSlot.getHeight());
            offsetDescendantRectToMyCoords(videoSlot, r);
            lp = new LayoutParams(r.width(), r.height());
            lp.leftMargin = r.left;
            lp.topMargin = r.top;
            lp.gravity = Gravity.TOP | Gravity.LEFT;
        }
        page.setVisibility(full ? INVISIBLE : VISIBLE);
        ViewGroup.LayoutParams o = videoBox.getLayoutParams();
        boolean same = o instanceof LayoutParams && o.width == lp.width && o.height == lp.height
                && ((LayoutParams) o).leftMargin == lp.leftMargin && ((LayoutParams) o).topMargin == lp.topMargin;
        if (!same) {
            videoBox.setLayoutParams(lp);
            videoBox.post(new Runnable() { @Override public void run() { host.fitVideo(); } });
        }
        LayoutParams cp = new LayoutParams(lp.width, lp.height);
        cp.leftMargin = lp.leftMargin;
        cp.topMargin = lp.topMargin;
        cp.gravity = lp.gravity;
        ctl.setLayoutParams(cp);
        ctl.bringToFront();
        if (sheet.getVisibility() == VISIBLE) sheet.bringToFront();
        ctlMid.setVisibility(full ? VISIBLE : GONE);
        stripScroll.setVisibility(full ? VISIBLE : GONE);
        ctl.findViewWithTag("bot").setVisibility(full ? VISIBLE : GONE);
        ctlName.setVisibility(full ? VISIBLE : INVISIBLE);
    }

    private void fillStrip() {
        strip.removeAllViews();
        if (shown.length == 0) return;
        Context c = getContext();
        int p = Math.max(0, indexIn(shown, playing));
        int from = Math.max(0, p - 10), to = Math.min(shown.length, from + 30);
        for (int i = from; i < to; i++) {
            final int k = shown[i];
            LinearLayout b = new LinearLayout(c);
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(px(5), px(5), px(12), px(5));
            b.setBackground(box(0xB30B0F2A, k == playing ? acc : 0x26FFFFFF, 12, k == playing ? 1.5f : 1));
            b.setClickable(true);
            b.addView(logo(c, k, 32), new LinearLayout.LayoutParams(px(32), px(32)));
            TextView t = text(c, d.name[k], 11.5f, Color.WHITE, true);
            t.setSingleLine(true);
            t.setMaxWidth(px(120));
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(px(8), 0, 0, 0);
            b.addView(t);
            b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { play(k); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -1);
            lp.setMarginEnd(px(8));
            strip.addView(b, lp);
        }
        final int at = p - from;
        stripScroll.post(new Runnable() { @Override public void run() {
            View v = strip.getChildAt(at);
            if (v != null) stripScroll.scrollTo(Math.max(0, v.getLeft() - px(60)), 0);
        } });
    }

    /* the buttons over the picture come for a few seconds after a tap */
    private void showCtl() {
        for (int i = 0; i < ctl.getChildCount(); i++) if (ctl.getChildAt(i) != gestT) ctl.getChildAt(i).animate().alpha(1).setDuration(150).start();
        ctlShown = true;
        ui.removeCallbacks(hideCtl);
        ui.postDelayed(hideCtl, full ? 4000 : 3500);
    }
    private boolean ctlShown = true;
    private final Runnable hideCtl = new Runnable() { @Override public void run() {
        if (playing < 0) return;
        ctlShown = false;
        for (int i = 0; i < ctl.getChildCount(); i++) if (ctl.getChildAt(i) != gestT) ctl.getChildAt(i).animate().alpha(0).setDuration(250).start();
    } };

    /* a tap shows the buttons; in full screen a swipe up or down on the left sets the brightness, on the right the volume */
    private float downX, downY, startVal;
    private boolean swiping, swipeLeft;
    private final OnTouchListener touch = new OnTouchListener() {
        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY(); swiping = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = downY - e.getY();
                    if (!full) return true;
                    if (!swiping && Math.abs(dy) > px(14) && Math.abs(dy) > Math.abs(e.getX() - downX)) {
                        swiping = true;
                        swipeLeft = downX < v.getWidth() / 2f;
                        startVal = swipeLeft ? brightness() : volume();
                    }
                    if (swiping) {
                        float val = Math.max(0, Math.min(1, startVal + dy / (v.getHeight() * 0.8f)));
                        if (swipeLeft) setBrightness(val); else setVolume(val);
                        gestT.setText((swipeLeft ? "\u2600  " : "\uD83D\uDD0A  ") + Math.round(val * 100) + "%");
                        gestT.setVisibility(VISIBLE);
                        LayoutParams gl = (LayoutParams) gestT.getLayoutParams();
                        gl.topMargin = px(70);
                        gestT.setLayoutParams(gl);
                        ui.removeCallbacks(hideGest);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (swiping) { ui.postDelayed(hideGest, 700); return true; }
                    if (ctlShown && playing >= 0) hideCtl.run(); else showCtl();
                    return true;
            }
            return true;
        }
    };
    private final Runnable hideGest = new Runnable() { @Override public void run() { gestT.setVisibility(GONE); } };

    private float brightness() {
        if (!(getContext() instanceof Activity)) return 0.5f;
        float b = ((Activity) getContext()).getWindow().getAttributes().screenBrightness;
        if (b >= 0) return b;
        try { return android.provider.Settings.System.getInt(getContext().getContentResolver(), android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f; }
        catch (Exception x) { return 0.5f; }
    }
    private void setBrightness(float v) {
        if (!(getContext() instanceof Activity)) return;
        WindowManager.LayoutParams a = ((Activity) getContext()).getWindow().getAttributes();
        a.screenBrightness = Math.max(0.02f, v);
        ((Activity) getContext()).getWindow().setAttributes(a);
    }
    private float volume() {
        AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return 0.5f;
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }
    private void setVolume(float v) {
        AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(v * am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0);
    }

    private boolean autoRotate() {
        try { return android.provider.Settings.System.getInt(getContext().getContentResolver(), android.provider.Settings.System.ACCELEROMETER_ROTATION) == 1; }
        catch (Exception e) { return false; }
    }

    /* ================= back and leaving ================= */
    /** The back key: closes what is open, one step at a time. */
    void back() {
        if (sheet.getVisibility() == VISIBLE) { closeSheet(); return; }
        if (full) { setFull(false); return; }
        if (searchRow.getVisibility() == VISIBLE) { closeSearch(); return; }
        close();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP) back();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private boolean closed;
    @Override void close() {
        if (closed) return;
        closed = true;
        ui.removeCallbacksAndMessages(null);
        sensor.disable();
        hideKeys();
        if (full) { full = false; host.orient(0); if (getContext() instanceof Activity) ((Activity) getContext()).getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE); }
        host.stop();
        removeView(videoBox);
        host.closed();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        post(new Runnable() { @Override public void run() { if (videoBox.getParent() == PhoneLive.this) placeVideo(); } });
    }

    private void hideKeys() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(getWindowToken(), 0);
    }

    /* ================= rows ================= */
    private final class ChAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return shown.length; }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
            Context c = p.getContext();
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(18), 0, px(10), 0);
            row.setClickable(true);
            row.setLayoutParams(new RecyclerView.LayoutParams(-1, px(64)));
            TextView no = text(c, "", 12, muted, true);
            no.setGravity(Gravity.CENTER);
            no.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            row.addView(no, new LinearLayout.LayoutParams(px(34), -2));
            FrameLayout lg = new FrameLayout(c);
            LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(px(42), px(42));
            ll.setMarginStart(px(6));
            row.addView(lg, ll);
            LinearLayout tx = new LinearLayout(c);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.setPadding(px(12), 0, px(6), 0);
            row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
            TextView name = text(c, "", 14, ink, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            tx.addView(name);
            TextView grp = text(c, "", 11.5f, muted, false);
            grp.setSingleLine(true);
            grp.setEllipsize(TextUtils.TruncateAt.END);
            grp.setPadding(0, px(4), 0, 0);
            tx.addView(grp);
            FrameLayout hb = new FrameLayout(c);
            hb.setClickable(true);
            hb.addView(new Icons.View24(c, "heart", muted), new LayoutParams(px(20), px(20), Gravity.CENTER));
            row.addView(hb, new LinearLayout.LayoutParams(px(44), px(44)));
            final RecyclerView.ViewHolder h = new RecyclerView.ViewHolder(row) { };
            row.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = h.getBindingAdapterPosition();
                if (pos < 0 || pos >= shown.length) return;
                hideKeys();
                if (shown[pos] == playing) setFull(true); else play(shown[pos]);
            } });
            hb.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = h.getBindingAdapterPosition();
                if (pos >= 0 && pos < shown.length) toggleFav(shown[pos]);
            } });
            return h;
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            LinearLayout row = (LinearLayout) h.itemView;
            int k = shown[i];
            boolean now = k == playing, fav = favs.contains(d.id[k]);
            row.setBackgroundColor(now ? (acc & 0x00FFFFFF) | 0x14000000 : 0);
            TextView no = (TextView) row.getChildAt(0);
            no.setText(String.valueOf(k + 1));
            no.setTextColor(now ? acc : muted);
            FrameLayout lg = (FrameLayout) row.getChildAt(1);
            lg.removeAllViews();
            lg.addView(logo(row.getContext(), k, 42), new LayoutParams(-1, -1));
            LinearLayout tx = (LinearLayout) row.getChildAt(2);
            TextView name = (TextView) tx.getChildAt(0);
            name.setText(d.name[k]);
            name.setTextColor(now ? acc : ink);
            ((TextView) tx.getChildAt(1)).setText(d.group[k]);
            Icons.View24 hv = (Icons.View24) ((FrameLayout) row.getChildAt(3)).getChildAt(0);
            hv.color(fav ? 0xFFFF5D6C : 0xFF5B6290);
            hv.fill(fav);
        }
    }

    private final class CatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return sheetCats.size(); }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
            Context c = p.getContext();
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(18), 0, px(18), 0);
            row.setClickable(true);
            row.setLayoutParams(new RecyclerView.LayoutParams(-1, px(50)));
            TextView name = text(c, "", 14.5f, ink, false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView n = text(c, "", 12, muted, false);
            row.addView(n);
            Icons.View24 ck = new Icons.View24(c, "check", acc);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(px(18), px(18));
            cl.setMarginStart(px(12));
            row.addView(ck, cl);
            final RecyclerView.ViewHolder h = new RecyclerView.ViewHolder(row) { };
            row.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = h.getBindingAdapterPosition();
                if (pos < 0 || pos >= sheetCats.size()) return;
                cat = sheetCats.get(pos);
                mode = 0;
                closeSheet();
                showList(true);
            } });
            return h;
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            LinearLayout row = (LinearLayout) h.itemView;
            String g = sheetCats.get(i);
            boolean sel = g.equals(cat);
            row.setBackgroundColor(sel ? (acc & 0x00FFFFFF) | 0x1A000000 : 0);
            TextView name = (TextView) row.getChildAt(0);
            name.setText(g.equals("all") ? s("all", "All") : g);
            name.setTextColor(sel ? acc : ink);
            name.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            int[] a = g.equals("all") ? null : d.groups.get(g);
            ((TextView) row.getChildAt(1)).setText(String.format(Locale.US, "%,d", g.equals("all") ? d.n : a == null ? 0 : a.length));
            row.getChildAt(2).setVisibility(sel ? VISIBLE : INVISIBLE);
        }
    }

    /* ================= helpers ================= */
    private void paintColors() {
        sheetBox.setBackground(top(panel, 26));
        search.setBackground(box(panel, acc, 22, 1.5f));
        sheetFind.setBackground(box(bg, line, 21, 1));
    }

    /** A channel's logo, or its first letters on a colour when it has none. */
    private View logo(Context c, int k, int size) {
        FrameLayout f = new FrameLayout(c);
        int[] pal = {0xFF6A1B9A, 0xFFC49A12, 0xFF1565C0, 0xFF00897B, 0xFFE53935, 0xFF2E7D32, 0xFFAD1457, 0xFF283593};
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{pal[Math.abs(d.name[k].hashCode()) % pal.length], 0xFF0B0F2A});
        g.setCornerRadius(px(size * 0.26f));
        f.setBackground(g);
        f.setClipToOutline(true);
        String nm = d.name[k].replaceAll("[^\\p{L}\\p{N} ]", " ").trim();
        String[] w = nm.split("\\s+");
        String ab = w.length == 0 || w[0].isEmpty() ? "TV" : (w[0].substring(0, 1) + (w.length > 1 && !w[1].isEmpty() ? w[1].substring(0, 1) : w[0].length() > 1 ? w[0].substring(1, 2) : "")).toUpperCase(Locale.ROOT);
        TextView t = text(c, ab, Math.max(10, size / 3.4f), Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        f.addView(t, new LayoutParams(-1, -1));
        if (!d.logo[k].isEmpty()) {
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setPadding(px(3), px(3), px(3), px(3));
            f.addView(iv, new LayoutParams(-1, -1));
            Logos.show(iv, d.logo[k], px(size));
        }
        return f;
    }

    private FrameLayout round(Context c, String icon, final String what) {
        FrameLayout b = new FrameLayout(c);
        b.setBackground(circle(0x59000000, 0));
        b.setClickable(true);
        b.setContentDescription(what);
        b.addView(new Icons.View24(c, icon, Color.WHITE), new LayoutParams(px(18), px(18), Gravity.CENTER));
        b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
            switch (what) {
                case "back": back(); break;
                case "pip": host.pip(); break;
                case "full": if (playing >= 0) setFull(!full); break;
                case "search": openSearch(); break;
                case "prev": zap(-1); break;
                case "next": zap(1); break;
            }
            if (!what.equals("search") && !what.equals("back")) showCtl();
        } });
        return b;
    }

    private TextView chip(Context c, String s) {
        TextView t = text(c, s, 12.5f, ink, true);
        t.setGravity(Gravity.CENTER);
        t.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        t.setPadding(px(14), 0, px(14), 0);
        t.setClickable(true);
        t.setSingleLine(true);
        t.setMaxWidth(px(150));
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
    private void chipOn(TextView t, boolean sel) {
        t.setBackground(box(sel ? acc : 0, sel ? acc : line, 19, 1));
        t.setTextColor(sel ? on : 0xFFC9CDEE);
    }

    private EditText field(Context c, String hint) {
        EditText e = new EditText(c);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setHintTextColor(muted);
        e.setTextColor(ink);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(14));
        e.setPadding(px(16), 0, px(16), 0);
        e.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        e.setIncludeFontPadding(false);
        return e;
    }

    private static int indexIn(int[] a, int v) { for (int i = 0; i < a.length; i++) if (a[i] == v) return i; return -1; }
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
    private Drawable circle(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        if (stroke != 0) g.setStroke(Math.max(1, px(1.5f)), stroke);
        return g;
    }
    private Drawable top(int fill, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        float x = px(r);
        g.setCornerRadii(new float[]{x, x, x, x, 0, 0, 0, 0});
        return g;
    }
    private Drawable box(int fill, int stroke, float radius, float strokeW) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radius));
        if (strokeW > 0 && stroke != 0) g.setStroke(Math.max(1, px(strokeW)), stroke);
        return g;
    }
}
