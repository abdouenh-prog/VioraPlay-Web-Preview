package com.vioraplay.tv;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.drawable.Icon;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.widget.ImageButton;
import android.util.Rational;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.net.http.SslError;
import android.net.http.SslCertificate;
import java.io.InputStream;
import java.security.cert.CertPathValidator;
import java.security.cert.CertificateFactory;
import java.security.cert.PKIXParameters;
import java.security.cert.TrustAnchor;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.RenderProcessGoneDetail;

import org.json.JSONArray;
import org.json.JSONObject;

import com.google.firebase.messaging.FirebaseMessaging;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;

/**
 * VioraPlay: the site in a WebView, with a native video player (ExoPlayer) behind it.
 * The page keeps its own controls and lists; it leaves the video box transparent and tells the app where
 * the box is, and the app plays the stream there. Native playback has none of the browser's limits:
 * http links, raw MPEG-TS (.ts), MKV and servers without CORS all play, like in VLC.
 */
public class MainActivity extends Activity {
    // Many IPTV servers only answer known players.
    private static final String PLAYER_UA = "VLC/3.0.20 LibVLC/3.0.20";

    private WebView web;
    private FrameLayout root, videoBox;
    private SurfaceView surface;
    private ExoPlayer player;
    private View fullView;
    private LinearLayout splash;
    private ProgressBar splashSpin;
    private TextView splashText;
    private Button splashRetry;
    private boolean pageShown, pageFailed;
    private final Runnable slowCheck = new Runnable() {
        @Override public void run() { if (!pageShown) showProblem("slow"); }
    };
    private WebChromeClient.CustomViewCallback fullCallback;
    private String home, pendingLink;
    private boolean sentMeta, nativeFull, miniOn, inPip;
    private ViewGroup.LayoutParams boxBeforePip;
    private AdsBridge ads;
    private FrameLayout miniCtl;
    private ImageButton miniPlay;
    private View miniRew, miniFwd, miniBarBox, miniBar;
    private final Runnable miniHide = new Runnable() {
        @Override public void run() { if (miniCtl != null && player != null && player.getPlayWhenReady()) miniCtl.setVisibility(View.GONE); }
    };
    private static final String PIP_ACTION = "com.vioraplay.tv.PIP_PLAY_PAUSE";
    private final BroadcastReceiver pipReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (player == null) return;
            if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
            player.setPlayWhenReady(!player.getPlayWhenReady());
        }
    };
    private float vw = 16, vh = 9;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (player != null && player.getPlayWhenReady()) send("timeupdate");
            if (miniOn) miniUpdate();
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        home = getString(R.string.site_url);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#071015"));

        // the video sits under the page
        videoBox = new FrameLayout(this);
        videoBox.setBackgroundColor(Color.BLACK);
        videoBox.setVisibility(View.GONE);
        surface = new SurfaceView(this);
        videoBox.addView(surface, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        root.addView(videoBox, new FrameLayout.LayoutParams(0, 0));

        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildSplash();
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 26) {
            IntentFilter f = new IntentFilter(PIP_ACTION);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(pipReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(pipReceiver, f);
        }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setUserAgentString(s.getUserAgentString() + " VioraPlayApp/2.1");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "VioraNative");
        ads = new AdsBridge(this, root, new AdsBridge.Host() {
            @Override public void runJs(String code) { js(code); }
            @Override public void beforeFullAd() {
                if (player != null && player.getPlayWhenReady()) player.setPlayWhenReady(false);
                updatePip();
            }
        });
        web.addJavascriptInterface(ads, "VioraAds");

        // Files (the app update) are downloaded by the phone's browser, which then offers to install them.
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest req) {
                // The trailer plays in a frame inside the page: only the page itself may leave the app.
                if (!req.isForMainFrame()) return false;
                return shouldOverrideUrlLoading(view, req.getUrl().toString());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                Uri u = Uri.parse(url);
                String host = u.getHost() == null ? "" : u.getHost();
                Uri h = Uri.parse(home);
                boolean ours = ("http".equals(u.getScheme()) || "https".equals(u.getScheme()))
                        && (host.equals(h.getHost()) || host.endsWith("." + h.getHost()));
                if (ours) return false;
                // WhatsApp, Telegram, YouTube, phone, e-mail and other sites open in their own apps.
                try {
                    Intent i = url.startsWith("intent:") ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, u);
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    startActivity(i);
                } catch (Exception e) { /* no app can open it */ }
                return true;
            }

            @Override
            public void onReceivedError(WebView view, int code, String desc, String failingUrl) {
                showProblem("net"); // called for the main page only
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) showProblem("net");
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest req, WebResourceResponse res) {
                if (req.isForMainFrame() && res.getStatusCode() >= 500) showProblem("server " + res.getStatusCode());
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler h, SslError e) {
                // Older phones do not know the authority of the site's certificate: check it against the
                // certificates the app carries, for our own site only. Anything else stays refused.
                String why = certificateProblem(e);
                if (why == null) { h.proceed(); return; }
                h.cancel(); // never load the page over a broken secure connection
                if (e.getUrl() != null && e.getUrl().startsWith(home)) showProblem("ssl " + e.getPrimaryError() + " · " + why);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail d) {
                // the page engine stopped (low memory): start again instead of a black screen
                try { root.removeView(view); view.destroy(); } catch (Exception ignored) { }
                recreate();
                return true;
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) { if (!pageFailed && url != null && url.startsWith("http")) hideSplash(); }

            // also called after a failed load: the error message must stay on screen then
            @Override
            public void onPageFinished(WebView view, String url) { if (!pageFailed && url != null && url.startsWith("http")) hideSplash(); openPendingLink(); }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (!pageShown) pageFailed = false;
                stopVideo(); // a reload: the page starts without video
                setMini(false);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View v, CustomViewCallback cb) {
                if (fullView != null) { cb.onCustomViewHidden(); return; }
                fullView = v;
                fullCallback = cb;
                root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                hideBars();
            }

            @Override
            public void onHideCustomView() { leaveFull(); }
        });

        pendingLink = getIntent().getStringExtra("link");
        if (saved != null) web.restoreState(saved);
        else web.loadUrl(home);
        ui.postDelayed(slowCheck, 25000);
        ui.post(ticker);
        setupPush();
    }

    /* ---------------- push notifications (Firebase) ---------------- */

    private void setupPush() {
        PushService.makeChannel(this);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
        try {
            FirebaseMessaging.getInstance().subscribeToTopic("all"); // messages for everyone
            FirebaseMessaging.getInstance().getToken().addOnSuccessListener(t ->
                    getSharedPreferences("push", MODE_PRIVATE).edit().putString("token", t).apply()); // messages for this phone
        } catch (Exception e) { /* no Google services on this device */ }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        pendingLink = i.getStringExtra("link");
        openPendingLink();
    }

    /** A notification with a link: open it once the page is there. */
    private void openPendingLink() {
        if (pendingLink == null || pendingLink.isEmpty() || web == null) return;
        String l = pendingLink; pendingLink = null;
        js("window.openLink&&openLink(" + JSONObject.quote(l) + ")");
    }

    /* ---------------- native player ---------------- */

    private void ensurePlayer() {
        if (player != null) return;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(PLAYER_UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(25000);
        DefaultExtractorsFactory ex = new DefaultExtractorsFactory()
                .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS);
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        // Start after 1 s of video instead of 2.5 s (and 2 s after a stall): channels open faster.
        androidx.media3.exoplayer.DefaultLoadControl lc = new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(15000, 50000, 1000, 2000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
        player = new ExoPlayer.Builder(this, rf)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this, ex).setDataSourceFactory(http))
                .setLoadControl(lc)
                .build();
        player.setVideoSurfaceView(surface);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) send("waiting");
                else if (state == Player.STATE_READY) {
                    if (!sentMeta) { sentMeta = true; send("loadedmetadata"); send("canplay"); }
                    if (player.getPlayWhenReady()) send("playing");
                } else if (state == Player.STATE_ENDED) send("ended");
            }
            @Override public void onPlayWhenReadyChanged(boolean play, int reason) { send(play ? "play" : "pause"); updatePip(); if (miniOn) miniUpdate(); }
            @Override public void onPlayerError(PlaybackException e) { send("error"); }
            @Override public void onTracksChanged(Tracks tracks) { sendTracks(tracks); }
            @Override public void onCues(CueGroup cg) {
                StringBuilder sb = new StringBuilder();
                for (Cue c : cg.cues) if (c.text != null) { if (sb.length() > 0) sb.append('\n'); sb.append(c.text); }
                js("window.__vpCue&&__vpCue(" + JSONObject.quote(sb.toString()) + ")");
            }
            @Override public void onVideoSizeChanged(VideoSize v) {
                if (v.width > 0 && v.height > 0) { vw = v.width * v.pixelWidthHeightRatio; vh = v.height; fitSurface(); updatePip(); }
            }
        });
    }

    private int playSeq;

    /** A .m3u link that is not HLS is a small list: play the first stream in it. */
    private static boolean isM3uList(String url) {
        return url.matches("(?i).*\\.m3u([?#].*)?$") || url.matches("(?i).*[?&](type|output)=m3u(_plus)?(&.*)?$");
    }

    private void playUrl(final String url, final double startSec) {
        final int seq = ++playSeq;
        if (isM3uList(url)) {
            ensurePlayer();
            if (player != null) player.stop();
            videoBox.setVisibility(View.VISIBLE);
            send("waiting");
            new Thread(new Runnable() { @Override public void run() {
                String target = url;
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setRequestProperty("User-Agent", PLAYER_UA);
                    c.setConnectTimeout(15000); c.setReadTimeout(20000); c.setInstanceFollowRedirects(true);
                    BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                    String line, first = null; boolean hls = false; int n = 0;
                    while ((line = r.readLine()) != null && n++ < 20000) {
                        line = line.trim();
                        if (line.startsWith("#EXT-X-")) { hls = true; break; }
                        if (first == null && !line.isEmpty() && !line.startsWith("#")) first = line;
                        if (first != null && n > 50) break;
                    }
                    r.close(); c.disconnect();
                    if (!hls && first != null) target = new URL(new URL(url), first).toString();
                } catch (Exception ignored) { }
                final String play = target;
                final boolean asHls = play.equals(url);
                ui.post(new Runnable() { @Override public void run() { if (seq == playSeq) startUrl(play, startSec, asHls); } });
            } }).start();
            return;
        }
        startUrl(url, startSec, false);
    }

    private void startUrl(String url, double startSec, boolean forceHls) {
        ensurePlayer();
        sentMeta = false;
        js("window.__vpCue&&__vpCue('')");
        MediaItem.Builder b = new MediaItem.Builder().setUri(Uri.parse(url));
        if (forceHls || url.matches("(?i).*\\.m3u8?(\\?.*)?$")) b.setMimeType(MimeTypes.APPLICATION_M3U8);
        else if (url.matches("(?i).*\\.ts(\\?.*)?$")) b.setMimeType(MimeTypes.VIDEO_MP2T); // no guessing of the format: starts sooner
        player.setMediaItem(b.build(), startSec > 0 ? (long) (startSec * 1000) : C.TIME_UNSET);
        player.prepare();
        player.setPlayWhenReady(true);
        videoBox.setVisibility(View.VISIBLE);
    }

    private void stopVideo() {
        playSeq++;
        if (player != null) { player.stop(); player.clearMediaItems(); }
        videoBox.setVisibility(View.GONE);
        if (nativeFull) setFull(false);
    }

    private void js(String code) { if (web != null) web.evaluateJavascript(code, null); }

    /** Sends the audio languages and subtitles of the stream, so the page can offer a choice. */
    private void sendTracks(Tracks tracks) {
        try {
            JSONArray out = new JSONArray();
            boolean textOn = false;
            for (int g = 0; g < tracks.getGroups().size(); g++) {
                Tracks.Group grp = tracks.getGroups().get(g);
                int type = grp.getType();
                if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue;
                for (int i = 0; i < grp.length; i++) {
                    if (!grp.isTrackSupported(i)) continue;
                    Format f = grp.getTrackFormat(i);
                    JSONObject o = new JSONObject();
                    o.put("type", type == C.TRACK_TYPE_AUDIO ? "audio" : "text");
                    o.put("g", g); o.put("i", i);
                    o.put("label", f.label == null ? "" : f.label);
                    o.put("lang", f.language == null ? "" : f.language);
                    o.put("ch", f.channelCount);
                    o.put("on", grp.isTrackSelected(i));
                    if (type == C.TRACK_TYPE_TEXT && grp.isTrackSelected(i)) textOn = true;
                    out.put(o);
                }
            }
            js("window.__vpTracks&&__vpTracks(" + out + "," + textOn + ")");
        } catch (Exception e) { /* nothing to offer */ }
    }

    private void selectTrack(int g, int i) {
        if (player == null) return;
        Tracks ts = player.getCurrentTracks();
        if (g < 0 || g >= ts.getGroups().size()) return;
        Tracks.Group grp = ts.getGroups().get(g);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(grp.getType(), false)
                .setOverrideForType(new TrackSelectionOverride(grp.getMediaTrackGroup(), i)).build());
    }

    private void subtitlesOff() {
        if (player == null) return;
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
        js("window.__vpCue&&__vpCue('')");
    }

    /** Tells the page what the player is doing, in the shape of a <video> element's events. */
    private void send(String type) {
        if (player == null || web == null) return;
        long d = player.getDuration();
        boolean live = player.isCurrentMediaItemLive() || d == C.TIME_UNSET;
        int st = player.getPlaybackState();
        String js = "window.__vpEv&&__vpEv('" + type + "'," + (player.getCurrentPosition() / 1000.0) + ","
                + (live ? -1 : d / 1000.0) + "," + (st == Player.STATE_READY ? 4 : st == Player.STATE_BUFFERING ? 1 : 0) + ","
                + (!player.getPlayWhenReady()) + ")";
        web.evaluateJavascript(js, null);
    }

    /** The page gives the video box in CSS pixels. */
    private void place(float x, float y, float w, float h) {
        float k = getResources().getDisplayMetrics().density;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(w * k), Math.round(h * k));
        lp.leftMargin = Math.round(x * k);
        lp.topMargin = Math.round(y * k);
        if (inPip) { boxBeforePip = lp; return; } // the small window shows only the video; the page's box is used again after
        videoBox.setLayoutParams(lp);
        videoBox.post(new Runnable() { @Override public void run() { fitSurface(); } });
    }

    /** Keeps the picture's shape inside the box (letterbox). */
    private void fitSurface() {
        int bw = videoBox.getWidth(), bh = videoBox.getHeight();
        if (bw == 0 || bh == 0) return;
        float r = vw / vh;
        int w = bw, h = Math.round(bw / r);
        if (h > bh) { h = bh; w = Math.round(bh * r); }
        surface.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
    }

    /** Mini player: the video is drawn above the page in a small box; a tap on it opens the player again. */
    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    private ImageButton miniButton(int icon, int iconPad) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(iconPad), dp(iconPad), dp(iconPad), dp(iconPad));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x40FFFFFF);
        b.setBackground(bg);
        return b;
    }

    private FrameLayout miniSkipButton(int icon, final int secs) {
        FrameLayout f = new FrameLayout(this);
        ImageButton b = miniButton(icon, 8);
        f.addView(b, new FrameLayout.LayoutParams(dp(40), dp(40)));
        TextView t = new TextView(this);
        t.setText("10"); t.setTextColor(Color.WHITE); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); t.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(dp(40), dp(40)); tl.topMargin = dp(1.5f);
        f.addView(t, tl);
        b.setOnClickListener(v -> {
            if (player != null) {
                long d = player.getDuration(), p = Math.max(0, player.getCurrentPosition() + secs * 1000L);
                if (d != C.TIME_UNSET && d > 0) p = Math.min(p, d);
                player.seekTo(p); send("seeked");
            }
            miniShow();
        });
        return f;
    }

    /** The mini window's buttons, drawn over the video (the page cannot draw above the video here). */
    private void buildMiniControls() {
        if (miniCtl != null) return;
        miniCtl = new FrameLayout(this);
        miniCtl.setBackgroundColor(0x70000000);
        miniCtl.setVisibility(View.GONE);
        ImageButton close = miniButton(R.drawable.mini_close, 8);
        close.setOnClickListener(v -> js("window.closeMini&&closeMini()"));
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.TOP | Gravity.START);
        cl.setMargins(dp(8), dp(8), dp(8), dp(8));
        miniCtl.addView(close, cl);
        ImageButton exp = miniButton(R.drawable.mini_expand, 8);
        exp.setOnClickListener(v -> js("window.expandMini&&expandMini()"));
        FrameLayout.LayoutParams el = new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.TOP | Gravity.END);
        el.setMargins(dp(8), dp(8), dp(8), dp(8));
        miniCtl.addView(exp, el);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        miniRew = miniSkipButton(R.drawable.mini_rew, -10);
        miniPlay = miniButton(R.drawable.mini_pause, 12);
        miniPlay.setOnClickListener(v -> {
            if (player != null) { if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare(); player.setPlayWhenReady(!player.getPlayWhenReady()); }
            miniShow();
        });
        miniFwd = miniSkipButton(R.drawable.mini_fwd, 10);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(dp(40), dp(40));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(50), dp(50));
        pl.setMargins(dp(18), 0, dp(18), 0);
        row.addView(miniRew, sl); row.addView(miniPlay, pl); row.addView(miniFwd, sl);
        miniCtl.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        FrameLayout barBox = new FrameLayout(this);
        GradientDrawable track = new GradientDrawable(); track.setColor(0x55FFFFFF); track.setCornerRadius(dp(2));
        barBox.setBackground(track);
        miniBar = new View(this);
        GradientDrawable fill = new GradientDrawable(); fill.setColor(Color.WHITE); fill.setCornerRadius(dp(2));
        miniBar.setBackground(fill);
        barBox.addView(miniBar, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.BOTTOM);
        bl.setMargins(dp(14), 0, dp(14), dp(10));
        miniBarBox = barBox;
        miniCtl.addView(barBox, bl);
        miniCtl.setOnClickListener(v -> { ui.removeCallbacks(miniHide); miniCtl.setVisibility(View.GONE); });
        videoBox.addView(miniCtl, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void miniShow() {
        if (miniCtl == null || !miniOn || inPip) return;
        miniCtl.setVisibility(View.VISIBLE);
        miniUpdate();
        ui.removeCallbacks(miniHide);
        ui.postDelayed(miniHide, 3000);
    }

    private void miniUpdate() {
        if (miniCtl == null || player == null) return;
        boolean playing = player.getPlayWhenReady();
        miniPlay.setImageResource(playing ? R.drawable.mini_pause : R.drawable.mini_play);
        long d = player.getDuration();
        boolean live = player.isCurrentMediaItemLive() || d == C.TIME_UNSET || d <= 0;
        miniRew.setVisibility(live ? View.GONE : View.VISIBLE);
        miniFwd.setVisibility(live ? View.GONE : View.VISIBLE);
        miniBarBox.setVisibility(live ? View.GONE : View.VISIBLE);
        if (!live && miniBarBox.getWidth() > 0) {
            ViewGroup.LayoutParams lp = miniBar.getLayoutParams();
            lp.width = (int) (miniBarBox.getWidth() * Math.min(1.0, player.getCurrentPosition() / (double) d));
            miniBar.setLayoutParams(lp);
        }
        if (!playing) { ui.removeCallbacks(miniHide); miniCtl.setVisibility(View.VISIBLE); } // paused: keep the buttons
    }

    private void setMini(boolean on) {
        miniOn = on;
        if (on) {
            buildMiniControls();
            videoBox.bringToFront();
            miniCtl.bringToFront();
            videoBox.setOnClickListener(v -> miniShow());
            miniShow();
        } else {
            ui.removeCallbacks(miniHide);
            if (miniCtl != null) miniCtl.setVisibility(View.GONE);
            videoBox.setOnClickListener(null);
            videoBox.setClickable(false);
            web.bringToFront();
            if (ads != null) ads.front();
            if (splash != null) splash.bringToFront();
        }
    }

    /* ---------- Picture in picture: leaving the app while something plays keeps it in a small window ---------- */
    private boolean videoPlaying() {
        return player != null && videoBox.getVisibility() == View.VISIBLE && player.getPlayWhenReady()
                && player.getPlaybackState() != Player.STATE_IDLE && player.getPlaybackState() != Player.STATE_ENDED;
    }

    @android.annotation.TargetApi(26)
    private PictureInPictureParams pipParams() {
        float r = vh > 0 ? vw / vh : 16f / 9f;
        r = Math.max(1f / 2.39f, Math.min(2.39f, r));
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder().setAspectRatio(new Rational(Math.round(r * 1000), 1000));
        boolean playing = player != null && player.getPlayWhenReady();
        Intent i = new Intent(PIP_ACTION).setPackage(getPackageName());
        PendingIntent pi = PendingIntent.getBroadcast(this, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        List<RemoteAction> acts = new ArrayList<>();
        acts.add(new RemoteAction(Icon.createWithResource(this, playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play),
                playing ? "Pause" : "Play", playing ? "Pause" : "Play", pi));
        b.setActions(acts);
        if (Build.VERSION.SDK_INT >= 31) { b.setAutoEnterEnabled(videoPlaying()); b.setSeamlessResizeEnabled(false); }
        return b.build();
    }

    private void updatePip() {
        if (Build.VERSION.SDK_INT < 26) return;
        try { setPictureInPictureParams(pipParams()); } catch (Exception ignored) { }
    }

    private boolean enterPip() {
        if (Build.VERSION.SDK_INT < 26 || !videoPlaying()) return false;
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false;
        try { return enterPictureInPictureMode(pipParams()); } catch (Exception e) { return false; }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT >= 26 && Build.VERSION.SDK_INT < 31) enterPip(); // newer Android enters by itself (auto-enter)
    }

    @Override
    public void onPictureInPictureModeChanged(boolean on, Configuration cfg) {
        super.onPictureInPictureModeChanged(on, cfg);
        inPip = on;
        if (on) {
            boxBeforePip = videoBox.getLayoutParams();
            videoBox.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            videoBox.bringToFront();
            web.setVisibility(View.INVISIBLE);
            if (splash != null) splash.setVisibility(View.GONE);
            if (miniCtl != null) miniCtl.setVisibility(View.GONE);
            if (ads != null) ads.setPip(true);
        } else {
            if (ads != null) ads.setPip(false);
            if (boxBeforePip != null) videoBox.setLayoutParams(boxBeforePip);
            web.setVisibility(View.VISIBLE);
            if (!miniOn) { web.bringToFront(); if (ads != null) ads.front(); }
            js("window.placeVideo&&placeVideo()");
        }
        videoBox.post(new Runnable() { @Override public void run() { fitSurface(); } });
    }

    private void setFull(boolean on) {
        nativeFull = on;
        if (on) { setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE); hideBars(); }
        else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    /** Called from the page's JavaScript (on a background thread: everything is passed to the UI thread). */
    public class Bridge {
        @JavascriptInterface public void play(final String url, final double start) { ui.post(new Runnable() { @Override public void run() { playUrl(url, start); } }); }
        @JavascriptInterface public void pause() { ui.post(new Runnable() { @Override public void run() { if (player != null) player.setPlayWhenReady(false); } }); }
        @JavascriptInterface public void resume() { ui.post(new Runnable() { @Override public void run() { if (player != null) { if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare(); player.setPlayWhenReady(true); } } }); }
        @JavascriptInterface public void stop() { ui.post(new Runnable() { @Override public void run() { stopVideo(); } }); }
        @JavascriptInterface public void seek(final double sec) { ui.post(new Runnable() { @Override public void run() { if (player != null) player.seekTo((long) (sec * 1000)); } }); }
        @JavascriptInterface public void mute(final boolean m) { ui.post(new Runnable() { @Override public void run() { if (player != null) player.setVolume(m ? 0f : 1f); } }); }
        @JavascriptInterface public void rect(final float x, final float y, final float w, final float h) { ui.post(new Runnable() { @Override public void run() { place(x, y, w, h); } }); }
        @JavascriptInterface public void pip() { ui.post(new Runnable() { @Override public void run() { enterPip(); } }); }
        @JavascriptInterface public void mini(final boolean on) { ui.post(new Runnable() { @Override public void run() { setMini(on); } }); }
        @JavascriptInterface public void full(final boolean on) { ui.post(new Runnable() { @Override public void run() { setFull(on); } }); }
        @JavascriptInterface public void track(final int g, final int i) { ui.post(new Runnable() { @Override public void run() { selectTrack(g, i); } }); }
        @JavascriptInterface public void subsOff() { ui.post(new Runnable() { @Override public void run() { subtitlesOff(); } }); }
        @JavascriptInterface public String pushToken() { return getSharedPreferences("push", MODE_PRIVATE).getString("token", ""); }
        @JavascriptInterface public String version() { return "2.1"; }
    }

    /* ---------------- window ---------------- */

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void leaveFull() {
        if (fullView == null) return;
        root.removeView(fullView);
        fullView = null;
        web.setVisibility(View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if (fullCallback != null) { fullCallback.onCustomViewHidden(); fullCallback = null; }
    }

    /* ---------------- the site's certificate on phones that lack its authority ---------------- */

    private static final int[] OWN_CERTS = { R.raw.sslcom_tls_rsa_root_2022, R.raw.sslcom_tls_rsa_ca_r1 };

    /** null when the certificate is our site's real one; otherwise what is wrong, shown on screen for support. */
    private String certificateProblem(SslError e) {
        SslCertificate sc = e.getCertificate();
        String who = "";
        try { who = "\nfor " + sc.getIssuedTo().getCName() + " · by " + sc.getIssuedBy().getCName() + " / " + sc.getIssuedBy().getOName(); } catch (Exception ignored) { }
        try {
            if (e.getUrl() == null) return "no url";
            String host = Uri.parse(e.getUrl()).getHost(), ours = Uri.parse(home).getHost();
            if (host == null || ours == null || !(host.equalsIgnoreCase(ours) || host.toLowerCase().endsWith("." + ours.toLowerCase()))) return "other host " + host + who;
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            X509Certificate leaf = leafOf(sc, cf);
            if (leaf == null) return "no certificate" + who;
            try { leaf.checkValidity(); } catch (Exception d) { return "dates " + leaf.getNotBefore() + " – " + leaf.getNotAfter() + who; }
            if (!nameMatches(leaf, host)) return "name " + host + who;
            Set<TrustAnchor> anchors = new HashSet<>();
            List<X509Certificate> middle = new ArrayList<>();
            for (int id : OWN_CERTS) {
                try (InputStream in = getResources().openRawResource(id)) {
                    X509Certificate c = (X509Certificate) cf.generateCertificate(in);
                    if (c.getSubjectX500Principal().equals(c.getIssuerX500Principal())) anchors.add(new TrustAnchor(c, null));
                    else middle.add(c);
                }
            }
            List<X509Certificate> chain = new ArrayList<>();
            chain.add(leaf);
            X509Certificate cur = leaf;
            for (int i = 0; i < 4; i++) {
                X509Certificate next = null;
                for (X509Certificate c : middle) if (c.getSubjectX500Principal().equals(cur.getIssuerX500Principal())) next = c;
                if (next == null) break;
                chain.add(next);
                cur = next;
            }
            PKIXParameters p = new PKIXParameters(anchors);
            p.setRevocationEnabled(false);
            try { CertPathValidator.getInstance("PKIX").validate(cf.generateCertPath(chain), p); }
            catch (Exception v) { return "chain " + v.getClass().getSimpleName() + who; }
            return null;
        } catch (Exception ex) {
            return ex.getClass().getSimpleName() + who;
        }
    }

    private static X509Certificate leafOf(SslCertificate sc, CertificateFactory cf) throws Exception {
        if (sc == null) return null;
        if (Build.VERSION.SDK_INT >= 29) return sc.getX509Certificate();
        byte[] der = SslCertificate.saveState(sc).getByteArray("x509-certificate");
        return der == null ? null : (X509Certificate) cf.generateCertificate(new java.io.ByteArrayInputStream(der));
    }

    private static boolean nameMatches(X509Certificate c, String host) throws Exception {
        host = host.toLowerCase();
        Collection<List<?>> names = c.getSubjectAlternativeNames();
        if (names == null) return false;
        for (List<?> n : names) {
            if (n.size() < 2 || !(n.get(0) instanceof Integer) || (Integer) n.get(0) != 2) continue;
            String d = String.valueOf(n.get(1)).toLowerCase();
            if (d.equals(host)) return true;
            if (d.startsWith("*.") && host.endsWith(d.substring(1)) && host.indexOf('.') == host.length() - d.length() + 1) return true;
        }
        return false;
    }

    /* ---------------- start screen: logo and loading bar until the page shows, never a black screen ---------------- */

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void buildSplash() {
        splash = new LinearLayout(this);
        splash.setOrientation(LinearLayout.VERTICAL);
        splash.setGravity(Gravity.CENTER);
        splash.setBackgroundColor(Color.parseColor("#071015"));
        splash.setPadding(dp(28), 0, dp(28), 0);
        splash.setClickable(true);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        splash.addView(logo, new LinearLayout.LayoutParams(dp(104), dp(104)));
        splashSpin = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        splashSpin.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(160), dp(12));
        lp.topMargin = dp(26);
        splash.addView(splashSpin, lp);
        splashText = new TextView(this);
        splashText.setTextColor(Color.parseColor("#8EA4A7"));
        splashText.setTextSize(15);
        splashText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(18);
        splash.addView(splashText, tp);
        splashRetry = new Button(this);
        splashRetry.setText("Retry · إعادة المحاولة");
        splashRetry.setAllCaps(false);
        splashRetry.setTextColor(Color.parseColor("#06170D"));
        splashRetry.setBackgroundColor(Color.parseColor("#C6F25B"));
        splashRetry.setPadding(dp(26), dp(12), dp(26), dp(12));
        splashRetry.setVisibility(View.GONE);
        splashRetry.setOnClickListener(v -> {
            pageShown = false;
            splashRetry.setVisibility(View.GONE);
            splashSpin.setVisibility(View.VISIBLE);
            splashText.setText("");
            web.loadUrl(home);
            ui.removeCallbacks(slowCheck);
            ui.postDelayed(slowCheck, 25000);
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(22);
        splash.addView(splashRetry, bp);
        root.addView(splash, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void hideSplash() {
        if (pageShown) return;
        pageShown = true;
        ui.removeCallbacks(slowCheck);
        splash.animate().alpha(0f).setDuration(200).withEndAction(() -> { splash.setVisibility(View.GONE); splash.setAlpha(1f); }).start();
    }

    /** Shows what went wrong (and the phone's web engine version, to help support) with a Retry button. */
    private void showProblem(String why) {
        ui.removeCallbacks(slowCheck);
        if (pageShown && why.equals("slow")) return;
        pageShown = false;
        pageFailed = !why.equals("slow");
        splash.setVisibility(View.VISIBLE);
        splashSpin.setVisibility(View.GONE);
        splashRetry.setVisibility(View.VISIBLE);
        String msg;
        if (why.equals("slow")) msg = "The connection is slow.\nالاتصال بطيء.";
        else if (why.startsWith("ssl") && why.contains(" by ") && !why.contains("SSL.com") && !why.contains("SSL Corporation")) {
            // someone between the phone and the site (usually the mobile operator's filter) answered instead of the site
            String org = why.substring(why.lastIndexOf(" / ") + 3).trim();
            msg = "Your internet provider (" + org + ") is filtering the connection to the site. Try on Wi-Fi.\nمزوّد الإنترنت (" + org + ") يفلتر الاتصال بالموقع. جرّب على شبكة Wi-Fi.";
        } else if (why.startsWith("ssl")) msg = "Secure connection refused. If a VPN or a protection app is on, turn it off and retry.\nتم رفض الاتصال الآمن. إذا كان VPN أو تطبيق حماية مفعّلاً، أوقفه ثم أعد المحاولة.";
        else if (why.startsWith("server")) msg = "The server is not answering.\nالسيرفر لا يستجيب.";
        else msg = "No internet connection.\nلا يوجد اتصال بالإنترنت.";
        String wv = "";
        try { if (Build.VERSION.SDK_INT >= 26 && WebView.getCurrentWebViewPackage() != null) wv = " · WebView " + WebView.getCurrentWebViewPackage().versionName; } catch (Exception ignored) { }
        splashText.setText(msg + "\n\n(" + why + "\nAndroid " + Build.VERSION.RELEASE + wv + ")");
    }

    private void showOffline() {
        String html = "<html><head><meta name=viewport content='width=device-width,initial-scale=1'></head>"
                + "<body style='margin:0;height:100vh;display:flex;align-items:center;justify-content:center;background:#071015;color:#eef6f3;font-family:sans-serif;text-align:center'>"
                + "<div style='padding:24px'><div style='font-size:46px'>&#128225;</div>"
                + "<h2 style='margin:12px 0 6px'>No connection · لا يوجد اتصال</h2>"
                + "<p style='color:#8ea4a7;margin:0 0 22px'>Check your internet and try again.<br>تحقق من الإنترنت ثم أعد المحاولة.</p>"
                + "<a href='" + home + "' style='display:inline-block;padding:14px 30px;border-radius:14px;background:linear-gradient(100deg,#c6f25b,#5fdc8f);color:#06170d;font-weight:bold;text-decoration:none'>Retry · إعادة المحاولة</a>"
                + "</div></body></html>";
        web.loadDataWithBaseURL(home, html, "text/html", "utf-8", home);
    }

    @Override
    public void onBackPressed() {
        if (fullView != null) { leaveFull(); return; }
        // Let the page close a pop-up, leave full screen or go back a screen first; leave the app only from home.
        web.evaluateJavascript("(window.appBack&&appBack())?1:0", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String r) {
                if ("1".equals(r)) return;
                if (web.canGoBack()) web.goBack();
                else if (!enterPip()) finish(); // something is playing: keep it in a small window instead of closing
            }
        });
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && (fullView != null || nativeFull)) hideBars();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode()) return; // still watching in the small window
        if (player != null && player.getPlayWhenReady()) player.setPlayWhenReady(false);
        web.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // the small window was closed (or the app left without it): stop the sound
        if (player != null && player.getPlayWhenReady()) player.setPlayWhenReady(false);
    }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(ticker);
        if (ads != null) ads.destroy();
        if (Build.VERSION.SDK_INT >= 26) try { unregisterReceiver(pipReceiver); } catch (Exception ignored) { }
        if (player != null) { player.release(); player = null; }
        if (web != null) { root.removeView(web); web.destroy(); }
        super.onDestroy();
    }
}
