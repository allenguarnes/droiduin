import android.net.SSLCertificateSocketFactory;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.Security;
import java.util.List;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;

/**
 * SSLCertificateSocketFactory's factories make platform sockets: SNI through setHostname (none
 * for an IP literal), the handshake timeout as the read timeout, and the Conscrypt extras an
 * HTTP-DNS client calls (Sword x Staff's SDK) accepted without a network.
 */
public class SSLCertificateSocketFactoryTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        // The launcher's provider list puts the platform TLS first; a plain JVM doesn't.
        Security.insertProviderAt(new com.android.org.conscrypt.OpenSSLProvider(), 1);
        SSLCertificateSocketFactory secure =
                (SSLCertificateSocketFactory) SSLCertificateSocketFactory.getDefault(0);
        check(secure.getDefaultCipherSuites().length > 0, "default suites");
        check(secure.getSupportedCipherSuites().length > 0, "supported suites");
        SSLSocketFactory cached = SSLCertificateSocketFactory.getDefault(0, null);
        check(cached instanceof SSLCertificateSocketFactory, "getDefault(int, cache)");
        check(cached.getDefaultCipherSuites().length > 0, "cached suites");
        SSLSocketFactory insecure = SSLCertificateSocketFactory.getInsecure(0, null);
        check(insecure instanceof SSLCertificateSocketFactory, "getInsecure");
        check(insecure.getSupportedCipherSuites().length > 0, "insecure suites");

        SSLCertificateSocketFactory timed =
                (SSLCertificateSocketFactory) SSLCertificateSocketFactory.getDefault(1234);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket s = timed.createSocket(InetAddress.getLoopbackAddress(),
                        server.getLocalPort())) {
            check(s instanceof SSLSocket, "an SSLSocket");
            check(s.isConnected(), "connected");
            check(s.getSoTimeout() == 1234, "handshake timeout: " + s.getSoTimeout());
            timed.setHostname(s, "example.com");
            List<SNIServerName> names = ((SSLSocket) s).getSSLParameters().getServerNames();
            check(names != null && names.equals(List.of(new SNIHostName("example.com"))),
                    "SNI: " + names);
            timed.setUseSessionTickets(s, true);
            check(timed.getNpnSelectedProtocol(s) == null, "no NPN");
        }

        try (Socket s = secure.createSocket()) {
            check(s instanceof SSLSocket && !s.isConnected(), "unconnected");
            secure.setHostname(s, "1.2.3.4");
            secure.setHostname(s, "::1");
            secure.setHostname(s, null);
        }
        try (Socket plain = new Socket()) {
            secure.setHostname(plain, "example.com");
            check(false, "plain socket accepted");
        } catch (IllegalArgumentException expected) {
        }

        secure.setNpnProtocols(new byte[][] {"http/1.1".getBytes()});
        secure.setTrustManagers(new TrustManager[0]);
        secure.setKeyManagers(new KeyManager[0]);
        check(secure.getDefaultCipherSuites().length > 0, "suites after new managers");
        sessionCache();
        System.out.println("ok SSLCertificateSocketFactoryTest");
    }

    /** SSLSessionCache prepares its directory as Conscrypt does, and the factory accepts it. */
    static void sessionCache() throws Exception {
        java.nio.file.Path base = java.nio.file.Files.createTempDirectory(
                java.nio.file.Path.of("target"), "sslcache");
        try {
            java.io.File dir = base.resolve("a/b").toFile();
            android.net.SSLSessionCache cache = new android.net.SSLSessionCache(dir);
            check(dir.isDirectory(), "cache directory created");
            check(SSLCertificateSocketFactory.getDefault(0, cache) != null, "factory with cache");
            new android.net.SSLSessionCache(dir);  // an existing directory is fine
            java.io.File file = base.resolve("file").toFile();
            check(file.createNewFile(), "file");
            try {
                new android.net.SSLSessionCache(file);
                check(false, "a plain file is not a cache directory");
            } catch (java.io.IOException expected) {
            }
            // The Context form uses the app's "sslcache" dir and only logs failures.
            java.io.File[] asked = new java.io.File[1];
            android.content.Context ctx = new android.content.ContextWrapper(null) {
                @Override
                public java.io.File getDir(String name, int mode) {
                    asked[0] = base.resolve("app_" + name).toFile();
                    return asked[0];
                }
            };
            new android.net.SSLSessionCache(ctx);
            check(asked[0] != null && asked[0].getName().equals("app_sslcache")
                    && asked[0].isDirectory(), "context sslcache dir");
            android.content.Context bad = new android.content.ContextWrapper(null) {
                @Override
                public java.io.File getDir(String name, int mode) {
                    return file;
                }
            };
            new android.net.SSLSessionCache(bad);  // logged, not thrown
        } finally {
            try (java.util.stream.Stream<java.nio.file.Path> s =
                    java.nio.file.Files.walk(base)) {
                s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }
}
