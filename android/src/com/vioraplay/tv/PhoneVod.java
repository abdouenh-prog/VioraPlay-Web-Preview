package com.vioraplay.tv;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Films or series for phones, drawn by Android.
 * The list: "All ▾" (the categories open from the bottom), Favourites, Recent, a sort, and three posters a row.
 * A title's page: the picture, the poster, Play / Resume, the story and cast, the seasons and episodes, and more like it.
 * Play shows the film on the whole screen, sideways; a swipe on the left sets the brightness, on the right the
 * volume, and two taps go 10 seconds back or on.
 */
final class PhoneVod extends VodBase {

    interface Host extends VodScreen.Host {
        /** 0 upright, 1 lying down. */
        void orient(int how);
        boolean pip();
        /** the list of TVs to play on */
        void cast(JSONObject words);
    }

    private String castOn = "";
    /** the video plays on that TV now ("": back on the phone) */
    void casting(String name) {
        castOn = name;
        if (name.isEmpty()) { pState.setVisibility(GONE); return; }
        pState.setText("\uD83D\uDCFA  " + s("castOn", "Playing on") + " " + name);
        pState.setVisibility(VISIBLE);
    }

    private final Host host;
    private final String kind;
    private final boolean movie;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float u;
    private final SharedPreferences prefs;
    private JSONObject L = new JSONObject();
    private int bg, panel, panel2, line, ink, muted, acc, on;
    private boolean autoNext = true;
    private String openId = "";
    private boolean autoPlay; // opened by the home's Play: start as soon as the details are found
    private final Table t;
    private final ArrayList<String> favs = new ArrayList<>(), recent = new ArrayList<>(), contIds = new ArrayList<>();
    private final Map<String, Integer> contPm = new HashMap<>();
    private final ArrayList<String> groups = new ArrayList<>();

    private int mode; // 0 list, 1 details, 2 player
    private int filter; // 0 a category, 1 favourites, 2 recent
    private String cat = "all";
    private int sort; // 0 newest, 1 A-Z, 2 rating, 3 year
    private int[] shown = new int[0];
    private InlineAd inl;                                     // ads inside this screen (null: none)
    private final InlineAd.Slots slots = new InlineAd.Slots(); // where they sit between the posters
    private FrameLayout detAd;                                // the one on a title's page, above "More like this"
    private String query = "";
    private int sortJob;

    /* list */
    private final LinearLayout page, chips, searchRow;
    private final TextView allChip, favChip, recChip, countT, sortT, empty;
    private final EditText search;
    private final RecyclerView grid;
    private final GridAdapter gridAd = new GridAdapter();

    /* details */
    private final ScrollView det;
    private final LinearLayout detCol, movieBox, serBox, epBox;
    private final ImageView detBack, detPoster;
    private final TextView detTitle, detMeta, detPlot, castHead, resumeT, playBtn, startBtn, seasonChip, epCount, moreHead;
    private final LinearLayout tags, moreRow, castRow;
    private final HorizontalScrollView moreScroll, castScroll, epScroll;
    private final Bar resumeBar;
    private final FrameLayout detFav;
    private final Icons.View24 detFavI;
    private int detRow = -1;
    private String detId;
    private JSONObject info;
    private final ArrayList<JSONObject> seasons = new ArrayList<>();
    private int seasonSel;

    /* player */
    final FrameLayout videoBox;
    private final FrameLayout vidLayer, ctl;
    private final TextView pState, pPos, pDur, cueT, gestT, ctlName;
    private final Bar pBar;
    private final Icons.View24 playI;
    private final LinearLayout ctlTop;
    private String playId;
    private int playSeason = -1, playEp = -1;
    private boolean ready, failedNow, full, closed;
    private long lastSave;

    /* the list of choices from the bottom */
    private final FrameLayout sheet;
    private final LinearLayout sheetBox;
    private final TextView sheetTitle, sheetSub;
    private final EditText sheetFind;
    private final RecyclerView sheetList;
    private final PickAdapter pickAd = new PickAdapter();
    private String[] pickLabels = new String[0], pickCounts = new String[0];
    private int[] pickShown = new int[0];
    private int pickSel;
    private Pick pickDone;

    private interface Pick { void done(int i); }


    PhoneVod(Context c, Host host, FrameLayout videoBox, String kind, String cfg) {
        super(c);
        this.host = host;
        this.kind = kind;
        this.movie = kind.equals("movie");
        this.videoBox = videoBox;
        Logos.init(c);
        prefs = c.getSharedPreferences("vod", Context.MODE_PRIVATE);
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        u = Math.min(dm.widthPixels, dm.heightPixels) / 360f;
        try {
            JSONObject j = new JSONObject(cfg);
            if (j.optJSONObject("L") != null) L = j.optJSONObject("L");
            autoNext = j.optBoolean("autoNext", true);
            openId = j.optString("open", "");
            autoPlay = j.optInt("play") == 1;
            inl = InlineAd.from(j.optJSONObject("inl"));
            JSONArray f = j.optJSONArray("favs"), r = j.optJSONArray("recent"), ct = j.optJSONArray("cont");
            if (f != null) for (int i = 0; i < f.length(); i++) favs.add(f.optString(i));
            if (r != null) for (int i = 0; i < r.length(); i++) recent.add(r.optString(i));
            if (ct != null) for (int i = 0; i < ct.length(); i++) {
                JSONArray e = ct.optJSONArray(i);
                if (e == null) continue;
                contIds.add(e.optString(0));
                contPm.put(e.optString(0), e.optInt(1));
            }
            JSONObject col = j.optJSONObject("col");
            bg = col(col, "bg", "#0b0f2a"); panel = col(col, "panel", "#141a3d"); panel2 = col(col, "panel2", "#1b2350");
            line = col(col, "line", "#2c3570"); ink = col(col, "ink", "#f3f4ff"); muted = col(col, "muted", "#a6acd2");
            acc = col(col, "acc", "#f5c542"); on = col(col, "on", "#1a1200");
        } catch (Exception e) {
            bg = 0xFF0B0F2A; panel = 0xFF141A3D; panel2 = 0xFF1B2350; line = 0xFF2C3570; ink = 0xFFF3F4FF; muted = 0xFFA6ACD2; acc = 0xFFF5C542; on = 0xFF1A1200;
        }
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setBackgroundColor(bg);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);
        t = Table.load(c, kind);
        groups.addAll(t.groups.keySet());

