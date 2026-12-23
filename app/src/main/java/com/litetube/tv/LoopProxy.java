package com.litetube.tv;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Tiny in-process loopback HTTP proxy (127.0.0.1) running inside the TV app.
 * Lets KitKat native VideoView read HTTPS MP4 streams via OkHttp TLS 1.2 + IPv4.
 */
public final class LoopProxy {

    private ServerSocket ss;
    private ExecutorService pool;
    private volatile boolean running = false;
    private volatile String targetUrl = "";
    private volatile String targetUa = Net.UA_DESKTOP;

    public synchronized String startFor(String httpsUrl, String ua) throws IOException {
        if (!running || ss == null || ss.isClosed()) {
            ss = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            pool = Executors.newCachedThreadPool();
            running = true;
            Thread t = new Thread(this::loop, "LoopProxy");
            t.setDaemon(true);
            t.start();
        }
        targetUrl = httpsUrl;
        targetUa = (ua == null || ua.isEmpty()) ? Net.UA_DESKTOP : ua;
        return "http://127.0.0.1:" + ss.getLocalPort() + "/v.mp4?t=" + System.currentTimeMillis();
    }

    public synchronized void stop() {
        running = false;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) {}
            ss = null;
        }
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
    }

    private void loop() {
        while (running && ss != null && !ss.isClosed()) {
            try {
                final Socket c = ss.accept();
                if (pool != null && !pool.isShutdown()) {
                    pool.execute(() -> serve(c));
                } else {
                    c.close();
                }
            } catch (IOException e) {
                if (!running) break;
            }
        }
    }

    private void serve(Socket c) {
        Response up = null;
        try {
            c.setSoTimeout(20000);
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream()));
            String first = br.readLine();
            if (first == null) return;
            String range = null;
            String line;
            while ((line = br.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.US).startsWith("range:")) {
                    range = line.substring(6).trim();
                }
            }
            Request.Builder rb = new Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", targetUa)
                    .header("Connection", "close");
            if (range != null && !range.isEmpty()) {
                rb.header("Range", range);
            }
            up = Net.client().newCall(rb.build()).execute();
            OutputStream out = c.getOutputStream();
            int code = up.code();
            StringBuilder h = new StringBuilder();
            h.append("HTTP/1.1 ").append(code).append(code == 206 ? " Partial Content" : " OK").append("\r\n");
            h.append("Content-Type: ").append(up.header("Content-Type", "video/mp4")).append("\r\n");
            h.append("Accept-Ranges: bytes\r\n");
            String cl = up.header("Content-Length");
            String cr = up.header("Content-Range");
            if (cl != null) h.append("Content-Length: ").append(cl).append("\r\n");
            if (cr != null) h.append("Content-Range: ").append(cr).append("\r\n");
            h.append("Connection: close\r\n\r\n");
            out.write(h.toString().getBytes("US-ASCII"));
            if (up.body() != null && code >= 200 && code < 300) {
                InputStream in = up.body().byteStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            }
            out.flush();
        } catch (Exception ignored) {
        } finally {
            if (up != null) up.close();
            try { c.close(); } catch (IOException ignored) {}
        }
    }
}
