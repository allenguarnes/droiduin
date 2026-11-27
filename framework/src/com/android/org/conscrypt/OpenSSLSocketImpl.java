package com.android.org.conscrypt;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

/**
 * The platform's TLS socket class, as Conscrypt names it: every socket of the platform
 * provider ({@link OpenSSLProvider}, {@code SSLContext.getInstance("TLS")}) is one, over a
 * SunJSSE socket ({@link PlatformSocket}). Network stacks recognize Android by this class and
 * call its hidden methods by reflection: grpc-okhttp loads it to pick its Android negotiator
 * (without it, Google Maps' gRPC got no ALPN and no map data); OkHttp 2's {@code Platform}
 * (Google Keep), OkHttp 3's {@code AndroidPlatform} and OkHttp 4's
 * {@code StandardAndroidSocketAdapter} (before Android 10's public
 * {@code android.net.ssl.SSLSockets}) turn on session tickets, SNI and ALPN through the
 * methods below, which must be public and declared here. They map to
 * {@code SSLParameters}, which SunJSSE's sockets honor.
 */
public abstract class OpenSSLSocketImpl extends SSLSocket {
    protected OpenSSLSocketImpl() {}

    /** Accepted: SunJSSE uses session tickets on its own (RFC 5077, TLS 1.3 PSKs). */
    public void setUseSessionTickets(boolean useSessionTickets) {}

    /**
     * Sends {@code hostname} as the server name (SNI), as Conscrypt does for a name it may
     * send: not an IP literal.
     */
    public void setHostname(String hostname) {
        if (hostname == null || hostname.indexOf(':') >= 0 || hostname.matches("[0-9.]+")) {
            return;
        }
        SNIServerName name;
        try {
            name = new SNIHostName(hostname);
        } catch (IllegalArgumentException e) {
            return;
        }
        SSLParameters params = getSSLParameters();
        params.setServerNames(Collections.singletonList(name));
        setSSLParameters(params);
    }

    /** ALPN protocols in the wire format: each name after its length byte. */
    public void setAlpnProtocols(byte[] protocols) {
        List<String> names = new ArrayList<>();
        if (protocols != null) {
            for (int i = 0; i < protocols.length; ) {
                int n = protocols[i++] & 0xff;
                if (n == 0 || i + n > protocols.length) {
                    throw new IllegalArgumentException("Invalid ALPN protocol list");
                }
                names.add(new String(protocols, i, n, StandardCharsets.US_ASCII));
                i += n;
            }
        }
        setAlpnProtocols(names.toArray(new String[0]));
    }

    public void setAlpnProtocols(String[] protocols) {
        SSLParameters params = getSSLParameters();
        params.setApplicationProtocols(protocols == null ? new String[0] : protocols);
        setSSLParameters(params);
    }

    /** The protocol ALPN chose, or null before the handshake or without one. */
    public byte[] getAlpnSelectedProtocol() {
        String protocol = getApplicationProtocol();
        return protocol == null || protocol.isEmpty() ? null
                : protocol.getBytes(StandardCharsets.US_ASCII);
    }
}
