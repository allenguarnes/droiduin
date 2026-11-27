import android.net.ssl.SSLEngines;
import android.net.ssl.SSLSockets;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.List;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * The platform TLS as network stacks probe it. Its sockets are Conscrypt's
 * OpenSSLSocketImpl (grpc-okhttp loads the class to pick its Android negotiator; OkHttp 4's
 * StandardAndroidSocketAdapter checks instances) with the hidden methods OkHttp 3's
 * AndroidPlatform calls by reflection, mapped to SSLParameters (ALPN, SNI). Platform sockets
 * also take ALPN through SSLParameters and answer getApplicationProtocol() before the
 * handshake (grpc-okhttp, OkHttp 4/5's Android10Platform). Conscrypt's SSLParametersImpl
 * loads (OkHttp 3.12.12+/3.14.8+ fail on a Dalvik VM without it), and the context's trust
 * manager is where OkHttp reads it (factory.sslParameters.x509TrustManager). SSLSockets and
 * SSLEngines accept platform sockets and engines only.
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
        Class.forName("com.android.org.conscrypt.SSLParametersImpl");
        Class.forName("com.android.org.conscrypt.OpenSSLSocketFactoryImpl");

        TrustManagerFactory tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init((KeyStore) null);
        TrustManager[] tms = tmf.getTrustManagers();
        SSLContext tls = SSLContext.getInstance("TLS", new com.android.org.conscrypt.OpenSSLProvider());
        tls.init(null, tms, null);
        SSLSocketFactory factory = tls.getSocketFactory();
        check(read(read(factory, "sslParameters"), "x509TrustManager") == tms[0],
                "the context's trust manager where OkHttp reads it");

        try (SSLSocket socket = (SSLSocket) factory.createSocket()) {
            check(impl.isInstance(socket), "platform sockets are OpenSSLSocketImpl");
            check(SSLSockets.isSupportedSocket(socket), "SSLSockets takes platform sockets");
            SSLSockets.setUseSessionTickets(socket, true);
            check(socket.getApplicationProtocol() == null, "no protocol before the handshake");
            try {
                SSLSockets.exportKeyingMaterial(socket, "EXPORTER-test", null, 16);
                check(false, "keying material before the handshake");
            } catch (SSLException expected) {
                // As Conscrypt.
            }

            String[] protocols = {"grpc-exp", "h2"};
            SSLParameters params = socket.getSSLParameters();
            params.setApplicationProtocols(protocols);
            socket.setSSLParameters(params);
            check(Arrays.equals(socket.getSSLParameters().getApplicationProtocols(), protocols),
                    "ALPN protocols kept");

            // OkHttp 3's AndroidPlatform: public methods of the socket's class, invoked.
            method(socket, "setUseSessionTickets", boolean.class).invoke(socket, true);
            method(socket, "setHostname", String.class).invoke(socket, "example.com");
            method(socket, "setAlpnProtocols", byte[].class)
                    .invoke(socket, (Object) new byte[] {2, 'h', '2', 8, 'h', 't', 't', 'p', '/',
                            '1', '.', '1'});
            check(Arrays.equals(socket.getSSLParameters().getApplicationProtocols(),
                    new String[] {"h2", "http/1.1"}), "hidden ALPN protocols");
            check(socket.getSSLParameters().getServerNames()
                    .equals(List.of(new SNIHostName("example.com"))), "hidden SNI");
            method(socket, "setHostname", String.class).invoke(socket, "127.0.0.1");
            check(socket.getSSLParameters().getServerNames()
                    .equals(List.of(new SNIHostName("example.com"))), "no SNI for an address");
            check(method(socket, "getAlpnSelectedProtocol").invoke(socket) == null,
                    "no hidden ALPN result before the handshake");
        }
        SSLContext sunJsse = SSLContext.getInstance("TLS", "SunJSSE");
        sunJsse.init(null, tms, null);
        try (SSLSocket jdk = (SSLSocket) sunJsse.getSocketFactory().createSocket()) {
            check(!SSLSockets.isSupportedSocket(jdk), "SSLSockets refuses other sockets");
        }

        SSLEngine engine = tls.createSSLEngine();
        check(SSLEngines.isSupportedEngine(engine), "SSLEngines takes platform engines");
        SSLEngines.setUseSessionTickets(engine, true);
        try {
            SSLEngines.exportKeyingMaterial(engine, "EXPORTER-test", null, 16);
            check(false, "engine keying material before the handshake");
        } catch (SSLException expected) {
            // As Conscrypt.
        }
        System.out.println("ok platform tls");
    }

    /** OkHttp's Platform.readFieldOrNull, without the type check. */
    static Object read(Object o, String name) throws Exception {
        for (Class<?> c = o.getClass(); c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // Up the hierarchy.
            }
        }
        throw new AssertionError("no field " + name + " in " + o.getClass());
    }

    /** OkHttp's OptionalMethod: a public method, callable from another package. */
    static Method method(Object target, String name, Class<?>... params) throws Exception {
        Method m = target.getClass().getMethod(name, params);
        check(java.lang.reflect.Modifier.isPublic(m.getDeclaringClass().getModifiers()),
                name + " declared by a public class");
        return m;
    }
}
