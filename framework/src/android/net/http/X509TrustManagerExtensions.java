package android.net.http;

import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.net.ssl.X509TrustManager;

import android.security.net.config.RootTrustManager;

/**
 * Chain checks with a trust manager. The app's default one (its network security config's
 * {@link RootTrustManager}) does them per host itself, as on Android. Over any other, the
 * trust manager validates the chain, then the trusted chain (leaf first, ending at the trust
 * anchor) is rebuilt from the given certificates and the trust manager's accepted issuers.
 * There is no user certificate store.
 */
public class X509TrustManagerExtensions {
    private final X509TrustManager tm;

    public X509TrustManagerExtensions(javax.net.ssl.X509TrustManager p0) throws java.lang.IllegalArgumentException {
        if (p0 == null) throw new IllegalArgumentException("tm is null");
        tm = p0;
    }
    /**
     * Validates the chain whatever {@code p1} says: callers pass a placeholder (OkHttp always
     * {@code "RSA"}), and Android's trust manager does not check it against the leaf key, while
     * the JDK's requires {@code keyEncipherment} for {@code "RSA"}, which an ECDSA leaf lacks.
     * The JDK's own TLS 1.3 value {@code "UNKNOWN"} checks only {@code digitalSignature}, which
     * any key that signs a handshake has.
     */
    public java.util.List<java.security.cert.X509Certificate> checkServerTrusted(java.security.cert.X509Certificate[] p0, String p1, String p2) throws java.security.cert.CertificateException {
        if (tm instanceof RootTrustManager root) {
            return root.checkServerTrusted(p0, p1, p2);
        }
        tm.checkServerTrusted(p0, "UNKNOWN");
        return trustedChain(p0);
    }
    public java.util.List<java.security.cert.X509Certificate> checkServerTrusted(java.security.cert.X509Certificate[] p0, byte[] p1, byte[] p2, String p3, String p4) throws java.security.cert.CertificateException {
        return checkServerTrusted(p0, p3, p4);
    }
    public boolean isSameTrustConfiguration(String p0, String p1) {
        return !(tm instanceof RootTrustManager root) || root.isSameTrustConfiguration(p0, p1);
    }
    public boolean isUserAddedCertificate(java.security.cert.X509Certificate p0) {
        return false;
    }

    /** Leaf first, each next certificate the issuer of the previous, ending at a trust anchor. */
    private List<X509Certificate> trustedChain(X509Certificate[] given) {
        List<X509Certificate> anchors = Arrays.asList(tm.getAcceptedIssuers());
        List<X509Certificate> pool = new ArrayList<>(Arrays.asList(given));
        pool.addAll(anchors);
        List<X509Certificate> chain = new ArrayList<>();
        X509Certificate cert = given[0];
        while (true) {
            chain.add(cert);
            if (anchors.contains(cert)) return chain;
            X509Certificate issuer = issuerOf(cert, pool, chain);
            // The trust manager accepted the chain, so a missing issuer is an anchor it doesn't
            // list through getAcceptedIssuers.
            if (issuer == null) return chain;
            cert = issuer;
        }
    }

    private static X509Certificate issuerOf(X509Certificate cert, List<X509Certificate> pool, List<X509Certificate> chain) {
        for (X509Certificate c : pool) {
            if (chain.contains(c) || !c.getSubjectX500Principal().equals(cert.getIssuerX500Principal())) continue;
            try {
                cert.verify(c.getPublicKey());
                return c;
            } catch (Exception e) {
                // Same name, different key: keep looking.
            }
        }
        return null;
    }
}
