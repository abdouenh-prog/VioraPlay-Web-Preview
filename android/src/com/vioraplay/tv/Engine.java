package com.vioraplay.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The app itself, in Android: the account, the list, the settings, favourites and history, the ads.
 * The screens send what the viewer does (the calls they used to make to the page) and get their data from here.
 */
final class Engine {
    static final String VERSION = "3.2";

    /** What the engine asks of the activity: the screens, the video, the phone. */
    interface Ui {
        Context ctx();
        boolean isTv();
        void home(String json); void homeShow(boolean on);
        /** one section's state on the home (0 faded, 1 loading, 2 loaded), its percent and its line */
        void homePart(int i, int st, int pct, String line);
        void loadShow(String json); void loadHide();
        void login(String json); void loginShow(boolean on); void loginErr(String m);
        void settings(String json); void settingsShow(boolean on);
        void search(String json); void searchShow(boolean on);
        void sheet(String json); void sheetHide();
        void openLive(String cfg); void openVod(String kind, String cfg); void vodInfo(String id, String json);
        void toast(String m); void openOutside(String url); void exit(); void ready();
        void margin(int pm); String pushToken(); void copy(String text);
        void adGo(int seq); void adWait(int seq);
        void busy(boolean on);
        AdsBridge ads(); void houseAd(JSONObject ad, int secs, int skip, Runnable closed); boolean screenOpen();
    }

    final Ui ui;
    private final Context c;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newFixedThreadPool(3);
    private final SharedPreferences p;
    private final File dir;

    JSONObject acct, cfg, S, prog, tmc;
    ArrayList<String> favs, hist, recentQ, seenN;
    Catalog cat = new Catalog();
    String screen = "home";
    boolean appOn, loginOn, loadOn, favMode, busy;

    Engine(Ui ui) {
        this.ui = ui;
        c = ui.ctx();
        p = c.getSharedPreferences("engine", Context.MODE_PRIVATE);
        dir = c.getFilesDir();
        Lang.init(c);
        Net.init(c);
        acct = obj("acct");
        cfg = obj("cfg");
        S = obj("settings");
        if (S == null) S = new JSONObject();
        if (!S.has("lang")) put(S, "lang", "en");
        if (!S.has("theme")) put(S, "theme", "original");
        if (!S.has("autoNext")) put(S, "autoNext", true);
        Lang.cur = S.optString("lang", "en");
        prog = obj("prog"); if (prog == null) prog = new JSONObject();
        tmc = obj("tmc"); if (tmc == null) tmc = new JSONObject();
        favs = list("favs"); hist = list("history"); recentQ = list("recentQ"); seenN = list("seenN");
        if (acct != null && str("user", "").isEmpty()) setStr("user", userOf(acct)); // kept from before: this account's
    }

    /* ================= small helpers ================= */
    static void put(JSONObject o, String k, Object v) { try { o.put(k, v); } catch (Exception ignored) { } }
    static JSONObject o(Object... kv) { JSONObject o = new JSONObject(); for (int i = 0; i + 1 < kv.length; i += 2) put(o, (String) kv[i], kv[i + 1]); return o; }
    static String t(String k, String... kv) { return Lang.t(k, kv); }
    private JSONObject obj(String k) { try { String s = p.getString(k, null); return s == null ? null : new JSONObject(s); } catch (Exception e) { return null; } }
    private ArrayList<String> list(String k) {
        ArrayList<String> l = new ArrayList<>();
        try { JSONArray a = new JSONArray(p.getString(k, "[]")); for (int i = 0; i < a.length(); i++) l.add(a.optString(i)); } catch (Exception ignored) { }
        return l;
    }
    private void save(String k, Object v) {
        SharedPreferences.Editor e = p.edit();
        if (v == null) e.remove(k);
        else if (v instanceof List) e.putString(k, new JSONArray((List<?>) v).toString());
        else e.putString(k, v.toString());
        e.apply();
    }
    void saveS() { save("settings", S); }

    /** what was watched, how far, and the favourites belong to one account (a code, a trial, an own list):
     *  another one on the same device starts with its own, and finds the old one's again when it comes back */
    static String userOf(JSONObject ac) {
        if (ac == null) return "";
        if (ac.optInt("code_id") > 0) return "c" + ac.optInt("code_id");
        if (ac.optBoolean("trial")) return "trial";
        if (!ac.optString("own").isEmpty()) return "o" + Catalog.hash(ac.optString("own"));
        return "d";
    }
    private void userSwitch(JSONObject ac) {
        String now = userOf(ac), was = str("user", "");
        if (now.equals(was)) return;
        if (!was.isEmpty()) { save("history@" + was, hist); save("prog@" + was, prog); save("favs@" + was, favs); }
        hist = list("history@" + now);
        JSONObject pg = obj("prog@" + now); prog = pg == null ? new JSONObject() : pg;
        favs = list("favs@" + now);
        save("history", hist); save("prog", prog); save("favs", favs);
        setStr("user", now);
    }
    String str(String k, String d) { return p.getString("s_" + k, d); }
    void setStr(String k, String v) { p.edit().putString("s_" + k, v).apply(); }
    long num(String k) { return p.getLong("n_" + k, 0); }
    void setNum(String k, long v) { p.edit().putLong("n_" + k, v).apply(); }
    private void post(Runnable r) { h.post(r); }
    private void later(Runnable r, long ms) { h.postDelayed(r, ms); }

