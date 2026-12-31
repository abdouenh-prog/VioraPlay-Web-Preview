package com.vioraplay.tv;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.interfaces.IVLCVout;

import java.util.ArrayList;

/**
 * The video player: VLC. Channels and films play through it (http, MPEG-TS, HLS, MKV, MP4, HEVC, AC3…).
 * One player per video: leaving a video stops it in the background, then lets go of the picture and frees it,
 * so the screen never waits on a stuck decoder.
 */
final class Video {
    interface Events {
        void ready();             // the video plays
        void firstFrame();        // the picture shows
        void error(boolean cut);  // it does not open (false), or it broke after it played (true)
        void ended();             // a film reached its end
        void size(int w, int h);  // the picture's shape (for picture in picture)
    }

    private static LibVLC vlc;
    private static boolean broken; // the native player could not load (tests on a computer)

    private final Context c;
    private final android.widget.FrameLayout box;           // the video's place on the screen
    private final android.view.SurfaceView pic, subs;      // the picture, and subtitles that come with a film
    private final Events ev;
    private int picW, picH;                                // the picture's shape (0: not known yet)
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    /** VLC is only asked from here, one request after the other, never from the screen: a stream that does not
     *  answer holds this thread, not the screen and the remote. Each video has its own, dropped when it goes. */
    private java.util.concurrent.ExecutorService cmd;
    private boolean ready, live, want;
    private volatile long lastTime = -1, len; // what VLC said last: the screen reads these, it never waits for VLC
    private long lastMove, started;
    private String lastUrl = "";
    /** a video that shows nothing after this long does not open: the screen says so, it does not wait for ever */
    static final long OPEN_LIMIT = 20000, VOD_LIMIT = 25000; // a film still not open then is opened again quietly (MainActivity.reopen)
    private String info = "";

