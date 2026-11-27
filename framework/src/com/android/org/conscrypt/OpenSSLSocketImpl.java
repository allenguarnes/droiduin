package com.android.org.conscrypt;

import javax.net.ssl.SSLSocket;

/**
 * The name of the platform's TLS socket class, which libraries load to tell that they run on
 * Android. grpc-okhttp's {@code OkHttpProtocolNegotiator} picks its Android negotiator only
 * when this class loads; that one turns on ALPN through {@code SSLParameters}, which the
 * platform's sockets (SunJSSE's here, see {@link OpenSSLProvider}) support. Without it, the
 * generic negotiator asks for Conscrypt's hidden {@code setAlpnProtocols}, which those sockets
 * lack, offers no ALPN, and every gRPC connection fails ("TLS ALPN negotiation failed"):
 * Google Maps then gets no map data. No socket is ever one of these.
 */
public abstract class OpenSSLSocketImpl extends SSLSocket {
    protected OpenSSLSocketImpl() {}
}
