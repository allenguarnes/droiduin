package droiduin.security;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.security.KeyStoreSpi;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Provider;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The {@code AndroidCAStore} key store: the system's trusted CA certificates, read-only, as
 * Android's conscrypt {@code TrustedCertificateKeyStoreSpi} offers them. Ours are the host's CA
 * bundle. Aliases follow Android's {@code system:<hash>.<n>}, where the hash is OpenSSL's
 * {@code X509_NAME_hash_old} of the subject (the file names under
 * {@code /system/etc/security/cacerts}). There are no user-added CAs.
 */
public final class CaStoreProvider extends Provider {
    /** Host CA bundles (PEM), by distribution. */
    private static final String[] BUNDLES = {
        "/etc/ssl/certs/ca-certificates.crt", // Debian, Arch, Alpine, Gentoo
        "/etc/pki/tls/certs/ca-bundle.crt", // Fedora, RHEL
        "/etc/ssl/ca-bundle.pem", // openSUSE
        "/etc/ssl/cert.pem", // others
    };

    /** Made by the JDK's provider list ({@code META-INF/droiduin/java.security}). */
    @droiduin.Internal
    public CaStoreProvider() {
        // Android registers AndroidCAStore under conscrypt's HarmonyJSSE provider.
        super("HarmonyJSSE", "1.0", "Android CA store (host CA bundle)");
        putService(new Service(this, "KeyStore", "AndroidCAStore", Spi.class.getName(), null,
                null) {
            @Override
            public Object newInstance(Object constructorParameter) {
                return new Spi();
            }
        });
    }

    /** The first host bundle that exists, or null. */
    private static Path bundle() {
        for (String b : BUNDLES) {
            Path p = Path.of(b);
            if (Files.isReadable(p)) {
                return p;
            }
        }
        return null;
    }

    /** OpenSSL's X509_NAME_hash_old: the first four bytes of MD5(DER subject), little-endian. */
    static String subjectHash(X509Certificate cert) {
        try {
            byte[] md5 = MessageDigest.getInstance("MD5")
                    .digest(cert.getSubjectX500Principal().getEncoded());
            return String.format("%08x",
                    ByteBuffer.wrap(md5, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static final class Spi extends KeyStoreSpi {
        private final Map<String, X509Certificate> certs = new LinkedHashMap<>();
        private Date created = new Date(0);

        @Override
        public void engineLoad(InputStream stream, char[] password)
                throws IOException, CertificateException {
            if (stream != null) {
                throw new IllegalArgumentException("AndroidCAStore takes no stream");
            }
            certs.clear();
            Path p = bundle();
            if (p == null) {
                return;
            }
            created = new Date(Files.getLastModifiedTime(p).toMillis());
            // Buffered: the JDK reads PEM a byte at a time (unbuffered, 10x slower: 190 ms).
            try (InputStream in = new BufferedInputStream(Files.newInputStream(p))) {
                for (Certificate c : CertificateFactory.getInstance("X.509")
                        .generateCertificates(in)) {
                    X509Certificate x = (X509Certificate) c;
                    String hash = subjectHash(x);
                    int n = 0;
                    while (certs.containsKey("system:" + hash + "." + n)) {
                        n++;
                    }
                    certs.put("system:" + hash + "." + n, x);
                }
            }
        }

        @Override
        public Certificate engineGetCertificate(String alias) {
            return certs.get(alias);
        }

        @Override
        public String engineGetCertificateAlias(Certificate cert) {
            for (Map.Entry<String, X509Certificate> e : certs.entrySet()) {
                if (e.getValue().equals(cert)) {
                    return e.getKey();
                }
            }
            return null;
        }

        @Override
        public Date engineGetCreationDate(String alias) {
            return certs.containsKey(alias) ? new Date(created.getTime()) : null;
        }

        @Override
        public Enumeration<String> engineAliases() {
            return Collections.enumeration(certs.keySet());
        }

        @Override
        public boolean engineContainsAlias(String alias) {
            return certs.containsKey(alias);
        }

        @Override
        public int engineSize() {
            return certs.size();
        }

        @Override
        public boolean engineIsCertificateEntry(String alias) {
            return certs.containsKey(alias);
        }

        @Override
        public boolean engineIsKeyEntry(String alias) {
            return false;
        }

        @Override
        public Key engineGetKey(String alias, char[] password) {
            return null;
        }

        @Override
        public Certificate[] engineGetCertificateChain(String alias) {
            return null;
        }

        @Override
        public void engineSetKeyEntry(String alias, Key key, char[] password,
                Certificate[] chain) {
            throw new UnsupportedOperationException("AndroidCAStore is read-only");
        }

        @Override
        public void engineSetKeyEntry(String alias, byte[] key, Certificate[] chain) {
            throw new UnsupportedOperationException("AndroidCAStore is read-only");
        }

        @Override
        public void engineSetCertificateEntry(String alias, Certificate cert) {
            throw new UnsupportedOperationException("AndroidCAStore is read-only");
        }

        @Override
        public void engineDeleteEntry(String alias) {
            throw new UnsupportedOperationException("AndroidCAStore is read-only");
        }

        @Override
        public void engineStore(OutputStream stream, char[] password) {
            throw new UnsupportedOperationException("AndroidCAStore is read-only");
        }
    }
}
