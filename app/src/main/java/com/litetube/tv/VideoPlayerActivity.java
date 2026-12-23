package com.litetube.tv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;
import java.util.Locale;

/**
 * Pure native Android VideoView player (NO WebView in this Activity so KitKat SurfaceView never blacks out).
 * Plays HTTPS muxed MP4 streams through our in-app 127.0.0.1 TLS 1.2 LoopProxy.
 */
public class VideoPlayerActivity extends Activity {

    private VideoView videoView;
    private ProgressBar loading;
    private LinearLayout controls;
    private SeekBar seekBar;
    private TextView tvCur, tvTot, tvVol;
    private Button btnPlay, btnMute;

    private AudioManager am;
    private LoopProxy proxy;
    private YouTube.Video video;
    private boolean prepared = false;
    private boolean seeking = false;
    private boolean muted = false;
    private int savedVol = -1;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable hideRun = () -> controls.setVisibility(View.GONE);
    private final Runnable tickRun = new Runnable() {
        @Override public void run() {
            if (prepared && !seeking) {
                try {
                    int p = Math.max(0, videoView.getCurrentPosition());
                    int d = Math.max(0, videoView.getDuration());
                    tvCur.setText(fmt(p));
                    tvTot.setText(fmt(d));
                    if (d > 0) seekBar.setProgress((int) ((p * 1000L) / d));
                    btnPlay.setText(videoView.isPlaying() ? "Pause" : "Play");
                } catch (Exception ignored) {}
            }
            h.postDelayed(this, 600);
        }
    };

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        proxy = new LoopProxy();
        video = (YouTube.Video) getIntent().getSerializableExtra("video");
        final String url = getIntent().getStringExtra("url");
        final String ua = getIntent().getStringExtra("ua");

        setContentView(buildUi());
        updateVol();

        videoView.setOnPreparedListener(mp -> {
            prepared = true;
            loading.setVisibility(View.GONE);
            mp.start();
            btnPlay.setText("Pause");
            resetHide();
        });
        videoView.setOnInfoListener((mp, what, extra) -> {
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) loading.setVisibility(View.VISIBLE);
            else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) loading.setVisibility(View.GONE);
            return false;
        });
        videoView.setOnErrorListener((mp, what, extra) -> {
            switchToWeb();
            return true;
        });
        videoView.setOnClickListener(v -> toggleControls());

        new Thread(() -> {
            String playUri = url;
            try {
                playUri = proxy.startFor(url, ua);
            } catch (Exception ignored) {}
            final String fUri = playUri;
            runOnUiThread(() -> videoView.setVideoURI(Uri.parse(fUri)));
        }).start();
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setKeepScreenOn(true);

        videoView = new VideoView(this);
        root.addView(videoView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        loading = new ProgressBar(this);
        root.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setBackgroundColor(Color.parseColor("#AA000000"));
        controls.setPadding(dp(12), dp(8), dp(12), dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(btn("Back", v -> finish()));
        TextView title = new TextView(this);
        title.setText(video != null ? video.title : "");
        title.setTextColor(Color.WHITE);
        title.setTextSize(15);
        title.setSingleLine(true);
        title.setPadding(dp(10), 0, dp(10), 0);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tvVol = new TextView(this);
        tvVol.setTextColor(Color.WHITE);
        tvVol.setTextSize(12);
        top.addView(tvVol);
        controls.addView(top);

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        tvCur = new TextView(this); tvCur.setText("0:00"); tvCur.setTextColor(Color.WHITE);
        tvTot = new TextView(this); tvTot.setText("0:00"); tvTot.setTextColor(Color.WHITE);
        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) {
                if (u && prepared && videoView.getDuration() > 0) {
                    tvCur.setText(fmt((int) ((videoView.getDuration() * (long) p) / 1000L)));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; h.removeCallbacks(hideRun); }
            @Override public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                if (prepared && videoView.getDuration() > 0) {
                    videoView.seekTo((int) ((videoView.getDuration() * (long) s.getProgress()) / 1000L));
                }
                resetHide();
            }
        });
        seekRow.addView(tvCur);
        seekRow.addView(seekBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        seekRow.addView(tvTot);
        controls.addView(seekRow);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(btn("-10s", v -> seekRel(-10000)));
        btnPlay = btn("Pause", v -> togglePlay());
        row.addView(btnPlay);
        row.addView(btn("+10s", v -> seekRel(10000)));
        row.addView(btn("Vol -", v -> vol(-1)));
        row.addView(btn("Vol +", v -> vol(1)));
        btnMute = btn("Mute", v -> toggleMute());
        row.addView(btnMute);
        row.addView(btn("Web Mode", v -> switchToWeb()));
        controls.addView(row);

        root.addView(controls, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        return root;
    }

    private Button btn(String txt, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setBackgroundResource(R.drawable.btn_bg);
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setFocusable(true);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        lp.setMargins(0, 0, dp(6), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void switchToWeb() {
        Intent i = new Intent(this, WebPlayerActivity.class);
        i.putExtra("video", video);
        i.putExtra("mode", 1);
        startActivity(i);
        finish();
    }

    private void toggleControls() {
        if (controls.getVisibility() == View.VISIBLE) controls.setVisibility(View.GONE);
        else { controls.setVisibility(View.VISIBLE); resetHide(); }
    }

    private void resetHide() {
        h.removeCallbacks(hideRun);
        h.postDelayed(hideRun, 4500);
    }

    private void togglePlay() {
        if (!prepared) return;
        if (videoView.isPlaying()) videoView.pause(); else videoView.start();
        btnPlay.setText(videoView.isPlaying() ? "Pause" : "Play");
        resetHide();
    }

    private void seekRel(int ms) {
        if (!prepared) return;
        int target = Math.max(0, videoView.getCurrentPosition() + ms);
        int dur = videoView.getDuration();
        if (dur > 0) target = Math.min(target, dur);
        videoView.seekTo(target);
        resetHide();
    }

    private void vol(int dir) {
        muted = false;
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        updateVol();
        resetHide();
    }

    private void toggleMute() {
        if (!muted) {
            savedVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            muted = true;
        } else {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVol >= 0 ? savedVol : 5, 0);
            muted = false;
        }
        updateVol();
        resetHide();
    }

    private void updateVol() {
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int pct = max > 0 ? (cur * 100) / max : 0;
        tvVol.setText(muted || pct == 0 ? "Muted" : "Vol " + pct + "%");
        if (btnMute != null) btnMute.setText(muted || pct == 0 ? "Unmute" : "Mute");
    }

    private String fmt(int ms) {
        int s = ms / 1000;
        int hr = s / 3600, mn = (s % 3600) / 60, sc = s % 60;
        return hr > 0 ? String.format(Locale.US, "%d:%02d:%02d", hr, mn, sc)
                : String.format(Locale.US, "%d:%02d", mn, sc);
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
                if (controls.getVisibility() == View.VISIBLE) { controls.setVisibility(View.GONE); return true; }
                finish(); return true;
            }
            if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { togglePlay(); return true; }
            if (k == KeyEvent.KEYCODE_MEDIA_REWIND) { seekRel(-10000); return true; }
            if (k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) { seekRel(10000); return true; }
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

    @Override protected void onResume() { super.onResume(); h.post(tickRun); }
    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(tickRun);
        h.removeCallbacks(hideRun);
        try { if (videoView.isPlaying()) videoView.pause(); } catch (Exception ignored) {}
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        try { videoView.stopPlayback(); } catch (Exception ignored) {}
        proxy.stop();
    }
}
