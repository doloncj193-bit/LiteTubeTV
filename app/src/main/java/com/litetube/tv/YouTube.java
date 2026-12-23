package com.litetube.tv;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Lightweight YouTube Innertube client + categories.
 */
public final class YouTube {

    private static final String SEARCH_URL = "https://www.youtube.com/youtubei/v1/search";
    private static final String PLAYER_URL = "https://www.youtube.com/youtubei/v1/player";
    private static final String UA_ANDROID = "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip";
    private static final String UA_VR = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";

    public static class Video implements Serializable {
        public final String id;
        public final String title;
        public final String channel;
        public final String duration;
        public final String thumb;

        public Video(String id, String title, String channel, String duration) {
            this.id = id;
            this.title = title;
            this.channel = channel;
            this.duration = duration;
            this.thumb = "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg";
        }
    }

    public static class Category {
        public final String name;
        public final List<Sub> subs;
        public final boolean isHome;

        public Category(String name, boolean isHome, List<Sub> subs) {
            this.name = name;
            this.isHome = isHome;
            this.subs = subs;
        }
    }

    public static class Sub {
        public final String name;
        public final String query;
        public Sub(String name, String query) { this.name = name; this.query = query; }
    }

    public static class StreamResult {
        public String mp4Url;
        public String mp4Ua;
        public boolean playableInEmbed = true;
    }

    public static List<Category> categories() {
        return Arrays.asList(
            new Category("Home", true, Collections.<Sub>emptyList()),
            new Category("Movies", false, Arrays.asList(
                new Sub("Bangla", "Bangla full movie"),
                new Sub("Hindi", "Hindi full movie"),
                new Sub("English", "Hollywood full movie English"),
                new Sub("South", "South Indian Hindi dubbed full movie")
            )),
            new Category("Drama", false, Arrays.asList(
                new Sub("Bangla Natok", "Bangla Natok 2026"),
                new Sub("Hindi Serial", "Hindi drama episode"),
                new Sub("Korean", "Korean drama dubbed"),
                new Sub("Pakistani", "Pakistani drama episode")
            )),
            new Category("Songs", false, Arrays.asList(
                new Sub("Bangla", "Bangla song"),
                new Sub("Hindi", "Hindi song"),
                new Sub("English", "English pop song"),
                new Sub("Islamic", "Bangla Gojol Nasheed")
            )),
            new Category("Cartoons", false, Arrays.asList(
                new Sub("Tom & Jerry", "Tom and Jerry cartoon"),
                new Sub("Motu Patlu", "Motu Patlu cartoon"),
                new Sub("Doraemon", "Doraemon Bangla Hindi"),
                new Sub("Oggy", "Oggy and the Cockroaches")
            )),
            new Category("News", false, Arrays.asList(
                new Sub("Bangladesh", "Bangladesh news today"),
                new Sub("India", "India news today"),
                new Sub("World", "World news BBC Al Jazeera"),
                new Sub("Tech", "Tech news today")
            )),
            new Category("Sports", false, Arrays.asList(
                new Sub("Cricket", "Cricket highlights"),
                new Sub("Football", "Football highlights"),
                new Sub("WWE", "WWE highlights"),
                new Sub("Badminton", "Badminton highlights")
            ))
        );
    }

    public static List<Video> loadHome() throws Exception {
        List<String> qs = new ArrayList<>(Arrays.asList(
                "Bangla Natok 2026", "Cricket highlights", "Bangla song",
                "Tom and Jerry cartoon", "Bangladesh vlog", "Hindi song"));
        Collections.shuffle(qs, new Random(System.currentTimeMillis()));
        List<Video> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Exception last = null;
        int got = 0;
        for (String q : qs) {
            if (got >= 3) break;
            try {
                List<Video> list = search(q);
                for (Video v : list) {
                    if (seen.add(v.id)) out.add(v);
                }
                if (!list.isEmpty()) got++;
            } catch (Exception e) {
                last = e;
            }
        }
        if (out.isEmpty() && last != null) throw last;
        Collections.shuffle(out, new Random(System.currentTimeMillis()));
        return out;
    }

