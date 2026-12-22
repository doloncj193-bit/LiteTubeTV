package com.litetube.tv;

import android.content.Context;
import android.os.Build;
import androidx.multidex.MultiDex;
import androidx.multidex.MultiDexApplication;
import com.litetube.tv.network.Tls12SocketFactory;
import javax.net.ssl.HttpsURLConnection;

/**
 * Application entry point enabling MultiDex and TLS 1.2 support on Android 4.2 (API 17).
 */
public class LiteTubeApp extends MultiDexApplication {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        MultiDex.install(this);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // Patch default HttpsURLConnection for Glide thumbnail loading on Android 4.2
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            Tls12SocketFactory.patchDefaultHttpsUrlConnection();
        }
    }
}
