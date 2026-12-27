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
 * VioraPlayer: the site in a WebView, with a native video player (ExoPlayer) behind it.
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
    private LiveBase live; // the Android live TV screen (TV or phone), while it is open
    private VodBase vodS; // the Android films / series screen (TV or phone), while it is open
    private FrameLayout homeS; // the Android home: the TV one or the phone one (the page still keeps the lists)
    private NatScreen load; // "preparing your TV", while the page loads the list
    private NatScreen loginS; // the Android sign-in screen (the page still signs in)
    private NatScreen setS; // the Android settings (the page keeps and applies them)
    private NatScreen srchS; // the Android search (the page searches)
    private Sheet sheet; // a small Android window over the TV screens (choices, PIN, messages)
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
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setRequestedOrientation(normalOrientation());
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
        s.setSupportMultipleWindows(true); // a tapped ad (or link) that opens a new window: handled in onCreateWindow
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
        s.setUserAgentString(s.getUserAgentString() + " VioraPlayApp/3.2");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "VioraNative");
        ads = new AdsBridge(this, root, new AdsBridge.Host() {
            @Override public void runJs(String code) { js(code); }
            @Override public void beforeFullAd() {
                if (player != null && player.getPlayWhenReady()) player.setPlayWhenReady(false);
                updatePip();
            }
            @Override public void barChanged() { adLayout(); }
        });
        root.getViewTreeObserver().addOnGlobalLayoutListener(this::adLayout);
        web.addJavascriptInterface(ads, "VioraAds");

        // Files (the app update) are downloaded by the phone's browser, which then offers to install them.
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
        });

        web.setWebViewClient(new WebViewClient() {
            // The page asks for a playlist through home + "__nf?u=…": the phone downloads it itself, from the
            // customer's own connection, like other IPTV apps do. Some providers refuse servers, or use ports
            // the hosting blocks; the phone reaches them. Only for our own page, only http(s), GET.
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, android.webkit.WebResourceRequest req) {
                String u = req.getUrl().toString();
                if (homeS == null || !u.startsWith(home + "__nf?") || !"GET".equalsIgnoreCase(req.getMethod())) return null;
                return nativeFetch(req.getUrl().getQueryParameter("u"));
            }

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
                openOutside(url);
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
            public boolean onCreateWindow(WebView view, boolean dialog, boolean userGesture, android.os.Message msg) {
                // Only after a tap: the address of the new window opens in the phone's browser, never inside the app.
                if (!userGesture) return false;
                final WebView tmp = new WebView(MainActivity.this);
                tmp.setWebViewClient(new WebViewClient() {
                    @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { openOutside(url); v.destroy(); return true; }
                    @Override public boolean shouldOverrideUrlLoading(WebView v, android.webkit.WebResourceRequest r) { return shouldOverrideUrlLoading(v, r.getUrl().toString()); }
                });
                ((WebView.WebViewTransport) msg.obj).setWebView(tmp);
                msg.sendToTarget();
                return true;
            }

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
                .setConnectTimeoutMs(10000)
                .setReadTimeoutMs(20000);
        DefaultExtractorsFactory ex = new DefaultExtractorsFactory()
                .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS);
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        // Start after 0.7 s of video instead of 2.5 s (and 1.5 s after a stall): channels open faster.
        androidx.media3.exoplayer.DefaultLoadControl lc = new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(12000, 50000, 700, 1500)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
        // 4K: take the best picture the stream offers, not one capped to the screen size, and use a
        // decoder even when the device says it is at its limit (most 4K channels still play then).
        androidx.media3.exoplayer.trackselection.DefaultTrackSelector ts = new androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this);
        ts.setParameters(ts.buildUponParameters()
                .clearViewportSizeConstraints()
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setExceedVideoConstraintsIfNecessary(true)
                .setTunnelingEnabled(false));
        rf.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
        player = new ExoPlayer.Builder(this, rf)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this, ex).setDataSourceFactory(http))
                .setLoadControl(lc)
                .setTrackSelector(ts)
                .build();
        player.setVideoSurfaceView(surface);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) send("waiting");
                else if (state == Player.STATE_READY) {
                    if (live != null) live.onReady();
                    if (vodS != null) vodS.onReady();
                    if (!sentMeta) { sentMeta = true; send("loadedmetadata"); send("canplay"); }
                    if (player.getPlayWhenReady()) send("playing");
                } else if (state == Player.STATE_ENDED) { if (vodS != null) vodS.ended(); else send("ended"); }
            }
            @Override public void onPlayWhenReadyChanged(boolean play, int reason) { send(play ? "play" : "pause"); updatePip(); }
            @Override public void onPlayerError(PlaybackException e) { if (live != null) live.failed(); else if (vodS != null) vodS.failed(); else send("error"); }
            @Override public void onTracksChanged(Tracks tracks) { sendTracks(tracks); }
            @Override public void onCues(CueGroup cg) {
                StringBuilder sb = new StringBuilder();
                for (Cue c : cg.cues) if (c.text != null) { if (sb.length() > 0) sb.append('\n'); sb.append(c.text); }
                if (vodS != null) { vodS.cue(sb.toString()); return; }
                js("window.__vpCue&&__vpCue(" + JSONObject.quote(sb.toString()) + ")");
            }
            @Override public void onVideoSizeChanged(VideoSize v) {
                if (v.width > 0 && v.height > 0) { vw = v.width * v.pixelWidthHeightRatio; vh = v.height; fitSurface(); updatePip(); }
            }
        });
    }

    private int playSeq;

    /** Opens an address outside the app: its own app (WhatsApp, YouTube…) or the browser. */
    void openOutside(String url) {
        try {
            Intent i = url.startsWith("intent:") ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(i);
        } catch (Exception e) { /* no app can open it */ }
    }

    private android.webkit.WebResourceResponse nativeFetch(String target) {
        java.util.HashMap<String, String> h = new java.util.HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Access-Control-Expose-Headers", "X-Raw-Length, X-Status");
        h.put("Cache-Control", "no-store");
        try {
            if (target == null || !target.matches("(?i)^https?://.+")) throw new Exception("bad url");
            String cur = target;
            for (int hop = 0; hop < 6; hop++) {
                HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
                c.setRequestProperty("User-Agent", PLAYER_UA);
                c.setRequestProperty("Accept", "*/*");
                c.setConnectTimeout(20000); c.setReadTimeout(60000); c.setInstanceFollowRedirects(false);
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                    cur = new URL(new URL(cur), c.getHeaderField("Location")).toString(); c.disconnect();
                    if (!cur.matches("(?i)^https?://.+")) throw new Exception("bad redirect");
                    continue;
                }
                h.put("X-Status", String.valueOf(code));
                long len = c.getContentLength();
                if (len > 0 && c.getContentEncoding() == null) h.put("X-Raw-Length", String.valueOf(len));
                java.io.InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in == null) in = new java.io.ByteArrayInputStream(new byte[0]);
                String ct = c.getContentType();
                String mime = ct != null && ct.toLowerCase().startsWith("image/") ? ct.split(";")[0].trim() : "text/plain";
                return new android.webkit.WebResourceResponse(mime, "utf-8", code >= 400 ? 502 : 200, code >= 400 ? "Upstream" : "OK", h, in);
            }
            throw new Exception("too many redirects");
        } catch (Exception e) {
            h.put("X-Status", "0");
            String m = String.valueOf(e.getMessage());
            return new android.webkit.WebResourceResponse("text/plain", "utf-8", 502, "Upstream", h, new java.io.ByteArrayInputStream(m.getBytes()));
        }
    }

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
        String j = tracksJson(tracks);
        if (j == null) return;
        boolean textOn = j.contains("\"type\":\"text\"") && textOn(tracks);
        js("window.__vpTracks&&__vpTracks(" + j + "," + textOn + ")");
    }

    private static boolean textOn(Tracks tracks) {
        for (Tracks.Group g : tracks.getGroups()) if (g.getType() == C.TRACK_TYPE_TEXT) for (int i = 0; i < g.length; i++) if (g.isTrackSelected(i)) return true;
        return false;
    }

    /** The audio languages and subtitles of the stream, as JSON (null when none can be read). */
    private String tracksJson(Tracks tracks) {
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
            return out.toString();
        } catch (Exception e) { return null; }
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
        if (player == null || web == null || live != null || vodS != null) return; // the Android live screen handles its own video
        long d = player.getDuration();
        boolean live = player.isCurrentMediaItemLive() || d == C.TIME_UNSET;
        int st = player.getPlaybackState();
        String js = "window.__vpEv&&__vpEv('" + type + "'," + (player.getCurrentPosition() / 1000.0) + ","
                + (live ? -1 : d / 1000.0) + "," + (st == Player.STATE_READY ? 4 : st == Player.STATE_BUFFERING ? 1 : 0) + ","
                + (!player.getPlayWhenReady()) + ")";
        web.evaluateJavascript(js, null);
    }

    /** The page gives the video box in CSS pixels. */
    private boolean isTv() {
        if (isTablet()) return true; // a tablet gets the TV screens, lying down
        android.app.UiModeManager um = (android.app.UiModeManager) getSystemService(UI_MODE_SERVICE);
        if (um != null && um.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) return true;
        PackageManager pm = getPackageManager();
        return pm.hasSystemFeature("android.software.leanback") || !pm.hasSystemFeature("android.hardware.touchscreen");
    }

    /** A big touch screen (7 inches and more): it shows the TV screens, sideways. */
    private boolean isTablet() {
        return getResources().getConfiguration().smallestScreenWidthDp >= 600
                && getPackageManager().hasSystemFeature("android.hardware.touchscreen");
    }

    private void setMargin(int pm) {
        pm = Math.max(0, Math.min(80, pm));
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int px = Math.round(dm.widthPixels * pm / 1000f), py = Math.round(dm.heightPixels * pm / 1000f);
        root.setPadding(px, py, px, py);
        web.post(new Runnable() { @Override public void run() { js("window.placeVideo&&placeVideo()"); } });
    }

    private void placeF(float x, float y, float w, float h) {
        float W = web.getWidth(), H = web.getHeight();
        if (W <= 0 || H <= 0) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(w * W), Math.round(h * H));
        lp.leftMargin = Math.round(x * W);
        lp.topMargin = Math.round(y * H);
        if (inPip) { boxBeforePip = lp; return; }
        videoBox.setLayoutParams(lp);
        videoBox.post(new Runnable() { @Override public void run() { fitSurface(); } });
    }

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
    private void setMini(boolean on) {
        miniOn = on;
        if (on) {
            videoBox.bringToFront();
            videoBox.setOnClickListener(v -> js("window.expandMini&&expandMini()"));
        } else {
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
            if (ads != null) ads.setPip(true);
        } else {
            if (ads != null) ads.setPip(false);
            if (boxBeforePip != null) videoBox.setLayoutParams(boxBeforePip);
            web.setVisibility(View.VISIBLE);
            if (!miniOn) { web.bringToFront(); if (ads != null) ads.front(); }
            if (live != null) { live.bringToFront(); if (live instanceof PhoneLive) ((PhoneLive) live).afterPip(); }
            if (vodS instanceof PhoneVod) { vodS.bringToFront(); ((PhoneVod) vodS).afterPip(); }
            js("window.placeVideo&&placeVideo()");
        }
        videoBox.post(new Runnable() { @Override public void run() { fitSurface(); } });
    }

    /* phones and tablets stay upright (the layout is made for it); only the full-screen video turns sideways.
       A TV keeps its own landscape screen. */
    private int normalOrientation() {
        if (isTablet()) return ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        if (isTv()) return ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        return ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
    }

    private void setFull(boolean on) {
        nativeFull = on;
        if (on) { setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE); hideBars(); }
        else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            setRequestedOrientation(normalOrientation());
        }
    }

    /* ---------- ads on the Android screens ---------- */
    private Runnable gateGo;          // the play that waits for the page's answer (an ad first, or not)
    private int gateSeq;
    private long gateAt;
    private boolean gateWaiting, natFull;

    /** Before a channel, film or episode starts on an Android screen, the page may show a full-screen ad
     *  (it decides: the panel's moments, how often, ad-free codes). Quick retries and zapping within 15 s go straight on. */
    private void gated(String place, Runnable go) {
        if (gateGo != null) { gateGo = go; return; } // still waiting: play the newest choice afterwards
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - gateAt < 15000) { go.run(); return; }
        gateAt = now;
        final int seq = ++gateSeq;
        gateGo = go; gateWaiting = false;
        js("window.nativeAdGate?nativeAdGate('" + place + "'," + seq + "):VioraNative.adGo(" + seq + ")");
        ui.postDelayed(new Runnable() { @Override public void run() { if (seq == gateSeq && !gateWaiting) adGo(seq); } }, 3000);
    }

    private void adGo(int seq) {
        if (seq != gateSeq || gateGo == null) return;
        Runnable r = gateGo; gateGo = null; gateWaiting = false;
        gateAt = android.os.SystemClock.elapsedRealtime();
        if (live != null || vodS != null) r.run();
    }

    private static boolean shown(View v) { return v != null && v.getVisibility() == View.VISIBLE; }

    /** The ad strip over the Android screens: on the home and the lists, not over a video playing big, settings or search.
     *  On a TV only the home has room for it. The screen below gets room so the strip covers nothing. */
    private void adLayout() {
        if (ads == null) return;
        View top = vodS != null ? vodS : live != null ? live : shown(homeS) ? homeS : null;
        boolean cover = load != null || shown(loginS) || shown(setS) || shown(srchS);
        boolean over = top != null || cover;
        boolean hide = cover || top == null || natFull || miniOn || inPip || (isTv() && top != homeS);
        ads.setNative(over, hide);
        int m = ads.nativeBarHeight();
        for (View v : new View[]{homeS, live, vodS}) {
            if (v == null || !(v.getLayoutParams() instanceof FrameLayout.LayoutParams)) continue;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            int want = v == top ? m : 0;
            if (lp.bottomMargin != want) { lp.bottomMargin = want; v.setLayoutParams(lp); }
        }
    }

    private void openLiveScreen(String cfg) {
        if (live != null) return;
        stopVideo();
        if (!isTv()) { openPhoneLive(cfg); return; }
        live = new LiveScreen(this, new LiveScreen.Host() {
            @Override public void play(final String url) { gated("channel", new Runnable() { @Override public void run() { playUrl(url, 0); } }); }
            @Override public void stop() { gateGo = null; playSeq++; if (player != null) { player.stop(); player.clearMediaItems(); } }
            @Override public void js(String code) { MainActivity.this.js(code); }
            @Override public void fitVideo() { fitSurface(); }
            @Override public void closed() {
                if (live == null) return;
                root.removeView(live);
                live = null;
                ViewGroup p = (ViewGroup) videoBox.getParent();
                if (p != null) p.removeView(videoBox);
                videoBox.setVisibility(View.GONE);
                root.addView(videoBox, 0, new FrameLayout.LayoutParams(0, 0));
                focusBack();
                MainActivity.this.js("window.nativeLive&&nativeLive('close','',0)");
            }
        }, videoBox, cfg);
        root.addView(live, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** The phone's films / series screen: the same lists, details and player, made for the hand. */
    private void openPhoneVod(final String kind, String cfg) {
        vodS = new PhoneVod(this, new PhoneVod.Host() {
            @Override public void play(final String url, final double start) { gated(kind.equals("movie") ? "vod" : "episode", new Runnable() { @Override public void run() { playUrl(url, start); } }); }
            @Override public void stop() { gateGo = null;
                playSeq++;
                if (player != null) { player.stop(); player.clearMediaItems(); }
            }
            @Override public void toggle() { if (player != null) { if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare(); player.setPlayWhenReady(!player.getPlayWhenReady()); } }
            @Override public void seek(long ms) { if (player != null) player.seekTo(ms); }
            @Override public long pos() { return player == null ? 0 : Math.max(0, player.getCurrentPosition()); }
            @Override public long dur() { long d = player == null ? 0 : player.getDuration(); return d == C.TIME_UNSET ? 0 : d; }
            @Override public boolean playing() { return player != null && player.getPlayWhenReady(); }
            @Override public void js(String code) { MainActivity.this.js(code); }
            @Override public void fitVideo() { fitSurface(); }
            @Override public void orient(int how) { natFull = how == 1; adLayout(); setRequestedOrientation(how == 1 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : normalOrientation()); }
            @Override public boolean pip() { return enterPip(); }
            @Override public void closed() {
                if (vodS == null) return;
                root.removeView(vodS);
                vodS = null;
                ViewGroup p = (ViewGroup) videoBox.getParent();
                if (p != null) p.removeView(videoBox);
                videoBox.setVisibility(View.GONE);
                root.addView(videoBox, 0, new FrameLayout.LayoutParams(0, 0));
                setRequestedOrientation(normalOrientation());
                focusBack();
                MainActivity.this.js("window.nativeVod&&nativeVod('close','',0,0)");
            }
        }, videoBox, kind, cfg);
        root.addView(vodS, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        vodS.requestFocus();
    }

    /** The phone's live TV screen: the same list and player, a layout for the hand (and full screen sideways). */
    private void openPhoneLive(String cfg) {
        live = new PhoneLive(this, new PhoneLive.Host() {
            @Override public void play(final String url) { gated("channel", new Runnable() { @Override public void run() { playUrl(url, 0); } }); }
            @Override public void stop() { gateGo = null; playSeq++; if (player != null) { player.stop(); player.clearMediaItems(); } }
            @Override public void js(String code) { MainActivity.this.js(code); }
            @Override public void fitVideo() { fitSurface(); }
            @Override public void orient(int how) {
                natFull = how == 1; adLayout();
                setRequestedOrientation(how == 1 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        : how == 2 ? ActivityInfo.SCREEN_ORIENTATION_USER : normalOrientation());
            }
            @Override public void pauseToggle() { if (player != null) player.setPlayWhenReady(!player.getPlayWhenReady()); }
            @Override public boolean paused() { return player != null && !player.getPlayWhenReady(); }
            @Override public boolean pip() { return enterPip(); }
            @Override public void closed() {
                if (live == null) return;
                root.removeView(live);
                live = null;
                ViewGroup p = (ViewGroup) videoBox.getParent();
                if (p != null) p.removeView(videoBox);
                videoBox.setVisibility(View.GONE);
                root.addView(videoBox, 0, new FrameLayout.LayoutParams(0, 0));
                setRequestedOrientation(normalOrientation());
                focusBack();
                MainActivity.this.js("window.nativeLive&&nativeLive('close','',0)");
            }
        }, videoBox, cfg);
        root.addView(live, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        live.requestFocus();
    }

    /** After an Android screen closes: the home if it shows, else the page. */
    private void focusBack() {
        if (load != null) load.requestFocus();
        else if (loginS != null && loginS.getVisibility() == View.VISIBLE) loginS.focusMain();
        else if (setS != null && setS.getVisibility() == View.VISIBLE) setS.focusMain();
        else if (srchS != null && srchS.getVisibility() == View.VISIBLE) srchS.focusMain();
        else if (homeS != null && homeS.getVisibility() == View.VISIBLE) ((HomeUi) homeS).focusMain();
        else web.requestFocus();
    }

    private void showHome(String json) {
        if (homeS == null) {
            HomeScreen.Host hh = new HomeScreen.Host() {
                @Override public void js(String code) { MainActivity.this.js(code); }
                @Override public void exit() { if (!enterPip()) finish(); }
            };
            homeS = isTv() ? new HomeScreen(this, hh) : new PhoneHome(this, hh);
            homeS.setVisibility(View.GONE);
            root.addView(homeS, root.indexOfChild(web) + 1, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        ((HomeUi) homeS).update(json);
    }

    private void homeVisible(boolean on) {
        if (homeS == null) return;
        boolean was = homeS.getVisibility() == View.VISIBLE;
        homeS.setVisibility(on ? View.VISIBLE : View.GONE);
        if (live != null || vodS != null) return; // a screen above it has the keys
        if (on && !was && load == null) ((HomeUi) homeS).focusMain();
        else if (!on && was) web.requestFocus();
    }

    private void showLogin(String json) {
        if (loginS == null) {
            LoginScreen.Host lh = new LoginScreen.Host() {
                @Override public void js(String code) { MainActivity.this.js(code); }
                @Override public void exit() { finish(); }
            };
            loginS = isTv() ? new LoginScreen(this, lh) : new PhoneLogin(this, lh);
            loginS.setVisibility(View.GONE);
            int at = root.indexOfChild(homeS != null ? homeS : web) + 1;
            root.addView(loginS, at, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        loginS.update(json);
    }

    private void loginVisible(boolean on) {
        if (loginS == null) return;
        boolean was = loginS.getVisibility() == View.VISIBLE;
        loginS.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on && !was && load == null) loginS.focusMain();
        else if (!on && was) focusBack();
    }

    private void showSettings(String json) {
        if (setS == null) {
            SettingsScreen.Host sh = new SettingsScreen.Host() {
                @Override public void js(String code) { MainActivity.this.js(code); }
            };
            setS = isTv() ? new SettingsScreen(this, sh) : new PhoneSettings(this, sh);
            setS.setVisibility(View.GONE);
            int at = root.indexOfChild(homeS != null ? homeS : web) + 1;
            root.addView(setS, at, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        setS.update(json);
    }

    private void settingsVisible(boolean on) {
        if (setS == null) return;
        boolean was = setS.getVisibility() == View.VISIBLE;
        setS.setVisibility(on ? View.VISIBLE : View.GONE);
        if (live != null || vodS != null) return;
        if (on && !was && load == null) setS.focusMain();
        else if (!on && was) focusBack();
    }

    private void showSheet(String json) {
        if (sheet == null) {
            sheet = new Sheet(this, new Sheet.Host() {
                @Override public void js(String code) { MainActivity.this.js(code); }
                @Override public void closed() { if (getCurrentFocus() == null || !getCurrentFocus().isShown()) focusBack(); }
            });
            root.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        sheet.show(json, getCurrentFocus());
    }

    private void showSearch(String json) {
        if (srchS == null) {
            SearchScreen.Host qh = new SearchScreen.Host() {
                @Override public void js(String code) { MainActivity.this.js(code); }
            };
            srchS = isTv() ? new SearchScreen(this, qh) : new PhoneSearch(this, qh);
            srchS.setVisibility(View.GONE);
            int at = root.indexOfChild(homeS != null ? homeS : web) + 1;
            root.addView(srchS, at, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        srchS.update(json);
    }

    private void searchVisible(boolean on) {
        if (srchS == null) return;
        boolean was = srchS.getVisibility() == View.VISIBLE;
        srchS.setVisibility(on ? View.VISIBLE : View.GONE);
        if (live != null || vodS != null) return;
        if (on && !was && load == null) srchS.focusMain();
        else if (!on && was) focusBack();
    }

    private void showLoad(String json) {
        if (load == null) {
            load = isTv() ? new LoadScreen(this) : new PhoneLoad(this);
            root.addView(load, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        load.update(json);
    }

    private void hideLoadScreen() {
        if (load == null) return;
        root.removeView(load);
        load = null;
        focusBack();
    }

    private void openVodScreen(final String kind, String cfg) {
        if (vodS != null || live != null) return;
        stopVideo();
        if (!isTv()) { openPhoneVod(kind, cfg); return; }
        vodS = new VodScreen(this, new VodScreen.Host() {
            @Override public void play(final String url, final double start) { gated(kind.equals("movie") ? "vod" : "episode", new Runnable() { @Override public void run() { playUrl(url, start); } }); }
            @Override public void stop() { gateGo = null; playSeq++; if (player != null) { player.stop(); player.clearMediaItems(); } }
            @Override public void toggle() { if (player != null) { if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare(); player.setPlayWhenReady(!player.getPlayWhenReady()); } }
            @Override public void seek(long ms) { if (player != null) player.seekTo(ms); }
            @Override public long pos() { return player == null ? 0 : Math.max(0, player.getCurrentPosition()); }
            @Override public long dur() { long d = player == null ? 0 : player.getDuration(); return d == C.TIME_UNSET ? 0 : d; }
            @Override public boolean playing() { return player != null && player.getPlayWhenReady(); }
            @Override public void js(String code) { MainActivity.this.js(code); }
            @Override public void fitVideo() { fitSurface(); }
            @Override public void closed() {
                if (vodS == null) return;
                root.removeView(vodS);
                vodS = null;
                ViewGroup p = (ViewGroup) videoBox.getParent();
                if (p != null) p.removeView(videoBox);
                videoBox.setVisibility(View.GONE);
                root.addView(videoBox, 0, new FrameLayout.LayoutParams(0, 0));
                focusBack();
                MainActivity.this.js("window.nativeVod&&nativeVod('close','',0,0)");
            }
        }, videoBox, kind, cfg);
        root.addView(vodS, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Called from the page's JavaScript (on a background thread: everything is passed to the UI thread). */
    public class Bridge {
        @JavascriptInterface public void play(final String url, final double start) { ui.post(new Runnable() { @Override public void run() { playUrl(url, start); } }); }
        /** The page shows a full-screen ad before this play: wait for adGo, and hold the old picture. */
        @JavascriptInterface public void adWait(final int seq) { ui.post(new Runnable() { @Override public void run() {
            if (seq != gateSeq) return; gateWaiting = true; if (player != null) player.setPlayWhenReady(false);
        } }); }
        @JavascriptInterface public void adGo(final int seq) { ui.post(new Runnable() { @Override public void run() { MainActivity.this.adGo(seq); } }); }
        /** Your own full-screen ad is drawn by the page: lift the page above the Android screens while it shows. */
        @JavascriptInterface public void adFront(final boolean on) { ui.post(new Runnable() { @Override public void run() {
            web.setTranslationZ(on ? 60 * getResources().getDisplayMetrics().density : 0);
            if (on) web.requestFocus(); else focusBack();
        } }); }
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
        @JavascriptInterface public String version() { return "3.2"; }
        @JavascriptInterface public boolean tv() { return isTv(); }
        /** 3.2+: a phone gets its own Android screens (the home first). */
        @JavascriptInterface public boolean phoneUi() { return !isTv(); }
        /* "Leave the app?" answered yes on the home screen */
        @JavascriptInterface public void exit() { ui.post(new Runnable() { @Override public void run() { if (!enterPip()) finish(); } }); }
        /* the video box as parts of the page's size: right whatever scale the page is drawn at (a TV draws it 1920 wide) */
        @JavascriptInterface public void rectF(final float x, final float y, final float w, final float h) { ui.post(new Runnable() { @Override public void run() { placeF(x, y, w, h); } }); }
        /* a TV that cuts the picture's edges: the page and the video move in by this much (thousandths of the screen) */
        @JavascriptInterface public void margin(final int pm) { ui.post(new Runnable() { @Override public void run() { setMargin(pm); } }); }
        @JavascriptInterface public boolean nf() { return true; }
        /* the Android live TV screen: the page sends the channels once (kept in a file), then opens it */
        @JavascriptInterface public String liveVer() { return LiveScreen.ver(MainActivity.this); }
        @JavascriptInterface public void liveData(String ver, String data) { LiveScreen.save(MainActivity.this, ver, data); }
        @JavascriptInterface public void openLive(final String cfg) { ui.post(new Runnable() { @Override public void run() { openLiveScreen(cfg); } }); }
        /* the Android films / series screens: the list is written in parts to a file, the details are asked of the page */
        @JavascriptInterface public String vodVer(String kind) { return Table.ver(MainActivity.this, kind); }
        @JavascriptInterface public void vodBegin(String kind) { Table.begin(MainActivity.this, kind); }
        @JavascriptInterface public void vodChunk(String kind, String rows) { Table.chunk(kind, rows); }
        @JavascriptInterface public void vodEnd(String kind, String ver) { Table.end(MainActivity.this, kind, ver); }
        @JavascriptInterface public void openVod(final String kind, final String cfg) { ui.post(new Runnable() { @Override public void run() { openVodScreen(kind, cfg); } }); }
        /* the Android TV home and the "preparing your TV" screen */
        @JavascriptInterface public void home(final String json) { ui.post(new Runnable() { @Override public void run() { showHome(json); } }); }
        @JavascriptInterface public void homeShow(final boolean on) { ui.post(new Runnable() { @Override public void run() { homeVisible(on); } }); }
        @JavascriptInterface public void loadShow(final String json) { ui.post(new Runnable() { @Override public void run() { showLoad(json); } }); }
        @JavascriptInterface public void loadHide() { ui.post(new Runnable() { @Override public void run() { hideLoadScreen(); } }); }
        /* a small Android window (choices, text, PIN, message) */
        @JavascriptInterface public void sheet(final String json) { ui.post(new Runnable() { @Override public void run() { showSheet(json); } }); }
        @JavascriptInterface public void sheetHide() { ui.post(new Runnable() { @Override public void run() { if (sheet != null) sheet.hide(); } }); }
        /* the Android search */
        @JavascriptInterface public void search(final String json) { ui.post(new Runnable() { @Override public void run() { showSearch(json); } }); }
        @JavascriptInterface public void searchShow(final boolean on) { ui.post(new Runnable() { @Override public void run() { searchVisible(on); } }); }
        /* the Android settings */
        @JavascriptInterface public void settings(final String json) { ui.post(new Runnable() { @Override public void run() { showSettings(json); } }); }
        @JavascriptInterface public void settingsShow(final boolean on) { ui.post(new Runnable() { @Override public void run() { settingsVisible(on); } }); }
        /* the Android sign-in screen */
        @JavascriptInterface public void login(final String json) { ui.post(new Runnable() { @Override public void run() { showLogin(json); } }); }
        @JavascriptInterface public void loginShow(final boolean on) { ui.post(new Runnable() { @Override public void run() { loginVisible(on); } }); }
        @JavascriptInterface public void loginErr(final String msg) { ui.post(new Runnable() { @Override public void run() { if (loginS != null) loginS.error(msg); } }); }
        @JavascriptInterface public void toast(final String msg) { ui.post(new Runnable() { @Override public void run() { android.widget.Toast.makeText(MainActivity.this, msg, android.widget.Toast.LENGTH_SHORT).show(); } }); }
        @JavascriptInterface public void vodInfo(final String id, final String json) { ui.post(new Runnable() { @Override public void run() { if (vodS != null) vodS.onInfo(id, json); } }); }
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
        setRequestedOrientation(normalOrientation());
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
        logo.setVisibility(View.GONE); // the page draws the only start screen
        splash.addView(logo, new LinearLayout.LayoutParams(dp(104), dp(104)));
        splashSpin = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        splashSpin.setIndeterminate(true);
        splashSpin.setVisibility(View.INVISIBLE);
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
        if (load != null) return; // the list is being prepared
        if (sheet != null && sheet.shown()) { sheet.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK)); return; }
        if (live != null) { if (live instanceof PhoneLive) ((PhoneLive) live).back(); else live.close(); return; }
        if (vodS != null) { vodS.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK)); return; }
        if (srchS != null && srchS.getVisibility() == View.VISIBLE) { srchS.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK)); return; }
        if (setS != null && setS.getVisibility() == View.VISIBLE) { setS.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK)); return; }
        if (loginS != null && loginS.getVisibility() == View.VISIBLE) { loginS.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK)); return; }
        if (homeS != null && homeS.getVisibility() == View.VISIBLE) { homeS.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK)); return; }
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
    protected void onResume() {
        super.onResume();
        web.onResume();
        if (live != null && player != null && player.getMediaItemCount() > 0) player.setPlayWhenReady(true);
        if (vodS != null && vodS.mode() == 2 && player != null && player.getMediaItemCount() > 0) player.setPlayWhenReady(true); // back in the live screen: the channel goes on
    }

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
