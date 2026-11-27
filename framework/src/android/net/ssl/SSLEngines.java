package android.net.ssl;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;

/**
 * Android's extensions to {@link javax.net.ssl.SSLEngine} for the platform's engines: the
 * platform provider's ({@code com.android.org.conscrypt.OpenSSLProvider}) are SunJSSE's own.
 * Session tickets are SunJSSE's to manage; keying material comes from its
 * {@code ExtendedSSLSession}.
 */
public class SSLEngines {
    /** The class of SunJSSE's engines, which the platform provider makes. */
    private static final String PLATFORM_ENGINE = "sun.security.ssl.SSLEngineImpl";

    SSLEngines() {
    }

    /**
     * RFC 5705 keying material of the engine's session.
     *
     * @throws SSLException before the handshake has completed, or when the session can't
     *     export (TLS 1.2 without the extended master secret)
     */
    public static byte[] exportKeyingMaterial(javax.net.ssl.SSLEngine p0, String p1, byte[] p2, int p3) throws javax.net.ssl.SSLException {
        check(p0);
        // null until the handshake has completed.
        if (p0.getApplicationProtocol() == null) {
            throw new SSLException("Handshake not completed");
        }
        return SSLSockets.export(p0.getSession(), p1, p2, p3);
    }

    /** Whether the engine is a platform engine (SunJSSE's). */
    public static boolean isSupportedEngine(javax.net.ssl.SSLEngine p0) {
        return p0 != null && p0.getClass().getName().equals(PLATFORM_ENGINE);
    }

    /** Accepted for a platform engine; SunJSSE decides on session tickets itself. */
    public static void setUseSessionTickets(javax.net.ssl.SSLEngine p0, boolean p1) {
        check(p0);
    }

    private static void check(SSLEngine engine) {
        if (!isSupportedEngine(engine)) {
            throw new IllegalArgumentException("Engine is not a platform engine");
        }
    }
}
