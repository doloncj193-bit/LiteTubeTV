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
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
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
import com.litetube.tv.network.NetworkClient;
import com.litetube.tv.ui.MoreVideosAdapter;
import com.litetube.tv.util.PrefsManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Simple, lightweight in-app player using Native Android VideoView (for muxed MP4/HLS)
 * with automatic fallback to an in-app YouTube WebView Embed player.
 */
public class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_VIDEO = "extra_video";

    private VideoView videoView;
    private WebView webView;
    private LinearLayout layoutLoading;
    private TextView tvStatus;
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

    private VideoItem currentVideo;
    private VideoStreamInfo currentStreamInfo;
    private String selectedQuality;
    private final List<String> nativeUrls = new ArrayList<>();
    private final List<String> nativeLabels = new ArrayList<>();
    private int nativeIndex = 0;

    private boolean usingWebView = false;
    private boolean isMuted = false;
    private int preMuteVolume = -1;
    private boolean userSeeking = false;
    private boolean isPrepared = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideOverlayRunnable = this::hideControls;
    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgressUi();
            handler.postDelayed(this, 500);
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
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        selectedQuality = prefs.getPreferredQuality();

        bindViews();
        setupVideoView();
        setupWebView();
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
        videoView = findViewById(R.id.nativeVideoView);
        webView = findViewById(R.id.webPlayerView);
        layoutLoading = findViewById(R.id.layoutPlayerLoading);
        tvStatus = findViewById(R.id.tvPlayerStatus);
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
            tryNextNativeOrWeb();
            return true;
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            ws.setMediaPlaybackRequiresUserGesture(false);
        }
        ws.setUserAgentString(
                "Mozilla/5.0 (Linux; Android 8.0; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/90.0.4430.91 Safari/537.36");

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.proceed(); // Needed on Android 4.4.4 for modern CAs
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                layoutLoading.setVisibility(View.GONE);
                // Try auto-clicking play button if paused
                view.loadUrl("javascript:(function(){var v=document.querySelector('video');if(v&&v.paused){v.play();}})()");
            }
        });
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
                if (fromUser && !usingWebView && isPrepared && videoView.getDuration() > 0) {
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
                if (!usingWebView && isPrepared && videoView.getDuration() > 0) {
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
        currentVideo = video;
        isPrepared = false;
        usingWebView = false;
        tvTitle.setText(video.title);
        layoutLoading.setVisibility(View.VISIBLE);
        tvStatus.setText("Loading video...");
        showControls();

        try {
            videoView.stopPlayback();
        } catch (Exception ignored) {
        }
        webView.loadUrl("about:blank");
        webView.setVisibility(View.GONE);
        videoView.setVisibility(View.VISIBLE);

        new Thread(() -> {
            VideoStreamInfo info = null;
            try {
                // Try ANDROID_VR first as it often provides muxed MP4 (itag=18/22)
                info = apiService.fetchVideoStreams(video.id, 2);
            } catch (Exception ignored) {
            }
            if (info == null || (info.progressiveStreams.isEmpty() && TextUtils.isEmpty(info.hlsUrl))) {
                try {
                    info = apiService.fetchVideoStreams(video.id, 0);
                } catch (Exception ignored) {
                }
            }
            final VideoStreamInfo finalInfo = info;
            runOnUiThread(() -> {
                currentStreamInfo = finalInfo;
                if (finalInfo != null && !finalInfo.relatedVideos.isEmpty()) {
                    moreAdapter.setVideos(finalInfo.relatedVideos);
                }
                prepareNativeQueueOrFallback(finalInfo);
            });
        }).start();
    }

    private void prepareNativeQueueOrFallback(VideoStreamInfo info) {
        nativeUrls.clear();
        nativeLabels.clear();
        nativeIndex = 0;

        if (info != null) {
            for (VideoStreamInfo.StreamCandidate p : info.progressiveStreams) {
                nativeUrls.add(p.url);
                nativeLabels.add(p.label + " MP4");
            }
            if (!TextUtils.isEmpty(info.hlsUrl)) {
                nativeUrls.add(info.hlsUrl);
                nativeLabels.add("HLS Auto");
            }
        }

        if (!nativeUrls.isEmpty()) {
            playNativeAttempt(0);
        } else {
            switchToWebView();
        }
    }

    private void playNativeAttempt(int idx) {
        if (idx >= nativeUrls.size()) {
            switchToWebView();
            return;
        }
        nativeIndex = idx;
        usingWebView = false;
        isPrepared = false;
        videoView.setVisibility(View.VISIBLE);
        webView.setVisibility(View.GONE);
        layoutLoading.setVisibility(View.VISIBLE);
        tvStatus.setText("Playing (" + nativeLabels.get(idx) + ")...");

        Map<String, String> headers = new HashMap<>();
        String ua = (currentStreamInfo != null && !TextUtils.isEmpty(currentStreamInfo.userAgent))
                ? currentStreamInfo.userAgent : NetworkClient.USER_AGENT;
        headers.put("User-Agent", ua);
        videoView.setVideoURI(Uri.parse(nativeUrls.get(idx)), headers);
    }

    private void tryNextNativeOrWeb() {
        int next = nativeIndex + 1;
        if (next < nativeUrls.size()) {
            playNativeAttempt(next);
        } else {
            switchToWebView();
        }
    }

    private void switchToWebView() {
        if (currentVideo == null) return;
        usingWebView = true;
        try {
            videoView.stopPlayback();
        } catch (Exception ignored) {
        }
        videoView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        layoutLoading.setVisibility(View.VISIBLE);
        tvStatus.setText("Loading Web Player...");

        String embedUrl = "https://www.youtube.com/embed/" + currentVideo.id
                + "?autoplay=1&rel=0&playsinline=1&iv_load_policy=3";
        webView.loadUrl(embedUrl);
        resetAutoHide();
    }

    private void showQualityDialog() {
        final String[] labels = {"480p", "720p", "1080p", "Web Player (Fallback)"};
        final String[] values = {
                PrefsManager.QUALITY_480P,
                PrefsManager.QUALITY_720P,
                PrefsManager.QUALITY_1080P,
                "web"
        };
        int checked = 0;
        for (int i = 0; i < 3; i++) {
            if (selectedQuality != null && selectedQuality.startsWith(values[i])) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Select Quality / Player")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if ("web".equals(values[which])) {
                        switchToWebView();
                    } else {
                        selectedQuality = values[which];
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
            webView.loadUrl("javascript:(function(){var v=document.querySelector('video');if(v){v.currentTime+=(" + sec + ");}})()");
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
            webView.loadUrl("javascript:(function(){var v=document.querySelector('video');if(v){if(v.paused)v.play();else v.pause();}})()");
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
        if (!usingWebView && isPrepared && videoView.isPlaying()) {
            btnPlayPause.setText("Pause");
        } else {
            btnPlayPause.setText("Play");
        }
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
        handler.postDelayed(hideOverlayRunnable, 5000);
    }

    private void updateProgressUi() {
        if (usingWebView || !isPrepared || userSeeking) return;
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
            return String.format("%d:%02d:%02d", h, m, s);
        }
        return String.format("%d:%02d", m, s);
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

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(progressRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(progressRunnable);
        handler.removeCallbacks(hideOverlayRunnable);
        try {
            if (videoView.isPlaying()) videoView.pause();
        } catch (Exception ignored) {
        }
        webView.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            videoView.stopPlayback();
        } catch (Exception ignored) {
        }
        webView.destroy();
    }
}
