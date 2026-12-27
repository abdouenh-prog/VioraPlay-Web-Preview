package com.vioraplay.tv;

import android.content.Context;

import org.json.JSONObject;

/** The app's words in English, Arabic and French (assets/strings.json). */
final class Lang {
    private static JSONObject all;
    static String cur = "en";

    private Lang() { }

    static void init(Context c) {
        if (all != null) return;
        try { all = new JSONObject(Net.readAll(c.getAssets().open("strings.json"))); }
        catch (Exception e) { all = new JSONObject(); }
    }

    /** t("activeEnds", "d", "26 Jan") */
    static String t(String k, String... kv) {
        JSONObject l = all.optJSONObject(cur), en = all.optJSONObject("en");
        String s = l != null && l.has(k) ? l.optString(k) : en != null && en.has(k) ? en.optString(k) : k;
        if (s.indexOf('{') < 0) return s;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{(\\w+)\\}").matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String v = "";
            for (int i = 0; i + 1 < kv.length; i += 2) if (kv[i].equals(m.group(1))) { v = kv[i + 1]; break; }
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(v));
        }
        m.appendTail(out);
        return out.toString();
    }

    static boolean has(String k) {
        JSONObject l = all.optJSONObject(cur);
        return l != null && l.has(k);
    }

    static java.util.Locale locale() {
        return cur.equals("ar") ? new java.util.Locale("ar") : cur.equals("fr") ? java.util.Locale.FRANCE : java.util.Locale.UK;
    }

    static String num(long n) { return String.format(java.util.Locale.US, "%,d", n); }
}
