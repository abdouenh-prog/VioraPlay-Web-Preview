package com.vioraplay.tv;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Why the app hung or closed on a device: kept in a small file and sent to the panel (it shows with the
 * customers' messages). A hang is sent at once from the background, while the screen is still stuck; a close
 * at the next start. Only the device, memory, the code's place, the last remote keys and steps are sent.
 */
final class Diag {
    private static File file;
    private static Context app;
    private static volatile long beat;
    private static volatile String where = "";
    private static volatile Runnable sender;
    /** the last remote keys (with what had the focus) and the last notes: what led to a hang */
    private static final java.util.ArrayDeque<String> keys = new java.util.ArrayDeque<>(), notes = new java.util.ArrayDeque<>();

    private Diag() { }

    static void install(Context c) {
        if (file != null || "robolectric".equals(Build.FINGERPRINT)) return;
        app = c.getApplicationContext();
        file = new File(app.getFilesDir(), "diag.txt");
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try { write("CLOSED " + e + "\n" + trace(e.getStackTrace())); } catch (Throwable ignored) { }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
        // a step that never finished last time: the box froze during it
        File step = new File(app.getFilesDir(), "step.txt");
        if (step.exists() && !file.exists()) {
            try {
                FileInputStream in = new FileInputStream(step);
                byte[] d = new byte[300];
                int n = in.read(d);
                in.close();
                String w = n > 0 ? new String(d, 0, n, StandardCharsets.UTF_8).split("\n")[0] : "";
                write("FROZE during: " + w + "\n");
            } catch (Throwable ignored) { }
        }
        step.delete();
        // the screen's thread answers every second; one that has not answered for 6 s is hanging
        final Handler main = new Handler(Looper.getMainLooper());
        // a clock that stops while the device sleeps and never jumps when the time is set
        beat = android.os.SystemClock.uptimeMillis();
        Thread w = new Thread(new Runnable() { @Override public void run() {
            boolean told = false;
            while (true) {
                main.post(new Runnable() { @Override public void run() { beat = android.os.SystemClock.uptimeMillis(); } });
                long t0 = android.os.SystemClock.uptimeMillis();
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                long now = android.os.SystemClock.uptimeMillis();
                if (now - t0 > 4000) { beat = now; continue; } // this watch itself was held up: the whole device was paused, not the screen
                long late = now - beat;
                if (late > 6000 && !told) {
                    told = true;
                    try { write("HUNG " + (late / 1000) + "s\n" + trace(Looper.getMainLooper().getThread().getStackTrace()) + others()); } catch (Throwable ignored) { }
                    Runnable s = sender;
                    if (s != null) try { s.run(); } catch (Throwable ignored) { } // now: the screen may never come back
                } else if (late < 2000) told = false;
            }
        } }, "watch");
        w.setDaemon(true);
        w.setPriority(Thread.MIN_PRIORITY);
        w.start();
    }

    /** A step that can freeze the whole box (closing a video): noted before, taken away after. If the box froze
     *  and was switched off, the note is still there at the next start and becomes the report. */
    static void begin(String what) {
        if (file == null) return;
        try {
            FileOutputStream o = new FileOutputStream(new File(app.getFilesDir(), "step.txt"), false);
            o.write((what + "\n" + System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8));
            o.close();
        } catch (Throwable ignored) { }
    }
    static void end() { if (file != null) new File(app.getFilesDir(), "step.txt").delete(); }

    /** What the person was doing (live / film / list…), added to a report. */
    static void at(String s) { where = s; }

    private static volatile String lists = "";
    /** how big the lists are (what fills the memory most) */
    static void lists(int live, int movies, int series) { lists = live + " channels, " + movies + " films, " + series + " series"; }

    /** Sends the waiting report; called from the watch's own thread when the screen hangs. */
    static void sender(Runnable r) { sender = r; }

    /** a remote key, and what had the focus then */
    static void key(int code, String focus) {
        String k = android.view.KeyEvent.keyCodeToString(code).replace("KEYCODE_", "").replace("DPAD_", "") + "@" + focus;
        synchronized (keys) { keys.addLast(k); while (keys.size() > 10) keys.removeFirst(); }
    }

    /** something worth knowing if a hang follows (a video that did not open, the focus given back…) */
    static void note(String s) {
        synchronized (notes) { notes.addLast(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date()) + " " + s); while (notes.size() > 6) notes.removeFirst(); }
    }

    /** where the player's threads were (a stuck stream shows there) */
    private static String others() {
        StringBuilder b = new StringBuilder();
        try {
            for (java.util.Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                String n = e.getKey().getName();
                if (!n.startsWith("vlc") || e.getValue().length == 0) continue;
                b.append("[").append(n).append("]\n");
                StackTraceElement[] st = e.getValue();
                b.append(trace(java.util.Arrays.copyOf(st, Math.min(st.length, 5))));
            }
        } catch (Throwable ignored) { }
        return b.toString();
    }

    private static String trace(StackTraceElement[] st) {
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (StackTraceElement e : st) { if (n++ >= 14) break; b.append(e.getClassName().replace("com.vioraplay.tv.", "")).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber()).append('\n'); }
        return b.toString();
    }

    private static synchronized void write(String what) throws Exception {
        StringBuilder b = new StringBuilder();
        b.append(what).append("where: ").append(where).append('\n');
        synchronized (keys) { if (!keys.isEmpty()) b.append("keys: ").append(android.text.TextUtils.join(", ", keys)).append('\n'); }
        synchronized (notes) { for (String n : notes) b.append("note: ").append(n).append('\n'); }
        b.append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" / Android ").append(Build.VERSION.RELEASE).append('\n');
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            Runtime r = Runtime.getRuntime();
            b.append("memory: ").append(mi.totalMem >> 20).append("MB, free ").append(mi.availMem >> 20).append("MB, app ")
             .append((r.totalMemory() - r.freeMemory()) >> 20).append('/').append(r.maxMemory() >> 20).append("MB").append(Device.light(app) ? ", light" : "").append('\n');
            if (!lists.isEmpty()) b.append("lists: ").append(lists).append('\n');
        } catch (Throwable ignored) { }
        FileOutputStream o = new FileOutputStream(file, false); // the last one is enough
        o.write(b.toString().getBytes(StandardCharsets.UTF_8));
        o.close();
    }

    /** The waiting report, taken away (null when there is none). */
    static synchronized String take() {
        if (file == null || !file.exists()) return null;
        try {
            FileInputStream in = new FileInputStream(file);
            byte[] d = new byte[(int) Math.min(file.length(), 4000)];
            int n = in.read(d);
            in.close();
            file.delete();
            return n > 0 ? new String(d, 0, n, StandardCharsets.UTF_8) : null;
        } catch (Exception e) { return null; }
    }
}
