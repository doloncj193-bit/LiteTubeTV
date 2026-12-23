package com.litetube.tv.network;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.BaseDataSource;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * ExoPlayer DataSource that transparently fetches YouTube (googlevideo.com) streams
 * in bounded 2 MB HTTP Range chunks so YouTube never returns HTTP 403 and ExoPlayer
 * receives the full continuous media stream without premature EOF or buffering stalls.
 */
public class YoutubeChunkedDataSource extends BaseDataSource {

    private static final long CHUNK_SIZE_BYTES = 2L * 1024L * 1024L;

    public static class Factory implements DataSource.Factory {
        private final OkHttpClient client;
        private volatile String userAgent;

        public Factory(OkHttpClient client, String userAgent) {
            this.client = client;
            this.userAgent = userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }

        @NonNull
        @Override
        public DataSource createDataSource() {
            return new YoutubeChunkedDataSource(client, userAgent);
        }
    }

    private final OkHttpClient client;
    private final String userAgent;

    @Nullable
    private DataSpec dataSpec;
    @Nullable
    private Uri uri;
    @Nullable
    private Response response;
    @Nullable
    private InputStream inputStream;

    private boolean opened;
    private long currentPosition;
    private long bytesRemaining;
    private long totalResourceLength = C.LENGTH_UNSET;
    private long currentChunkRemaining;

    public YoutubeChunkedDataSource(OkHttpClient client, String userAgent) {
        super(true);
        this.client = client;
        this.userAgent = userAgent;
    }

    @Override
    public long open(@NonNull DataSpec dataSpec) throws IOException {
        this.dataSpec = dataSpec;
        this.uri = dataSpec.uri;
        this.currentPosition = dataSpec.position;
        this.bytesRemaining = dataSpec.length;
        this.totalResourceLength = C.LENGTH_UNSET;
        this.currentChunkRemaining = 0;

        transferInitializing(dataSpec);
        openNextChunk();
        opened = true;
        transferStarted(dataSpec);

        if (bytesRemaining != C.LENGTH_UNSET) {
            return bytesRemaining;
        }
        if (totalResourceLength != C.LENGTH_UNSET) {
            return Math.max(0, totalResourceLength - currentPosition);
        }
        return C.LENGTH_UNSET;
    }

    private void openNextChunk() throws IOException {
        closeCurrentResponse();
        if (dataSpec == null || uri == null) {
            throw new IOException("DataSpec is null");
        }

        long chunkLen = CHUNK_SIZE_BYTES;
        if (bytesRemaining != C.LENGTH_UNSET && bytesRemaining < chunkLen) {
            chunkLen = bytesRemaining;
        }
        if (totalResourceLength != C.LENGTH_UNSET) {
            long leftInFile = totalResourceLength - currentPosition;
            if (leftInFile <= 0) {
                throw new EOFException();
            }
            if (leftInFile < chunkLen) {
                chunkLen = leftInFile;
            }
        }

        long rangeEnd = currentPosition + chunkLen - 1;
        Request.Builder reqBuilder = new Request.Builder()
                .url(uri.toString())
                .header("User-Agent", userAgent != null ? userAgent : NetworkClient.USER_AGENT)
                .header("Accept-Encoding", "identity")
                .header("Range", "bytes=" + currentPosition + "-" + rangeEnd);

        Response resp = client.newCall(reqBuilder.build()).execute();
        int code = resp.code();
        if (!resp.isSuccessful() && code != 206) {
            String msg = resp.message();
            resp.close();
            throw new HttpDataSource.InvalidResponseCodeException(
                    code, msg, resp.headers().toMultimap(), dataSpec);
        }

        ResponseBody body = resp.body();
        if (body == null) {
            resp.close();
            throw new IOException("Empty response body");
        }

        String contentRange = resp.header("Content-Range");
        if (contentRange != null) {
            int slash = contentRange.lastIndexOf('/');
            if (slash > 0 && slash + 1 < contentRange.length()) {
                String totalStr = contentRange.substring(slash + 1).trim();
                if (!"*".equals(totalStr)) {
                    try {
                        totalResourceLength = Long.parseLong(totalStr);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }

        long contentLen = body.contentLength();
        if (code == 200 && totalResourceLength == C.LENGTH_UNSET && contentLen > 0) {
            totalResourceLength = currentPosition + contentLen;
        }

        this.response = resp;
        this.inputStream = body.byteStream();
        this.currentChunkRemaining = contentLen > 0 ? contentLen : chunkLen;
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int readLength) throws IOException {
        if (readLength == 0) {
            return 0;
        }
        if (bytesRemaining == 0) {
            return C.RESULT_END_OF_INPUT;
        }
        if (totalResourceLength != C.LENGTH_UNSET && currentPosition >= totalResourceLength) {
            return C.RESULT_END_OF_INPUT;
        }

        if (inputStream == null || currentChunkRemaining == 0) {
            try {
                openNextChunk();
            } catch (EOFException e) {
                return C.RESULT_END_OF_INPUT;
            }
        }

        int toRead = readLength;
        if (bytesRemaining != C.LENGTH_UNSET) {
            toRead = (int) Math.min(toRead, bytesRemaining);
        }
        if (currentChunkRemaining > 0) {
            toRead = (int) Math.min(toRead, currentChunkRemaining);
        }

        int bytesRead = inputStream.read(buffer, offset, toRead);
        if (bytesRead == -1) {
            currentChunkRemaining = 0;
            if (totalResourceLength != C.LENGTH_UNSET && currentPosition < totalResourceLength) {
                openNextChunk();
                return read(buffer, offset, readLength);
            }
            return C.RESULT_END_OF_INPUT;
        }

        currentPosition += bytesRead;
        if (currentChunkRemaining > 0) {
            currentChunkRemaining -= bytesRead;
        }
        if (bytesRemaining != C.LENGTH_UNSET) {
            bytesRemaining -= bytesRead;
        }
        bytesTransferred(bytesRead);
        return bytesRead;
    }

    @Nullable
    @Override
    public Uri getUri() {
        return uri;
    }

    @Override
    public void close() throws IOException {
        uri = null;
        closeCurrentResponse();
        if (opened) {
            opened = false;
            transferEnded();
        }
    }

    private void closeCurrentResponse() {
        if (inputStream != null) {
            try {
                inputStream.close();
            } catch (IOException ignored) {
            }
            inputStream = null;
        }
        if (response != null) {
            response.close();
            response = null;
        }
    }
}
