package com.litetube.tv.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Stores user preferences such as preferred quality, custom server URL, and update URL.
 */
public class PrefsManager {

    private static final String PREFS_NAME = "litetube_tv_prefs";
    private static final String KEY_QUALITY = "preferred_quality";
    private static final String KEY_CUSTOM_INSTANCE = "custom_instance_url";
    private static final String KEY_UPDATE_URL = "update_manifest_url";

    public static final String QUALITY_1080P60 = "1080p60";
    public static final String QUALITY_720P60 = "720p60";
    public static final String QUALITY_480P = "480p";

    private static final String DEFAULT_UPDATE_URL =
            "https://raw.githubusercontent.com/doloncj193-bit/LiteTubeTV/main/version.json";

    private final SharedPreferences prefs;

    public PrefsManager(Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public String getPreferredQuality() {
        return prefs.getString(KEY_QUALITY, QUALITY_720P60);
    }

    public void setPreferredQuality(String quality) {
        prefs.edit().putString(KEY_QUALITY, quality).apply();
    }

    public String getCustomInstanceUrl() {
        return prefs.getString(KEY_CUSTOM_INSTANCE, "").trim();
    }

    public void setCustomInstanceUrl(String url) {
        prefs.edit().putString(KEY_CUSTOM_INSTANCE, url == null ? "" : url.trim()).apply();
    }

    public String getUpdateManifestUrl() {
        String saved = prefs.getString(KEY_UPDATE_URL, DEFAULT_UPDATE_URL).trim();
        return saved.isEmpty() ? DEFAULT_UPDATE_URL : saved;
    }

    public void setUpdateManifestUrl(String url) {
        prefs.edit().putString(KEY_UPDATE_URL, url == null ? "" : url.trim()).apply();
    }
}
