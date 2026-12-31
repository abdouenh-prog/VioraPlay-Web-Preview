package com.vioraplay.tv;

import android.content.Context;
import android.net.Uri;
import android.content.SharedPreferences;
import android.graphics.Color;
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

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The live TV screen for TVs, drawn by Android itself (not by the web page), so it stays fast with big lists:
 * categories with their counts | numbered channels | the picture with the channel's name and buttons.
 * OK plays a channel in the picture, OK again shows it full screen; up/down there change the channel;
 * the number keys jump to a channel; a long OK adds it to the favourites.
 */
final class LiveScreen extends LiveBase {

    interface Host {
        void play(String url);
        void stop();
        void js(String code);
        void closed();
        void fitVideo();
    }

    /* ---------- the channel list, kept for the whole run of the app and in a file between runs ---------- */
    static final class Data {
        String[] id, name, group, logo, url;
        Map<String, Integer> byId = new HashMap<>();
        LinkedHashMap<String, int[]> groups = new LinkedHashMap<>();
        int n;
    }
    private static Data data;
    private static final Object lock = new Object();

    static File file(Context c) { return new File(c.getFilesDir(), "live.tsv"); }

    /** The page sends the channels (one per line: id, name, group, logo, address, split by tabs). */
    static void save(final Context c, final String ver, final String text) {
        Data d = parse(text);
        synchronized (lock) { data = d; }
        new Thread(new Runnable() { @Override public void run() {
            try {
                File tmp = new File(c.getFilesDir(), "live.tmp");
                OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
                w.write(text);
                w.close();
                if (tmp.renameTo(file(c))) c.getSharedPreferences("live", Context.MODE_PRIVATE).edit().putString("ver", ver).apply();
            } catch (Exception ignored) { }
        } }).start();
    }

    static String ver(Context c) { return c.getSharedPreferences("live", Context.MODE_PRIVATE).getString("ver", ""); }

    static Data load(Context c) {
        synchronized (lock) { if (data != null) return data; }
        try {
            File f = file(c);
            if (!f.exists()) return null;
            byte[] b = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            int off = 0, r;
            while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
            in.close();
            Data d = parse(new String(b, 0, off, "UTF-8"));
            synchronized (lock) { data = d; }
            return d;
        } catch (Throwable e) { return null; }
    }

    static Data parse(String text) {
        Data d = new Data();
        String[] lines = TextUtils.isEmpty(text) ? new String[0] : text.split("\n");
        int n = lines.length;
        d.id = new String[n]; d.name = new String[n]; d.group = new String[n]; d.logo = new String[n]; d.url = new String[n];
        LinkedHashMap<String, ArrayList<Integer>> g = new LinkedHashMap<>();
        int k = 0;
        for (String l : lines) {
            String[] p = l.split("\t", -1);
            if (p.length < 5 || p[4].isEmpty()) continue;
            d.id[k] = p[0]; d.name[k] = p[1]; d.group[k] = p[2]; d.logo[k] = p[3]; d.url[k] = p[4];
            d.byId.put(p[0], k);
            ArrayList<Integer> a = g.get(p[2]);
            if (a == null) g.put(p[2], a = new ArrayList<>());
            a.add(k);
            k++;
        }
        d.n = k;
        for (Map.Entry<String, ArrayList<Integer>> e : g.entrySet()) {
            int[] a = new int[e.getValue().size()];
            for (int i = 0; i < a.length; i++) a[i] = e.getValue().get(i);
            d.groups.put(e.getKey(), a);
        }
        return d;
    }

    /* ---------- the screen ---------- */
    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float u; // one unit = 1/960 of the screen width
    private final SharedPreferences prefs;
    private Data d;
    private final ArrayList<String> favs = new ArrayList<>(), recent = new ArrayList<>();
    private JSONObject L;
    private int bg, panel, panel2, line, ink, muted, acc, on;

    private static final class Cat { String key, name; int count; Cat(String k, String n, int c) { key = k; name = n; count = c; } }
    private final ArrayList<Cat> cats = new ArrayList<>();
    private int[] shown = new int[0];       // channels of the chosen category
    private int catSel = 0;                  // the chosen category
    private int playing = -1;                // channel in the picture
    private String query = "";
    private boolean full, okLong, backFromFull;
    private int[] tries; private String[] tryUrls; private int tryAt;

