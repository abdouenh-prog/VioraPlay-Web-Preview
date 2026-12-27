package com.vioraplay.tv;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A big list of films or series (one row per line: id, title, category, picture, year, split by tabs),
 * kept as the raw bytes of its file: only the rows on screen are turned into text, so 100 000 rows stay light.
 */
final class Table {
    final byte[] buf;
    final int[] start; // where each row begins
    final int n;
    final LinkedHashMap<String, int[]> groups = new LinkedHashMap<>();

    private Table(byte[] b) {
        buf = b;
        int lines = 0;
        for (byte x : b) if (x == '\n') lines++;
        int[] st = new int[lines + 1];
        int k = 0, p = 0;
        LinkedHashMap<String, IntList> g = new LinkedHashMap<>();
        while (p < b.length) {
            int e = p;
            while (e < b.length && b[e] != '\n') e++;
            if (e > p) {
                st[k] = p;
                String grp = field(p, e, 2);
                IntList l = g.get(grp);
                if (l == null) g.put(grp, l = new IntList());
                l.add(k);
                k++;
            }
            p = e + 1;
        }
        start = st;
        n = k;
        for (Map.Entry<String, IntList> en : g.entrySet()) groups.put(en.getKey(), en.getValue().toArray());
    }

    private int end(int row) { int e = start[row]; while (e < buf.length && buf[e] != '\n') e++; return e; }

    String get(int row, int f) { return field(start[row], end(row), f); }

    private String field(int from, int to, int f) {
        int a = from;
        for (int i = 0; i < f; i++) {
            while (a < to && buf[a] != '\t') a++;
            if (a >= to) return "";
            a++;
        }
        int b = a;
        while (b < to && buf[b] != '\t') b++;
        return new String(buf, a, b - a, StandardCharsets.UTF_8);
    }

    /** Rows whose id is in the list, in the list's order. */
    int[] rowsOf(java.util.List<String> ids) {
        if (ids.isEmpty()) return new int[0];
        java.util.HashMap<String, Integer> want = new java.util.HashMap<>();
        for (int i = 0; i < ids.size(); i++) want.put(ids.get(i), i);
        int[] at = new int[ids.size()];
        java.util.Arrays.fill(at, -1);
        for (int r = 0; r < n; r++) {
            Integer i = want.get(get(r, 0));
            if (i != null) at[i] = r;
        }
        IntList out = new IntList();
        for (int r : at) if (r >= 0) out.add(r);
        return out.toArray();
    }

    int[] search(String q, int max) {
        q = q.toLowerCase(Locale.ROOT);
        IntList out = new IntList();
        for (int r = 0; r < n && out.size() < max; r++) if (get(r, 1).toLowerCase(Locale.ROOT).contains(q)) out.add(r);
        return out.toArray();
    }

    /* ---------- the files: one per kind (movie, series), written in parts by the page ---------- */
    private static final Map<String, Table> mem = new java.util.HashMap<>();
    private static final Map<String, FileOutputStream> writing = new java.util.HashMap<>();

    private static File file(Context c, String kind) { return new File(c.getFilesDir(), "vod_" + kind.replaceAll("[^a-z]", "") + ".tsv"); }

    static synchronized void begin(Context c, String kind) {
        try {
            FileOutputStream o = writing.remove(kind);
            if (o != null) o.close();
            writing.put(kind, new FileOutputStream(new File(c.getFilesDir(), "vod_" + kind.replaceAll("[^a-z]", "") + ".tmp")));
        } catch (Exception ignored) { }
    }

    static synchronized void chunk(String kind, String text) {
        FileOutputStream o = writing.get(kind);
        if (o == null) return;
        try { o.write(text.getBytes(StandardCharsets.UTF_8)); } catch (Exception e) { writing.remove(kind); }
    }

    static synchronized void end(Context c, String kind, String ver) {
        FileOutputStream o = writing.remove(kind);
        if (o == null) return;
        try {
            o.close();
            File tmp = new File(c.getFilesDir(), "vod_" + kind.replaceAll("[^a-z]", "") + ".tmp");
            if (tmp.renameTo(file(c, kind))) {
                mem.remove(kind);
                c.getSharedPreferences("vod", Context.MODE_PRIVATE).edit().putString("ver_" + kind, ver).apply();
            }
        } catch (Exception ignored) { }
    }

    static String ver(Context c, String kind) { return c.getSharedPreferences("vod", Context.MODE_PRIVATE).getString("ver_" + kind, ""); }

    static synchronized Table load(Context c, String kind) {
        Table t = mem.get(kind);
        if (t != null) return t;
        try {
            File f = file(c, kind);
            if (!f.exists()) return new Table(new byte[0]);
            byte[] b = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            int off = 0, r;
            while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
            in.close();
            t = new Table(b);
            mem.clear(); // keep only one big list in memory
            mem.put(kind, t);
            return t;
        } catch (Throwable e) { return new Table(new byte[0]); }
    }

    static final class IntList {
        int[] a = new int[16]; int n;
        void add(int v) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); a[n++] = v; }
        int size() { return n; }
        int[] toArray() { return java.util.Arrays.copyOf(a, n); }
    }
}
