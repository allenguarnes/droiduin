/*
 * Copyright (C) 2008 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/net/SSLCertificateSocketFactory.java @ android-15.0.0_r36

package android.net;

import android.util.Log;
import com.android.org.conscrypt.OpenSSLSocketImpl;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import javax.net.SocketFactory;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * Android's TLS socket factory with a handshake timeout, SNI and hostname verification, over
 * the platform provider's sockets ({@link OpenSSLSocketImpl} over SunJSSE). Sockets made from a
 * host name are verified after the handshake unless the factory is insecure; those made from
 * an address are not (callers such as HTTP-DNS clients set SNI and verify themselves).
 *
 * <p>Conscrypt's handshake timeout becomes the socket's read timeout until the handshake
 * completes. NPN is gone (Conscrypt dropped it for ALPN): its protocols are ignored and none is
 * ever selected. SunJSSE keeps its own client session cache and session tickets, so the
 * {@link SSLSessionCache} argument and {@link #setUseSessionTickets} change nothing.
 */
@Deprecated
public class SSLCertificateSocketFactory extends SSLSocketFactory {
    private static final String TAG = "SSLCertificateSocketFactory";

    /** Trusts every certificate, unlike a plain X509TrustManager SunJSSE would still check. */
    private static final TrustManager[] INSECURE_TRUST_MANAGER = {
        new X509ExtendedTrustManager() {
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }

            public void checkClientTrusted(X509Certificate[] certs, String authType) {}

            public void checkServerTrusted(X509Certificate[] certs, String authType) {}

            public void checkClientTrusted(X509Certificate[] certs, String authType, Socket s) {}

            public void checkServerTrusted(X509Certificate[] certs, String authType, Socket s) {}

            public void checkClientTrusted(
                    X509Certificate[] certs, String authType, SSLEngine e) {}

            public void checkServerTrusted(
                    X509Certificate[] certs, String authType, SSLEngine e) {}
        }
    };

    private final int mHandshakeTimeoutMillis;
    private final boolean mSecure;
    private SSLSocketFactory mInsecureFactory;
    private SSLSocketFactory mSecureFactory;
    private TrustManager[] mTrustManagers;
    private KeyManager[] mKeyManagers;

    /** @deprecated Use {@link #getDefault(int)} instead. */
    @Deprecated
    public SSLCertificateSocketFactory(int handshakeTimeoutMillis) {
        this(handshakeTimeoutMillis, true);
    }

    private SSLCertificateSocketFactory(int handshakeTimeoutMillis, boolean secure) {
        mHandshakeTimeoutMillis = handshakeTimeoutMillis;
        mSecure = secure;
    }

    @Deprecated
    public static SocketFactory getDefault(int handshakeTimeoutMillis) {
        return new SSLCertificateSocketFactory(handshakeTimeoutMillis, true);
    }

    @Deprecated
    public static SSLSocketFactory getDefault(int handshakeTimeoutMillis, SSLSessionCache cache) {
        return new SSLCertificateSocketFactory(handshakeTimeoutMillis, true);
    }

    @Deprecated
    public static SSLSocketFactory getInsecure(int handshakeTimeoutMillis, SSLSessionCache cache) {
        return new SSLCertificateSocketFactory(handshakeTimeoutMillis, false);
    }

    /** Completes the handshake and checks the peer's certificate against {@code hostname}. */
    private static void verifyHostname(Socket socket, String hostname) throws IOException {
        if (!(socket instanceof SSLSocket ssl)) {
            throw new IllegalArgumentException("Attempt to verify non-SSL socket");
        }
        ssl.startHandshake();
        SSLSession session = ssl.getSession();
        if (session == null) {
            throw new SSLException("Cannot verify SSL socket without session");
        }
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(hostname, session)) {
            throw new SSLPeerUnverifiedException("Cannot verify hostname: " + hostname);
        }
    }

    private static SSLSocketFactory makeSocketFactory(
            KeyManager[] keyManagers, TrustManager[] trustManagers) {
        try {
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(keyManagers, trustManagers, null);
            return sslContext.getSocketFactory();
        } catch (GeneralSecurityException e) {
            Log.wtf(TAG, e);
            return (SSLSocketFactory) SSLSocketFactory.getDefault();
        }
    }

    private synchronized SSLSocketFactory getDelegate() {
        if (!mSecure) {
            if (mInsecureFactory == null) {
                Log.w(TAG, "Bypassing SSL security checks at caller's request");
                mInsecureFactory = makeSocketFactory(mKeyManagers, INSECURE_TRUST_MANAGER);
            }
            return mInsecureFactory;
        }
        if (mSecureFactory == null) {
            mSecureFactory = makeSocketFactory(mKeyManagers, mTrustManagers);
        }
        return mSecureFactory;
    }

    @Deprecated
    public void setTrustManagers(TrustManager[] trustManager) {
        mTrustManagers = trustManager;
        // Only the secure factory uses them; the insecure one trusts everything.
        mSecureFactory = null;
    }

    /** Ignored: NPN is gone, replaced by ALPN. */
    @Deprecated
    public void setNpnProtocols(byte[][] npnProtocols) {}

    /** Always null: NPN never negotiates. */
    @Deprecated
    public byte[] getNpnSelectedProtocol(Socket socket) {
        castToOpenSSLSocket(socket);
        return null;
    }

    @Deprecated
    public void setKeyManagers(KeyManager[] keyManagers) {
        mKeyManagers = keyManagers;
        mSecureFactory = null;
        mInsecureFactory = null;
    }

    @Deprecated
    public void setUseSessionTickets(Socket socket, boolean useSessionTickets) {
        castToOpenSSLSocket(socket).setUseSessionTickets(useSessionTickets);
    }

    /** Sends {@code hostName} as the server name (SNI); an IP literal or null sends none. */
    @Deprecated
    public void setHostname(Socket socket, String hostName) {
        castToOpenSSLSocket(socket).setHostname(hostName);
    }

    private static OpenSSLSocketImpl castToOpenSSLSocket(Socket socket) {
        if (!(socket instanceof OpenSSLSocketImpl s)) {
            throw new IllegalArgumentException("Socket not created by this factory: " + socket);
        }
        return s;
    }

    /**
     * Applies the handshake timeout: the read timeout until the handshake completes, then back
     * to none (unless the caller set its own meanwhile), as Conscrypt's handshake timeout does.
     */
    private Socket prepare(Socket socket) throws SocketException {
        int timeout = mHandshakeTimeoutMillis;
        if (timeout > 0 && socket instanceof SSLSocket ssl) {
            ssl.setSoTimeout(timeout);
            ssl.addHandshakeCompletedListener(e -> {
                try {
                    if (ssl.getSoTimeout() == timeout) {
                        ssl.setSoTimeout(0);
                    }
                } catch (SocketException ignored) {
                    // Closed meanwhile.
                }
            });
        }
        return socket;
    }

    /**
     * Verifies a secure factory's socket made from a host name, and ends its handshake timeout
     * right away: the listener runs on another thread, perhaps after the caller's next read.
     */
    private Socket verified(Socket s, String host) throws IOException {
        if (mSecure) {
            verifyHostname(s, host);
            int timeout = mHandshakeTimeoutMillis;
            if (timeout > 0 && s.getSoTimeout() == timeout) {
                s.setSoTimeout(0);
            }
        }
        return s;
    }

    @Deprecated
    public Socket createSocket(Socket k, String host, int port, boolean close) throws IOException {
        Socket s = prepare(getDelegate().createSocket(k, host, port, close));
        return verified(s, host);
    }

    /** An unconnected socket; its caller must verify the server's identity itself. */
    @Override
    public Socket createSocket() throws IOException {
        return prepare(getDelegate().createSocket());
    }

    @Deprecated
    public Socket createSocket(InetAddress addr, int port, InetAddress localAddr, int localPort)
            throws IOException {
        return prepare(getDelegate().createSocket(addr, port, localAddr, localPort));
    }

    @Deprecated
    public Socket createSocket(InetAddress addr, int port) throws IOException {
        return prepare(getDelegate().createSocket(addr, port));
    }

    @Deprecated
    public Socket createSocket(String host, int port, InetAddress localAddr, int localPort)
            throws IOException {
        Socket s = prepare(getDelegate().createSocket(host, port, localAddr, localPort));
        return verified(s, host);
    }

    @Deprecated
    public Socket createSocket(String host, int port) throws IOException {
        Socket s = prepare(getDelegate().createSocket(host, port));
        return verified(s, host);
    }

    @Deprecated
    public String[] getDefaultCipherSuites() {
        return getDelegate().getDefaultCipherSuites();
    }

    @Deprecated
    public String[] getSupportedCipherSuites() {
        return getDelegate().getSupportedCipherSuites();
    }
}
