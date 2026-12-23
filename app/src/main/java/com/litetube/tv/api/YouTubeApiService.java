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
 * YouTube client powered primarily by direct YouTube Innertube APIs (no 3rd-party server required),
 * with optional custom Invidious/Piped server fallback.
 */
public class YouTubeApiService {

    private static final String YT_SEARCH_URL = "https://www.youtube.com/youtubei/v1/search";
    private static final String YT_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player";
    private static final String YT_NEXT_URL = "https://www.youtube.com/youtubei/v1/next";

    private static final String ANDROID_UA =
            "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip";
    private static final String IOS_UA =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
    private static final String ANDROID_VR_UA =
            "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";

    private static final List<String> FALLBACK_INVIDIOUS = Arrays.asList(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://yewtu.be"
    );

    private final PrefsManager prefs;

    public YouTubeApiService(Context context) {
        this.prefs = new PrefsManager(context.getApplicationContext());
    }

    public List<VideoItem> fetchHomeVideos() throws Exception {
        List<String> queries = new ArrayList<>(CategoryData.getHomeRandomQueries());
        Collections.shuffle(queries, new Random(System.currentTimeMillis()));

        List<VideoItem> combined = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        int picked = 0;
        Exception lastErr = null;
        for (String q : queries) {
            if (picked >= 3) break;
            try {
                List<VideoItem> results = searchVideos(q);
                for (VideoItem item : results) {
                    if (seenIds.add(item.id)) {
                        combined.add(item);
                    }
                }
                if (!results.isEmpty()) {
                    picked++;
                }
            } catch (Exception e) {
                lastErr = e;
            }
        }

        if (combined.isEmpty()) {
            throw lastErr != null ? lastErr : new Exception("Unable to load Home videos.");
        }
        Collections.shuffle(combined, new Random(System.currentTimeMillis()));
        return combined;
    }

    public List<VideoItem> searchVideos(String query) throws Exception {
        // 1. If user configured a custom server, try it first
        String custom = prefs.getCustomInstanceUrl();
        if (!TextUtils.isEmpty(custom)) {
            try {
                List<VideoItem> customRes = searchViaInvidious(custom, query);
                if (!customRes.isEmpty()) return customRes;
            } catch (Exception ignored) {
            }
        }

        // 2. Primary: Direct YouTube Innertube Search API
        try {
            JSONObject client = new JSONObject()
                    .put("clientName", "WEB")
                    .put("clientVersion", "2.20241126.01.00")
                    .put("hl", "en")
                    .put("gl", "BD");
            JSONObject context = new JSONObject().put("client", client);
            JSONObject body = new JSONObject()
                    .put("context", context)
                    .put("query", query);

            String resp = NetworkClient.postJson(YT_SEARCH_URL, body.toString(), NetworkClient.USER_AGENT);
            List<VideoItem> items = parseYoutubeSearch(new JSONObject(resp));
            if (!items.isEmpty()) {
                return items;
            }
        } catch (Exception directErr) {
            // Fall through to Invidious fallback
            for (String inv : FALLBACK_INVIDIOUS) {
                try {
                    List<VideoItem> res = searchViaInvidious(inv, query);
                    if (!res.isEmpty()) return res;
                } catch (Exception ignored) {
                }
            }
            throw directErr;
        }

        return new ArrayList<>();
    }

    public VideoStreamInfo fetchVideoStreams(String videoId) throws Exception {
        return fetchVideoStreams(videoId, 0);
    }

    public VideoStreamInfo fetchVideoStreams(String videoId, int startTier) throws Exception {
        Exception lastErr = null;

        // 1. Primary: Direct YouTube Innertube ANDROID 20.10.38
        if (startTier <= 0) {
            try {
                VideoStreamInfo info = fetchPlayerViaInnertube(videoId, "ANDROID", "20.10.38", ANDROID_UA);
                if (hasPlayableStreams(info)) {
                    info.userAgent = ANDROID_UA;
                    attachRelatedVideos(videoId, info);
                    return info;
                }
            } catch (Exception e) {
                lastErr = e;
            }
        }

        // 2. Fallback: Direct YouTube Innertube IOS 20.10.4
        if (startTier <= 1) {
            try {
                VideoStreamInfo info = fetchPlayerViaInnertube(videoId, "IOS", "20.10.4", IOS_UA);
                if (hasPlayableStreams(info)) {
                    info.userAgent = IOS_UA;
                    attachRelatedVideos(videoId, info);
                    return info;
                }
            } catch (Exception e) {
                lastErr = e;
            }
        }

        // 3. Fallback: Direct YouTube Innertube ANDROID_VR 1.61.48
        if (startTier <= 2) {
            try {
                VideoStreamInfo info = fetchPlayerViaInnertube(videoId, "ANDROID_VR", "1.61.48", ANDROID_VR_UA);
                if (hasPlayableStreams(info)) {
                    info.userAgent = ANDROID_VR_UA;
                    attachRelatedVideos(videoId, info);
                    return info;
                }
            } catch (Exception e) {
                lastErr = e;
            }
        }

        // 3. Fallback: Custom server or public Invidious
        String custom = prefs.getCustomInstanceUrl();
        if (!TextUtils.isEmpty(custom)) {
            try {
                VideoStreamInfo info = fetchStreamsViaInvidious(custom, videoId);
                if (hasPlayableStreams(info)) return info;
            } catch (Exception e) {
                lastErr = e;
            }
        }
        for (String inv : FALLBACK_INVIDIOUS) {
            try {
                VideoStreamInfo info = fetchStreamsViaInvidious(inv, videoId);
                if (hasPlayableStreams(info)) return info;
            } catch (Exception e) {
                lastErr = e;
            }
        }

        throw lastErr != null ? lastErr : new Exception("Could not load video streams.");
    }

