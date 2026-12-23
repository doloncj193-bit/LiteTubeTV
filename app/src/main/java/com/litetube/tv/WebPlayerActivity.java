package com.litetube.tv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Pure WebView Activity (NO VideoView in this layout — eliminates KitKat SurfaceView black screen bug).
 * Uses KitKat Chrome/33 UA -> YouTube serves ES5 "tcl" bundles + patches inline ES6 arrow functions
 * and adds minimal ES5 Promise/Object.assign/globalThis polyfills + TLS 1.2 GET proxy.
 */
public class WebPlayerActivity extends Activity {

    private FrameLayout root;
    private WebView web;
    private View customView;
    private WebChromeClient.CustomViewCallback customCb;
    private LinearLayout controls;
    private TextView tvStatus;
    private Button btnPlay, btnMute, btnMode;

    private AudioManager am;
    private YouTube.Video video;
    private int mode = 0; // 0 = embed, 1 = mobile
    private boolean playing = false;
    private boolean muted = false;
    private int savedVol = -1;
    private boolean triedMobile = false;
    private String uaVer = "";
    private String lastErr = "";
    private String domInfo = "loading";
    private volatile int pxOk = 0, pxFail = 0;
    private int playTries = 0;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable hideRun = () -> controls.setVisibility(View.GONE);
    private final Runnable playLoop = new Runnable() {
        @Override public void run() {
            if (playing || playTries >= 12) return;
            playTries++;
            injectHelper();
            h.postDelayed(this, 1200);
        }
    };

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        video = (YouTube.Video) getIntent().getSerializableExtra("video");
        mode = getIntent().getIntExtra("mode", 0);
        if (video == null) { finish(); return; }

