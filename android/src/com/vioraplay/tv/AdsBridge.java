package com.vioraplay.tv;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

import org.json.JSONObject;

import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.unity3d.ads.IUnityAdsInitializationListener;
import com.unity3d.ads.IUnityAdsLoadListener;
import com.unity3d.ads.IUnityAdsShowListener;
import com.unity3d.ads.UnityAds;
import com.unity3d.ads.UnityAdsShowOptions;
import com.unity3d.services.banners.BannerErrorInfo;
import com.unity3d.services.banners.BannerView;
import com.unity3d.services.banners.UnityBannerSize;

/**
 * Ad networks inside the app (AdMob and Unity Ads), driven by the page as "VioraAds".
 * The page keeps the schedule (when, how often, where); the panel gives the ids.
 * showInterstitial() answers at once: true when an ad is ready and is being shown (the page then waits
 * for Ads.close()), false when not ready yet (the page tries the next network or your own ads, and the
 * ad is loaded for next time).
 */
public class AdsBridge {
    public interface Host {
        void runJs(String code);
        void beforeFullAd(); // pause the video, so leaving for the ad does not open the small window
        void barChanged();   // the strip appeared or went: the Android screens make room for it
    }

    private final Activity act;
    private final FrameLayout root;
    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private volatile boolean admobStarted, unityStarted, unityReady;
    private volatile String unityGame = "", unityInterId = "", unityLoadedId = "", admobInterId = "";
    private volatile InterstitialAd admobInter;
    private volatile boolean admobLoading, unityLoading;

    private FrameLayout bar;          // holds the banner, above the page's bottom menu
    private View banner;
    private String bannerKey = "";
    private boolean barWanted = true, inPip;
    private boolean overNative, natHide, bannerReady; // over the Android screens: a black strip at the very bottom
    private LinearLayout houseV;                      // your own ad as a banner, for the Android screens
    private JSONArray houseList = new JSONArray();
    private int houseI;
    private final Runnable houseNext = new Runnable() { @Override public void run() { drawHouse(); if (houseList.length() > 1) ui.postDelayed(this, 30000); } };

