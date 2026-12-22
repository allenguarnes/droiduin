package android.net.http;

/**
 * Platform HTTP engine (Android 14+ Cronet wrapper). Droiduin does not bundle a platform
 * Cronet implementation, so {@link #getVersionString()} reports {@code "0.0.0.0"} — letting
 * apps (such as YouTube) rank it below their own bundled Cronet without throwing
 * {@link droiduin.NotImplemented}.
 */
public abstract class HttpEngine {
    HttpEngine() {
    }
    public void bindToNetwork(android.net.Network p0) {
        throw new droiduin.NotImplemented("android.net.http.HttpEngine#bindToNetwork(android.net.Network)");
    }
    public abstract java.net.URLStreamHandlerFactory createUrlStreamHandlerFactory();
    public static String getVersionString() {
        return "0.0.0.0";
    }
    public abstract android.net.http.BidirectionalStream.Builder newBidirectionalStreamBuilder(String p0, java.util.concurrent.Executor p1, android.net.http.BidirectionalStream.Callback p2);
    public abstract android.net.http.UrlRequest.Builder newUrlRequestBuilder(String p0, java.util.concurrent.Executor p1, android.net.http.UrlRequest.Callback p2);
    public abstract java.net.URLConnection openConnection(java.net.URL p0) throws java.io.IOException;
    public abstract void shutdown();
    public static class Builder {
        public static final int HTTP_CACHE_DISABLED = 0;
        public static final int HTTP_CACHE_DISK = 3;
        public static final int HTTP_CACHE_DISK_NO_HTTP = 2;
        public static final int HTTP_CACHE_IN_MEMORY = 1;
        public Builder(android.content.Context p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#<init>(android.content.Context)");
        }
        public android.net.http.HttpEngine.Builder addPublicKeyPins(String p0, java.util.Set<byte[]> p1, boolean p2, java.time.Instant p3) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#addPublicKeyPins(java.lang.String,java.util.Set,boolean,java.time.Instant)");
        }
        public android.net.http.HttpEngine.Builder addQuicHint(String p0, int p1, int p2) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#addQuicHint(java.lang.String,int,int)");
        }
        public android.net.http.HttpEngine build() {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#build()");
        }
        public String getDefaultUserAgent() {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#getDefaultUserAgent()");
        }
        public android.net.http.HttpEngine.Builder setConnectionMigrationOptions(android.net.http.ConnectionMigrationOptions p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setConnectionMigrationOptions(android.net.http.ConnectionMigrationOptions)");
        }
        public android.net.http.HttpEngine.Builder setDnsOptions(android.net.http.DnsOptions p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setDnsOptions(android.net.http.DnsOptions)");
        }
        public android.net.http.HttpEngine.Builder setEnableBrotli(boolean p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setEnableBrotli(boolean)");
        }
        public android.net.http.HttpEngine.Builder setEnableHttp2(boolean p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setEnableHttp2(boolean)");
        }
        public android.net.http.HttpEngine.Builder setEnableHttpCache(int p0, long p1) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setEnableHttpCache(int,long)");
        }
        public android.net.http.HttpEngine.Builder setEnablePublicKeyPinningBypassForLocalTrustAnchors(boolean p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setEnablePublicKeyPinningBypassForLocalTrustAnchors(boolean)");
        }
        public android.net.http.HttpEngine.Builder setEnableQuic(boolean p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setEnableQuic(boolean)");
        }
        public android.net.http.HttpEngine.Builder setQuicOptions(android.net.http.QuicOptions p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setQuicOptions(android.net.http.QuicOptions)");
        }
        public android.net.http.HttpEngine.Builder setStoragePath(String p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setStoragePath(java.lang.String)");
        }
        public android.net.http.HttpEngine.Builder setUserAgent(String p0) {
            throw new droiduin.NotImplemented("android.net.http.HttpEngine.Builder#setUserAgent(java.lang.String)");
        }
    }
}