    String deviceId() {
        String d = str("device_id", "");
        if (d.isEmpty()) {
            byte[] b = new byte[6];
            new java.security.SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format(Locale.US, "%02X", x));
            d = sb.substring(0, 4) + "-" + sb.substring(4, 8) + "-" + sb.substring(8, 12);
            setStr("device_id", d);
        }
        return d;
    }
    static String model() { return (Build.MANUFACTURER + " " + Build.MODEL).trim(); }
    private String deviceName() { return "VioraPlayer app on Android" + (ui.isTv() ? " TV" : ""); }
    String appName() { return cfg != null && !cfg.optString("app_name").isEmpty() ? cfg.optString("app_name") : "VioraPlayer"; }
    boolean real() { return acct != null && !acct.optBoolean("demo"); }

    /* ================= colours (the theme, or the panel's season) ================= */
    String seasonOn() {
        JSONObject z = cfg == null ? null : cfg.optJSONObject("season");
        if (z == null) return "";
        String th = z.optString("theme");
        if (th.isEmpty() || th.equals("none") || th.equals("halloween")) return "";
        long n = System.currentTimeMillis() / 1000;
        if (z.optLong("from") > 0 && n < z.optLong("from")) return "";
        if (z.optLong("to") > 0 && n > z.optLong("to") + 86400) return "";
        return th;
    }
    String themeNow() {
        String s = seasonOn();
        if (!s.isEmpty()) return s;
        String th = S.optString("theme");
        return th.equals("gold") || th.equals("netflix") || th.equals("ocean") ? th : "original";
    }
    JSONObject cols() {
        String[] v;
        switch (themeNow()) {
            case "gold": v = new String[]{"#0a0a0c", "#151519", "#1d1d23", "#2a2a32", "#f4f4f6", "#9a9aa6", "#f5c542", "#151515"}; break;
            case "netflix": v = new String[]{"#0b0b0b", "#151519", "#1d1d23", "#2a2a32", "#eef6f3", "#9a9aa6", "#e50914", "#ffffff"}; break;
            case "ocean": v = new String[]{"#061019", "#0d1a26", "#132333", "#1e3346", "#eef6f3", "#8ea4a7", "#4cc3ff", "#04121c"}; break;
            case "ramadan": v = new String[]{"#150c30", "#1d1340", "#271a52", "#382a66", "#f3eefc", "#a99fc6", "#f2c14e", "#2a1650"}; break;
            case "newyear": v = new String[]{"#0b0f2a", "#141a3d", "#1b2350", "#2c3570", "#f3f4ff", "#a6acd2", "#f5c542", "#1a1200"}; break;
            default: v = new String[]{"#071015", "#0d191e", "#122229", "#1d3038", "#eef6f3", "#8ea4a7", "#c6f25b", "#06170d"};
        }
        return o("bg", v[0], "panel", v[1], "panel2", v[2], "line", v[3], "ink", v[4], "muted", v[5], "acc", v[6], "on", v[7]);
    }

    /* ================= the list ================= */
    static boolean isAdult(String group) { return group != null && Pattern.compile("(?i)adult|xxx|18\\+|erotic|nsfw").matcher(group).find(); }
    boolean visible(Catalog.Item x) {
        if (!S.optBoolean("parental")) return true;
        Catalog.Item g = x.parent != null ? x.parent : x;
        return !isAdult(g.group);
    }
    int countVisible(List<Catalog.Item> l) { if (!S.optBoolean("parental")) return l.size(); int n = 0; for (Catalog.Item x : l) if (visible(x)) n++; return n; }
    String title(Catalog.Item x) { return x == null ? "" : x.name; }
    static String favId(Catalog.Item x) { return x == null ? "" : x.parent != null ? x.parent.id : x.id; }
    Catalog.Item item(String id) { return cat.byId.get(id); }

    private File plFile() { return new File(dir, "pl.tsv"); }
    private File xsFile() { return new File(dir, "xs.tsv"); }

    /** Reads the kept list into a new catalogue (on a worker thread). */
    private Catalog build() {
        final Catalog k = new Catalog();
        try { if (plFile().exists()) Catalog.readKept(plFile(), new Catalog.Sink() { @Override public void entry(String n, String g, String l, String u) { k.add(n, g, l, u); } }); }
        catch (Exception ignored) { }
        k.doneAdding();
        if (k.xt == null && acct != null) k.xt = Catalog.xtFromGet(acct.optString("own"));
        String xk = str("xsKey", "");
        if (k.xt != null && xk.equals(k.xt[0] + "|" + k.xt[1])) k.addXtSeries(xsFile());
        return k;
    }

    String[] xtCreds() {
        if (acct != null && !acct.optString("own").isEmpty()) { String[] x = Catalog.xtFromGet(acct.optString("own")); if (x != null) return x; }
        return cat.xt;
    }

    /* ================= start ================= */
    void start() {
        int m = (int) num("tvm");
        if (m > 0) ui.margin(m);
        if (acct != null) {
            // the home as it was last time, at once: the kept list is read in the background meanwhile
            // (a TV box that closed the app showed the loading screen again on every return)
            String hj = p.getString("homeJ", "");
            try { if (!hj.isEmpty() && new JSONObject(hj).optInt("total") <= 0) { hj = ""; p.edit().remove("homeJ").apply(); } } // an empty one kept before
            catch (Exception e) { hj = ""; }
            final String lastHome = hj;
            final boolean quick = !lastHome.isEmpty() && plFile().exists();
            if (quick) {
                warming = true;
                appOn = true;
                screen = "home";
                String shown = lastHome;
                try { shown = new JSONObject(lastHome).put("loading", 1).toString(); } catch (Exception ignored) { }
                ui.home(shown); // with a light passing over it until the lists are read
                ui.homeShow(true);
            } else {
                loadOn = true;
                stepsInit("");
                pct = -1;
                paintLoad(t("ldFirst"));
            }
            bg.execute(new Runnable() { @Override public void run() {
                final Catalog k = build();
                post(new Runnable() { @Override public void run() {
                    boolean has = !k.live.isEmpty() || !k.movies.isEmpty() || !k.series.isEmpty();
                    cat = k;
                    Diag.lists(k.live.size(), k.movies.size(), k.series.size());
                    warming = false;
                    enterApp(); // the sections not loaded yet show faded, with their load button
                    if (has && num("ld_series") > 0) afterOpen();
                    Runnable w = waiting; waiting = null;
                    if (w != null) { ui.busy(false); w.run(); }
                } });
            } });
        } else showLogin();
        ui.ready();
        checkAccount();
        h.postDelayed(checker, 120000);
        later(new Runnable() { @Override public void run() { sendDiag(); } }, 8000);
        Diag.sender(new Runnable() { @Override public void run() { sendDiag(); } });
    }

    /** the report of the last hang or close, if there is one, to the panel (from any thread: a hang is sent
     *  from the watch's thread while the screen is stuck) */
    private void sendDiag() {
        final String r = Diag.take();
        if (r == null) return;
        final JSONObject b = o("device_id", deviceId(), "token", real() ? acct.optString("token") : "", "device_name", deviceName(), "report", r, "version", VERSION);
        new Thread(new Runnable() { @Override public void run() { Net.post("diag.php", b); } }, "diag-send").start(); // its own thread: never behind the lists being read
    }

    private final Runnable checker = new Runnable() { @Override public void run() { checkAccount(); h.postDelayed(this, 120000); } };
    void pause() { h.removeCallbacks(checker); }
    void resume() { h.removeCallbacks(checker); h.postDelayed(checker, 5000); }

    /** after the kept list opened: the series of an Xtream line when they are old, and a list older than a day */
    private void afterOpen() {
        if (cat.series.isEmpty() || System.currentTimeMillis() - num("xsAt") > 12 * 3600000L) loadXtSeries(false, null);
    }

    interface Done { void done(boolean ok); }

    /* ================= loading screen ================= */
    private final ArrayList<String[]> steps = new ArrayList<>(); // key, label, state (w/n/d), info
    private int pct = -1;
    private String loadSub = "";

    private void stepsInit(String kind) {
        steps.clear();
        pct = 0;
        String first = kind.equals("code") ? "stCode" : kind.equals("trial") ? "stTrial" : kind.equals("own") ? "stOwn" : null;
        if (first != null) steps.add(new String[]{"acct", first, "n", t("stConn")});
        steps.add(new String[]{"live", "stLive", first == null ? "n" : "w", ""});
        steps.add(new String[]{"movie", "stMovies", "w", ""});
        steps.add(new String[]{"series", "stSeries", "w", ""});
    }
    private void stepSet(String k, String st, String info) {
        for (String[] s : steps) if (s[0].equals(k)) { s[2] = st; if (info != null) s[3] = info; }
        if (st.equals("d")) {
            boolean any = false;
            for (String[] s : steps) if (s[2].equals("n")) any = true;
            if (!any) for (String[] s : steps) if (s[2].equals("w")) { s[2] = "n"; break; }
        }
        paintLoad(null);
    }
    private void paintLoad(String sub) {
        if (!loadOn) return;
        if (sub != null) loadSub = sub;
        JSONArray st = new JSONArray();
        for (String[] s : steps) st.put(o("l", t(s[1]), "st", s[2], "i", s[3].isEmpty() && s[2].equals("n") ? t("stLoading") : s[3]));
        ui.loadShow(o("rtl", false, "col", cols(), "title", t(ui.isTv() ? "ldTitle" : "phLoading"), "foot", t("phFirst"),
                "sub", loadSub.isEmpty() ? t("ldFirst") : loadSub, "pct", pct, "steps", st).toString());
    }
    private void setPct(int v) { pct = Math.max(pct, Math.min(100, v)); }
    private void hideLoad() { if (!loadOn) return; loadOn = false; steps.clear(); pct = -1; loadSub = ""; ui.loadHide(); }

    private final Net.Prog prog_ = new Net.Prog() {
        @Override public void on(final long n, final long tot) {
            post(new Runnable() { @Override public void run() {
                String mb = t("ldMb", "n", String.format(Locale.US, "%.1f", n / 1048576.0));
                if (tot > 0) { setPct((int) Math.min(99, n * 100 / tot)); mb += " / " + String.format(Locale.US, "%.1f", tot / 1048576.0) + " MB"; }
                else pct = -1;
                stepSet("live", "n", mb.split(" / ")[0]);
                paintLoad(mb);
            } });
        }
    };

    /* ================= account ================= */
    private JSONObject base() {
        return o("device_id", deviceId(), "version", VERSION, "platform", "app " + VERSION, "model", model());
    }

    void checkAccount() {
        final boolean r = real();
        final JSONObject b = base();
        put(b, "token", r ? acct.optString("token") : "");
        put(b, "fcm", ui.pushToken());
        bg.execute(new Runnable() { @Override public void run() {
            final Net.Res res = Net.post("check.php", b);
            post(new Runnable() { @Override public void run() {
                if (res.down || res.j == null) return;
                if (!res.j.optBoolean("ok")) { if (r && real() && (res.status == 401 || res.status == 403)) revoked(res.j.optString("error")); return; }
                JSONObject conf = res.j.optJSONObject("config");
                if (r && real()) { merge(acct, res.j, "config", "guest"); save("acct", acct); }
                if (conf != null) applyConfig(conf);
                else if (appOn) refresh();
            } });
        } });
    }

    private static void merge(JSONObject into, JSONObject from, String... skip) {
        java.util.Iterator<String> it = from.keys();
        HashSet<String> sk = new HashSet<>(java.util.Arrays.asList(skip));
        while (it.hasNext()) { String k = it.next(); if (!sk.contains(k)) put(into, k, from.opt(k)); }
    }

    void applyConfig(JSONObject conf) {
        String oldAds = cfg == null ? "" : String.valueOf(cfg.optJSONObject("ads"));
        cfg = conf;
        save("cfg", cfg);
        if (loginOn) sendLogin();
        if (appOn) {
            refresh();
            if (!oldAds.equals(String.valueOf(cfg.optJSONObject("ads")))) adsStart();
            later(new Runnable() { @Override public void run() { popNote(); checkUpdate(); } }, 900);
        }
    }

    private void clearAccount() {
        if (str("user", "").isEmpty() && acct != null) setStr("user", userOf(acct)); // what is kept stays with this account
        acct = null;
        save("acct", null); setStr("code", "");
        partsReset();
    }

    void revoked(String err) {
        a_stop();
        clearAccount();
        adsStop();
        appOn = false;
        ui.homeShow(false); ui.settingsShow(false); ui.searchShow(false);
        showLogin();
        actErr(t("err_" + err).equals("err_" + err) ? t("err_signed_out") : t("err_" + err),
                err.equals("trial_ended") || err.equals("device_expired") || err.equals("code_expired"));
    }
    private void a_stop() { /* the activity closes its screens when the account goes */ }

    /** A message on the sign-in screen; for an ended line, the buttons to renew, buy or ask for help. */
    void actErr(String msg, boolean contact) {
        ui.loginErr(msg);
        if (!contact || cfg == null) return;
        final JSONObject cf = cfg;
        JSONArray bt = new JSONArray();
        JSONObject rn = cf.optJSONObject("renew");
        if (rn != null && !rn.optString("link").isEmpty()) bt.put(o("k", "renew", "l", t("renewBtn"), "s", "p"));
        if (!cf.optString("purchase_url").isEmpty()) bt.put(o("k", "buy", "l", t("buy"), "s", rn == null ? "p" : ""));
        if (!cf.optString("support").isEmpty()) bt.put(o("k", "sup", "l", t("support")));
        if (bt.length() == 0) return;
        bt.put(o("k", "x", "l", t("close")));
        sheet(o("icon", "info", "title", msg, "btns", bt), new SheetCb() { @Override public void on(String k, String v) {
            sheetHide();
            if (k.equals("renew")) openLink(cf.optJSONObject("renew").optString("link"));
            else if (k.equals("buy")) openLink(cf.optString("purchase_url"));
            else if (k.equals("sup")) openLink(cf.optString("support"));
        } });
    }

    /* ================= sign in ================= */
    void showLogin() {
        appOn = false;
        loginOn = true;
        sendLogin();
        ui.loginShow(true);
        custWatch();
    }

    private String custPage() {
        String u = cfg == null ? "" : cfg.optString("cust_url");
        return u.isEmpty() ? Net.site + "my/" : u;
    }

    private String qrFor = "", qrBits = "";
    private int qrN;

    void sendLogin() {
        JSONObject cf = cfg == null ? new JSONObject() : cfg;
        boolean code = cf.optBoolean("show_code", true), cust = cf.optBoolean("cust") && code;
        String u = cust ? custPage() : "";
        if (cust && ui.isTv() && !u.equals(qrFor)) {
            try {
                com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter().encode(u, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
                        java.util.Collections.singletonMap(com.google.zxing.EncodeHintType.MARGIN, 0));
                int n = m.getWidth();
                StringBuilder sb = new StringBuilder(n * n);
                for (int r = 0; r < n; r++) for (int k = 0; k < n; k++) sb.append(m.get(k, r) ? '1' : '0');
                qrN = n; qrBits = sb.toString(); qrFor = u;
            } catch (Exception e) { qrN = 0; qrBits = ""; }
        }
        boolean q = cust && u.equals(qrFor) && qrN > 0;
        JSONObject tr = cf.optJSONObject("trial");
        String trial = tr != null && tr.optBoolean("on") && num("trialUsed") == 0
                ? t("trialCardT", "h", tr.optInt("hours") == 24 ? t("trialD") : t("trialH", "n", String.valueOf(tr.optInt("hours")))) : "";
        JSONObject ox = obj("ownXt");
        if (ox == null) ox = new JSONObject();
        JSONObject L = new JSONObject();
        String[][] ks = {{"actH", "actH"}, {"actP", "actTitle"}, {"actPNo", "actTitleNo"}, {"activate", "activate"}, {"connecting", "connecting"}, {"enterCode", "enterCode"},
                {"or", "or"}, {"m3u", "tabM3u"}, {"devBtn", "deviceId"}, {"trialS", "trialCardS"}, {"devId", "deviceId"}, {"qrT", "natQrT"}, {"qrP", "natQrP"},
                {"ownT", "ownT2"}, {"m3uLink", "tabM3u"}, {"xtLogin", "tabXt"}, {"plNamePh", "plNamePh"}, {"xtSrv", "xtSrv"}, {"xtUser", "xtUser"}, {"xtPass", "xtPass"},
                {"ownLoad", "ownLoad"}, {"ownSafe", "ownSafe"}, {"welcome", "phWelcome"}, {"signIn", "phSignIn"}, {"codeTab", "code"}, {"actCode", "phActCode"},
                {"noCode", "phNoCode"}, {"buyOne", "phBuyOne"}, {"demo", "demoBtn"}, {"copied", "copied"}, {"tapCopy", "tapCopy"}};
        for (String[] k : ks) put(L, k[0], t(k[1]));
        put(L, "xt", "Xtream");
        ui.login(o("rtl", false, "col", cols(), "lang", Lang.cur, "code", code, "cust", cust, "m3u", cf.optBoolean("show_own"), "xt", cf.optBoolean("show_xtream"),
                "dev", code && cf.optBoolean("allow_device_activation", true), "trial", trial,
                "qrN", q ? qrN : 0, "qr", q ? qrBits : "", "qrU", q ? u.replaceFirst("^https?://", "").replaceFirst("/$", "") : "",
                "devIdV", deviceId(), "ownName", str("ownName", ""), "ownUrl", str("ownUrl", ""), "xtS", ox.optString("s"), "xtU", ox.optString("u"), "L", L).toString());
    }

    private Runnable custPoll;
    private void custWatch() {
        if (custPoll != null) h.removeCallbacks(custPoll);
        custPoll = null;
        if (cfg == null || !cfg.optBoolean("cust") || !cfg.optBoolean("show_code", true)) return;
        custPoll = new Runnable() { @Override public void run() {
            if (!loginOn || custPoll != this) return;
            if (!busy && !loadOn) bg.execute(new Runnable() { @Override public void run() {
                Net.Res r = Net.post("my.php", o("action", "poll", "device_id", deviceId()));
                if (r.j != null && r.j.optBoolean("linked")) post(new Runnable() { @Override public void run() { if (loginOn && !busy) activate(null); } });
            } });
            h.postDelayed(this, 6000);
        } };
        h.postDelayed(custPoll, 6000);
    }

    /** nativeLogin(ev, a) */
    void onLogin(String ev, String a) {
        switch (ev) {
            case "code": activate(a); break;
            case "dev": activate(null); break;
            case "trial": startTrial(); break;
            case "lang": setLang(a); sendLogin(); break;
            case "buy": openLink(custPage()); break;
            case "copy": ui.copy(deviceId()); ui.toast(t("copied")); break;
            case "own": try { doOwn(new JSONObject(a)); } catch (Exception ignored) { } break;
        }
    }

    void setLang(String l) {
        if (l == null || l.isEmpty() || l.equals(Lang.cur)) return;
        Lang.cur = l; put(S, "lang", l); saveS();
        tmcLang();
        if (appOn) refresh();
    }

    /** a code (6 digits), or null for "by Device ID" */
    void activate(final String code) {
        if (busy) return;
        final boolean byDev = code == null;
        if (!byDev && !code.matches("\\d{5,6}")) { ui.loginErr(t("enterCode")); return; }
        busy = true;
        // no loading screen: the login keeps its "connecting" button until the home opens
        final JSONObject b = base();
        put(b, "code", byDev ? "" : code);
        put(b, "device_name", deviceName());
        bg.execute(new Runnable() { @Override public void run() {
            final Net.Res r = Net.post("activate.php", b);
            post(new Runnable() { @Override public void run() {
                if (r.down || r.j == null) { busy = false; hideLoad(); sendLogin(); ui.loginErr(t("serverDown")); return; }
                if (!r.j.optBoolean("ok")) {
                    busy = false; hideLoad();
                    String e = r.j.optString("error");
                    sendLogin();
                    ui.loginErr(t("err_" + e) + (byDev && e.equals("device_unknown") ? " " + deviceId() : ""));
                    return;
                }
                JSONObject conf = r.j.optJSONObject("config");
                JSONObject ac = new JSONObject();
                merge(ac, r.j, "config");
                put(ac, "demo", false);
                stepSet("acct", "d", daysOf(ac) == null ? t("stUnl") : t("stDays", "n", String.valueOf(daysOf(ac))));
                if (conf != null) { cfg = conf; save("cfg", cfg); }
                userSwitch(ac);
                acct = ac; save("acct", acct); setStr("code", byDev ? "" : code);
                partsReset();
                // the code is good: the home opens at once, each section is loaded when it is pressed
                busy = false;
                enterApp();
                ui.toast(t("ldPick"));
            } });
        } });
    }

    static Integer daysOf(JSONObject a) {
        if (a == null || a.optLong("expires_at") <= 0) return null;
        return (int) Math.max(0, Math.ceil((a.optLong("expires_at") * 1000 - System.currentTimeMillis()) / 864e5));
    }

    void startTrial() {
        final JSONObject tr = cfg == null ? null : cfg.optJSONObject("trial");
        if (tr != null && tr.optBoolean("phone")) {
            sheet(o("title", t("trialT"), "body", t("trialP"), "input", o("kind", "tel", "max", 20, "ph", t("trialPh")),
                    "btns", new JSONArray().put(o("k", "go", "l", t("trialGo"), "s", "p")).put(o("k", "x", "l", t("close")))), new SheetCb() { @Override public void on(String k, String v) {
                if (!k.equals("go")) { sheetHide(); ui.loginErr(""); return; }
                if (v.replaceAll("\\D", "").length() < 8) { ui.toast(t("err_bad_phone")); return; }
                sheetHide();
                doTrial(v);
            } });
            return;
        }
        doTrial("");
    }

    private void doTrial(String phone) {
        if (busy) return;
        busy = true;
        final JSONObject b = base();
        put(b, "device_name", deviceName()); put(b, "phone", phone); put(b, "via", "");
        bg.execute(new Runnable() { @Override public void run() {
            final Net.Res r = Net.post("trial.php", b);
            post(new Runnable() { @Override public void run() {
                if (r.down || r.j == null) { busy = false; hideLoad(); ui.loginErr(t("serverDown")); return; }
                if (!r.j.optBoolean("ok")) {
                    busy = false; hideLoad();
                    String e = r.j.optString("error");
                    if (e.equals("trial_used") || e.equals("already_active")) { setNum("trialUsed", 1); sendLogin(); }
                    actErr(t("err_" + e), e.equals("trial_used") || e.equals("trial_limit") || e.equals("trial_unavailable") || e.equals("trial_off"));
                    return;
                }
                setNum("trialUsed", 1);
                JSONObject conf = r.j.optJSONObject("config");
                JSONObject ac = new JSONObject();
                merge(ac, r.j, "config", "trial");
                put(ac, "demo", false); put(ac, "trial", true);
                Integer d = daysOf(ac);
                stepSet("acct", "d", d == null ? "" : t("stDays", "n", String.valueOf(Math.max(1, d))));
                if (conf != null) { cfg = conf; save("cfg", cfg); }
                userSwitch(ac);
                acct = ac; save("acct", acct); setStr("code", "");
                partsReset();
                busy = false; enterApp(); ui.toast(t("trialOk"));
            } });
        } });
    }

    /** the customer's own M3U link, or Xtream login: kept only on this device */
    private void doOwn(JSONObject o) {
        if (busy) return;
        String mode = o.optString("mode").equals("xt") ? "xt" : "m3u", url;
        if (mode.equals("xt")) {
            String sv = o.optString("srv").trim().replaceAll("/+$", ""), u = o.optString("user").trim(), pw = o.optString("pass");
            if (sv.isEmpty() || u.isEmpty() || pw.isEmpty()) { ui.loginErr(t("xtBad")); return; }
            if (!sv.matches("(?i)^https?://.*")) sv = "http://" + sv;
            save("ownXt", o("s", sv, "u", u));
            try { url = sv + "/get.php?username=" + java.net.URLEncoder.encode(u, "UTF-8") + "&password=" + java.net.URLEncoder.encode(pw, "UTF-8") + "&type=m3u_plus&output=ts"; }
            catch (Exception e) { return; }
        } else url = o.optString("url").trim();
        if (!url.matches("(?i)^https?://[^\\s/]+\\.[^\\s]+$") && !url.matches("(?i)^https?://[\\d.:]+(/\\S*)?$")) { ui.loginErr(t("ownBad")); return; }
        final String nm = o.optString("name").trim().length() > 40 ? o.optString("name").trim().substring(0, 40) : o.optString("name").trim();
        final JSONObject prev = acct;
        final String fu = url, fm = mode;
        acct = o("demo", true, "own", url, "name", nm.isEmpty() ? t("ownName") : nm);
        busy = true;
        final JSONObject ac = acct;
        partBg.execute(new Runnable() { @Override public void run() {
            boolean ok = quickCheck(fu);
            boolean whole = false;
            if (!ok) { // the phone could not look at it quickly: the whole list, through our server too
                File tmp = new File(dir, "dlp.m3u");
                tmp.delete();
                ok = fetchOwn(fu, tmp);
                whole = ok;
                if (!ok) tmp.delete();
            }
            final boolean fok = ok, fw = whole;
            post(new Runnable() { @Override public void run() {
                busy = false;
                if (!fok) { acct = prev; hideLoad(); ui.loginErr(t("ownFail")); return; }
                partsReset();
                userSwitch(ac);
                acct = ac;
                if (fw && new File(dir, "dlp.m3u").renameTo(rawFile())) setStr("rawFor", rawFor(ac)); // the first section then loads at once
                save("acct", acct); setStr("code", ""); setStr("ownUrl", fm.equals("m3u") ? fu : ""); setStr("ownName", nm);
                enterApp();
                ui.toast(t("ldPick"));
            } });
        } });
    }

    /* ================= one section at a time ================= */
    // Each section (channels, films, series) is loaded when the user asks for it: faded until then, then coloured
    // as it loads. One download of the list serves all three for half an hour (raw.m3u), so loading a second
    // section soon after is quick.
    static final String[] PARTS = {"live", "movie", "series"};
    private final int[] partSt = new int[3]; // 1 while it loads
    private final int[] partPc = new int[3], partCap = new int[3];
    private final ExecutorService partBg = Executors.newSingleThreadExecutor(); // one at a time: one file, one download
    private File rawFile() { return new File(dir, "raw.m3u"); }
    private String rawFor(JSONObject ac) { return ac == null ? "" : Catalog.hash(ac.optString("token") + "|" + ac.optString("own")); }

    private List<Catalog.Item> partList(int i) { return i == 0 ? cat.live : i == 1 ? cat.movies : cat.series; }
    private boolean demoOnly() { return acct != null && acct.optBoolean("demo") && acct.optString("own").isEmpty(); }
    /** 0 not loaded (faded), 1 loading, 2 loaded */
    int partState(int i) {
        if (partSt[i] == 1) return 1;
        return demoOnly() || num("ld_" + PARTS[i]) > 0 || !partList(i).isEmpty() ? 2 : 0;
    }
    private String partLine(int i) {
        int st = partState(i);
        if (st == 0) return t(ui.isTv() ? "ldOk" : "ldTap");
        if (st == 1) return t("ldPct", "n", String.valueOf(partPc[i]));
        int n = countVisible(partList(i));
        return i == 0 ? t("hCh", "n", Lang.num(n)) : i == 1 ? t("hMv", "n", Lang.num(n)) : t("hSe", "n", Lang.num(n));
    }
    private String partName(int i) { return t(i == 0 ? "liveTv" : i == 1 ? "movies" : "series"); }
    private void partShow(int i) { ui.homePart(i, partState(i), partPc[i], partLine(i)); }
    private void partPct(final int i, final int v) {
        post(new Runnable() { @Override public void run() {
            if (partSt[i] != 1 || v <= partPc[i]) return;
            partPc[i] = Math.min(99, v);
            partShow(i);
        } });
    }
    /** a part with no measure (no size from the server, the series API, the reading) still moves, slower near its cap */
    private final Runnable partTick = new Runnable() { @Override public void run() {
        boolean any = false;
        for (int i = 0; i < 3; i++) if (partSt[i] == 1) {
            any = true;
            int gap = partCap[i] - partPc[i];
            if (gap > 0) { partPc[i] += Math.max(1, gap / 14); partShow(i); }
        }
        if (any) h.postDelayed(this, 450);
    } };
    /** a measured step of a section's load, shown between from and to percent */
    private Net.Prog partProg(final int i, final int from, final int to) {
        return new Net.Prog() { long last; @Override public void on(long n, long tot) {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - last < 150) return;
            last = now;
            double f = tot > 0 ? Math.min(1, n / (double) tot) : 1 - Math.exp(-n / 26e6);
            partPct(i, from + (int) ((to - from) * f));
        } };
    }

    /** the section's load button, or a press on a faded section. Each section loads on its own, from 0:
     *  the download (when the list kept from a moment ago is too old), then the reading of its part of it. */
    void loadPart(final int i) {
        if (acct == null || partSt[i] == 1 || demoOnly()) return;
        partSt[i] = 1; partPc[i] = 0; partCap[i] = 12;
        partShow(i);
        h.removeCallbacks(partTick); h.postDelayed(partTick, 450);
        final JSONObject ac = acct;
        final String[] xpNow = cat.xt != null ? cat.xt : Catalog.xtFromGet(ac.optString("own"));
        final boolean apiSeries = i == 2 && xpNow != null && !cat.hasM3uSeries();
        partBg.execute(new Runnable() { @Override public void run() {
            File raw = rawFile();
            String err = null;
            boolean ok = false, done = false;
            // the series of an Xtream line: straight from its API (the whole list need not be downloaded for them)
            if (apiSeries) {
                post(new Runnable() { @Override public void run() { partCap[i] = 92; } });
                if (fetchXtSeries(xpNow, ac) > 0) { ok = true; done = true; }
                else post(new Runnable() { @Override public void run() { partPc[i] = 0; partCap[i] = 12; partShow(i); } });
            }
            if (!done) {
                boolean fresh = raw.exists() && System.currentTimeMillis() - raw.lastModified() < 30 * 60000L && rawFor(ac).equals(str("rawFor", ""));
                // with a list kept from a moment ago only the reading is left: it fills the whole bar
                final int readFrom = fresh ? 0 : 60, readTo = i == 2 ? (fresh ? 80 : 88) : 97;
                if (!fresh) {
                    raw.delete();
                    File tmp = new File(dir, "dlp.m3u");
                    tmp.delete();
                    String[] e = new String[1];
                    int r = fetchList(ac, tmp, partProg(i, 0, 60), e);
                    if (r < 0) { tmp.delete(); post(new Runnable() { @Override public void run() { partSt[i] = 0; } }); return; } // signed out
                    if (r > 0 && tmp.renameTo(raw)) setStr("rawFor", rawFor(ac));
                    else { tmp.delete(); err = e[0] == null ? t("updFail") : e[0]; }
                }
                post(new Runnable() { @Override public void run() { partCap[i] = readFrom; partPct(i, readFrom); } });
                ok = err == null && keep(raw, PARTS[i], partProg(i, readFrom, readTo));
                // the series of an Xtream line whose list has none: from its API
                if (err == null && i == 2 && lastFresh == 0) {
                    post(new Runnable() { @Override public void run() { partCap[i] = 97; } });
                    String[] xp = xpNow != null ? xpNow : xtOfRaw(raw);
                    if (xp != null && fetchXtSeries(xp, ac) > 0) ok = true;
                }
            }
            final boolean fok = ok;
            final String fer = err;
            post(new Runnable() { @Override public void run() { partCap[i] = 99; partPct(i, 98); } });
            final Catalog k = build();
            post(new Runnable() { @Override public void run() {
                partSt[i] = 0;
                if (acct != ac) return;
                cat = k;
                Diag.lists(k.live.size(), k.movies.size(), k.series.size());
                if (fer == null) { // got the list: the section is loaded, even when the line has none of it
                    setNum("ld_" + PARTS[i], 1); setNum("plAt_" + PARTS[i], System.currentTimeMillis());
                    if (!fok && partList(i).isEmpty()) ui.toast(t(i == 1 ? "noMovies" : i == 2 ? "noSeries" : "noCh"));
                } else ui.toast(fer);
                refresh();
            } });
        } });
    }

    /** the update button of a loaded section: asked first, in the middle of the screen */
    void askReload(final int i) {
        if (partSt[i] == 1) return;
        if (partState(i) == 0) { loadPart(i); return; }
        String nm = partName(i);
        sheet(o("icon", "sync", "title", t("rlT", "w", nm), "body", t("rlQ", "w", nm),
                "btns", new JSONArray().put(o("k", "no", "l", t("no"))).put(o("k", "yes", "l", t("yes"), "s", "p"))), new SheetCb() { @Override public void on(String k, String v) {
            sheetHide();
            if (k.equals("yes")) { rawFile().delete(); loadPart(i); } // a reload always asks the server again
        } });
    }

    /** the first Xtream channel link in a downloaded list: the line's server, user and password (kept in memory only) */
    private static String[] xtOfRaw(File raw) {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(raw), "UTF-8"), 1 << 16);
            try {
                String line; int n = 0;
                while ((line = r.readLine()) != null && n++ < 200000) {
                    line = line.trim();
                    if (line.startsWith("#") || line.isEmpty()) continue;
                    String[] x = Catalog.xtFromUrl(line);
                    if (x != null) return x;
                }
            } finally { r.close(); }
        } catch (Exception ignored) { }
        return null;
    }

    /** the list from the server (a code) or from the customer's own link: 1 got it, 0 not (err[0] says why), -1 signed out */
    private int fetchList(JSONObject ac, File tmp, Net.Prog pr, String[] err) {
        if (ac.optBoolean("demo")) {
            String own = ac.optString("own");
            boolean got = !own.isEmpty() && fetchOwn(own, tmp, pr);
            if (!got) err[0] = t("unreach", "w", t("saved"));
            return got ? 1 : 0;
        }
        JSONObject b = o("token", ac.optString("token"), "device_id", deviceId(), "app", 1, "nf", 1);
        Net.Res r = Net.post("playlist.php", b, tmp, pr);
        if (r.j != null && !r.j.optBoolean("ok")) {
            if (!r.j.optString("src").isEmpty()) return fetchOwn(r.j.optString("src"), tmp, pr) ? 1 : 0;
            if (r.status == 401 || r.status == 403) {
                final String e = r.j.optString("error");
                post(new Runnable() { @Override public void run() { hideLoad(); revoked(e); } });
                return -1;
            }
            err[0] = t("err_" + r.j.optString("error"));
            return 0;
        }
        if (r.down) { err[0] = t("unreach", "w", t("saved")); return 0; }
        return Catalog.looksM3u(tmp) ? 1 : 0;
    }

    /** a quick look that a link answers with a list (its first bytes), or that an Xtream login is accepted */
    private static boolean quickCheck(String url) {
        String[] xp = Catalog.xtFromGet(url);
        if (xp != null) {
            try {
                JSONObject j = new JSONObject(Net.getText(xp[0] + "/player_api.php?username=" + enc(xp[1]) + "&password=" + enc(xp[2]), 20000));
                JSONObject ui = j.optJSONObject("user_info");
                if (ui != null && ui.optInt("auth") == 1) return true;
            } catch (Exception ignored) { }
        }
        java.net.HttpURLConnection c = null;
        try {
            c = Net.openOutside(url, 15000, 20000);
            java.io.InputStream in = c.getInputStream();
            byte[] b = new byte[512];
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            return new String(b, 0, n, "UTF-8").replace("\uFEFF", "").trim().startsWith("#EXTM3U");
        } catch (Exception e) { return false; }
        finally { if (c != null) c.disconnect(); }
    }

    /** a new account: nothing loaded yet, every section faded */
    private void partsReset() {
        for (String k : PARTS) { setNum("ld_" + k, 0); setNum("plAt_" + k, 0); }
        setNum("plAt", 0);
        plFile().delete(); xsFile().delete(); rawFile().delete(); setStr("xsKey", ""); setStr("rawFor", "");
        p.edit().remove("homeJ").apply();
        cat = new Catalog();
    }

    /* ================= downloading the list ================= */
    /** Downloads the list (all of it, or one part: "live", "movie", "series") and opens it. */
    void sync(final String kind, final Done done) {
        if (acct == null) { done.done(false); return; }
        final JSONObject ac = acct;
        bg.execute(new Runnable() { @Override public void run() {
            File tmp = new File(dir, "dl.m3u");
            tmp.delete();
            boolean got;
            String err = null;
            if (ac.optBoolean("demo")) {
                String own = ac.optString("own");
                got = !own.isEmpty() && fetchOwn(own, tmp);
                if (!got) err = t("unreach", "w", t("saved"));
            } else {
                JSONObject b = o("token", ac.optString("token"), "device_id", deviceId(), "app", 1, "nf", 1);
                Net.Res r = Net.post("playlist.php", b, tmp, prog_);
                if (r.j != null && !r.j.optBoolean("ok")) {
                    if (!r.j.optString("src").isEmpty()) got = fetchOwn(r.j.optString("src"), tmp); // the server could not reach the provider: the phone does
                    else if (r.status == 401 || r.status == 403) {
                        final String e = r.j.optString("error");
                        post(new Runnable() { @Override public void run() { hideLoad(); revoked(e); } });
                        return;
                    } else { got = false; err = t("err_" + r.j.optString("error")); }
                } else if (r.down) { got = false; err = t("unreach", "w", t("saved")); }
                else got = Catalog.looksM3u(tmp);
            }
            if (got) got = keep(tmp, kind);
            tmp.delete();
            final boolean ok = got;
            final String er = err;
            final Catalog k = ok ? build() : null;
            post(new Runnable() { @Override public void run() {
                if (!ok) {
                    if (er != null && !loadOn) ui.toast(er);
                    if (cat.live.isEmpty() && cat.movies.isEmpty()) { Catalog kk = cat; cat = kk; }
                    done.done(false);
                    return;
                }
                cat = k;
                Diag.lists(k.live.size(), k.movies.size(), k.series.size());
                long now = System.currentTimeMillis();
                if (kind == null) { setNum("plAt", now); setNum("plAt_live", 0); setNum("plAt_movie", 0); setNum("plAt_series", 0); }
                else setNum("plAt_" + kind, now);
                stepsDone(done);
            } });
        } });
    }

    /** the counts tick off one by one; the series of an Xtream line are asked for (25 s at most) */
    private void stepsDone(final Done done) {
        if (!loadOn) { if (cat.series.isEmpty()) loadXtSeries(true, null); refresh(); done.done(true); return; }
        boolean hasA = false;
        for (String[] s : steps) if (s[0].equals("acct") && !s[2].equals("d")) hasA = true;
        if (hasA) { String hs = ""; try { if (acct != null && !acct.optString("own").isEmpty()) hs = new java.net.URL(acct.optString("own")).getHost(); } catch (Exception ignored) { } stepSet("acct", "d", hs); }
        setPct(80);
        stepSet("live", "d", t("stCh", "n", Lang.num(cat.live.size())));
        later(new Runnable() { @Override public void run() {
            setPct(90);
            int m = cat.movies.size();
            stepSet("movie", "d", m > 0 ? t("stMv", "n", Lang.num(m)) : t("stNone"));
            final Runnable fin = new Runnable() { boolean once; @Override public void run() {
                if (once) return; once = true;
                setPct(100);
                int se = cat.series.size();
                stepSet("series", "d", se > 0 ? t("stSe", "n", Lang.num(se)) : t("stNone"));
                later(new Runnable() { @Override public void run() { done.done(true); } }, 200);
            } };
            if (cat.series.isEmpty() && xtCreds() != null) {
                stepSet("series", "n", t("stLoading"));
                loadXtSeries(true, new Done() { @Override public void done(boolean ok) { fin.run(); } });
                later(fin, 25000);
            } else later(fin, 180);
        } }, 180);
    }

    /** the downloaded M3U → the kept list (for one part: the other parts are kept as they were) */
    private boolean keep(File m3u, final String kind) { return keep(m3u, kind, null); }
    private int lastFresh; // how many of the asked kind the last keep() found
    private boolean keep(File m3u, final String kind, Net.Prog pr) {
        File nw = new File(dir, "pl.new");
        try {
            final Catalog.Writer w = new Catalog.Writer(nw);
            final int want = kind == null ? -1 : kind.equals("movie") ? Catalog.MOVIE : kind.equals("series") ? Catalog.SERIES : Catalog.LIVE;
            final int[] fresh = {0}, old = {0};
            if (want >= 0 && plFile().exists()) Catalog.readKept(plFile(), new Catalog.Sink() { @Override public void entry(String n, String g, String l, String u) {
                if (Catalog.SEED.equals(g)) return; // written again below
                if (Catalog.kindOfUrl(u) != want) w.entry(n, g, l, u); else old[0]++;
            } });
            final String[] seed = {null};
            lastFresh = 0;
            Catalog.parseM3u(m3u, new Catalog.Sink() { @Override public void entry(String n, String g, String l, String u) {
                if (seed[0] == null && Catalog.kindOfUrl(u) == Catalog.LIVE && Catalog.xtFromUrl(u) != null) seed[0] = u;
                if (want >= 0 && Catalog.kindOfUrl(u) != want) return;
                w.entry(n, g, l, u); fresh[0]++;
            } }, pr);
            // films or series without the channels: one channel link is kept, hidden, for the line's Xtream details
            if (seed[0] != null && want != Catalog.LIVE) w.entry("", Catalog.SEED, "", seed[0]);
            w.close();
            lastFresh = fresh[0];
            if (w.n == 0 || want >= 0 && fresh[0] == 0 && old[0] > 0) { nw.delete(); return false; }
            plFile().delete();
            return nw.renameTo(plFile());
        } catch (Exception e) { nw.delete(); return false; }
    }

    /** the customer's own list: from the phone first (the M3U, then the Xtream API), then through our server */
    private boolean fetchOwn(String url, File out) { return fetchOwn(url, out, prog_); }
    private boolean fetchOwn(String url, File out, Net.Prog pr) {
        if (Net.fetchTo(url, out, pr) && Catalog.looksM3u(out)) return true;
        String[] xp = Catalog.xtFromGet(url);
        if (xp != null && xtApiM3u(xp, out)) return true;
        Net.Res r = Net.post("m3u.php", o("url", url, "device_id", deviceId()), out, pr);
        return !r.down && r.j == null && Catalog.looksM3u(out);
    }

    private static String enc(String s) { try { return java.net.URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; } }
    private static String papi(String[] xp, String action) { return xp[0] + "/player_api.php?username=" + enc(xp[1]) + "&password=" + enc(xp[2]) + "&action=" + action; }

    private static java.util.HashMap<String, String> catsOf(String[] xp, String action) {
        java.util.HashMap<String, String> m = new java.util.HashMap<>();
        try {
            JSONArray a = new JSONArray(Net.getText(papi(xp, action), 60000));
            for (int i = 0; i < a.length(); i++) { JSONObject c = a.optJSONObject(i); if (c != null) m.put(c.optString("category_id"), c.optString("category_name")); }
        } catch (Exception ignored) { }
        return m;
    }

    /** an Xtream line whose M3U download is switched off: the live channels and films from its API, as an M3U */
    private boolean xtApiM3u(String[] xp, File out) {
        try {
            java.io.Writer w = new java.io.BufferedWriter(new java.io.OutputStreamWriter(new java.io.FileOutputStream(out), "UTF-8"), 1 << 16);
            w.write("#EXTM3U\n");
            int n = 0;
            for (int pass = 0; pass < 2; pass++) {
                boolean lv = pass == 0;
                java.util.HashMap<String, String> cm = catsOf(xp, lv ? "get_live_categories" : "get_vod_categories");
                java.net.HttpURLConnection c;
                try { c = Net.openOutside(papi(xp, lv ? "get_live_streams" : "get_vod_streams"), 20000, 120000); } catch (Exception e) { continue; }
                android.util.JsonReader jr = new android.util.JsonReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
                jr.setLenient(true);
                try {
                    if (jr.peek() != android.util.JsonToken.BEGIN_ARRAY) continue;
                    jr.beginArray();
                    while (jr.hasNext()) {
                        if (jr.peek() != android.util.JsonToken.BEGIN_OBJECT) { jr.skipValue(); continue; }
                        String sid = "", name = "", icon = "", catId = "", ext = "mp4";
                        jr.beginObject();
                        while (jr.hasNext()) {
                            String k = jr.nextName();
                            android.util.JsonToken tk = jr.peek();
                            if (tk == android.util.JsonToken.NULL) { jr.nextNull(); continue; }
                            if (tk == android.util.JsonToken.BEGIN_ARRAY || tk == android.util.JsonToken.BEGIN_OBJECT) { jr.skipValue(); continue; }
                            String v = jr.nextString();
                            if (k.equals("stream_id")) sid = v; else if (k.equals("name")) name = v; else if (k.equals("stream_icon")) icon = v;
                            else if (k.equals("category_id")) catId = v; else if (k.equals("container_extension")) ext = v.replaceAll("[^a-zA-Z0-9]", "");
                        }
                        jr.endObject();
                        int id;
                        try { id = (int) Double.parseDouble(sid); } catch (Exception e) { continue; }
                        String g = cm.get(catId);
                        w.write("#EXTINF:-1 tvg-logo=\"" + q(icon) + "\" group-title=\"" + q(g == null ? "" : g) + "\"," + q(name) + "\n");
                        w.write(xp[0] + (lv ? "/live/" : "/movie/") + enc(xp[1]) + "/" + enc(xp[2]) + "/" + id + (lv ? ".ts" : "." + (ext.isEmpty() ? "mp4" : ext)) + "\n");
                        n++;
                    }
                } finally { jr.close(); c.disconnect(); }
            }
            w.close();
            return n > 0;
        } catch (Exception e) { return false; }
    }
    private static String q(String s) { return s == null ? "" : s.replaceAll("[\"\\r\\n,]", " ").trim(); }

    /* ================= series of an Xtream line ================= */
    private boolean xsBusy;

    void loadXtSeries(final boolean force, final Done done) {
        final String[] xp = xtCreds();
        if (xp == null || xsBusy || acct == null || cat.hasM3uSeries()) { if (done != null) done.done(false); return; }
        final String key = xp[0] + "|" + xp[1];
        if (!force && key.equals(str("xsKey", "")) && System.currentTimeMillis() - num("xsAt") < 12 * 3600000L && xsFile().exists()) { if (done != null) done.done(true); return; }
        xsBusy = true;
        final JSONObject ac = acct;
        bg.execute(new Runnable() { @Override public void run() {
            final boolean ok = fetchXtSeries(xp, ac) > 0;
            final Catalog k = ok ? build() : null;
            post(new Runnable() { @Override public void run() {
                xsBusy = false;
                if (ok && acct == ac) { cat = k; Diag.lists(k.live.size(), k.movies.size(), k.series.size()); refresh(); }
                if (done != null) done.done(ok);
            } });
        } });
    }

    /** the series list of an Xtream line, kept in xs.tsv: how many (on a worker thread) */
    private int fetchXtSeries(String[] xp, JSONObject ac) {
            final String key = xp[0] + "|" + xp[1];
            File nw = new File(dir, "xs.new");
            int n = 0;
            // from the phone first: it reaches the provider like the player does
            try {
                JSONArray cats = null;
                try { cats = new JSONArray(Net.getText(papi(xp, "get_series_categories"), 60000)); } catch (Exception ignored) { }
                java.net.HttpURLConnection c = Net.openOutside(papi(xp, "get_series"), 20000, 180000);
                try { n = Catalog.writeXtSeries(c.getInputStream(), cats, nw); } finally { c.disconnect(); }
            } catch (Exception ignored) { }
            // then through our server
            if (n == 0 && !ac.optBoolean("demo")) {
                Net.Res r = Net.post("xseries.php", o("token", ac.optString("token"), "device_id", deviceId(), "action", "list", "id", 0));
                JSONObject d = r.j != null && r.j.optBoolean("ok") ? r.j.optJSONObject("data") : null;
                if (d != null && d.optJSONArray("list") != null) {
                    try { n = Catalog.writeXtSeries(new java.io.ByteArrayInputStream(d.optJSONArray("list").toString().getBytes("UTF-8")), d.optJSONArray("cats"), nw); }
                    catch (Exception ignored) { }
                }
            }
            if (n > 0) { xsFile().delete(); nw.renameTo(xsFile()); setStr("xsKey", key); setNum("xsAt", System.currentTimeMillis()); }
            else nw.delete();
            return n;
    }

    /** the seasons and episodes of one show, when it is opened */
    /** a series whose episodes are being asked for: who waits for them (one request, however many ask) */
    private final java.util.HashMap<String, ArrayList<Runnable>> epsWaiting = new java.util.HashMap<>();
    private void xtEpisodes(final Catalog.Item x, final Runnable after0) {
        if (x.xt == 0 || !x.eps.isEmpty()) { after0.run(); return; }
        ArrayList<Runnable> w = epsWaiting.get(x.id);
        if (w != null) { w.add(after0); return; } // asked already (the remote rested on it): this waits for that answer
        final ArrayList<Runnable> waiting = new ArrayList<>();
        waiting.add(after0);
        epsWaiting.put(x.id, waiting);
        final Runnable after = new Runnable() { @Override public void run() {
            epsWaiting.remove(x.id);
            for (Runnable r : waiting) r.run();
        } };
        final String[] xp = xtCreds();
        final JSONObject ac = acct;
        bg.execute(new Runnable() { @Override public void run() {
            JSONObject d = null;
            String[] cr = xp;
            if (xp != null) try { d = new JSONObject(Net.getText(papi(xp, "get_series_info") + "&series_id=" + x.xt, 60000)); } catch (Exception ignored) { }
            if ((d == null || d.optJSONObject("episodes") == null && d.optJSONArray("episodes") == null) && ac != null && !ac.optBoolean("demo")) {
                Net.Res r = Net.post("xseries.php", o("token", ac.optString("token"), "device_id", deviceId(), "action", "info", "id", x.xt));
                if (r.j != null && r.j.optBoolean("ok")) { d = r.j.optJSONObject("data"); cr = new String[]{r.j.optString("base"), r.j.optString("u"), r.j.optString("p")}; }
            }
            final ArrayList<Catalog.Item> eps = new ArrayList<>();
            String plot = "", cover = "";
            if (d != null && cr != null) {
                JSONObject info = d.optJSONObject("info");
                if (info != null) { plot = info.optString("plot"); cover = info.optString("cover"); }
                JSONObject eo = d.optJSONObject("episodes");
                if (eo != null) {
                    ArrayList<String> ks = new ArrayList<>();
                    java.util.Iterator<String> it = eo.keys();
                    while (it.hasNext()) ks.add(it.next());
                    Collections.sort(ks, new java.util.Comparator<String>() { @Override public int compare(String a, String b) { return Integer.compare(toInt(a), toInt(b)); } });
                    for (String sk : ks) {
                        JSONArray arr = eo.optJSONArray(sk);
                        if (arr == null) continue;
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject e = arr.optJSONObject(i);
                            if (e == null || e.optString("id").isEmpty()) continue;
                            Catalog.Item ep = new Catalog.Item();
                            ep.type = Catalog.EPISODE; ep.id = "xe-" + e.optString("id"); ep.parent = x;
                            ep.s = toInt(e.optString("season", sk)); if (ep.s <= 0) ep.s = 1;
                            ep.e = toInt(e.optString("episode_num")); if (ep.e <= 0) ep.e = i + 1;
                            ep.n = eps.size() + 1;
                            ep.name = e.optString("title").trim().replaceFirst("(?i)^.*?S\\d+\\s*E\\d+\\s*[-–:]?\\s*", "").trim();
                            String ext = e.optString("container_extension", "mp4").replaceAll("[^a-zA-Z0-9]", "");
                            ep.url = cr[0] + "/series/" + enc(cr[1]) + "/" + enc(cr[2]) + "/" + e.optString("id") + "." + (ext.isEmpty() ? "mp4" : ext);
                            JSONObject ei = e.optJSONObject("info");
                            if (ei != null) {
                                String im = ei.optString("movie_image");
                                if (im.matches("(?i)^https?://.+")) ep.img = im;
                                ep.secs = ei.optInt("duration_secs");
                                if (ep.secs <= 0) ep.secs = hms(ei.optString("duration"));
                            }
                            eps.add(ep);
                        }
                    }
                }
            }
            final String fp = plot, fc = cover;
            post(new Runnable() { @Override public void run() {
                if (x.eps.isEmpty()) {
                    x.eps.addAll(eps);
                    for (Catalog.Item e : eps) cat.byId.put(e.id, e);
                }
                if (x.plot.isEmpty()) x.plot = fp;
                if (x.logo.isEmpty() && fc.matches("(?i)^https?://.*")) x.logo = fc;
                after.run();
            } });
        } });
    }
    /** "01:02:03" (or "45:10", minutes and seconds) in seconds */
    static int hms(String s) {
        if (s == null || !s.matches("\\d{1,2}(:\\d{1,2}){1,2}")) return 0;
        int v = 0;
        for (String p : s.split(":")) v = v * 60 + Integer.parseInt(p);
        return v;
    }
    static int toInt(String s) { try { return (int) Double.parseDouble(s.trim()); } catch (Exception e) { return 0; } }

    /* ================= the app's screens ================= */
    void enterApp() {
        hideLoad();
        if (loginOn) { loginOn = false; ui.loginShow(false); }
        if (custPoll != null) { h.removeCallbacks(custPoll); custPoll = null; }
        appOn = true;
        screen = "home";
        refresh();
        adsStart();
        later(new Runnable() { @Override public void run() { popNote(); checkUpdate(); } }, 1200);
    }

    void refresh() {
        if (!appOn) return;
        sendHome();
        if (screen.equals("settings")) sendSettings();
        if (screen.equals("search")) sendSearch();
        ui.homeShow(screen.equals("home"));
        ui.settingsShow(screen.equals("settings"));
        ui.searchShow(screen.equals("search"));
    }

    void setScreen(String s) { screen = s; refresh(); }

    /** good morning / afternoon / evening / night, by the hour here */
    private String greet() {
        int hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return t(hr >= 5 && hr < 12 ? "gMorn" : hr < 17 && hr >= 12 ? "gAft" : hr >= 17 && hr < 23 ? "gEve" : "gNight") + " \uD83D\uDC4B";
    }

    String updAgo(int i) { return partState(i) == 2 ? ago(Math.max(num("plAt_" + PARTS[i]), num("plAt"))) : ""; }
    String updAgo() { return ago(num("plAt")); }
    private String ago(long at) {
        if (at == 0) return t("updReady");
        long m = (System.currentTimeMillis() - at) / 60000;
        return m < 1 ? t("updNow") : m < 60 ? t("updMin", "n", "" + m) : m < 1440 ? t("updH", "n", "" + (m / 60)) : t("updD", "n", "" + (m / 1440));
    }

    private String dateOf(long sec) { return new SimpleDateFormat("d MMM yyyy", Lang.locale()).format(new Date(sec * 1000)); }

    private double progOf(String id) {
        JSONObject x = prog.optJSONObject(id);
        return x == null || x.optDouble("d") <= 0 ? 0 : Math.min(1, x.optDouble("t") / x.optDouble("d"));
    }
    String progLeft(String id) {
        JSONObject x = prog.optJSONObject(id);
        if (x == null || x.optDouble("d") <= 0) return "";
        long r = Math.max(0, Math.round((x.optDouble("d") - x.optDouble("t")) / 60));
        return r >= 60 ? t("hLeft", "h", "" + (r / 60), "m", "" + (r % 60)) : t("minLeft", "n", "" + Math.max(1, r));
    }

    /** films and series started and not finished: [item, part watched, episode key or null] */
    private ArrayList<Object[]> contList() {
        ArrayList<Object[]> out = new ArrayList<>();
        for (String id : hist) {
            Catalog.Item x = item(id);
            if (x == null || !visible(x)) continue;
            if (x.type == Catalog.MOVIE) { double pp = progOf(x.id); if (pp > 0.01 && pp < 0.95) out.add(new Object[]{x, pp, null}); }
            else if (x.type == Catalog.SERIES) {
                String best = null; long at = 0;
                java.util.Iterator<String> it = prog.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject e = prog.optJSONObject(k);
                    if (e != null && x.id.equals(e.optString("p")) && progOf(k) < 0.95 && e.optLong("at") >= at) { at = e.optLong("at"); best = k; }
                }
                if (best != null) out.add(new Object[]{x, progOf(best), best});
            }
            if (out.size() >= 10) break;
        }
        return out;
    }

    void sendHome() {
        if (warming) {
            // the lists are still being read: anything that asks for the home now (the account check, a theme)
            // gets the kept one, still with the light passing over it, never one with 0 channels
            String kept = p.getString("homeJ", "");
            if (!kept.isEmpty()) {
                try { ui.home(new JSONObject(kept).put("loading", 1).toString()); } catch (Exception ignored) { }
                return;
            }
        }
        int nL = countVisible(cat.live), nM = countVisible(cat.movies), nS = countVisible(cat.series);
        String ac;
        boolean warn = false;
        Integer dl = daysOf(acct);
        if (acct != null && acct.optBoolean("demo")) ac = !acct.optString("own").isEmpty() ? acct.optString("name", t("ownName")) : t("demoMode");
        else if (acct != null && acct.optBoolean("trial") && acct.optLong("expires_at") > 0) {
            ac = t("trialEnds", "h", "" + Math.max(0, (long) Math.ceil((acct.optLong("expires_at") * 1000 - System.currentTimeMillis()) / 36e5)));
            warn = true;
        } else if (acct != null && acct.optLong("expires_at") > 0) { ac = t("activeEnds", "d", dateOf(acct.optLong("expires_at"))); warn = dl != null && dl <= 7; }
        else ac = t("activeUnl");
        String ann = cfg != null && !cfg.optString("announcement").isEmpty() ? cfg.optString("announcement") : acct != null ? acct.optString("announcement") : "";
        JSONArray cont = new JSONArray();
        for (Object[] cw : contList()) {
            Catalog.Item x = (Catalog.Item) cw[0];
            String sub;
            if (cw[2] != null) { JSONObject e = prog.optJSONObject((String) cw[2]); sub = "S" + Math.max(1, e.optInt("s")) + " · E" + Math.max(1, e.optInt("e")); }
            else sub = progLeft(x.id);
            cont.put(o("id", x.id, "title", title(x), "sub", sub, "poster", x.logo, "p", (int) Math.round((Double) cw[1] * 1000)));
        }
        JSONObject L = o("live", t("liveTv"), "movies", t("movies"), "series", t("series"), "favs", t("favourites"), "play", t("play"), "cont", t("cont"),
                "search", t("search"), "settings", t("settings"), "refresh", t("refresh"), "exitQ", t("exitQ"), "yes", t("yes"), "no", t("no"), "liveTag", t("natLive"),
                "hi", greet(), "ask", t("whatWatch"), "notes", t("notes"));
        JSONObject j = o("rtl", false, "col", cols(), "lang", Lang.cur, "acct", ac, "warn", warn, "ann", ann, "upd", updAgo(),
                "n", new JSONArray().put(nL).put(nM).put(nS),
                "c", new JSONArray().put(partLine(0)).put(partLine(1)).put(partLine(2)),
                "st", new JSONArray().put(partState(0)).put(partState(1)).put(partState(2)),
                "pc", new JSONArray().put(partPc[0]).put(partPc[1]).put(partPc[2]),
                "u", new JSONArray().put(updAgo(0)).put(updAgo(1)).put(updAgo(2)),
                "cont", cont, "L", L, "th", themeNow());
        int unread = 0;
        for (JSONObject n : notes()) if (!seenN.contains(n.optString("id"))) unread++;
        put(j, "unread", unread);
        put(j, "total", nL + nM + nS);
        String hj = j.toString();
        ui.home(hj);
        // kept to be shown at once next time; never an empty one (a list still loading would show 0 channels)
        if (!warming && nL + nM + nS > 0 && !hj.equals(p.getString("homeJ", ""))) p.edit().putString("homeJ", hj).apply();
    }

    private static String join(String sep, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String s : parts) if (s != null && !s.isEmpty()) { if (sb.length() > 0) sb.append(sep); sb.append(s); }
        return sb.toString();
    }

    /** nativeHome(ev, id, a) */
    void onHome(String ev, String id, String a) {
        switch (ev) {
            case "go": go(id); break;
            case "feat": {
                Catalog.Item x = item(id);
                if (x == null) return;
                if ("fav".equals(a)) { toggleFav(id); sendHome(); return; }
                openVod(x.type == Catalog.MOVIE ? "movie" : "series", id, x.type == Catalog.MOVIE);
                break;
            }
            case "cont": { Catalog.Item x = item(id); if (x != null) openVod(x.type == Catalog.MOVIE ? "movie" : "series", id, false); break; }
            case "refresh": { int i = partOf(id); if (i >= 0) askReload(i); else updateAll(); break; }
            case "exit": ui.exit(); break;
        }
    }

    private static int partOf(String id) { return "live".equals(id) ? 0 : "movies".equals(id) || "movie".equals(id) ? 1 : "series".equals(id) ? 2 : -1; }

    void go(String id) {
        int pi = partOf(id);
        if (pi >= 0 && partState(pi) == 0) { loadPart(pi); return; } // faded: it loads
        if (pi >= 0 && partState(pi) == 1) { ui.toast(partLine(pi)); return; }
        switch (id) {
            case "live": if (countVisible(cat.live) == 0) ui.toast(t("noCh")); else openLive(null); break;
            case "movies": if (countVisible(cat.movies) == 0) ui.toast(t("noMovies")); else openVod("movie", null, false); break;
            case "series":
                if (countVisible(cat.series) == 0) {
                    ui.toast(xsBusy ? t("stLoading") : Lang.has("noSeries") ? t("noSeries") : t("noResults"));
                    if (!xsBusy && xtCreds() != null) loadXtSeries(true, null);
                } else openVod("series", null, false);
                break;
            case "favs": favMode = true; setScreen("search"); break;
            case "search": favMode = false; setScreen("search"); break;
            case "settings": setScreen("settings"); break;
            case "notes": openInbox(); break;
            case "home": setScreen("home"); break;
        }
    }

    /** the refresh button: the whole list again, with the loading screen */
    void updateAll() {
        if (acct == null || busy) return;
        busy = true;
        loadOn = true; stepsInit(""); paintLoad(t("ldWait"));
        sync(null, new Done() { @Override public void done(boolean ok) {
            busy = false;
            hideLoad();
            refresh();
            ui.toast(ok ? t("loaded", "n", Lang.num(cat.live.size())) : t("updFail"));
        } });
    }

    /* ---------- favourites and history ---------- */
    void toggleFav(String id) {
        if (id == null || id.isEmpty()) return;
        boolean on = !favs.remove(id);
        if (on) favs.add(0, id);
        save("favs", favs);
        ui.toast(t(on ? "favAdd" : "favDel"));
    }
    void setFav(String id, boolean on) { favs.remove(id); if (on) favs.add(0, id); save("favs", favs); }
    void addHist(String id) {
        if (id == null || id.isEmpty()) return;
        hist.remove(id); hist.add(0, id);
        while (hist.size() > 40) hist.remove(hist.size() - 1);
        save("history", hist);
    }

    private JSONArray idsOf(List<String> l, int type) {
        JSONArray a = new JSONArray();
        for (String id : l) { Catalog.Item x = item(id); if (x != null && x.type == type) a.put(id); }
        return a;
    }

    /* ---------- live TV ---------- */
    private boolean opening;

    void openLive(String openId) { openLive(openId, false); }
    private void openLive(String openId, boolean written) {
        ArrayList<Catalog.Item> ls = new ArrayList<>();
        for (Catalog.Item x : cat.live) if (visible(x)) ls.add(x);
        StringBuilder sig = new StringBuilder();
        for (int i = 0; i < Math.min(50, ls.size()); i++) sig.append(ls.get(i).url).append('|');
        sig.append('#');
        for (int i = Math.max(0, ls.size() - 50); i < ls.size(); i++) sig.append(ls.get(i).url).append('|');
        String ver = ls.size() + ":" + Catalog.hash(sig.toString()) + ":" + num("plAt") + ":" + num("plAt_live") + ":" + (S.optBoolean("parental") ? 1 : 0);
        if (!written && !LiveScreen.ver(c).equals(ver)) {
            // a new list: written in the background, so the screen never stops on a long list
            if (opening) return;
            opening = true;
            ui.busy(true);
            final ArrayList<Catalog.Item> fl = ls;
            final String fv = ver, fo = openId;
            bg.execute(new Runnable() { @Override public void run() {
                StringBuilder sb = new StringBuilder(fl.size() * 120);
                for (Catalog.Item x : fl) sb.append(x.id).append('\t').append(Catalog.clean(x.name)).append('\t').append(Catalog.clean(x.group)).append('\t').append(Catalog.clean(x.logo)).append('\t').append(Catalog.clean(x.url)).append('\n');
                LiveScreen.save(c, fv, sb.toString());
                post(new Runnable() { @Override public void run() { opening = false; ui.busy(false); if (appOn) openLive(fo, true); } });
            } });
            return;
        }
        JSONObject L = o("title", t("liveTv"), "search", t("searchChannels"), "all", t("all"), "fav", t("favourites"), "recent", t("recentCh"), "recentS", t("recentT"),
                "liveTag", t("natLive"), "cats", t("natCatsT"), "catsN", t("natCatsN"), "findCat", t("natFindCat"), "addFav", t("lvFavAdd"), "delFav", t("lvFavDel"),
                "full", t("okFull"), "loading", t("loading"), "err", t("streamErr"), "errD", t("lvErrD"), "none", t("noResults"), "pick", t("pickCh"));
        ui.openLive(o("favs", idsOf(favs, Catalog.LIVE), "recent", idsOf(hist, Catalog.LIVE), "open", openId == null ? "" : openId, "rtl", false, "col", cols(), "L", L).toString());
    }

    /** nativeLive(ev, id, on) */
    void onLive(String ev, String id, int on) {
        if (ev.equals("fav")) setFav(id, on == 1);
        else if (ev.equals("play")) addHist(id);
        else if (ev.equals("close")) later(new Runnable() { @Override public void run() { refresh(); } }, 350);
    }

    /* ---------- films and series ---------- */
    void openVod(String ty, String openId, boolean autoPlay) { openVod(ty, openId, autoPlay, false); }
    private void openVod(String ty, String openId, boolean autoPlay, boolean written) {
        List<Catalog.Item> src = ty.equals("movie") ? cat.movies : cat.series;
        final ArrayList<Catalog.Item> all = new ArrayList<>();
        for (Catalog.Item x : src) if (visible(x)) all.add(x);
        if (all.isEmpty()) { ui.toast(t(ty.equals("movie") ? "noMovies" : "noResults")); return; }
        StringBuilder sig = new StringBuilder();
        for (int i = 0; i < Math.min(40, all.size()); i++) sig.append(all.get(i).id).append('|');
        sig.append('#');
        for (int i = Math.max(0, all.size() - 40); i < all.size(); i++) sig.append(all.get(i).id).append('|');
        String ver = all.size() + ":" + Catalog.hash(sig.toString()) + ":" + Lang.cur + ":" + num("plAt") + ":" + num("plAt_" + ty) + ":" + num("xsAt") + ":r";
        if (!written && !Table.ver(c, ty).equals(ver)) {
            if (opening) return;
            opening = true;
            ui.busy(true);
            final String fty = ty, fv = ver, fo = openId;
            final boolean fa = autoPlay;
            bg.execute(new Runnable() { @Override public void run() {
                Table.begin(c, fty);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < all.size(); i++) {
                    Catalog.Item x = all.get(i);
                    sb.append(x.id).append('\t').append(Catalog.clean(title(x))).append('\t').append(Catalog.clean(x.group)).append('\t').append(Catalog.clean(x.logo)).append('\t')
                      .append(x.year).append('\t').append(x.rating > 0 ? String.format(Locale.US, "%.1f", x.rating) : "").append('\n');
                    if (sb.length() > 1 << 20) { Table.chunk(fty, sb.toString()); sb.setLength(0); }
                }
                Table.chunk(fty, sb.toString());
                Table.end(c, fty, fv);
                post(new Runnable() { @Override public void run() { opening = false; ui.busy(false); if (appOn) openVod(fty, fo, fa, true); } });
            } });
            return;
        }
        int type = ty.equals("movie") ? Catalog.MOVIE : Catalog.SERIES;
        JSONArray cont = new JSONArray();
        for (Object[] cw : contList()) { Catalog.Item x = (Catalog.Item) cw[0]; if (x.type == type) cont.put(new JSONArray().put(x.id).put((int) Math.round((Double) cw[1] * 1000))); }
        boolean mv = ty.equals("movie");
        JSONObject L = o("title", t(mv ? "movies" : "series"), "search", t(mv ? "allMovies" : "allSeries") + "…", "all", t(mv ? "allMovies" : "allSeries"), "fav", t("favourites"), "cont", t("cont"),
                "addFav", t("lvFavAdd"), "delFav", t("lvFavDel"), "play", t("play"), "resume", t("resume"), "loading", t("loading"), "err", t("streamErr"), "errD", t("lvErrD"),
                "none", t("noResults"), "cast", t("cast"), "castT", t("castT"), "castLook", t("castLook"), "castNone", t("castNone"), "castPick", t("castPick"), "castStop", t("castStop"), "castOn", t("castOn"), "director", t(mv ? "director" : "creator"), "season", t("season", "n", "{n}"), "episode", t("episode", "n", "{n}"),
                "episodes", t("episodes"), "more", t("natMore"), "recentS", t("recentT"), "cats", t("natCatsT"), "catsN", t("natCatsN"), "findCat", t("natFindCat"),
                "titles", t(mv ? "pvMovies" : "pvSeries"), "sort", t("pvSort"), "sortNew", t("pvNew"), "sortAz", t("pvAz"), "sortRate", t("pvRate"), "sortYear", t("pvYear"),
                "left", t("minLeft", "n", "{n}"), "mShort", t("mShort"), "contS", t("pvCont"), "fromStart", t("pvStart"), "seasons", t("pvSeasons"), "subs", t("pvSubs"), "audio", t("pvAudio"),
                "fit", t("pvFit"), "speed", t("pvSpeed"), "off", t("pvOff"), "fitFit", t("pvFitFit"), "fitFill", t("pvFitFill"), "fitStretch", t("pvFitStr"),
                "normal", t("pvNormal"), "noTracks", t("pvOne"));
        ui.openVod(ty, o("favs", idsOf(favs, type), "recent", idsOf(hist, type), "cont", cont, "open", openId == null ? "" : openId, "play", autoPlay ? 1 : 0,
                "rtl", false, "autoNext", S.optBoolean("autoNext", true), "col", cols(), "L", L, "inl", inlineAds()).toString());
    }

    /** nativeVod(ev, id, a, b) */
    void onVod(String ev, String id, double a, double b) {
        switch (ev) {
            case "info": info(id); break;
            case "peek": peek(id); break;
            case "fav": setFav(id, a == 1); break;
            case "play": { Catalog.Item x = item(id); if (x != null) addHist(favId(x)); break; }
            case "prog": {
                if (b > 0 && a / b > 0.95) prog.remove(id);
                else if (a > 5) {
                    JSONObject e = o("t", a, "d", b, "at", System.currentTimeMillis());
                    Catalog.Item x = item(id);
                    if (x != null && x.parent != null) { put(e, "p", x.parent.id); put(e, "s", x.s); put(e, "e", x.e); }
                    put(prog, id, e);
                }
                trimProg();
                save("prog", prog);
                break;
            }
            case "close": later(new Runnable() { @Override public void run() { refresh(); } }, 350); break;
        }
    }
    private void trimProg() {
        if (prog.length() <= 400) return;
        ArrayList<String> ks = new ArrayList<>();
        java.util.Iterator<String> it = prog.keys();
        while (it.hasNext()) ks.add(it.next());
        Collections.sort(ks, new java.util.Comparator<String>() { @Override public int compare(String x, String y) {
            return Long.compare(prog.optJSONObject(x).optLong("at"), prog.optJSONObject(y).optLong("at")); } });
        for (int i = 0; i < ks.size() - 400; i++) prog.remove(ks.get(i));
    }

    /* ================= details of a film or a show ================= */
    private String tmKey(Catalog.Item x) { return (x.type == Catalog.SERIES ? "tv" : "mv") + "|" + title(x) + "|" + x.year + "|" + tmLang(x); }
    /** an Arabic film or show (Arabic letters in its name, or an "AR" group tag) gets its story in Arabic; others follow the app's language */
    static String tmLang(Catalog.Item x) {
        String n = x.name == null ? "" : x.name;
        if (n.matches("(?s).*[\\u0600-\\u06FF].*") || n.matches("(?i)^\\W*(AR|ARA|ARAB|ARABIC)\\b.*")) return "ar";
        String g = x.group == null ? "" : x.group;
        if (g.matches("(?s).*[\\u0600-\\u06FF].*") || g.matches("(?i)^\\W*(AR|ARA|ARAB|ARABIC)\\b.*")) return "ar";
        return Lang.cur;
    }
    private void tmSet(String k, JSONObject v) {
        put(v, "at", System.currentTimeMillis());
        put(tmc, k, v);
        if (tmc.length() > 200) {
            ArrayList<String> ks = new ArrayList<>();
            java.util.Iterator<String> it = tmc.keys();
            while (it.hasNext()) ks.add(it.next());
            Collections.sort(ks, new java.util.Comparator<String>() { @Override public int compare(String a, String b) {
                return Long.compare(tmc.optJSONObject(a).optLong("at"), tmc.optJSONObject(b).optLong("at")); } });
            for (int i = 0; i < ks.size() - 200; i++) tmc.remove(ks.get(i));
        }
        save("tmc", tmc);
    }
    private void tmcLang() { /* the details are kept per language: nothing to clear */ }

    /** TMDB (in the app's language), else the provider's own details; worker thread */
    private JSONObject tmFind(Catalog.Item x, JSONObject ac) {
        String k = tmKey(x);
        JSONObject c = tmc.optJSONObject(k);
        if (c != null) return c.optBoolean("found") ? c : null;
        JSONObject j = null;
        if (cfg != null && cfg.optBoolean("tmdb")) j = Net.getJson("tmdb.php?type=" + (x.type == Catalog.SERIES ? "tv" : "movie") + "&q=" + enc(title(x)) + "&y=" + x.year + "&lang=" + tmLang(x), 9000);
        if ((j == null || !j.optBoolean("found")) && x.type == Catalog.MOVIE && ac != null && !ac.optBoolean("demo") && x.url.matches("(?i).*/movie/[^/]+/[^/]+/\\d+\\.\\w+(\\?.*)?$")) {
            Net.Res r = Net.post("xinfo.php", o("token", ac.optString("token"), "device_id", deviceId(), "url", x.url));
            if (r.j != null && r.j.optBoolean("found")) j = r.j;
        }
        if (j != null && j.optBoolean("ok", true)) {
            final JSONObject keep = j.optBoolean("found") ? j : o("found", false);
            final String kk = k;
            post(new Runnable() { @Override public void run() { tmSet(kk, keep); } });
        }
        return j != null && j.optBoolean("found") ? j : null;
    }

    /** names without photos (the provider's details give names only): their photos are asked for by name
     *  (people.php: TMDB, else Wikipedia), put in, kept, and the page is sent again. Runs in the background. */
    private void addPhotos(JSONObject m, final String k, final JSONObject[] tm, final Runnable send) {
        if (m.optBoolean("photos")) return;
        JSONArray names = new JSONArray();
        for (String f : new String[]{"director", "cast"}) {
            JSONArray l = m.optJSONArray(f);
            if (l != null) for (int i = 0; i < l.length() && names.length() < 12; i++) {
                JSONObject d = l.optJSONObject(i);
                if (d != null && d.optString("photo").isEmpty() && !d.optString("name").isEmpty()) names.put(d.optString("name"));
            }
        }
        if (names.length() == 0) return;
        Net.Res r = Net.post("people.php", o("names", names));
        if (r.j == null || !r.j.optBoolean("ok")) return; // asked again next time
        JSONObject ph = r.j.optJSONObject("photos");
        final JSONObject n;
        try { n = new JSONObject(m.toString()); } catch (Exception e) { return; }
        put(n, "photos", true);
        if (ph != null) for (String f : new String[]{"director", "cast"}) {
            JSONArray l = n.optJSONArray(f);
            if (l != null) for (int i = 0; i < l.length(); i++) {
                JSONObject d = l.optJSONObject(i);
                if (d != null && d.optString("photo").isEmpty()) put(d, "photo", ph.optString(d.optString("name")));
            }
        }
        post(new Runnable() { @Override public void run() { tmSet(k, n); tm[0] = n; send.run(); } });
    }

    private JSONArray seasonNames(int tmId, int sn, String lang) {
        String k = "sea|" + tmId + "|" + sn + "|" + lang;
        JSONObject c = tmc.optJSONObject(k);
        if (c != null) return c.optJSONArray("episodes");
        JSONObject j = Net.getJson("tmdb.php?type=tv&id=" + tmId + "&season=" + sn + "&lang=" + lang, 6000);
        if (j == null || !j.optBoolean("ok")) return null;
        final JSONArray eps = j.optJSONArray("episodes") == null ? new JSONArray() : j.optJSONArray("episodes");
        final String kk = k;
        post(new Runnable() { @Override public void run() { tmSet(kk, o("episodes", eps)); } });
        return eps;
    }

    /** A title's page: what the list knows shows at once; the story and cast (TMDB) and a series' episodes
     *  (the provider) are asked for at the same time, and the page fills in as each arrives. */
    void info(final String id) {
        final Catalog.Item x = item(id);
        if (x == null) { ui.vodInfo(id, o("id", id, "fail", 1).toString()); return; }
        final JSONObject ac = acct;
        final boolean ser = x.type == Catalog.SERIES;
        JSONObject kept = tmc.optJSONObject(tmKey(x));
        final JSONObject[] tm = {kept != null && kept.optBoolean("found") ? kept : new JSONObject()};
        final java.util.concurrent.ConcurrentHashMap<Integer, JSONArray> names = new java.util.concurrent.ConcurrentHashMap<>();
        final boolean[] namesAsked = {false};
        final boolean[] epsWait = {ser && x.xt != 0 && x.eps.isEmpty()};
        final Runnable[] send = new Runnable[1];
        send[0] = new Runnable() { @Override public void run() {
            JSONObject j = buildInfo(x, tm[0], new java.util.HashMap<>(names));
            if (epsWait[0]) put(j, "partial", 1); // the episodes are still coming
            ui.vodInfo(id, j.toString());
            // the names of the episodes, per season (TMDB), once the show and its episodes are known
            if (ser && !namesAsked[0] && !x.eps.isEmpty() && tm[0].optInt("id") > 0 && cfg != null && cfg.optBoolean("tmdb")) {
                namesAsked[0] = true;
                final int tid = tm[0].optInt("id");
                java.util.TreeSet<Integer> ss = new java.util.TreeSet<>();
                for (Catalog.Item e : x.eps) ss.add(e.s);
                int n = 0;
                for (final int sn : ss) {
                    if (n++ >= 3) break;
                    bg.execute(new Runnable() { @Override public void run() {
                        JSONArray a = seasonNames(tid, sn, tmLang(x));
                        if (a == null) return;
                        names.put(sn, a);
                        post(new Runnable() { @Override public void run() { send[0].run(); } });
                    } });
                }
            }
        } };
        send[0].run(); // at once
        final String tk = tmKey(x);
        if (kept == null) bg.execute(new Runnable() { @Override public void run() {
            final JSONObject m = tmFind(x, ac);
            if (m == null) return;
            post(new Runnable() { @Override public void run() { tm[0] = m; send[0].run(); } });
            addPhotos(m, tk, tm, send[0]);
        } });
        else if (kept.optBoolean("found")) bg.execute(new Runnable() { @Override public void run() { addPhotos(kept, tk, tm, send[0]); } });
        if (epsWait[0]) xtEpisodes(x, new Runnable() { @Override public void run() { epsWait[0] = false; send[0].run(); } });
    }

    /** made ready before the page is opened: a series' episodes and the title's details, in the background */
    private final java.util.Set<String> peeked = new java.util.HashSet<>();
    private void peek(String id) {
        final Catalog.Item x = item(id);
        if (x == null || !peeked.add(id) || peeked.size() > 300) return;
        if (x.type == Catalog.SERIES && x.xt != 0 && x.eps.isEmpty()) xtEpisodes(x, new Runnable() { @Override public void run() { } });
        if (!tmc.has(tmKey(x))) { final JSONObject ac = acct; bg.execute(new Runnable() { @Override public void run() { tmFind(x, ac); } }); }
    }

    private JSONObject buildInfo(Catalog.Item x, JSONObject m, java.util.HashMap<Integer, JSONArray> names) {
        boolean ser = x.type == Catalog.SERIES;
        int rtm = m.optInt("runtime");
        String rt = rtm > 0 ? (rtm >= 60 ? (rtm / 60) + t("hShort") + " " + (rtm % 60) + t("mShort") : rtm + t("mShort")) : "";
        JSONArray gs = m.optJSONArray("genres");
        String genre = x.group;
        if (gs != null && gs.length() > 0) { genre = gs.optString(0); if (gs.length() > 1) genre += " · " + gs.optString(1); }
        JSONArray cast = m.optJSONArray("cast"), dir = m.optJSONArray("director");
        StringBuilder cs = new StringBuilder(), ds = new StringBuilder();
        JSONArray people = new JSONArray();
        if (dir != null) for (int i = 0; i < Math.min(2, dir.length()); i++) {
            JSONObject d = dir.optJSONObject(i);
            if (ds.length() > 0) ds.append(", ");
            ds.append(d.optString("name"));
            if (i == 0) people.put(o("name", d.optString("name"), "role", t(ser ? "creator" : "director"), "photo", d.optString("photo")));
        }
        if (cast != null) for (int i = 0; i < Math.min(15, cast.length()); i++) {
            JSONObject d = cast.optJSONObject(i);
            if (i < 8) { if (cs.length() > 0) cs.append(", "); cs.append(d.optString("name")); }
            people.put(o("name", d.optString("name"), "role", d.optString("role"), "photo", d.optString("photo")));
        }
        JSONArray seasons = new JSONArray();
        if (ser) {
            java.util.TreeMap<Integer, ArrayList<Catalog.Item>> by = new java.util.TreeMap<>();
            for (Catalog.Item e : x.eps) { ArrayList<Catalog.Item> l = by.get(e.s); if (l == null) by.put(e.s, l = new ArrayList<>()); l.add(e); }
            for (java.util.Map.Entry<Integer, ArrayList<Catalog.Item>> en : by.entrySet()) {
                ArrayList<Catalog.Item> l = en.getValue();
                Collections.sort(l, new java.util.Comparator<Catalog.Item>() { @Override public int compare(Catalog.Item a, Catalog.Item b) { return Integer.compare(a.e, b.e); } });
                JSONArray nm = names.get(en.getKey()), eps = new JSONArray();
                for (Catalog.Item e : l) {
                    String tt = "";
                    if (nm != null) for (int i = 0; i < nm.length(); i++) if (nm.optJSONObject(i).optInt("n") == e.e) { tt = nm.optJSONObject(i).optString("name"); break; }
                    if (tt.isEmpty() && e.id.startsWith("xe-") && !e.name.isEmpty()) tt = e.name;
                    JSONObject pr = prog.optJSONObject(e.id);
                    eps.put(o("id", e.id, "e", e.e, "title", tt, "url", e.url, "t", pr == null ? 0 : pr.optDouble("t"), "d", pr == null ? 0 : pr.optDouble("d"), "img", e.img, "len", e.secs));
                }
                seasons.put(o("s", en.getKey(), "eps", eps));
            }
        }
        JSONObject pr = ser ? null : prog.optJSONObject(x.id);
        String ttl = !m.optString("title").isEmpty() && !Lang.cur.equals("en") ? m.optString("title") : title(x);
        String rating = m.optDouble("rating") > 0 ? String.valueOf(m.optDouble("rating")) : x.rating > 0 ? String.format(Locale.US, "%.1f", x.rating) : "";
        String poster = !x.logo.isEmpty() ? x.logo : m.optString("poster");
        return o("id", x.id, "type", ser ? "series" : "movie", "title", ttl, "year", x.year.isEmpty() ? m.optString("year") : x.year, "genre", genre,
                "rating", rating, "dur", rt, "plot", !m.optString("overview").isEmpty() ? m.optString("overview") : x.plot, "cast", cs.toString(), "director", ds.toString(),
                "people", people, "backdrop", m.optString("backdrop"), "poster", poster, "fav", favs.contains(x.id), "url", ser ? "" : x.url,
                "t", pr == null ? 0 : pr.optDouble("t"), "d", pr == null ? 0 : pr.optDouble("d"), "seasons", seasons);
    }

    /* ================= search and favourites ================= */
    private String lastQ = "";
    private Runnable keepQ;

    void sendSearch() {
        String raw = lastQ.trim(), q = raw.toLowerCase(Locale.ROOT);
        JSONArray rq = new JSONArray();
        for (int i = 0; i < Math.min(8, recentQ.size()); i++) rq.put(recentQ.get(i));
        JSONObject L = o("title", t(favMode ? "favourites" : "search"), "ph", ui.isTv() ? t("natSrchPh") : t("search") + "…", "hint", t("natSrchHint"), "clear", t("clear"), "clearRecent", t("clear"),
                "recent", t("recentSearches"), "start", t(favMode ? "noFavs" : "natSrchStart"), "movies", t("movies"), "series", t("series"), "channels", t("channels"),
                "none", t(favMode ? "noFavs" : "noResults"), "all", t("all"), "typeQ", t("phTypeQ"));
        JSONObject j = o("q", raw, "col", cols(), "lang", Lang.cur, "recent", rq, "L", L, "fav", favMode);
        if (favMode || !q.isEmpty()) {
            ArrayList<Catalog.Item> ch = new ArrayList<>(), mv = new ArrayList<>(), se = new ArrayList<>();
            if (favMode) {
                for (String id : favs) {
                    Catalog.Item x = item(id);
                    if (x == null || !visible(x)) continue;
                    (x.type == Catalog.LIVE ? ch : x.type == Catalog.MOVIE ? mv : x.type == Catalog.SERIES ? se : new ArrayList<Catalog.Item>()).add(x);
                }
            } else {
                // a search over a long list: in the background, so typing never stops; an older search is dropped
                final int seq = ++searchSeq;
                final Catalog k = cat;
                final JSONObject fj = j;
                final String fq = q;
                bg.execute(new Runnable() { @Override public void run() {
                    if (seq != searchSeq) return;
                    final ArrayList<Catalog.Item> c1 = new ArrayList<>(), m1 = new ArrayList<>(), s1 = new ArrayList<>();
                    for (Catalog.Item x : k.live) if (match(x, fq) && visible(x)) c1.add(x);
                    for (Catalog.Item x : k.movies) if (match(x, fq) && visible(x)) m1.add(x);
                    for (Catalog.Item x : k.series) if (match(x, fq) && visible(x)) s1.add(x);
                    if (seq != searchSeq) return;
                    final String out = searchJson(fj, c1, m1, s1, k);
                    post(new Runnable() { @Override public void run() { if (seq == searchSeq && screen.equals("search")) ui.search(out); } });
                } });
                return;
            }
            searchJson(j, ch, mv, se, cat);
        }
        ++searchSeq;
        ui.search(j.toString());
    }
    private volatile int searchSeq;

    private String searchJson(JSONObject j, List<Catalog.Item> ch, List<Catalog.Item> mv, List<Catalog.Item> se, Catalog k) {
        {
            HashMap<Catalog.Item, Integer> no = new HashMap<>();
            for (int i = 0; i < Math.min(favMode ? 300 : 40, ch.size()); i++) no.put(ch.get(i), 0);
            if (!no.isEmpty()) for (int i = 0; i < k.live.size(); i++) if (no.containsKey(k.live.get(i))) no.put(k.live.get(i), i + 1);
            JSONArray a = new JSONArray(), b = new JSONArray(), cc = new JSONArray();
            for (int i = 0; i < Math.min(favMode ? 200 : 30, mv.size()); i++) { Catalog.Item x = mv.get(i); a.put(o("id", x.id, "t", title(x), "s", x.year, "p", x.logo)); }
            for (int i = 0; i < Math.min(favMode ? 200 : 30, se.size()); i++) { Catalog.Item x = se.get(i); b.put(o("id", x.id, "t", title(x), "s", x.year, "p", x.logo)); }
            for (int i = 0; i < Math.min(favMode ? 300 : 40, ch.size()); i++) { Catalog.Item x = ch.get(i); cc.put(o("id", x.id, "t", x.name, "s", x.group, "p", x.logo, "no", String.valueOf(no.get(x)))); }
            put(j, "mv", a); put(j, "se", b); put(j, "ch", cc);
            put(j, "nmv", mv.size()); put(j, "nse", se.size()); put(j, "nch", ch.size());
        }
        return j.toString();
    }
    private static boolean match(Catalog.Item x, String q) {
        return x.name.toLowerCase(Locale.ROOT).contains(q) || x.group.toLowerCase(Locale.ROOT).contains(q);
    }

    /** nativeSrch(ev, a) */
    void onSearch(String ev, final String a) {
        switch (ev) {
            case "q":
                lastQ = a;
                if (keepQ != null) h.removeCallbacks(keepQ);
                if (!a.trim().isEmpty()) {
                    keepQ = new Runnable() { @Override public void run() {
                        String raw = a.trim();
                        for (int i = recentQ.size() - 1; i >= 0; i--) if (recentQ.get(i).equalsIgnoreCase(raw)) recentQ.remove(i);
                        recentQ.add(0, raw);
                        while (recentQ.size() > 8) recentQ.remove(recentQ.size() - 1);
                        save("recentQ", recentQ);
                    } };
                    h.postDelayed(keepQ, 1200);
                }
                sendSearch();
                break;
            case "back": back(); break;
            case "clearRecent": recentQ.clear(); save("recentQ", recentQ); sendSearch(); break;
            case "open": {
                Catalog.Item x = item(a);
                if (x == null) return;
                if (x.type == Catalog.LIVE) openLive(a);
                else openVod(x.type == Catalog.MOVIE ? "movie" : "series", a, false);
                break;
            }
        }
    }

    /** the back key on the engine's own screens (search, settings); true when it was used */
    boolean back() {
        if (sheetCb != null && !sheetLock) { sheetHide(); return true; }
        if (!appOn) return false;
        if (!screen.equals("home")) { favMode = false; setScreen("home"); return true; }
        return false;
    }

    /* ================= settings ================= */
    private static final String[][] LANGS = {{"en", "English"}, {"ar", "العربية"}, {"fr", "Français"}};
    private static final String[][] THEMES = {{"original", "#c6f25b"}, {"gold", "#f5c542"}, {"netflix", "#e50914"}, {"ocean", "#4cc3ff"}};
    private static final String[][] TVM = {{"0", "tvE0"}, {"20", "tvE1"}, {"40", "tvE2"}, {"60", "tvE3"}};

    void sendSettings() {
        boolean demo = acct != null && acct.optBoolean("demo");
        String code = str("code", "");
        Integer dl = daysOf(acct);
        String name = demo ? (!acct.optString("own").isEmpty() ? acct.optString("name", t("ownName")) : t("demoMode"))
                : !code.isEmpty() ? t("code") + " \u2066••••" + code.substring(Math.max(0, code.length() - 2)) + "\u2069" : acct != null && !acct.optString("name").isEmpty() ? acct.optString("name") : t("account");
        String sub = demo ? t(!acct.optString("own").isEmpty() ? "ownName" : "demoMode")
                : acct != null && acct.optLong("expires_at") > 0 ? t("activeEnds", "d", dateOf(acct.optLong("expires_at"))) + (dl != null ? " · " + dl + " " + t("daysLeftS") : "") : t("activeUnl");
        JSONArray tiles = new JSONArray();
        JSONArray lc = new JSONArray();
        String ln = LANGS[0][1];
        for (String[] l : LANGS) { lc.put(o("v", l[0], "l", l[1])); if (l[0].equals(Lang.cur)) ln = l[1]; }
        tiles.put(o("k", "lang", "ic", "globe", "t", t("language"), "v", ln, "ch", lc, "cur", Lang.cur));
        JSONArray tc = new JSONArray();
        for (String[] th : THEMES) tc.put(o("v", th[0], "l", t("th_" + th[0]), "c", th[1]));
        String so = seasonOn();
        String curTh = S.optString("theme").matches("gold|netflix|ocean") ? S.optString("theme") : "original";
        tiles.put(o("k", "theme", "ic", "palette", "t", t("theme"), "v", !so.isEmpty() ? t(so.equals("ramadan") ? "ramadanK" : "newYear") : t("th_" + themeNow()), "ch", tc, "cur", curTh));
        if (ui.isTv()) {
            JSONArray ec = new JSONArray();
            String cm = String.valueOf(num("tvm")), cl = t("tvE0");
            for (String[] e : TVM) { ec.put(o("v", e[0], "l", t(e[1]))); if (e[0].equals(cm)) cl = t(e[1]); }
            tiles.put(o("k", "tvedge", "ic", "edge", "t", t("tvEdge"), "v", cl, "ch", ec, "cur", cm));
        }
        {
            String dv = S.optString("dec").equals("soft") ? "soft" : "auto";
            JSONArray dc = new JSONArray().put(o("v", "auto", "l", t("decAuto"))).put(o("v", "soft", "l", t("decSoft")));
            tiles.put(o("k", "dec", "ic", "chip", "t", t("decT"), "v", t(dv.equals("soft") ? "decSoft" : "decAuto"), "ch", dc, "cur", dv));
        }
        boolean an = S.optBoolean("autoNext", true);
        tiles.put(o("k", "auto", "ic", "next", "t", t("autoNext"), "v", t(an ? "natOn" : "natOff"), "on", an));
        boolean par = S.optBoolean("parental");
        tiles.put(o("k", "par", "ic", "lock", "t", t("parental"), "v", t(par ? "natOn" : "natOff"), "on", par));
        if (acct != null && !acct.optString("own").isEmpty()) {
            String hs = "";
            try { hs = new java.net.URL(acct.optString("own")).getHost(); } catch (Exception ignored) { }
            tiles.put(o("k", "link", "ic", "link", "t", t("myLink"), "v", hs));
        }
        if (cfg != null) {
            int unread = 0;
            for (JSONObject n : notes()) if (!seenN.contains(n.optString("id"))) unread++;
            tiles.put(o("k", "notes", "ic", "bell", "t", t("notes"), "v", unread > 0 ? String.valueOf(unread) : "", "on", unread > 0));
        }
        tiles.put(o("k", "clear", "ic", "trash", "t", t("clearHist")));
        tiles.put(o("k", "help", "ic", "help", "t", t("helpC")));
        tiles.put(o("k", "fb", "ic", "msg", "t", t("feedback")));
        if (cfg != null && !cfg.optString("purchase_url").isEmpty()) tiles.put(o("k", "buy", "ic", "cart", "t", t("buy")));
        tiles.put(o("k", "priv", "ic", "doc", "t", t("privacy")));
        tiles.put(o("k", "about", "ic", "info", "t", t("about"), "v", VERSION));
        ui.settings(o("rtl", false, "col", cols(), "lang", Lang.cur, "acct", o("t", name, "s", sub, "dev", deviceId()), "tiles", tiles,
                "L", o("title", t("settings"), "signOut", t("signOut"), "signQ", t("natSignQ"), "yes", t("yes"), "no", t("no"), "gApp", t("phApp"),
                        "gContent", t("contentG"), "gHelp", t("phHelp"), "devId", t("deviceId"), "copied", t("copied"))).toString());
    }

    /** nativeSet(k, v) */
    void onSet(String k, String v) {
        switch (k) {
            case "back": back(); break;
            case "copy": ui.copy(deviceId()); ui.toast(t("copied")); break;
            case "signout": signOut(); break;
            case "lang": setLang(v); break;
            case "theme": if (v != null && !v.isEmpty()) { put(S, "theme", v); saveS(); refresh(); } break;
            case "tvedge": { int m = toInt(v); setNum("tvm", m); ui.margin(m); sendSettings(); break; }
            case "dec": put(S, "dec", "soft".equals(v) ? "soft" : "auto"); saveS(); sendSettings(); break;
            case "auto": put(S, "autoNext", !S.optBoolean("autoNext", true)); saveS(); sendSettings(); break;
            case "par": parental(); break;
            case "link": if (acct != null) ui.toast(acct.optString("own").replaceAll("(?i)(password=)[^&]*", "$1••••")); break;
            case "clear": hist.clear(); prog = new JSONObject(); save("history", hist); save("prog", prog); ui.toast(t("histCleared")); refresh(); break;
            case "help":
                if (cfg != null && !cfg.optString("support").isEmpty()) openLink(cfg.optString("support"));
                else showInfo("contact", "contactT");
                break;
            case "fb": feedback(); break;
            case "notes": openInbox(); break;
            case "buy": if (cfg != null) openLink(cfg.optString("purchase_url")); break;
            case "priv": showInfo("privacy", "privacyT"); break;
            case "about": showInfo("about", "aboutT"); break;
        }
    }

    void signOut() {
        adsStop();
        clearAccount();
        appOn = false; screen = "home";
        ui.homeShow(false); ui.settingsShow(false); ui.searchShow(false);
        showLogin();
        checkAccount();
    }

    void openLink(String u) {
        if (u == null || u.isEmpty()) return;
        if (u.matches("^\\+?[\\d ]{8,}$")) u = "https://wa.me/" + u.replaceAll("\\D", "");
        ui.openOutside(u);
    }

    private void showInfo(String hd, String def) {
        if (hd.equals("privacy") && cfg != null && cfg.optJSONObject("privacy") != null && !cfg.optJSONObject("privacy").optString("url").isEmpty()) {
            openLink(cfg.optJSONObject("privacy").optString("url"));
            return;
        }
        final String sup = cfg != null && !cfg.optString("support").isEmpty() ? cfg.optString("support") : acct != null ? acct.optString("support") : "";
        boolean link = sup.matches("(?i)^(https?:|mailto:|tel:).*");
        String own = cfg == null ? "" : hd.equals("privacy") ? (cfg.optJSONObject("privacy") == null ? "" : cfg.optJSONObject("privacy").optString("text"))
                : hd.equals("about") ? cfg.optString("about") : hd.equals("contact") ? cfg.optString("contact") : "";
        if (hd.equals("contact") && own.isEmpty() && link) { openLink(sup); return; }
        String txt = !own.isEmpty() ? own : hd.equals("contact") && !sup.isEmpty() ? sup : t(def);
        if (hd.equals("about")) txt += "\n\nVideo: VLC (libVLC, LGPL 2.1) — videolan.org\nFont: IBM Plex Sans Arabic (SIL Open Font License 1.1)";
        JSONArray bt = new JSONArray();
        if (hd.equals("contact") && !own.isEmpty() && link) { bt.put(o("k", "c", "l", t("contact"), "s", "p")); bt.put(o("k", "x", "l", "OK")); }
        else bt.put(o("k", "x", "l", "OK", "s", "p"));
        sheet(o("title", t(hd), "body", txt, "wide", txt.length() > 300, "btns", bt), new SheetCb() { @Override public void on(String k, String v) {
            sheetHide();
            if (k.equals("c")) openLink(sup);
        } });
    }

    private void parental() {
        final boolean setting = !S.optBoolean("parental");
        sheet(o("title", t(setting ? "setPin" : "enterPin"), "input", o("kind", "pin", "max", 4),
                "btns", new JSONArray().put(o("k", "x", "l", t("cancel"))).put(o("k", "ok", "l", t("save"), "s", "p"))), new SheetCb() { @Override public void on(String k, String v) {
            if (!k.equals("ok")) { sheetHide(); return; }
            String pin = v.replaceAll("\\D", "");
            if (pin.length() != 4) { ui.toast(t("pinShort")); return; }
            if (setting) { put(S, "parental", true); put(S, "pin", pin); ui.toast(t("pinSet")); }
            else {
                if (!pin.equals(S.optString("pin"))) { ui.toast(t("wrongPin")); parental(); return; }
                put(S, "parental", false); ui.toast(t("pinOff"));
            }
            saveS(); sheetHide(); refresh();
        } });
    }

    private boolean fbBusy;
    private void feedback() {
        sheet(o("title", t("feedback"), "body", t("feedbackD"), "wide", 1, "input", o("kind", "area", "max", 1000, "ph", t("feedbackPh")),
                "btns", new JSONArray().put(o("k", "x", "l", t("cancel"))).put(o("k", "send", "l", t("send"), "s", "p"))), new SheetCb() { @Override public void on(String k, String v) {
            if (!k.equals("send")) { sheetHide(); return; }
            final String m = v.trim();
            if (m.length() < 2) { ui.toast(t("fbShort")); return; }
            if (fbBusy) return;
            fbBusy = true;
            final JSONObject b = o("device_id", deviceId(), "token", real() ? acct.optString("token") : "", "device_name", deviceName(), "message", m, "version", VERSION);
            bg.execute(new Runnable() { @Override public void run() {
                final Net.Res r = Net.post("feedback.php", b);
                post(new Runnable() { @Override public void run() {
                    fbBusy = false;
                    if (r.j != null && r.j.optBoolean("ok")) { sheetHide(); ui.toast(t("sentThanks")); }
                    else ui.toast(r.down ? t("serverDown") : t("err_" + (r.j == null ? "" : r.j.optString("error"))));
                } });
            } });
        } });
    }

    /* ================= messages from the panel ================= */
    ArrayList<JSONObject> notes() {
        ArrayList<JSONObject> l = new ArrayList<>();
        if (cfg == null) return l;
        JSONArray r = cfg.optJSONArray("replies"), n = cfg.optJSONArray("notifications");
        if (r != null) for (int i = 0; i < r.length(); i++) {
            JSONObject x = r.optJSONObject(i);
            if (x != null) l.add(o("id", "r" + x.optString("id"), "title", t("replyT"), "body", x.optString("reply"), "quote", x.optString("message"), "at", x.optLong("at")));
        }
        if (n != null) for (int i = 0; i < n.length(); i++) { JSONObject x = n.optJSONObject(i); if (x != null) l.add(x); }
        Collections.sort(l, new java.util.Comparator<JSONObject>() { @Override public int compare(JSONObject a, JSONObject b) { return Long.compare(b.optLong("at"), a.optLong("at")); } });
        return l;
    }
    private void markSeen() {
        for (JSONObject x : notes()) if (!seenN.contains(x.optString("id"))) seenN.add(0, x.optString("id"));
        while (seenN.size() > 200) seenN.remove(seenN.size() - 1);
        save("seenN", seenN);
    }
    private void noteSheet(final JSONObject x, final boolean backToList) {
        String nd = new SimpleDateFormat("d MMM, HH:mm", Lang.locale()).format(new Date(x.optLong("at") * 1000));
        String body = join("\n\n", x.optString("quote").isEmpty() ? "" : "« " + x.optString("quote") + " »", x.optString("body"));
        JSONArray bt = new JSONArray();
        if (!x.optString("link").isEmpty()) bt.put(o("k", "open", "l", t("open"), "s", "p"));
        bt.put(o("k", "x", "l", t(backToList ? "natBack" : "close")));
        sheet(o("icon", "bell", "title", x.optString("title", t("notes")), "body", body, "meta", nd, "btns", bt), new SheetCb() { @Override public void on(String k, String v) {
            if (k.equals("open")) { sheetHide(); openLink(x.optString("link")); }
            else if (backToList) openInbox();
            else sheetHide();
        } });
    }
    void openInbox() {
        final ArrayList<JSONObject> l = notes();
        HashSet<String> fresh = new HashSet<>();
        for (JSONObject x : l) if (!seenN.contains(x.optString("id"))) fresh.add(x.optString("id"));
        markSeen();
        JSONArray opts = new JSONArray();
        for (int i = 0; i < Math.min(20, l.size()); i++) {
            JSONObject x = l.get(i);
            String s = !x.optString("title").isEmpty() ? x.optString("title") : x.optString("body");
            opts.put(o("v", x.optString("id"), "l", (fresh.contains(x.optString("id")) ? "● " : "") + (s.length() > 60 ? s.substring(0, 60) : s)));
        }
        sheet(o("title", t("notes"), "body", l.isEmpty() ? t("noNotes") : "", "opts", opts, "btns", new JSONArray().put(o("k", "x", "l", t("close")))), new SheetCb() { @Override public void on(String k, String v) {
            if (k.equals("opt")) { for (JSONObject x : l) if (x.optString("id").equals(v)) { noteSheet(x, true); return; } }
            else sheetHide();
        } });
        if (screen.equals("settings")) sendSettings();
        if (!ui.isTv()) sendHome();
    }
    void popNote() {
        if (!appOn || sheetCb != null || adOn || ui.screenOpen()) return;
        for (JSONObject x : notes()) {
            if (seenN.contains(x.optString("id"))) continue;
            seenN.add(0, x.optString("id"));
            save("seenN", seenN);
            noteSheet(x, false);
            if (!ui.isTv()) sendHome();
            return;
        }
    }

    /* ================= a new version of the app ================= */
    private boolean updShown;
    static boolean verGt(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? toInt(x[i]) : 0, q = i < y.length ? toInt(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }
    void checkUpdate() {
        final JSONObject u = cfg == null ? null : cfg.optJSONObject("update");
        if (u == null || !verGt(u.optString("ver"), VERSION) || sheetCb != null || adOn) return;
        final String day = u.optString("ver") + "|" + new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        if (!u.optBoolean("force") && (updShown || str("updLater", "").equals(day))) return;
        updShown = true;
        updSheet(u, false, day);
    }
    private void updSheet(final JSONObject u, boolean how, final String day) {
        boolean force = u.optBoolean("force");
        JSONArray bt = new JSONArray().put(o("k", "get", "l", t("updBtn"), "s", "p"));
        if (!force) bt.put(o("k", "later", "l", t("updLater")));
        sheet(o("icon", "refresh", "title", t("updT"), "body", t(force ? "updForce" : "updP", "v", u.optString("ver")) + (u.optString("notes").isEmpty() ? "" : "\n\n" + u.optString("notes")),
                "lock", force, "foot", how ? t("updHow") : "", "btns", bt), new SheetCb() { @Override public void on(String k, String v) {
            if (k.equals("get")) { updSheet(u, true, day); ui.openOutside(Net.api + "app.php?v=" + enc(u.optString("ver"))); }
            else { setStr("updLater", day); sheetHide(); }
        } });
    }

    /* ================= dialogs ================= */
    interface SheetCb { void on(String k, String v); }
    private SheetCb sheetCb;
    private boolean sheetLock;
    private int sheetSeq;

    void sheet(JSONObject spec, SheetCb cb) {
        sheetSeq++;
        put(spec, "id", sheetSeq);
        if (!spec.has("col")) put(spec, "col", cols());
        sheetCb = cb;
        sheetLock = spec.optBoolean("lock");
        ui.sheet(spec.toString());
    }
    void sheetHide() { sheetCb = null; sheetLock = false; ui.sheetHide(); }
    boolean sheetOpen() { return sheetCb != null; }

    /** nativeSheet(id, k, v) */
    void onSheet(int id, String k, String v) {
        if (id != sheetSeq || sheetCb == null) return;
        if (k.equals("close")) { if (!sheetLock) { sheetCb = null; } return; }
        sheetCb.on(k, v);
    }

    /* ================= ads ================= */
    private final long t0 = System.currentTimeMillis();
    private final HashSet<String> banFail = new HashSet<>();
    boolean adOn;
    private Runnable adDone, openAd;

    /** a yes/no the server may send as true, 1 or "1" (optBoolean reads the number 1 as no) */
    static boolean on(JSONObject o, String k) {
        if (o == null) return false;
        Object v = o.opt(k);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).doubleValue() != 0;
        return v != null && (v.toString().equals("1") || v.toString().equalsIgnoreCase("true"));
    }
    private int openTries;
    private JSONObject adCfg() { return cfg == null ? null : cfg.optJSONObject("ads"); }
    private JSONArray nets() { JSONObject a = adCfg(); JSONArray n = a == null ? null : a.optJSONArray("networks"); return n == null ? new JSONArray() : n; }
    private JSONArray house() {
        JSONObject a = adCfg();
        boolean on = false;
        JSONArray n = nets();
        for (int i = 0; i < n.length(); i++) if ("house".equals(n.optJSONObject(i).optString("net"))) on = true;
        JSONArray h = a == null ? null : a.optJSONArray("house");
        return on && h != null ? h : new JSONArray();
    }
    private boolean inHours() {
        JSONObject a = adCfg();
        String f = a.optString("hours_from"), to = a.optString("hours_to");
        if (f.isEmpty() || to.isEmpty()) return true;
        java.util.Calendar cl = java.util.Calendar.getInstance();
        int now = cl.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cl.get(java.util.Calendar.MINUTE), a1 = mins(f), b1 = mins(to);
        return a1 <= b1 ? now >= a1 && now < b1 : now >= a1 || now < b1;
    }
    private static int mins(String s) { String[] p = s.split(":"); return toInt(p[0]) * 60 + (p.length > 1 ? toInt(p[1]) : 0); }
    private ArrayList<Long> adLog() {
        ArrayList<Long> l = new ArrayList<>();
        try { JSONArray a = new JSONArray(p.getString("adlog", "[]")); for (int i = 0; i < a.length(); i++) l.add(a.optLong(i)); } catch (Exception ignored) { }
        return l;
    }
    boolean canShow() {
        JSONObject a = adCfg();
        if (a == null || !on(a, "interstitial") || !inHours()) return false;
        if (on(acct, "ad_free")) return false;
        long now = System.currentTimeMillis();
        if (now - t0 < a.optLong("first_delay") * 1000) return false;
        long per = Math.max(1, a.optLong("period", 60)) * 60000, last = 0;
        int n = 0;
        for (long x : adLog()) if (now - x < per) { n++; last = Math.max(last, x); }
        if (n >= Math.max(1, a.optInt("max_count", 1))) return false;
        return n == 0 || now - last >= a.optLong("interval") * 60000;
    }
    boolean wants(String place) {
        JSONObject a = adCfg(), pl = a == null ? null : a.optJSONObject("placements");
        return pl != null && toInt(pl.optString(place, "0")) != 0 && !adOn && canShow();
    }
    private void seen() {
        long now = System.currentTimeMillis();
        JSONArray a = new JSONArray();
        for (long x : adLog()) if (now - x < 864e5) a.put(x);
        a.put(now);
        p.edit().putString("adlog", a.toString()).apply();
    }

    /** a full-screen ad, then done: your own ad first if the panel puts it first, else AdMob / Unity */
    void fullAd(Runnable done) {
        adDone = done;
        JSONArray n = nets();
        JSONObject a = adCfg();
        for (int i = 0; i < n.length(); i++) {
            JSONObject x = n.optJSONObject(i);
            String net = x.optString("net");
            if (net.equals("house")) {
                JSONArray h = house();
                if (h.length() > 0) {
                    seen(); adOn = true;
                    int secs = Math.max(3, a.optInt("duration", 15));
                    ui.houseAd(h.optJSONObject((int) (Math.random() * h.length())), secs, Math.min(secs, Math.max(0, a.optInt("skip_after"))), new Runnable() { @Override public void run() { adClosed(); } });
                    return;
                }
                continue;
            }
            if (net.equals("web")) continue;
            if (!x.optString("interstitial").isEmpty() && ui.ads() != null && ui.ads().showInterstitial(x.toString())) { seen(); adOn = true; return; }
        }
        adClosed();
    }
    void adClosed() {
        adOn = false;
        Runnable d = adDone;
        adDone = null;
        if (d != null) d.run();
    }

    /** nativeAdGate(place, seq): a full-screen ad before a channel, film or episode, or go at once */
    void adGate(String place, final int seq) {
        if (!wants(place)) { ui.adGo(seq); return; }
        ui.adWait(seq);
        fullAd(new Runnable() { @Override public void run() { ui.adGo(seq); } });
    }

    void adsStart() {
        JSONObject a = adCfg();
        if (openAd != null) h.removeCallbacks(openAd);
        banFail.clear();
        AdsBridge ab = ui.ads();
        if (a != null && ab != null) {
            JSONArray n = nets();
            for (int i = 0; i < n.length(); i++) { String net = n.optJSONObject(i).optString("net"); if (!net.equals("house") && !net.equals("web")) ab.preload(n.optJSONObject(i).toString()); }
        }
        banner();
        if (a == null || a.optJSONObject("placements") == null || toInt(a.optJSONObject("placements").optString("open", "0")) == 0) return;
        long wait = Math.max(0, t0 + a.optLong("first_delay") * 1000 - System.currentTimeMillis()) + 400;
        openAd = new Runnable() { @Override public void run() {
            if (!appOn) return;
            // a window or a video is open at that moment: try again a little later, rather than losing the ad
            if (ui.screenOpen() || sheetCb != null || adOn) { if (++openTries < 60) h.postDelayed(this, 5000); return; }
            if (canShow()) fullAd(null);
        } };
        openTries = 0;
        h.postDelayed(openAd, wait);
    }
    void adsStop() {
        if (openAd != null) h.removeCallbacks(openAd);
        AdsBridge ab = ui.ads();
        if (ab != null) { ab.houseBanner("[]"); ab.hideBanner(); }
    }
    void banner() {
        JSONObject a = adCfg();
        AdsBridge ab = ui.ads();
        if (ab == null) return;
        ab.houseBanner("[]");
        if (a == null || !on(a, "banner") || !inHours() || on(acct, "ad_free")) { ab.hideBanner(); return; }
        JSONArray n = nets();
        for (int i = 0; i < n.length(); i++) {
            JSONObject x = n.optJSONObject(i);
            String net = x.optString("net");
            if (!net.equals("house") && !net.equals("web") && !x.optString("banner").isEmpty() && !banFail.contains(net)) {
                if (ab.showBanner(x.toString())) return;
            }
            if (net.equals("house") && house().length() > 0) {
                ab.hideBanner();
                JSONArray hl = new JSONArray(), h = house();
                for (int k = 0; k < h.length(); k++) { JSONObject y = h.optJSONObject(k); hl.put(o("img", y.optString("img"), "title", y.optString("title"), "link", y.optString("link"))); }
                ab.houseBanner(hl.toString());
                return;
            }
        }
        ab.hideBanner();
    }
    void bannerFailed(String net) { banFail.add(net); banner(); }

    /** the ads inside the films / series screens (between the poster rows, on a title's page); null = none */
    JSONObject inlineAds() {
        JSONObject a = adCfg();
        if (a == null || !inHours() || on(acct, "ad_free")) return null;
        JSONObject in = a.optJSONObject("inline");
        if (in == null || (!on(in, "grid") && !on(in, "details"))) return null;
        String unit = "";
        JSONArray n = nets();
        for (int i = 0; i < n.length(); i++) { // the first in the panel's order wins: AdMob's banner, or your own ads
            JSONObject x = n.optJSONObject(i);
            String net = x.optString("net");
            if (net.equals("admob") && !x.optString("banner").trim().isEmpty() && !banFail.contains(net)) { unit = x.optString("banner").trim(); break; }
            if (net.equals("house")) break;
        }
        JSONArray hl = new JSONArray(), h = house();
        for (int k = 0; k < h.length(); k++) { JSONObject y = h.optJSONObject(k); hl.put(o("img", y.optString("img"), "title", y.optString("title"), "link", y.optString("link"))); }
        if (unit.isEmpty() && hl.length() == 0) return null;
        return o("grid", on(in, "grid"), "details", on(in, "details"), "every", Math.max(2, in.optInt("every", 5)), "unit", unit, "house", hl);
    }

    /* ================= the screens' calls ================= */
    private static final Pattern CALL = Pattern.compile("(native\\w+|openLink|Ads\\.close|Ads\\.nativeBannerFailed)\\((.*)\\)\\s*;?\\s*$", Pattern.DOTALL);

    /** The screens call "window.nativeX&&nativeX(a,b,c)": the name and its arguments (JSON values) are read here. */
    void call(final String code) {
        Matcher m = CALL.matcher(code);
        if (!m.find()) return;
        final String fn = m.group(1);
        JSONArray a;
        try { a = new JSONArray("[" + m.group(2) + "]"); } catch (Exception e) { a = new JSONArray(); }
        if (warming && fn.equals("nativeHome")) {
            // the list is still being read (a second or two): the last press waits for it
            final JSONArray fa = a;
            waiting = new Runnable() { @Override public void run() { try { dispatch(fn, fa); } catch (Exception ignored) { } } };
            ui.busy(true);
            return;
        }
        try { dispatch(fn, a); } catch (Exception ignored) { }
    }
    private boolean warming;
    private Runnable waiting;

    private void dispatch(String fn, JSONArray a) {
        switch (fn) {
            case "nativeHome": onHome(a.optString(0), a.optString(1), a.optString(2)); break;
            case "nativeLive": onLive(a.optString(0), a.optString(1), a.optInt(2)); break;
            case "nativeVod": onVod(a.optString(0), a.optString(1), a.optDouble(2, 0), a.optDouble(3, 0)); break;
            case "nativeSrch": onSearch(a.optString(0), a.optString(1)); break;
            case "nativeSet": onSet(a.optString(0), a.optString(1)); break;
            case "nativeLogin": onLogin(a.optString(0), a.optString(1)); break;
            case "nativeSheet": onSheet(a.optInt(0), a.optString(1), a.optString(2)); break;
            case "nativeAdGate": adGate(a.optString(0), a.optInt(1)); break;
            case "openLink": openLink(a.optString(0)); break;
            case "Ads.close": adClosed(); break;
            case "Ads.nativeBannerFailed": bannerFailed(a.optString(0)); break;
        }
    }
}
