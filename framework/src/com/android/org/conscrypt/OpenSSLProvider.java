package com.android.org.conscrypt;

import java.security.KeyManagementException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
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
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * The platform TLS provider every Android device registers ("AndroidOpenSSL", this class
 * name): its {@code SSLContext}s are the JDK's (SunJSSE), whose sockets and engines speak
 * ALPN through {@code SSLParameters}, as Android 10+'s do. Libraries find "the platform" by
 * this class name among the registered providers (grpc-okhttp's {@code Platform}, before it
 * falls back to probing the JDK's default {@code SSLContext}, which an app's own provider
 * may have replaced with one that makes no engines: Google Maps' SslGuard). Listed before
 * SunJSSE ({@code META-INF/droiduin/java.security}), so {@code SSLContext.getInstance("TLS")}
 * and the default context are this provider's, as on Android: their socket factories are
 * {@link OpenSSLSocketFactoryImpl}s, whose sockets are Conscrypt's {@link OpenSSLSocketImpl}
 * (the classes and hidden methods OkHttp 3 and 4 look for). Engines are SunJSSE's.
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

    /** What the JDK makes for a context initialized without trust managers. */
    private static TrustManager[] defaultTrustManagers() throws KeyManagementException {
        try {
            TrustManagerFactory tmf =
                    TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init((KeyStore) null);
            return tmf.getTrustManagers();
        } catch (NoSuchAlgorithmException | KeyStoreException e) {
            throw new KeyManagementException(e);
        }
    }

    /**
     * The default context's trust manager, which the JDK made for itself: the default one,
     * made when first used (only a library that reads it does), so the CA certificates are
     * not read twice for every process that opens a connection.
     */
    private static final class DefaultTrust implements X509TrustManager {
        private X509TrustManager trust;

        private synchronized X509TrustManager trust() {
            if (trust == null) {
                try {
                    for (TrustManager t : defaultTrustManagers()) {
                        if (t instanceof X509TrustManager x) {
                            trust = x;
                            break;
                        }
                    }
                } catch (KeyManagementException e) {
                    throw new IllegalStateException(e);
                }
            }
            return trust;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            trust().checkClientTrusted(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            trust().checkServerTrusted(chain, authType);
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return trust().getAcceptedIssuers();
        }
    }

    private static final class Spi extends SSLContextSpi {
        private final SSLContext jdk;
        /** The context's trust manager, from init (none for the default context). */
        private X509TrustManager trust;
        private SSLSocketFactory factory;

        Spi(SSLContext jdk) {
            this.jdk = jdk;
        }

        @Override
        protected synchronized void engineInit(KeyManager[] km, TrustManager[] tm,
                SecureRandom random) throws KeyManagementException {
            // The JDK makes the default trust managers for null itself; made here instead, the
            // context's one is known (and the CA certificates are read once).
            if (tm == null) {
                tm = defaultTrustManagers();
            }
            jdk.init(km, tm, random);
            trust = null;
            for (TrustManager t : tm) {
                if (t instanceof X509TrustManager x) {
                    trust = x;
                    break;
                }
            }
            factory = null;
        }

        @Override
        protected synchronized SSLSocketFactory engineGetSocketFactory() {
            if (factory == null) {
                SSLSocketFactory sockets = jdk.getSocketFactory();
                factory = new OpenSSLSocketFactoryImpl(sockets,
                        new SSLParametersImpl(trust != null ? trust : new DefaultTrust()));
            }
            return factory;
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