    public static List<Video> search(String query) throws Exception {
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", new JSONObject()
                        .put("clientName", "WEB")
                        .put("clientVersion", "2.20241126.01.00")
                        .put("hl", "en")
                        .put("gl", "BD")))
                .put("query", query);
        String resp = Net.postJson(SEARCH_URL, body.toString(), Net.UA_DESKTOP);
        List<Video> out = new ArrayList<>();
        collect(new JSONObject(resp), out, 27);
        return out;
    }

    public static StreamResult resolve(String videoId) {
        StreamResult sr = new StreamResult();
        String[][] clients = {
                {"ANDROID", "20.10.38", UA_ANDROID},
                {"ANDROID_VR", "1.61.48", UA_VR}
        };
        for (String[] cl : clients) {
            try {
                JSONObject client = new JSONObject()
                        .put("clientName", cl[0])
                        .put("clientVersion", cl[1])
                        .put("hl", "en")
                        .put("gl", "BD");
                if ("ANDROID".equals(cl[0])) {
                    client.put("androidSdkVersion", 35);
                } else {
                    client.put("deviceMake", "Oculus")
                            .put("deviceModel", "Quest 3")
                            .put("androidSdkVersion", 32);
                }
                JSONObject body = new JSONObject()
                        .put("context", new JSONObject().put("client", client))
                        .put("videoId", videoId)
                        .put("contentCheckOk", true)
                        .put("racyCheckOk", true);
                JSONObject json = new JSONObject(Net.postJson(PLAYER_URL, body.toString(), cl[2]));
                JSONObject ps = json.optJSONObject("playabilityStatus");
                if (ps != null && ps.has("playableInEmbed")) {
                    sr.playableInEmbed = ps.optBoolean("playableInEmbed", true);
                }
                JSONObject sd = json.optJSONObject("streamingData");
                if (sd == null) continue;
                JSONArray fmts = sd.optJSONArray("formats");
                if (fmts != null) {
                    for (int i = 0; i < fmts.length(); i++) {
                        JSONObject f = fmts.optJSONObject(i);
                        if (f == null) continue;
                        String url = f.optString("url", "");
                        if (url.isEmpty()) continue;
                        if (probePast5Mb(url, cl[2])) {
                            sr.mp4Url = url;
                            sr.mp4Ua = cl[2];
                            return sr;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return sr;
    }

    private static boolean probePast5Mb(String url, String ua) {
        Response r = null;
        try {
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", ua)
                    .header("Range", "bytes=5242880-5243903")
                    .build();
            r = Net.client().newCall(req).execute();
            int code = r.code();
            return code == 206 || code == 200 || code == 416;
        } catch (Exception e) {
            return false;
        } finally {
            if (r != null) r.close();
        }
    }

    private static void collect(Object node, List<Video> out, int limit) {
        if (node == null || out.size() >= limit) return;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (o.has("videoRenderer")) {
                Video v = parse(o.optJSONObject("videoRenderer"));
                if (v != null) out.add(v);
                return;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length() && out.size() < limit; i++) {
                    collect(o.opt(names.optString(i)), out, limit);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length() && out.size() < limit; i++) {
                collect(arr.opt(i), out, limit);
            }
        }
    }

    private static Video parse(JSONObject r) {
        if (r == null) return null;
        String id = r.optString("videoId", "");
        if (id.isEmpty()) return null;
        String title = text(r.optJSONObject("title"));
        String ch = text(r.optJSONObject("ownerText"));
        if (ch.isEmpty()) ch = text(r.optJSONObject("shortBylineText"));
        String dur = text(r.optJSONObject("lengthText"));
        return new Video(id, title.isEmpty() ? "Untitled" : title, ch, dur);
    }

    private static String text(JSONObject o) {
        if (o == null) return "";
        if (o.has("simpleText")) return o.optString("simpleText", "");
        JSONArray runs = o.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text", ""));
        }
        return sb.toString();
    }
}