    public AdsBridge(Activity act, FrameLayout root, Host host) { this.act = act; this.root = root; this.host = host; }

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics())); }

    private static JSONObject parse(String json) {
        try { return new JSONObject(json == null ? "{}" : json); } catch (Exception e) { return new JSONObject(); }
    }

    private void closed() { host.runJs("typeof Ads!=='undefined'&&Ads.close()"); }

    /* ---------------- start / preload ---------------- */

    private void startAdmob() {
        if (admobStarted) return;
        admobStarted = true;
        new Thread(new Runnable() { @Override public void run() {
            try { MobileAds.initialize(act, s -> { }); } catch (Throwable ignored) { }
        } }).start();
    }

    private void startUnity(String game) {
        if (game.isEmpty()) return;
        if (unityStarted && game.equals(unityGame)) return;
        unityStarted = true; unityGame = game;
        try {
            UnityAds.initialize(act.getApplicationContext(), game, false, new IUnityAdsInitializationListener() {
                @Override public void onInitializationComplete() { unityReady = true; loadUnity(); }
                @Override public void onInitializationFailed(UnityAds.UnityAdsInitializationError e, String m) { unityStarted = false; }
            });
        } catch (Throwable t) { unityStarted = false; }
    }

    private void loadAdmob() {
        final String id = admobInterId;
        if (id.isEmpty() || admobLoading || (admobInter != null)) return;
        admobLoading = true;
        ui.post(new Runnable() { @Override public void run() {
            try {
                InterstitialAd.load(act, id, new AdRequest.Builder().build(), new InterstitialAdLoadCallback() {
                    @Override public void onAdLoaded(InterstitialAd ad) { admobLoading = false; if (id.equals(admobInterId)) admobInter = ad; }
                    @Override public void onAdFailedToLoad(LoadAdError e) { admobLoading = false; }
                });
            } catch (Throwable t) { admobLoading = false; }
        } });
    }

    private void loadUnity() {
        final String id = unityInterId;
        if (!unityReady || id.isEmpty() || unityLoading || id.equals(unityLoadedId)) return;
        unityLoading = true;
        try {
            UnityAds.load(id, new IUnityAdsLoadListener() {
                @Override public void onUnityAdsAdLoaded(String p) { unityLoading = false; unityLoadedId = p; }
                @Override public void onUnityAdsFailedToLoad(String p, UnityAds.UnityAdsLoadError e, String m) { unityLoading = false; }
            });
        } catch (Throwable t) { unityLoading = false; }
    }

    /** The page calls this when its ad settings arrive: start the network and load an ad for later. */
    @JavascriptInterface public void preload(String json) {
        JSONObject n = parse(json);
        String net = n.optString("net"), inter = n.optString("interstitial").trim();
        if (net.equals("admob")) {
            startAdmob();
            if (!inter.equals(admobInterId)) { admobInterId = inter; admobInter = null; }
            loadAdmob();
        } else if (net.equals("unity")) {
            if (!inter.equals(unityInterId)) { unityInterId = inter; unityLoadedId = ""; }
            startUnity(n.optString("app_id").trim());
            loadUnity();
        }
    }

    /* ---------------- full-screen ads ---------------- */

    @JavascriptInterface public boolean showInterstitial(String json) {
        JSONObject n = parse(json);
        String net = n.optString("net");
        preload(json); // ids may have changed; loads for next time when nothing is ready
        if (net.equals("admob")) {
            final InterstitialAd ad = admobInter;
            if (ad == null) return false;
            admobInter = null;
            ui.post(new Runnable() { @Override public void run() {
                host.beforeFullAd();
                ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                    @Override public void onAdDismissedFullScreenContent() { closed(); loadAdmob(); }
                    @Override public void onAdFailedToShowFullScreenContent(AdError e) { closed(); loadAdmob(); }
                });
                try { ad.show(act); } catch (Throwable t) { closed(); }
            } });
            return true;
        }
        if (net.equals("unity")) {
            final String id = unityInterId;
            if (!unityReady || id.isEmpty() || !id.equals(unityLoadedId)) return false;
            unityLoadedId = "";
            ui.post(new Runnable() { @Override public void run() {
                host.beforeFullAd();
                try {
                    UnityAds.show(act, id, new UnityAdsShowOptions(), new IUnityAdsShowListener() {
                        @Override public void onUnityAdsShowFailure(String p, UnityAds.UnityAdsShowError e, String m) { closed(); loadUnity(); }
                        @Override public void onUnityAdsShowStart(String p) { }
                        @Override public void onUnityAdsShowClick(String p) { }
                        @Override public void onUnityAdsShowComplete(String p, UnityAds.UnityAdsShowCompletionState s) { closed(); loadUnity(); }
                    });
                } catch (Throwable t) { closed(); }
            } });
            return true;
        }
        return false;
    }

    /* ---------------- banner ---------------- */

    private void ensureBar() {
        if (bar != null) return;
        bar = new FrameLayout(act);
        bar.setVisibility(View.GONE);
        root.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        placeBar();
    }

    /** Over the page: just above its bottom menu. Over the Android screens: a full-width strip at the bottom, drawn above them. */
    private void placeBar() {
        if (bar == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
        lp.width = overNative ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.bottomMargin = overNative ? 0 : dp(84);
        bar.setLayoutParams(lp);
        bar.setBackgroundColor(overNative ? Color.BLACK : Color.TRANSPARENT);
        bar.setPadding(0, overNative ? dp(3) : 0, 0, overNative ? dp(3) : 0);
        bar.setTranslationZ(overNative ? dp(30) : 0);
    }

    private void applyBar() {
        if (bar == null) return;
        boolean house = overNative && banner == null && houseV != null;
        if (houseV != null) houseV.setVisibility(house ? View.VISIBLE : View.GONE);
        boolean has = (banner != null && bannerReady) || house || (!overNative && banner != null);
        boolean on = has && !inPip && (overNative ? !natHide : barWanted);
        boolean was = bar.getVisibility() == View.VISIBLE;
        bar.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) bar.bringToFront();
        if (was != on) host.barChanged();
    }

    /** Called by the activity: whether an Android screen is in front, and whether it wants no strip (a video plays big). */
    void setNative(boolean over, boolean hide) {
        if (over == overNative && hide == natHide) return;
        boolean moved = over != overNative;
        overNative = over; natHide = hide;
        if (moved) placeBar();
        applyBar();
    }

    /** The strip's height when it shows over the Android screens, else 0. */
    int nativeBarHeight() {
        if (bar == null || !overNative || bar.getVisibility() != View.VISIBLE) return 0;
        return bar.getHeight() > 0 ? bar.getHeight() : dp(56);
    }

    /* ---------------- your own ads as a banner on the Android screens ---------------- */

    @JavascriptInterface public void houseBanner(final String json) {
        ui.post(new Runnable() { @Override public void run() {
            JSONArray a;
            try { a = new JSONArray(json == null ? "[]" : json); } catch (Exception e) { a = new JSONArray(); }
            houseList = a;
            ui.removeCallbacks(houseNext);
            if (a.length() == 0) {
                if (houseV != null && bar != null) bar.removeView(houseV);
                houseV = null;
                applyBar();
                return;
            }
            ensureBar();
            if (houseV == null) {
                houseV = new LinearLayout(act);
                houseV.setOrientation(LinearLayout.HORIZONTAL);
                houseV.setGravity(Gravity.CENTER_VERTICAL);
                GradientDrawable g = new GradientDrawable(); g.setColor(0xFF1C1C24); g.setCornerRadius(dp(10));
                houseV.setBackground(g);
                houseV.setClipToOutline(true);
                houseV.setPadding(0, 0, dp(10), 0);
                bar.addView(houseV, new FrameLayout.LayoutParams(dp(340), dp(54), Gravity.CENTER_HORIZONTAL));
            }
            houseI = (int) (Math.random() * a.length());
            houseNext.run();
            applyBar();
        } });
    }

    private void drawHouse() {
        if (houseV == null || houseList.length() == 0) return;
        final JSONObject x = houseList.optJSONObject(houseI++ % houseList.length());
        if (x == null) return;
        houseV.removeAllViews();
        Logos.init(act);
        ImageView iv = new ImageView(act);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        houseV.addView(iv, new LinearLayout.LayoutParams(dp(96), ViewGroup.LayoutParams.MATCH_PARENT));
        Logos.show(iv, x.optString("img"), dp(96));
        TextView tt = new TextView(act);
        tt.setText(x.optString("title"));
        tt.setTextColor(Color.WHITE);
        tt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tt.setTypeface(Typeface.DEFAULT_BOLD);
        tt.setSingleLine(true);
        tt.setEllipsize(TextUtils.TruncateAt.END);
        tt.setPadding(dp(12), 0, dp(8), 0);
        houseV.addView(tt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView tag = new TextView(act);
        tag.setText("Ad");
        tag.setTextColor(0xFF1A1200);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tag.setTypeface(Typeface.DEFAULT_BOLD);
        tag.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable tg = new GradientDrawable(); tg.setColor(0xFFF2C14E); tg.setCornerRadius(dp(6));
        tag.setBackground(tg);
        houseV.addView(tag);
        final String link = x.optString("link");
        houseV.setOnClickListener(link.isEmpty() ? null : new View.OnClickListener() { @Override public void onClick(View v) {
            host.runJs("window.openLink&&openLink(" + JSONObject.quote(link) + ")");
        } });
        houseV.setClickable(!link.isEmpty());
    }

    private void dropBanner() {
        if (banner != null) {
            if (bar != null) bar.removeAllViews();
            try {
                if (banner instanceof AdView) ((AdView) banner).destroy();
                else if (banner instanceof BannerView) ((BannerView) banner).destroy();
            } catch (Throwable ignored) { }
            banner = null;
        }
        bannerKey = "";
        bannerReady = false;
        host.runJs("document.documentElement.classList.remove('natban')");
    }

    private void bannerFailed(final String net) {
        ui.post(new Runnable() { @Override public void run() {
            dropBanner(); applyBar();
            host.runJs("typeof Ads!=='undefined'&&Ads.nativeBannerFailed&&Ads.nativeBannerFailed('" + net + "')");
        } });
    }

    private void bannerShown() {
        ui.post(new Runnable() { @Override public void run() {
            bannerReady = true;
            applyBar();
            host.runJs("document.documentElement.classList.add('natban')");
        } });
    }

    /** true: this network takes the banner (it appears when loaded; on failure the page is told). */
    @JavascriptInterface public boolean showBanner(String json) {
        JSONObject n = parse(json);
        final String net = n.optString("net"), unit = n.optString("banner").trim(), app = n.optString("app_id").trim();
        if (unit.isEmpty() || !(net.equals("admob") || net.equals("unity"))) return false;
        if (net.equals("unity") && app.isEmpty()) return false;
        final String key = net + "|" + unit;
        ui.post(new Runnable() { @Override public void run() {
            if (key.equals(bannerKey) && banner != null) { applyBar(); return; }
            dropBanner(); ensureBar(); bannerKey = key; bannerReady = false;
            try {
                if (net.equals("admob")) {
                    startAdmob();
                    AdView v = new AdView(act);
                    v.setAdSize(AdSize.BANNER);
                    v.setAdUnitId(unit);
                    v.setAdListener(new AdListener() {
                        @Override public void onAdLoaded() { bannerShown(); }
                        @Override public void onAdFailedToLoad(LoadAdError e) { bannerFailed(net); }
                    });
                    banner = v;
                    bar.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
                    applyBar();
                    v.loadAd(new AdRequest.Builder().build());
                } else {
                    startUnity(app);
                    BannerView v = new BannerView(act, unit, new UnityBannerSize(320, 50));
                    v.setListener(new BannerView.Listener() {
                        @Override public void onBannerLoaded(BannerView b) { bannerShown(); }
                        @Override public void onBannerFailedToLoad(BannerView b, BannerErrorInfo e) { bannerFailed(net); }
                    });
                    banner = v;
                    bar.addView(v, new FrameLayout.LayoutParams(dp(320), dp(50), Gravity.CENTER_HORIZONTAL));
                    applyBar();
                    v.load();
                }
            } catch (Throwable t) { bannerFailed(net); }
        } });
        return true;
    }

    @JavascriptInterface public void hideBanner() {
        ui.post(new Runnable() { @Override public void run() { dropBanner(); applyBar(); } });
    }

    /** The page hides the banner while a video plays full size. */
    @JavascriptInterface public void bannerVisible(final boolean on) {
        ui.post(new Runnable() { @Override public void run() { barWanted = on; applyBar(); } });
    }

    /** Called by the activity when the small picture-in-picture window opens or closes. */
    void setPip(boolean on) { inPip = on; applyBar(); }

    /** Keeps the banner above the page when the page is brought to the front. */
    void front() { applyBar(); }

    void destroy() { ui.removeCallbacks(houseNext); dropBanner(); }
}
