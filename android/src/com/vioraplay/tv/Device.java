package com.vioraplay.tv;

import android.app.ActivityManager;
import android.content.Context;

/** A device with little memory (most cheap TV boxes): the app keeps less in memory and does less at once. */
final class Device {
    private static Boolean light;

    private Device() { }

    static boolean light(Context c) {
        if (light != null) return light;
        boolean l = false;
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            l = am.isLowRamDevice() || am.getLargeMemoryClass() <= 256 || mi.totalMem < 2600L * 1024 * 1024;
        } catch (Throwable ignored) { }
        light = l;
        return l;
    }
}
