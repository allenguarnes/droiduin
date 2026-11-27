package com.android.org.conscrypt;

import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.Provider;
import java.security.SecureRandom;
import java.util.List;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLContextSpi;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSessionContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;

/**
 * The platform TLS provider every Android device registers ("AndroidOpenSSL", this class
 * name): its {@code SSLContext}s are the JDK's (SunJSSE), whose sockets and engines speak
 * ALPN through {@code SSLParameters}, as Android 10+'s do. Libraries find "the platform" by
 * this class name among the registered providers (grpc-okhttp's {@code Platform}, before it
 * falls back to probing the JDK's default {@code SSLContext}, which an app's own provider
 * may have replaced with one that makes no engines: Google Maps' SslGuard). Listed last
 * ({@code META-INF/droiduin/java.security}), so lookups by algorithm still find SunJSSE first.
 */
public final class OpenSSLProvider extends Provider {
    /** Made by the JDK's provider list. */
    public OpenSSLProvider() {
        super("AndroidOpenSSL", "1.0", "Android's platform TLS, over SunJSSE");
        for (String protocol : List.of("Default", "TLS", "SSL", "SSLv3", "TLSv1", "TLSv1.1",
                "TLSv1.2", "TLSv1.3")) {
            context(protocol);
        }
    }

    private void context(final String protocol) {
        putService(new Service(this, "SSLContext", protocol, Spi.class.getName(), null,
                null) {
            @Override
            public Object newInstance(Object constructorParameter)
                    throws NoSuchAlgorithmException {
                return new Spi(jdkContext(protocol));
            }
        });
    }

    /** The JDK's context for the protocol. */
    private static SSLContext jdkContext(String protocol) throws NoSuchAlgorithmException {
        try {
            return SSLContext.getInstance(protocol, "SunJSSE");
        } catch (NoSuchProviderException e) {
            throw new NoSuchAlgorithmException(e);
        }
    }

    private static final class Spi extends SSLContextSpi {
        private final SSLContext jdk;

        Spi(SSLContext jdk) {
            this.jdk = jdk;
        }

        @Override
        protected void engineInit(KeyManager[] km, TrustManager[] tm, SecureRandom random)
                throws KeyManagementException {
            jdk.init(km, tm, random);
        }

        @Override
        protected SSLSocketFactory engineGetSocketFactory() {
            return jdk.getSocketFactory();
        }

        @Override
        protected SSLServerSocketFactory engineGetServerSocketFactory() {
            return jdk.getServerSocketFactory();
        }

        @Override
        protected SSLEngine engineCreateSSLEngine() {
            return jdk.createSSLEngine();
        }

        @Override
        protected SSLEngine engineCreateSSLEngine(String host, int port) {
            return jdk.createSSLEngine(host, port);
        }

        @Override
        protected SSLSessionContext engineGetServerSessionContext() {
            return jdk.getServerSessionContext();
        }

        @Override
        protected SSLSessionContext engineGetClientSessionContext() {
            return jdk.getClientSessionContext();
        }

        @Override
        protected SSLParameters engineGetDefaultSSLParameters() {
            return jdk.getDefaultSSLParameters();
        }

        @Override
        protected SSLParameters engineGetSupportedSSLParameters() {
            return jdk.getSupportedSSLParameters();
        }
    }
}
