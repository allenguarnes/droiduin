import android.security.net.config.CertificateSource;
import android.security.net.config.CertificatesEntryRef;
import android.security.net.config.NetworkSecurityConfig;
import android.security.net.config.NetworkSecurityTrustManager;
import android.security.net.config.Pin;
import android.security.net.config.PinSet;
import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.Security;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Certificate pinning (the network security config's pin-set) checks a chain that really
 * leads from the server's certificate to a trust anchor. Two trusted roots: A, with the pinned
 * intermediate A1, and B, with an intermediate B1 that issued a certificate for the pinned
 * host it shouldn't have (the case pinning exists for). The server presents B1's certificate
 * with A1's beside it: the validator accepts it through B, and the pins must fail, as the
 * pinned key is no link of that chain. A1's own certificate passes. Certificates are made
 * with keytool (EC keys).
 */
public class PinningTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static File dir;

    static void keytool(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(new File(System.getProperty("java.home"), "bin/keytool").getPath());
        command.addAll(Arrays.asList("-keystore", new File(dir, "ks.p12").getPath(),
                "-storepass", "password", "-noprompt"));
        command.addAll(Arrays.asList(args));
        Process p = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(new File(dir, "keytool.log")).start();
        check(p.waitFor() == 0, "keytool " + Arrays.toString(args) + ": "
                + Files.readString(new File(dir, "keytool.log").toPath()));
    }

    static void key(String alias, String... ext) throws Exception {
        List<String> args = new ArrayList<>(Arrays.asList("-genkeypair", "-alias", alias,
                "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=" + alias,
                "-validity", "2"));
        for (String e : ext) {
            args.add("-ext");
            args.add(e);
        }
        keytool(args.toArray(new String[0]));
    }

    /** {@code alias}'s key certified by {@code issuer}. */
    static X509Certificate issue(String alias, String issuer, String... ext) throws Exception {
        File req = new File(dir, alias + ".csr");
        File cert = new File(dir, alias + ".pem");
        keytool("-certreq", "-alias", alias, "-file", req.getPath());
        List<String> args = new ArrayList<>(Arrays.asList("-gencert", "-alias", issuer,
                "-infile", req.getPath(), "-outfile", cert.getPath(), "-validity", "2"));
        for (String e : ext) {
            args.add("-ext");
            args.add(e);
        }
        keytool(args.toArray(new String[0]));
        return read(cert);
    }

    static X509Certificate root(String alias) throws Exception {
        key(alias, "bc:c");
        File cert = new File(dir, alias + ".pem");
        keytool("-exportcert", "-rfc", "-alias", alias, "-file", cert.getPath());
        return read(cert);
    }

    static X509Certificate read(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            return (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(in);
        }
    }

    /** Trusts exactly {@code roots}. */
    static final class Roots implements CertificateSource {
        final Set<X509Certificate> roots;

        Roots(X509Certificate... roots) {
            this.roots = new HashSet<>(Arrays.asList(roots));
        }

        @Override
        public Set<X509Certificate> getCertificates() {
            return roots;
        }

        @Override
        public X509Certificate findBySubjectAndPublicKey(X509Certificate cert) {
            for (X509Certificate r : roots) {
                if (r.getSubjectX500Principal().equals(cert.getSubjectX500Principal())
                        && r.getPublicKey().equals(cert.getPublicKey())) {
                    return r;
                }
            }
            return null;
        }

        @Override
        public X509Certificate findByIssuerAndSignature(X509Certificate cert) {
            Set<X509Certificate> all = findAllByIssuerAndSignature(cert);
            return all.isEmpty() ? null : all.iterator().next();
        }

        @Override
        public Set<X509Certificate> findAllByIssuerAndSignature(X509Certificate cert) {
            Set<X509Certificate> found = new HashSet<>();
            for (X509Certificate r : roots) {
                try {
                    if (r.getSubjectX500Principal().equals(cert.getIssuerX500Principal())) {
                        cert.verify(r.getPublicKey());
                        found.add(r);
                    }
                } catch (Exception e) {
                    // Not its issuer.
                }
            }
            return found;
        }
    }

    public static void main(String[] args) throws Exception {
        Security.addProvider(new droiduin.security.TrustProvider());
        dir = Files.createTempDirectory("pinning").toFile();
        X509Certificate rootA = root("rootA");
        X509Certificate rootB = root("rootB");
        key("a1");
        X509Certificate a1 = issue("a1", "rootA", "bc:c");
        key("b1");
        X509Certificate b1 = issue("b1", "rootB", "bc:c");
        key("good");
        X509Certificate good = issue("good", "a1", "san=dns:pinned.test");
        key("forged");
        X509Certificate forged = issue("forged", "b1", "san=dns:pinned.test");

        byte[] pinned = MessageDigest.getInstance("SHA-256")
                .digest(a1.getPublicKey().getEncoded());
        NetworkSecurityConfig config = new NetworkSecurityConfig.Builder()
                .addCertificatesEntryRef(new CertificatesEntryRef(new Roots(rootA, rootB), false))
                .setPinSet(new PinSet(Set.of(new Pin("SHA-256", pinned)), Long.MAX_VALUE))
                .build();
        NetworkSecurityTrustManager tm = new NetworkSecurityTrustManager(config);

        List<X509Certificate> chain = tm.checkServerTrusted(
                new X509Certificate[] {good, a1}, "ECDHE_ECDSA", "pinned.test");
        check(chain.equals(Arrays.asList(good, a1, rootA)), "the pinned chain: " + chain);
        // The pinned intermediate presented beside a chain it is no link of.
        for (X509Certificate[] presented : new X509Certificate[][] {
                {forged, a1, b1}, {forged, b1, a1}, {forged, b1}}) {
            try {
                tm.checkServerTrusted(presented, "ECDHE_ECDSA", "pinned.test");
                throw new AssertionError("pins passed for " + presented[0].getSubjectX500Principal()
                        + " with " + presented.length + " certificates");
            } catch (CertificateException e) {
                check(e.getMessage().contains("Pin verification failed"),
                        "the forged chain fails the pins, not validation: " + e);
            }
        }
        for (File f : dir.listFiles()) {
            f.delete();
        }
        dir.delete();
        System.out.println("ok: pinning checks the chain that leads to the anchor");
    }
}
