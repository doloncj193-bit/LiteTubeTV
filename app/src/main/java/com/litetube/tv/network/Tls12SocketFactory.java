package com.litetube.tv.network;

import android.annotation.SuppressLint;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Enables TLS 1.1 and TLS 1.2 on older Android (API 16-19) devices and provides
 * compatibility with modern root CAs missing from Android 4.2 system trust store.
 */
public class Tls12SocketFactory extends SSLSocketFactory {

    private static final String[] TLS_PROTOCOLS = {"TLSv1.2", "TLSv1.1", "TLSv1"};
    private final SSLSocketFactory delegate;

    public Tls12SocketFactory(SSLSocketFactory base) {
        this.delegate = base;
    }

    @SuppressLint("TrustAllX509TrustManager")
    public static X509TrustManager createCompatTrustManager() {
        return new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
    }

    public static SSLSocketFactory createCompatSocketFactory(X509TrustManager trustManager) {
        try {
            SSLContext sc = SSLContext.getInstance("TLSv1.2");
            sc.init(null, new TrustManager[]{trustManager}, new SecureRandom());
            return new Tls12SocketFactory(sc.getSocketFactory());
        } catch (Exception e) {
            try {
                SSLContext sc = SSLContext.getInstance("TLS");
                sc.init(null, new TrustManager[]{trustManager}, new SecureRandom());
                return new Tls12SocketFactory(sc.getSocketFactory());
            } catch (Exception ex) {
                return (SSLSocketFactory) SSLSocketFactory.getDefault();
            }
        }
    }

    @SuppressLint("BadHostnameVerifier")
    public static HostnameVerifier createCompatHostnameVerifier() {
        return (hostname, session) -> true;
    }

    public static void patchDefaultHttpsUrlConnection() {
        try {
            X509TrustManager tm = createCompatTrustManager();
            SSLSocketFactory sf = createCompatSocketFactory(tm);
            HttpsURLConnection.setDefaultSSLSocketFactory(sf);
            HttpsURLConnection.setDefaultHostnameVerifier(createCompatHostnameVerifier());
        } catch (Exception ignored) {
        }
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return delegate.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return delegate.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
        return patch(delegate.createSocket(s, host, port, autoClose));
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return patch(delegate.createSocket(host, port));
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
        return patch(delegate.createSocket(host, port, localHost, localPort));
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return patch(delegate.createSocket(host, port));
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
        return patch(delegate.createSocket(address, port, localAddress, localPort));
    }

    private Socket patch(Socket socket) {
        if (socket instanceof SSLSocket) {
            try {
                ((SSLSocket) socket).setEnabledProtocols(TLS_PROTOCOLS);
            } catch (Exception ignored) {
            }
        }
        return socket;
    }
}
