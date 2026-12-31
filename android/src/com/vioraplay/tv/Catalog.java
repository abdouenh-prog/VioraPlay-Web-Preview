package com.vioraplay.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The list: channels, films and series, read from the M3U (or the Xtream API) and kept in files, so the app
 * opens at once with what it had, and downloads again only when asked (or when the list is old).
 */
final class Catalog {
    static final int LIVE = 0, MOVIE = 1, SERIES = 2, EPISODE = 3;

    static final class Item {
        String id, name, group = "", logo = "", url = "", year = "", plot = "";
        String img = "";   // an episode's own picture (from the provider)
        int type, s, e, n, xt;
        int secs;          // an episode's length, when the provider gives it
        float rating;
        long at;
        Item parent;
        ArrayList<Item> eps;
        boolean epsBusy;
    }

    final ArrayList<Item> live = new ArrayList<>(), movies = new ArrayList<>(), series = new ArrayList<>();
    final HashMap<String, Item> byId = new HashMap<>();
    int groups;
    /** The provider's Xtream login, found in the list's links (for the series and the episodes). */
    String[] xt;

    /* ---------------- ids ---------------- */
    static String hash(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; }
        return Long.toString(h & 0x7fffffffffffffffL, 36);
    }

    private static final Pattern YEAR = Pattern.compile("\\(((?:19|20)\\d\\d)\\)");
    private static final Pattern SE = Pattern.compile("(?i)S(\\d{1,2})\\s*[ ._-]?\\s*E(\\d{1,4})");
    private static final Pattern SE_TAIL = Pattern.compile("(?i)\\s*[-–|:]?\\s*S\\d{1,2}\\s*[ ._-]?\\s*E\\d{1,4}.*$");
    static String yearOf(String n) { Matcher m = YEAR.matcher(n); return m.find() ? m.group(1) : ""; }

    static int kindOfUrl(String u) {
        String l = u.toLowerCase(java.util.Locale.ROOT);
        return l.contains("/movie/") ? MOVIE : l.contains("/series/") ? SERIES : LIVE;
    }

    /* ---------------- building from the raw entries ---------------- */
    /** One raw entry of the list: name, group, logo, link (the order of the M3U). */
    void clear() {
        live.clear(); movies.clear(); series.clear(); byId.clear(); groups = 0; xt = null;
    }

    private final HashSet<String> seen = new HashSet<>();
    private final HashSet<String> groupSet = new HashSet<>();

    /** the group of the hidden entry that only carries an Xtream line's details (no channel shows for it) */
    static final String SEED = "\u0001xt";

    void add(String name, String group, String logo, String url) {
        if (SEED.equals(group)) { if (xt == null) xt = xtFromUrl(url); return; }
        if (url == null || url.isEmpty() || !seen.add(url)) return;
        if (name == null || name.isEmpty()) name = "Channel";
        if (group == null || group.isEmpty()) group = "Other";
        String lg = logo != null && logo.matches("(?i)^https?://.*") ? logo : "";
        int k = kindOfUrl(url);
        if (k == MOVIE) {
            Item x = new Item();
            x.type = MOVIE; x.id = "v-" + hash(url); x.name = name; x.group = group; x.year = yearOf(name); x.logo = lg; x.url = url;
            if (byId.containsKey(x.id)) return;
            byId.put(x.id, x); movies.add(x);
            return;
        }
        if (k == SERIES) {
            String base = SE_TAIL.matcher(name).replaceFirst("").trim();
            if (base.isEmpty()) base = name;
            String sid = "s-" + hash(group + "|" + base);
            Item s = byId.get(sid);
            if (s == null) {
                s = new Item();
                s.type = SERIES; s.id = sid; s.name = base; s.group = group; s.year = yearOf(name); s.logo = lg; s.url = url; s.eps = new ArrayList<>();
                byId.put(sid, s); series.add(s);
            }
            Matcher m = SE.matcher(name);
            Item e = new Item();
            e.type = EPISODE; e.id = "e-" + hash(url); e.parent = s; e.name = name; e.url = url;
            if (lg != null && !lg.isEmpty() && !lg.equals(s.logo)) e.img = lg; // its own picture, not the series cover
            e.n = s.eps.size() + 1;
            if (m.find()) { e.s = Integer.parseInt(m.group(1)); e.e = Integer.parseInt(m.group(2)); } else { e.s = 1; e.e = e.n; }
            s.eps.add(e); byId.put(e.id, e);
            return;
        }
        Item c = new Item();
        c.type = LIVE; c.id = "l-" + hash(url); c.name = name; c.group = group; c.logo = lg; c.url = url;
        if (byId.containsKey(c.id)) c.id += "x" + live.size();
        live.add(c); byId.put(c.id, c);
        if (groupSet.add(group)) groups++;
        if (xt == null) xt = xtFromUrl(url);
    }

    void doneAdding() { seen.clear(); groupSet.clear(); }

    private static final Pattern XT_LIVE = Pattern.compile("^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/\\d+(?:\\.\\w{2,4})?$", Pattern.CASE_INSENSITIVE);
    static String[] xtFromUrl(String u) {
        Matcher m = XT_LIVE.matcher(u);
        if (!m.find()) return null;
        try { return new String[]{m.group(1), java.net.URLDecoder.decode(m.group(2), "UTF-8"), java.net.URLDecoder.decode(m.group(3), "UTF-8")}; }
        catch (Exception e) { return null; }
    }

    /** an Xtream "get.php" link: its server, user and password */
    static String[] xtFromGet(String url) {
        Matcher m = Pattern.compile("(?i)^(https?://[^/?#]+)(?:/[^?#]*)?/get\\.php\\?(.*)$").matcher(url == null ? "" : url);
        if (!m.find()) return null;
        String u = null, p = null;
        for (String kv : m.group(2).split("&")) {
            int i = kv.indexOf('=');
            if (i < 0) continue;
            String k = kv.substring(0, i), v;
            try { v = java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8"); } catch (Exception e) { v = kv.substring(i + 1); }
            if (k.equals("username")) u = v; else if (k.equals("password")) p = v;
        }
        return u != null && p != null ? new String[]{m.group(1), u, p} : null;
    }

    /* ---------------- the M3U ---------------- */
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z-]+)=\"([^\"]*)\"");

    interface Sink { void entry(String name, String group, String logo, String url); }

    /** Reads an M3U file line by line (a 100 MB list stays small in memory). Returns the number of entries. */
    static int parseM3u(File f, Sink sink) throws Exception { return parseM3u(f, sink, null); }
    /** pr: how far the reading is (characters read of the file's size), now and then */
    static int parseM3u(File f, Sink sink, Net.Prog pr) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"), 1 << 16);
        String line, name = null, group = null, logo = null;
        int n = 0, lines = 0;
        long read = 0, size = f.length();
        try {
            while ((line = r.readLine()) != null) {
                read += line.length() + 1;
                if (pr != null && ++lines % 4000 == 0) pr.on(read, size);
                line = line.trim();
                if (line.startsWith("#EXTINF")) {
                    String g = "", lg = "", tn = "";
                    int comma = firstCommaOutsideQuotes(line);
                    Matcher m = ATTR.matcher(comma > 0 ? line.substring(0, comma) : line);
                    while (m.find()) {
                        String k = m.group(1).toLowerCase(java.util.Locale.ROOT);
                        if (k.equals("group-title")) g = m.group(2);
                        else if (k.equals("tvg-logo")) lg = m.group(2);
                        else if (k.equals("tvg-name")) tn = m.group(2);
                    }
                    g = g.split(";")[0].trim();
                    name = comma > -1 ? line.substring(comma + 1).trim() : "";
                    if (name.isEmpty()) name = tn.isEmpty() ? "Channel" : tn;
                    group = g.isEmpty() || g.equalsIgnoreCase("undefined") ? "Other" : g;
                    logo = lg;
                } else if (!line.isEmpty() && !line.startsWith("#")) {
                    if (line.regionMatches(true, 0, "http", 0, 4)) {
                        n++;
                        if (name == null) sink.entry("Channel " + n, "Other", "", line);
                        else sink.entry(name, group, logo, line);
                    }
                    name = null;
                }
            }
        } finally { r.close(); }
        return n;
    }

    /** the name starts after the first comma outside the attributes' quotes (a name may hold commas) */
    private static int firstCommaOutsideQuotes(String l) {
        boolean q = false;
        for (int i = 0; i < l.length(); i++) {
            char ch = l.charAt(i);
            if (ch == '"') q = !q;
            else if (ch == ',' && !q) return i;
        }
        return -1;
    }

    static boolean looksM3u(File f) {
        try {
            byte[] b = new byte[4096];
            FileInputStream in = new FileInputStream(f);
            int n = in.read(b);
            in.close();
            String s = new String(b, 0, Math.max(0, n), "UTF-8").toUpperCase(java.util.Locale.ROOT);
            return s.contains("#EXTM3U") || s.contains("#EXTINF");
        } catch (Exception e) { return false; }
    }

    /* ---------------- the kept list: one line per entry ---------------- */
    static String clean(String v) { return v == null ? "" : v.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }

    static final class Writer implements Sink {
        final BufferedWriter w;
        int n;
        Writer(File f) throws Exception { w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), "UTF-8"), 1 << 16); }
        @Override public void entry(String name, String group, String logo, String url) {
            try { w.write(clean(name)); w.write('\t'); w.write(clean(group)); w.write('\t'); w.write(clean(logo)); w.write('\t'); w.write(clean(url)); w.write('\n'); n++; }
            catch (Exception ignored) { }
        }
        void close() { try { w.close(); } catch (Exception ignored) { } }
    }

    static void readKept(File f, Sink sink) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"), 1 << 16);
        String line;
        try {
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length >= 4) sink.entry(p[0], p[1], p[2], p[3]);
            }
        } finally { r.close(); }
    }

    /* ---------------- series from the Xtream API ---------------- */
    boolean hasM3uSeries() {
        for (Item s : series) if (s.xt == 0) return true;
        return false;
    }

    /** The provider's list of shows (kept as one line each: id, name, cover, category, year, rating, changed). */
    void addXtSeries(File f) {
        if (hasM3uSeries() || !f.exists()) return;
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"), 1 << 16);
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 7) continue;
                int sid;
                try { sid = Integer.parseInt(p[0]); } catch (Exception e) { continue; }
                String id = "xs-" + sid;
                if (byId.containsKey(id)) continue;
                Item s = new Item();
                s.type = SERIES; s.id = id; s.xt = sid; s.name = p[1].isEmpty() ? "Series" : p[1]; s.logo = p[2]; s.group = p[3].isEmpty() ? "Series" : p[3];
                s.year = p[4]; try { s.rating = Float.parseFloat(p[5]); } catch (Exception ignored) { }
                try { s.at = Long.parseLong(p[6]) * 1000; } catch (Exception ignored) { }
                s.eps = new ArrayList<>();
                byId.put(id, s); series.add(s);
            }
            r.close();
        } catch (Exception ignored) { }
    }

    /** Writes get_series (a JSON array, read piece by piece) and get_series_categories as the kept lines. */
    static int writeXtSeries(java.io.InputStream list, JSONArray cats, File out) throws Exception {
        HashMap<String, String> cm = new HashMap<>();
        if (cats != null) for (int i = 0; i < cats.length(); i++) {
            JSONObject c = cats.optJSONObject(i);
            if (c != null) cm.put(c.optString("category_id"), c.optString("category_name"));
        }
        android.util.JsonReader jr = new android.util.JsonReader(new InputStreamReader(list, "UTF-8"));
        jr.setLenient(true);
        BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(out), "UTF-8"), 1 << 16);
        int n = 0;
        try {
            if (jr.peek() != android.util.JsonToken.BEGIN_ARRAY) return 0;
            jr.beginArray();
            while (jr.hasNext()) {
                if (jr.peek() != android.util.JsonToken.BEGIN_OBJECT) { jr.skipValue(); continue; }
                String sid = "", name = "", cover = "", cat = "", year = "", rating = "", mod = "";
                jr.beginObject();
                while (jr.hasNext()) {
                    String k = jr.nextName();
                    if (jr.peek() == android.util.JsonToken.NULL) { jr.nextNull(); continue; }
                    if (jr.peek() == android.util.JsonToken.BEGIN_ARRAY || jr.peek() == android.util.JsonToken.BEGIN_OBJECT) { jr.skipValue(); continue; }
                    String v = jr.nextString();
                    switch (k) {
                        case "series_id": sid = v; break;
                        case "name": name = v.trim(); break;
                        case "cover": cover = v.matches("(?i)^https?://.*") ? v : ""; break;
                        case "category_id": cat = v; break;
                        case "releaseDate": case "release_date": if (year.isEmpty()) year = v.length() >= 4 ? v.substring(0, 4) : ""; break;
                        case "year": if (year.isEmpty()) year = v; break;
                        case "rating": rating = v; break;
                        case "last_modified": mod = v; break;
                    }
                }
                jr.endObject();
                if (sid.isEmpty()) continue;
                if (!year.matches("\\d{4}")) year = "";
                String g = cm.get(cat);
                w.write(clean(sid) + "\t" + clean(name) + "\t" + clean(cover) + "\t" + clean(g == null ? "" : g) + "\t" + year + "\t" + clean(rating) + "\t" + clean(mod) + "\n");
                n++;
            }
        } finally { w.close(); jr.close(); }
        return n;
    }
}
