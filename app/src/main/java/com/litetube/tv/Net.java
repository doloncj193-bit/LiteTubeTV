package com.litetube.tv;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import okhttp3.ConnectionSpec;
import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Shared OkHttp 3.12 client with TLS 1.2 + KitKat CA compat + IPv4-first DNS,
 * plus a tiny built-in LruCache thumbnail loader (no Glide needed).
 */
public final class Net {

    public static final String UA_DESKTOP =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    public static final String UA_KITKAT =
            "Mozilla/5.0 (Linux; Android 4.4.4; SmartTV Build/KTU84P) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/33.0.0.0 Mobile Safari/537.36";

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static volatile OkHttpClient client;

    private static final ExecutorService IMG_POOL = Executors.newFixedThreadPool(4);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> IMG_CACHE = new LruCache<String, Bitmap>(6 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return (value.getRowBytes() * value.getHeight()) / 1024;
        }
    };

    private Net() {}

    @SuppressLint({"TrustAllX509TrustManager", "BadHostnameVerifier"})
    public static OkHttpClient client() {
        if (client == null) {
            synchronized (Net.class) {
                if (client == null) {
                    X509TrustManager tm = new X509TrustManager() {
                        @Override public void checkClientTrusted(X509Certificate[] c, String a) {}
                        @Override public void checkServerTrusted(X509Certificate[] c, String a) {}
                        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    };
                    SSLSocketFactory sf;
                    try {
                        SSLContext sc = SSLContext.getInstance("TLSv1.2");
                        sc.init(null, new TrustManager[]{tm}, new SecureRandom());
                        sf = new Tls12Factory(sc.getSocketFactory());
                    } catch (Exception e) {
                        sf = (SSLSocketFactory) SSLSocketFactory.getDefault();
                    }

                    Dns ipv4First = host -> {
                        List<InetAddress> all = Dns.SYSTEM.lookup(host);
                        List<InetAddress> v4 = new ArrayList<>();
                        List<InetAddress> other = new ArrayList<>();
                        for (InetAddress a : all) {
                            if (a instanceof Inet4Address) v4.add(a); else other.add(a);
                        }
                        if (!v4.isEmpty()) {
                            v4.addAll(other);
                            return v4;
                        }
                        if (other.isEmpty()) throw new UnknownHostException(host);
                        return other;
                    };

                    ConnectionSpec spec = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                            .allEnabledTlsVersions()
                            .allEnabledCipherSuites()
                            .build();

                    client = new OkHttpClient.Builder()
                            .dns(ipv4First)
                            .connectTimeout(12, TimeUnit.SECONDS)
                            .readTimeout(20, TimeUnit.SECONDS)
                            .writeTimeout(20, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .sslSocketFactory(sf, tm)
                            .hostnameVerifier((h, s) -> true)
                            .connectionSpecs(Arrays.asList(spec, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
                            .build();
                }
            }
        }
        return client;
    }

    public static String get(String url) throws Exception {
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", UA_DESKTOP)
                .build();
        try (Response r = client().newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) {
                throw new IOException("HTTP " + r.code());
            }
            return r.body().string();
        }
    }

    public static String postJson(String url, String body, String ua) throws Exception {
        Request req = new Request.Builder()
                .url(url)
                .post(RequestBody.create(JSON, body))
                .header("User-Agent", ua != null ? ua : UA_DESKTOP)
                .header("Content-Type", "application/json")
                .build();
        try (Response r = client().newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) {
                throw new IOException("HTTP " + r.code());
            }
            return r.body().string();
        }
    }

    public static void bindThumb(final ImageView iv, final String url) {
        iv.setTag(url);
        if (url == null || url.isEmpty()) {
            iv.setImageDrawable(null);
            return;
        }
        Bitmap cached = IMG_CACHE.get(url);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
            return;
        }
        iv.setBackgroundColor(0xFF222222);
        iv.setImageDrawable(null);
        IMG_POOL.execute(() -> {
            try {
                Request req = new Request.Builder().url(url).header("User-Agent", UA_DESKTOP).build();
                try (Response r = client().newCall(req).execute()) {
                    if (!r.isSuccessful() || r.body() == null) return;
                    InputStream is = r.body().byteStream();
                    Bitmap bm = BitmapFactory.decodeStream(is);
                    if (bm != null) {
                        IMG_CACHE.put(url, bm);
                        UI.post(() -> {
                            if (url.equals(iv.getTag())) {
                                iv.setImageBitmap(bm);
                            }
                        });
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    private static final class Tls12Factory extends SSLSocketFactory {
        private static final String[] PROTOS = {"TLSv1.2", "TLSv1.1", "TLSv1"};
        private final SSLSocketFactory d;

        Tls12Factory(SSLSocketFactory d) { this.d = d; }

        @Override public String[] getDefaultCipherSuites() { return d.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return d.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String h, int p, boolean a) throws IOException { return patch(d.createSocket(s, h, p, a)); }
        @Override public Socket createSocket(String h, int p) throws IOException { return patch(d.createSocket(h, p)); }
        @Override public Socket createSocket(String h, int p, InetAddress lh, int lp) throws IOException { return patch(d.createSocket(h, p, lh, lp)); }
        @Override public Socket createSocket(InetAddress h, int p) throws IOException { return patch(d.createSocket(h, p)); }
        @Override public Socket createSocket(InetAddress a, int p, InetAddress la, int lp) throws IOException { return patch(d.createSocket(a, p, la, lp)); }

        private Socket patch(Socket s) {
            if (s instanceof SSLSocket) {
                try { ((SSLSocket) s).setEnabledProtocols(PROTOS); } catch (Exception ignored) {}
            }
            return s;
        }
    }
}
