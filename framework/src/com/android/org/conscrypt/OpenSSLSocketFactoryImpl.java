package com.android.org.conscrypt;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * The platform provider's socket factory, under Conscrypt's class name: SunJSSE's factory
 * whose sockets come out as {@link OpenSSLSocketImpl}s. Its {@code sslParameters} field (a
 * {@link SSLParametersImpl}) holds the context's trust manager, where OkHttp's Android
 * platforms read it by reflection for {@code sslSocketFactory(SSLSocketFactory)} without a
 * trust manager (OkHttp 4's {@code StandardAndroidSocketAdapter} also needs this class to
 * exist).
 */
final class OpenSSLSocketFactoryImpl extends SSLSocketFactory {
    private final SSLSocketFactory jdk;
    private final SSLParametersImpl sslParameters;

    OpenSSLSocketFactoryImpl(SSLSocketFactory jdk, SSLParametersImpl sslParameters) {
        this.jdk = jdk;
        this.sslParameters = sslParameters;
    }

    private static Socket wrap(Socket socket) {
        return new PlatformSocket((SSLSocket) socket);
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return jdk.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return jdk.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket() throws IOException {
        return wrap(jdk.createSocket());
    }

    @Override
    public Socket createSocket(Socket s, String host, int port, boolean autoClose)
            throws IOException {
        return wrap(jdk.createSocket(s, host, port, autoClose));
    }

    @Override
    public Socket createSocket(Socket s, InputStream consumed, boolean autoClose)
            throws IOException {
        return wrap(jdk.createSocket(s, consumed, autoClose));
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return wrap(jdk.createSocket(host, port));
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort)
            throws IOException {
        return wrap(jdk.createSocket(host, port, localHost, localPort));
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return wrap(jdk.createSocket(host, port));
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress,
            int localPort) throws IOException {
        return wrap(jdk.createSocket(address, port, localAddress, localPort));
    }
}
