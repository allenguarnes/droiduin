import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.Key;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Security;
import java.security.Signature;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Collections;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * The {@code BKS} key store of Android's {@code BC} provider, under the provider list and
 * default type Droiduin runs apps with: an empty store, stores Bouncy Castle itself wrote
 * (version 2 with a trusted certificate and a sealed EC key entry, version 1 with a
 * certificate), wrong passwords refused, and a store written and read back.
 *
 * <p>Fixtures, made with bcprov-jdk18on 1.78.1 (Maven Central) on the class path:
 * {@code V2}: {@code keytool -storetype BKS -providerpath bcprov.jar -providerclass
 * org.bouncycastle.jce.provider.BouncyCastleProvider -keystore v2.bks -storepass storepass}
 * with {@code -genkeypair -alias key -keyalg EC -groupname secp256r1 -dname CN=key -keypass
 * keypass -validity 36500}, then {@code -importcert -alias ca} of an EC certificate for CN=ca
 * (made by keytool in a PKCS12 store). {@code V1}: that CN=ca certificate alone, stored with
 * password {@code storepass} by {@code new BcKeyStoreSpi.Version1()} (run with
 * {@code -Dorg.bouncycastle.bks.enable_v1=true}). Base64 of the files.
 */
public class BksTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static final char[] STOREPASS = "storepass".toCharArray();

    static final String V2 = ""
            + "AAAAAgAAABSwj/OhiS/t7b/6mYojlxL9415xKAAABf0BAAJjYQAAAaIo3mZAAAAAAAAFWC41MDkAAAE1MIIBMTCB"
            + "2aADAgECAgh8TBx+iIb5hjAKBggqhkjOPQQDAzANMQswCQYDVQQDEwJjYTAgFw0yNjExMjkxOTUzMTJaGA8yMTI2"
            + "MTEwNTE5NTMxMlowDTELMAkGA1UEAxMCY2EwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAAScaQMcZW4vzNoWJk5b"
            + "d245BGNgYHvAHIj+V1DOH8/xwI3FY6rnpQ1lLFo2nF8zoE7v+teuwZ89ZIigiJrEAMIWoyEwHzAdBgNVHQ4EFgQU"
            + "iaOFzvC/aNlaS74advdqGk9qF7cwCgYIKoZIzj0EAwMDRwAwRAIgFd1zUf1Ias1V2VcJVBiLyTPfhZhAJK8rDTSv"
            + "zH5IPz0CIDnzrBSYwI0m3NTPDvyt9KZ1vtsXTcYXcJDuqlmpE6A1BAADa2V5AAABoijeYzMAAAABAAVYLjUwOQAA"
            + "ATcwggEzMIHboAMCAQICCFuwUQxEoHT5MAoGCCqGSM49BAMDMA4xDDAKBgNVBAMTA2tleTAgFw0yNjExMjkxOTUz"
            + "MTJaGA8yMTI2MTEwNTE5NTMxMlowDjEMMAoGA1UEAxMDa2V5MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEmEIS"
            + "RXETtyibpGNCue3NDAwBEtJJAblpOdMfb9XpB7pFB8ZSMiZhRXoY3yIaR3ar1Tl01QLlsuW7Lo4GBMYTPqMhMB8w"
            + "HQYDVR0OBBYEFLVTbQCrs6PxMr0DzwzbvQdGy6V3MAoGCCqGSM49BAMDA0cAMEQCIDH1Pv4p5qh+YmrtZNj9PMYm"
            + "4Z94ro+PaJgcLOvPdc+DAiA2MXM4B+6fwCEOSOUORqktMYo9pYIMVs6peKF/fm3a4AAAAHQAAAAUCZiFtHUlTZBa"
            + "JLWlohvc4I5WxvwAAAZ5ujNht/HRSVQKESMKd7ekXQOwkHmfPOjWB/oUG7bSYRU7hkwEVAyiAWXKy8a2L70dafuW"
            + "+0k1ndfd/6zWIxES+NTvlFgkhZ4sbQ31rtGAjKaH75TAqPWp2QCEC/5e9bxEdi2vOUfBm08gkUaJ0Q=="            ;

    static final String V1 = ""
            + "AAAAAQAAABSJikhJgK+l+598cr59CF+LFAVPlAAAB/YBAAJjYQAAAaIo3q//AAAAAAAFWC41MDkAAAE1MIIBMTCB"
            + "2aADAgECAgh8TBx+iIb5hjAKBggqhkjOPQQDAzANMQswCQYDVQQDEwJjYTAgFw0yNjExMjkxOTUzMTJaGA8yMTI2"
            + "MTEwNTE5NTMxMlowDTELMAkGA1UEAxMCY2EwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAAScaQMcZW4vzNoWJk5b"
            + "d245BGNgYHvAHIj+V1DOH8/xwI3FY6rnpQ1lLFo2nF8zoE7v+teuwZ89ZIigiJrEAMIWoyEwHzAdBgNVHQ4EFgQU"
            + "iaOFzvC/aNlaS74advdqGk9qF7cwCgYIKoZIzj0EAwMDRwAwRAIgFd1zUf1Ias1V2VcJVBiLyTPfhZhAJK8rDTSv"
            + "zH5IPz0CIDnzrBSYwI0m3NTPDvyt9KZ1vtsXTcYXcJDuqlmpE6A1AABQJlS3MZAr/0rUEcZ7SSeIBJl0"            ;

    static KeyStore load(String base64, char[] password) throws Exception {
        KeyStore store = KeyStore.getInstance("BKS");
        store.load(new ByteArrayInputStream(Base64.getDecoder().decode(base64)), password);
        return store;
    }

    static String cn(Certificate c) {
        return ((X509Certificate) c).getSubjectX500Principal().getName();
    }

    static boolean refused(String base64, char[] password) throws Exception {
        try {
            load(base64, password);
            return false;
        } catch (IOException e) {
            return e.getMessage().contains("integrity");
        }
    }

    /** The key signs what its certificate's public key verifies. */
    static boolean pairs(PrivateKey key, Certificate cert) throws Exception {
        byte[] data = "droiduin".getBytes();
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(key);
        s.update(data);
        byte[] sig = s.sign();
        s.initVerify(cert.getPublicKey());
        s.update(data);
        return s.verify(sig);
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.security.properties",
                BksTest.class.getResource("/META-INF/droiduin/java.security").toString());
        check(KeyStore.getDefaultType().equals("BKS"), "default type " + KeyStore.getDefaultType());
        check(Security.getProvider("BC") != null, "no BC provider");

        KeyStore empty = KeyStore.getInstance(KeyStore.getDefaultType());
        check(empty.getProvider().getName().equals("BC"), "BKS from " + empty.getProvider());
        empty.load(null, null);
        check(empty.size() == 0, "empty store has " + empty.size());

        KeyStore v2 = load(V2, STOREPASS);
        check(v2.size() == 2, "v2 entries " + Collections.list(v2.aliases()));
        check(v2.isCertificateEntry("ca") && cn(v2.getCertificate("ca")).equals("CN=ca"), "v2 ca");
        check(v2.isKeyEntry("key") && v2.getCertificateChain("key").length == 1, "v2 key entry");
        Key key = v2.getKey("key", "keypass".toCharArray());
        check(key instanceof PrivateKey && key.getAlgorithm().equals("EC"), "v2 key " + key);
        check(pairs((PrivateKey) key, v2.getCertificate("key")), "v2 key doesn't match its cert");
        check(v2.getCertificateAlias(v2.getCertificate("ca")).equals("ca"), "certificate alias");
        try {
            v2.getKey("key", "wrong".toCharArray());
            check(false, "wrong key password accepted");
        } catch (UnrecoverableKeyException expected) {
        }
        check(refused(V2, "wrong".toCharArray()), "v2 wrong store password accepted");
        check(load(V2, null).size() == 2, "v2 without a password (no integrity check)");

        KeyStore v1 = load(V1, STOREPASS);
        check(v1.size() == 1 && cn(v1.getCertificate("ca")).equals("CN=ca"), "v1 ca");
        check(refused(V1, "wrong".toCharArray()), "v1 wrong store password accepted");

        // Written and read back: a trusted certificate, a sealed private key with its chain and
        // a sealed secret key.
        KeyStore out = KeyStore.getInstance("BKS");
        out.load(null, null);
        out.setCertificateEntry("ca", v2.getCertificate("ca"));
        out.setKeyEntry("key", key, "kp".toCharArray(), v2.getCertificateChain("key"));
        byte[] aes = new byte[16];
        aes[3] = 7;
        out.setKeyEntry("aes", new SecretKeySpec(aes, "AES"), "sp".toCharArray(), null);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        out.store(bytes, "pw".toCharArray());
        String written = Base64.getEncoder().encodeToString(bytes.toByteArray());
        KeyStore back = load(written, "pw".toCharArray());
        check(back.size() == 3, "read back " + Collections.list(back.aliases()));
        check(back.getCertificate("ca").equals(v2.getCertificate("ca")), "read back ca");
        check(pairs((PrivateKey) back.getKey("key", "kp".toCharArray()),
                back.getCertificate("key")), "read back key");
        Key secret = back.getKey("aes", "sp".toCharArray());
        check(secret.getAlgorithm().equals("AES")
                && java.util.Arrays.equals(secret.getEncoded(), aes), "read back secret");
        check(refused(written, "nope".toCharArray()), "written store: wrong password accepted");

        // A BKS store of CAs is what apps hand their trust manager factory.
        TrustManagerFactory tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init(v1);
        X509TrustManager tm = (X509TrustManager) tmf.getTrustManagers()[0];
        check(tm.getAcceptedIssuers().length == 1, "trust manager issuers");
        System.out.println("ok BksTest");
    }
}
