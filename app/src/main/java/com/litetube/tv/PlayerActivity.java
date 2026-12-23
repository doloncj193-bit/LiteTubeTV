package com.litetube.tv;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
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
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.litetube.tv.api.YouTubeApiService;
import com.litetube.tv.model.VideoItem;
import com.litetube.tv.model.VideoStreamInfo;
import com.litetube.tv.network.LocalProxyServer;
import com.litetube.tv.network.NetworkClient;
import com.litetube.tv.ui.MoreVideosAdapter;
import com.litetube.tv.util.PrefsManager;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Standalone Android 4.4.4+ in-app player (no PC / no external server required).
 * - Uses Native VideoView via an in-app 127.0.0.1 TLS 1.2 proxy when a full muxed MP4 is available.
 * - Uses an Android 4.4.4 ES5-compatible WebView (KitKat Chrome/33 UA -> YouTube "tcl" ES5 bundles)
 *   with OkHttp TLS 1.2 resource interception for GET page/JS/CSS assets, automatically falling back
 *   from /embed/ to m.youtube.com/watch when embedding is blocked.
 */
public class PlayerActivity extends AppCompatActivity {

    private static final String TAG = "LiteTubePlayer";
    public static final String EXTRA_VIDEO = "extra_video";

    // Verified: this UA causes YouTube to serve pure ES5 "tcl" bundles compatible with Android 4.4.4 WebView.
    private static final String KITKAT_WEB_UA =
            "Mozilla/5.0 (Linux; Android 4.4.4; SmartTV Build/KTU84P) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Version/4.0 Chrome/33.0.0.0 Mobile Safari/537.36";

    private static final int WEB_MODE_EMBED = 0;
    private static final int WEB_MODE_MOBILE = 1;

    private FrameLayout playerRoot;
    private VideoView videoView;
    private WebView webView;
    private View customFullscreenView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    private LinearLayout layoutLoading;
    private TextView tvStatus;
    private TextView tvDebugInfo;
    private LinearLayout layoutControls;
    private TextView tvTitle;
    private TextView tvVolumeBadge;
    private TextView tvCurrentTime;
    private TextView tvTotalTime;
    private SeekBar seekBar;

    private Button btnBack;
    private Button btnBackward;
    private Button btnPlayPause;
    private Button btnForward;
    private Button btnVolDown;
    private Button btnVolUp;
    private Button btnMute;
    private Button btnMoreVideos;
    private Button btnQuality;

    private LinearLayout layoutMoreDrawer;
    private MoreVideosAdapter moreAdapter;

    private AudioManager audioManager;
    private PrefsManager prefs;
    private YouTubeApiService apiService;
    private LocalProxyServer localProxy;

    private VideoItem currentVideo;
    private VideoStreamInfo currentStreamInfo;
    private String selectedQuality;
    private final List<String> nativeUrls = new ArrayList<>();
    private final List<String> nativeLabels = new ArrayList<>();
    private int nativeIndex = 0;

    private boolean usingWebView = false;
    private int currentWebMode = WEB_MODE_EMBED;
    private boolean webPlaying = false;
    private int webCurrentSec = 0;
    private int webDurationSec = 0;
    private boolean triedMobileFallback = false;
    private int autoPlayAttempts = 0;
    private int lastLoadToken = 0;