    private final RecyclerView catList, chList;
    private final CatAdapter catAd = new CatAdapter();
    private final ChAdapter chAd = new ChAdapter();
    private final TextView title, clock, chHead, nowName, nowGroup, msg, osd, numBox;
    private final EditText search;
    private final TextView favBtn, fullBtn;
    private final FrameLayout videoSlot;
    private final View empty;
    final FrameLayout videoBox;

    LiveScreen(Context c, Host host, FrameLayout videoBox, String cfg) {
        super(c);
        this.host = host;
        this.videoBox = videoBox;
        Logos.init(c);
        prefs = c.getSharedPreferences("live", Context.MODE_PRIVATE);
        u = c.getResources().getDisplayMetrics().widthPixels / 960f;
        boolean rtl = false;
        String openId = "";
        try {
            JSONObject j = new JSONObject(cfg);
            L = j.optJSONObject("L");
            rtl = j.optBoolean("rtl");
            openId = j.optString("open", "");
            JSONArray f = j.optJSONArray("favs"), r = j.optJSONArray("recent");
            if (f != null) for (int i = 0; i < f.length(); i++) favs.add(f.optString(i));
            if (r != null) for (int i = 0; i < r.length(); i++) recent.add(r.optString(i));
            JSONObject col = j.optJSONObject("col");
            bg = col(col, "bg", "#071015"); panel = col(col, "panel", "#0d191e"); panel2 = col(col, "panel2", "#122229");
            line = col(col, "line", "#1d3038"); ink = col(col, "ink", "#eef6f3"); muted = col(col, "muted", "#8ea4a7");
            acc = col(col, "acc", "#c6f25b"); on = col(col, "on", "#06170d");
        } catch (Exception e) { L = new JSONObject(); }
        if (L == null) L = new JSONObject();
        setLayoutDirection(rtl ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        setBackgroundColor(bg);
        setClickable(true);
        setFocusable(true); // holds the focus for a moment while a list is redrawn (so the keyboard does not open)
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);

        LinearLayout page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(24), px(14), px(24), px(16));
        addView(page, new LayoutParams(-1, -1));