        setContentView(buildUi());
        setupWeb();
        loadMode(mode);
    }

    private View buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setKeepScreenOn(true);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Always-on-top status bar (hides automatically once video plays)
        tvStatus = new TextView(this);
        tvStatus.setBackgroundColor(Color.parseColor("#DD000000"));
        tvStatus.setTextColor(Color.parseColor("#00FF88"));
        tvStatus.setTextSize(12);
        tvStatus.setPadding(dp(10), dp(4), dp(10), dp(4));
        tvStatus.setText("v3.0.0 Starting...");
        root.addView(tvStatus, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Bottom TV remote + mouse controls
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setBackgroundColor(Color.parseColor("#BB000000"));
        controls.setPadding(dp(10), dp(8), dp(10), dp(8));

        controls.addView(btn("Back", v -> finish()));
        controls.addView(btn("-10s", v -> jsSeek(-10)));
        btnPlay = btn("Play", v -> jsToggle());
        controls.addView(btnPlay);
        controls.addView(btn("+10s", v -> jsSeek(10)));
        controls.addView(btn("Vol -", v -> vol(-1)));
        controls.addView(btn("Vol +", v -> vol(1)));
        btnMute = btn("Mute", v -> toggleMute());
        controls.addView(btnMute);
        btnMode = btn("Mobile", v -> loadMode(mode == 0 ? 1 : 0));
        controls.addView(btnMode);
        controls.addView(btn("Browser", v -> openExternal()));

        root.addView(controls, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        return root;
    }

    private Button btn(String t, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12);
        b.setBackgroundResource(R.drawable.btn_bg);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setFocusable(true);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        lp.setMargins(0, 0, dp(5), 0);
        b.setLayoutParams(lp);
        return b;
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void setupWeb() {
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        if (Build.VERSION.SDK_INT >= 17) {
            ws.setMediaPlaybackRequiresUserGesture(false);
            try {
                String def = WebSettings.getDefaultUserAgent(this);
                int idx = def.indexOf("Chrome/");
                if (idx >= 0) {
                    int sp = def.indexOf(' ', idx);
                    uaVer = sp > idx ? def.substring(idx, sp) : def.substring(idx);
                }
            } catch (Exception ignored) {}
        }
        if (uaVer.isEmpty()) uaVer = "SDK" + Build.VERSION.SDK_INT;
        ws.setUserAgentString(Net.UA_KITKAT);
        try { CookieManager.getInstance().setAcceptCookie(true); } catch (Exception ignored) {}

        web.addJavascriptInterface(new Bridge(), "LT");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage cm) {
                if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    lastErr = cm.message() + " @" + cm.lineNumber();
                    h.post(WebPlayerActivity.this::refreshStatus);
                }
                return super.onConsoleMessage(cm);
            }
            @Override public void onShowCustomView(View v, CustomViewCallback cb) {
                if (customView != null) { cb.onCustomViewHidden(); return; }
                customView = v; customCb = cb;
                root.addView(v, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
            }
            @Override public void onHideCustomView() { hideCustom(); }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override public void onReceivedSslError(WebView v, SslErrorHandler sh, SslError e) {
                sh.proceed();
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return url == null || (!url.contains("youtube.com/watch") && !url.contains("youtube.com/embed"));
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, String url) {
                if (!shouldProxy(url)) return null;
                try {
                    Request req = new Request.Builder()
                            .url(url)
                            .header("User-Agent", Net.UA_KITKAT)
                            .header("Referer", "https://www.youtube.com/")
                            .build();
                    Response r = Net.client().newCall(req).execute();
                    if (!r.isSuccessful() || r.body() == null) { r.close(); pxFail++; return null; }
                    String ct = r.header("Content-Type", "text/html; charset=utf-8");
                    String mime = ct, enc = null;
                    int semi = ct.indexOf(';');
                    if (semi >= 0) {
                        mime = ct.substring(0, semi).trim();
                        String rest = ct.substring(semi + 1).toLowerCase(Locale.US);
                        int cs = rest.indexOf("charset=");
                        if (cs >= 0) enc = rest.substring(cs + 8).trim();
                    }
                    String lm = mime.toLowerCase(Locale.US);
                    if (lm.contains("text/html") && (url.contains("/embed/") || url.contains("/watch"))) {
                        String html = patchHtml(r.body().string());
                        pxOk++;
                        h.post(WebPlayerActivity.this::refreshStatus);
                        return new WebResourceResponse(mime, "utf-8", new ByteArrayInputStream(html.getBytes("UTF-8")));
                    }
                    if (lm.startsWith("text/") || lm.contains("javascript") || lm.contains("json")) {
                        if (enc == null || enc.isEmpty()) enc = "utf-8";
                    } else {
                        enc = null;
                    }
                    pxOk++;
                    InputStream is = r.body().byteStream();
                    return new WebResourceResponse(mime, enc, is);
                } catch (Exception e) {
                    pxFail++;
                    lastErr = "PX " + e.getClass().getSimpleName();
                    h.post(WebPlayerActivity.this::refreshStatus);
                    return null;
                }
            }
            @Override public void onReceivedError(WebView v, int code, String desc, String failUrl) {
                lastErr = "HTTP " + code + " " + desc;
                h.post(() -> {
                    refreshStatus();
                    if (mode == 0 && !triedMobile && failUrl != null && failUrl.contains("/embed/")) {
                        triedMobile = true;
                        loadMode(1);
                    }
                });
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (url == null || url.equals("about:blank")) return;
                playTries = 0;
                h.removeCallbacks(playLoop);
                h.postDelayed(playLoop, 500);
                resetHide();
            }
        });
    }

    private boolean shouldProxy(String url) {
        if (url == null || !url.startsWith("https://")) return false;
        String l = url.toLowerCase(Locale.US);
        if (l.contains("googlevideo.com") || l.contains("videoplayback") || l.contains("/youtubei/")
                || l.contains("/api/") || l.contains("log_event") || l.contains("generate_204")
                || l.contains("accounts.google.com") || l.contains("doubleclick")) return false;
        if (!l.contains("youtube.com") && !l.contains("ytimg.com")
                && !l.contains("gstatic.com") && !l.contains("googleapis.com")) return false;
        int q = l.indexOf('?');
        String p = q >= 0 ? l.substring(0, q) : l;
        return p.contains("/embed/") || p.endsWith("/watch")
                || p.endsWith(".js") || p.endsWith(".css") || p.endsWith(".png")
                || p.endsWith(".jpg") || p.endsWith(".webp") || p.endsWith(".svg") || p.endsWith(".woff2");
    }

    private String patchHtml(String html) {
        html = html.replace("res => window.ytAtN = res", "function(res){window.ytAtN=res;}");
        html = html.replace("() => {window.ytAtN();", "function(){window.ytAtN();");
        html = html.replace("() => window.ytAtN()", "function(){window.ytAtN();}");
        String poly = "<script>"
                + "if(typeof globalThis==='undefined'){window.globalThis=window;}"
                + "if(typeof Object.assign!=='function'){Object.assign=function(t){for(var i=1;i<arguments.length;i++){var s=arguments[i];if(s){for(var k in s){if(Object.prototype.hasOwnProperty.call(s,k)){t[k]=s[k];}}}}return t;};}"
                + "if(typeof Promise!=='function'){window.Promise=function(fn){var s=this;s._s=0;s._v=0;s._c=[];"
                + "function d(st,v){if(s._s)return;s._s=st;s._v=v;setTimeout(function(){for(var i=0;i<s._c.length;i++)r(s._c[i]);s._c=[];},0);}"
                + "function r(h){var cb=s._s===1?h.o:h.e;if(!cb){(s._s===1?h.rs:h.rj)(s._v);return;}try{var x=cb(s._v);if(x&&x.then)x.then(h.rs,h.rj);else h.rs(x);}catch(e){h.rj(e);}}"
                + "this.then=function(o,e){return new Promise(function(rs,rj){var h={o:o,e:e,rs:rs,rj:rj};if(!s._s)s._c.push(h);else setTimeout(function(){r(h);},0);});};"
                + "this['catch']=function(e){return this.then(null,e);};"
                + "try{fn(function(v){d(1,v);},function(e){d(2,e);});}catch(e){d(2,e);}};"
                + "Promise.resolve=function(v){return new Promise(function(r){r(v);});};"
                + "Promise.reject=function(e){return new Promise(function(_,j){j(e);});};"
                + "Promise.all=function(a){return new Promise(function(rs,rj){var o=[],n=a.length;if(!n){rs(o);return;}for(var i=0;i<a.length;i++){(function(k){Promise.resolve(a[k]).then(function(v){o[k]=v;if(!--n)rs(o);},rj);})(i);}});};}"
                + "window.onerror=function(m,u,l){if(window.LT)LT.err(m+' @'+l);};"
                + "</script>";
        int hi = html.indexOf("<head");
        if (hi >= 0) {
            int gt = html.indexOf('>', hi);
            if (gt >= 0) return html.substring(0, gt + 1) + poly + html.substring(gt + 1);
        }
        return poly + html;
    }

    private void loadMode(int m) {
        mode = m;
        playing = false;
        pxOk = 0; pxFail = 0; lastErr = ""; domInfo = "loading";
        btnMode.setText(mode == 0 ? "Mobile" : "Embed");
        refreshStatus();
        Map<String, String> hdr = new HashMap<>();
        hdr.put("Referer", "https://www.youtube.com/");
        if (mode == 1) {
            web.loadUrl("https://m.youtube.com/watch?v=" + video.id + "&autoplay=1", hdr);
        } else {
            web.loadUrl("https://www.youtube.com/embed/" + video.id + "?autoplay=1&rel=0&playsinline=1&origin=https://www.youtube.com", hdr);
        }
        resetHide();
    }

    private void injectHelper() {
        String css = mode == 1
                ? "if(!document.getElementById('ltc')){var st=document.createElement('style');st.id='ltc';"
                + "st.innerHTML='header,ytm-mobile-topbar-renderer,ytm-app-banner,.related-chips-slot-wrapper{display:none!important;}body,html{background:#000!important;margin:0!important;overflow:hidden!important;}video{position:fixed!important;top:0!important;left:0!important;width:100vw!important;height:100vh!important;z-index:999!important;background:#000!important;}';"
                + "document.head.appendChild(st);}" : "";
        String js = "javascript:(function(){try{" + css
                + "var t=(document.body&&document.body.innerText)?document.body.innerText:'';"
                + "if(t.indexOf('Video unavailable')>=0||t.indexOf('Error 15')>=0||t.indexOf('Playback on other websites')>=0){if(window.LT)LT.unavail();return;}"
                + "var b=document.querySelector('.ytp-large-play-button');if(b)b.click();"
                + "var v=document.querySelector('video');"
                + "if(window.LT){LT.diag(v?('v=Y rs='+v.readyState+' ns='+v.networkState+' err='+(v.error?v.error.code:0)):('v=N '+t.replace(/\\s+/g,' ').substring(0,40)));}"
                + "if(v){if(v.paused){try{v.play();}catch(e){}}if(window.LT)LT.state(!v.paused);}"
                + "}catch(e){}})()";
        web.loadUrl(js);
    }

    private class Bridge {
        @JavascriptInterface public void unavail() {
            h.post(() -> {
                if (mode == 0 && !triedMobile) { triedMobile = true; loadMode(1); }
            });
        }
        @JavascriptInterface public void err(String s) {
            h.post(() -> { lastErr = s; refreshStatus(); });
        }
        @JavascriptInterface public void diag(String s) {
            h.post(() -> { domInfo = s; refreshStatus(); });
        }
        @JavascriptInterface public void state(boolean p) {
            h.post(() -> {
                playing = p;
                btnPlay.setText(p ? "Pause" : "Play");
                refreshStatus();
            });
        }
    }

    private void refreshStatus() {
        if (playing) { tvStatus.setVisibility(View.GONE); return; }
        tvStatus.setVisibility(View.VISIBLE);
        String s = "v3.0.0 | " + uaVer + " | " + (mode == 0 ? "EMB" : "MOB")
                + " | px=" + pxOk + "/" + pxFail + " | " + domInfo;
        if (!lastErr.isEmpty()) s += "\nERR: " + (lastErr.length() > 95 ? lastErr.substring(0, 95) : lastErr);
        tvStatus.setText(s);
    }

    private void jsToggle() {
        web.loadUrl("javascript:(function(){var v=document.querySelector('video');if(v){if(v.paused)v.play();else v.pause();}else{var b=document.querySelector('.ytp-large-play-button');if(b)b.click();}})()");
        resetHide();
    }

    private void jsSeek(int sec) {
        web.loadUrl("javascript:(function(){var v=document.querySelector('video');if(v){v.currentTime=Math.max(0,(v.currentTime||0)+(" + sec + "));}})()");
        resetHide();
    }

    private void vol(int dir) {
        muted = false;
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        btnMute.setText("Mute");
        resetHide();
    }

    private void toggleMute() {
        if (!muted) {
            savedVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            muted = true;
            btnMute.setText("Unmute");
        } else {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVol >= 0 ? savedVol : 5, 0);
            muted = false;
            btnMute.setText("Mute");
        }
        resetHide();
    }

    private void openExternal() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://m.youtube.com/watch?v=" + video.id)));
        } catch (Exception ignored) {}
    }

    private void hideCustom() {
        if (customView == null) return;
        root.removeView(customView);
        customView = null;
        if (customCb != null) { customCb.onCustomViewHidden(); customCb = null; }
        web.setVisibility(View.VISIBLE);
    }

    private void resetHide() {
        h.removeCallbacks(hideRun);
        h.postDelayed(hideRun, 4000);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_HOVER_MOVE) {
            controls.setVisibility(View.VISIBLE);
            resetHide();
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            int k = e.getKeyCode();
            if (k == KeyEvent.KEYCODE_BACK) {
                if (customView != null) { hideCustom(); return true; }
                if (controls.getVisibility() == View.VISIBLE) { controls.setVisibility(View.GONE); return true; }
                finish(); return true;
            }
            if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { jsToggle(); return true; }
            if (k == KeyEvent.KEYCODE_MEDIA_REWIND) { jsSeek(-10); return true; }
            if (k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) { jsSeek(10); return true; }
            if (controls.getVisibility() != View.VISIBLE) {
                controls.setVisibility(View.VISIBLE);
                btnPlay.requestFocus();
                resetHide();
                return true;
            }
            resetHide();
        }
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onResume() { super.onResume(); try { web.onResume(); } catch (Exception ignored) {} }
    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(hideRun);
        h.removeCallbacks(playLoop);
        try { web.onPause(); } catch (Exception ignored) {}
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        h.removeCallbacks(playLoop);
        try { web.destroy(); } catch (Exception ignored) {}
    }
}
