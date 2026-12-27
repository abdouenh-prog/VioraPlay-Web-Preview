package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;

/** Logos and posters, straight from the provider: small copies kept in memory and on disk, six loaded at a time,
 *  the newest asked first (the ones on the screen now), and those scrolled past are skipped. */
final class Logos {
    private static LruCache<String, Bitmap> mem;
    private static ExecutorService pool;
    private static boolean light;
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static File dir;
    static void init(Context c) {
        if (mem != null) return;
        light = Device.light(c);
        // newest first: when the list moves fast, the pictures now on the screen don't wait behind the ones passed
        java.util.concurrent.BlockingQueue<Runnable> q = new java.util.concurrent.LinkedBlockingDeque<Runnable>() {
            @Override public boolean offer(Runnable r) { return offerFirst(r); }
        };
        java.util.concurrent.ThreadPoolExecutor ex = new java.util.concurrent.ThreadPoolExecutor(6, 6, 30, java.util.concurrent.TimeUnit.SECONDS, q);
        ex.allowCoreThreadTimeOut(true);
        pool = ex;
        int kb = (int) (Runtime.getRuntime().maxMemory() / 1024 / (light ? 16 : 10));
        mem = new LruCache<String, Bitmap>(kb) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount() / 1024; }
        };
        dir = new File(c.getCacheDir(), "logos");
        dir.mkdirs();
    }

    /** keep only this percent of the pictures in memory */
    static void trim(int pct) {
        if (mem == null) return;
        if (pct <= 0) mem.evictAll(); else mem.trimToSize(mem.maxSize() * pct / 100);
    }

    static void show(final ImageView v, final String url, final int px) {
        v.setTag(url);
        if (url == null || url.isEmpty()) { v.setImageDrawable(null); return; }
        Bitmap b = mem.get(url);
        if (b != null) { v.setImageBitmap(b); return; }
        v.setImageDrawable(null);
        pool.execute(new Runnable() { @Override public void run() {
            if (!url.equals(v.getTag())) return; // the row now shows another channel
            final Bitmap got = load(url, px);
            if (got == null) return;
            mem.put(url, got);
            ui.post(new Runnable() { @Override public void run() { if (url.equals(v.getTag())) v.setImageBitmap(got); } });
        } });
    }

    private static Bitmap load(String url, int px) {
        File f = new File(dir, Integer.toHexString(url.hashCode()) + "_" + url.length());
        try {
            byte[] data;
            if (f.exists()) data = read(new java.io.FileInputStream(f));
            else {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(6000); c.setReadTimeout(8000); c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", "Mozilla/5.0");
                if (c.getResponseCode() != 200) { c.disconnect(); return null; }
                data = read(c.getInputStream());
                c.disconnect();
                if (data.length > 3_000_000) return null;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (o.outWidth <= 0) return null;
            int s = 1;
            while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2;
            boolean jpeg = "image/jpeg".equals(o.outMimeType);
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            if (light && jpeg) o.inPreferredConfig = Bitmap.Config.RGB_565; // posters: half the memory, no visible change
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (b == null) return null;
            if (!f.exists()) { // keep the small copy, not the original file
                FileOutputStream out = new FileOutputStream(f);
                b.compress(b.hasAlpha() ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, b.hasAlpha() ? 100 : 88, out); // posters: smaller as JPEG
                out.close();
            }
            return b;
        } catch (Throwable e) { return null; }
    }

    private static byte[] read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }
}
