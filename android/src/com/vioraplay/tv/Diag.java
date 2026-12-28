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
 * Why the app hung or closed on a device: kept in a small file and sent to the panel at the next start
 * (it shows with the customers' messages). Only the device, memory and the code's place are sent.
 */
final class Diag {
    private static File file;
    private static Context app;
    private static volatile long beat;
    private static volatile String where = "";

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
                    try { write("HUNG " + (late / 1000) + "s\n" + trace(Looper.getMainLooper().getThread().getStackTrace())); } catch (Throwable ignored) { }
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

    private static String trace(StackTraceElement[] st) {
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (StackTraceElement e : st) { if (n++ >= 14) break; b.append(e.getClassName().replace("com.vioraplay.tv.", "")).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber()).append('\n'); }
        return b.toString();
    }

    private static synchronized void write(String what) throws Exception {
        StringBuilder b = new StringBuilder();
        b.append(what).append("where: ").append(where).append('\n');
        b.append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" / Android ").append(Build.VERSION.RELEASE).append('\n');
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            Runtime r = Runtime.getRuntime();
            b.append("memory: ").append(mi.totalMem >> 20).append("MB, free ").append(mi.availMem >> 20).append("MB, app ")
             .append((r.totalMemory() - r.freeMemory()) >> 20).append('/').append(r.maxMemory() >> 20).append("MB").append(Device.light(app) ? ", light" : "").append('\n');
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
