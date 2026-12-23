package com.litetube.tv.network;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.ConnectionSpec;
import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Provides a shared OkHttp 3.12 client configured for Android 4.2 TLS 1.2 compatibility
 * and IPv4-preferred DNS resolution (prevents IPv6 timeouts on older Android TVs).
 */
public class NetworkClient {

    public static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 4.2.2; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    private static volatile OkHttpClient instance;
    private static volatile OkHttpClient streamingInstance;
    private static final long STREAM_CHUNK_BYTES = 1024L * 1024L; // 1 MB chunks prevent YouTube 403

    private static final Dns IPV4_FIRST_DNS = hostname -> {
        List<InetAddress> all = Dns.SYSTEM.lookup(hostname);
        List<InetAddress> ipv4 = new ArrayList<>();
        List<InetAddress> others = new ArrayList<>();
        for (InetAddress addr : all) {
            if (addr instanceof Inet4Address) {
                ipv4.add(addr);
            } else {
                others.add(addr);
            }
        }
        if (!ipv4.isEmpty()) {
            ipv4.addAll(others);
            return ipv4;
        }
        if (others.isEmpty()) {
            throw new UnknownHostException("No addresses for " + hostname);
        }
        return others;
    };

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
        if (streamingInstance == null) {
            synchronized (NetworkClient.class) {
                if (streamingInstance == null) {
                    streamingInstance = getClient().newBuilder()
                            .addNetworkInterceptor(chain -> {
                                Request req = chain.request();
                                String host = req.url().host();
                                if (host != null && host.contains("googlevideo.com")) {
                                    String range = req.header("Range");
                                    if (range == null || range.isEmpty()) {
                                        req = req.newBuilder()
                                                .header("Range", "bytes=0-" + (STREAM_CHUNK_BYTES - 1))
                                                .build();
                                    } else if (range.startsWith("bytes=") && range.endsWith("-")) {
                                        try {
                                            long start = Long.parseLong(
                                                    range.substring(6, range.length() - 1).trim());
                                            long end = start + STREAM_CHUNK_BYTES - 1;
                                            req = req.newBuilder()
                                                    .header("Range", "bytes=" + start + "-" + end)
                                                    .build();
                                        } catch (NumberFormatException ignored) {
                                        }
                                    }
                                }
                                return chain.proceed(req);
                            })
                            .build();
                }
            }
        }
        return streamingInstance;
    }

    private static OkHttpClient buildClient(int connectTimeoutSec, int readTimeoutSec) {
        X509TrustManager trustManager = Tls12SocketFactory.createCompatTrustManager();
        SSLSocketFactory sslSocketFactory = Tls12SocketFactory.createCompatSocketFactory(trustManager);

        ConnectionSpec tlsSpec = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                .allEnabledTlsVersions()
                .allEnabledCipherSuites()
                .build();

        return new OkHttpClient.Builder()
                .dns(IPV4_FIRST_DNS)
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

    public static String postJson(String url, String jsonBody, String userAgent) throws Exception {
        RequestBody body = RequestBody.create(JSON_MEDIA_TYPE, jsonBody);
        Request request = new Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", userAgent != null ? userAgent : USER_AGENT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .build();

        try (Response response = getClient().newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new Exception("HTTP " + response.code() + " for " + url);
            }
            return response.body().string();
        }
    }
}
