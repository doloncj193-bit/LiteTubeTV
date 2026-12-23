package com.litetube.tv.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds resolved playback streams and related videos for a single YouTube video.
 */
public class VideoStreamInfo {

    public static class StreamCandidate {
        public final String label;   // e.g. "1080p60", "720p60", "480p", "720p", "360p"
        public final int height;     // e.g. 1080, 720, 480, 360
        public final int fps;        // e.g. 60 or 30
        public final boolean isH264; // true if avc1/mp4 (best hardware support on Android 4.2)
        public final boolean isMuxed;// true if includes both audio and video
        public final String url;

        public StreamCandidate(String label, int height, int fps, boolean isH264, boolean isMuxed, String url) {
            this.label = label;
            this.height = height;
            this.fps = fps;
            this.isH264 = isH264;
            this.isMuxed = isMuxed;
            this.url = url;
        }
    }

    public String videoId;
    public String title;
    public String author;
    public String userAgent;
    public String hlsUrl;
    public String bestAudioUrl;
    public boolean playableInEmbed = true;
    public final List<String> audioUrls = new ArrayList<>();
    public final List<StreamCandidate> adaptiveVideos = new ArrayList<>();
    public final List<StreamCandidate> progressiveStreams = new ArrayList<>();
    public final List<VideoItem> relatedVideos = new ArrayList<>();
}
