package com.litetube.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;
import androidx.multidex.MultiDex;
import androidx.multidex.MultiDexApplication;
import com.litetube.tv.network.Tls12SocketFactory;

/**
 * Application entry point enabling MultiDex, TLS 1.2 support on Android 4.2 (API 17),
 * and crash logging so unexpected errors can be inspected on-screen.
 */
public class LiteTubeApp extends MultiDexApplication {

    public static final String PREFS_CRASH = "litetube_crash_prefs";
    public static final String KEY_LAST_CRASH = "last_crash_trace";
    public static final String KEY_LAST_STEP = "last_player_step";
    public static final String KEY_PLAYER_EXITED_CLEAN = "player_exited_clean";

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        MultiDex.install(this);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            Tls12SocketFactory.patchDefaultHttpsUrlConnection();
        }

        final Thread.UncaughtExceptionHandler defaultHandler =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                String trace = Log.getStackTraceString(throwable);
                if (trace.length() > 1500) {
                    trace = trace.substring(0, 1500);
                }
                SharedPreferences sp = getSharedPreferences(PREFS_CRASH, MODE_PRIVATE);
                sp.edit().putString(KEY_LAST_CRASH, trace).commit();
            } catch (Throwable ignored) {
            }
            if (defaultHandler != null) {
                defaultHandler.uncaughtException(thread, throwable);
            }
        });
    }
}
