package com.android.org.conscrypt;

import javax.net.ssl.X509TrustManager;

/**
 * Conscrypt's per-context TLS settings, reduced to what libraries read: OkHttp 3 and 4 decide
 * they run on Android when this class loads (3.12.12+ and 3.14.8+ fail outright on a
 * "Dalvik" VM without it: "No platform found on Android"), and read the context's trust
 * manager from {@code x509TrustManager} through {@link OpenSSLSocketFactoryImpl}'s
 * {@code sslParameters}.
 */
final class SSLParametersImpl {
    private final X509TrustManager x509TrustManager;

    SSLParametersImpl(X509TrustManager x509TrustManager) {
        this.x509TrustManager = x509TrustManager;
    }
}
