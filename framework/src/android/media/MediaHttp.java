package android.media;

/** HTTP(S) media sources for MediaPlayer and MediaExtractor, read through Java's own stack. */
final class MediaHttp {
    private MediaHttp() {
    }

    static boolean isHttp(String url) {
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    /** An unconnected GET for {@code url} with {@code headers} (may be null). */
    static java.net.HttpURLConnection request(String url, java.util.Map<String, String> headers)
            throws java.io.IOException {
        java.net.HttpURLConnection c =
                (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        if (headers != null) {
            for (java.util.Map.Entry<String, String> e : headers.entrySet()) {
                c.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        return c;
    }

    /** Connects {@code c} and opens its body as a {@code NativeAudio.nMedia} handle. */
    static long open(java.net.HttpURLConnection c) throws java.io.IOException {
        int code = c.getResponseCode();
        if (code >= 400) {
            throw new java.io.IOException("HTTP " + code + " for " + c.getURL());
        }
        return NativeAudio.nMedia(null, null, 0, -1, c.getInputStream());
    }
}
