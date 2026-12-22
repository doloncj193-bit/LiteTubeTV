package com.litetube.tv.api;

import android.content.Context;
import android.text.TextUtils;
import com.litetube.tv.model.CategoryData;
import com.litetube.tv.model.VideoItem;
import com.litetube.tv.model.VideoStreamInfo;
import com.litetube.tv.network.NetworkClient;
import com.litetube.tv.util.PrefsManager;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Dual-backend YouTube client (Invidious + Piped) with automatic instance rotation
 * and fallback stream extraction for Android 4.2 TVs.
 */
public class YouTubeApiService {

    private static final List<String> INVIDIOUS_INSTANCES = Arrays.asList(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://yewtu.be",
            "https://invidious.perennialte.ch",
            "https://iv.datura.network"
    );

    private static final List<String> PIPED_INSTANCES = Arrays.asList(
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de",
            "https://pipedapi.drgns.space",
            "https://api.piped.private.coffee"
    );

    private final PrefsManager prefs;
    private String lastWorkingInstance = null;
    private boolean lastWorkingIsPiped = false;

    public YouTubeApiService(Context context) {
        this.prefs = new PrefsManager(context.getApplicationContext());
    }

    private static class Endpoint {
        final String baseUrl;
        final boolean isPiped;

        Endpoint(String baseUrl, boolean isPiped) {
            this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            this.isPiped = isPiped;
        }
    }

    private List<Endpoint> getOrderedEndpoints() {
        List<Endpoint> endpoints = new ArrayList<>();
        String custom = prefs.getCustomInstanceUrl();
        if (!TextUtils.isEmpty(custom)) {
            boolean looksPiped = custom.contains("piped");
            endpoints.add(new Endpoint(custom, looksPiped));
            endpoints.add(new Endpoint(custom, !looksPiped));
        }
        if (lastWorkingInstance != null) {
            endpoints.add(new Endpoint(lastWorkingInstance, lastWorkingIsPiped));
        }
        for (String inv : INVIDIOUS_INSTANCES) {
            if (!inv.equals(lastWorkingInstance)) {
                endpoints.add(new Endpoint(inv, false));
            }
        }
        for (String piped : PIPED_INSTANCES) {
            if (!piped.equals(lastWorkingInstance)) {
                endpoints.add(new Endpoint(piped, true));
            }
        }
        return endpoints;
    }

    public List<VideoItem> fetchHomeVideos() throws Exception {
        List<String> queries = new ArrayList<>(CategoryData.getHomeRandomQueries());
        Collections.shuffle(queries, new Random(System.currentTimeMillis()));

        List<VideoItem> combined = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        // Try trending first
        try {
            List<VideoItem> trending = fetchTrending();
            for (VideoItem item : trending) {
                if (seenIds.add(item.id)) {
                    combined.add(item);
                }
            }
        } catch (Exception ignored) {
        }

        // Mix 2 random queries for a varied YouTube-like Home feed
        int picked = 0;
        for (String q : queries) {
            if (picked >= 2) break;
            try {
                List<VideoItem> results = searchVideos(q);
                for (VideoItem item : results) {
                    if (seenIds.add(item.id)) {
                        combined.add(item);
                    }
                }
                picked++;
            } catch (Exception ignored) {
            }
        }

        if (combined.isEmpty()) {
            throw new Exception("Unable to load Home videos. Please check internet connection.");
        }
        Collections.shuffle(combined, new Random(System.currentTimeMillis()));
        return combined;
    }

    public List<VideoItem> fetchTrending() throws Exception {
        Exception lastError = null;
        for (Endpoint ep : getOrderedEndpoints()) {
            try {
                String url = ep.isPiped
                        ? ep.baseUrl + "/trending?region=BD"
                        : ep.baseUrl + "/api/v1/trending?region=BD";
                String body = NetworkClient.getString(url);
                List<VideoItem> items = ep.isPiped
                        ? parsePipedList(new JSONArray(body))
                        : parseInvidiousList(new JSONArray(body));
                if (!items.isEmpty()) {
                    lastWorkingInstance = ep.baseUrl;
                    lastWorkingIsPiped = ep.isPiped;
                    return items;
                }
            } catch (Exception e) {
                lastError = e;
            }
        }
        throw lastError != null ? lastError : new Exception("No trending videos available");
    }

    public List<VideoItem> searchVideos(String query) throws Exception {
        String encoded = URLEncoder.encode(query, "UTF-8");
        Exception lastError = null;
        for (Endpoint ep : getOrderedEndpoints()) {
            try {
                String url = ep.isPiped
                        ? ep.baseUrl + "/search?q=" + encoded + "&filter=videos"
                        : ep.baseUrl + "/api/v1/search?q=" + encoded + "&type=video";
                String body = NetworkClient.getString(url);
                List<VideoItem> items;
                if (ep.isPiped) {
                    JSONObject obj = new JSONObject(body);
                    items = parsePipedList(obj.optJSONArray("items"));
                } else {
                    items = parseInvidiousList(new JSONArray(body));
                }
                if (!items.isEmpty()) {
                    lastWorkingInstance = ep.baseUrl;
                    lastWorkingIsPiped = ep.isPiped;
                    return items;
                }
            } catch (Exception e) {
                lastError = e;
            }
        }
        throw lastError != null ? lastError : new Exception("No search results found");
    }

