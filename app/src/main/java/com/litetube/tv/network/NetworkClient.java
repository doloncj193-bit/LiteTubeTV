package com.litetube.tv.network;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.ConnectionSpec;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Provides a shared OkHttp 3.12 client configured for Android 4.2 TLS 1.2 compatibility.
 */
public class NetworkClient {

    public static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 4.2.2; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/90.0.4430.91 Safari/537.36";

    private static volatile OkHttpClient instance;

    public static OkHttpClient getClient() {
        if (instance == null) {
            synchronized (NetworkClient.class) {
                if (instance == null) {
                    instance = buildClient(12, 20);
                }
            }
        }
        return instance;
    }

    public static OkHttpClient getStreamingClient() {
        return getClient();
    }

    private static OkHttpClient buildClient(int connectTimeoutSec, int readTimeoutSec) {
        X509TrustManager trustManager = Tls12SocketFactory.createCompatTrustManager();
        SSLSocketFactory sslSocketFactory = Tls12SocketFactory.createCompatSocketFactory(trustManager);

        ConnectionSpec tlsSpec = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                .allEnabledTlsVersions()
                .allEnabledCipherSuites()
                .build();

        return new OkHttpClient.Builder()
                .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
                .writeTimeout(readTimeoutSec, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .sslSocketFactory(sslSocketFactory, trustManager)
                .hostnameVerifier(Tls12SocketFactory.createCompatHostnameVerifier())
                .connectionSpecs(Arrays.asList(tlsSpec, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
                .build();
    }

    public static String getString(String url) throws Exception {
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build();

        try (Response response = getClient().newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new Exception("HTTP " + response.code() + " for " + url);
            }
            return response.body().string();
        }
    }
}
