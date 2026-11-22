package android.net.ssl;

/**
 * Android's extensions to {@link javax.net.ssl.SSLSocket}, over the host JDK's TLS sockets
 * (which stand in for the platform's Conscrypt ones): session tickets are the JDK's to manage,
 * keying material comes from the JDK's {@code ExtendedSSLSession}.
 */
public class SSLSockets {
    SSLSockets() {
    }
    public static byte[] exportKeyingMaterial(javax.net.ssl.SSLSocket p0, String p1, byte[] p2, int p3) throws javax.net.ssl.SSLException {
        throw new droiduin.NotImplemented("android.net.ssl.SSLSockets#exportKeyingMaterial(javax.net.ssl.SSLSocket,java.lang.String,byte[],int)");
    }
    /** Every platform socket: the JDK's provider is the platform's here. */
    public static boolean isSupportedSocket(javax.net.ssl.SSLSocket p0) {
        return p0 != null;
    }
    /** Accepted; the JDK decides on session tickets itself. */
    public static void setUseSessionTickets(javax.net.ssl.SSLSocket p0, boolean p1) {
        if (!isSupportedSocket(p0)) {
            throw new IllegalArgumentException("Socket is not a platform socket");
        }
    }
}