    private boolean hasPlayableStreams(VideoStreamInfo info) {
        return info != null && (!info.progressiveStreams.isEmpty()
                || (!info.adaptiveVideos.isEmpty() && !TextUtils.isEmpty(info.bestAudioUrl))
                || !TextUtils.isEmpty(info.hlsUrl));
    }

    private VideoStreamInfo fetchPlayerViaInnertube(
            String videoId, String clientName, String clientVersion, String ua) throws Exception {
        JSONObject client = new JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", clientVersion)
                .put("hl", "en")
                .put("gl", "BD");
        if ("ANDROID_VR".equals(clientName)) {
            client.put("deviceMake", "Oculus")
                    .put("deviceModel", "Quest 3")
                    .put("androidSdkVersion", 32);
        } else if ("ANDROID".equals(clientName)) {
            client.put("androidSdkVersion", 35);
        } else if ("IOS".equals(clientName)) {
            client.put("deviceMake", "Apple")
                    .put("deviceModel", "iPhone16,2")
                    .put("osName", "iPhone")
                    .put("osVersion", "18.3.2.22D82");
        }
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("videoId", videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true);

        String resp = NetworkClient.postJson(YT_PLAYER_URL, body.toString(), ua);
        JSONObject json = new JSONObject(resp);
        return parseInnertubePlayer(videoId, json);
    }

    private VideoStreamInfo parseInnertubePlayer(String videoId, JSONObject json) {
        VideoStreamInfo info = new VideoStreamInfo();
        info.videoId = videoId;

        JSONObject details = json.optJSONObject("videoDetails");
        if (details != null) {
            info.title = details.optString("title", "");
            info.author = details.optString("author", "");
        }

        JSONObject playability = json.optJSONObject("playabilityStatus");
        if (playability != null) {
            info.playableInEmbed = playability.optBoolean("playableInEmbed", true);
        }

        JSONObject streamingData = json.optJSONObject("streamingData");
        if (streamingData == null) return info;

        info.hlsUrl = streamingData.optString("hlsManifestUrl", "");

        JSONArray formats = streamingData.optJSONArray("formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                if (TextUtils.isEmpty(url)) continue;
                int height = f.optInt("height", 360);
                int fps = f.optInt("fps", 30);
                String label = f.optString("qualityLabel", height + "p");
                String mime = f.optString("mimeType", "");
                boolean isH264 = mime.contains("avc1") || mime.contains("mp4");
                info.progressiveStreams.add(new VideoStreamInfo.StreamCandidate(
                        label, height, fps, isH264, true, url));
            }
        }