    private boolean isMuted = false;
    private int preMuteVolume = -1;
    private boolean userSeeking = false;
    private boolean isPrepared = false;
    private String lastJsError = "";
    private String webDiag = "";
    private String defaultUaShort = "";
    private volatile int proxyOk = 0;
    private volatile int proxyFail = 0;
    private volatile String lastProxyErr = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideOverlayRunnable = this::hideControls;
    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgressUi();
            handler.postDelayed(this, 600);
        }
    };
    private final Runnable webAutoPlayRunnable = new Runnable() {
        @Override
        public void run() {
            if (!usingWebView || webPlaying || autoPlayAttempts >= 10) {
                return;
            }
            autoPlayAttempts++;
            injectWebHelperAndAutoPlay();
            handler.postDelayed(this, 1200);
        }
    };

    public static void start(Context context, VideoItem video) {
        Intent intent = new Intent(context, PlayerActivity.class);
        intent.putExtra(EXTRA_VIDEO, video);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);

        prefs = new PrefsManager(this);
        apiService = new YouTubeApiService(this);
        localProxy = new LocalProxyServer();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        selectedQuality = prefs.getPreferredQuality();

        bindViews();
        setupVideoView();
        try {
            setupWebView();
        } catch (Throwable t) {
            lastJsError = "WebViewInit: " + t.getClass().getSimpleName() + " " + t.getMessage();
            updateDebugBanner();
        }
        setupListeners();

        VideoItem initial = (VideoItem) getIntent().getSerializableExtra(EXTRA_VIDEO);
        if (initial == null || TextUtils.isEmpty(initial.id)) {
            Toast.makeText(this, "Invalid video", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        loadVideo(initial);
    }

    private void bindViews() {
        playerRoot = findViewById(R.id.playerRoot);
        videoView = findViewById(R.id.nativeVideoView);
        webView = findViewById(R.id.webPlayerView);
        layoutLoading = findViewById(R.id.layoutPlayerLoading);
        tvStatus = findViewById(R.id.tvPlayerStatus);
        tvDebugInfo = findViewById(R.id.tvDebugInfo);
        layoutControls = findViewById(R.id.layoutControlsOverlay);
        tvTitle = findViewById(R.id.tvPlayerTitle);
        tvVolumeBadge = findViewById(R.id.tvVolumeBadge);
        tvCurrentTime = findViewById(R.id.tvCurrentTime);
        tvTotalTime = findViewById(R.id.tvTotalTime);
        seekBar = findViewById(R.id.seekBar);

        btnBack = findViewById(R.id.btnPlayerBack);
        btnBackward = findViewById(R.id.btnBackward);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        btnForward = findViewById(R.id.btnForward);
        btnVolDown = findViewById(R.id.btnVolDown);
        btnVolUp = findViewById(R.id.btnVolUp);
        btnMute = findViewById(R.id.btnMute);
        btnMoreVideos = findViewById(R.id.btnMoreVideos);
        btnQuality = findViewById(R.id.btnQuality);

        layoutMoreDrawer = findViewById(R.id.layoutMoreVideosDrawer);
        RecyclerView rvMore = findViewById(R.id.rvMoreVideos);
        rvMore.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        moreAdapter = new MoreVideosAdapter(video -> {
            layoutMoreDrawer.setVisibility(View.GONE);
            loadVideo(video);
        });
        rvMore.setAdapter(moreAdapter);

        updateVolumeBadge();
        updateQualityButtonText();
    }

    private void setupVideoView() {
        videoView.setOnPreparedListener(mp -> {
            isPrepared = true;
            layoutLoading.setVisibility(View.GONE);
            mp.start();
            updateDebugBanner();
            updatePlayPauseButton();
            resetAutoHide();
        });

        videoView.setOnInfoListener((mp, what, extra) -> {
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                layoutLoading.setVisibility(View.VISIBLE);
                tvStatus.setText("Buffering...");
            } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                layoutLoading.setVisibility(View.GONE);
            }
            return false;
        });

        videoView.setOnCompletionListener(mp -> {
            showControls();
            updatePlayPauseButton();
        });

        videoView.setOnErrorListener((mp, what, extra) -> {
            isPrepared = false;
            Log.w(TAG, "VideoView error what=" + what + " extra=" + extra);
            tryNextNativeOrWeb();
            return true;
        });
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void setupWebView() {
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setJavaScriptCanOpenWindowsAutomatically(false);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            ws.setMediaPlaybackRequiresUserGesture(false);
        }
        // Capture real system WebView Chromium version for diagnostics
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
                String defUa = WebSettings.getDefaultUserAgent(this);
                int idx = defUa.indexOf("Chrome/");
                if (idx >= 0) {
                    int end = defUa.indexOf(' ', idx);
                    defaultUaShort = end > idx ? defUa.substring(idx, end) : defUa.substring(idx);
                } else {
                    defaultUaShort = "SDK" + Build.VERSION.SDK_INT;
                }
            } else {
                defaultUaShort = "SDK" + Build.VERSION.SDK_INT;
            }
        } catch (Exception e) {
            defaultUaShort = "SDK" + Build.VERSION.SDK_INT;
        }
        // CRITICAL: keep KitKat Chrome/33 UA so YouTube serves ES5 "tcl" player JS
        ws.setUserAgentString(KITKAT_WEB_UA);

        try {
            CookieManager.getInstance().setAcceptCookie(true);
        } catch (Exception ignored) {
        }
        webView.setBackgroundColor(0xFF000000);
        webView.addJavascriptInterface(new WebBridge(), "LiteTubeBridge");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    lastJsError = cm.message() + " @" + cm.lineNumber();
                    Log.w(TAG, "WebJS ERR: " + lastJsError);
                    handler.post(PlayerActivity.this::updateDebugBanner);
                }
                return super.onConsoleMessage(cm);
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customFullscreenView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customFullscreenView = view;
                customViewCallback = callback;
                playerRoot.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                webView.setVisibility(View.GONE);
            }

            @Override
            public void onHideCustomView() {
                hideCustomFullscreenView();
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url == null) return true;
                // Keep navigation inside our player; ignore external app intent links
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    if (url.contains("youtube.com/watch") || url.contains("youtube.com/embed")) {
                        return false;
                    }
                }
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                if (!shouldProxyThroughOkHttp(url)) {
                    return null;
                }
                try {
                    Request req = new Request.Builder()
                            .url(url)
                            .header("User-Agent", KITKAT_WEB_UA)
                            .header("Referer", "https://www.youtube.com/")
                            .header("Accept", "*/*")
                            .build();
                    Response resp = NetworkClient.getClient().newCall(req).execute();
                    if (!resp.isSuccessful() || resp.body() == null) {
                        resp.close();
                        return null;
                    }
                    String ct = resp.header("Content-Type", "text/html; charset=utf-8");
                    String mime = ct;
                    String encoding = null;
                    int semi = ct.indexOf(';');
                    if (semi >= 0) {
                        mime = ct.substring(0, semi).trim();
                        String rest = ct.substring(semi + 1).toLowerCase(Locale.US);
                        int cs = rest.indexOf("charset=");
                        if (cs >= 0) {
                            encoding = rest.substring(cs + 8).trim();
                        }
                    }
                    String lowerMime = mime.toLowerCase(Locale.US);
                    if (lowerMime.startsWith("text/") || lowerMime.contains("javascript") || lowerMime.contains("json")) {
                        if (TextUtils.isEmpty(encoding)) encoding = "utf-8";
                    } else {
                        encoding = null;
                    }

                    // Patch inline ES6 arrow functions & add ES5 Promise/Object.assign/globalThis/onerror polyfill
                    if (lowerMime.contains("text/html") && (url.contains("/embed/") || url.contains("/watch"))) {
                        String html = resp.body().string();
                        html = patchHtmlForKitKat(html);
                        proxyOk++;
                        handler.post(PlayerActivity.this::updateDebugBanner);
                        return new WebResourceResponse(
                                mime,
                                "utf-8",
                                new java.io.ByteArrayInputStream(html.getBytes("UTF-8")));
                    }

                    proxyOk++;
                    InputStream is = resp.body().byteStream();
                    return new WebResourceResponse(mime, encoding, is);
                } catch (Exception e) {
                    proxyFail++;
                    lastProxyErr = e.getClass().getSimpleName() + ": " + e.getMessage();
                    Log.w(TAG, "TLS proxy skip for " + url + ": " + e.getMessage());
                    handler.post(PlayerActivity.this::updateDebugBanner);
                    return null;
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.proceed(); // Needed on Android 4.4.4 for modern CAs
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                Log.w(TAG, "WebView error " + errorCode + " " + description + " url=" + failingUrl);
                if (usingWebView && currentWebMode == WEB_MODE_EMBED && !triedMobileFallback
                        && failingUrl != null && failingUrl.contains("/embed/")) {
                    triedMobileFallback = true;
                    handler.post(() -> loadWebMode(WEB_MODE_MOBILE));
                } else if (usingWebView && failingUrl != null
                        && (failingUrl.contains("/embed/") || failingUrl.contains("/watch"))) {
                    handler.post(() -> {
                        layoutLoading.setVisibility(View.GONE);
                        Toast.makeText(PlayerActivity.this,
                                "Web Error: " + description, Toast.LENGTH_LONG).show();
                    });
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!usingWebView || url == null || url.equals("about:blank")) return;
                layoutLoading.setVisibility(View.GONE);
                autoPlayAttempts = 0;
                handler.removeCallbacks(webAutoPlayRunnable);
                handler.postDelayed(webAutoPlayRunnable, 500);
                // Hide controls quickly so user can tap WebView directly if desired
                handler.removeCallbacks(hideOverlayRunnable);
                handler.postDelayed(hideOverlayRunnable, 3500);
            }
        });
    }

    /**
     * Only intercept known GET page/static resources so POST (/youtubei/) and media Range
     * requests (googlevideo.com/videoplayback) are never stripped or corrupted on API 17-19.
     */
    private boolean shouldProxyThroughOkHttp(String url) {
        if (url == null || !url.startsWith("https://")) return false;
        String lower = url.toLowerCase(Locale.US);
        if (lower.contains("googlevideo.com")
                || lower.contains("videoplayback")
                || lower.contains("/youtubei/")
                || lower.contains("/api/")
                || lower.contains("log_event")
                || lower.contains("ptracking")
                || lower.contains("generate_204")
                || lower.contains("doubleclick")
                || lower.contains("accounts.google.com")) {
            return false;
        }
        boolean allowedHost = lower.contains("youtube.com")
                || lower.contains("ytimg.com")
                || lower.contains("gstatic.com")
                || lower.contains("googleapis.com")
                || lower.contains("ggpht.com");
        if (!allowedHost) return false;

        int q = lower.indexOf('?');
        String path = q >= 0 ? lower.substring(0, q) : lower;
        return path.contains("/embed/")
                || path.endsWith("/watch")
                || path.endsWith(".js")
                || path.endsWith(".css")
                || path.endsWith(".jpg")
                || path.endsWith(".jpeg")
                || path.endsWith(".png")
                || path.endsWith(".webp")
                || path.endsWith(".gif")
                || path.endsWith(".svg")
                || path.endsWith(".ico")
                || path.endsWith(".woff")
                || path.endsWith(".woff2");
    }

    private String patchHtmlForKitKat(String html) {
        if (html == null) return "";
        // Fix YouTube inline ES6 arrow functions that throw SyntaxError on Chrome 30/33
        html = html.replace("res => window.ytAtN = res", "function(res){window.ytAtN=res;}");
        html = html.replace("() => {window.ytAtN();", "function(){window.ytAtN();");
        html = html.replace("() => window.ytAtN()", "function(){window.ytAtN();}");

        // Inject minimal ES5 polyfills + global error capture right after <head>
        String polyfill = "<script>"
                + "if(typeof globalThis==='undefined'){window.globalThis=window;}"
                + "if(typeof Object.assign!=='function'){Object.assign=function(t){for(var i=1;i<arguments.length;i++){var s=arguments[i];if(s){for(var k in s){if(Object.prototype.hasOwnProperty.call(s,k)){t[k]=s[k];}}}}return t;};}"
                + "if(typeof Promise!=='function'){window.Promise=function(fn){var self=this;self._s=0;self._v=undefined;self._cb=[];"
                + "function done(st,v){if(self._s!==0)return;self._s=st;self._v=v;setTimeout(function(){for(var i=0;i<self._cb.length;i++){run(self._cb[i]);}self._cb=[];},0);}"
                + "function run(h){var cb=self._s===1?h.ok:h.er;if(!cb){if(self._s===1)h.res(self._v);else h.rej(self._v);return;}try{var r=cb(self._v);if(r&&typeof r.then==='function'){r.then(h.res,h.rej);}else{h.res(r);}}catch(e){h.rej(e);}}"
                + "this.then=function(ok,er){return new Promise(function(res,rej){var h={ok:ok,er:er,res:res,rej:rej};if(self._s===0)self._cb.push(h);else setTimeout(function(){run(h);},0);});};"
                + "this['catch']=function(er){return this.then(null,er);};"
                + "try{fn(function(v){done(1,v);},function(e){done(2,e);});}catch(e){done(2,e);}};"
                + "Promise.resolve=function(v){return new Promise(function(r){r(v);});};"
                + "Promise.reject=function(e){return new Promise(function(_,j){j(e);});};"
                + "Promise.all=function(arr){return new Promise(function(res,rej){var out=[],rem=arr.length;if(!rem){res(out);return;}for(var i=0;i<arr.length;i++){(function(idx){Promise.resolve(arr[idx]).then(function(v){out[idx]=v;rem--;if(!rem)res(out);},rej);})(i);}});};"
                + "}"
                + "window.onerror=function(msg,src,line){if(window.LiteTubeBridge){window.LiteTubeBridge.onJsError(String(msg)+' @'+line);}};"
                + "</script>";

        int headIdx = html.indexOf("<head");
        if (headIdx >= 0) {
            int closeIdx = html.indexOf('>', headIdx);
            if (closeIdx >= 0) {
                return html.substring(0, closeIdx + 1) + polyfill + html.substring(closeIdx + 1);
            }
        }
        return polyfill + html;
    }

    private void updateDebugBanner() {
        if (tvDebugInfo == null) return;
        if (!usingWebView && isPrepared && videoView.isPlaying()) {
            tvDebugInfo.setVisibility(View.GONE);
            return;
        }
        if (usingWebView && webPlaying) {
            tvDebugInfo.setVisibility(View.GONE);
            return;
        }
        String mode = usingWebView ? (currentWebMode == WEB_MODE_MOBILE ? "WEB_MOB" : "WEB_EMB") : "NATIVE";
        StringBuilder sb = new StringBuilder();
        sb.append("v2.1.2 | ").append(defaultUaShort).append(" | ").append(mode);
        if (usingWebView) {
            sb.append(" | px=").append(proxyOk).append("/").append(proxyFail);
        }
        if (!TextUtils.isEmpty(webDiag)) {
            sb.append(" | ").append(webDiag);
        }
        if (!TextUtils.isEmpty(lastJsError)) {
            sb.append("\nJS: ").append(lastJsError.length() > 110 ? lastJsError.substring(0, 110) : lastJsError);
        }
        if (!TextUtils.isEmpty(lastProxyErr) && proxyFail > 0) {
            sb.append("\nPX: ").append(lastProxyErr.length() > 90 ? lastProxyErr.substring(0, 90) : lastProxyErr);
        }
        tvDebugInfo.setVisibility(View.VISIBLE);
        tvDebugInfo.setText(sb.toString());
        tvDebugInfo.bringToFront();
    }

    private class WebBridge {
        @JavascriptInterface
        public void onEmbedUnavailable() {
            handler.post(() -> {
                if (usingWebView && currentWebMode == WEB_MODE_EMBED && !triedMobileFallback) {
                    triedMobileFallback = true;
                    tvStatus.setText("Switching to Mobile Web Player...");
                    loadWebMode(WEB_MODE_MOBILE);
                }
            });
        }

        @JavascriptInterface
        public void onJsError(String msg) {
            handler.post(() -> {
                lastJsError = msg;
                updateDebugBanner();
            });
        }

        @JavascriptInterface
        public void onDiag(String msg) {
            handler.post(() -> {
                webDiag = msg;
                updateDebugBanner();
            });
        }

        @JavascriptInterface
        public void onState(boolean playing, int curSec, int durSec) {
            handler.post(() -> {
                webPlaying = playing;
                webCurrentSec = Math.max(0, curSec);
                webDurationSec = Math.max(0, durSec);
                if (playing) {
                    layoutLoading.setVisibility(View.GONE);
                }
                updateDebugBanner();
                updatePlayPauseButton();
            });
        }
    }

    private void injectWebHelperAndAutoPlay() {
        if (!usingWebView || webView == null) return;
        String hideChromeCss = "";
        if (currentWebMode == WEB_MODE_MOBILE) {
            hideChromeCss =
                    "if(!document.getElementById('lt_style')){"
                            + "var st=document.createElement('style');st.id='lt_style';"
                            + "st.innerHTML='ytm-mobile-topbar-renderer,header,.mobile-topbar-header,ytm-app-banner,.related-chips-slot-wrapper,ytm-single-column-watch-next-results-renderer .item-section{display:none !important;}"
                            + "body,html{background:#000 !important;overflow:hidden !important;margin:0 !important;padding:0 !important;}"
                            + "video{position:fixed !important;top:0 !important;left:0 !important;width:100vw !important;height:100vh !important;background:#000 !important;z-index:9999 !important;object-fit:contain !important;}';"
                            + "document.head.appendChild(st);}";
        }
        // Pure ES5 JS for Android 4.4.4 WebView compatibility
        String js = "javascript:(function(){"
                + "try{"
                + hideChromeCss
                + "var txt=(document.body&&document.body.innerText)?document.body.innerText:'';"
                + "if(txt.indexOf('Video unavailable')>=0||txt.indexOf('Playback on other websites')>=0||txt.indexOf('Error 15')>=0){"
                + "if(window.LiteTubeBridge){window.LiteTubeBridge.onEmbedUnavailable();}return;}"
                + "var btn=document.querySelector('.ytp-large-play-button');"
                + "if(btn){btn.click();}"
                + "var v=document.querySelector('video');"
                + "if(window.LiteTubeBridge){"
                + "var inf='v='+(v?'Y':'N');"
                + "if(v){inf+=' rs='+v.readyState+' ns='+v.networkState+' p='+(v.paused?1:0)+' src='+(v.currentSrc?'Y':'N')+' err='+(v.error?v.error.code:0);}"
                + "else{var btxt=(document.body&&document.body.innerText)?document.body.innerText.replace(/\\s+/g,' ').substring(0,50):'empty';inf+=' txt='+btxt;}"
                + "window.LiteTubeBridge.onDiag(inf);"
                + "}"
                + "if(v){"
                + "if(v.paused){try{v.play();}catch(e){}}"
                + "if(window.LiteTubeBridge){window.LiteTubeBridge.onState(!v.paused,Math.floor(v.currentTime||0),Math.floor(v.duration||0));}"
                + "if(!v._ltHooked){v._ltHooked=true;"
                + "v.addEventListener('timeupdate',function(){if(window.LiteTubeBridge){window.LiteTubeBridge.onState(!v.paused,Math.floor(v.currentTime||0),Math.floor(v.duration||0));}});"
                + "v.addEventListener('playing',function(){if(window.LiteTubeBridge){window.LiteTubeBridge.onState(true,Math.floor(v.currentTime||0),Math.floor(v.duration||0));}});"
                + "v.addEventListener('pause',function(){if(window.LiteTubeBridge){window.LiteTubeBridge.onState(false,Math.floor(v.currentTime||0),Math.floor(v.duration||0));}});"
                + "}}"
                + "}catch(e){}"
                + "})()";
        webView.loadUrl(js);
    }

    private void setupListeners() {
        btnBack.setOnClickListener(v -> finish());
        btnBackward.setOnClickListener(v -> seekRelative(-10_000));
        btnForward.setOnClickListener(v -> seekRelative(10_000));
        btnPlayPause.setOnClickListener(v -> togglePlayPause());
        btnVolDown.setOnClickListener(v -> adjustVolume(-1));
        btnVolUp.setOnClickListener(v -> adjustVolume(1));
        btnMute.setOnClickListener(v -> toggleMute());

        btnMoreVideos.setOnClickListener(v -> {
            if (layoutMoreDrawer.getVisibility() == View.VISIBLE) {
                layoutMoreDrawer.setVisibility(View.GONE);
            } else {
                layoutMoreDrawer.setVisibility(View.VISIBLE);
                layoutMoreDrawer.requestFocus();
            }
            resetAutoHide();
        });

        btnQuality.setOnClickListener(v -> showQualityDialog());

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                if (usingWebView && webDurationSec > 0) {
                    int targetSec = (int) ((webDurationSec * (long) progress) / 1000L);
                    tvCurrentTime.setText(formatTime(targetSec * 1000L));
                } else if (!usingWebView && isPrepared && videoView.getDuration() > 0) {
                    int target = (int) ((videoView.getDuration() * (long) progress) / 1000L);
                    tvCurrentTime.setText(formatTime(target));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                userSeeking = true;
                handler.removeCallbacks(hideOverlayRunnable);
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (usingWebView && webDurationSec > 0) {
                    int targetSec = (int) ((webDurationSec * (long) sb.getProgress()) / 1000L);
                    webView.loadUrl("javascript:(function(){var v=document.querySelector('video');if(v){v.currentTime=" + targetSec + ";}})()");
                } else if (!usingWebView && isPrepared && videoView.getDuration() > 0) {
                    int target = (int) ((videoView.getDuration() * (long) sb.getProgress()) / 1000L);
                    videoView.seekTo(target);
                }
                resetAutoHide();
            }
        });

        videoView.setOnClickListener(v -> toggleOverlay());
    }

    private void toggleOverlay() {
        if (layoutControls.getVisibility() == View.VISIBLE) {
            hideControls();
        } else {
            showControls();
        }
    }

    private void loadVideo(VideoItem video) {
        final int token = ++lastLoadToken;
        currentVideo = video;
        isPrepared = false;
        usingWebView = false;
        webPlaying = false;
        webCurrentSec = 0;
        webDurationSec = 0;
        triedMobileFallback = false;
        lastJsError = "";
        webDiag = "loading";
        proxyOk = 0;
        proxyFail = 0;
        lastProxyErr = "";
        updateDebugBanner();

        tvTitle.setText(video.title);
        layoutLoading.setVisibility(View.VISIBLE);
        tvStatus.setText("Loading video...");
        showControls();

        handler.removeCallbacks(webAutoPlayRunnable);
        try {
            videoView.stopPlayback();
        } catch (Exception ignored) {
        }
        webView.stopLoading();
        webView.loadUrl("about:blank");
        webView.setVisibility(View.GONE);
        videoView.setVisibility(View.VISIBLE);

        new Thread(() -> {
            // Also expose native player step on screen
            handler.post(() -> {
                webDiag = "fetching streams...";
                updateDebugBanner();
            });
            VideoStreamInfo info = null;
            try {
                info = apiService.fetchVideoStreams(video.id, 0);
            } catch (Exception ignored) {
            }
            if (info == null || (info.progressiveStreams.isEmpty() && TextUtils.isEmpty(info.hlsUrl))) {
                try {
                    VideoStreamInfo vrInfo = apiService.fetchVideoStreams(video.id, 2);
                    if (vrInfo != null) {
                        if (info == null || !vrInfo.progressiveStreams.isEmpty()) {
                            info = vrInfo;
                        }
                    }
                } catch (Exception ignored) {
                }
            }

            // Probe first muxed MP4 at offset 5MB to detect YouTube's 1-minute 403 cutoff upfront
            String playableNativeUrl = null;
            String playableNativeLabel = null;
            String ua = (info != null && !TextUtils.isEmpty(info.userAgent))
                    ? info.userAgent : NetworkClient.USER_AGENT;
            if (info != null && !info.progressiveStreams.isEmpty()) {
                for (VideoStreamInfo.StreamCandidate p : info.progressiveStreams) {
                    if (isFullStreamAccessible(p.url, ua)) {
                        try {
                            playableNativeUrl = localProxy.registerStream(p.url, ua);
                            playableNativeLabel = p.label + " MP4";
                            break;
                        } catch (Exception e) {
                            playableNativeUrl = p.url;
                            playableNativeLabel = p.label + " MP4";
                            break;
                        }
                    }
                }
            }

            final VideoStreamInfo finalInfo = info;
            final String finalNativeUrl = playableNativeUrl;
            final String finalNativeLabel = playableNativeLabel;
            runOnUiThread(() -> {
                if (token != lastLoadToken || isFinishing()) return;
                currentStreamInfo = finalInfo;
                if (finalInfo != null && !finalInfo.relatedVideos.isEmpty()) {
                    moreAdapter.setVideos(finalInfo.relatedVideos);
                }
                nativeUrls.clear();
                nativeLabels.clear();
                nativeIndex = 0;

                if (!TextUtils.isEmpty(finalNativeUrl)) {
                    nativeUrls.add(finalNativeUrl);
                    nativeLabels.add(finalNativeLabel);
                    playNativeAttempt(0);
                } else {
                    boolean canEmbed = (finalInfo == null) || finalInfo.playableInEmbed;
                    loadWebMode(canEmbed ? WEB_MODE_EMBED : WEB_MODE_MOBILE);
                }
            });
        }).start();
    }

    /**
     * Checks whether a muxed MP4 URL serves bytes past 5MB (avoiding YouTube's ~60s 403 cutoff).
     */
    private boolean isFullStreamAccessible(String url, String userAgent) {
        if (TextUtils.isEmpty(url)) return false;
        Response r = null;
        try {
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", userAgent)
                    .header("Range", "bytes=5242880-5243903")
                    .build();
            r = NetworkClient.getClient().newCall(req).execute();
            int code = r.code();
            // 206/200 = full stream works; 416 = video shorter than 5MB (also fine)
            return code == 206 || code == 200 || code == 416;
        } catch (Exception e) {
            return false;
        } finally {
            if (r != null) r.close();
        }
    }

    private void playNativeAttempt(int idx) {
        if (idx >= nativeUrls.size()) {
            boolean canEmbed = (currentStreamInfo == null) || currentStreamInfo.playableInEmbed;
            loadWebMode(canEmbed ? WEB_MODE_EMBED : WEB_MODE_MOBILE);
            return;
        }
        nativeIndex = idx;
        usingWebView = false;
        isPrepared = false;
        videoView.setVisibility(View.VISIBLE);
        webView.setVisibility(View.GONE);
        layoutLoading.setVisibility(View.VISIBLE);
        tvStatus.setText("Playing (" + nativeLabels.get(idx) + ")...");

        String uri = nativeUrls.get(idx);
        if (uri.startsWith("http://127.0.0.1")) {
            videoView.setVideoURI(Uri.parse(uri));
        } else {
            Map<String, String> headers = new HashMap<>();
            String ua = (currentStreamInfo != null && !TextUtils.isEmpty(currentStreamInfo.userAgent))
                    ? currentStreamInfo.userAgent : NetworkClient.USER_AGENT;
            headers.put("User-Agent", ua);
            videoView.setVideoURI(Uri.parse(uri), headers);
        }
    }

    private void tryNextNativeOrWeb() {
        int next = nativeIndex + 1;
        if (next < nativeUrls.size()) {
            playNativeAttempt(next);
        } else {
            boolean canEmbed = (currentStreamInfo == null) || currentStreamInfo.playableInEmbed;
            loadWebMode(canEmbed ? WEB_MODE_EMBED : WEB_MODE_MOBILE);
        }
    }

    private void loadWebMode(int mode) {
        if (currentVideo == null) return;
        usingWebView = true;
        currentWebMode = mode;
        webPlaying = false;
        autoPlayAttempts = 0;
        webDiag = "loading page";
        updateDebugBanner();
        handler.removeCallbacks(webAutoPlayRunnable);

        try {
            videoView.stopPlayback();
        } catch (Exception ignored) {
        }
        videoView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        layoutLoading.setVisibility(View.VISIBLE);

        Map<String, String> extraHeaders = new HashMap<>();
        extraHeaders.put("Referer", "https://www.youtube.com/");

        String vq = getVqParam();
        if (mode == WEB_MODE_MOBILE) {
            tvStatus.setText("Loading Mobile Web Player...");
            String url = "https://m.youtube.com/watch?v=" + currentVideo.id + "&autoplay=1";
            webView.loadUrl(url, extraHeaders);
        } else {
            tvStatus.setText("Loading Web Player...");
            String url = "https://www.youtube.com/embed/" + currentVideo.id
                    + "?autoplay=1&rel=0&playsinline=1&iv_load_policy=3&vq=" + vq
                    + "&origin=https://www.youtube.com";
            webView.loadUrl(url, extraHeaders);
        }
        resetAutoHide();
    }

    private String getVqParam() {
        if (PrefsManager.QUALITY_1080P.equals(selectedQuality)) return "hd1080";
        if (PrefsManager.QUALITY_720P.equals(selectedQuality)) return "hd720";
        return "large"; // 480p
    }

    private void showQualityDialog() {
        final String[] labels = {
                "480p (Auto)",
                "720p (Auto)",
                "1080p (Auto)",
                "Web Player (Embed)",
                "Web Player (Mobile Full)"
        };
        final String[] values = {
                PrefsManager.QUALITY_480P,
                PrefsManager.QUALITY_720P,
                PrefsManager.QUALITY_1080P,
                "web_embed",
                "web_mobile"
        };
        int checked = 0;
        if (usingWebView && currentWebMode == WEB_MODE_MOBILE) {
            checked = 4;
        } else if (usingWebView && currentWebMode == WEB_MODE_EMBED) {
            checked = 3;
        } else {
            for (int i = 0; i < 3; i++) {
                if (selectedQuality != null && selectedQuality.startsWith(values[i])) {
                    checked = i;
                    break;
                }
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Select Quality / Player Mode")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    String val = values[which];
                    if ("web_embed".equals(val)) {
                        triedMobileFallback = false;
                        loadWebMode(WEB_MODE_EMBED);
                    } else if ("web_mobile".equals(val)) {
                        triedMobileFallback = true;
                        loadWebMode(WEB_MODE_MOBILE);
                    } else {
                        selectedQuality = val;
                        prefs.setPreferredQuality(selectedQuality);
                        updateQualityButtonText();
                        if (currentVideo != null) {
                            loadVideo(currentVideo);
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void updateQualityButtonText() {
        if (PrefsManager.QUALITY_1080P.equals(selectedQuality)) {
            btnQuality.setText("Quality: 1080p");
        } else if (PrefsManager.QUALITY_720P.equals(selectedQuality)) {
            btnQuality.setText("Quality: 720p");
        } else {
            btnQuality.setText("Quality: 480p");
        }
    }

    private void seekRelative(int deltaMs) {
        if (usingWebView) {
            int sec = deltaMs / 1000;
            webView.loadUrl("javascript:(function(){var v=document.querySelector('video');if(v){v.currentTime=Math.max(0,(v.currentTime||0)+(" + sec + "));}})()");
        } else if (isPrepared) {
            int pos = Math.max(0, videoView.getCurrentPosition() + deltaMs);
            int dur = videoView.getDuration();
            if (dur > 0) pos = Math.min(pos, dur);
            videoView.seekTo(pos);
        }
        resetAutoHide();
    }

    private void togglePlayPause() {
        if (usingWebView) {
            webView.loadUrl("javascript:(function(){var v=document.querySelector('video');if(v){if(v.paused)v.play();else v.pause();}else{var b=document.querySelector('.ytp-large-play-button');if(b)b.click();}})()");
        } else if (isPrepared) {
            if (videoView.isPlaying()) {
                videoView.pause();
            } else {
                videoView.start();
            }
            updatePlayPauseButton();
        }
        resetAutoHide();
    }

    private void updatePlayPauseButton() {
        boolean playing = usingWebView ? webPlaying : (isPrepared && videoView.isPlaying());
        btnPlayPause.setText(playing ? "Pause" : "Play");
    }

    private void adjustVolume(int direction) {
        if (audioManager == null) return;
        isMuted = false;
        audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                direction > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                0);
        updateVolumeBadge();
        resetAutoHide();
    }

    private void toggleMute() {
        if (audioManager == null) return;
        if (!isMuted) {
            preMuteVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            isMuted = true;
            btnMute.setText("Unmute");
        } else {
            int restore = preMuteVolume >= 0 ? preMuteVolume : 5;
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, restore, 0);
            isMuted = false;
            btnMute.setText("Mute");
        }
        updateVolumeBadge();
        resetAutoHide();
    }

    private void updateVolumeBadge() {
        if (audioManager == null) return;
        int current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int pct = max > 0 ? (current * 100) / max : 0;
        tvVolumeBadge.setText(isMuted || pct == 0 ? "Muted" : "Vol: " + pct + "%");
        btnMute.setText(isMuted || pct == 0 ? "Unmute" : "Mute");
    }

    private void showControls() {
        layoutControls.setVisibility(View.VISIBLE);
        resetAutoHide();
    }

    private void hideControls() {
        if (layoutMoreDrawer.getVisibility() == View.VISIBLE) {
            return;
        }
        layoutControls.setVisibility(View.GONE);
    }

    private void resetAutoHide() {
        handler.removeCallbacks(hideOverlayRunnable);
        handler.postDelayed(hideOverlayRunnable, 4500);
    }

    private void updateProgressUi() {
        if (userSeeking) return;
        if (usingWebView) {
            if (webDurationSec > 0) {
                tvCurrentTime.setText(formatTime(webCurrentSec * 1000L));
                tvTotalTime.setText(formatTime(webDurationSec * 1000L));
                seekBar.setProgress((int) ((webCurrentSec * 1000L) / webDurationSec));
            }
            return;
        }
        if (!isPrepared) return;
        try {
            int pos = Math.max(0, videoView.getCurrentPosition());
            int dur = Math.max(0, videoView.getDuration());
            tvCurrentTime.setText(formatTime(pos));
            tvTotalTime.setText(formatTime(dur));
            if (dur > 0) {
                seekBar.setProgress((int) ((pos * 1000L) / dur));
            }
            updatePlayPauseButton();
        } catch (Exception ignored) {
        }
    }

    private String formatTime(long ms) {
        long totalSec = ms / 1000L;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_HOVER_MOVE) {
            showControls();
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_BACK) {
                if (customFullscreenView != null) {
                    hideCustomFullscreenView();
                    return true;
                }
                if (layoutMoreDrawer.getVisibility() == View.VISIBLE) {
                    layoutMoreDrawer.setVisibility(View.GONE);
                    btnMoreVideos.requestFocus();
                    return true;
                }
                if (layoutControls.getVisibility() == View.VISIBLE) {
                    hideControls();
                    return true;
                }
                finish();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU) {
                showControls();
                btnPlayPause.requestFocus();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                showControls();
                togglePlayPause();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                showControls();
                seekRelative(-10_000);
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                showControls();
                seekRelative(10_000);
                return true;
            }
            if (layoutControls.getVisibility() != View.VISIBLE
                    && (code == KeyEvent.KEYCODE_DPAD_CENTER
                    || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_DPAD_UP
                    || code == KeyEvent.KEYCODE_DPAD_DOWN
                    || code == KeyEvent.KEYCODE_DPAD_LEFT
                    || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                showControls();
                btnPlayPause.requestFocus();
                return true;
            }
            resetAutoHide();
        }
        return super.dispatchKeyEvent(event);
    }

    private void hideCustomFullscreenView() {
        if (customFullscreenView == null) return;
        playerRoot.removeView(customFullscreenView);
        customFullscreenView = null;
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
        if (usingWebView) {
            webView.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            webView.onResume();
        } catch (Exception ignored) {
        }
        handler.post(progressRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(progressRunnable);
        handler.removeCallbacks(hideOverlayRunnable);
        handler.removeCallbacks(webAutoPlayRunnable);
        try {
            if (videoView.isPlaying()) videoView.pause();
        } catch (Exception ignored) {
        }
        try {
            webView.onPause();
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(webAutoPlayRunnable);
        try {
            videoView.stopPlayback();
        } catch (Exception ignored) {
        }
        if (localProxy != null) {
            localProxy.stop();
        }
        try {
            webView.destroy();
        } catch (Exception ignored) {
        }
    }
}
