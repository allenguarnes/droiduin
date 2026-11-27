import java.util.Arrays;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

/**
 * The platform TLS as grpc-okhttp probes it: com.android.org.conscrypt.OpenSSLSocketImpl loads
 * (so it picks its Android negotiator), and a platform socket takes ALPN through
 * SSLParameters, answering getApplicationProtocol() before the handshake instead of throwing
 * (so that negotiator turns ALPN on). Without ALPN every gRPC call fails (Google Maps' map
 * data).
 */
public class PlatformTlsTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> impl = Class.forName("com.android.org.conscrypt.OpenSSLSocketImpl");
        check(SSLSocket.class.isAssignableFrom(impl), "OpenSSLSocketImpl is an SSLSocket");

        SSLContext tls = SSLContext.getInstance("TLS", new com.android.org.conscrypt.OpenSSLProvider());
        tls.init(null, null, null);
        try (SSLSocket socket = (SSLSocket) tls.getSocketFactory().createSocket()) {
            check(socket.getApplicationProtocol() == null, "no protocol before the handshake");
            String[] protocols = {"grpc-exp", "h2"};
            SSLParameters params = socket.getSSLParameters();
            params.setApplicationProtocols(protocols);
            socket.setSSLParameters(params);
            check(Arrays.equals(socket.getSSLParameters().getApplicationProtocols(), protocols),
                    "ALPN protocols kept");
        }
        System.out.println("ok platform tls");
    }
}
