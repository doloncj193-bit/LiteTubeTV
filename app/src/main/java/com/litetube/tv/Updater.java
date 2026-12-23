package com.litetube.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONObject;

/**
 * Keeps exact same SharedPreferences name and key as v1/v2 so saved TV OTA URL survives in-place update.
 */
public final class Updater {

    private static final String PREFS = "litetube_tv_prefs";
    private static final String KEY_URL = "update_manifest_url";
    private static final String DEFAULT_URL =
            "https://raw.githubusercontent.com/doloncj193-bit/LiteTubeTV/main/version.json";
    private static final String MIRROR_URL =
            "https://cdn.jsdelivr.net/gh/doloncj193-bit/LiteTubeTV@main/version.json";

    private Updater() {}

    public static String getUrl(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String u = sp.getString(KEY_URL, DEFAULT_URL).trim();
        return u.isEmpty() ? DEFAULT_URL : u;
    }

    public static void setUrl(Context ctx, String url) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_URL, url == null ? "" : url.trim()).apply();
    }

    public static void check(final Activity act) {
        final String bust = "?t=" + System.currentTimeMillis();
        final String primary = getUrl(act) + bust;
        final String mirror = MIRROR_URL + bust;
        final Handler ui = new Handler(Looper.getMainLooper());
        final ProgressDialog pd = ProgressDialog.show(act, null, "Checking updates...", true, true);

        new Thread(() -> {
            try {
                String body;
                try {
                    body = Net.get(primary);
                } catch (Exception e) {
                    body = Net.get(mirror);
                }
                JSONObject j = new JSONObject(body);
                final int rCode = j.optInt("versionCode", 1);
                final String rName = j.optString("versionName", "?");
                final String apkUrl = j.optString("apkUrl", "");
                final String notes = j.optString("notes", "");
                final PackageInfo pi = act.getPackageManager().getPackageInfo(act.getPackageName(), 0);

                ui.post(() -> {
                    if (pd.isShowing()) pd.dismiss();
                    if (rCode > pi.versionCode && !apkUrl.isEmpty()) {
                        new AlertDialog.Builder(act)
                                .setTitle("Update v" + rName)
                                .setMessage(notes + "\n\nInstall now?")
                                .setPositiveButton("Update", (d, w) -> download(act, apkUrl))
                                .setNegativeButton("Later", null)
                                .show();
                    } else {
                        Toast.makeText(act, "Latest version installed (v" + pi.versionName + ")", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (pd.isShowing()) pd.dismiss();
                    Toast.makeText(act, "Update check failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private static void download(final Activity act, final String apkUrl) {
        final Handler ui = new Handler(Looper.getMainLooper());
        final ProgressDialog pd = ProgressDialog.show(act, null, "Downloading APK...", true, false);
        new Thread(() -> {
            try {
                File dir = act.getExternalCacheDir();
                if (dir == null) dir = act.getCacheDir();
                if (!dir.exists()) dir.mkdirs();
                final File out = new File(dir, "litetube_update.apk");

                OkHttpClient dl = Net.client().newBuilder()
                        .connectTimeout(25, TimeUnit.SECONDS)
                        .readTimeout(90, TimeUnit.SECONDS)
                        .build();
                Request req = new Request.Builder().url(apkUrl).header("User-Agent", Net.UA_DESKTOP).build();
                try (Response r = dl.newCall(req).execute()) {
                    if (!r.isSuccessful() || r.body() == null) {
                        throw new Exception("HTTP " + r.code());
                    }
                    try (InputStream in = r.body().byteStream();
                         FileOutputStream fos = new FileOutputStream(out)) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
                    }
                }
                dir.setExecutable(true, false);
                dir.setReadable(true, false);
                out.setReadable(true, false);

                ui.post(() -> {
                    if (pd.isShowing()) pd.dismiss();
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    i.setDataAndType(Uri.fromFile(out), "application/vnd.android.package-archive");
                    act.startActivity(i);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (pd.isShowing()) pd.dismiss();
                    Toast.makeText(act, "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }
}
