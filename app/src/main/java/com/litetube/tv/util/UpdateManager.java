package com.litetube.tv.util;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import com.litetube.tv.network.NetworkClient;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONObject;

/**
 * Handles in-app Live Update checks and APK download/installation compatible with Android 4.2+.
 * Expected JSON manifest format:
 * { "versionCode": 2, "versionName": "1.0.1", "apkUrl": "https://.../app.apk", "notes": "Bug fixes" }
 */
public class UpdateManager {

    public static void checkForUpdate(Activity activity) {
        PrefsManager prefs = new PrefsManager(activity);
        String bust = "?t=" + System.currentTimeMillis();
        String manifestUrl = prefs.getUpdateManifestUrl() + bust;
        String mirrorUrl = "https://cdn.jsdelivr.net/gh/doloncj193-bit/LiteTubeTV@main/version.json" + bust;
        Handler mainHandler = new Handler(Looper.getMainLooper());

        ProgressDialog checking = new ProgressDialog(activity);
        checking.setMessage("Checking for updates...");
        checking.setCancelable(true);
        checking.show();

        new Thread(() -> {
            try {
                String jsonStr;
                try {
                    jsonStr = NetworkClient.getString(manifestUrl);
                } catch (Exception firstErr) {
                    if (!manifestUrl.equals(mirrorUrl)) {
                        jsonStr = NetworkClient.getString(mirrorUrl);
                    } else {
                        throw firstErr;
                    }
                }
                JSONObject json = new JSONObject(jsonStr);
                int remoteCode = json.optInt("versionCode", 1);
                String remoteName = json.optString("versionName", "1.0.0");
                String apkUrl = json.optString("apkUrl", "");
                String notes = json.optString("notes", "Performance & playback improvements.");

                PackageInfo pInfo = activity.getPackageManager()
                        .getPackageInfo(activity.getPackageName(), 0);
                int currentCode = pInfo.versionCode;

                mainHandler.post(() -> {
                    if (checking.isShowing()) checking.dismiss();
                    if (remoteCode > currentCode && !apkUrl.isEmpty()) {
                        new AlertDialog.Builder(activity)
                                .setTitle("Update Available (v" + remoteName + ")")
                                .setMessage(notes + "\n\nDo you want to download and install now?")
                                .setPositiveButton("Update Now", (d, w) -> downloadAndInstall(activity, apkUrl))
                                .setNegativeButton("Later", null)
                                .show();
                    } else {
                        Toast.makeText(activity,
                                "You are on the latest version (v" + pInfo.versionName + ")",
                                Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (checking.isShowing()) checking.dismiss();
                    new AlertDialog.Builder(activity)
                            .setTitle("Live Update")
                            .setMessage("Could not reach update server:\n" + manifestUrl
                                    + "\n\nYou can set your own Update JSON URL in Settings.")
                            .setPositiveButton("OK", null)
                            .show();
                });
            }
        }).start();
    }

    private static void downloadAndInstall(Activity activity, String apkUrl) {
        Handler mainHandler = new Handler(Looper.getMainLooper());
        ProgressDialog progress = new ProgressDialog(activity);
        progress.setMessage("Downloading update APK...");
        progress.setCancelable(false);
        progress.show();

        new Thread(() -> {
            try {
                File outDir = activity.getExternalCacheDir();
                if (outDir == null) {
                    outDir = activity.getCacheDir();
                }
                if (!outDir.exists()) {
                    outDir.mkdirs();
                }
                File apkFile = new File(outDir, "litetube_update.apk");

                okhttp3.OkHttpClient dlClient = NetworkClient.getClient().newBuilder()
                        .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
                        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                        .build();

                Request req = new Request.Builder()
                        .url(apkUrl)
                        .header("User-Agent", NetworkClient.USER_AGENT)
                        .build();

                try (Response resp = dlClient.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        throw new Exception("Download failed: HTTP " + resp.code());
                    }
                    try (InputStream in = resp.body().byteStream();
                         FileOutputStream out = new FileOutputStream(apkFile)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = in.read(buf)) != -1) {
                            out.write(buf, 0, len);
                        }
                    }
                }

                outDir.setExecutable(true, false);
                outDir.setReadable(true, false);
                apkFile.setReadable(true, false);

                mainHandler.post(() -> {
                    if (progress.isShowing()) progress.dismiss();
                    installApk(activity, apkFile);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (progress.isShowing()) progress.dismiss();
                    Toast.makeText(activity, "Update download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private static void installApk(Activity activity, File apkFile) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Uri uri = FileProvider.getUriForFile(
                    activity, activity.getPackageName() + ".fileprovider", apkFile);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
        } else {
            intent.setDataAndType(Uri.fromFile(apkFile), "application/vnd.android.package-archive");
        }
        activity.startActivity(intent);
    }
}
