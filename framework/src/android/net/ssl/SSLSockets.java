package android.net.ssl;

import com.android.org.conscrypt.OpenSSLSocketImpl;
import javax.net.ssl.SSLSocket;

/**
 * Android's extensions to {@link javax.net.ssl.SSLSocket} for the platform's sockets: those of
 * the platform provider ({@code com.android.org.conscrypt.OpenSSLProvider}, which
 * {@code SSLContext.getInstance("TLS")} returns), Conscrypt's {@link OpenSSLSocketImpl} over
 * SunJSSE's. Session tickets are SunJSSE's to manage.
 */
public class SSLSockets {
    SSLSockets() {
    }

    public static byte[] exportKeyingMaterial(javax.net.ssl.SSLSocket p0, String p1, byte[] p2, int p3) throws javax.net.ssl.SSLException {
        throw new droiduin.NotImplemented("android.net.ssl.SSLSockets#exportKeyingMaterial(javax.net.ssl.SSLSocket,java.lang.String,byte[],int)");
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