    public VideoStreamInfo fetchVideoStreams(String videoId) throws Exception {
        Exception lastError = null;
        for (Endpoint ep : getOrderedEndpoints()) {
            try {
                String url = ep.isPiped
                        ? ep.baseUrl + "/streams/" + videoId
                        : ep.baseUrl + "/api/v1/videos/" + videoId;
                String body = NetworkClient.getString(url);
                JSONObject json = new JSONObject(body);
                VideoStreamInfo info = ep.isPiped
                        ? parsePipedStreams(videoId, json)
                        : parseInvidiousStreams(videoId, json);
                boolean hasPlayable = !info.progressiveStreams.isEmpty()
                        || (!info.adaptiveVideos.isEmpty() && !TextUtils.isEmpty(info.bestAudioUrl))
                        || !TextUtils.isEmpty(info.hlsUrl);
                if (hasPlayable) {
                    lastWorkingInstance = ep.baseUrl;
                    lastWorkingIsPiped = ep.isPiped;
                    return info;
                }
            } catch (Exception e) {
                lastError = e;
            }
        }
        throw lastError != null ? lastError : new Exception("Could not load playable video streams");
    }

    private List<VideoItem> parseInvidiousList(JSONArray arr) {
        List<VideoItem> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String type = o.optString("type", "video");
            if (!"video".equals(type) && !TextUtils.isEmpty(type)) continue;
            String id = o.optString("videoId", "");
            if (TextUtils.isEmpty(id)) continue;

            String title = o.optString("title", "Untitled");
            String author = o.optString("author", "");
            long duration = o.optLong("lengthSeconds", 0);
            String views = o.optString("viewCountText", "");
            if (TextUtils.isEmpty(views) && o.has("viewCount")) {
                views = formatViews(o.optLong("viewCount", 0));
            }
            String published = o.optString("publishedText", "");
            String thumb = extractBestThumbnail(o.optJSONArray("videoThumbnails"), id);

            list.add(new VideoItem(id, title, author, thumb, duration, views, published));
        }
        return list;
    }

    private List<VideoItem> parsePipedList(JSONArray arr) {
        List<VideoItem> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String rawUrl = o.optString("url", "");
            String id = extractIdFromPipedUrl(rawUrl);
            if (TextUtils.isEmpty(id)) continue;

            String title = o.optString("title", "Untitled");
            String author = o.optString("uploaderName", "");
            long duration = o.optLong("duration", 0);
            long viewCount = o.optLong("views", -1);
            String views = viewCount >= 0 ? formatViews(viewCount) : "";
            String published = o.optString("uploadedDate", "");
            String thumb = o.optString("thumbnail", "");
            if (TextUtils.isEmpty(thumb)) {
                thumb = "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg";
            }
            list.add(new VideoItem(id, title, author, thumb, duration, views, published));
        }
        return list;
    }

    private VideoStreamInfo parseInvidiousStreams(String videoId, JSONObject json) {
        VideoStreamInfo info = new VideoStreamInfo();
        info.videoId = videoId;
        info.title = json.optString("title", "");
        info.author = json.optString("author", "");
        info.hlsUrl = json.optString("hlsUrl", "");

        // Muxed progressive MP4 streams (most reliable fallback on Android 4.2)
        JSONArray formatStreams = json.optJSONArray("formatStreams");
        if (formatStreams != null) {
            for (int i = 0; i < formatStreams.length(); i++) {
                JSONObject f = formatStreams.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                if (TextUtils.isEmpty(url)) continue;
                String qualityLabel = f.optString("qualityLabel", "360p");
                int height = parseHeight(qualityLabel);
                int fps = f.optInt("fps", 30);
                String type = f.optString("type", "");
                boolean isH264 = type.contains("mp4") || type.contains("avc1") || TextUtils.isEmpty(type);
                info.progressiveStreams.add(new VideoStreamInfo.StreamCandidate(
                        qualityLabel, height, fps, isH264, true, url));
            }
        }

        // Adaptive video & audio streams (for 480p, 720p60fps, 1080p60fps)
        JSONArray adaptive = json.optJSONArray("adaptiveFormats");
        int bestAudioBitrate = -1;
        if (adaptive != null) {
            for (int i = 0; i < adaptive.length(); i++) {
                JSONObject f = adaptive.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                String type = f.optString("type", "");
                if (TextUtils.isEmpty(url) || TextUtils.isEmpty(type)) continue;

                if (type.startsWith("audio/")) {
                    boolean isAac = type.contains("mp4") || type.contains("mp4a");
                    int bitrate = f.optInt("bitrate", 0);
                    // Prefer AAC/M4A for Android 4.2 compatibility
                    int score = (isAac ? 1_000_000 : 0) + bitrate;
                    if (score > bestAudioBitrate) {
                        bestAudioBitrate = score;
                        info.bestAudioUrl = url;
                    }
                } else if (type.startsWith("video/")) {
                    String qualityLabel = f.optString("qualityLabel", "");
                    if (TextUtils.isEmpty(qualityLabel)) continue;
                    int height = parseHeight(qualityLabel);
                    int fps = f.optInt("fps", qualityLabel.contains("60") ? 60 : 30);
                    boolean isH264 = type.contains("avc1") || type.contains("mp4");
                    info.adaptiveVideos.add(new VideoStreamInfo.StreamCandidate(
                            qualityLabel, height, fps, isH264, false, url));
                }
            }
        }

        JSONArray related = json.optJSONArray("recommendedVideos");
        info.relatedVideos.addAll(parseInvidiousList(related));
        return info;
    }

    private VideoStreamInfo parsePipedStreams(String videoId, JSONObject json) {
        VideoStreamInfo info = new VideoStreamInfo();
        info.videoId = videoId;
        info.title = json.optString("title", "");
        info.author = json.optString("uploader", "");
        info.hlsUrl = json.optString("hls", "");

        JSONArray audioStreams = json.optJSONArray("audioStreams");
        int bestAudioScore = -1;
        if (audioStreams != null) {
            for (int i = 0; i < audioStreams.length(); i++) {
                JSONObject a = audioStreams.optJSONObject(i);
                if (a == null) continue;
                String url = a.optString("url", "");
                if (TextUtils.isEmpty(url)) continue;
                String mime = a.optString("mimeType", "");
                boolean isAac = mime.contains("mp4") || mime.contains("m4a");
                int bitrate = a.optInt("bitrate", 0);
                int score = (isAac ? 1_000_000 : 0) + bitrate;
                if (score > bestAudioScore) {
                    bestAudioScore = score;
                    info.bestAudioUrl = url;
                }
            }
        }

        JSONArray videoStreams = json.optJSONArray("videoStreams");
        if (videoStreams != null) {
            for (int i = 0; i < videoStreams.length(); i++) {
                JSONObject v = videoStreams.optJSONObject(i);
                if (v == null) continue;
                String url = v.optString("url", "");
                if (TextUtils.isEmpty(url)) continue;
                String quality = v.optString("quality", "360p");
                int height = parseHeight(quality);
                int fps = v.optInt("fps", quality.contains("60") ? 60 : 30);
                String codec = v.optString("codec", "");
                String mime = v.optString("mimeType", "");
                boolean isH264 = codec.contains("avc1") || mime.contains("mp4");
                boolean videoOnly = v.optBoolean("videoOnly", true);

                VideoStreamInfo.StreamCandidate candidate = new VideoStreamInfo.StreamCandidate(
                        quality, height, fps, isH264, !videoOnly, url);
                if (videoOnly) {
                    info.adaptiveVideos.add(candidate);
                } else {
                    info.progressiveStreams.add(candidate);
                }
            }
        }

        info.relatedVideos.addAll(parsePipedList(json.optJSONArray("relatedStreams")));
        return info;
    }

    private String extractBestThumbnail(JSONArray thumbs, String videoId) {
        if (thumbs != null) {
            for (int i = 0; i < thumbs.length(); i++) {
                JSONObject t = thumbs.optJSONObject(i);
                if (t == null) continue;
                String q = t.optString("quality", "");
                if ("medium".equals(q) || "high".equals(q)) {
                    String u = t.optString("url", "");
                    if (!TextUtils.isEmpty(u)) {
                        return u.startsWith("//") ? "https:" + u : u;
                    }
                }
            }
            if (thumbs.length() > 0) {
                String u = thumbs.optJSONObject(0).optString("url", "");
                if (!TextUtils.isEmpty(u)) {
                    return u.startsWith("//") ? "https:" + u : u;
                }
            }
        }
        return "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
    }

    private String extractIdFromPipedUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        int idx = url.indexOf("v=");
        if (idx >= 0) {
            String sub = url.substring(idx + 2);
            int amp = sub.indexOf('&');
            return amp >= 0 ? sub.substring(0, amp) : sub;
        }
        return "";
    }

    private int parseHeight(String qualityLabel) {
        if (TextUtils.isEmpty(qualityLabel)) return 360;
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < qualityLabel.length(); i++) {
            char c = qualityLabel.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            } else if (digits.length() > 0) {
                break;
            }
        }
        try {
            return digits.length() > 0 ? Integer.parseInt(digits.toString()) : 360;
        } catch (NumberFormatException e) {
            return 360;
        }
    }

    private String formatViews(long views) {
        if (views >= 1_000_000) {
            return String.format("%.1fM views", views / 1_000_000.0);
        } else if (views >= 1_000) {
            return String.format("%.1fK views", views / 1_000.0);
        }
        return views + " views";
    }
}