    Video(Context c, android.widget.FrameLayout box, android.view.SurfaceView pic, android.view.SurfaceView subs, Events ev) {
        this.c = c.getApplicationContext(); this.box = box; this.pic = pic; this.subs = subs; this.ev = ev;
        // the box changes size (small preview, full screen, turned sideways): the picture follows it
        box.addOnLayoutChangeListener(new android.view.View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(android.view.View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (r - l != or - ol || b - t != ob - ot) ui.post(new Runnable() { @Override public void run() { fit(); } });
            }
        });
    }

    /** The picture as big as the box allows, its shape kept (black bars where the shapes differ). */
    /** the viewer's choice (the button over the player): the picture fills the whole screen, its edges cut, no black bars */
    static boolean fill;
    static void loadFill(Context c) { fill = c.getSharedPreferences("player", Context.MODE_PRIVATE).getBoolean("fill", false); }
    static void setFill(Context c, boolean on) { fill = on; c.getSharedPreferences("player", Context.MODE_PRIVATE).edit().putBoolean("fill", on).apply(); }

    void fit() {
        int bw = box.getWidth(), bh = box.getHeight();
        if (bw <= 0 || bh <= 0) return;
        int w = bw, h = bh;
        // filling only when the video takes the whole screen: a small player keeps its picture inside its frame
        android.view.View root = box.getRootView();
        boolean whole = root != null && bw >= root.getWidth() - 2 && bh >= root.getHeight() - 2;
        // the small window (picture in picture) always shows the whole picture
        if (android.os.Build.VERSION.SDK_INT >= 24 && box.getContext() instanceof android.app.Activity
                && ((android.app.Activity) box.getContext()).isInPictureInPictureMode()) whole = false;
        if (picW > 0 && picH > 0) {
            double r = (double) picW / picH;
            boolean wider = bw / (double) bh > r;
            if (fill && whole) { if (wider) h = (int) Math.round(bw / r); else w = (int) Math.round(bh * r); }
            else if (wider) w = (int) Math.round(bh * r); else h = (int) Math.round(bw / r);
        }
        final MediaPlayer p = mp;
        final int fw = fill && whole ? w : bw, fh = fill && whole ? h : bh;
        if (p != null) ask(new Runnable() { @Override public void run() { p.getVLCVout().setWindowSize(fw, fh); } });
        setSize(pic, w, h);
        setSize(subs, w, h);
    }

    private static void setSize(android.view.View v, int w, int h) {
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && lp.width == w && lp.height == h) return;
        v.setLayoutParams(new android.widget.FrameLayout.LayoutParams(w, h, android.view.Gravity.CENTER));
    }

    /** VLC made ready a moment after the app opens, off the screen's thread, so the first channel starts at once. */
    static void warm(final Context c) {
        if ("robolectric".equals(android.os.Build.FINGERPRINT)) return; // tests on a computer: no native player there
        final Context a = c.getApplicationContext();
        Thread t = new Thread(new Runnable() { @Override public void run() {
            try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
            lib(a);
        } }, "vlc-warm");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    /** the TV the video goes to (null: this screen); set before play, VLC takes it when the video opens */
    private org.videolan.libvlc.RendererItem renderer;
    void renderer(org.videolan.libvlc.RendererItem r) { renderer = r; }
    static LibVLC vlcFor(Context c) { return lib(c.getApplicationContext()); }

    private static synchronized LibVLC lib(Context c) {
        if (vlc != null || broken) return vlc;
        try {
            ArrayList<String> o = new ArrayList<>();
            o.add("--http-reconnect");
            o.add("--avcodec-skiploopfilter=1");      // lighter software decoding on weak boxes, as VLC does
            o.add("--avcodec-skip-frame=0");
            o.add("--avcodec-skip-idct=0");
            o.add("--audio-time-stretch");
            o.add("--no-spdif");                     // sound is decoded here, not sent raw to the TV over HDMI
            o.add("--no-stats");
            o.add("--no-sub-autodetect-file");
            o.add("--deinterlace=-1");               // interlaced TV channels: smoothed only when needed
            o.add("--deinterlace-mode=blend");
            vlc = new LibVLC(c, o);
            vlc.setUserAgent("VLC media player", Net.PLAYER_UA);
        } catch (Throwable t) { broken = true; vlc = null; }
        return vlc;
    }

    boolean has() { return mp != null; }

    /** start a video: live (a channel) or a film from a second (0 from the start); soft: software decoding */
    void play(String url, double startSec, boolean isLive, boolean soft) {
        // the same film opened again after a cut: its length is kept, and the time shows where it goes on, never 0:00
        long keepLen = !isLive && url.equals(lastUrl) ? len : 0;
        release();
        lastUrl = url;
        len = keepLen;
        lastTime = !isLive && startSec > 0 ? (long) (startSec * 1000) : -1;
        LibVLC l = lib(c);
        if (l == null) { ui.post(new Runnable() { @Override public void run() { ev.error(false); } }); return; }
        live = isLive; ready = false; want = true; info = "";
        picW = 0; picH = 0;
        lastMove = started = System.currentTimeMillis();
        saidError = false;
        try {
            final MediaPlayer p = new MediaPlayer(l);
            mp = p;
            cmd = java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                @Override public Thread newThread(Runnable r) { Thread t = new Thread(r, "vlc-cmd"); t.setDaemon(true); return t; }
            });
            final org.videolan.libvlc.RendererItem rr = isLive ? null : renderer;
            final Media m = new Media(l, Uri.parse(url));
            m.setHWDecoderEnabled(!soft, false);
            int cache = isLive ? (Device.light(c) ? 2000 : 1500) : (Device.light(c) ? 2500 : 2000); // less to fill: it starts sooner
            m.addOption(":network-caching=" + cache);
            m.addOption(":live-caching=" + cache);
            m.addOption(":http-reconnect");
            m.addOption(":http-user-agent=" + Net.PLAYER_UA);
            if (!isLive && startSec > 1) m.addOption(":start-time=" + (long) startSec);
            p.setEventListener(new MediaPlayer.EventListener() {
                @Override public void onEvent(MediaPlayer.Event e) { if (p == mp) event(p, e); }
            });
            IVLCVout vo = p.getVLCVout();
            vo.setVideoView(pic);
            vo.setSubtitlesView(subs); // subtitles that come with the film show by themselves
            vo.attachViews(new IVLCVout.OnNewVideoLayoutListener() {
                @Override public void onNewVideoLayout(IVLCVout v, int w, int h, final int vw, final int vh, final int sarNum, final int sarDen) {
                    ui.post(new Runnable() { @Override public void run() {
                        if (p != mp || vw <= 0 || vh <= 0) return;
                        picW = sarNum > 0 && sarDen > 0 ? (int) ((long) vw * sarNum / sarDen) : vw;
                        picH = vh;
                        fit();
                    } });
                }
            });
            fit();
            ask(new Runnable() { @Override public void run() {
                p.setMedia(m);
                m.release();
                p.setAspectRatio(null);
                p.setScale(0);
                if (rr != null) p.setRenderer(rr);
                p.play();
            } });
            ui.removeCallbacks(watch);
            ui.postDelayed(watch, 2000);
        } catch (Throwable t) {
            mp = null;
            ui.post(new Runnable() { @Override public void run() { ev.error(false); } });
        }
    }

    /** a request to VLC, in the background (see cmd) */
    private void ask(final Runnable r) {
        java.util.concurrent.ExecutorService e = cmd;
        if (e == null) return;
        try { e.execute(new Runnable() { @Override public void run() { try { r.run(); } catch (Throwable ignored) { } } }); }
        catch (Throwable ignored) { } // the video went already
    }

    private void event(MediaPlayer p, MediaPlayer.Event e) {
        switch (e.type) {
            case MediaPlayer.Event.Vout:
                if (e.getVoutCount() > 0) {
                    markReady();
                    ui.postDelayed(new Runnable() { @Override public void run() { if (p == mp) ev.firstFrame(); } }, 150);
                    ask(new Runnable() { @Override public void run() {
                        final IMedia.VideoTrack v = p.getCurrentVideoTrack();
                        if (v == null || v.width <= 0 || v.height <= 0) return;
                        ui.post(new Runnable() { @Override public void run() {
                            if (p != mp) return;
                            int w = v.sarDen > 0 && v.sarNum > 0 ? v.width * v.sarNum / v.sarDen : v.width;
                            ev.size(w, v.height);
                            info = (v.codec == null ? "" : v.codec) + " " + v.width + "x" + v.height;
                        } });
                    } });
                }
                break;
            case MediaPlayer.Event.Playing:
                lastMove = System.currentTimeMillis();
                // a stream with sound only never makes a picture: it counts as playing after a moment
                ui.postDelayed(new Runnable() { @Override public void run() { if (p == mp && want) markReady(); } }, 1500);
                break;
            case MediaPlayer.Event.TimeChanged:
                long t = e.getTimeChanged();
                if (t <= 0 && lastTime > 5000 && !ready) break; // still opening where it was: the bar keeps that time
                if (t != lastTime) { lastTime = t; lastMove = System.currentTimeMillis(); if (t > 0) markReady(); }
                break;
            case MediaPlayer.Event.LengthChanged:
                len = e.getLengthChanged();
                break;
            case MediaPlayer.Event.EncounteredError:
                want = false;
                saidError = true;
                ev.error(ready);
                break;
            case MediaPlayer.Event.EndReached:
                want = false;
                // a film at its end is the end; a channel, or a film cut far from its end, is a broken stream
                if (!live && len > 0 && lastTime > len - 30000) ev.ended();
                else { saidError = true; ev.error(ready); }
                break;
        }
    }

    /** the error was said (it did not open in time, it stopped, VLC complained) but the video goes on all the same:
     *  the screens are told it plays, so the message goes */
    private boolean saidError;
    private void markReady() {
        lastMove = System.currentTimeMillis();
        if (saidError) { saidError = false; want = true; ready = true; ev.ready(); ui.removeCallbacks(watch); ui.postDelayed(watch, 2000); return; }
        if (ready) return;
        ready = true;
        ev.ready();
    }

    /** a stream that stopped moving for 15 s while it should play (a dead connection): a broken stream */
    private final Runnable watch = new Runnable() { @Override public void run() {
        if (mp == null) return;
        long now = System.currentTimeMillis();
        if (want && ready && now - lastMove > (live ? 10000 : 15000)) { /* a stuck channel is reopened sooner */ want = false; saidError = true; ev.error(true); return; }
        long limit = live ? OPEN_LIMIT : VOD_LIMIT; // a film or an episode can take long on a slow server: the ring waits for it
        if (want && !ready && now - started > limit) { Diag.note("a video did not open in " + (limit / 1000) + " s"); want = false; saidError = true; ev.error(false); return; }
        ui.postDelayed(this, 2000);
    } };

    /** Let the video go without the screen ever waiting on the decoder. The player is stopped in the background
     *  while the picture is still there (a decoder that loses its picture while it runs can freeze a TV box);
     *  the screen waits half a second at most for that, then lets go of the picture: VLC is told the picture
     *  is gone already, so it does not wait on the screen's thread for a decoder that does not answer
     *  (what froze some boxes when leaving a film). The player is freed in the background once the picture is let go. */
    void release() {
        ui.removeCallbacks(watch);
        final MediaPlayer p = mp;
        mp = null;
        ready = false; want = false; lastTime = -1; len = 0;
        final java.util.concurrent.ExecutorService e = cmd;
        cmd = null;
        if (e != null) e.shutdownNow(); // requests not sent yet are dropped; one being answered ends by itself
        if (p == null) return;
        try { p.setEventListener(null); } catch (Throwable ignored) { }
        Diag.begin("closing a video " + info);
        final java.util.concurrent.CountDownLatch stopped = new java.util.concurrent.CountDownLatch(1), detached = new java.util.concurrent.CountDownLatch(1);
        new Thread(new Runnable() { @Override public void run() {
            try { p.stop(); } catch (Throwable ignored) { }
            stopped.countDown();
            try { detached.await(); } catch (InterruptedException ignored) { }
            try { p.release(); } catch (Throwable ignored) { }
            Diag.end();
        } }, "vlc-release").start();
        try { stopped.await(500, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
        noVout(p);
        try { p.getVLCVout().detachViews(); } catch (Throwable ignored) { }
        detached.countDown();
    }

    /** VLC, told the picture goes away, turns the video off and waits for that on the screen's thread when it
     *  still counts a picture: the player is stopped (or stopping) here already, so it is told there is none. */
    private static void noVout(MediaPlayer p) {
        try {
            java.lang.reflect.Field f = MediaPlayer.class.getDeclaredField("mVoutCount");
            f.setAccessible(true);
            f.setInt(p, 0);
        } catch (Throwable ignored) { }
    }

    void setPlay(final boolean on) {
        final MediaPlayer p = mp;
        if (p == null) return;
        want = on;
        lastMove = System.currentTimeMillis();
        if (on && !ready) started = lastMove; // asked again: a new wait
        ask(new Runnable() { @Override public void run() { if (on) p.play(); else p.pause(); } });
    }
    boolean wantPlay() { return mp != null && want; }
    /** playing is asked for, but nothing moves yet (opening) or for a moment (the network): the turning ring shows */
    boolean waiting() { return mp != null && want && (!ready || System.currentTimeMillis() - lastMove > 1500); }
    void toggle() { setPlay(!want); }
    long pos() { return mp == null ? 0 : Math.max(0, lastTime); }
    long dur() { return mp == null || live ? 0 : Math.max(0, len); }
    void seek(long ms) {
        final MediaPlayer p = mp;
        if (p == null) return;
        final long to = Math.max(0, ms);
        lastMove = System.currentTimeMillis();
        lastTime = to; // the bar moves at once; VLC's next time follows
        ask(new Runnable() { @Override public void run() { p.setTime(to); } });
    }
    boolean isReady() { return ready; }
    String info() { return info; }
}
