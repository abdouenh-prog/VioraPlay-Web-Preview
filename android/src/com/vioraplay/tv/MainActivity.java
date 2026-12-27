package com.vioraplay.tv;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;

import com.google.firebase.messaging.FirebaseMessaging;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;

/**
 * VioraPlayer: an Android app from end to end. The engine (Engine) keeps the account, the list and the
 * settings; the screens (home, live TV, films, series, search, settings, sign-in) are drawn by Android,
 * and the video plays in ExoPlayer, like VLC (http links, raw MPEG-TS, MKV all play).
 */
public class MainActivity extends Activity implements Engine.Ui {
    // Many IPTV servers only answer known players.
    private static final String PLAYER_UA = Net.PLAYER_UA;

    private FrameLayout root, videoBox;
    private SurfaceView surface;
    private View shutter;
    private final Runnable openShutter = new Runnable() { @Override public void run() { if (shutter != null) shutter.setVisibility(View.GONE); } };
    private ExoPlayer player;
    private boolean inPip;
    private AdsBridge ads;
    private Engine engine;
    private HouseAd houseAd;
    private LiveBase live; // the live TV screen (TV or phone), while it is open
    private VodBase vodS; // the films / series screen (TV or phone), while it is open
    private FrameLayout homeS; // the home: the TV one or the phone one
    private NatScreen load; // "preparing your TV", while the list loads
    private NatScreen loginS; // the sign-in screen
    private NatScreen setS; // the settings
    private NatScreen srchS; // search and favourites
    private Sheet sheet; // a small window over the screens (choices, PIN, messages)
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

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setRequestedOrientation(normalOrientation());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#071015"));
        root.setFocusable(true);
        videoBox = new FrameLayout(this);
        videoBox.setBackgroundColor(Color.BLACK);
        videoBox.setVisibility(View.GONE);
        surface = new SurfaceView(this);
        videoBox.addView(surface, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        // black over the picture until the new film shows its first frame: no frame of the one before
        shutter = new View(this);
        shutter.setBackgroundColor(Color.BLACK);
        shutter.setVisibility(View.GONE);
        videoBox.addView(shutter, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(videoBox, new FrameLayout.LayoutParams(0, 0));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 26) {
            IntentFilter f = new IntentFilter(PIP_ACTION);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(pipReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(pipReceiver, f);
        }
        Logos.init(this);
        ads = new AdsBridge(this, root, new AdsBridge.Host() {
            @Override public void runJs(String code) { js(code); }
            @Override public void beforeFullAd() {
                if (player != null && player.getPlayWhenReady()) player.setPlayWhenReady(false);
                updatePip();
            }
            @Override public void barChanged() { adLayout(); }
        });
        root.getViewTreeObserver().addOnGlobalLayoutListener(this::adLayout);
        Diag.install(this);
        engine = new Engine(this);
        engine.start();
        String link = getIntent().getStringExtra("link");
        if (link != null && !link.isEmpty()) engine.openLink(link);
        setupPush();
    }

    /** The screens speak to the engine in the words they used for the page: nativeHome(...), nativeVod(...). */
    private void js(String code) { if (engine != null) engine.call(code); }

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
        String l = i.getStringExtra("link");
        if (l != null && !l.isEmpty() && engine != null) engine.openLink(l);
    }

    /* ---------------- player ---------------- */

