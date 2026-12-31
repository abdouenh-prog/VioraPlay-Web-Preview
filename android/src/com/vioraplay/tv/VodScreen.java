package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Films or series for TVs, drawn by Android: categories | a grid of posters; OK opens the page of the title
 * (story, cast, seasons and episodes, found by the web page), Play shows it full screen with simple controls.
 */
final class VodScreen extends VodBase {

    interface Host {
        void play(String url, double startSec);
        void stop();
        void toggle();
        void seek(long ms);
        long pos();
        long dur();
        boolean playing();
        void js(String code);
        void fitVideo();
        void closed();
    }

    private static final int COLS = 6;
    private final Host host;
    private final String kind; // movie | series
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float u;
    private final android.content.SharedPreferences prefs;
    private JSONObject L = new JSONObject();
    private int bg, panel, panel2, line, ink, muted, acc, on;
    private boolean autoNext = true;
    private String openId = ""; // opened from the home's "continue watching": straight to this title
    private final Table t;
    private final ArrayList<String> favs = new ArrayList<>(), contIds = new ArrayList<>();
    private final Map<String, Integer> contPm = new HashMap<>();

    private static final class Cat { String key, name; int count; Cat(String k, String n, int c) { key = k; name = n; count = c; } }
    private final ArrayList<Cat> cats = new ArrayList<>();
    private int[] shown = new int[0];
    private InlineAd inl;                                     // ads inside this screen (null: none)
    private final InlineAd.Slots slots = new InlineAd.Slots(); // where they sit between the posters
    private FrameLayout detAd;                                // the one on a title's page, above "More like this"
    private int catSel, gridPos;
    private String query = "";
    private int mode; // 0 grid, 1 details, 2 player

    /* grid */
    private final LinearLayout page;
    private final RecyclerView catList, grid;
    private final CatAdapter catAd = new CatAdapter();
    private final GridAdapter gridAd = new GridAdapter();
    private final TextView head, clock, empty;
    private final EditText search;

    /* details */
    private final FrameLayout det;
    private final ImageView detBack, detPoster;
    private final TextView detTitle, detMeta, detPlot, detPeople, playBtn, favBtn, seasonHead;
    private final LinearLayout serBox;
    private final RecyclerView seasonList, epList;
    private final SeasonAdapter seasonAd = new SeasonAdapter();
    private final EpAdapter epAd = new EpAdapter();
    private int detRow = -1;
    private String detId;
    private JSONObject info;
    private final ArrayList<JSONObject> seasons = new ArrayList<>();
    private int seasonSel;
    private final TextView moreHead, castHead;
    private final LinearLayout castRow;
    private final FrameLayout castWrap;
    private final Skel plotSkel, castSkel;
    private final RecyclerView moreList;
    private final MoreAdapter moreAd = new MoreAdapter();
    private int[] more = new int[0];

    /* player */
    final FrameLayout videoBox;
    private final FrameLayout playerUi;
    private final LinearLayout ctrl;
    private final TextView pTitle, pSub, pPos, pDur, pState;
    private final Bar bar;
    private String playId;
    private int playSeason = -1, playEp = -1;
    private boolean ready, failedNow;
    private long pendingSeek = -1, lastSave;

