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
        System.out.println("ok SSLCertificateSocketFactoryTest");
    }
}
