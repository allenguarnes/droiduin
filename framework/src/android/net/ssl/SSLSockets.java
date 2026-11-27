package android.net.ssl;

import com.android.org.conscrypt.OpenSSLSocketImpl;
import java.lang.reflect.InvocationTargetException;
import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

/**
 * Android's extensions to {@link javax.net.ssl.SSLSocket} for the platform's sockets: those of
 * the platform provider ({@code com.android.org.conscrypt.OpenSSLProvider}, which
 * {@code SSLContext.getInstance("TLS")} returns), Conscrypt's {@link OpenSSLSocketImpl} over
 * SunJSSE's. Session tickets are SunJSSE's to manage; keying material comes from its
 * {@link ExtendedSSLSession}.
 */
public class SSLSockets {
    SSLSockets() {
    }

    /**
     * RFC 5705 keying material of the socket's session.
     *
     * @throws SSLException before the handshake has completed, or when the session can't
     *     export (TLS 1.2 without the extended master secret)
     */
    public static byte[] exportKeyingMaterial(javax.net.ssl.SSLSocket p0, String p1, byte[] p2, int p3) throws javax.net.ssl.SSLException {
        check(p0);
        // null until the handshake has completed (getSession() would start one).
        if (p0.getApplicationProtocol() == null) {
            throw new SSLException("Handshake not completed");
        }
        return export(p0.getSession(), p1, p2, p3);
    }

    /**
     * RFC 5705 keying material of a completed session (SSLEngines' too), through JDK 25's
     * {@code ExtendedSSLSession.exportKeyingMaterialData}, called by reflection: the
     * framework compiles for Java 21.
     */
    static byte[] export(SSLSession session, String label, byte[] context, int length)
            throws SSLException {
        if (!(session instanceof ExtendedSSLSession)) {
            throw new SSLException("No keying material for " + session);
        }
        try {
            return (byte[]) ExtendedSSLSession.class.getMethod("exportKeyingMaterialData",
                    String.class, byte[].class, int.class).invoke(session, label, context, length);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof SSLException x) {
                throw x;
            }
            throw new SSLException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new SSLException(e);
        }
    }

    /** Whether the socket is a platform socket, as Conscrypt.isConscrypt answers on Android. */
    public static boolean isSupportedSocket(javax.net.ssl.SSLSocket p0) {
        return p0 instanceof OpenSSLSocketImpl;
    }

    /** Accepted for a platform socket; SunJSSE decides on session tickets itself. */
    public static void setUseSessionTickets(javax.net.ssl.SSLSocket p0, boolean p1) {
        check(p0);
        ((OpenSSLSocketImpl) p0).setUseSessionTickets(p1);
    }

    private static void check(SSLSocket socket) {
        if (!isSupportedSocket(socket)) {
            throw new IllegalArgumentException("Socket is not a platform socket");
        }
    }
}