    VodScreen(Context c, Host host, FrameLayout videoBox, String kind, String cfg) {
        super(c);
        this.host = host;
        this.kind = kind;
        this.videoBox = videoBox;
        Logos.init(c);
        prefs = c.getSharedPreferences("vod", Context.MODE_PRIVATE);
        u = c.getResources().getDisplayMetrics().widthPixels / 960f;
        boolean rtl = false;
        try {
            JSONObject j = new JSONObject(cfg);
            if (j.optJSONObject("L") != null) L = j.optJSONObject("L");
            rtl = j.optBoolean("rtl");
            autoNext = j.optBoolean("autoNext", true);
            openId = j.optString("open", "");
            inl = InlineAd.from(j.optJSONObject("inl"));
            if (inl != null && !inl.has(true)) inl = null;
            JSONArray f = j.optJSONArray("favs"), ct = j.optJSONArray("cont");
            if (f != null) for (int i = 0; i < f.length(); i++) favs.add(f.optString(i));
            if (ct != null) for (int i = 0; i < ct.length(); i++) {
                JSONArray e = ct.optJSONArray(i);
                if (e == null) continue;
                contIds.add(e.optString(0));
                contPm.put(e.optString(0), e.optInt(1));
            }
            JSONObject col = j.optJSONObject("col");
            bg = col(col, "bg", "#071015"); panel = col(col, "panel", "#0d191e"); panel2 = col(col, "panel2", "#122229");
            line = col(col, "line", "#1d3038"); ink = col(col, "ink", "#eef6f3"); muted = col(col, "muted", "#8ea4a7");
            acc = col(col, "acc", "#c6f25b"); on = col(col, "on", "#06170d");
        } catch (Exception ignored) { }
        setLayoutDirection(rtl ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        setBackgroundColor(bg);
        setClickable(true);
        setFocusable(true);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        t = Table.load(c, kind);

        /* ===== grid ===== */
        page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(24), px(14), px(24), px(0));
        addView(page, new LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(top, new LinearLayout.LayoutParams(-1, px(46)));
        LinearLayout tl = new LinearLayout(c);
        tl.setOrientation(LinearLayout.VERTICAL);
        top.addView(tl, new LinearLayout.LayoutParams(px(206), -2));
        tl.addView(text(c, s("title", kind.equals("movie") ? "Movies" : "Series"), 21, ink, true));
        head = text(c, "", 12, muted, false);
        head.setPadding(0, px(3), 0, 0);
        tl.addView(head);
        search = Fonts.tv(new EditText(c));
        search.setSingleLine(true);
        search.setHint("\uD83D\uDD0D  " + s("search", "Search…"));
        search.setHintTextColor(muted);
        search.setTextColor(ink);
        search.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(13.5f));
        search.setPadding(px(14), 0, px(14), 0);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setBackground(focusBox(panel, line, 18));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int x, int y) { }
            public void onTextChanged(CharSequence a, int b, int x, int y) { }
            public void afterTextChanged(Editable e) { ui.removeCallbacks(doSearch); ui.postDelayed(doSearch, 400); }
        });
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { hideKeys(); focusGrid(0); return true; }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, px(34), 1);
        slp.setMarginStart(px(12)); slp.setMarginEnd(px(14));
        top.addView(search, slp);
        clock = text(c, "", 14, muted, false);
        clock.setGravity(Gravity.END); clock.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        top.addView(clock, new LinearLayout.LayoutParams(px(190), -2));

        LinearLayout cols = new LinearLayout(c);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, 0, 1);
        clp.topMargin = px(8);
        page.addView(cols, clp);
        catList = list(c, false);
        catList.setAdapter(catAd);
        catList.setBackground(box(panel, line, 14, 1));
        catList.setPadding(px(6), px(6), px(6), px(6));
        catList.setClipToPadding(false);
        LinearLayout.LayoutParams catLp = new LinearLayout.LayoutParams(px(206), -1);
        catLp.bottomMargin = px(16);
        cols.addView(catList, catLp);
        FrameLayout gw = new FrameLayout(c);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(0, -1, 1);
        glp.setMarginStart(px(10));
        cols.addView(gw, glp);
        grid = new RecyclerView(c);
        GridLayoutManager glm = new GridLayoutManager(c, COLS);
        glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() { @Override public int getSpanSize(int p) { return slots.isAd(p) ? COLS : 1; } });
        grid.setLayoutManager(glm);
        grid.setHasFixedSize(true);
        grid.setItemAnimator(null);
        grid.setItemViewCacheSize(24);
        grid.setOverScrollMode(OVER_SCROLL_NEVER);
        grid.setPadding(px(2), px(2), px(2), px(16));
        grid.setClipToPadding(false);
        grid.setAdapter(gridAd);
        gw.addView(grid, new LayoutParams(-1, -1));
        empty = text(c, s("none", "No results"), 14, muted, false);
        empty.setGravity(Gravity.CENTER); empty.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        empty.setVisibility(GONE);
        gw.addView(empty, new LayoutParams(-1, -1));

        /* ===== details ===== */
        det = new FrameLayout(c);
        det.setBackgroundColor(bg);
        det.setVisibility(GONE);
        addView(det, new LayoutParams(-1, -1));
        detBack = new ImageView(c);
        detBack.setScaleType(ImageView.ScaleType.CENTER_CROP);
        detBack.setAlpha(0.45f);
        det.addView(detBack, new LayoutParams(-1, -1));
        View scrim = new View(c);
        GradientDrawable sg = new GradientDrawable(rtl ? GradientDrawable.Orientation.RIGHT_LEFT : GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{bg, (bg & 0x00FFFFFF) | 0xCC000000, (bg & 0x00FFFFFF) | 0x33000000});
        scrim.setBackground(sg);
        det.addView(scrim, new LayoutParams(-1, -1));
        View scrim2 = new View(c);
        scrim2.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{bg, (bg & 0x00FFFFFF)}));
        det.addView(scrim2, new LayoutParams(-1, px(220), Gravity.BOTTOM));
        LinearLayout dcol = new LinearLayout(c);
        dcol.setOrientation(LinearLayout.VERTICAL);
        dcol.setPadding(px(48), px(36), px(48), px(22));
        det.addView(dcol, new LayoutParams(-1, -1));
        LinearLayout drow = new LinearLayout(c);
        dcol.addView(drow, new LinearLayout.LayoutParams(-1, -2));
        detPoster = new ImageView(c);
        detPoster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        detPoster.setBackground(box(panel2, 0, 12, 0));
        detPoster.setClipToOutline(true);
        drow.addView(detPoster, new LinearLayout.LayoutParams(px(168), px(252)));
        LinearLayout dinfo = new LinearLayout(c);
        dinfo.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, px(252), 1);
        dlp.setMarginStart(px(30));
        drow.addView(dinfo, dlp);
        // an ad beside the details: the page is one screen, there is no room under the episodes or above "More like this"
        detAd = new FrameLayout(c);
        detAd.setVisibility(GONE);
        LinearLayout.LayoutParams dal = new LinearLayout.LayoutParams(px(200), px(252));
        dal.setMarginStart(px(24));
        drow.addView(detAd, dal);
        // every part has its place: a long title or story is cut, it never pushes Play off the page
        detTitle = text(c, "", 26, ink, true);
        detTitle.setSingleLine(true);
        detTitle.setEllipsize(TextUtils.TruncateAt.END);
        dinfo.addView(detTitle);
        detMeta = text(c, "", 13.5f, muted, false);
        detMeta.setPadding(0, px(8), 0, 0);
        detMeta.setSingleLine(true);
        dinfo.addView(detMeta);
        FrameLayout plotBox = new FrameLayout(c);
        LinearLayout.LayoutParams pbl = new LinearLayout.LayoutParams(-1, 0, 1);
        pbl.topMargin = px(12); pbl.bottomMargin = px(12);
        dinfo.addView(plotBox, pbl);
        detPlot = text(c, "", 14, ink, false);
        detPlot.setMaxLines(5);
        detPlot.setEllipsize(TextUtils.TruncateAt.END);
        detPlot.setLineSpacing(px(3), 1f);
        detPlot.setAlpha(0.9f);
        plotBox.addView(detPlot, new LayoutParams(-1, -2));
        // as many lines of the story as the place holds, the last one ending in "…"
        plotBox.addOnLayoutChangeListener(new OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int tp, int r, int b, int ol, int ot, int or, int ob) {
                int lh = detPlot.getLineHeight();
                if (lh <= 0) return;
                final int n = Math.max(1, (b - tp) / lh);
                if (detPlot.getMaxLines() != n) v.post(new Runnable() { @Override public void run() { detPlot.setMaxLines(n); } });
            }
        });
        plotSkel = new Skel(c, 0, (ink & 0x00FFFFFF) | 0x1F000000, u);
        plotBox.addView(plotSkel, new LayoutParams(-1, px(86)));
        detPeople = text(c, "", 12.5f, muted, false); // the names, when there are no photos (kept off the page)
        LinearLayout btns = new LinearLayout(c);
        dinfo.addView(btns, new LinearLayout.LayoutParams(-1, px(42)));
        playBtn = button(c, "\u25B6  " + s("loading", "Loading…"), true);
        btns.addView(playBtn, new LinearLayout.LayoutParams(px(230), -1));
        favBtn = button(c, "", false);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(px(230), -1);
        fl.setMarginStart(px(12));
        btns.addView(favBtn, fl);
        playBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { playMain(); } });
        favBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { toggleFav(); } });

        serBox = new LinearLayout(c);
        serBox.setOrientation(LinearLayout.VERTICAL);
        serBox.setVisibility(GONE);
        LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(-1, -2);
        sbl.topMargin = px(14);
        dcol.addView(serBox, sbl);
        seasonList = list(c, true);
        seasonList.setAdapter(seasonAd);
        serBox.addView(seasonList, new LinearLayout.LayoutParams(-1, px(38)));
        seasonHead = text(c, "", 12.5f, muted, true);
        seasonHead.setPadding(px(4), px(10), 0, px(6));
        serBox.addView(seasonHead);
        epList = list(c, true);
        epList.setAdapter(epAd);
        epList.setClipToPadding(false);
        epList.setPadding(0, px(2), px(40), px(2));
        serBox.addView(epList, new LinearLayout.LayoutParams(-1, px(152)));

        // the actors (films): round photos under the details, in place of other films
        castHead = text(c, s("cast", "Cast"), 12.5f, muted, true);
        castHead.setPadding(px(4), px(16), 0, px(10));
        dcol.addView(castHead);
        FrameLayout castBox = new FrameLayout(c);
        dcol.addView(castBox, new LinearLayout.LayoutParams(-1, px(112)));
        castRow = new LinearLayout(c);
        castBox.addView(castRow, new LayoutParams(-1, -1));
        castSkel = new Skel(c, 1, (ink & 0x00FFFFFF) | 0x1F000000, u);
        castBox.addView(castSkel, new LayoutParams(-1, -1));
        castWrap = castBox;

        moreHead = text(c, s("more", "More like this"), 12.5f, muted, true);
        moreHead.setPadding(px(4), px(16), 0, px(8));
        moreHead.setVisibility(GONE);
        dcol.addView(moreHead);
        moreList = list(c, true);
        moreList.setAdapter(moreAd);
        moreList.setClipToPadding(false);
        moreList.setPadding(0, px(2), px(40), px(2));
        moreList.setVisibility(GONE);
        dcol.addView(moreList, new LinearLayout.LayoutParams(-1, px(150)));

        /* ===== player ===== */
        ViewGroup old = (ViewGroup) videoBox.getParent();
        if (old != null) old.removeView(videoBox);
        addView(videoBox, new LayoutParams(-1, -1));
        videoBox.setVisibility(GONE);
        playerUi = new FrameLayout(c);
        playerUi.setVisibility(GONE);
        addView(playerUi, new LayoutParams(-1, -1));
        pState = text(c, "", 18, Color.WHITE, true);
        pState.setGravity(Gravity.CENTER); pState.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        pState.setBackground(box(0xAA000000, 0, 14, 0));
        pState.setPadding(px(22), px(12), px(22), px(12));
        playerUi.addView(pState, new LayoutParams(-2, -2, Gravity.CENTER));
        ctrl = new LinearLayout(c);
        ctrl.setOrientation(LinearLayout.VERTICAL);
        ctrl.setPadding(px(48), px(60), px(48), px(30));
        ctrl.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xE6000000, 0x00000000}));
        playerUi.addView(ctrl, new LayoutParams(-1, -2, Gravity.BOTTOM));
        pTitle = text(c, "", 20, Color.WHITE, true);
        pTitle.setSingleLine(true);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        ctrl.addView(pTitle);
        pSub = text(c, "", 13, 0xFFCCCCCC, false);
        pSub.setPadding(0, px(5), 0, px(12));
        ctrl.addView(pSub);
        bar = new Bar(c);
        ctrl.addView(bar, new LinearLayout.LayoutParams(-1, px(14)));
        LinearLayout tr = new LinearLayout(c);
        tr.setPadding(0, px(6), 0, 0);
        ctrl.addView(tr, new LinearLayout.LayoutParams(-1, -2));
        pPos = text(c, "", 13, Color.WHITE, false);
        tr.addView(pPos, new LinearLayout.LayoutParams(0, -2, 1));
        pDur = text(c, "", 13, 0xFFCCCCCC, false);
        pDur.setGravity(Gravity.END); pDur.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        tr.addView(pDur, new LinearLayout.LayoutParams(0, -2, 1));

        /* ===== start ===== */
        buildCats();
        String last = prefs.getString("cat_" + kind, "all");
        catSel = 0;
        for (int i = 0; i < cats.size(); i++) if (cats.get(i).key.equals(last)) catSel = i;
        showCat(catSel);
        ui.post(tick);
        post(new Runnable() { @Override public void run() {
            if (!openId.isEmpty()) {
                java.util.ArrayList<String> one = new java.util.ArrayList<>();
                one.add(openId);
                int[] r = t.rowsOf(one);
                if (r.length > 0) { openDetails(r[0]); return; }
                openId = "";
            }
            focusGrid(0);
        } });
    }

    /* ================= categories and grid ================= */
    private void buildCats() {
        cats.clear();
        int[] cont = t.rowsOf(contIds);
        if (cont.length > 0) cats.add(new Cat("cont", s("cont", "Continue watching"), cont.length));
        cats.add(new Cat("all", s("all", "All"), t.n));
        cats.add(new Cat("fav", s("fav", "Favourites"), t.rowsOf(favs).length));
        for (Map.Entry<String, int[]> e : t.groups.entrySet()) cats.add(new Cat("g:" + e.getKey(), e.getKey().isEmpty() ? "—" : e.getKey(), e.getValue().length));
        catAd.notifyDataSetChanged();
    }

    private int catIndex(String key) { for (int i = 0; i < cats.size(); i++) if (cats.get(i).key.equals(key)) return i; return -1; }

    private int[] rowsOf(Cat c) {
        if (c.key.equals("all")) { int[] a = new int[t.n]; for (int i = 0; i < t.n; i++) a[i] = i; return a; }
        if (c.key.equals("fav")) return t.rowsOf(favs);
        if (c.key.equals("cont")) return t.rowsOf(contIds);
        int[] g = t.groups.get(c.key.substring(2));
        return g == null ? new int[0] : g;
    }

    private void setRows(int[] r) {
        shown = r;
        slots.set(r.length, COLS, inl != null && inl.grid ? inl.every : 0);
    }

    private void showCat(int i) {
        if (i < 0 || i >= cats.size()) return;
        int was = catSel;
        catSel = i;
        query = "";
        Cat c = cats.get(i);
        setRows(rowsOf(c));
        head.setText(c.name + "  ·  " + shown.length);
        parkFocus();
        gridAd.notifyDataSetChanged();
        grid.scrollToPosition(0);
        empty.setVisibility(shown.length == 0 ? VISIBLE : GONE);
        catAd.notifyItemChanged(was);
        catAd.notifyItemChanged(i);
        prefs.edit().putString("cat_" + kind, c.key).apply();
    }

    private final Runnable doSearch = new Runnable() { @Override public void run() {
        final String q = search.getText().toString().trim();
        if (q.isEmpty()) { if (!query.isEmpty()) showCat(catSel); return; }
        query = q;
        new Thread(new Runnable() { @Override public void run() {
            final int[] r = t.search(q, 3000);
            ui.post(new Runnable() { @Override public void run() {
                if (!q.equals(query)) return;
                setRows(r);
                head.setText("\uD83D\uDD0D " + q + "  ·  " + r.length);
                gridAd.notifyDataSetChanged();
                grid.scrollToPosition(0);
                empty.setVisibility(r.length == 0 ? VISIBLE : GONE);
                catAd.notifyItemChanged(catSel);
            } });
        } }).start();
    } };

    /* ================= details ================= */
    private void openDetails(int row) {
        if (row < 0 || row >= t.n) return;
        mode = 1;
        detRow = row;
        detId = t.get(row, 0);
        info = null;
        seasons.clear();
        seasonSel = 0;
        detTitle.setText(t.get(row, 1));
        String yr = t.get(row, 4), g = t.get(row, 2);
        detMeta.setText(join(" · ", yr, g));
        detPlot.setText("");
        detPeople.setText("");
        plotSkel.setVisibility(VISIBLE); plotSkel.invalidate();
        boolean mv = kind.equals("movie");
        castRow.removeAllViews();
        castHead.setVisibility(mv ? VISIBLE : GONE);
        castWrap.setVisibility(mv ? VISIBLE : GONE);
        castSkel.setVisibility(mv ? VISIBLE : GONE); castSkel.invalidate();
        detBack.setImageDrawable(null);
        Logos.show(detPoster, t.get(row, 3), px(168));
        playBtn.setText("\u25B6  " + s("loading", "Loading…"));
        updateFavBtn();
        serBox.setVisibility(GONE);
        more = new int[0]; // no other films under the page: the story and the actors only
        moreHead.setVisibility(more.length > 0 ? VISIBLE : GONE);
        moreList.setVisibility(more.length > 0 ? VISIBLE : GONE);
        moreAd.notifyDataSetChanged();
        moreList.scrollToPosition(0);
        detAd.removeAllViews();
        detAd.setVisibility(inl != null && inl.details ? VISIBLE : GONE);
        int bw = px(inl != null && inl.details ? 205 : 230); // narrower buttons when the ad is beside them
        playBtn.getLayoutParams().width = bw; favBtn.getLayoutParams().width = bw; playBtn.requestLayout();
        if (inl != null && inl.details) detAd.addView(inl.makeTall(getContext(), px(200), px(252), panel2, ink, muted), new LayoutParams(-1, -1));
        seasonAd.notifyDataSetChanged();
        epAd.notifyDataSetChanged();
        det.setVisibility(VISIBLE);
        det.bringToFront();
        page.setVisibility(INVISIBLE);
        playBtn.requestFocus();
        host.js("window.nativeVod&&nativeVod('info'," + JSONObject.quote(detId) + ",0,0)");
    }

    /** The page found the details (story, cast, seasons and links). */
    @Override void onInfo(String id, String json) {
        if (id == null || !id.equals(detId)) return;
        try { info = new JSONObject(json); } catch (Exception e) { info = new JSONObject(); }
        plotSkel.setVisibility(GONE);
        castSkel.setVisibility(GONE);
        if (info.optInt("fail") == 1) { detPlot.setText(""); castHead.setVisibility(GONE); playBtn.setText("\u25B6  " + s("play", "Play")); return; }
        String title = info.optString("title");
        if (!title.isEmpty()) detTitle.setText(title);
        String rating = info.optString("rating");
        detMeta.setText(join(" · ", rating.isEmpty() || rating.equals("0") ? "" : "\u2605 " + rating, info.optString("year"), info.optString("dur"), info.optString("genre")));
        detPlot.setText(info.optString("plot"));
        String dir = info.optString("director"), cast = info.optString("cast");
        detPeople.setText(join("   ", dir.isEmpty() ? "" : s("director", "Director") + ": " + dir, cast.isEmpty() ? "" : s("cast", "Cast") + ": " + cast));
        if (kind.equals("movie")) fillCast(info.optJSONArray("people"), cast, dir);
        String back = info.optString("backdrop");
        if (!back.isEmpty()) Logos.show(detBack, back, px(480));
        String poster = info.optString("poster");
        if (!poster.isEmpty() && t.get(detRow, 3).isEmpty()) Logos.show(detPoster, poster, px(168));
        boolean had = !seasons.isEmpty(); // the page fills in as the details arrive: a season picked stays picked
        seasons.clear();
        JSONArray se = info.optJSONArray("seasons");
        if (se != null) for (int i = 0; i < se.length(); i++) if (se.optJSONObject(i) != null) seasons.add(se.optJSONObject(i));
        if (kind.equals("series")) {
            int[] at = resumeEp();
            if (!had) seasonSel = at[0] >= 0 ? at[0] : 0;
            seasonSel = Math.max(0, Math.min(seasonSel, seasons.size() - 1));
            serBox.setVisibility(seasons.isEmpty() ? GONE : VISIBLE);
            seasonAd.notifyDataSetChanged();
            showSeason(seasonSel);
            if (!had && at[0] >= 0) epList.scrollToPosition(at[1]);
        }
        updatePlayBtn();
    }

    /** The actors (and the director) as round photos with their names, as many as the row holds. */
    private void fillCast(JSONArray people, String cast, String dir) {
        castRow.removeAllViews();
        Context c = getContext();
        ArrayList<String[]> ps = new ArrayList<>();
        int fit = getWidth() > 0 ? Math.max(1, (getWidth() - px(96)) / px(82)) : 10; // only whole photos
        if (people != null) for (int i = 0; i < people.length() && ps.size() < fit; i++) {
            JSONObject o = people.optJSONObject(i);
            if (o != null && !o.optString("name").isEmpty()) ps.add(new String[]{o.optString("name"), o.optString("role"), o.optString("photo")});
        }
        if (ps.isEmpty()) {
            if (!dir.isEmpty()) for (String n : dir.split(",\\s*")) ps.add(new String[]{n, s("director", "Director"), ""});
            if (!cast.isEmpty()) for (String n : cast.split(",\\s*")) ps.add(new String[]{n, "", ""});
        }
        while (ps.size() > fit) ps.remove(ps.size() - 1);
        int[] pal = {0xFF3A62FF, 0xFFF39C12, 0xFF9B59B6, 0xFF16A085, 0xFFE74C3C, 0xFF2E86C1};
        for (String[] p : ps) {
            LinearLayout one = new LinearLayout(c);
            one.setOrientation(LinearLayout.VERTICAL);
            one.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout ph = new FrameLayout(c);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{pal[Math.abs(p[0].hashCode()) % pal.length], panel2});
            g.setShape(GradientDrawable.OVAL);
            ph.setBackground(g);
            String[] w = p[0].trim().split("\\s+");
            TextView ab = text(c, (w[0].isEmpty() ? "?" : w[0].substring(0, 1)) + (w.length > 1 && !w[w.length - 1].isEmpty() ? w[w.length - 1].substring(0, 1) : ""), 18, Color.WHITE, true);
            ab.setGravity(Gravity.CENTER);
            ab.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            ph.addView(ab, new LayoutParams(-1, -1));
            if (!p[2].isEmpty()) {
                ImageView iv = new ImageView(c) { // drawn through a circle
                    private final android.graphics.Path round = new android.graphics.Path();
                    @Override public void draw(Canvas cv) {
                        round.reset();
                        round.addCircle(getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) / 2f, android.graphics.Path.Direction.CW);
                        cv.save(); cv.clipPath(round); super.draw(cv); cv.restore();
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
            nm.setSingleLine(true);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            nm.setPadding(px(2), px(7), px(2), 0);
            one.addView(nm, new LinearLayout.LayoutParams(-1, -2));
            if (!p[1].isEmpty()) {
                TextView rl = text(c, p[1], 10.5f, muted, false);
                rl.setGravity(Gravity.CENTER_HORIZONTAL);
                rl.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
                rl.setSingleLine(true);
                rl.setEllipsize(TextUtils.TruncateAt.END);
                rl.setPadding(px(2), px(3), px(2), 0);
                one.addView(rl, new LinearLayout.LayoutParams(-1, -2));
            }
            castRow.addView(one, new LinearLayout.LayoutParams(px(82), -2));
        }
        castHead.setVisibility(ps.isEmpty() ? GONE : VISIBLE);
        castWrap.setVisibility(ps.isEmpty() ? GONE : VISIBLE);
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

    private void updatePlayBtn() {
        if (info == null) return;
        if (kind.equals("series")) {
            int[] at = resumeEp();
            if (at[0] < 0) { playBtn.setText("\u25B6  " + s("play", "Play")); return; }
            JSONObject ep = ep(at[0], at[1]);
            String se = "S" + seasons.get(at[0]).optInt("s", 1) + " · E" + (ep == null ? 1 : ep.optInt("e", at[1] + 1));
            playBtn.setText("\u25B6  " + (at[2] == 1 ? s("resume", "Resume") : s("play", "Play")) + "  " + se);
        } else {
            double tt = info.optDouble("t", 0);
            playBtn.setText("\u25B6  " + (tt > 5 ? s("resume", "Resume") + "  " + fmt((long) (tt * 1000)) : s("play", "Play")));
        }
    }

    private JSONObject ep(int s, int e) {
        if (s < 0 || s >= seasons.size()) return null;
        JSONArray eps = seasons.get(s).optJSONArray("eps");
        return eps == null ? null : eps.optJSONObject(e);
    }

    private int epCount(int s) {
        if (s < 0 || s >= seasons.size()) return 0;
        JSONArray eps = seasons.get(s).optJSONArray("eps");
        return eps == null ? 0 : eps.length();
    }

    private void showSeason(int s) {
        int was = seasonSel;
        seasonSel = s;
        seasonAd.notifyItemChanged(was);
        seasonAd.notifyItemChanged(s);
        seasonHead.setText(s("episodes", "Episodes") + "  ·  " + epCount(s));
        epAd.notifyDataSetChanged();
        epList.scrollToPosition(0);
    }

    private void playMain() {
        if (info == null) return;
        if (kind.equals("series")) {
            int[] at = resumeEp();
            if (at[0] >= 0) playEpisode(at[0], at[1]);
        } else {
            String url = info.optString("url");
            if (url.isEmpty()) return;
            startPlay(detId, url, info.optDouble("t", 0), info.optString("title", t.get(detRow, 1)), join(" · ", info.optString("year"), info.optString("genre")));
            playSeason = -1;
        }
    }

    private void playEpisode(int s, int e) {
        JSONObject ep = ep(s, e);
        if (ep == null) return;
        playSeason = s;
        playEp = e;
        String sub = "S" + seasons.get(s).optInt("s", 1) + " · E" + ep.optInt("e", e + 1) + (ep.optString("title").isEmpty() ? "" : "  ·  " + ep.optString("title"));
        startPlay(ep.optString("id"), ep.optString("url"), ep.optDouble("t", 0), detTitle.getText().toString(), sub);
    }

    private void toggleFav() {
        if (detId == null) return;
        boolean was = favs.remove(detId);
        if (!was) favs.add(0, detId);
        host.js("window.nativeVod&&nativeVod('fav'," + JSONObject.quote(detId) + "," + (was ? 0 : 1) + ",0)");
        updateFavBtn();
        int fi = catIndex("fav");
        if (fi >= 0) { cats.get(fi).count = t.rowsOf(favs).length; catAd.notifyItemChanged(fi); }
        if (cats.get(catSel).key.equals("fav") && query.isEmpty()) { setRows(rowsOf(cats.get(catSel))); gridAd.notifyDataSetChanged(); }
    }

    private void updateFavBtn() {
        boolean f = detId != null && favs.contains(detId);
        favBtn.setText((f ? "\u2665  " : "\u2661  ") + s(f ? "delFav" : "addFav", f ? "Remove" : "Add to favourites"));
    }

    private void closeDetails() {
        if (!openId.isEmpty()) { close(); return; } // back to the home it came from
        mode = 0;
        det.setVisibility(GONE);
        page.setVisibility(VISIBLE);
        int p = indexIn(shown, detRow);
        focusGrid(Math.max(0, p >= 0 ? p : gridPos));
    }

    /* ================= player ================= */
    private void startPlay(String id, String url, double startSec, String title, String sub) {
        mode = 2;
        playId = id;
        ready = false;
        failedNow = false;
        pendingSeek = -1;
        lastSave = System.currentTimeMillis();
        pTitle.setText(title);
        pSub.setText(sub);
        pState.setText(s("loading", "Loading…"));
        pState.setVisibility(GONE); // the turning ring in the middle of the picture says it instead
        videoBox.setVisibility(VISIBLE);
        videoBox.bringToFront();
        playerUi.setVisibility(VISIBLE);
        playerUi.bringToFront();
        showCtrl();
        host.js("window.nativeVod&&nativeVod('play'," + JSONObject.quote(id) + ",0,0)");
        host.play(url, startSec > 5 ? startSec - 3 : 0);
        videoBox.post(new Runnable() { @Override public void run() { host.fitVideo(); } });
        requestFocus();
    }

    @Override void onReady() {
        if (mode != 2) return;
        ready = true;
        if (failedNow || pState.getText().toString().equals(s("loading", "Loading…"))) pState.setVisibility(GONE);
        failedNow = false; // it said it could not play, then it played: the message goes
        updateBar();
        // the bar was shown while it opened: it goes a few seconds after the video plays
        if (ctrl.getVisibility() == VISIBLE) { ui.removeCallbacks(hideCtrl); ui.postDelayed(hideCtrl, 4000); }
    }
    @Override void failed() {
        if (mode != 2) return;
        failedNow = true;
        pState.setText(s("err", "Stream unavailable") + "\n" + s("errD", ""));
        pState.setVisibility(VISIBLE);
        showCtrl();
    }
    @Override void ended() {
        if (mode != 2) return;
        saveProg(true);
        if (autoNext && playSeason >= 0) {
            int s = playSeason, e = playEp + 1;
            if (e >= epCount(s)) { s++; e = 0; }
            if (s < seasons.size() && epCount(s) > 0) { playEpisode(s, e); return; }
        }
        leavePlayer();
    }

    private void saveProg(boolean done) {
        if (playId == null) return;
        long p = host.pos(), d = host.dur();
        if (d <= 0) return;
        double ts = done ? d / 1000.0 : p / 1000.0, ds = d / 1000.0;
        host.js("window.nativeVod&&nativeVod('prog'," + JSONObject.quote(playId) + "," + ts + "," + ds + ")");
        // keep the details in step (Resume …)
        if (info != null) {
            if (playSeason >= 0) { JSONObject ep = ep(playSeason, playEp); if (ep != null) try { ep.put("t", done || ts / ds > 0.95 ? 0 : ts); ep.put("d", ds); } catch (Exception ignored) { } }
            else try { info.put("t", done || ts / ds > 0.95 ? 0 : ts); } catch (Exception ignored) { }
        }
        int pm = (int) Math.round(ts / ds * 1000);
        String key = playSeason >= 0 ? detId : playId;
        if (key != null && !done && pm < 950) { if (!contIds.contains(key)) contIds.add(0, key); contPm.put(key, pm); }
    }

    private void leavePlayer() {
        if (mode != 2) return;
        if (!failedNow) saveProg(false);
        host.stop();
        mode = 1;
        videoBox.setVisibility(GONE);
        playerUi.setVisibility(GONE);
        updatePlayBtn();
        epAd.notifyDataSetChanged();
        if (playSeason >= 0) {
            final int e = playEp;
            if (playSeason != seasonSel) showSeason(playSeason);
            focusRow(epList, e);
        } else playBtn.requestFocus();
        gridAd.notifyDataSetChanged();
    }

    private void showCtrl() {
        ctrl.setVisibility(VISIBLE);
        updateBar();
        ui.removeCallbacks(hideCtrl);
        if (host.playing() && !failedNow) ui.postDelayed(hideCtrl, 4000);
    }
    private final Runnable hideCtrl = new Runnable() { @Override public void run() { if (host.playing() && pendingSeek < 0) ctrl.setVisibility(GONE); } };

    private void updateBar() {
        long d = host.dur(), p = pendingSeek >= 0 ? pendingSeek : host.pos();
        bar.set(d > 0 ? (float) p / d : 0);
        pPos.setText(fmt(p));
        pDur.setText(d > 0 ? fmt(d) : "");
    }

    private void seekBy(long ms) {
        long d = host.dur();
        if (d <= 0) return;
        long base = pendingSeek >= 0 ? pendingSeek : host.pos();
        pendingSeek = Math.max(0, Math.min(d - 2000, base + ms));
        showCtrl();
        ui.removeCallbacks(doSeek);
        ui.postDelayed(doSeek, 700);
    }
    private final Runnable doSeek = new Runnable() { @Override public void run() {
        if (pendingSeek >= 0) host.seek(pendingSeek);
        pendingSeek = -1;
        showCtrl();
    } };

    /* ================= keys ================= */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int toRight = rtl ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        int toLeft = rtl ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
        boolean back = k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE;

        if (mode == 2) {
            if (back) { if (!down) leavePlayer(); return true; }
            if (!down) return true;
            switch (k) {
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_SPACE:
                    if (e.getRepeatCount() > 0) return true;
                    if (failedNow) { leavePlayer(); return true; }
                    host.toggle();
                    ui.postDelayed(new Runnable() { @Override public void run() {
                        if (!host.playing() && ready) { pState.setText("\u275A\u275A"); pState.setVisibility(VISIBLE); }
                        else if (ready) pState.setVisibility(GONE);
                        showCtrl();
                    } }, 120);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PLAY: if (!host.playing()) host.toggle(); pState.setVisibility(GONE); showCtrl(); return true;
                case KeyEvent.KEYCODE_MEDIA_PAUSE: if (host.playing()) host.toggle(); showCtrl(); return true;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: seekBy(30000); return true;
                case KeyEvent.KEYCODE_MEDIA_REWIND: seekBy(-30000); return true;
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                    if (playSeason >= 0 && playEp + 1 < epCount(playSeason)) { saveProg(false); playEpisode(playSeason, playEp + 1); }
                    return true;
                default:
                    if (k == toRight || k == toLeft) {
                        int r = e.getRepeatCount();
                        long step = r > 12 ? 60000 : r > 4 ? 30000 : 10000;
                        seekBy(k == toRight ? step : -step);
                        return true;
                    }
                    showCtrl();
                    return true;
            }
        }

        if (mode == 1) {
            if (back) { if (!down) closeDetails(); return true; }
            View f = findFocus();
            if (down && (f == null || f == this) && k >= KeyEvent.KEYCODE_DPAD_UP && k <= KeyEvent.KEYCODE_DPAD_CENTER) { playBtn.requestFocus(); return true; }
            boolean inEp = f != null && f.getParent() == epList, inSea = f != null && f.getParent() == seasonList;
            boolean inBtn = f == playBtn || f == favBtn, inMore = f != null && f.getParent() == moreList;
            if (down && inBtn && k == KeyEvent.KEYCODE_DPAD_DOWN && moreList.getVisibility() == VISIBLE) { focusRow(moreList, 0); return true; }
            if (down && inMore && k == KeyEvent.KEYCODE_DPAD_UP) { playBtn.requestFocus(); return true; }
            if (down && inMore && (k == toRight || k == toLeft)) {
                int p = moreList.getChildAdapterPosition(f) + (k == toRight ? 1 : -1);
                if (p >= 0 && p < more.length) focusRow(moreList, p);
                return true;
            }
            if (down && inMore && k == KeyEvent.KEYCODE_DPAD_DOWN) return true;
            if (down && inBtn && k == KeyEvent.KEYCODE_DPAD_DOWN && serBox.getVisibility() == VISIBLE) { focusRow(seasonList, seasonSel); return true; }
            if (down && inSea && k == KeyEvent.KEYCODE_DPAD_UP) { playBtn.requestFocus(); return true; }
            if (down && inSea && k == KeyEvent.KEYCODE_DPAD_DOWN) { focusRow(epList, 0); return true; }
            if (down && inEp && k == KeyEvent.KEYCODE_DPAD_UP) { focusRow(seasonList, seasonSel); return true; }
            if (down && (inEp || inSea) && (k == toRight || k == toLeft)) {
                RecyclerView rv = inEp ? epList : seasonList;
                int p = rv.getChildAdapterPosition(f) + (k == toRight ? 1 : -1);
                if (p >= 0 && p < rv.getAdapter().getItemCount()) focusRow(rv, p);
                return true;
            }
            if (down && (inEp || inBtn || inSea) && k == KeyEvent.KEYCODE_DPAD_DOWN) return true; // stay on the screen
            return super.dispatchKeyEvent(e);
        }

        /* grid */
        if (back) {
            if (down) return true;
            if (search.length() > 0) { search.setText(""); showCat(catSel); focusGrid(0); return true; }
            close();
            return true;
        }
        View f = findFocus();
        if (down && (f == null || f == this) && k >= KeyEvent.KEYCODE_DPAD_UP && k <= KeyEvent.KEYCODE_DPAD_CENTER) { focusGrid(gridPos); return true; }
        boolean inGrid = f != null && f.getParent() == grid, inCat = f != null && f.getParent() == catList;
        if (down && inGrid) {
            int p = grid.getChildAdapterPosition(f);
            if (p < 0 || slots.isAd(p)) return true;
            p = slots.item(p);
            int col = p % COLS, to = -1;
            if (k == KeyEvent.KEYCODE_DPAD_UP) { if (p < COLS) { if (e.getRepeatCount() == 0) search.requestFocus(); return true; } to = p - COLS; }
            else if (k == KeyEvent.KEYCODE_DPAD_DOWN) { to = Math.min(shown.length - 1, p + COLS); if (p / COLS == (shown.length - 1) / COLS) return true; }
            else if (k == toLeft) { if (col == 0) { focusRow(catList, catSel); return true; } to = p - 1; }
            else if (k == toRight) { if (col == COLS - 1 || p + 1 >= shown.length) return true; to = p + 1; }
            if (to >= 0) { focusGridAt(to); return true; }
            if ((k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) && e.getRepeatCount() == 0) { gridPos = p; openDetails(shown[p]); return true; }
        }
        if (down && inCat && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)) {
            int p = catList.getChildAdapterPosition(f) + (k == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
            if (p < 0) { if (e.getRepeatCount() == 0) search.requestFocus(); return true; }
            if (p < cats.size()) focusRow(catList, p);
            return true;
        }
        if (down && inCat && k == toRight) { focusGrid(0); return true; }
        if (inCat && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            if (down && e.getRepeatCount() == 0) {
                int p = catList.getChildAdapterPosition(f);
                if (p >= 0) { search.setText(""); query = ""; showCat(p); focusGrid(0); }
            }
            return true;
        }
        if (down && search.hasFocus() && k == KeyEvent.KEYCODE_DPAD_DOWN) { hideKeys(); focusGrid(0); return true; }
        return super.dispatchKeyEvent(e);
    }

    /** the remote rests on a title: its details (and a series' episodes) are asked for already, so its page opens filled */
    private String peekId = "";
    private final Runnable peek = new Runnable() { @Override public void run() {
        if (mode == 0 && !peekId.isEmpty()) host.js("window.nativeVod&&nativeVod('peek'," + JSONObject.quote(peekId) + ",0,0)");
    } };

    private void focusGrid(int pos) {
        if (shown.length == 0) { focusRow(catList, catSel); return; }
        focusGridAt(Math.max(0, Math.min(pos, shown.length - 1)));
    }

    /** Moves the focus to a poster, keeping a row of room above and below it. */
    private void focusGridAt(final int pos) {
        gridPos = pos;
        final GridLayoutManager lm = (GridLayoutManager) grid.getLayoutManager();
        final int at = slots.pos(pos); // its place in the list, the ads counted
        View v = grid.hasPendingAdapterUpdates() ? null : lm.findViewByPosition(at); // after a refresh the old rows are about to go
        if (v != null) {
            int h = v.getHeight(), top = v.getTop(), bot = v.getBottom(), H = grid.getHeight() - grid.getPaddingBottom();
            if (bot + h / 3 > H) grid.scrollBy(0, bot + h / 3 - H);
            else if (top - h / 3 < 0 && pos >= COLS) grid.scrollBy(0, top - h / 3);
            else if (top < 0) grid.scrollBy(0, top - grid.getPaddingTop());
            v.requestFocus();
            return;
        }
        lm.scrollToPositionWithOffset(at, px(20));
        afterLayout(grid, new Runnable() { @Override public void run() { View x = lm.findViewByPosition(at); if (x != null) x.requestFocus(); } });
    }

    private void focusRow(final RecyclerView rv, final int pos) {
        final LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
        View v = rv.hasPendingAdapterUpdates() ? null : lm.findViewByPosition(pos);
        if (v != null) { v.requestFocus(); return; }
        lm.scrollToPositionWithOffset(pos, px(40));
        afterLayout(rv, new Runnable() { @Override public void run() { View x = lm.findViewByPosition(pos); if (x != null) x.requestFocus(); } });
    }

    private static void afterLayout(final View v, final Runnable r) {
        v.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() { v.getViewTreeObserver().removeOnGlobalLayoutListener(this); r.run(); }
        });
        v.requestLayout();
    }

    private void parkFocus() {
        if (!grid.hasFocus()) return;
        setDescendantFocusability(FOCUS_BEFORE_DESCENDANTS);
        requestFocus();
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
    }

    private void hideKeys() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    @Override void close() {
        if (mode == 2) saveProg(false);
        host.stop();
        ui.removeCallbacksAndMessages(null);
        removeView(videoBox);
        host.closed();
    }

    @Override int mode() { return mode; }

    private final Runnable tick = new Runnable() { @Override public void run() {
        clock.setText(new SimpleDateFormat("EEE d MMM  ·  HH:mm", Locale.getDefault()).format(new Date()));
        if (mode == 2) {
            if (ctrl.getVisibility() == VISIBLE) updateBar();
            if (ready && System.currentTimeMillis() - lastSave > 10000) { lastSave = System.currentTimeMillis(); saveProg(false); }
        }
        ui.postDelayed(this, 500);
    } };

    /* ================= rows ================= */
    private final class CatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return cats.size(); }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int ty) {
            LinearLayout row = new LinearLayout(p.getContext());
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(12), 0, px(12), 0);
            row.setFocusable(true);
            row.setBackground(rowBg());
            TextView name = text(p.getContext(), "", 14, ink, false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView cnt = text(p.getContext(), "", 12.5f, muted, false);
            cnt.setPadding(px(8), 0, 0, 0);
            row.addView(cnt, new LinearLayout.LayoutParams(-2, -2));
            row.setLayoutParams(new RecyclerView.LayoutParams(-1, px(38)));
            row.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = catList.getChildAdapterPosition(v);
                if (pos < 0) return;
                search.setText(""); query = "";
                showCat(pos);
                focusGrid(0);
            } });
            return new RecyclerView.ViewHolder(row) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            LinearLayout row = (LinearLayout) h.itemView;
            Cat c = cats.get(i);
            boolean sel = i == catSel && query.isEmpty();
            TextView name = (TextView) row.getChildAt(0), cnt = (TextView) row.getChildAt(1);
            name.setText(c.key.equals("fav") ? "\u2665  " + c.name : c.key.equals("cont") ? "\u25B6  " + c.name : c.name);
            name.setTextColor(sel ? acc : ink);
            name.setTypeface(Fonts.of(sel));
            cnt.setText(String.valueOf(c.count));
            cnt.setTextColor(sel ? acc : muted);
            row.setSelected(sel);
        }
    }

    private final class GridAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return slots.count(); }
        @Override public int getItemViewType(int p) { return slots.isAd(p) ? 1 : 0; }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int ty) {
            Context c = p.getContext();
            if (ty == 1) { // an ad across the grid (the remote passes over it)
                FrameLayout w = new FrameLayout(c);
                w.setFocusable(false);
                w.setPadding(px(5), px(6), px(5), px(10));
                w.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
                w.addView(inl.make(c, px(74), panel2, ink, muted, acc, on, true, null), new LayoutParams(-1, px(74)));
                return new RecyclerView.ViewHolder(w) { };
            }
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setPadding(px(5), px(5), px(5), px(6));
            card.setBackground(cardBg());
            FrameLayout pw = new FrameLayout(c) { // 2:3 poster
                @Override protected void onMeasure(int w, int h) {
                    int width = MeasureSpec.getSize(w);
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(Math.round(width * 1.5f), MeasureSpec.EXACTLY));
                }
            };
            pw.setBackground(box(panel2, 0, 9, 0));
            pw.setClipToOutline(true);
            card.addView(pw, new LinearLayout.LayoutParams(-1, -2));
            TextView ph = text(c, "", 13, muted, true); // shown while there is no picture
            ph.setGravity(Gravity.CENTER); ph.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            ph.setPadding(px(8), 0, px(8), 0);
            ph.setMaxLines(4);
            pw.addView(ph, new LayoutParams(-1, -1));
            ImageView img = new ImageView(c);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pw.addView(img, new LayoutParams(-1, -1));
            Bar pb = new Bar(c);
            pw.addView(pb, new LayoutParams(-1, px(5), Gravity.BOTTOM));
            TextView name = Fonts.tv(new FitText(c, px(12.5f))); // a long name gets smaller, shown whole on two lines
            name.setTextColor(ink);
            name.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
            name.setPadding(px(2), px(5), px(2), 0);
            card.addView(name, new LinearLayout.LayoutParams(-1, px(38)));
            TextView yr = text(c, "", 11, muted, false);
            yr.setPadding(px(2), px(1), 0, 0);
            card.addView(yr);
            card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = grid.getChildAdapterPosition(v);
                pos = pos < 0 || slots.isAd(pos) ? -1 : slots.item(pos);
                if (pos >= 0 && pos < shown.length) { gridPos = pos; openDetails(shown[pos]); }
            } });
            card.setOnFocusChangeListener(new OnFocusChangeListener() { @Override public void onFocusChange(View v, boolean has) {
                ui.removeCallbacks(peek);
                if (!has) return;
                int pos = grid.getChildAdapterPosition(v);
                pos = pos < 0 || slots.isAd(pos) ? -1 : slots.item(pos);
                if (pos >= 0 && pos < shown.length) { peekId = t.get(shown[pos], 0); ui.postDelayed(peek, 700); }
            } });
            return new RecyclerView.ViewHolder(card) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            if (slots.isAd(i)) return;
            LinearLayout card = (LinearLayout) h.itemView;
            int r = shown[slots.item(i)];
            FrameLayout pw = (FrameLayout) card.getChildAt(0);
            String nm = t.get(r, 1);
            ((TextView) pw.getChildAt(0)).setText(t.get(r, 3).isEmpty() ? nm : ""); // the title only when there is no poster at all
            Logos.show((ImageView) pw.getChildAt(1), t.get(r, 3), px(100));
            Integer pm = contPm.get(t.get(r, 0));
            Bar pb = (Bar) pw.getChildAt(2);
            pb.setVisibility(pm != null && pm > 10 ? VISIBLE : GONE);
            if (pm != null) pb.set(pm / 1000f);
            ((TextView) card.getChildAt(1)).setText(VodBase.noYear(nm, t.get(r, 4))); // the year shows under it
            ((TextView) card.getChildAt(2)).setText(t.get(r, 4));
        }
    }

    private final class MoreAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return more.length; }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int ty) {
            Context c = p.getContext();
            FrameLayout card = new FrameLayout(c);
            card.setFocusable(true);
            card.setPadding(px(4), px(4), px(4), px(4));
            card.setBackground(cardBg());
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(px(100), -1);
            lp.setMarginEnd(px(8));
            card.setLayoutParams(lp);
            FrameLayout pw = new FrameLayout(c);
            pw.setBackground(box(panel2, 0, 8, 0));
            pw.setClipToOutline(true);
            card.addView(pw, new LayoutParams(-1, -1));
            TextView ph = text(c, "", 11.5f, muted, true);
            ph.setGravity(Gravity.CENTER); ph.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            ph.setPadding(px(6), 0, px(6), 0);
            ph.setMaxLines(4);
            pw.addView(ph, new LayoutParams(-1, -1));
            ImageView img = new ImageView(c);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pw.addView(img, new LayoutParams(-1, -1));
            card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = moreList.getChildAdapterPosition(v);
                if (pos >= 0 && pos < more.length) openDetails(more[pos]);
            } });
            return new RecyclerView.ViewHolder(card) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            FrameLayout pw = (FrameLayout) ((FrameLayout) h.itemView).getChildAt(0);
            ((TextView) pw.getChildAt(0)).setText(t.get(more[i], 3).isEmpty() ? t.get(more[i], 1) : "");
            Logos.show((ImageView) pw.getChildAt(1), t.get(more[i], 3), px(100));
        }
    }

    private final class SeasonAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return seasons.size(); }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int ty) {
            TextView chip = text(p.getContext(), "", 13.5f, ink, true);
            chip.setGravity(Gravity.CENTER); chip.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            chip.setPadding(px(18), 0, px(18), 0);
            chip.setFocusable(true);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(-2, -1);
            lp.setMarginEnd(px(8));
            chip.setLayoutParams(lp);
            StateListDrawable st = new StateListDrawable();
            st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 19, 0));
            st.addState(new int[]{android.R.attr.state_selected}, box(panel2, acc, 19, 1.5f));
            st.addState(new int[]{}, box(panel, line, 19, 1));
            chip.setBackground(st);
            chip.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {android.R.attr.state_selected}, {}}, new int[]{on, acc, ink}));
            chip.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = seasonList.getChildAdapterPosition(v);
                if (pos >= 0) { showSeason(pos); focusRow(epList, 0); } // like the categories: a season changes only with OK
            } });
            return new RecyclerView.ViewHolder(chip) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            TextView chip = (TextView) h.itemView;
            chip.setText(s("season", "Season {n}").replace("{n}", String.valueOf(seasons.get(i).optInt("s", i + 1))));
            chip.setSelected(i == seasonSel);
        }
    }

    /** The episodes in a row: each card with its picture from the provider (a plain tile when there is none),
     *  its number, its name and its length or what is left; the remote's choice has a green frame. */
    private final class EpAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return epCount(seasonSel); }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int ty) {
            Context c = p.getContext();
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setPadding(px(4), px(4), px(4), px(4));
            StateListDrawable st = new StateListDrawable();
            st.addState(new int[]{android.R.attr.state_focused}, box((acc & 0x00FFFFFF) | 0x24000000, acc, 12, 2.5f));
            st.addState(new int[]{}, box(0, 0, 12, 0));
            card.setBackground(st);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(px(172), -1);
            lp.setMarginEnd(px(8));
            card.setLayoutParams(lp);
            FrameLayout th = new FrameLayout(c);
            th.setBackground(box(0xFF232A33, 0, 9, 0));
            th.setClipToOutline(true);
            card.addView(th, new LinearLayout.LayoutParams(-1, px(88)));
            Icons.View24 ph = new Icons.View24(c, "tri", 0x55FFFFFF);
            ph.fill(true);
            th.addView(ph, new FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER));        // 0: no picture
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            th.addView(iv, new FrameLayout.LayoutParams(-1, -1));                               // 1: the picture
            FrameLayout pl = new FrameLayout(c);
            pl.setBackground(box(0xAA000000, 0, 15, 0));
            Icons.View24 pi = new Icons.View24(c, "tri", Color.WHITE);
            pi.fill(true);
            pl.addView(pi, new FrameLayout.LayoutParams(px(13), px(13), Gravity.CENTER));
            th.addView(pl, new FrameLayout.LayoutParams(px(30), px(30), Gravity.CENTER));        // 2: to go on with
            TextView badge = text(c, "", 11, Color.WHITE, true);
            badge.setPadding(px(6), 0, px(6), 0);
            badge.setBackground(box(0xB3000000, 0, 6, 0));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            bp.setMargins(px(5), px(5), px(5), px(7));
            th.addView(badge, bp);                                                              // 3: its number
            Bar pb = new Bar(c);
            th.addView(pb, new FrameLayout.LayoutParams(-1, px(4), Gravity.BOTTOM));             // 4: watched
            TextView name = text(c, "", 13.5f, ink, true);
            name.setPadding(px(2), px(7), px(2), 0);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(name);
            TextView sub = text(c, "", 11.5f, muted, false);
            sub.setPadding(px(2), px(2), px(2), 0);
            sub.setSingleLine(true);
            card.addView(sub);
            card.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = epList.getChildAdapterPosition(v);
                if (pos >= 0) playEpisode(seasonSel, pos);
            } });
            return new RecyclerView.ViewHolder(card) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            LinearLayout card = (LinearLayout) h.itemView;
            JSONObject ep = ep(seasonSel, i);
            if (ep == null) return;
            int en = ep.optInt("e", i + 1);
            FrameLayout th = (FrameLayout) card.getChildAt(0);
            ImageView iv = (ImageView) th.getChildAt(1);
            String img = ep.optString("img");
            th.getChildAt(0).setVisibility(img.isEmpty() ? VISIBLE : GONE);
            iv.setVisibility(img.isEmpty() ? GONE : VISIBLE);
            if (!img.isEmpty()) Logos.show(iv, img, px(172)); else iv.setImageDrawable(null);
            int[] res = resumeEp();
            boolean mark = res[2] == 1 && res[0] == seasonSel && res[1] == i;
            th.getChildAt(2).setVisibility(mark ? VISIBLE : GONE);
            ((TextView) th.getChildAt(3)).setText(String.valueOf(en));
            double tt = ep.optDouble("t", 0), d = ep.optDouble("d", 0);
            if (d <= 0) d = ep.optInt("len");
            Bar pb = (Bar) th.getChildAt(4);
            pb.setVisibility(tt > 5 && d > 0 ? VISIBLE : GONE);
            if (d > 0) pb.set((float) (tt / d));
            String title = ep.optString("title");
            TextView name = (TextView) card.getChildAt(1);
            name.setText(title.isEmpty() ? s("episode", "Episode {n}").replace("{n}", String.valueOf(en)) : title);
            name.setTextColor(mark ? acc : ink);
            TextView sub = (TextView) card.getChildAt(2);
            sub.setText(tt > 5 && d > 0 ? fmt((long) ((d - tt) * 1000)) : d > 0 ? mins(d) : "");
            sub.setTextColor(mark ? acc : muted);
        }
    }

    /** an episode's length: "48 د", "48 min", "48m" */
    private String mins(double secs) {
        String u = s("mShort", "min").trim();
        long m = Math.max(1, Math.round(secs / 60));
        return u.equals("m") ? m + "m" : m + " " + u;
    }

    /** A thin progress bar. */
    private final class Bar extends View {
        private float v;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bar(Context c) { super(c); }
        void set(float x) { v = Math.max(0, Math.min(1, x)); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float h = Math.min(getHeight(), px(5)), y = (getHeight() - h) / 2f, r = h / 2f, w = getWidth();
            p.setColor(0x40FFFFFF);
            c.drawRoundRect(0, y, w, y + h, r, r, p);
            p.setColor(acc);
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            if (rtl) c.drawRoundRect(w - w * v, y, w, y + h, r, r, p); else c.drawRoundRect(0, y, w * v, y + h, r, r, p);
        }
    }

    /* ================= helpers ================= */
    private static int indexIn(int[] a, int v) { if (v < 0) return -1; for (int i = 0; i < a.length; i++) if (a[i] == v) return i; return -1; }
    private int px(float units) { return Math.round(units * u); }
    private String s(String k, String def) { String v = L.optString(k, ""); return v.isEmpty() ? def : v; }
    private static String join(String sep, String... parts) {
        StringBuilder b = new StringBuilder();
        for (String x : parts) if (x != null && !x.trim().isEmpty()) { if (b.length() > 0) b.append(sep); b.append(x.trim()); }
        return b.toString();
    }
    private static String fmt(long ms) {
        long s = Math.max(0, ms / 1000), h = s / 3600, m = s % 3600 / 60, x = s % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, x) : String.format(Locale.ROOT, "%d:%02d", m, x);
    }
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
    private RecyclerView list(Context c, boolean horizontal) {
        RecyclerView rv = new RecyclerView(c);
        rv.setLayoutManager(new LinearLayoutManager(c, horizontal ? RecyclerView.HORIZONTAL : RecyclerView.VERTICAL, false));
        rv.setHasFixedSize(true);
        rv.setItemAnimator(null);
        rv.setOverScrollMode(OVER_SCROLL_NEVER);
        return rv;
    }
    private TextView button(Context c, String s, boolean main) {
        TextView b = text(c, s, 14, ink, true);
        b.setGravity(Gravity.CENTER); b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setFocusable(true);
        b.setClickable(true);
        b.setPadding(px(12), 0, px(12), 0);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 11, 0));
        st.addState(new int[]{}, main ? box((acc & 0x00FFFFFF) | 0x33000000, acc, 11, 1.5f) : box((panel2 & 0x00FFFFFF) | 0xE6000000, line, 11, 1));
        b.setBackground(st);
        b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{on, ink}));
        return b;
    }
    private Drawable rowBg() {
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box((acc & 0x00FFFFFF) | 0x2E000000, acc, 9, 2));
        st.addState(new int[]{android.R.attr.state_selected}, box(panel2, 0, 9, 0));
        st.addState(new int[]{}, new GradientDrawable());
        return st;
    }
    private Drawable cardBg() {
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box((acc & 0x00FFFFFF) | 0x26000000, acc, 12, 2.5f));
        st.addState(new int[]{}, new GradientDrawable());
        return st;
    }
    private Drawable focusBox(int fill, int stroke, float radius) {
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(fill, acc, radius, 2));
        st.addState(new int[]{}, box(fill, stroke, radius, 1.5f));
        return st;
    }
    private Drawable box(int fill, int stroke, float radius, float strokeW) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radius));
        if (strokeW > 0 && stroke != 0) g.setStroke(Math.max(1, px(strokeW)), stroke);
        return g;
    }
}