    private void ensurePlayer() {
        if (player != null) return;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(PLAYER_UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(8000)
                .setReadTimeoutMs(15000);
        DefaultExtractorsFactory ex = new DefaultExtractorsFactory()
                .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS);
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        if (engine != null && "soft".equals(engine.S.optString("dec"))) {
            // "Compatible" (Settings): for a box whose own video chip freezes or paints green, the phone's
            // software decoders are tried first, and frames are given to the decoder the simple way.
            rf.forceDisableMediaCodecAsynchronousQueueing();
            rf.setMediaCodecSelector(new androidx.media3.exoplayer.mediacodec.MediaCodecSelector() {
                @Override public java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> getDecoderInfos(String mime, boolean secure, boolean tunneling)
                        throws androidx.media3.exoplayer.mediacodec.MediaCodecUtil.DecoderQueryException {
                    java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> l = new java.util.ArrayList<>(
                            androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling));
                    if (mime != null && mime.startsWith("video/")) {
                        java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> sw = new java.util.ArrayList<>(), hw = new java.util.ArrayList<>();
                        for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo i : l) (i.softwareOnly ? sw : hw).add(i);
                        sw.addAll(hw);
                        return sw;
                    }
                    return l;
                }
            });
        }
        // Start after 0.7 s of video instead of 2.5 s (and 1.5 s after a stall): channels open faster.
        // The video kept ahead has a size cap: a TV box with little memory froze after a few minutes of a
        // high-quality stream when 50 s of it were held.
        boolean light = Device.light(this);
        androidx.media3.exoplayer.DefaultLoadControl lc = new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(light ? 8000 : 12000, light ? 20000 : 40000, 700, 1500)
                .setTargetBufferBytes((light ? 24 : 64) * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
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
                .setReleaseTimeoutMs(600)        // a TV box whose decoder hangs: never hold the screen long
                .setDetachSurfaceTimeoutMs(600)
                .build();
        player.setVideoSurfaceView(surface);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING && seenReady) { ui.removeCallbacks(stall); ui.postDelayed(stall, 15000); }
                else ui.removeCallbacks(stall);
                if (state == Player.STATE_READY) {
                    seenReady = true;
                    ui.removeCallbacks(steady); ui.postDelayed(steady, 30000);
                    ui.postDelayed(openShutter, 1500); // a stream with sound only never shows a frame
                    if (live != null) live.onReady();
                    if (vodS != null) vodS.onReady();
                } else if (state == Player.STATE_ENDED) { if (vodS != null) vodS.ended(); }
            }
            @Override public void onPlayWhenReadyChanged(boolean play, int reason) { updatePip(); }
            @Override public void onRenderedFirstFrame() { ui.removeCallbacks(openShutter); shutter.setVisibility(View.GONE); }
            @Override public void onPlayerError(PlaybackException e) {
                if (reconnect(e)) return;
                if (live != null) live.failed(); else if (vodS != null) vodS.failed();
            }
            @Override public void onCues(CueGroup cg) {
                StringBuilder sb = new StringBuilder();
                for (Cue c : cg.cues) if (c.text != null) { if (sb.length() > 0) sb.append('\n'); sb.append(c.text); }
                if (vodS != null) vodS.cue(sb.toString());
            }
            @Override public void onVideoSizeChanged(VideoSize v) {
                if (v.width > 0 && v.height > 0) { vw = v.width * v.pixelWidthHeightRatio; vh = v.height; fitSurface(); updatePip(); }
            }
        });
    }

    private int playSeq;

    /* ---- the stream broke after it had played (a short cut of the line or of the internet): it is opened
       again quietly, up to 6 times, before the error is shown. A channel that never started is not retried here. */
    private boolean seenReady;
    private int retries;
    private final Runnable steady = new Runnable() { @Override public void run() { retries = 0; } }; // played 30 s: a fresh count
    private final Runnable stall = new Runnable() { @Override public void run() {
        // waiting for data 15 s without an error (a dead connection): treated like a cut
        if (player != null && player.getPlaybackState() == Player.STATE_BUFFERING && !reconnect(null)) {
            if (live != null) live.failed(); else if (vodS != null) vodS.failed();
        }
    } };

    private boolean reconnect(PlaybackException e) {
        if (player == null || !seenReady || retries >= 6) return false;
        if (e != null && e.errorCode >= 4000 && e.errorCode < 5000) return false; // the decoder, not the line: retrying will not help
        retries++;
        ui.removeCallbacks(steady);
        ui.removeCallbacks(stall);
        final int seq = playSeq;
        final boolean behind = e != null && e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW;
        ui.postDelayed(new Runnable() { @Override public void run() {
            if (seq != playSeq || player == null) return;
            if (live != null || behind) player.seekToDefaultPosition(); // live: back to now
            player.prepare();
            player.setPlayWhenReady(true);
        } }, Math.min(4000, 800L * retries));
        return true;
    }

    /** Opens an address outside the app: its own app (WhatsApp, YouTube…) or the browser. */
    @Override public void openOutside(String url) {
        try {
            Intent i = url.startsWith("intent:") ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(i);
        } catch (Exception e) { /* no app can open it */ }
    }

    /** A .m3u link that is not HLS is a small list: play the first stream in it. */
    private static boolean isM3uList(String url) {
        return url.matches("(?i).*\\.m3u([?#].*)?$") || url.matches("(?i).*[?&](type|output)=m3u(_plus)?(&.*)?$");
    }

    private void playUrl(final String url, final double startSec) {
        Diag.at((live != null ? "live" : "film") + " playing");
        final int seq = ++playSeq;
        if (isM3uList(url)) {
            ensurePlayer();
            if (player != null) player.stop();
            videoBox.setVisibility(View.VISIBLE);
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
        seenReady = false; retries = 0;
        ui.removeCallbacks(steady); ui.removeCallbacks(stall);
        ui.removeCallbacks(openShutter);
        shutter.setVisibility(live == null ? View.VISIBLE : View.GONE); // films and episodes; live keeps quick switching
        MediaItem.Builder b = new MediaItem.Builder().setUri(Uri.parse(url));
        if (forceHls || url.matches("(?i).*\\.m3u8?(\\?.*)?$")) b.setMimeType(MimeTypes.APPLICATION_M3U8);
        else if (url.matches("(?i).*\\.ts(\\?.*)?$")) b.setMimeType(MimeTypes.VIDEO_MP2T); // no guessing of the format: starts sooner
        player.setMediaItem(b.build(), startSec > 0 ? (long) (startSec * 1000) : C.TIME_UNSET);
        player.prepare();
        player.setPlayWhenReady(true);
        videoBox.setVisibility(View.VISIBLE);
    }

    private void stopVideo() {
        releasePlayer();
        videoBox.setVisibility(View.GONE);
    }

    /** Leaving a video: the player is let go entirely (its decoder, its buffer), before the picture's
     *  surface goes away. Some TV boxes hang for good when the surface is taken from a running decoder,
     *  and a kept decoder and buffer leave too little memory for the lists. A new one starts in a moment. */
    private void releasePlayer() {
        Diag.at("left the player");
        seenReady = false;
        ui.removeCallbacks(steady); ui.removeCallbacks(stall);
        gateGo = null;
        playSeq++;
        if (player == null) return;
        ExoPlayer p = player;
        player = null;
        try { p.stop(); p.clearVideoSurface(); } catch (Throwable ignored) { }
        try { p.release(); } catch (Throwable ignored) { }
    }

    private boolean tvLike() {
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

    /** A TV that cuts the picture's edges: everything moves in by this much (thousandths of the screen). */
    private void setMargin(int pm) {
        pm = Math.max(0, Math.min(80, pm));
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int px = Math.round(dm.widthPixels * pm / 1000f), py = Math.round(dm.heightPixels * pm / 1000f);
        root.setPadding(px, py, px, py);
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

    /* ---------- Picture in picture: leaving the app while something plays keeps it in a small window ---------- */
    private boolean videoPlaying() {
        return player != null && (live != null || vodS != null) && player.getPlayWhenReady()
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
        if (ads != null) ads.setPip(on);
        if (!on) {
            if (live != null) { live.bringToFront(); if (live instanceof PhoneLive) ((PhoneLive) live).afterPip(); }
            if (vodS instanceof PhoneVod) { vodS.bringToFront(); ((PhoneVod) vodS).afterPip(); }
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
        if (on) { setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE); hideBars(); }
        else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            setRequestedOrientation(normalOrientation());
        }
    }

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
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
        engine.adGate(place, seq);
        ui.postDelayed(new Runnable() { @Override public void run() { if (seq == gateSeq && !gateWaiting) adGoNow(seq); } }, 3000);
    }

    private void adGoNow(int seq) {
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
        boolean hide = cover || top == null || natFull || inPip || (isTv() && top != homeS);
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
            @Override public void stop() { releasePlayer(); }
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
            @Override public void stop() { releasePlayer(); }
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
            @Override public void stop() { releasePlayer(); }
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

    /** After a screen closes: the one below it takes the keys. */
    private void focusBack() {
        if (houseAd != null) houseAd.requestFocus();
        else if (load != null) load.requestFocus();
        else if (live != null) live.requestFocus();
        else if (vodS != null) vodS.requestFocus();
        else if (loginS != null && loginS.getVisibility() == View.VISIBLE) loginS.focusMain();
        else if (setS != null && setS.getVisibility() == View.VISIBLE) setS.focusMain();
        else if (srchS != null && srchS.getVisibility() == View.VISIBLE) srchS.focusMain();
        else if (homeS != null && homeS.getVisibility() == View.VISIBLE) ((HomeUi) homeS).focusMain();
        else root.requestFocus();
    }

    private void showHome(String json) {
        if (homeS == null) {
            HomeScreen.Host hh = new HomeScreen.Host() {
                @Override public void js(String code) { MainActivity.this.js(code); }
                @Override public void exit() { if (!enterPip()) finish(); }
            };
            homeS = isTv() ? new HomeScreen(this, hh) : new PhoneHome(this, hh);
            homeS.setVisibility(View.GONE);
            root.addView(homeS, root.indexOfChild(videoBox) + 1, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (json.equals(lastHome)) return; // the same: nothing is built again (the account check every 2 min)
        lastHome = json;
        ((HomeUi) homeS).update(json);
    }
    private String lastHome;

    private void homeVisible(boolean on) {
        if (homeS == null) return;
        boolean was = homeS.getVisibility() == View.VISIBLE;
        homeS.setVisibility(on ? View.VISIBLE : View.GONE);
        if (live != null || vodS != null) return; // a screen above it has the keys
        if (on && !was && load == null) ((HomeUi) homeS).focusMain();
        else if (!on && was) focusBack();
    }

    private void showLogin(String json) {
        if (loginS == null) {
            LoginScreen.Host lh = new LoginScreen.Host() {
                @Override public void js(String code) { MainActivity.this.js(code); }
                @Override public void exit() { finish(); }
            };
            loginS = isTv() ? new LoginScreen(this, lh) : new PhoneLogin(this, lh);
            loginS.setVisibility(View.GONE);
            int at = root.indexOfChild(homeS != null ? homeS : videoBox) + 1;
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
            int at = root.indexOfChild(homeS != null ? homeS : videoBox) + 1;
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
            int at = root.indexOfChild(homeS != null ? homeS : videoBox) + 1;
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
            load.requestFocus();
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
            @Override public void stop() { releasePlayer(); }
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

    /* ---------------- what the engine asks ---------------- */
    @Override public Context ctx() { return this; }
    @Override public boolean isTv() { return tvLike(); }
    @Override public void home(String json) { showHome(json); }
    @Override public void homeShow(boolean on) { homeVisible(on); }
    @Override public void loadShow(String json) { showLoad(json); }
    @Override public void loadHide() { hideLoadScreen(); }
    @Override public void login(String json) { showLogin(json); }
    @Override public void loginShow(boolean on) { loginVisible(on); }
    @Override public void loginErr(String m) { if (loginS != null && loginS.getVisibility() == View.VISIBLE) loginS.error(m); else toast(m); }
    @Override public void settings(String json) { showSettings(json); }
    @Override public void settingsShow(boolean on) { settingsVisible(on); }
    @Override public void search(String json) { showSearch(json); }
    @Override public void searchShow(boolean on) { searchVisible(on); }
    @Override public void sheet(String json) { showSheet(json); }
    @Override public void sheetHide() { if (sheet != null) sheet.hide(); }
    @Override public void openLive(String cfg) { Diag.at("live list"); openLiveScreen(cfg); }
    @Override public void openVod(String kind, String cfg) { Diag.at(kind + " list"); openVodScreen(kind, cfg); }
    @Override public void vodInfo(String id, String json) { if (vodS != null) vodS.onInfo(id, json); }
    private android.widget.ProgressBar spin;
    @Override public void busy(boolean on) {
        if (on && spin == null) {
            spin = new android.widget.ProgressBar(this);
            int sz = (int) (48 * getResources().getDisplayMetrics().density);
            root.addView(spin, new FrameLayout.LayoutParams(sz, sz, android.view.Gravity.CENTER));
            spin.setTranslationZ(50);
        } else if (!on && spin != null) { root.removeView(spin); spin = null; }
    }

    @Override public void toast(String m) { if (m != null && !m.isEmpty()) android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show(); }
    @Override public void exit() { if (!enterPip()) finish(); }
    @Override public void ready() { }
    @Override public void margin(int pm) { setMargin(pm); }
    @Override public String pushToken() { return getSharedPreferences("push", MODE_PRIVATE).getString("token", ""); }
    @Override public void copy(String text) {
        try { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("id", text)); } catch (Exception ignored) { }
    }
    @Override public void adGo(int seq) { adGoNow(seq); }
    @Override public void adWait(int seq) { if (seq != gateSeq) return; gateWaiting = true; if (player != null) player.setPlayWhenReady(false); }
    @Override public AdsBridge ads() { return ads; }
    @Override public boolean screenOpen() { return live != null || vodS != null; }
    @Override public void houseAd(JSONObject ad, int secs, int skip, final Runnable closed) {
        if (houseAd != null) root.removeView(houseAd);
        houseAd = new HouseAd(this, ad, secs, skip, new HouseAd.Host() {
            @Override public void open(String link) { engine.openLink(link); }
            @Override public void closed() {
                if (houseAd != null) root.removeView(houseAd);
                houseAd = null;
                focusBack();
                closed.run();
            }
        });
        houseAd.setTranslationZ(60 * getResources().getDisplayMetrics().density);
        root.addView(houseAd, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /* ---------------- the back key ---------------- */
    private static final KeyEvent BACK_UP = new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK);

    @Override
    public void onBackPressed() {
        if (houseAd != null) { houseAd.back(); return; }
        if (load != null) return; // the list is being prepared
        if (sheet != null && sheet.shown()) { sheet.dispatchKeyEvent(BACK_UP); return; }
        if (live != null) { if (live instanceof PhoneLive) ((PhoneLive) live).back(); else live.close(); return; }
        if (vodS != null) { vodS.dispatchKeyEvent(BACK_UP); return; }
        if (srchS != null && srchS.getVisibility() == View.VISIBLE) { srchS.dispatchKeyEvent(BACK_UP); return; }
        if (setS != null && setS.getVisibility() == View.VISIBLE) { setS.dispatchKeyEvent(BACK_UP); return; }
        if (loginS != null && loginS.getVisibility() == View.VISIBLE) { loginS.dispatchKeyEvent(BACK_UP); return; }
        if (homeS != null && homeS.getVisibility() == View.VISIBLE) { homeS.dispatchKeyEvent(BACK_UP); return; }
        if (!enterPip()) finish();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && natFull) hideBars();
        if (focus && getCurrentFocus() == null) focusBack();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode()) return; // still watching in the small window
        if (player != null && player.getPlayWhenReady()) player.setPlayWhenReady(false);
        if (engine != null) engine.pause();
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
        if (engine != null) engine.resume();
        if (live != null && player != null && player.getMediaItemCount() > 0) player.setPlayWhenReady(true);
        if (vodS != null && vodS.mode() == 2 && player != null && player.getMediaItemCount() > 0) player.setPlayWhenReady(true);
    }

    /** the system is short of memory, or the app went to the background: the pictures kept in memory go
     *  (they come back from the disk), so the system has less reason to close the app. */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) Logos.trim(level >= TRIM_MEMORY_UI_HIDDEN ? 0 : 50);
    }

    @Override
    protected void onDestroy() {
        if (ads != null) ads.destroy();
        if (Build.VERSION.SDK_INT >= 26) try { unregisterReceiver(pipReceiver); } catch (Exception ignored) { }
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
}