        /* ================= the list ================= */
        page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        addView(page, new LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(14), px(10), px(14), 0);
        page.addView(top, new LinearLayout.LayoutParams(-1, px(60)));
        top.addView(round(c, "back", "back", panel2), new LinearLayout.LayoutParams(px(40), px(40)));
        TextView title = text(c, s("title", movie ? "Movies" : "Series"), 21, ink, true);
        title.setPadding(px(12), 0, 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(round(c, "search", "search", panel2), new LinearLayout.LayoutParams(px(40), px(40)));

        FrameLayout bar = new FrameLayout(c);
        page.addView(bar, new LinearLayout.LayoutParams(-1, px(56)));
        chips = new LinearLayout(c);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.setPadding(px(16), 0, px(16), 0);
        bar.addView(chips, new LayoutParams(-1, -1));
        allChip = chip(c, "");
        favChip = chip(c, "\u2661  " + s("fav", "Favourites"));
        recChip = chip(c, "\u21BA  " + s("recentS", "Recent"));
        chips.addView(allChip, new LinearLayout.LayoutParams(-2, px(38)));
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(-2, px(38));
        c2.setMarginStart(px(8));
        chips.addView(favChip, c2);
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(-2, px(38));
        c3.setMarginStart(px(8));
        chips.addView(recChip, c3);
        allChip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (filter != 0) { filter = 0; showList(true); } pickCat(); } });
        favChip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { filter = 1; showList(true); } });
        recChip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { filter = 2; showList(true); } });
        searchRow = new LinearLayout(c);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(px(16), px(8), px(10), px(8));
        searchRow.setVisibility(GONE);
        bar.addView(searchRow, new LayoutParams(-1, -1));
        search = field(c, s("search", "Search…"));
        search.setBackground(box(panel, acc, 22, 1.5f));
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
            public void afterTextChanged(Editable e) { ui.removeCallbacks(doSearch); ui.postDelayed(doSearch, 350); }
        });
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { hideKeys(); return true; }
        });

        LinearLayout sl = new LinearLayout(c);
        sl.setGravity(Gravity.CENTER_VERTICAL);
        sl.setPadding(px(18), 0, px(12), 0);
        page.addView(sl, new LinearLayout.LayoutParams(-1, px(34)));
        countT = text(c, "", 12.5f, muted, false);
        sl.addView(countT, new LinearLayout.LayoutParams(0, -2, 1));
        sortT = text(c, "", 12.5f, ink, true);
        sortT.setPadding(px(8), px(6), px(6), px(6));
        sortT.setClickable(true);
        sortT.setContentDescription("sort");
        sortT.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { pickSort(); } });
        sl.addView(sortT);

        FrameLayout gw = new FrameLayout(c);
        page.addView(gw, new LinearLayout.LayoutParams(-1, 0, 1));
        grid = new RecyclerView(c);
        GridLayoutManager glm = new GridLayoutManager(c, 3);
        glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() { @Override public int getSpanSize(int p) { return slots.isAd(p) ? 3 : 1; } });
        grid.setLayoutManager(glm);
        grid.setItemAnimator(null);
        grid.setHasFixedSize(true);
        grid.setOverScrollMode(OVER_SCROLL_NEVER);
        grid.setPadding(px(11), px(2), px(11), px(20));
        grid.setClipToPadding(false);
        grid.setAdapter(gridAd);
        gw.addView(grid, new LayoutParams(-1, -1));
        empty = text(c, s("none", "No results"), 14, muted, false);
        empty.setGravity(Gravity.CENTER);
        empty.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        empty.setVisibility(GONE);
        gw.addView(empty, new LayoutParams(-1, px(160)));

        /* ================= a title's page ================= */
        det = new ScrollView(c);
        det.setFillViewport(true);
        det.setVisibility(GONE);
        det.setBackgroundColor(bg);
        det.setOverScrollMode(OVER_SCROLL_NEVER);
        addView(det, new LayoutParams(-1, -1));
        detCol = new LinearLayout(c);
        detCol.setOrientation(LinearLayout.VERTICAL);
        detCol.setPadding(0, 0, 0, px(28));
        det.addView(detCol, new ScrollView.LayoutParams(-1, -2));
        FrameLayout hero = new FrameLayout(c);
        detCol.addView(hero, new LinearLayout.LayoutParams(-1, px(236)));
        hero.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{panel2, bg}));
        detBack = new ImageView(c);
        detBack.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(detBack, new LayoutParams(-1, -1));
        View shade = new View(c);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x66000000, 0x00000000, (bg & 0x00FFFFFF) | 0xCC000000, bg}));
        hero.addView(shade, new LayoutParams(-1, -1));
        LinearLayout ht = new LinearLayout(c);
        ht.setPadding(px(14), px(12), px(14), 0);
        hero.addView(ht, new LayoutParams(-1, -2));
        ht.addView(round(c, "back", "detBack", 0x66000000), new LinearLayout.LayoutParams(px(40), px(40)));
        ht.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
        detFav = new FrameLayout(c);
        detFav.setBackground(circle(0x66000000, 0));
        detFav.setClickable(true);
        detFav.setContentDescription("detFav");
        detFavI = new Icons.View24(c, "heart", Color.WHITE);
        detFav.addView(detFavI, new LayoutParams(px(19), px(19), Gravity.CENTER));
        detFav.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { toggleFav(detRow); } });
        ht.addView(detFav, new LinearLayout.LayoutParams(px(40), px(40)));

        LinearLayout head = new LinearLayout(c);
        head.setPadding(px(18), 0, px(18), 0);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = -px(78);
        detCol.addView(head, hl);
        FrameLayout pf = new FrameLayout(c);
        pf.setBackground(box(panel2, 0, 12, 0));
        pf.setClipToOutline(true);
        pf.setElevation(px(6));
        head.addView(pf, new LinearLayout.LayoutParams(px(108), px(160)));
        detPoster = new ImageView(c);
        detPoster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pf.addView(detPoster, new LayoutParams(-1, -1));
        LinearLayout hx = new LinearLayout(c);
        hx.setOrientation(LinearLayout.VERTICAL);
        hx.setGravity(Gravity.BOTTOM);
        hx.setPadding(px(14), 0, 0, px(2));
        head.addView(hx, new LinearLayout.LayoutParams(0, px(160), 1));
        detTitle = text(c, "", 20, ink, true);
        detTitle.setMaxLines(3);
        detTitle.setEllipsize(TextUtils.TruncateAt.END);
        detTitle.setLineSpacing(0, 1.1f);
        hx.addView(detTitle);
        detMeta = text(c, "", 12.5f, muted, false);
        detMeta.setPadding(0, px(6), 0, 0);
        hx.addView(detMeta);
        tags = new LinearLayout(c);
        tags.setPadding(0, px(8), 0, 0);
        hx.addView(tags);

        movieBox = new LinearLayout(c);
        movieBox.setOrientation(LinearLayout.VERTICAL);
        movieBox.setPadding(px(18), px(18), px(18), 0);
        detCol.addView(movieBox, new LinearLayout.LayoutParams(-1, -2));
        resumeT = text(c, "", 12, muted, false);
        movieBox.addView(resumeT);
        resumeBar = new Bar(c, false);
        LinearLayout.LayoutParams rb = new LinearLayout.LayoutParams(-1, px(4));
        rb.topMargin = px(7);
        rb.bottomMargin = px(12);
        movieBox.addView(resumeBar, rb);
        playBtn = text(c, "", 15, on, true);
        playBtn.setGravity(Gravity.CENTER);
        playBtn.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        playBtn.setBackground(box(acc, 0, 14, 0));
        playBtn.setClickable(true);
        playBtn.setContentDescription("play");
        playBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { playMain(false); } });
        movieBox.addView(playBtn, new LinearLayout.LayoutParams(-1, px(50)));
        startBtn = text(c, "\u21BA  " + s("fromStart", "From start"), 14, ink, true);
        startBtn.setGravity(Gravity.CENTER);
        startBtn.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        startBtn.setBackground(box(0, line, 14, 1.2f));
        startBtn.setClickable(true);
        startBtn.setContentDescription("fromStart");
        startBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { playMain(true); } });
        LinearLayout.LayoutParams sb = new LinearLayout.LayoutParams(-1, px(46));
        sb.topMargin = px(10);
        movieBox.addView(startBtn, sb);

        detPlot = text(c, "", 13.5f, 0xFFD3D6F0, false);
        detPlot.setLineSpacing(0, 1.3f);
        detPlot.setMaxLines(4);
        detPlot.setEllipsize(TextUtils.TruncateAt.END);
        detPlot.setPadding(px(18), px(18), px(18), 0);
        detPlot.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { detPlot.setMaxLines(detPlot.getMaxLines() == 4 ? 60 : 4); } });
        detCol.addView(detPlot);
        castHead = text(c, s("cast", "Cast"), 16, ink, true);
        castHead.setPadding(px(18), px(22), px(18), px(12));
        detCol.addView(castHead);
        castScroll = new HorizontalScrollView(c);
        castScroll.setHorizontalScrollBarEnabled(false);
        castScroll.setClipToPadding(false);
        castScroll.setPadding(px(14), 0, px(10), 0);
        castRow = new LinearLayout(c);
        castScroll.addView(castRow);
        detCol.addView(castScroll, new LinearLayout.LayoutParams(-1, -2));

        serBox = new LinearLayout(c);
        serBox.setOrientation(LinearLayout.VERTICAL);
        serBox.setPadding(0, px(20), 0, 0);
        serBox.setVisibility(GONE);
        detCol.addView(serBox, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout sr = new LinearLayout(c);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.setPadding(px(18), 0, px(18), px(8));
        serBox.addView(sr);
        seasonChip = chip(c, "");
        seasonChip.setContentDescription("season");
        chipOn(seasonChip, true);
        seasonChip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { pickSeason(); } });
        sr.addView(seasonChip, new LinearLayout.LayoutParams(-2, px(36)));
        epCount = text(c, "", 12.5f, muted, false);
        epCount.setPadding(px(12), 0, 0, 0);
        sr.addView(epCount);
        // the episodes in one row that slides sideways: the page stays short however many there are
        epScroll = new HorizontalScrollView(c);
        epScroll.setHorizontalScrollBarEnabled(false);
        epScroll.setClipToPadding(false);
        epScroll.setPadding(px(12), px(10), px(12), px(4));
        serBox.addView(epScroll, new LinearLayout.LayoutParams(-1, -2));
        epBox = new LinearLayout(c);
        epBox.setOrientation(LinearLayout.HORIZONTAL);
        epScroll.addView(epBox, new HorizontalScrollView.LayoutParams(-2, -2));

        detAd = new FrameLayout(c); // an ad: under the cast (a film) or the episodes (a series)
        detAd.setPadding(px(16), px(22), px(16), 0);
        detAd.setVisibility(GONE);
        detCol.addView(detAd, new LinearLayout.LayoutParams(-1, -2));

        moreHead = text(c, s("more", "More like this"), 16, ink, true);
        moreHead.setPadding(px(18), px(24), px(18), px(10));
        detCol.addView(moreHead);
        moreScroll = new HorizontalScrollView(c);
        moreScroll.setHorizontalScrollBarEnabled(false);
        moreScroll.setClipToPadding(false);
        moreScroll.setPadding(px(18), 0, px(10), 0);
        moreRow = new LinearLayout(c);
        moreScroll.addView(moreRow);
        detCol.addView(moreScroll, new LinearLayout.LayoutParams(-1, -2));

        /* ================= playing (the whole screen) ================= */
        ViewGroup old = (ViewGroup) videoBox.getParent();
        if (old != null) old.removeView(videoBox);
        addView(videoBox, new LayoutParams(0, 0));
        videoBox.setVisibility(GONE);

        vidLayer = new FrameLayout(c);
        vidLayer.setVisibility(GONE);
        addView(vidLayer, new LayoutParams(0, 0));
        cueT = text(c, "", 15, Color.WHITE, false);
        cueT.setGravity(Gravity.CENTER);
        cueT.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        cueT.setShadowLayer(px(3), 0, px(1), Color.BLACK);
        cueT.setPadding(px(20), 0, px(20), 0);
        LayoutParams cl = new LayoutParams(-1, -2, Gravity.BOTTOM);
        cl.bottomMargin = px(14);
        vidLayer.addView(cueT, cl);
        pState = text(c, "", 12.5f, Color.WHITE, true);
        pState.setGravity(Gravity.CENTER);
        pState.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        pState.setPadding(px(14), px(7), px(14), px(7));
        pState.setBackground(box(0xB3000000, 0, 14, 0));
        LayoutParams sl2 = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        sl2.setMargins(px(56), px(54), px(56), 0);
        vidLayer.addView(pState, sl2);
        ctl = new FrameLayout(c);
        ctl.setClickable(true);
        vidLayer.addView(ctl, new LayoutParams(-1, -1));
        View cs = new View(c);
        cs.setBackgroundColor(0x59000000);
        ctl.addView(cs, new LayoutParams(-1, -1));
        ctlTop = new LinearLayout(c);
        ctlTop.setGravity(Gravity.CENTER_VERTICAL);
        ctlTop.setPadding(px(10), px(8), px(10), 0);
        ctl.addView(ctlTop, new LayoutParams(-1, px(50)));
        ctlTop.addView(round(c, "back", "pBack", 0x40000000), new LinearLayout.LayoutParams(px(36), px(36)));
        ctlName = text(c, "", 15, Color.WHITE, true);
        ctlName.setSingleLine(true);
        ctlName.setEllipsize(TextUtils.TruncateAt.END);
        ctlName.setPadding(px(10), 0, px(6), 0);
        ctlTop.addView(ctlName, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams pip = new LinearLayout.LayoutParams(px(36), px(36));
        pip.setMarginStart(px(6));
        LinearLayout.LayoutParams castL = new LinearLayout.LayoutParams(px(36), px(36));
        castL.setMarginStart(px(6));
        LinearLayout.LayoutParams fillL = new LinearLayout.LayoutParams(px(36), px(36));
        fillL.setMarginStart(px(6));
        ctlTop.addView(round(c, Video.fill ? "fit" : "fill", "fill", 0x40000000), fillL); // the picture fills the screen, or not
        ctlTop.addView(round(c, "cast", "cast", 0x40000000), castL); // play on a TV on the same Wi-Fi
        ctlTop.addView(round(c, "pip", "pip", 0x40000000), pip);
        LinearLayout mid = new LinearLayout(c);
        mid.setGravity(Gravity.CENTER);
        ctl.addView(mid, new LayoutParams(-1, px(64), Gravity.CENTER));
        mid.addView(skip(c, false), new LinearLayout.LayoutParams(px(46), px(46)));
        FrameLayout pb = new FrameLayout(c);
        pb.setBackground(circle(0x40FFFFFF, 0));
        pb.setClickable(true);
        pb.setContentDescription("pause");
        playI = new Icons.View24(c, "pause", Color.WHITE);
        pb.addView(playI, new LayoutParams(px(26), px(26), Gravity.CENTER));
        pb.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { togglePlay(); } });
        LinearLayout.LayoutParams pbl = new LinearLayout.LayoutParams(px(58), px(58));
        pbl.setMargins(px(30), 0, px(30), 0);
        mid.addView(pb, pbl);
        mid.addView(skip(c, true), new LinearLayout.LayoutParams(px(46), px(46)));
        LinearLayout bot = new LinearLayout(c);
        bot.setGravity(Gravity.CENTER_VERTICAL);
        bot.setPadding(px(14), 0, px(14), px(6));
        ctl.addView(bot, new LayoutParams(-1, px(44), Gravity.BOTTOM));
        pPos = text(c, "0:00", 11.5f, Color.WHITE, true);
        bot.addView(pPos);
        pBar = new Bar(c, true);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, px(28), 1);
        bl.setMargins(px(10), 0, px(10), 0);
        bot.addView(pBar, bl);
        pDur = text(c, "", 11.5f, 0xFFDDDDDD, false);
        bot.addView(pDur);
        gestT = text(c, "", 14, Color.WHITE, true);
        gestT.setPadding(px(16), px(10), px(16), px(10));
        gestT.setBackground(box(0xB3000000, 0, 14, 0));
        gestT.setVisibility(GONE);
        LayoutParams gl = new LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        gl.topMargin = px(52);
        vidLayer.addView(gestT, gl);
        ctl.setOnTouchListener(touch);
        vidLayer.setOnTouchListener(touch); // once the buttons fade out the tap lands here: it brings them back
        pState.bringToFront();

        /* ================= choices from the bottom ================= */
        sheet = new FrameLayout(c);
        sheet.setBackgroundColor(0x8C05071A);
        sheet.setClickable(true);
        sheet.setVisibility(GONE);
        sheet.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { closeSheet(); } });
        addView(sheet, new LayoutParams(-1, -1));
        sheetBox = new LinearLayout(c);
        sheetBox.setOrientation(LinearLayout.VERTICAL);
        sheetBox.setClickable(true);
        sheetBox.setPadding(0, px(10), 0, px(10));
        sheetBox.setBackground(topRound(panel, 26));
        sheet.addView(sheetBox, new LayoutParams(-1, -2, Gravity.BOTTOM));
        View grab = new View(c);
        grab.setBackground(box(line, 0, 2, 0));
        LinearLayout.LayoutParams gb = new LinearLayout.LayoutParams(px(40), px(4));
        gb.gravity = Gravity.CENTER_HORIZONTAL;
        gb.bottomMargin = px(12);
        sheetBox.addView(grab, gb);
        LinearLayout sh = new LinearLayout(c);
        sh.setGravity(Gravity.CENTER_VERTICAL);
        sh.setPadding(px(18), 0, px(18), px(10));
        sheetBox.addView(sh, new LinearLayout.LayoutParams(-1, -2));
        sheetTitle = text(c, "", 18, ink, true);
        sh.addView(sheetTitle, new LinearLayout.LayoutParams(0, -2, 1));
        sheetSub = text(c, "", 12, muted, false);
        sh.addView(sheetSub);
        sheetFind = field(c, s("findCat", "Find a category"));
        sheetFind.setBackground(box(bg, line, 21, 1));
        LinearLayout.LayoutParams ff = new LinearLayout.LayoutParams(-1, px(42));
        ff.setMargins(px(18), 0, px(18), px(8));
        sheetBox.addView(sheetFind, ff);
        sheetFind.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int x, int y) { }
            public void onTextChanged(CharSequence a, int b, int x, int y) { }
            public void afterTextChanged(Editable e) { filterPick(); }
        });
        sheetList = new RecyclerView(c);
        sheetList.setLayoutManager(new LinearLayoutManager(c));
        sheetList.setItemAnimator(null);
        sheetList.setAdapter(pickAd);
        sheetBox.addView(sheetList, new LinearLayout.LayoutParams(-1, -2));

        /* ================= start ================= */
        filter = prefs.getInt("pf_" + kind, 0);
        cat = prefs.getString("pc_" + kind, "all");
        sort = prefs.getInt("ps_" + kind, 0);
        if (!cat.equals("all") && !t.groups.containsKey(cat)) cat = "all";
        showList(false);
        if (!openId.isEmpty()) {
            ArrayList<String> one = new ArrayList<>();
            one.add(openId);
            int[] r = t.rowsOf(one);
            if (r.length > 0) openDetails(r[0]); else openId = "";
        }

    }

    /* ================= the list ================= */
    private void showList(final boolean top) {
        query = "";
        int[] base;
        if (filter == 1) base = t.rowsOf(favs);
        else if (filter == 2) base = t.rowsOf(recent);
        else if (cat.equals("all")) { base = new int[t.n]; for (int i = 0; i < t.n; i++) base[i] = i; }
        else { int[] g = t.groups.get(cat); base = g == null ? new int[0] : g.clone(); }
        prefs.edit().putInt("pf_" + kind, filter).putString("pc_" + kind, cat).putInt("ps_" + kind, sort).apply();
        paintChips();
        sortT.setText(sortName(sort) + "  \u25BE");
        sortT.setVisibility(filter == 2 ? INVISIBLE : VISIBLE);
        if (filter == 2 || sort == 0) { setShown(base, top); return; }
        final int[] rows = base;
        final int job = ++sortJob;
        final int how = sort;
        new Thread(new Runnable() { @Override public void run() {
            final int[] r = sorted(rows, how);
            ui.post(new Runnable() { @Override public void run() { if (job == sortJob) setShown(r, top); } });
        } }).start();
    }

    private void setShown(int[] r, boolean top) {
        shown = r;
        slots.set(r.length, 3, inl != null && inl.grid ? inl.every : 0);
        countT.setText(String.format(Locale.US, "%,d", r.length) + " " + s("titles", movie ? "movies" : "series"));
        gridAd.notifyDataSetChanged();
        if (top) grid.scrollToPosition(0);
        empty.setVisibility(r.length == 0 ? VISIBLE : GONE);
    }

    private int[] sorted(int[] rows, final int how) {
        final int n = rows.length;
        final String[] key = new String[n];
        final double[] num = new double[n];
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
            if (how == 1) key[i] = t.get(rows[i], 1).toLowerCase(Locale.ROOT);
            else if (how == 2) num[i] = parse(t.get(rows[i], 5));
            else num[i] = parse(t.get(rows[i], 4));
        }
        Arrays.sort(idx, new Comparator<Integer>() { @Override public int compare(Integer a, Integer b) {
            if (how == 1) return key[a].compareTo(key[b]);
            return Double.compare(num[b], num[a]);
        } });
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = rows[idx[i]];
        return out;
    }

    private static double parse(String s) { try { return Double.parseDouble(s.trim()); } catch (Exception e) { return 0; } }

    private String sortName(int i) {
        switch (i) {
            case 1: return s("sortAz", "A–Z");
            case 2: return s("sortRate", "Rating");
            case 3: return s("sortYear", "Year");
            default: return s("sortNew", "Newest");
        }
    }

    private void paintChips() {
        allChip.setText((cat.equals("all") ? s("all", "All") : cat.isEmpty() ? "—" : cat) + "  \u25BE");
        chipOn(allChip, filter == 0);
        chipOn(favChip, filter == 1);
        chipOn(recChip, filter == 2);
    }

    private final Runnable doSearch = new Runnable() { @Override public void run() {
        final String q = search.getText().toString().trim();
        if (q.isEmpty()) { if (!query.isEmpty()) showList(true); return; }
        query = q;
        new Thread(new Runnable() { @Override public void run() {
            final int[] r = t.search(q, 3000);
            ui.post(new Runnable() { @Override public void run() { if (q.equals(query)) setShown(r, true); } });
        } }).start();
    } };

    private void openSearch() {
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

    private void pickCat() {
        String[] lab = new String[groups.size() + 1], cnt = new String[groups.size() + 1];
        lab[0] = s("all", "All");
        cnt[0] = String.format(Locale.US, "%,d", t.n);
        int sel = 0;
        for (int i = 0; i < groups.size(); i++) {
            String g = groups.get(i);
            lab[i + 1] = g.isEmpty() ? "—" : g;
            cnt[i + 1] = String.format(Locale.US, "%,d", t.groups.get(g).length);
            if (g.equals(cat)) sel = i + 1;
        }
        openPick(s("cats", "Categories"), groups.size() + " " + s("catsN", "categories"), lab, cnt, sel, true, new Pick() { @Override public void done(int i) {
            cat = i == 0 ? "all" : groups.get(i - 1);
            filter = 0;
            showList(true);
        } });
    }

    private void pickSort() {
        String[] lab = {sortName(0), sortName(1), sortName(2), sortName(3)};
        openPick(s("sort", "Sort by"), "", lab, null, sort, false, new Pick() { @Override public void done(int i) { sort = i; showList(true); } });
    }

    /* ================= a title's page ================= */
    private void openDetails(int row) {
        if (row < 0 || row >= t.n) return;
        hideKeys();
        mode = 1;
        detRow = row;
        detId = t.get(row, 0);
        info = null;
        seasons.clear();
        seasonSel = 0;
        detTitle.setText(t.get(row, 1));
        detMeta.setText(join(" · ", t.get(row, 4), t.get(row, 2)));
        setTags(t.get(row, 5), "", t.get(row, 1));
        detPlot.setText(s("loading", "Loading…"));
        detPlot.setMaxLines(4);
        castRow.removeAllViews();
        castHead.setVisibility(GONE);
        castScroll.setVisibility(GONE);
        detBack.setImageDrawable(null);
        detPoster.setImageDrawable(null);
        String p = t.get(row, 3);
        if (!p.isEmpty()) { Logos.show(detPoster, p, px(108)); Logos.show(detBack, p, px(360)); }
        movieBox.setVisibility(VISIBLE);
        playBtn.setText("\u25B6  " + s("loading", "Loading…"));
        resumeT.setVisibility(GONE);
        resumeBar.setVisibility(GONE);
        startBtn.setVisibility(GONE);
        serBox.setVisibility(GONE);
        paintDetFav();
        fillMore(row);
        detAd.removeAllViews();
        detAd.setVisibility(inl != null && inl.details ? VISIBLE : GONE);
        if (inl != null && inl.details) detAd.addView(inl.make(getContext(), px(92), panel2, ink, muted, acc, on, false, adLink), new LayoutParams(-1, px(92)));
        det.scrollTo(0, 0);
        det.setVisibility(VISIBLE);
        det.bringToFront();
        if (sheet.getVisibility() == VISIBLE) sheet.bringToFront();
        host.js("window.nativeVod&&nativeVod('info'," + JSONObject.quote(detId) + ",0,0)");
    }

    @Override void onInfo(String id, String json) {
        if (id == null || !id.equals(detId)) return;
        try { info = new JSONObject(json); } catch (Exception e) { info = new JSONObject(); }
        if (info.optInt("fail") == 1) { detPlot.setText(""); playBtn.setText("\u25B6  " + s("play", "Play")); return; }
        String tt = info.optString("title");
        if (!tt.isEmpty()) detTitle.setText(tt);
        detMeta.setText(join(" · ", info.optString("year"), info.optString("dur")));
        setTags(info.optString("rating"), info.optString("genre"), detTitle.getText().toString());
        detPlot.setText(info.optString("plot"));
        detPlot.setVisibility(info.optString("plot").isEmpty() ? GONE : VISIBLE);
        String dir = info.optString("director"), cast = info.optString("cast");
        fillCast(info.optJSONArray("people"), cast, dir);
        String back = info.optString("backdrop"), poster = info.optString("poster");
        if (!back.isEmpty()) Logos.show(detBack, back, px(360));
        if (!poster.isEmpty() && t.get(detRow, 3).isEmpty()) { Logos.show(detPoster, poster, px(108)); if (back.isEmpty()) Logos.show(detBack, poster, px(360)); }
        boolean had = !seasons.isEmpty(); // the page fills in as the details arrive: a season picked stays picked
        seasons.clear();
        JSONArray se = info.optJSONArray("seasons");
        if (se != null) for (int i = 0; i < se.length(); i++) if (se.optJSONObject(i) != null) seasons.add(se.optJSONObject(i));
        if (!movie) {
            if (!had) { int[] at = resumeEp(); seasonSel = Math.max(0, at[0]); }
            seasonSel = Math.max(0, Math.min(seasonSel, seasons.size() - 1));
            serBox.setVisibility(seasons.isEmpty() ? GONE : VISIBLE);
            showSeason(seasonSel);
        }
        updatePlay();
        if (autoPlay && (movie || !seasons.isEmpty())) { autoPlay = false; playMain(false); }
    }

    /** The actors (and the director) as round photos with their names; their letters when there is no photo. */
    private void fillCast(JSONArray people, String cast, String dir) {
        castRow.removeAllViews();
        Context c = getContext();
        ArrayList<String[]> ps = new ArrayList<>();
        if (people != null) for (int i = 0; i < people.length() && ps.size() < 16; i++) {
            JSONObject o = people.optJSONObject(i);
            if (o != null && !o.optString("name").isEmpty()) ps.add(new String[]{o.optString("name"), o.optString("role"), o.optString("photo")});
        }
        if (ps.isEmpty()) { // only names
            if (!dir.isEmpty()) for (String n : dir.split(",\\s*")) ps.add(new String[]{n, s("director", "Director"), ""});
            if (!cast.isEmpty()) for (String n : cast.split(",\\s*")) ps.add(new String[]{n, "", ""});
        }
        int[] pal = {0xFF3A62FF, 0xFFF39C12, 0xFF9B59B6, 0xFF16A085, 0xFFE74C3C, 0xFF2E86C1};
        for (String[] p : ps) {
            LinearLayout one = new LinearLayout(c);
            one.setOrientation(LinearLayout.VERTICAL);
            one.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout ph = new FrameLayout(c);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{pal[Math.abs(p[0].hashCode()) % pal.length], panel2});
            g.setShape(GradientDrawable.OVAL);
            ph.setBackground(g);
            ph.setClipToOutline(true);
            String[] w = p[0].trim().split("\\s+");
            TextView ab = text(c, (w[0].isEmpty() ? "?" : w[0].substring(0, 1)) + (w.length > 1 && !w[w.length - 1].isEmpty() ? w[w.length - 1].substring(0, 1) : ""), 18, Color.WHITE, true);
            ab.setGravity(Gravity.CENTER);
            ab.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            ph.addView(ab, new LayoutParams(-1, -1));
            if (!p[2].isEmpty()) {
                ImageView iv = new ImageView(c) { // drawn through a circle: round on every phone
                    private final android.graphics.Path round = new android.graphics.Path();
                    @Override public void draw(Canvas cv) {
                        round.reset();
                        round.addCircle(getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) / 2f, android.graphics.Path.Direction.CW);
                        cv.save();
                        cv.clipPath(round);
                        super.draw(cv);
                        cv.restore();
                    }
                };
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                ph.addView(iv, new LayoutParams(-1, -1));
                Logos.show(iv, p[2], px(70));
            }
            one.addView(ph, new LinearLayout.LayoutParams(px(66), px(66)));
            TextView nm = text(c, p[0], 11.5f, ink, true);
            nm.setGravity(Gravity.CENTER_HORIZONTAL);
            nm.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            nm.setMaxLines(2);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            nm.setPadding(0, px(7), 0, 0);
            one.addView(nm, new LinearLayout.LayoutParams(-1, -2));
            if (!p[1].isEmpty()) {
                TextView rl = text(c, p[1], 10.5f, muted, false);
                rl.setGravity(Gravity.CENTER_HORIZONTAL);
                rl.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
                rl.setSingleLine(true);
                rl.setEllipsize(TextUtils.TruncateAt.END);
                rl.setPadding(0, px(3), 0, 0);
                one.addView(rl, new LinearLayout.LayoutParams(-1, -2));
            }
            castRow.addView(one, new LinearLayout.LayoutParams(px(82), -2));
        }
        castHead.setVisibility(ps.isEmpty() ? GONE : VISIBLE);
        castScroll.setVisibility(ps.isEmpty() ? GONE : VISIBLE);
        castScroll.scrollTo(0, 0);
    }

    private void setTags(String rating, String genre, String name) {
        tags.removeAllViews();
        Context c = getContext();
        if (!rating.isEmpty() && parse(rating) > 0) tags.addView(tag(c, "\u2605 " + rating, true));
        if (!genre.isEmpty()) tags.addView(tag(c, genre.split(" · ")[0], false));
        String up = name.toUpperCase(Locale.ROOT);
        if (up.contains("4K") || up.contains("UHD")) tags.addView(tag(c, "4K", false));
    }

    private TextView tag(Context c, String s, boolean gold) {
        TextView x = text(c, s, 11, gold ? on : ink, true);
        x.setPadding(px(8), px(4), px(8), px(4));
        x.setSingleLine(true);
        x.setBackground(box(gold ? acc : panel2, gold ? 0 : line, 7, gold ? 0 : 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(px(6));
        x.setLayoutParams(lp);
        return x;
    }

    /** The episode to go on with: the first one started and not finished, or the first one. */
    private int[] resumeEp() {
        for (int s = 0; s < seasons.size(); s++) {
            JSONArray eps = seasons.get(s).optJSONArray("eps");
            if (eps == null) continue;
            for (int e = 0; e < eps.length(); e++) {
                JSONObject ep = eps.optJSONObject(e);
                if (ep != null && ep.optDouble("t", 0) > 5) return new int[]{s, e, 1};
            }
        }
        return seasons.isEmpty() ? new int[]{-1, -1, 0} : new int[]{0, 0, 0};
    }

    private void updatePlay() {
        if (info == null) return;
        if (!movie) {
            int[] at = resumeEp();
            resumeT.setVisibility(GONE);
            resumeBar.setVisibility(GONE);
            startBtn.setVisibility(GONE);
            if (at[0] < 0) { playBtn.setText("\u25B6  " + s("play", "Play")); return; }
            JSONObject ep = ep(at[0], at[1]);
            String se = "S" + seasons.get(at[0]).optInt("s", 1) + " · E" + (ep == null ? 1 : ep.optInt("e", at[1] + 1));
            playBtn.setText("\u25B6  " + (at[2] == 1 ? s("contS", "Continue") : s("play", "Play")) + "  " + se);
            if (at[2] == 1 && ep != null && ep.optDouble("d", 0) > 0) {
                resumeT.setText(se + "  ·  " + left(ep.optDouble("t", 0), ep.optDouble("d", 0)));
                resumeT.setVisibility(VISIBLE);
                resumeBar.set((float) (ep.optDouble("t", 0) / ep.optDouble("d", 1)));
                resumeBar.setVisibility(VISIBLE);
            }
            return;
        }
        double tt = info.optDouble("t", 0), dd = info.optDouble("d", 0);
        boolean res = tt > 5;
        playBtn.setText("\u25B6  " + (res ? s("resume", "Resume") : s("play", "Play")));
        startBtn.setVisibility(res ? VISIBLE : GONE);
        resumeT.setVisibility(res ? VISIBLE : GONE);
        resumeBar.setVisibility(res && dd > 0 ? VISIBLE : GONE);
        if (res) {
            resumeT.setText(s("resume", "Resume") + "  ·  " + (dd > 0 ? left(tt, dd) : fmt((long) (tt * 1000))));
            if (dd > 0) resumeBar.set((float) (tt / dd));
        }
    }

    /** an episode's length: "48 د", "48 min", "48m" */
    private String mins(double secs) {
        String u = s("mShort", "min").trim();
        long m = Math.max(1, Math.round(secs / 60));
        return u.equals("m") ? m + "m" : m + " " + u;
    }

    private String left(double t, double d) {
        int m = (int) Math.max(1, Math.round((d - t) / 60));
        return s("left", "{n} min left").replace("{n}", String.valueOf(m));
    }

    private JSONObject ep(int s, int e) {
        if (s < 0 || s >= seasons.size()) return null;
        JSONArray eps = seasons.get(s).optJSONArray("eps");
        return eps == null ? null : eps.optJSONObject(e);
    }

    private int epN(int s) {
        if (s < 0 || s >= seasons.size()) return 0;
        JSONArray eps = seasons.get(s).optJSONArray("eps");
        return eps == null ? 0 : eps.length();
    }

    private String seasonName(int i) { return s("season", "Season {n}").replace("{n}", String.valueOf(seasons.get(i).optInt("s", i + 1))); }

    private void showSeason(int s) {
        if (s < 0 || s >= seasons.size()) return;
        seasonSel = s;
        seasonChip.setText(seasonName(s) + "  \u25BE");
        epCount.setText(epN(s) + " " + s("episodes", "Episodes").toLowerCase(Locale.getDefault()));
        fillEps(epBox, s);
    }

    /** The episodes as rows: each with its picture from the provider (a plain tile when there is none), its number,
     *  its length and how much of it was watched; the one to go on with stands out. */
    private void fillEps(LinearLayout box, final int s) {
        box.removeAllViews();
        Context c = getContext();
        int[] res = resumeEp();
        View go = null;
        for (int e = 0; e < epN(s); e++) {
            final int ei = e;
            JSONObject ep = ep(s, e);
            boolean now = mode == 2 && s == playSeason && e == playEp;
            boolean mark = now || mode != 2 && res[2] == 1 && s == res[0] && e == res[1];
            int no = ep.optInt("e", e + 1);
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(px(4), px(4), px(4), px(6));
            card.setClickable(true);
            card.setBackground(mark ? box((acc & 0x00FFFFFF) | 0x1A000000, acc, 14, 1.5f) : null);

            // the picture
            FrameLayout th = new FrameLayout(c);
            th.setBackground(box(0xFF232A33, 0, 10, 0));
            th.setClipToOutline(true);
            String img = ep.optString("img");
            if (!img.isEmpty()) {
                ImageView iv = new ImageView(c);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                th.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                Logos.show(iv, img, px(152));
            } else {
                Icons.View24 ph = new Icons.View24(c, "tri", 0x55FFFFFF);
                ph.fill(true);
                th.addView(ph, new FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER));
            }
            double tt = ep.optDouble("t", 0), dd = ep.optDouble("d", 0);
            if (dd <= 0) dd = ep.optInt("len");
            if (mark) {
                FrameLayout pl = new FrameLayout(c);
                pl.setBackground(box(0xAA000000, 0, 15, 0));
                Icons.View24 pi = new Icons.View24(c, "tri", Color.WHITE);
                pi.fill(true);
                pl.addView(pi, new FrameLayout.LayoutParams(px(12), px(12), Gravity.CENTER));
                th.addView(pl, new FrameLayout.LayoutParams(px(30), px(30), Gravity.CENTER));
            }
            TextView badge = text(c, String.valueOf(no), 11, Color.WHITE, true);
            badge.setPadding(px(6), 0, px(6), 0);
            badge.setBackground(box(0xB3000000, 0, 6, 0));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            bp.setMargins(px(5), px(5), px(5), px(6));
            th.addView(badge, bp);
            if (tt > 5 && dd > 0) {
                Bar b = new Bar(c, false);
                b.set((float) (tt / dd));
                th.addView(b, new FrameLayout.LayoutParams(-1, px(3), Gravity.BOTTOM));
            }
            card.addView(th, new LinearLayout.LayoutParams(px(152), px(86)));

            // the name, the length or what is left
            String et = ep.optString("title");
            TextView nm = text(c, et.isEmpty() ? s("episode", "Episode {n}").replace("{n}", String.valueOf(no)) : et, 13.5f, mark ? acc : ink, true);
            nm.setSingleLine(true);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            nm.setPadding(px(2), px(7), px(2), 0);
            card.addView(nm, new LinearLayout.LayoutParams(px(152), -2));
            String sub = tt > 5 && dd > 0 ? left(tt, dd) : dd > 0 ? mins(dd) : "";
            TextView su = text(c, sub, 11.5f, mark ? acc : muted, false);
            su.setSingleLine(true);
            su.setPadding(px(2), px(2), px(2), 0);
            card.addView(su, new LinearLayout.LayoutParams(px(152), -2));
            card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { playEpisode(s, ei); } });
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
            cl.setMarginEnd(px(8));
            box.addView(card, cl);
            if (mark) go = card;
        }
        // the episode to go on with is brought into view; else the row starts at the first one
        final View fgo = go;
        epScroll.post(new Runnable() { @Override public void run() {
            if (fgo != null) {
                int x = fgo.getLeft() - px(24);
                if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) x = fgo.getRight() - epScroll.getWidth() + px(24);
                epScroll.scrollTo(Math.max(0, x), 0);
            } else epScroll.fullScroll(getLayoutDirection() == LAYOUT_DIRECTION_RTL ? FOCUS_RIGHT : FOCUS_LEFT);
        } });
    }

    private void pickSeason() {
        String[] lab = new String[seasons.size()], cnt = new String[seasons.size()];
        for (int i = 0; i < lab.length; i++) { lab[i] = seasonName(i); cnt[i] = String.valueOf(epN(i)); }
        openPick(s("seasons", "Seasons"), "", lab, cnt, seasonSel, false, new Pick() { @Override public void done(int i) { showSeason(i); } });
    }

    private void fillMore(int row) {
        moreRow.removeAllViews();
        int[] same = t.groups.get(t.get(row, 2));
        Table.IntList l = new Table.IntList();
        if (same != null) {
            int at = indexIn(same, row);
            for (int i = 1; i < same.length && l.size() < 18; i++) { int r = same[(Math.max(0, at) + i) % same.length]; if (r != row) l.add(r); }
        }
        int[] more = l.toArray();
        moreHead.setVisibility(more.length > 0 ? VISIBLE : GONE);
        moreScroll.setVisibility(more.length > 0 ? VISIBLE : GONE);
        Context c = getContext();
        for (final int r : more) {
            View card = poster(c, r, false);
            card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { openDetails(r); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(100), -2);
            lp.setMarginEnd(px(10));
            moreRow.addView(card, lp);
        }
        moreScroll.scrollTo(0, 0);
    }

    private void closeDetails() {
        if (!openId.isEmpty()) { close(); return; } // opened from the home: back there
        mode = 0;
        det.setVisibility(GONE);
        gridAd.notifyDataSetChanged();
    }

    private void toggleFav(int row) {
        if (row < 0) return;
        String id = t.get(row, 0);
        boolean was = favs.remove(id);
        if (!was) favs.add(0, id);
        host.js("window.nativeVod&&nativeVod('fav'," + JSONObject.quote(id) + "," + (was ? 0 : 1) + ",0)");
        if (row == detRow) paintDetFav();
        if (filter == 1 && query.isEmpty()) showList(false);
        else { int p = indexIn(shown, row); if (p >= 0) gridAd.notifyItemChanged(slots.pos(p)); }
    }

    private void paintDetFav() {
        boolean f = detId != null && favs.contains(detId);
        detFavI.color(f ? 0xFFFF5D6C : Color.WHITE);
        detFavI.fill(f);
    }

    /* ================= playing ================= */
    private void playMain(boolean fromStart) {
        if (info == null) return;
        if (!movie) {
            int[] at = resumeEp();
            if (at[0] >= 0) playEpisode(at[0], at[1]);
            return;
        }
        String url = info.optString("url");
        if (url.isEmpty()) return;
        playSeason = -1;
        playEp = -1;
        startPlay(detId, url, fromStart ? 0 : info.optDouble("t", 0), info.optString("title", t.get(detRow, 1)), "");
    }

    private void playEpisode(int s, int e) {
        JSONObject ep = ep(s, e);
        if (ep == null) return;
        playSeason = s;
        playEp = e;
        String sub = "S" + seasons.get(s).optInt("s", 1) + " · E" + ep.optInt("e", e + 1) + (ep.optString("title").isEmpty() ? "" : "  ·  " + ep.optString("title"));
        startPlay(ep.optString("id"), ep.optString("url"), ep.optDouble("t", 0), detTitle.getText().toString(), sub);
        if (seasonSel != s) showSeason(s); else fillEps(epBox, s);
    }

    private void startPlay(String id, String url, double startSec, String title, String sub) {
        mode = 2;
        playId = id;
        ready = false;
        failedNow = false;
        lastSave = System.currentTimeMillis();
        ctlName.setText(title + (sub.isEmpty() ? "" : "  ·  " + sub.split("  ·  ")[0]));
        cueT.setText("");
        pState.setText(s("loading", "Loading…"));
        pState.setVisibility(GONE); // the turning ring in the middle of the picture says it instead
        videoBox.setVisibility(VISIBLE);
        vidLayer.setVisibility(VISIBLE);
        if (full) placeVideo(); else setFull(true); // the next episode keeps the full screen
        host.js("window.nativeVod&&nativeVod('play'," + JSONObject.quote(id) + ",0,0)");
        host.play(url, startSec > 5 ? startSec - 3 : 0);
        paintPlay();
        showCtl();
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override void onReady() {
        if (mode != 2) return;
        ready = true;
        failedNow = false; // it said it could not play, then it played: the message goes
        if (castOn.isEmpty()) pState.setVisibility(GONE);
        paintPlay();
        if (ctlShown) { ui.removeCallbacks(hideCtl); ui.postDelayed(hideCtl, 3800); } // shown while it opened: it goes once it plays
    }

    @Override void failed() {
        if (mode != 2) return;
        failedNow = true;
        pState.setText(s("err", "Stream unavailable") + "\n" + s("errD", ""));
        pState.setVisibility(VISIBLE);
        showCtl();
    }

    @Override void ended() {
        if (mode != 2) return;
        saveProg(true);
        if (autoNext && playSeason >= 0) {
            int s = playSeason, e = playEp + 1;
            if (e >= epN(s)) { s++; e = 0; }
            if (s < seasons.size() && epN(s) > 0) { playEpisode(s, e); return; }
        }
        leavePlayer();
    }

    @Override void cue(String text) { cueT.setText(text); }

    private void saveProg(boolean done) {
        if (playId == null) return;
        long p = host.pos(), d = host.dur();
        if (d <= 0) return;
        double ts = done ? d / 1000.0 : p / 1000.0, ds = d / 1000.0;
        host.js("window.nativeVod&&nativeVod('prog'," + JSONObject.quote(playId) + "," + ts + "," + ds + ")");
        if (info != null) {
            if (playSeason >= 0) { JSONObject ep = ep(playSeason, playEp); if (ep != null) try { ep.put("t", done || ts / ds > 0.95 ? 0 : ts); ep.put("d", ds); } catch (Exception ignored) { } }
            else try { info.put("t", done || ts / ds > 0.95 ? 0 : ts); info.put("d", ds); } catch (Exception ignored) { }
        }
        String key = playSeason >= 0 ? detId : playId;
        if (key != null) { recent.remove(key); recent.add(0, key); }
    }

    private void leavePlayer() {
        if (mode != 2) return;
        if (!failedNow) saveProg(false);
        ui.removeCallbacks(tick);
        if (full) setFull(false);
        host.stop();
        mode = 1;
        videoBox.setVisibility(GONE);
        vidLayer.setVisibility(GONE);
        updatePlay();
        if (!movie) showSeason(seasonSel);
    }

    private void togglePlay() {
        if (failedNow) { leavePlayer(); return; }
        host.toggle();
        ui.postDelayed(new Runnable() { @Override public void run() { paintPlay(); } }, 120);
        showCtl();
    }

    private void paintPlay() { boolean p = !host.playing(); playI.set(p ? "tri" : "pause", Color.WHITE); playI.fill(p); }

    private void seekBy(long ms) {
        long d = host.dur();
        if (d <= 0) return;
        host.seek(Math.max(0, Math.min(d - 2000, host.pos() + ms)));
        gest((ms > 0 ? "+" : "\u2212") + Math.abs(ms / 1000) + " s");
        updateBar();
    }

    private final Runnable tick = new Runnable() { @Override public void run() {
        if (mode != 2) return;
        if (!pBar.dragging) updateBar();
        if (System.currentTimeMillis() - lastSave > 30000 && host.playing()) { lastSave = System.currentTimeMillis(); saveProg(false); }
        ui.postDelayed(this, 500);
    } };

    private void updateBar() {
        long d = host.dur(), p = host.pos();
        pBar.set(d > 0 ? (float) p / d : 0);
        pPos.setText(fmt(p));
        pDur.setText(d > 0 ? fmt(d) : "");
    }

    /* full screen, sideways */
    private void setFull(boolean f) {
        if (full == f) return;
        full = f;
        host.orient(f ? 1 : 0);
        Activity a = getContext() instanceof Activity ? (Activity) getContext() : null;
        if (a != null) {
            if (f) a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            else a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
        placeVideo();
        showCtl();
    }

    boolean isFull() { return full; }

    void afterPip() { placeVideo(); }

    private boolean inPip() {
        return android.os.Build.VERSION.SDK_INT >= 24 && getContext() instanceof Activity && ((Activity) getContext()).isInPictureInPictureMode();
    }

    private void placeVideo() {
        if (inPip() || mode != 2) return;
        LayoutParams lp = new LayoutParams(-1, -1);
        ViewGroup.LayoutParams o = videoBox.getLayoutParams();
        boolean same = o instanceof LayoutParams && o.width == lp.width && o.height == lp.height
                && ((LayoutParams) o).leftMargin == lp.leftMargin && ((LayoutParams) o).topMargin == lp.topMargin;
        if (!same) {
            videoBox.setLayoutParams(lp);
            videoBox.post(new Runnable() { @Override public void run() { host.fitVideo(); } });
        }
        videoBox.bringToFront();
        LayoutParams cp = new LayoutParams(lp.width, lp.height);
        cp.leftMargin = lp.leftMargin;
        cp.topMargin = lp.topMargin;
        cp.gravity = lp.gravity;
        vidLayer.setLayoutParams(cp);
        vidLayer.bringToFront();
        if (sheet.getVisibility() == VISIBLE) sheet.bringToFront();
        cueT.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(19));
    }

    private void cueAbove(boolean ctlUp) {
        LayoutParams cl = (LayoutParams) cueT.getLayoutParams();
        int want = px(ctlUp ? 52 : (full ? 22 : 12));
        if (cl.bottomMargin != want) { cl.bottomMargin = want; cueT.setLayoutParams(cl); }
    }

    private boolean ctlShown = true;
    private void showCtl() {
        cueAbove(true);
        ctl.animate().cancel();
        ctl.setAlpha(1);
        ctl.setVisibility(VISIBLE);
        ctlShown = true;
        updateBar();
        ui.removeCallbacks(hideCtl);
        if (host.playing() && !failedNow) ui.postDelayed(hideCtl, 3800);
    }
    private final Runnable hideCtl = new Runnable() { @Override public void run() {
        if (!host.playing() || pBar.dragging) return;
        ctlShown = false;
        ctl.animate().alpha(0).setDuration(250).withEndAction(new Runnable() { @Override public void run() { if (!ctlShown) { ctl.setVisibility(INVISIBLE); cueAbove(false); } } }).start();
    } };

    /* touches on the picture: a tap shows or hides the buttons, two taps skip 10 s, a swipe sets light or sound */
    private float downX, downY, startVal;
    private boolean swiping, swipeLeft;
    private long lastTap;
    private float lastTapX;
    private final Runnable singleTap = new Runnable() { @Override public void run() { if (ctlShown && ctl.getVisibility() == VISIBLE) hideCtl.run(); else showCtl(); } };
    private final OnTouchListener touch = new OnTouchListener() {
        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY(); swiping = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = downY - e.getY();
                    if (!swiping && Math.abs(dy) > px(14) && Math.abs(dy) > Math.abs(e.getX() - downX)) {
                        swiping = true;
                        swipeLeft = downX < v.getWidth() / 2f;
                        startVal = swipeLeft ? brightness() : volume();
                    }
                    if (swiping) {
                        float val = Math.max(0, Math.min(1, startVal + dy / (v.getHeight() * 0.8f)));
                        if (swipeLeft) setBrightness(val); else setVolume(val);
                        gest((swipeLeft ? "\u2600  " : "\uD83D\uDD0A  ") + Math.round(val * 100) + "%");
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (swiping) return true;
                    long now = System.currentTimeMillis();
                    boolean right = e.getX() > v.getWidth() / 2f;
                    if (now - lastTap < 300 && (lastTapX > v.getWidth() / 2f) == right) {
                        ui.removeCallbacks(singleTap);
                        seekBy(right ? 10000 : -10000);
                        lastTap = 0;
                        return true;
                    }
                    lastTap = now;
                    lastTapX = e.getX();
                    ui.removeCallbacks(singleTap);
                    ui.postDelayed(singleTap, 300);
                    return true;
                }
            }
            return true;
        }
    };

    private void gest(String s) {
        gestT.setText(s);
        gestT.setVisibility(VISIBLE);
        gestT.bringToFront();
        ui.removeCallbacks(hideGest);
        ui.postDelayed(hideGest, 800);
    }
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

    /* ================= choices from the bottom ================= */
    private void openPick(String title, String sub, String[] labels, String[] counts, int sel, boolean findable, Pick done) {
        hideKeys();
        pickLabels = labels;
        pickCounts = counts;
        pickSel = sel;
        pickDone = done;
        sheetTitle.setText(title);
        sheetSub.setText(sub);
        sheetFind.setText("");
        sheetFind.setVisibility(findable ? VISIBLE : GONE);
        filterPick();
        int maxH = (int) (Math.max(getHeight(), getWidth() > 0 ? getHeight() : px(700)) * (full ? 0.85f : 0.7f));
        int want = px(50) * labels.length;
        sheetList.getLayoutParams().height = Math.min(want, Math.max(px(150), maxH - px(findable ? 130 : 80)));
        sheetList.requestLayout();
        sheet.setVisibility(VISIBLE);
        sheet.bringToFront();
        sheetBox.setTranslationY(px(300));
        sheetBox.animate().translationY(0).setDuration(180).start();
        if (sel > 3) ((LinearLayoutManager) sheetList.getLayoutManager()).scrollToPositionWithOffset(sel, px(100));
        else sheetList.scrollToPosition(0);
    }

    private void filterPick() {
        String q = sheetFind.getText().toString().trim().toLowerCase(Locale.ROOT);
        Table.IntList l = new Table.IntList();
        for (int i = 0; i < pickLabels.length; i++) if (q.isEmpty() || pickLabels[i].toLowerCase(Locale.ROOT).contains(q)) l.add(i);
        pickShown = l.toArray();
        pickAd.notifyDataSetChanged();
    }

    private void closeSheet() {
        hideKeys();
        sheet.setVisibility(GONE);
        requestFocus();
    }

    /* ================= back and leaving ================= */
    void back() {
        if (sheet.getVisibility() == VISIBLE) { closeSheet(); return; }
        if (mode == 2) { leavePlayer(); return; }
        if (mode == 1) { closeDetails(); return; }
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

    @Override void close() {
        if (closed) return;
        closed = true;
        if (mode == 2 && !failedNow) saveProg(false);
        ui.removeCallbacksAndMessages(null);
        hideKeys();
        if (full) { full = false; host.orient(0); if (getContext() instanceof Activity) ((Activity) getContext()).getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE); }
        host.stop();
        removeView(videoBox);
        host.closed();
    }

    @Override int mode() { return mode; }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        post(new Runnable() { @Override public void run() { if (videoBox.getParent() == PhoneVod.this) { placeVideo(); host.fitVideo(); } } }); // turned sideways: fit the picture again
    }

    private void hideKeys() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(getWindowToken(), 0);
    }

    /* ================= posters ================= */
    /** A poster card: the picture (or the title's letters), the rating, a heart, the name and year under it. */
    private LinearLayout poster(Context c, int row, boolean heart) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        FrameLayout pic = new FrameLayout(c) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(Math.round(MeasureSpec.getSize(w) * 1.5f), MeasureSpec.EXACTLY));
            }
        };
        pic.setClipToOutline(true);
        card.addView(pic, new LinearLayout.LayoutParams(-1, -2));
        TextView ab = text(c, "", 18, 0x99FFFFFF, true);
        ab.setGravity(Gravity.CENTER);
        ab.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        ab.setPadding(px(8), 0, px(8), 0);
        pic.addView(ab, new LayoutParams(-1, -1));
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pic.addView(iv, new LayoutParams(-1, -1));
        TextView rt = text(c, "", 10, Color.WHITE, true);
        rt.setPadding(px(6), px(3), px(6), px(3));
        rt.setBackground(box(0xB3000000, 0, 6, 0));
        LayoutParams rl = new LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        rl.setMargins(px(6), px(6), 0, 0);
        pic.addView(rt, rl);
        FrameLayout hb = new FrameLayout(c);
        hb.setClickable(heart);
        hb.addView(new Icons.View24(c, "heart", Color.WHITE), new LayoutParams(px(16), px(16), Gravity.CENTER));
        hb.setBackground(circle(0x80000000, 0));
        LayoutParams hl = new LayoutParams(px(28), px(28), Gravity.TOP | Gravity.RIGHT);
        hl.setMargins(0, px(5), px(5), 0);
        pic.addView(hb, hl);
        TextView nm = Fonts.tv(new FitText(c, px(12))); // a long name gets smaller, shown whole on two lines
        nm.setTextColor(ink);
        nm.setTypeface(Fonts.bold());
        nm.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        nm.setPadding(px(2), px(7), px(2), 0);
        card.addView(nm, new LinearLayout.LayoutParams(-1, px(37)));
        TextView yr = text(c, "", 10.5f, muted, false);
        yr.setPadding(px(2), px(3), px(2), 0);
        card.addView(yr);
        bindPoster(card, row);
        return card;
    }

    private void bindPoster(LinearLayout card, int row) {
        FrameLayout pic = (FrameLayout) card.getChildAt(0);
        String name = t.get(row, 1);
        int[] pal = {0xFF3A62FF, 0xFFF39C12, 0xFF9B59B6, 0xFF16A085, 0xFFE74C3C, 0xFF2E86C1, 0xFFAD1457, 0xFF27AE60};
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{(pal[Math.abs(name.hashCode()) % pal.length] & 0x00FFFFFF) | 0x33000000, 0xFF151A3A});
        g.setCornerRadius(px(10));
        pic.setBackground(g);
        ((TextView) pic.getChildAt(0)).setText(""); // no title painted on the box while the poster loads
        ImageView iv = (ImageView) pic.getChildAt(1);
        iv.setImageDrawable(null);
        String p = t.get(row, 3);
        if (!p.isEmpty()) Logos.show(iv, p, px(120));
        TextView rt = (TextView) pic.getChildAt(2);
        String r = t.get(row, 5);
        double rv = parse(r);
        rt.setText("\u2605 " + (rv >= 10 ? String.valueOf((int) rv) : String.format(Locale.US, "%.1f", rv)));
        rt.setVisibility(rv > 0 ? VISIBLE : GONE);
        FrameLayout hb = (FrameLayout) pic.getChildAt(3);
        boolean f = favs.contains(t.get(row, 0));
        Icons.View24 hv = (Icons.View24) hb.getChildAt(0);
        hv.color(f ? 0xFFFF5D6C : Color.WHITE);
        hv.fill(f);
        hb.setVisibility(f || hb.isClickable() ? VISIBLE : GONE);
        String yr = t.get(row, 4);
        ((TextView) card.getChildAt(1)).setText(noYear(name, yr)); // the year shows under it
        Integer pm = contPm.get(t.get(row, 0));
        ((TextView) card.getChildAt(2)).setText(yr.isEmpty() ? t.get(row, 2) : yr);
        // a thin bar under the picture for a title being watched
        if (pic.getChildCount() > 4) pic.removeViewAt(4);
        if (pm != null && pm > 10 && pm < 950) {
            Bar b = new Bar(getContext(), false);
            b.set(pm / 1000f);
            LayoutParams bl = new LayoutParams(-1, px(3), Gravity.BOTTOM);
            pic.addView(b, bl);
        }
    }

    private final InlineAd.Link adLink = new InlineAd.Link() { @Override public void open(String url) {
        host.js("window.openLink&&openLink(" + JSONObject.quote(url) + ")");
    } };

    private final class GridAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return slots.count(); }
        @Override public int getItemViewType(int p) { return slots.isAd(p) ? 1 : 0; }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int type) {
            if (type == 1) { // an ad across the grid
                FrameLayout w = new FrameLayout(p.getContext());
                w.setPadding(px(5), px(6), px(5), px(14));
                w.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
                w.addView(inl.make(p.getContext(), px(92), panel2, ink, muted, acc, on, false, adLink), new LayoutParams(-1, px(92)));
                return new RecyclerView.ViewHolder(w) { };
            }
            LinearLayout card = poster(p.getContext(), 0, true);
            card.setPadding(px(5), px(5), px(5), px(9));
            card.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            final RecyclerView.ViewHolder h = new RecyclerView.ViewHolder(card) { };
            card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = h.getBindingAdapterPosition();
                if (pos >= 0 && !slots.isAd(pos)) pos = slots.item(pos); else pos = -1;
                if (pos >= 0 && pos < shown.length) openDetails(shown[pos]);
            } });
            ((FrameLayout) card.getChildAt(0)).getChildAt(3).setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = h.getBindingAdapterPosition();
                if (pos >= 0 && !slots.isAd(pos)) pos = slots.item(pos); else pos = -1;
                if (pos >= 0 && pos < shown.length) toggleFav(shown[pos]);
            } });
            return h;
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) { if (!slots.isAd(i)) bindPoster((LinearLayout) h.itemView, shown[slots.item(i)]); }
    }

    private final class PickAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return pickShown.length; }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int type) {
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
            row.addView(text(c, "", 12, muted, false));
            Icons.View24 ck = new Icons.View24(c, "check", acc);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(px(18), px(18));
            cl.setMarginStart(px(12));
            row.addView(ck, cl);
            final RecyclerView.ViewHolder h = new RecyclerView.ViewHolder(row) { };
            row.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = h.getBindingAdapterPosition();
                if (pos < 0 || pos >= pickShown.length) return;
                Pick d = pickDone;
                closeSheet();
                if (d != null) d.done(pickShown[pos]);
            } });
            return h;
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            LinearLayout row = (LinearLayout) h.itemView;
            int k = pickShown[i];
            boolean sel = k == pickSel;
            row.setBackgroundColor(sel ? (acc & 0x00FFFFFF) | 0x1A000000 : 0);
            TextView name = (TextView) row.getChildAt(0);
            name.setText(pickLabels[k]);
            name.setTextColor(sel ? acc : ink);
            name.setTypeface(Fonts.of(sel));
            ((TextView) row.getChildAt(1)).setText(pickCounts == null ? "" : pickCounts[k]);
            row.getChildAt(2).setVisibility(sel ? VISIBLE : INVISIBLE);
        }
    }

    /** A progress line; the player's one can be dragged to move in the video. */
    private final class Bar extends View {
        private float v;
        boolean dragging;
        private final boolean seek;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bar(Context c, boolean seek) {
            super(c);
            this.seek = seek;
            if (seek) setContentDescription("seek");
        }
        void set(float x) { v = Math.max(0, Math.min(1, x)); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float h = seek ? px(3.5f) : getHeight(), y = getHeight() / 2f, r = h / 2f, pad = seek ? px(7) : 0;
            float w = getWidth() - pad * 2;
            p.setColor(seek ? 0x59FFFFFF : line);
            c.drawRoundRect(pad, y - h / 2, pad + w, y + h / 2, r, r, p);
            p.setColor(acc);
            c.drawRoundRect(pad, y - h / 2, pad + w * v, y + h / 2, r, r, p);
            if (seek) c.drawCircle(pad + w * v, y, px(dragging ? 8 : 6.5f), p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!seek) return false;
            float pad = px(7), x = Math.max(0, Math.min(1, (e.getX() - pad) / Math.max(1, getWidth() - pad * 2)));
            long d = host.dur();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    ui.removeCallbacks(hideCtl);
                    // fall through
                case MotionEvent.ACTION_MOVE:
                    set(x);
                    if (d > 0) pPos.setText(fmt((long) (x * d)));
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    if (d > 0) host.seek(Math.min(d - 2000, (long) (x * d)));
                    showCtl();
                    invalidate();
                    return true;
            }
            return true;
        }
    }

    /* ================= helpers ================= */
    private FrameLayout skip(Context c, final boolean fwd) {
        FrameLayout b = new FrameLayout(c);
        b.setBackground(circle(0x40000000, 0));
        b.setClickable(true);
        b.setContentDescription(fwd ? "fwd" : "rew");
        b.addView(new Icons.View24(c, fwd ? "fwd" : "rew", Color.WHITE), new LayoutParams(px(30), px(30), Gravity.CENTER));
        TextView n = text(c, "10", 8.5f, Color.WHITE, true);
        n.setGravity(Gravity.CENTER);
        n.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.addView(n, new LayoutParams(-1, -1));
        b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { seekBy(fwd ? 10000 : -10000); showCtl(); } });
        return b;
    }

    private FrameLayout round(Context c, String icon, final String what, int fill) {
        FrameLayout b = new FrameLayout(c);
        if (fill != 0) b.setBackground(circle(fill, what.equals("back") || what.equals("search") ? line : 0));
        b.setClickable(true);
        b.setContentDescription(what);
        b.setTag(what);
        b.addView(new Icons.View24(c, icon, what.equals("back") || what.equals("search") ? ink : Color.WHITE), new LayoutParams(px(19), px(19), Gravity.CENTER));
        b.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
            switch (what) {
                case "back": back(); break;
                case "search": openSearch(); break;
                case "detBack": closeDetails(); break;
                case "pBack": leavePlayer(); break;
                case "pip": host.pip(); break;
                case "cast": host.cast(L); break;
                case "fill": toggleFill(v); break;
            }
        } });
        return b;
    }

    /** the button over the player: the picture fills the whole screen (its edges cut) or fits inside it */
    private void toggleFill(View b) {
        Video.setFill(getContext(), !Video.fill);
        FrameLayout f = (FrameLayout) b;
        f.removeAllViews();
        f.addView(new Icons.View24(getContext(), Video.fill ? "fit" : "fill", Color.WHITE), new LayoutParams(px(19), px(19), Gravity.CENTER));
        host.fitVideo();
        if (!full && Video.fill) setFull(true); // filling is for the whole screen: the phone turns sideways
    }

    private TextView chip(Context c, String s) {
        TextView x = text(c, s, 12.5f, ink, true);
        x.setGravity(Gravity.CENTER);
        x.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        x.setPadding(px(14), 0, px(14), 0);
        x.setClickable(true);
        x.setSingleLine(true);
        x.setMaxWidth(px(150));
        x.setEllipsize(TextUtils.TruncateAt.END);
        return x;
    }
    private void chipOn(TextView x, boolean sel) {
        x.setBackground(box(sel ? acc : 0, sel ? acc : line, 19, 1));
        x.setTextColor(sel ? on : 0xFFC9CDEE);
    }

    private EditText field(Context c, String hint) {
        EditText e = Fonts.tv(new EditText(c));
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

    private static int indexIn(int[] a, int v) { if (v < 0) return -1; for (int i = 0; i < a.length; i++) if (a[i] == v) return i; return -1; }
    private static String join(String sep, String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) if (p != null && !p.isEmpty()) { if (b.length() > 0) b.append(sep); b.append(p); }
        return b.toString();
    }
    private static String fmt(long ms) {
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, x = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, x) : String.format(Locale.US, "%d:%02d", m, x);
    }
    private int px(float units) { return Math.round(units * u); }
    private String s(String k, String def) { String v = L.optString(k, ""); return v.isEmpty() ? def : v; }
    private static int col(JSONObject o, String k, String def) {
        try { String v = o == null ? "" : o.optString(k, "").trim(); return Color.parseColor(v.isEmpty() ? def : v); }
        catch (Exception e) { return Color.parseColor(def); }
    }
    private TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView x = Fonts.tv(new TextView(c));
        x.setText(s);
        x.setTextColor(color);
        x.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        if (bold) x.setTypeface(Fonts.bold());
        x.setIncludeFontPadding(false);
        x.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        return x;
    }
    private Drawable circle(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        if (stroke != 0) g.setStroke(Math.max(1, px(1.2f)), stroke);
        return g;
    }
    private Drawable topRound(int fill, float r) {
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
