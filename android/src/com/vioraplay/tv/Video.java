package com.vioraplay.tv;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.util.ArrayList;

/**
 * The video player: VLC. Channels and films play through it (http, MPEG-TS, HLS, MKV, MP4, HEVC, AC3…).
 * One player per video: leaving a video detaches the picture first, then the player is stopped and let go
 * in the background, so the screen never waits on a stuck decoder.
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
    private final VLCVideoLayout view;
    private final Events ev;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    private boolean ready, live, want;
    private long lastMove, lastTime = -1, len;
    private String info = "";

    Video(Context c, VLCVideoLayout view, Events ev) { this.c = c.getApplicationContext(); this.view = view; this.ev = ev; }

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
        release();
        LibVLC l = lib(c);
        if (l == null) { ui.post(new Runnable() { @Override public void run() { ev.error(false); } }); return; }
        live = isLive; ready = false; want = true; lastTime = -1; len = 0; info = "";
        lastMove = System.currentTimeMillis();
        try {
            final MediaPlayer p = new MediaPlayer(l);
            mp = p;
            Media m = new Media(l, Uri.parse(url));
            m.setHWDecoderEnabled(!soft, false);
            int cache = isLive ? (Device.light(c) ? 2000 : 1500) : 3000;
            m.addOption(":network-caching=" + cache);
            m.addOption(":live-caching=" + cache);
            m.addOption(":http-reconnect");
            m.addOption(":http-user-agent=" + Net.PLAYER_UA);
            if (!isLive && startSec > 1) m.addOption(":start-time=" + (long) startSec);
            p.setMedia(m);
            m.release();
            p.setEventListener(new MediaPlayer.EventListener() {
                @Override public void onEvent(MediaPlayer.Event e) { if (p == mp) event(p, e); }
            });
            p.attachViews(view, null, true, false); // subtitles that come with the film show by themselves
            p.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT);
            p.play();
            ui.removeCallbacks(watch);
            ui.postDelayed(watch, 2000);
        } catch (Throwable t) {
            mp = null;
            ui.post(new Runnable() { @Override public void run() { ev.error(false); } });
        }
    }

    private void event(MediaPlayer p, MediaPlayer.Event e) {
        switch (e.type) {
            case MediaPlayer.Event.Vout:
                if (e.getVoutCount() > 0) {
                    markReady();
                    ui.postDelayed(new Runnable() { @Override public void run() { if (p == mp) ev.firstFrame(); } }, 150);
                    try {
                        IMedia.VideoTrack v = p.getCurrentVideoTrack();
                        if (v != null && v.width > 0 && v.height > 0) {
                            int w = v.sarDen > 0 && v.sarNum > 0 ? v.width * v.sarNum / v.sarDen : v.width;
                            ev.size(w, v.height);
                            info = (v.codec == null ? "" : v.codec) + " " + v.width + "x" + v.height;
                        }
                    } catch (Throwable ignored) { }
                }
                break;
            case MediaPlayer.Event.Playing:
                lastMove = System.currentTimeMillis();
                // a stream with sound only never makes a picture: it counts as playing after a moment
                ui.postDelayed(new Runnable() { @Override public void run() { if (p == mp && p.isPlaying()) markReady(); } }, 1500);
                break;
            case MediaPlayer.Event.TimeChanged:
                long t = e.getTimeChanged();
                if (t != lastTime) { lastTime = t; lastMove = System.currentTimeMillis(); if (t > 0) markReady(); }
                break;
            case MediaPlayer.Event.LengthChanged:
                len = e.getLengthChanged();
                break;
            case MediaPlayer.Event.EncounteredError:
                want = false;
                ev.error(ready);
                break;
            case MediaPlayer.Event.EndReached:
                want = false;
                // a film at its end is the end; a channel, or a film cut far from its end, is a broken stream
                if (!live && len > 0 && lastTime > len - 30000) ev.ended();
                else ev.error(ready);
                break;
        }
    }

    private void markReady() {
        lastMove = System.currentTimeMillis();
        if (ready) return;
        ready = true;
        ev.ready();
    }

    /** a stream that stopped moving for 15 s while it should play (a dead connection): a broken stream */
    private final Runnable watch = new Runnable() { @Override public void run() {
        if (mp == null) return;
        if (want && ready && System.currentTimeMillis() - lastMove > 15000) { want = false; ev.error(true); return; }
        ui.postDelayed(this, 2000);
    } };

    /** let the video go: the picture is detached now, the player stops and is freed in the background */
    void release() {
        ui.removeCallbacks(watch);
        final MediaPlayer p = mp;
        mp = null;
        ready = false; want = false;
        if (p == null) return;
        try { p.setEventListener(null); } catch (Throwable ignored) { }
        try { p.detachViews(); } catch (Throwable ignored) { }
        Diag.begin("closing a video " + info);
        new Thread(new Runnable() { @Override public void run() {
            try { p.stop(); } catch (Throwable ignored) { }
            try { p.release(); } catch (Throwable ignored) { }
            Diag.end();
        } }, "vlc-release").start();
    }

    void setPlay(boolean on) {
        if (mp == null) return;
        want = on;
        lastMove = System.currentTimeMillis();
        try { if (on) mp.play(); else mp.pause(); } catch (Throwable ignored) { }
    }
    boolean wantPlay() { return mp != null && want; }
    void toggle() { setPlay(!want); }
    long pos() { try { return mp == null ? 0 : Math.max(0, mp.getTime()); } catch (Throwable t) { return 0; } }
    long dur() { try { return mp == null || live ? 0 : Math.max(0, mp.getLength()); } catch (Throwable t) { return 0; } }
    void seek(long ms) { if (mp == null) return; lastMove = System.currentTimeMillis(); try { mp.setTime(Math.max(0, ms)); } catch (Throwable ignored) { } }
    boolean isReady() { return ready; }
    String info() { return info; }
}