        /* top bar: title, search, clock */
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(top, new LinearLayout.LayoutParams(-1, px(40)));
        title = text(c, s("title", "Live TV"), 21, ink, true);
        top.addView(title, new LinearLayout.LayoutParams(px(200), -2));
        search = Fonts.tv(new EditText(c));
        search.setSingleLine(true);
        search.setHint("\uD83D\uDD0D  " + s("search", "Search channels…"));
        search.setHintTextColor(muted);
        search.setTextColor(ink);
        search.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(13.5f));
        search.setPadding(px(14), 0, px(14), 0);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setBackground(box(panel, line, 18, 1.5f, acc));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int x, int y) { }
            public void onTextChanged(CharSequence a, int b, int x, int y) { }
            public void afterTextChanged(Editable e) {
                ui.removeCallbacks(doSearch);
                ui.postDelayed(doSearch, 300);
            }
        });
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { hideKeys(); focusChannel(0); return true; }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, px(34), 1);
        slp.setMarginStart(px(14)); slp.setMarginEnd(px(14));
        top.addView(search, slp);
        clock = text(c, "", 14, muted, false);
        clock.setGravity(Gravity.END); clock.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        top.addView(clock, new LinearLayout.LayoutParams(px(200), -2));

        /* the three columns */
        LinearLayout cols = new LinearLayout(c);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, 0, 1);
        clp.topMargin = px(12);
        page.addView(cols, clp);

        catList = list(c);
        catList.setAdapter(catAd);
        catList.setBackground(box(panel, line, 14, 1, 0));
        catList.setPadding(px(6), px(6), px(6), px(6));
        catList.setClipToPadding(false);
        cols.addView(catList, new LinearLayout.LayoutParams(px(206), -1));

        LinearLayout mid = new LinearLayout(c);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setBackground(box(panel, line, 14, 1, 0));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(px(318), -1);
        mlp.setMarginStart(px(12));
        cols.addView(mid, mlp);
        chHead = text(c, "", 13, muted, true);
        chHead.setPadding(px(14), px(10), px(14), px(4));
        chHead.setSingleLine(true);
        chHead.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(chHead, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout chWrap = new FrameLayout(c);
        mid.addView(chWrap, new LinearLayout.LayoutParams(-1, 0, 1));
        chList = list(c);
        chList.setAdapter(chAd);
        chList.setPadding(px(6), px(2), px(6), px(6));
        chList.setClipToPadding(false);
        chWrap.addView(chList, new LayoutParams(-1, -1));
        TextView none = text(c, s("none", "No results"), 14, muted, false);
        none.setGravity(Gravity.CENTER); none.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        empty = none;
        empty.setVisibility(GONE);
        chWrap.addView(empty, new LayoutParams(-1, -1));
        numBox = text(c, "", 30, on, true);
        numBox.setBackground(box(acc, 0, 12, 0, 0));
        numBox.setPadding(px(16), px(4), px(16), px(4));
        numBox.setVisibility(GONE);
        chWrap.addView(numBox, new LayoutParams(-2, -2, Gravity.TOP | Gravity.END));

        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -1, 1);
        rlp.setMarginStart(px(12));
        cols.addView(right, rlp);
        videoSlot = new FrameLayout(c) { // always 16:9
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(Math.round(width * 9 / 16f), MeasureSpec.EXACTLY));
            }
        };
        videoSlot.setBackground(box(Color.BLACK, line, 12, 1, 0));
        right.addView(videoSlot, new LinearLayout.LayoutParams(-1, -2));
        msg = text(c, s("pick", "Choose a channel"), 14, muted, false);
        msg.setGravity(Gravity.CENTER); msg.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        msg.setPadding(px(20), 0, px(20), 0);
        videoSlot.addView(msg, new LayoutParams(-1, -1));
        nowName = text(c, "", 19, ink, true);
        nowName.setMaxLines(2);
        nowName.setEllipsize(TextUtils.TruncateAt.END);
        nowName.setPadding(px(4), px(14), px(4), 0);
        right.addView(nowName, new LinearLayout.LayoutParams(-1, -2));
        nowGroup = text(c, "", 13, muted, false);
        nowGroup.setPadding(px(4), px(4), px(4), 0);
        nowGroup.setSingleLine(true);
        right.addView(nowGroup, new LinearLayout.LayoutParams(-1, -2));
        View gap = new View(c);
        right.addView(gap, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout btns = new LinearLayout(c);
        right.addView(btns, new LinearLayout.LayoutParams(-1, px(40)));
        favBtn = button(c, s("addFav", "Add to favourites"));
        btns.addView(favBtn, new LinearLayout.LayoutParams(0, -1, 1));
        fullBtn = button(c, s("full", "Full screen"));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, -1, 1);
        flp.setMarginStart(px(10));
        btns.addView(fullBtn, flp);
        favBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (playing >= 0) toggleFav(playing); } });
        fullBtn.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { if (playing >= 0) setFull(true); } });

        /* the video: moved into this screen while it is open */
        ViewGroup old = (ViewGroup) videoBox.getParent();
        if (old != null) old.removeView(videoBox);
        addView(videoBox, new LayoutParams(0, 0));
        videoBox.setVisibility(GONE);
        osd = text(c, "", 20, Color.WHITE, true);
        osd.setBackground(box(0xCC000000, 0, 14, 0, 0));
        osd.setPadding(px(22), px(12), px(22), px(12));
        osd.setVisibility(GONE);
        LayoutParams olp = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        olp.setMargins(px(40), 0, px(40), px(36));
        addView(osd, olp);

        ui.post(tick);
        d = load(c);
        if (d == null) d = parse("");
        buildCats();
        // opened on one channel (from the search): show it in "All" and play it
        if (!openId.isEmpty() && d.byId.containsKey(openId)) { recent.remove(openId); recent.add(0, openId); prefs.edit().putString("cat", "all").apply(); }
        String lastCat = prefs.getString("cat", "all");
        catSel = 0;
        for (int i = 0; i < cats.size(); i++) if (cats.get(i).key.equals(lastCat)) catSel = i;
        showCat(catSel);
        String cur = recent.isEmpty() ? null : recent.get(0);
        final int start = cur != null && d.byId.containsKey(cur) ? d.byId.get(cur) : -1;
        post(new Runnable() { @Override public void run() {
            int pos = indexIn(shown, start);
            if (start >= 0) { play(start, false); }
            focusChannel(Math.max(0, pos));
        } });
    }

    /* ---------- categories and channels ---------- */
    private void buildCats() {
        cats.clear();
        cats.add(new Cat("all", s("all", "All"), d.n));
        cats.add(new Cat("fav", s("fav", "Favourites"), countIn(favs)));
        cats.add(new Cat("recent", s("recent", "Recently watched"), countIn(recent)));
        for (Map.Entry<String, int[]> e : d.groups.entrySet()) cats.add(new Cat("g:" + e.getKey(), e.getKey(), e.getValue().length));
        catAd.notifyDataSetChanged();
    }

    private int countIn(List<String> ids) { int n = 0; for (String i : ids) if (d.byId.containsKey(i)) n++; return n; }

    private int[] channelsOf(Cat c) {
        if (c.key.equals("all")) { int[] a = new int[d.n]; for (int i = 0; i < d.n; i++) a[i] = i; return a; }
        if (c.key.equals("fav") || c.key.equals("recent")) {
            List<String> src = c.key.equals("fav") ? favs : recent;
            ArrayList<Integer> a = new ArrayList<>();
            for (String i : src) { Integer k = d.byId.get(i); if (k != null) a.add(k); }
            int[] r = new int[a.size()]; for (int i = 0; i < r.length; i++) r[i] = a.get(i); return r;
        }
        int[] g = d.groups.get(c.key.substring(2));
        return g == null ? new int[0] : g;
    }

    private void showCat(int i) {
        if (i < 0 || i >= cats.size()) return;
        int was = catSel;
        catSel = i;
        query = "";
        Cat c = cats.get(i);
        shown = channelsOf(c);
        chHead.setText(c.name + "  ·  " + shown.length);
        parkFocus();
        chAd.notifyDataSetChanged();
        chList.scrollToPosition(0);
        empty.setVisibility(shown.length == 0 ? VISIBLE : GONE);
        catAd.notifyItemChanged(was);
        catAd.notifyItemChanged(i);
        prefs.edit().putString("cat", c.key).apply();
    }

    private final Runnable doSearch = new Runnable() { @Override public void run() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) { showCat(catSel); return; }
        query = q;
        ArrayList<Integer> a = new ArrayList<>();
        for (int i = 0; i < d.n && a.size() < 2000; i++) if (d.name[i].toLowerCase(Locale.ROOT).contains(q)) a.add(i);
        shown = new int[a.size()];
        for (int i = 0; i < shown.length; i++) shown[i] = a.get(i);
        chHead.setText("\uD83D\uDD0D " + search.getText() + "  ·  " + shown.length);
        chAd.notifyDataSetChanged();
        chList.scrollToPosition(0);
        empty.setVisibility(shown.length == 0 ? VISIBLE : GONE);
    } };

    private Runnable pendingCat;
    private void catFocused(final int pos) {
        if (pendingCat != null) ui.removeCallbacks(pendingCat);
        if (pos == catSel && query.isEmpty()) return;
        pendingCat = new Runnable() { @Override public void run() { search.setText(""); query = ""; showCat(pos); } };
        ui.postDelayed(pendingCat, 220);
    }

    /* ---------- playing ---------- */
    private void play(int k, boolean fromKey) {
        if (k < 0 || k >= d.n) return;
        int was = playing;
        playing = k;
        String id = d.id[k];
        recent.remove(id);
        recent.add(0, id);
        while (recent.size() > 40) recent.remove(recent.size() - 1);
        host.js("window.nativeLive&&nativeLive('play'," + JSONObject.quote(id) + ",0)");
        nowName.setText((k + 1) + "  " + d.name[k]);
        nowGroup.setText(d.group[k]);
        updateFavBtn();
        tryUrls = tries(getContext(), d.url[k]);
        tryAt = 0;
        startTry();
        int pw = indexIn(shown, was), pn = indexIn(shown, k);
        if (pw >= 0) chAd.notifyItemChanged(pw);
        if (pn >= 0) chAd.notifyItemChanged(pn);
        if (full) showOsd();
        cats.get(2).count = countIn(recent);
        catAd.notifyItemChanged(2);
    }

    private void startTry() {
        msg.setText(s("loading", "Loading…"));
        msg.setVisibility(GONE); // the coloured ring over the picture says it
        videoBox.setVisibility(VISIBLE);
        placeVideo();
        host.play(tryUrls[tryAt]);
        ui.removeCallbacks(slow);
        ui.postDelayed(slow, tryAt == tryUrls.length - 1 ? 20000 : 8000);
    }

    private final Runnable slow = new Runnable() { @Override public void run() { failed(); } };

    /** Called by the activity when the player shows a picture, waits, or fails. */
    @Override void onReady() { ui.removeCallbacks(slow); msg.setVisibility(GONE); worked(getContext(), tryUrls, tryAt); }
    @Override void failed() {
        ui.removeCallbacks(slow);
        if (tryUrls != null && tryAt + 1 < tryUrls.length) { tryAt++; startTry(); return; }
        host.stop();
        videoBox.setVisibility(full ? VISIBLE : GONE);
        msg.setText(s("err", "Stream unavailable") + "\n" + s("errD", ""));
        msg.setVisibility(VISIBLE);
        if (full) { osd.setText(s("err", "Stream unavailable")); osd.setVisibility(VISIBLE); }
    }

    /** The same channel in the other format (Xtream .ts / .m3u8), tried when the first does not start. */
    /** the format (.ts / .m3u8 / none) that played last on each server: tried first next time, so a server whose
     *  .ts does not open does not cost the wait for it on every channel */
    private static String fmtOf(String u) { String p = u.replaceAll("[?#].*$", "").toLowerCase(java.util.Locale.US); return p.endsWith(".m3u8") ? "m3u8" : p.endsWith(".ts") ? "ts" : "-"; }
    private static String hostOf(String u) { try { return String.valueOf(Uri.parse(u).getHost()); } catch (Exception e) { return ""; } }
    static void worked(Context c, String[] urls, int at) {
        if (urls == null || at < 0 || at >= urls.length || urls.length < 2) return;
        c.getSharedPreferences("player", Context.MODE_PRIVATE).edit().putString("fmt@" + hostOf(urls[at]), fmtOf(urls[at])).apply();
    }
    static String[] tries(Context c, String url) {
        String[] t = tries(url);
        if (t.length < 2) return t;
        String want = c.getSharedPreferences("player", Context.MODE_PRIVATE).getString("fmt@" + hostOf(url), "");
        for (int i = 1; i < t.length; i++) if (fmtOf(t[i]).equals(want)) { String x = t[i]; System.arraycopy(t, 0, t, 1, i); t[0] = x; break; }
        return t;
    }

    static String[] tries(String url) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)^(https?://[^?#]+?/\\d+)\\.ts(\\?[^#]*)?$").matcher(url);
        if (m.find()) return new String[]{url, m.group(1) + ".m3u8" + (m.group(2) == null ? "" : m.group(2))};
        m = java.util.regex.Pattern.compile("(?i)^(https?://[^?#]+?/\\d+)\\.m3u8(\\?[^#]*)?$").matcher(url);
        if (m.find()) return new String[]{url, m.group(1) + ".ts" + (m.group(2) == null ? "" : m.group(2))};
        if (url.matches("(?i)^https?://[^?#]+/\\d+$")) return new String[]{url, url + ".ts", url + ".m3u8"};
        return new String[]{url};
    }

    private void placeVideo() {
        LayoutParams lp;
        if (full) lp = new LayoutParams(-1, -1);
        else {
            android.graphics.Rect r = new android.graphics.Rect(0, 0, videoSlot.getWidth(), videoSlot.getHeight());
            offsetDescendantRectToMyCoords(videoSlot, r);
            int in = px(1);
            lp = new LayoutParams(r.width() - in * 2, r.height() - in * 2);
            lp.leftMargin = r.left + in;
            lp.topMargin = r.top + in;
            lp.gravity = Gravity.TOP | Gravity.LEFT;
        }
        ViewGroup.LayoutParams o = videoBox.getLayoutParams();
        if (o instanceof LayoutParams) {
            LayoutParams c = (LayoutParams) o;
            if (c.width == lp.width && c.height == lp.height && c.leftMargin == lp.leftMargin && c.topMargin == lp.topMargin) return; // no change: no new layout
        }
        videoBox.setLayoutParams(lp);
        videoBox.post(new Runnable() { @Override public void run() { host.fitVideo(); } });
    }

    private void setFull(boolean f) {
        full = f;
        if (f) { videoBox.setVisibility(VISIBLE); videoBox.bringToFront(); osd.bringToFront(); showOsd(); }
        else { osd.setVisibility(GONE); focusChannel(Math.max(0, indexIn(shown, playing))); }
        placeVideo();
    }

    private void showOsd() {
        if (playing < 0) return;
        // OK or any key: the channel's card (LIVE, number, name, its group and the time)
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder();
        b.append(" \u25CF LIVE ");
        b.setSpan(new android.text.style.BackgroundColorSpan(0xFFE53950), 0, b.length(), 0);
        b.setSpan(new android.text.style.RelativeSizeSpan(0.7f), 0, b.length(), 0);
        b.append("   ").append(String.valueOf(playing + 1)).append("   ").append(d.name[playing]);
        int g0 = b.length();
        b.append("\n").append(d.group[playing]).append("   \u00B7   ")
         .append(new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date()));
        b.setSpan(new android.text.style.RelativeSizeSpan(0.72f), g0, b.length(), 0);
        b.setSpan(new android.text.style.ForegroundColorSpan(0xFFBFC6E8), g0, b.length(), 0);
        b.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.NORMAL), g0, b.length(), 0);
        osd.setText(b);
        osd.setLineSpacing(px(6), 1f);
        osd.setVisibility(VISIBLE);
        ui.removeCallbacks(hideOsd);
        ui.postDelayed(hideOsd, 5000);
    }
    private final Runnable hideOsd = new Runnable() { @Override public void run() { osd.setVisibility(GONE); } };

    private void zap(int dir) {
        if (shown.length == 0) return;
        int p = indexIn(shown, playing);
        p = p < 0 ? 0 : (p + dir + shown.length) % shown.length;
        play(shown[p], true);
    }

    /* ---------- favourites ---------- */
    private void toggleFav(int k) {
        String id = d.id[k];
        boolean was = favs.remove(id);
        if (!was) favs.add(0, id);
        host.js("window.nativeLive&&nativeLive('fav'," + JSONObject.quote(id) + "," + (was ? 0 : 1) + ")");
        int p = indexIn(shown, k);
        if (p >= 0) chAd.notifyItemChanged(p);
        cats.get(1).count = countIn(favs);
        catAd.notifyItemChanged(1);
        updateFavBtn();
        if (cats.get(catSel).key.equals("fav") && query.isEmpty()) {
            shown = channelsOf(cats.get(catSel));
            boolean had = chList.hasFocus();
            parkFocus();
            chAd.notifyDataSetChanged();
            if (had) focusChannel(Math.max(0, Math.min(p, shown.length - 1)));
            chHead.setText(cats.get(catSel).name + "  ·  " + shown.length);
        }
    }

    private void updateFavBtn() {
        boolean f = playing >= 0 && favs.contains(d.id[playing]);
        favBtn.setText((f ? "\u2665  " : "\u2661  ") + s(f ? "delFav" : "addFav", f ? "Remove" : "Add to favourites"));
    }

    /* ---------- keys ---------- */
    private final StringBuilder num = new StringBuilder();
    private final Runnable numGo = new Runnable() { @Override public void run() {
        numBox.setVisibility(GONE);
        int n;
        try { n = Integer.parseInt(num.toString()); } catch (Exception e) { n = 0; }
        num.setLength(0);
        if (n < 1 || n > d.n) return;
        if (catSel != 0 || !query.isEmpty()) { search.setText(""); query = ""; showCat(0); }
        play(n - 1, true);
        if (!full) focusChannel(n - 1);
    } };

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9 && !search.hasFocus()) {
            if (down && e.getRepeatCount() == 0 && num.length() < 5) {
                num.append((char) ('0' + k - KeyEvent.KEYCODE_0));
                numBox.setText(num);
                numBox.setVisibility(VISIBLE);
                numBox.bringToFront();
                if (full) { osd.setText(num); osd.setVisibility(VISIBLE); }
                ui.removeCallbacks(numGo);
                ui.postDelayed(numGo, 1400);
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (down) {
                if (e.getRepeatCount() == 0) { backFromFull = full; if (full) setFull(false); }
                return true;
            }
            if (backFromFull) { backFromFull = false; return true; } // this press only left full screen
            if (search.hasFocus() && search.length() > 0) { search.setText(""); return true; }
            close();
            return true;
        }
        if (full) {
            if (!down) return true;
            switch (k) {
                case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_PAGE_UP: zap(-1); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: zap(1); return true;
                default: showOsd(); return true;
            }
        }
        View f = findFocus();
        if ((f == null || f == this) && down && k >= KeyEvent.KEYCODE_DPAD_UP && k <= KeyEvent.KEYCODE_DPAD_CENTER) {
            focusChannel(Math.max(0, indexIn(shown, playing))); // the focus was lost while a list changed: back to the list
            return true;
        }
        boolean inCh = f != null && f.getParent() == chList, inCat = f != null && f.getParent() == catList;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int toRight = rtl ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        int toLeft = rtl ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
        if (inCh && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            int pos = chList.getChildAdapterPosition(f);
            if (pos < 0 || pos >= shown.length) return true;
            if (down) {
                if (e.getRepeatCount() == 0) okLong = false;
                else if (!okLong && e.getRepeatCount() >= 2) { okLong = true; toggleFav(shown[pos]); }
                return true;
            }
            if (okLong) { okLong = false; return true; }
            if (shown[pos] == playing) setFull(true); else play(shown[pos], true);
            return true;
        }
        if (k == KeyEvent.KEYCODE_MENU && inCh && down) {
            int pos = chList.getChildAdapterPosition(f);
            if (pos >= 0 && pos < shown.length) toggleFav(shown[pos]);
            return true;
        }
        if (down && (inCh || inCat) && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)) {
            RecyclerView rv = inCh ? chList : catList;
            int pos = rv.getChildAdapterPosition(f) + (k == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
            int count = rv.getAdapter().getItemCount();
            if (pos < 0) { if (e.getRepeatCount() == 0) search.requestFocus(); return true; }
            if (pos >= count) return true;
            focusAt(rv, pos);
            return true;
        }
        if (down && inCat && k == toRight) { focusChannel(Math.max(0, indexIn(shown, playing))); return true; }
        if (down && inCh && k == toLeft) { focusAt(catList, catSel); return true; }
        if (down && inCh && k == toRight) { (playing >= 0 ? fullBtn : favBtn).requestFocus(); return true; }
        if (down && (f == favBtn || f == fullBtn) && k == toLeft && f == favBtn) { focusChannel(Math.max(0, indexIn(shown, playing))); return true; }
        if (down && search.hasFocus() && k == KeyEvent.KEYCODE_DPAD_DOWN) { hideKeys(); focusChannel(0); return true; }
        return super.dispatchKeyEvent(e);
    }

    private void focusChannel(int pos) {
        if (shown.length == 0) { focusAt(catList, catSel); return; }
        focusAt(chList, Math.min(pos, shown.length - 1));
    }

    /** Moves the focus to a row, scrolling to it first when it is not drawn yet. */
    private void focusAt(final RecyclerView rv, final int pos) {
        final LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
        View v = lm.findViewByPosition(pos);
        int first = lm.findFirstCompletelyVisibleItemPosition(), last = lm.findLastCompletelyVisibleItemPosition();
        if (v != null && pos > first && pos < last) { v.requestFocus(); return; }
        if (v != null) {
            // keep one row of room above/below the focus while moving through the list
            int h = v.getHeight();
            if (pos >= last) rv.scrollBy(0, Math.max(0, v.getBottom() + h - (rv.getHeight() - rv.getPaddingBottom())));
            else rv.scrollBy(0, Math.min(0, v.getTop() - h - rv.getPaddingTop()));
            v.requestFocus();
            return;
        }
        lm.scrollToPositionWithOffset(pos, rv.getHeight() / 3);
        // focus the row once the list has been drawn at its new place
        rv.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                rv.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                View x = lm.findViewByPosition(pos);
                if (x != null) x.requestFocus();
            }
        });
        rv.requestLayout();
    }

    /** A list is about to be redrawn: keep the focus on the screen itself, not on the search box. */
    private void parkFocus() {
        if (!chList.hasFocus()) return;
        setDescendantFocusability(FOCUS_BEFORE_DESCENDANTS); // take the focus itself, not give it to the first child
        requestFocus();
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
    }

    private void hideKeys() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    @Override void close() {
        ui.removeCallbacksAndMessages(null);
        host.stop();
        removeView(videoBox);
        host.closed();
    }

    boolean isFull() { return full; }

    private final Runnable tick = new Runnable() { @Override public void run() {
        clock.setText(new SimpleDateFormat("EEE d MMM  ·  HH:mm", Locale.getDefault()).format(new Date()));
        ui.postDelayed(this, 20000);
    } };

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (changed) post(new Runnable() { @Override public void run() { if (videoBox.getParent() == LiveScreen.this) placeVideo(); } });
    }

    /* ---------- rows ---------- */
    private final class CatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return cats.size(); }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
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
            // the channels change only when OK is pressed on a category (moving through the list does not)
            row.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = catList.getChildAdapterPosition(v);
                search.setText(""); showCat(pos); focusChannel(0);
            } });
            return new RecyclerView.ViewHolder(row) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            LinearLayout row = (LinearLayout) h.itemView;
            Cat c = cats.get(i);
            boolean sel = i == catSel && query.isEmpty();
            TextView name = (TextView) row.getChildAt(0), cnt = (TextView) row.getChildAt(1);
            name.setText(c.key.equals("fav") ? "\u2665  " + c.name : c.key.equals("recent") ? "\u21BA  " + c.name : c.name);
            name.setTextColor(sel ? acc : ink);
            name.setTypeface(Fonts.of(sel));
            cnt.setText(String.valueOf(c.count));
            cnt.setTextColor(sel ? acc : muted);
            row.setSelected(sel);
        }
    }

    private final class ChAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return shown.length; }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
            Context c = p.getContext();
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(8), 0, px(12), 0);
            row.setFocusable(true);
            row.setBackground(rowBg());
            TextView no = text(c, "", 12.5f, muted, false);
            no.setGravity(Gravity.CENTER); no.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
            row.addView(no, new LinearLayout.LayoutParams(px(46), -2));
            ImageView logo = new ImageView(c);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logo.setBackground(box(panel2, 0, 7, 0, 0));
            logo.setPadding(px(3), px(3), px(3), px(3));
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(px(40), px(30));
            llp.setMarginEnd(px(10));
            row.addView(logo, llp);
            TextView name = text(c, "", 14.5f, ink, false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView heart = text(c, "\u2665", 13, 0xFFFF7A9A, false);
            heart.setPadding(px(6), 0, 0, 0);
            row.addView(heart, new LinearLayout.LayoutParams(-2, -2));
            row.setLayoutParams(new RecyclerView.LayoutParams(-1, px(42)));
            row.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                int pos = chList.getChildAdapterPosition(v);
                if (pos < 0 || pos >= shown.length) return;
                if (shown[pos] == playing) setFull(true); else play(shown[pos], false);
            } });
            return new RecyclerView.ViewHolder(row) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            LinearLayout row = (LinearLayout) h.itemView;
            int k = shown[i];
            boolean cur = k == playing;
            ((TextView) row.getChildAt(0)).setText(String.valueOf(k + 1));
            Logos.show((ImageView) row.getChildAt(1), d.logo[k], px(40));
            TextView name = (TextView) row.getChildAt(2);
            name.setText(d.name[k]);
            name.setTextColor(cur ? acc : ink);
            name.setTypeface(Fonts.of(cur));
            row.getChildAt(3).setVisibility(favs.contains(d.id[k]) ? VISIBLE : GONE);
            row.setSelected(cur);
        }
    }

    /* ---------- small helpers ---------- */
    private static int indexIn(int[] a, int v) { if (v < 0) return -1; for (int i = 0; i < a.length; i++) if (a[i] == v) return i; return -1; }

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
        t.setTextAlignment(TEXT_ALIGNMENT_VIEW_START); // Latin names still start on the right in Arabic
        return t;
    }

    private RecyclerView list(Context c) {
        RecyclerView rv = new RecyclerView(c);
        rv.setLayoutManager(new LinearLayoutManager(c));
        rv.setHasFixedSize(true);
        rv.setItemAnimator(null);
        rv.setItemViewCacheSize(20);
        rv.setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        rv.setOverScrollMode(OVER_SCROLL_NEVER);
        return rv;
    }

    private TextView button(Context c, String s) {
        TextView b = text(c, s, 13.5f, ink, true);
        b.setGravity(Gravity.CENTER); b.setTextAlignment(TEXT_ALIGNMENT_GRAVITY);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setFocusable(true);
        b.setClickable(true);
        b.setPadding(px(10), 0, px(10), 0);
        b.setBackground(rowBg());
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box(acc, 0, 10, 0, 0));
        st.addState(new int[]{}, box(panel2, line, 10, 1, 0));
        b.setBackground(st);
        b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{on, ink}));
        return b;
    }

    /** Row look: the focus is a coloured frame; the chosen row is lighter. */
    private Drawable rowBg() {
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, box((acc & 0x00FFFFFF) | 0x2E000000, acc, 9, 2, 0));
        st.addState(new int[]{android.R.attr.state_selected}, box(panel2, 0, 9, 0, 0));
        st.addState(new int[]{}, new GradientDrawable());
        return st;
    }

    private Drawable box(int fill, int stroke, float radius, float strokeW, int focusStroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(radius));
        if (strokeW > 0 && stroke != 0) g.setStroke(Math.max(1, px(strokeW)), stroke);
        if (focusStroke == 0) return g;
        GradientDrawable f = new GradientDrawable();
        f.setColor(fill);
        f.setCornerRadius(px(radius));
        f.setStroke(Math.max(1, px(2)), focusStroke);
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, f);
        st.addState(new int[]{}, g);
        return st;
    }
}
