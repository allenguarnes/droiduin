package droiduin.security;

import java.net.Socket;
import java.security.InvalidAlgorithmParameterException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.Provider;
import java.security.Security;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;
import javax.net.ssl.ManagerFactoryParameters;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.TrustManagerFactorySpi;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * The default {@code PKIX} trust manager factory (aliases {@code X509}, {@code X.509}): the
 * JDK's, with server checks that accept any key exchange name, as Android's conscrypt
 * {@code TrustManagerImpl} does. Callers name the key exchange in {@code authType}, and the
 * JDK's trust manager checks the leaf's key usage against it and refuses names it doesn't know:
 * an app's own conscrypt (BoringSSL) reports TLS 1.3 as {@code "GENERIC"}, OkHttp's
 * certificate pinner passes {@code "RSA"} for any leaf. Android only requires the name to be
 * non-empty. Server checks pass the JDK its TLS 1.3 name {@code "UNKNOWN"}, which checks only
 * {@code digitalSignature}, a usage any key that signs a handshake has. Registered first, so
 * {@code TrustManagerFactory.getInstance("PKIX")} and the default algorithm resolve to it.
 */
public final class TrustProvider extends Provider {
    private TrustProvider() {
        super("DroiduinTrust", "1.0", "PKIX trust managers with Android's authType rules");
        putService(new Service(this, "TrustManagerFactory", "PKIX", Spi.class.getName(),
                List.of("X509", "X.509"), null) {
            @Override
            public Object newInstance(Object constructorParameter) {
                return new Spi();
            }
        });
    }

    /** Registers the provider ahead of the JDK's. */
    @droiduin.Internal
    public static void install() {
        Security.insertProviderAt(new TrustProvider(), 1);
    }

    private static final class Spi extends TrustManagerFactorySpi {
        private final TrustManagerFactory jdk;

        Spi() {
            try {
                jdk = TrustManagerFactory.getInstance("PKIX", "SunJSSE");
            } catch (NoSuchAlgorithmException | NoSuchProviderException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        protected void engineInit(KeyStore ks) throws KeyStoreException {
            jdk.init(ks);
        }

        @Override
        protected void engineInit(ManagerFactoryParameters spec)
                throws InvalidAlgorithmParameterException {
            jdk.init(spec);
        }

        @Override
        protected TrustManager[] engineGetTrustManagers() {
            TrustManager[] tms = jdk.getTrustManagers().clone();
            for (int i = 0; i < tms.length; i++) {
                if (tms[i] instanceof X509ExtendedTrustManager x) tms[i] = new Manager(x);
            }
            return tms;
        }
    }

    private static final class Manager extends X509ExtendedTrustManager {
        /** The JDK's name for a TLS 1.3 handshake: checks only {@code digitalSignature}. */
        private static final String ANY = "UNKNOWN";
        private final X509ExtendedTrustManager jdk;

        Manager(X509ExtendedTrustManager jdk) {
            this.jdk = jdk;
        }

        /** Android's only rule for {@code authType}: TrustManagerImpl#checkTrusted. */
        private static void check(X509Certificate[] chain, String authType) {
            if (chain == null || chain.length == 0 || authType == null || authType.isEmpty()) {
                throw new IllegalArgumentException(
                        "null or zero-length parameter: chain or authType");
            }
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            check(chain, authType);
            jdk.checkServerTrusted(chain, ANY);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            check(chain, authType);
            jdk.checkServerTrusted(chain, ANY, socket);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            check(chain, authType);
            jdk.checkServerTrusted(chain, ANY, engine);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            jdk.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            jdk.checkClientTrusted(chain, authType, socket);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            jdk.checkClientTrusted(chain, authType, engine);
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return jdk.getAcceptedIssuers();
        }
    }
}
