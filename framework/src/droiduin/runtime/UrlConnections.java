package droiduin.runtime;

import java.net.HttpURLConnection;
import java.net.URLConnection;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Stand-ins for {@code HttpURLConnection}'s streaming modes and {@code setDoOutput}, which
 * the translator redirects app calls to. On Android (OkHttp) a streaming mode set on a
 * connection that sends no body is ignored; the JDK's then fails the request
 * ({@code ProtocolException: cannot write to a URLConnection if doOutput=false} from
 * {@code getResponseCode}). The Facebook SDK sets chunked mode on every Graph request, GETs
 * included. So a streaming mode applies only once output is on: at once, or when
 * {@code setDoOutput(true)} follows.
 *
 * <p>A fixed length of at most {@link #BUFFERED_MAX} bytes sets no streaming mode at all: the
 * JDK buffers the body and sends the same {@code Content-Length}. In streaming mode the JDK
 * follows no redirect ({@code getResponseCode} answers the 3xx), where Android follows one
 * that turns the request into a GET (300-303), body dropped (OkHttp's
 * {@code HttpURLConnectionImpl}); a buffered body is followed so. ExoPlayer posts small
 * bodies in fixed-length mode, and YouTube's media servers answer them with 302s. Longer
 * fixed-length and chunked bodies keep streaming, without that redirect.
 */
public final class UrlConnections {
    private UrlConnections() {}

    /** The longest fixed-length body that is buffered rather than streamed. */
    private static final long BUFFERED_MAX = 1 << 20;

    /** Streaming modes waiting for {@code setDoOutput(true)}: chunk size, or -1 - length. */
    private static final Map<URLConnection, Long> PENDING =
            Collections.synchronizedMap(new WeakHashMap<>());

    public static void setChunkedStreamingMode(HttpURLConnection c, int chunkLength) {
        if (c.getDoOutput()) {
            c.setChunkedStreamingMode(chunkLength);
        } else {
            PENDING.put(c, (long) chunkLength);
        }
    }

    public static void setFixedLengthStreamingMode(HttpURLConnection c, int contentLength) {
        setFixedLengthStreamingMode(c, (long) contentLength);
    }

    public static void setFixedLengthStreamingMode(HttpURLConnection c, long contentLength) {
        if (contentLength < 0) {
            throw new IllegalArgumentException("invalid content length");
        }
        if (contentLength <= BUFFERED_MAX) {
            PENDING.remove(c);
        } else if (c.getDoOutput()) {
            c.setFixedLengthStreamingMode(contentLength);
        } else {
            PENDING.put(c, -1 - contentLength);
        }
    }

    public static void setDoOutput(URLConnection c, boolean doOutput) {
        c.setDoOutput(doOutput);
        Long mode = doOutput ? PENDING.remove(c) : null;
        if (mode != null && c instanceof HttpURLConnection h) {
            if (mode >= 0) {
                h.setChunkedStreamingMode((int) (long) mode);
            } else {
                h.setFixedLengthStreamingMode(-1 - mode);
            }
        }
    }
}