        JSONArray adaptive = streamingData.optJSONArray("adaptiveFormats");
        int bestAudioScore = -1;
        List<String> otherAudios = new ArrayList<>();
        if (adaptive != null) {
            for (int i = 0; i < adaptive.length(); i++) {
                JSONObject f = adaptive.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                String mime = f.optString("mimeType", "");
                if (TextUtils.isEmpty(url) || TextUtils.isEmpty(mime)) continue;

                if (mime.startsWith("audio/")) {
                    int itag = f.optInt("itag", 0);
                    boolean isAac = mime.contains("mp4a") || mime.contains("mp4");
                    int bitrate = f.optInt("bitrate", 0);
                    // itag=140 (128kbps AAC-LC) is most reliable against HTTP 403
                    int score = (itag == 140 ? 10_000_000 : 0) + (isAac ? 1_000_000 : 0) + bitrate;
                    if (itag == 140) {
                        info.audioUrls.add(0, url);
                    } else if (isAac) {
                        otherAudios.add(url);
                    }
                    if (score > bestAudioScore) {
                        bestAudioScore = score;
                        info.bestAudioUrl = url;
                    }
                } else if (mime.startsWith("video/")) {
                    int height = f.optInt("height", 0);
                    if (height <= 0) continue;
                    int fps = f.optInt("fps", 30);
                    String label = f.optString("qualityLabel", height + (fps >= 50 ? "p60" : "p"));
                    boolean isH264 = mime.contains("avc1");
                    info.adaptiveVideos.add(new VideoStreamInfo.StreamCandidate(
                            label, height, fps, isH264, false, url));
                }
            }
        }
        info.audioUrls.addAll(otherAudios);
        if (info.bestAudioUrl == null && !info.audioUrls.isEmpty()) {
            info.bestAudioUrl = info.audioUrls.get(0);
        }
        return info;
    }

    private void attachRelatedVideos(String videoId, VideoStreamInfo info) {
        try {
            JSONObject client = new JSONObject()
                    .put("clientName", "WEB")
                    .put("clientVersion", "2.20241126.01.00")
                    .put("hl", "en")
                    .put("gl", "BD");
            JSONObject body = new JSONObject()
                    .put("context", new JSONObject().put("client", client))
                    .put("videoId", videoId);

            String resp = NetworkClient.postJson(YT_NEXT_URL, body.toString(), NetworkClient.USER_AGENT);
            JSONObject json = new JSONObject(resp);
            collectVideoRenderers(json, info.relatedVideos, 20);
        } catch (Exception ignored) {
        }
    }

    private List<VideoItem> parseYoutubeSearch(JSONObject json) {
        List<VideoItem> list = new ArrayList<>();
        collectVideoRenderers(json, list, 30);
        return list;
    }

    private void collectVideoRenderers(Object node, List<VideoItem> out, int limit) {
        if (node == null || out.size() >= limit) return;
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has("videoRenderer")) {
                VideoItem item = parseRenderer(obj.optJSONObject("videoRenderer"));
                if (item != null) out.add(item);
                return;
            }
            if (obj.has("compactVideoRenderer")) {
                VideoItem item = parseRenderer(obj.optJSONObject("compactVideoRenderer"));
                if (item != null) out.add(item);
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length() && out.size() < limit; i++) {
                    String key = names.optString(i);
                    collectVideoRenderers(obj.opt(key), out, limit);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length() && out.size() < limit; i++) {
                collectVideoRenderers(arr.opt(i), out, limit);
            }
        }
    }

    private VideoItem parseRenderer(JSONObject r) {
        if (r == null) return null;
        String id = r.optString("videoId", "");
        if (TextUtils.isEmpty(id)) return null;

        String title = extractText(r.optJSONObject("title"));
        if (TextUtils.isEmpty(title)) title = "Untitled";

        String author = extractText(r.optJSONObject("ownerText"));
        if (TextUtils.isEmpty(author)) author = extractText(r.optJSONObject("shortBylineText"));
        if (TextUtils.isEmpty(author)) author = extractText(r.optJSONObject("longBylineText"));

        String lengthStr = extractText(r.optJSONObject("lengthText"));
        long durationSec = parseDurationString(lengthStr);

        String views = extractText(r.optJSONObject("shortViewCountText"));
        if (TextUtils.isEmpty(views)) views = extractText(r.optJSONObject("viewCountText"));

        String published = extractText(r.optJSONObject("publishedTimeText"));
        String thumb = "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg";

        return new VideoItem(id, title, author, thumb, durationSec, views, published);
    }

    private String extractText(JSONObject obj) {
        if (obj == null) return "";
        if (obj.has("simpleText")) {
            return obj.optString("simpleText", "");
        }
        JSONArray runs = obj.optJSONArray("runs");
        if (runs != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.length(); i++) {
                JSONObject run = runs.optJSONObject(i);
                if (run != null) {
                    sb.append(run.optString("text", ""));
                }
            }
            return sb.toString();
        }
        return "";
    }

    private long parseDurationString(String text) {
        if (TextUtils.isEmpty(text)) return 0;
        String[] parts = text.trim().split(":");
        try {
            long total = 0;
            for (String p : parts) {
                total = total * 60 + Long.parseLong(p.trim());
            }
            return total;
        } catch (Exception e) {
            return 0;
        }
    }

    // --- Optional Invidious fallback ---

    private List<VideoItem> searchViaInvidious(String baseUrl, String query) throws Exception {
        String clean = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String url = clean + "/api/v1/search?q=" + URLEncoder.encode(query, "UTF-8") + "&type=video";
        String body = NetworkClient.getString(url);
        JSONArray arr = new JSONArray(body);
        List<VideoItem> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("videoId", "");
            if (TextUtils.isEmpty(id)) continue;
            list.add(new VideoItem(
                    id,
                    o.optString("title", "Untitled"),
                    o.optString("author", ""),
                    "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg",
                    o.optLong("lengthSeconds", 0),
                    o.optString("viewCountText", ""),
                    o.optString("publishedText", "")
            ));
        }
        return list;
    }

    private VideoStreamInfo fetchStreamsViaInvidious(String baseUrl, String videoId) throws Exception {
        String clean = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String body = NetworkClient.getString(clean + "/api/v1/videos/" + videoId);
        JSONObject json = new JSONObject(body);
        VideoStreamInfo info = new VideoStreamInfo();
        info.videoId = videoId;
        info.title = json.optString("title", "");
        info.author = json.optString("author", "");
        info.hlsUrl = json.optString("hlsUrl", "");

        JSONArray formatStreams = json.optJSONArray("formatStreams");
        if (formatStreams != null) {
            for (int i = 0; i < formatStreams.length(); i++) {
                JSONObject f = formatStreams.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                if (!TextUtils.isEmpty(url)) {
                    String q = f.optString("qualityLabel", "360p");
                    info.progressiveStreams.add(new VideoStreamInfo.StreamCandidate(
                            q, 360, 30, true, true, url));
                }
            }
        }
        return info;
    }
}
