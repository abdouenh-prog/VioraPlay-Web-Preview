package com.vioraplay.tv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/** VioraPlay: the site in a WebView that, unlike a browser, may play http video inside the https site. */
public class MainActivity extends Activity {
    private WebView web;
    private FrameLayout root;
    private View fullView;
    private WebChromeClient.CustomViewCallback fullCallback;
    private String home;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        home = getString(R.string.site_url);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#071015"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#071015"));
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        // IPTV streams and logos are often plain http: allow them inside the https site.
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setUserAgentString(s.getUserAgentString() + " VioraPlayApp/1.0");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                Uri u = Uri.parse(url);
                String host = u.getHost() == null ? "" : u.getHost();
                Uri h = Uri.parse(home);
                boolean ours = ("http".equals(u.getScheme()) || "https".equals(u.getScheme()))
                        && (host.equals(h.getHost()) || host.endsWith("." + h.getHost()));
                if (ours) return false;
                // WhatsApp, Telegram, phone, e-mail and other sites open in their own apps.
                try {
                    Intent i = url.startsWith("intent:") ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, u);
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    startActivity(i);
                } catch (Exception e) { /* no app can open it */ }
                return true;
            }

            @Override
            public void onReceivedError(WebView view, int code, String desc, String failingUrl) {
                showOffline(); // called for the main page only
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View v, CustomViewCallback cb) {
                if (fullView != null) { cb.onCustomViewHidden(); return; }
                fullView = v;
                fullCallback = cb;
                root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                hideBars();
            }

            @Override
            public void onHideCustomView() { leaveFull(); }
        });

        if (saved != null) web.restoreState(saved);
        else web.loadUrl(home);
    }

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void leaveFull() {
        if (fullView == null) return;
        root.removeView(fullView);
        fullView = null;
        web.setVisibility(View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if (fullCallback != null) { fullCallback.onCustomViewHidden(); fullCallback = null; }
    }

    private void showOffline() {
        String html = "<html><head><meta name=viewport content='width=device-width,initial-scale=1'></head>"
                + "<body style='margin:0;height:100vh;display:flex;align-items:center;justify-content:center;background:#071015;color:#eef6f3;font-family:sans-serif;text-align:center'>"
                + "<div style='padding:24px'><div style='font-size:46px'>&#128225;</div>"
                + "<h2 style='margin:12px 0 6px'>No connection · لا يوجد اتصال</h2>"
                + "<p style='color:#8ea4a7;margin:0 0 22px'>Check your internet and try again.<br>تحقق من الإنترنت ثم أعد المحاولة.</p>"
                + "<a href='" + home + "' style='display:inline-block;padding:14px 30px;border-radius:14px;background:linear-gradient(100deg,#c6f25b,#5fdc8f);color:#06170d;font-weight:bold;text-decoration:none'>Retry · إعادة المحاولة</a>"
                + "</div></body></html>";
        web.loadDataWithBaseURL(home, html, "text/html", "utf-8", home);
    }

    @Override
    public void onBackPressed() {
        if (fullView != null) { leaveFull(); return; }
        // Let the page close a pop-up or go back a screen first; leave the app only from home.
        web.evaluateJavascript("(window.appBack&&appBack())?1:0", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String r) {
                if ("1".equals(r)) return;
                if (web.canGoBack()) web.goBack();
                else finish();
            }
        });
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && fullView != null) hideBars();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onPause() { super.onPause(); web.onPause(); }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); }

    @Override
    protected void onDestroy() {
        if (web != null) { root.removeView(web); web.destroy(); }
        super.onDestroy();
    }
}
