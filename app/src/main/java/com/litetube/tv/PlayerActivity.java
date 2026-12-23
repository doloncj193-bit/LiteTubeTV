package com.litetube.tv;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.analytics.AnalyticsListener;
import com.google.android.exoplayer2.ext.okhttp.OkHttpDataSourceFactory;
import com.google.android.exoplayer2.mediacodec.MediaCodecInfo;
import com.google.android.exoplayer2.mediacodec.MediaCodecSelector;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.ui.PlayerView;
import com.litetube.tv.api.YouTubeApiService;
import com.litetube.tv.model.VideoItem;
import com.litetube.tv.model.VideoStreamInfo;
import com.litetube.tv.network.NetworkClient;
import com.litetube.tv.ui.MoreVideosAdapter;
import com.litetube.tv.util.PrefsManager;
import java.util.ArrayList;
import java.util.List;

/**
 * In-app fullscreen TV player supporting D-pad remote & mouse controls,
 * 480p / 720p60fps / 1080p60fps quality selection, automatic stream fallbacks,
 * and an expandable "More Videos" suggestion drawer.
 */
public class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_VIDEO = "extra_video";

    private PlayerView exoPlayerView;
    private SimpleExoPlayer player;
    private OkHttpDataSourceFactory dataSourceFactory;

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
    private final List<PlaybackAttempt> attemptQueue = new ArrayList<>();
    private int attemptIndex = 0;
    private int streamTier = 0;
    private long resumePositionMs = 0;
    private boolean isMuted = false;
    private int preMuteVolume = -1;
    private boolean userSeeking = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideOverlayRunnable = this::hideControls;
    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgressUi();
            handler.postDelayed(this, 500);
        }
    };

    private static class PlaybackAttempt {
        final String label;
        final String videoUrl;
        final String audioUrl;
        final boolean isHls;

        PlaybackAttempt(String label, String videoUrl, String audioUrl, boolean isHls) {
            this.label = label;
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.isHls = isHls;
        }
    }

    public static void start(Context context, VideoItem video) {
        Intent intent = new Intent(context, PlayerActivity.class);
        intent.putExtra(EXTRA_VIDEO, video);
        context.startActivity(intent);
    }

    private void traceStep(String step) {
        getSharedPreferences(LiteTubeApp.PREFS_CRASH, MODE_PRIVATE)
                .edit()
                .putString(LiteTubeApp.KEY_LAST_STEP, step)
                .putBoolean(LiteTubeApp.KEY_PLAYER_EXITED_CLEAN, false)
                .commit();
    }

    private void markCleanExit() {
        getSharedPreferences(LiteTubeApp.PREFS_CRASH, MODE_PRIVATE)
                .edit()
                .putBoolean(LiteTubeApp.KEY_PLAYER_EXITED_CLEAN, true)
                .commit();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        traceStep("1. onCreate start");
        setContentView(R.layout.activity_player);

        prefs = new PrefsManager(this);
        apiService = new YouTubeApiService(this);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        selectedQuality = prefs.getPreferredQuality();

        dataSourceFactory = new OkHttpDataSourceFactory(
                NetworkClient.getStreamingClient(), NetworkClient.USER_AGENT);

        try {
            bindViews();
            initPlayer(PrefsManager.QUALITY_480P.equals(selectedQuality));
            setupListeners();
        } catch (Throwable t) {
            new AlertDialog.Builder(this)
                    .setTitle("Player Init Error")
                    .setMessage(android.util.Log.getStackTraceString(t))
                    .setPositiveButton("Back", (d, w) -> finish())
                    .show();
            return;
        }

        VideoItem initial = (VideoItem) getIntent().getSerializableExtra(EXTRA_VIDEO);
        if (initial == null || TextUtils.isEmpty(initial.id)) {
            Toast.makeText(this, "Invalid video", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        loadVideo(initial);
    }

    private void bindViews() {
        exoPlayerView = findViewById(R.id.exoPlayerView);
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
            resumePositionMs = 0;
            loadVideo(video);
        });
        rvMore.setAdapter(moreAdapter);

        updateVolumeBadge();
        updateQualityButtonText();
    }

    private void releasePlayer() {
        if (player != null) {
            exoPlayerView.setPlayer(null);
            player.release();
            player = null;
        }
    }

    private void initPlayer(boolean preferSoftwareDecoder) {
        releasePlayer();
        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true);

        // On Android 4.x (API < 21), vendor hardware OMX decoders crash natively on YouTube fMP4.
        // Always prefer Google's built-in software decoder (OMX.google.*).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            renderersFactory.setMediaCodecSelector(new MediaCodecSelector() {
                @NonNull
                @Override
                public List<MediaCodecInfo> getDecoderInfos(
                        @NonNull String mimeType,
                        boolean requiresSecureDecoder,
                        boolean requiresTunnelingDecoder) throws MediaCodecUtil.DecoderQueryException {
                    List<MediaCodecInfo> all = MediaCodecUtil.getDecoderInfos(
                            mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
                    List<MediaCodecInfo> sw = new ArrayList<>();
                    List<MediaCodecInfo> hw = new ArrayList<>();
                    for (MediaCodecInfo info : all) {
                        if (info.name != null && (info.name.startsWith("OMX.google.")
                                || info.name.startsWith("c2.android."))) {
                            sw.add(info);
                        } else {
                            hw.add(info);
                        }
                    }
                    sw.addAll(hw);
                    traceStep("5x. codec " + mimeType + " n=" + sw.size()
                            + (sw.isEmpty() ? "" : " 1st=" + sw.get(0).name));
                    return sw;
                }
            });
        }

        // Lightweight buffer sizes for Android 4.2 TVs with limited RAM (prevents OOM crashes)
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(5000, 15000, 1500, 3000)
                .build();

        player = new SimpleExoPlayer.Builder(this, renderersFactory)
                .setLoadControl(loadControl)
                .build();
        exoPlayerView.setPlayer(player);
        player.addAnalyticsListener(new AnalyticsListener() {
            @Override
            public void onLoadStarted(EventTime eventTime, com.google.android.exoplayer2.source.LoadEventInfo loadEventInfo, com.google.android.exoplayer2.source.MediaLoadData mediaLoadData) {
                traceStep("5l. loadStart " + (loadEventInfo.uri != null ? loadEventInfo.uri.getHost() : ""));
            }

            @Override
            public void onVideoInputFormatChanged(EventTime eventTime, com.google.android.exoplayer2.Format format, com.google.android.exoplayer2.decoder.DecoderReuseEvaluation decoderReuseEvaluation) {
                traceStep("5v. vidFmt " + format.sampleMimeType + " " + format.width + "x" + format.height);
            }

            @Override
            public void onAudioInputFormatChanged(EventTime eventTime, com.google.android.exoplayer2.Format format, com.google.android.exoplayer2.decoder.DecoderReuseEvaluation decoderReuseEvaluation) {
                traceStep("5u. audFmt " + format.sampleMimeType);
            }

            @Override
            public void onDecoderInitialized(EventTime eventTime, int trackType, String decoderName, long initializationDurationMs) {
                traceStep("5a. decoder=" + trackType + ":" + decoderName);
            }

            @Override
            public void onLoadError(EventTime eventTime, com.google.android.exoplayer2.source.LoadEventInfo loadEventInfo, com.google.android.exoplayer2.source.MediaLoadData mediaLoadData, java.io.IOException error, boolean wasCanceled) {
                traceStep("5b. loadErr=" + error.getClass().getSimpleName() + ": " + error.getMessage());
            }
        });
        player.addListener(new Player.EventListener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                traceStep("5. state=" + state);
                if (state == Player.STATE_BUFFERING) {
                    layoutLoading.setVisibility(View.VISIBLE);
                    tvStatus.setText("Buffering...");
                } else if (state == Player.STATE_READY) {
                    traceStep("6. STATE_READY");
                    layoutLoading.setVisibility(View.GONE);
                    updatePlayPauseButton();
                } else if (state == Player.STATE_ENDED) {
                    showControls();
                    updatePlayPauseButton();
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                updatePlayPauseButton();
            }

            @Override
            public void onPlayerError(@NonNull ExoPlaybackException error) {
                String msg = error.getCause() != null ? error.getCause().getMessage() : error.getMessage();
                traceStep("ERR: type=" + error.type + " msg=" + msg);
                tryNextFallbackStream(msg);
            }
        });
    }

    private void setupListeners() {
        btnBack.setOnClickListener(v -> {
            markCleanExit();
            finish();
        });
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
                if (fromUser && player != null && player.getDuration() > 0) {
                    long target = (player.getDuration() * progress) / 1000L;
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
                if (player != null && player.getDuration() > 0) {
                    long target = (player.getDuration() * sb.getProgress()) / 1000L;
                    player.seekTo(target);
                }
                resetAutoHide();
            }
        });

        exoPlayerView.setOnClickListener(v -> {
            if (layoutControls.getVisibility() == View.VISIBLE) {
                hideControls();
            } else {
                showControls();
            }
        });
    }

    private void loadVideo(VideoItem video) {
        loadVideoWithTier(video, 0);
    }

    private void loadVideoWithTier(VideoItem video, int tier) {
        streamTier = tier;
        currentVideo = video;
        tvTitle.setText(video.title);
        layoutLoading.setVisibility(View.VISIBLE);
        tvStatus.setText(tier == 0 ? "Fetching streams..." : "Switching stream source...");
        showControls();

        new Thread(() -> {
            try {
                traceStep("2. fetching streams tier=" + tier + " for " + video.id);
                VideoStreamInfo info = apiService.fetchVideoStreams(video.id, tier);
                traceStep("3. fetched adapt=" + info.adaptiveVideos.size()
                        + " prog=" + info.progressiveStreams.size()
                        + " audio=" + (info.bestAudioUrl != null));
                runOnUiThread(() -> {
                    currentStreamInfo = info;
                    String streamUa = !TextUtils.isEmpty(info.userAgent)
                            ? info.userAgent : NetworkClient.USER_AGENT;
                    dataSourceFactory = new OkHttpDataSourceFactory(
                            NetworkClient.getStreamingClient(), streamUa);
                    moreAdapter.setVideos(info.relatedVideos);
                    buildFallbackQueueAndPlay(info);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    layoutLoading.setVisibility(View.GONE);
                    Toast.makeText(PlayerActivity.this,
                            "Stream error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void buildFallbackQueueAndPlay(VideoStreamInfo info) {
        attemptQueue.clear();
        attemptIndex = 0;

        int targetHeight = 480;
        if (PrefsManager.QUALITY_1080P.equals(selectedQuality) || "1080p60".equals(selectedQuality)) {
            // Android 4.x OMX.google software decoder crashes on 1080p; use 720p HD on API < 21
            targetHeight = Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP ? 720 : 1080;
        } else if (PrefsManager.QUALITY_720P.equals(selectedQuality) || "720p60".equals(selectedQuality)) {
            targetHeight = 720;
        }

        // 1. Add matching adaptive H.264 stream + AAC audio first (with alternate audio URLs if 403)
        if (!TextUtils.isEmpty(info.bestAudioUrl)) {
            VideoStreamInfo.StreamCandidate bestMatch = findBestAdaptive(info.adaptiveVideos, targetHeight, true);
            if (bestMatch != null) {
                attemptQueue.add(new PlaybackAttempt(bestMatch.label, bestMatch.url, info.bestAudioUrl, false));
                for (String altAudio : info.audioUrls) {
                    if (!altAudio.equals(info.bestAudioUrl)) {
                        attemptQueue.add(new PlaybackAttempt(bestMatch.label + " (alt)", bestMatch.url, altAudio, false));
                    }
                }
            }
            // Also add lower H.264 adaptive fallbacks (skip <360p which often return HTTP 403)
            for (VideoStreamInfo.StreamCandidate c : info.adaptiveVideos) {
                if (c.isH264 && c.height >= 360 && c.height <= targetHeight
                        && (bestMatch == null || !c.url.equals(bestMatch.url))) {
                    attemptQueue.add(new PlaybackAttempt(c.label, c.url, info.bestAudioUrl, false));
                }
            }
        }

        // 2. Add muxed progressive MP4 streams (extremely reliable on Android 4.2)
        for (VideoStreamInfo.StreamCandidate p : info.progressiveStreams) {
            attemptQueue.add(new PlaybackAttempt(p.label + " MP4", p.url, null, false));
        }

        // 3. Add HLS stream if available
        if (!TextUtils.isEmpty(info.hlsUrl)) {
            attemptQueue.add(new PlaybackAttempt("HLS Auto", info.hlsUrl, null, true));
        }

        // 4. Add remaining non-H264 adaptive streams only on Android 5.0+ (VP9/AV1 crashes on 4.x)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && !TextUtils.isEmpty(info.bestAudioUrl)) {
            for (VideoStreamInfo.StreamCandidate c : info.adaptiveVideos) {
                if (!c.isH264) {
                    attemptQueue.add(new PlaybackAttempt(c.label, c.url, info.bestAudioUrl, false));
                }
            }
        }

        if (attemptQueue.isEmpty()) {
            layoutLoading.setVisibility(View.GONE);
            Toast.makeText(this, "No playable streams found for this video.", Toast.LENGTH_LONG).show();
            return;
        }

        playAttempt(0);
    }

    private VideoStreamInfo.StreamCandidate findBestAdaptive(
            List<VideoStreamInfo.StreamCandidate> list, int targetHeight, boolean preferH264) {
        VideoStreamInfo.StreamCandidate best = null;
        int bestScore = Integer.MIN_VALUE;
        for (VideoStreamInfo.StreamCandidate c : list) {
            int score = 0;
            if (preferH264 && c.isH264) score += 10000;
            if (c.height == targetHeight) score += 5000;
            else if (c.height < targetHeight) score += c.height;
            else score -= (c.height - targetHeight);

            // Prefer normal default frame rate (<= 30fps) for smooth Android 4.x playback
            if (c.fps <= 35) score += 1000;

            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    private void playAttempt(int idx) {
        if (idx >= attemptQueue.size()) {
            layoutLoading.setVisibility(View.GONE);
            Toast.makeText(this, "All stream fallbacks failed. Try another video.", Toast.LENGTH_LONG).show();
            return;
        }
        attemptIndex = idx;
        PlaybackAttempt attempt = attemptQueue.get(idx);
        traceStep("4. playAttempt " + attempt.label + " hasAudio=" + (attempt.audioUrl != null));
        tvStatus.setText("Playing (" + attempt.label + ")...");
        layoutLoading.setVisibility(View.VISIBLE);

        MediaSource source;
        if (attempt.isHls) {
            source = new HlsMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(attempt.videoUrl)));
        } else if (!TextUtils.isEmpty(attempt.audioUrl)) {
            MediaSource videoSrc = new ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(attempt.videoUrl)));
            MediaSource audioSrc = new ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(attempt.audioUrl)));
            source = new MergingMediaSource(videoSrc, audioSrc);
        } else {
            source = new ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(attempt.videoUrl)));
        }

        try {
            player.setMediaSource(source);
            player.prepare();
            if (resumePositionMs > 0) {
                player.seekTo(resumePositionMs);
            }
            player.setPlayWhenReady(true);
        } catch (Throwable t) {
            layoutLoading.setVisibility(View.GONE);
            new AlertDialog.Builder(this)
                    .setTitle("Play Attempt Error")
                    .setMessage(android.util.Log.getStackTraceString(t))
                    .setPositiveButton("Back", (d, w) -> finish())
                    .show();
        }
    }

    private void tryNextFallbackStream(String lastErrorMsg) {
        if (player != null && player.getCurrentPosition() > 0) {
            resumePositionMs = player.getCurrentPosition();
        }
        int next = attemptIndex + 1;
        if (next < attemptQueue.size()) {
            playAttempt(next);
        } else if (streamTier < 2 && currentVideo != null) {
            // Re-fetch streams from next YouTube client (IOS -> ANDROID_VR) on 403/playback failure
            loadVideoWithTier(currentVideo, streamTier + 1);
        } else {
            layoutLoading.setVisibility(View.GONE);
            new AlertDialog.Builder(this)
                    .setTitle("Playback Error")
                    .setMessage("Could not play video.\n\nDetails: " + (lastErrorMsg != null ? lastErrorMsg : "Unknown error"))
                    .setPositiveButton("Retry", (d, w) -> {
                        if (currentVideo != null) loadVideo(currentVideo);
                    })
                    .setNegativeButton("Back", (d, w) -> finish())
                    .show();
        }
    }

    private void showQualityDialog() {
        final String[] labels = {"480p", "720p", "1080p"};
        final String[] values = {
                PrefsManager.QUALITY_480P,
                PrefsManager.QUALITY_720P,
                PrefsManager.QUALITY_1080P
        };
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (selectedQuality != null && selectedQuality.startsWith(values[i])) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Select Video Quality")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    selectedQuality = values[which];
                    prefs.setPreferredQuality(selectedQuality);
                    updateQualityButtonText();
                    dialog.dismiss();
                    if (currentStreamInfo != null) {
                        resumePositionMs = player != null ? player.getCurrentPosition() : 0;
                        initPlayer(PrefsManager.QUALITY_480P.equals(selectedQuality));
                        buildFallbackQueueAndPlay(currentStreamInfo);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void updateQualityButtonText() {
        if (PrefsManager.QUALITY_1080P.equals(selectedQuality) || "1080p60".equals(selectedQuality)) {
            btnQuality.setText("Quality: 1080p");
        } else if (PrefsManager.QUALITY_720P.equals(selectedQuality) || "720p60".equals(selectedQuality)) {
            btnQuality.setText("Quality: 720p");
        } else {
            btnQuality.setText("Quality: 480p");
        }
    }

    private void seekRelative(long deltaMs) {
        if (player == null) return;
        long pos = Math.max(0, player.getCurrentPosition() + deltaMs);
        long dur = player.getDuration();
        if (dur > 0) pos = Math.min(pos, dur);
        player.seekTo(pos);
        resetAutoHide();
    }

    private void togglePlayPause() {
        if (player == null) return;
        player.setPlayWhenReady(!player.getPlayWhenReady());
        updatePlayPauseButton();
        resetAutoHide();
    }

    private void updatePlayPauseButton() {
        if (player != null && player.getPlayWhenReady()) {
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
            return; // Keep visible while user browses More Videos
        }
        layoutControls.setVisibility(View.GONE);
    }

    private void resetAutoHide() {
        handler.removeCallbacks(hideOverlayRunnable);
        handler.postDelayed(hideOverlayRunnable, 5000);
    }

    private void updateProgressUi() {
        if (player == null || userSeeking) return;
        long pos = Math.max(0, player.getCurrentPosition());
        long dur = Math.max(0, player.getDuration());
        tvCurrentTime.setText(formatTime(pos));
        tvTotalTime.setText(formatTime(dur));
        if (dur > 0) {
            seekBar.setProgress((int) ((pos * 1000L) / dur));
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
                markCleanExit();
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
        if (player != null) {
            player.setPlayWhenReady(false);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
