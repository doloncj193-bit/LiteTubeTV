package com.litetube.tv.network;

import android.text.TextUtils;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Tiny in-process loopback HTTP proxy (127.0.0.1) running strictly inside this Android app.
 * Lets Android 4.4.4 native VideoView/MediaPlayer fetch HTTPS streams using OkHttp's TLS 1.2
 * and IPv4-first DNS, without any PC or external server.
 */
public class LocalProxyServer {

    private ServerSocket serverSocket;
    private ExecutorService executor;
    private volatile boolean running = false;
    private volatile int port = -1;
    private volatile String targetUrl = "";
    private volatile String targetUserAgent = NetworkClient.USER_AGENT;

    public synchronized void start() throws IOException {
        if (running && serverSocket != null && !serverSocket.isClosed()) {
            return;
        }
        serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        port = serverSocket.getLocalPort();
        running = true;
        executor = Executors.newCachedThreadPool();
        Thread acceptThread = new Thread(this::acceptLoop, "LiteTube-LocalProxy");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public String registerStream(String httpsUrl, String userAgent) throws IOException {
        start();
        this.targetUrl = httpsUrl;
        this.targetUserAgent = TextUtils.isEmpty(userAgent) ? NetworkClient.USER_AGENT : userAgent;
        return "http://127.0.0.1:" + port + "/stream.mp4?t=" + System.currentTimeMillis();
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private void acceptLoop() {
        while (running && serverSocket != null && !serverSocket.isClosed()) {
            try {
                final Socket client = serverSocket.accept();
                if (executor != null && !executor.isShutdown()) {
                    executor.execute(() -> handleClient(client));
                } else {
                    client.close();
                }
            } catch (IOException e) {
                if (!running) break;
            }
        }
    }

    private void handleClient(Socket client) {
        Response upstream = null;
        try {
            client.setSoTimeout(20000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream()));
            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.isEmpty()) return;

            String rangeHeader = null;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.US).startsWith("range:")) {
                    rangeHeader = line.substring(6).trim();
                }
            }

            String url = targetUrl;
            if (TextUtils.isEmpty(url)) {
                sendSimpleError(client.getOutputStream(), 404, "Not Found");
                return;
            }

            // Support optional ?u=... override if needed
            String[] parts = requestLine.split(" ");
            String path = parts.length > 1 ? parts[1] : "/";
            int qIdx = path.indexOf("u=");
            if (qIdx >= 0) {
                String enc = path.substring(qIdx + 2);
                int amp = enc.indexOf('&');
                if (amp >= 0) enc = enc.substring(0, amp);
                try {
                    url = URLDecoder.decode(enc, "UTF-8");
                } catch (Exception ignored) {
                }
            }

            Request.Builder reqBuilder = new Request.Builder()
                    .url(url)
                    .header("User-Agent", targetUserAgent)
                    .header("Connection", "close");
            if (!TextUtils.isEmpty(rangeHeader)) {
                reqBuilder.header("Range", rangeHeader);
            }

            OkHttpClient http = NetworkClient.getClient();
            upstream = http.newCall(reqBuilder.build()).execute();
            OutputStream out = client.getOutputStream();

            int code = upstream.code();
            String statusText = code == 206 ? "Partial Content" : (code == 200 ? "OK" : "Error");
            String contentType = upstream.header("Content-Type", "video/mp4");
            String contentLength = upstream.header("Content-Length");
            String contentRange = upstream.header("Content-Range");
            String acceptRanges = upstream.header("Accept-Ranges", "bytes");

            StringBuilder headers = new StringBuilder();
            headers.append("HTTP/1.1 ").append(code).append(" ").append(statusText).append("\r\n");
            headers.append("Content-Type: ").append(contentType).append("\r\n");
            headers.append("Accept-Ranges: ").append(acceptRanges).append("\r\n");
            if (!TextUtils.isEmpty(contentLength)) {
                headers.append("Content-Length: ").append(contentLength).append("\r\n");
            }
            if (!TextUtils.isEmpty(contentRange)) {
                headers.append("Content-Range: ").append(contentRange).append("\r\n");
            }
            headers.append("Connection: close\r\n\r\n");
            out.write(headers.toString().getBytes("US-ASCII"));
            out.flush();

            ResponseBody body = upstream.body();
            if (body != null && code >= 200 && code < 300) {
                InputStream in = body.byteStream();
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                out.flush();
            }
        } catch (Exception ignored) {
            // Client closed early during seek or stop
        } finally {
            if (upstream != null) {
                try {
                    upstream.close();
                } catch (Exception ignored) {
                }
            }
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void sendSimpleError(OutputStream out, int code, String msg) {
        try {
            String resp = "HTTP/1.1 " + code + " " + msg + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            out.write(resp.getBytes("US-ASCII"));
            out.flush();
        } catch (IOException ignored) {
        }
    }
}
