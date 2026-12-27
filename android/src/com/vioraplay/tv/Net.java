package com.vioraplay.tv;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * The app's connections: our own server (the account, the list, the details) and the IPTV provider
 * (the list and the series, straight from the customer's own connection, like other IPTV apps).
 */
final class Net {
    static final String PLAYER_UA = "VLC/3.0.20 LibVLC/3.0.20";
    static String site = "https://teleflow.site/";
    static String api = site + "api/";
    private static SSLSocketFactory ours;
    private static String ourHost = "teleflow.site";

    private Net() { }

    static void init(Context c) {
        site = c.getString(R.string.site_url);
        String o = System.getProperty("vioraplay.site"); // tests only: a server on this computer
        if (o != null && !o.isEmpty()) site = o;
        if (!site.endsWith("/")) site += "/";
        api = site + "api/";
        try { ourHost = new URL(site).getHost(); } catch (Exception ignored) { }
        try { ours = sslFor(c); } catch (Exception e) { ours = null; }
    }

    /** Older phones lack the authority of the site's certificate: the phone's own list first, then the two
     *  certificates the app carries. Both check the whole chain; nothing is ever accepted unchecked. */
    private static SSLSocketFactory sslFor(Context c) throws Exception {
        TrustManagerFactory sys = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        sys.init((KeyStore) null);
        final X509TrustManager a = pick(sys.getTrustManagers());
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        int[] raws = { R.raw.sslcom_tls_rsa_root_2022, R.raw.sslcom_tls_rsa_ca_r1 };
        for (int i = 0; i < raws.length; i++) {
            InputStream in = c.getResources().openRawResource(raws[i]);
            try { ks.setCertificateEntry("own" + i, cf.generateCertificate(in)); } finally { in.close(); }
        }
        TrustManagerFactory own = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        own.init(ks);
        final X509TrustManager b = pick(own.getTrustManagers());
        X509TrustManager both = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] ch, String t) throws CertificateException { a.checkClientTrusted(ch, t); }
            @Override public void checkServerTrusted(X509Certificate[] ch, String t) throws CertificateException {
                try { a.checkServerTrusted(ch, t); } catch (CertificateException e) { b.checkServerTrusted(ch, t); }
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return a.getAcceptedIssuers(); }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{both}, null);
        return ctx.getSocketFactory();
    }

    private static X509TrustManager pick(TrustManager[] tms) {
        for (TrustManager t : tms) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        throw new IllegalStateException("no trust manager");
    }

    static final class Res {
        int status;
        JSONObject j;
        String text = "";
        boolean down;
        long rawLen;
    }

    interface Prog { void on(long n, long total); }

    private static HttpURLConnection open(String url, int connectMs, int readMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (c instanceof HttpsURLConnection && ours != null && ourHost.equalsIgnoreCase(c.getURL().getHost()))
            ((HttpsURLConnection) c).setSSLSocketFactory(ours);
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        c.setUseCaches(false);
        return c;
    }

    /** POST JSON to our server. A JSON answer is read into j, anything else into text. */
    static Res post(String path, JSONObject body) { return post(path, body, null, null); }

    /** The same, a text answer written to a file as it comes (a big playlist), with the bytes received. */
    static Res post(String path, JSONObject body, File out, Prog p) {
        Res r = new Res();
        HttpURLConnection c = null;
        try {
            c = open(api + path, 15000, 90000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            byte[] b = body.toString().getBytes("UTF-8");
            c.setFixedLengthStreamingMode(b.length);
            OutputStream os = c.getOutputStream();
            os.write(b);
            os.close();
            r.status = c.getResponseCode();
            String ct = String.valueOf(c.getContentType()).toLowerCase();
            InputStream in = r.status >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) { r.down = r.status >= 500 || r.status == 0; return r; }
            if (ct.contains("json")) {
                r.j = new JSONObject(readAll(in));
                return r;
            }
            if (r.status >= 400) { r.down = true; in.close(); return r; }
            try { r.rawLen = Long.parseLong(String.valueOf(c.getHeaderField("X-Raw-Length"))); } catch (Exception ignored) { }
            if (out != null) copy(in, out, r.rawLen, p);
            else r.text = readAll(in);
            return r;
        } catch (Exception e) {
            r.down = true;
            return r;
        } finally { if (c != null) c.disconnect(); }
    }

    /** GET a page of our server (the details of a film). */
    static JSONObject getJson(String pathAndQuery, int readMs) {
        HttpURLConnection c = null;
        try {
            c = open(api + pathAndQuery, 12000, readMs);
            if (c.getResponseCode() >= 400) return null;
            return new JSONObject(readAll(c.getInputStream()));
        } catch (Exception e) { return null; } finally { if (c != null) c.disconnect(); }
    }

    /** GET from the provider with the player's name (many IPTV servers only answer known players). */
    static HttpURLConnection openOutside(String url, int connectMs, int readMs) throws Exception {
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            if (!cur.matches("(?i)^https?://.+")) throw new Exception("bad url");
            HttpURLConnection c = open(cur, connectMs, readMs);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", PLAYER_UA);
            c.setRequestProperty("Accept", "*/*");
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            if (code >= 300 && code < 400 && loc != null) { cur = new URL(new URL(cur), loc).toString(); c.disconnect(); continue; }
            if (code >= 400) { c.disconnect(); throw new Exception("http " + code); }
            return c;
        }
        throw new Exception("too many redirects");
    }

    static boolean fetchTo(String url, File out, Prog p) {
        HttpURLConnection c = null;
        try {
            c = openOutside(url, 20000, 90000);
            long len = c.getContentEncoding() == null ? c.getContentLength() : -1;
            copy(c.getInputStream(), out, len, p);
            return out.length() > 8;
        } catch (Exception e) { return false; } finally { if (c != null) c.disconnect(); }
    }

    static String getText(String url, int readMs) {
        HttpURLConnection c = null;
        try {
            c = openOutside(url, 15000, readMs);
            return readAll(c.getInputStream());
        } catch (Exception e) { return null; } finally { if (c != null) c.disconnect(); }
    }

    static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        try { while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); } finally { in.close(); }
        return bo.toString("UTF-8");
    }

    private static void copy(InputStream in, File out, long total, Prog p) throws Exception {
        OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 65536);
        byte[] buf = new byte[65536];
        long got = 0, last = 0;
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                got += n;
                if (p != null && got - last > 262144) { last = got; p.on(got, total); }
            }
            if (p != null) p.on(got, total);
        } finally { os.close(); in.close(); }
    }
}
