package com.example.system;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The Android Keystore as apps use it (Telegram's passcode key, EncryptedSharedPreferences):
 * an RSA pair generated under an alias with its self-signed certificate, OAEP through the JDK
 * cipher, an AES-GCM key (its nonce also given as a plain IvParameterSpec, as Android's
 * cipher takes it), entries read back from a fresh KeyStore, a key needing user
 * authentication refused (no secure lock screen), and a deletion.
 */
final class Keys {
    private Keys() {}

    static void log(android.content.Context context) throws Exception {
        KeyPairGenerator pairs = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
        String init;
        try {
            pairs.initialize(2048);
            init = "ok";
        } catch (IllegalArgumentException e) {
            init = "IllegalArgument";
        }
        pairs.initialize(new KeyGenParameterSpec.Builder("rsa",
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .build());
        pairs.generateKeyPair();

        KeyGenerator secrets = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        secrets.init(new KeyGenParameterSpec.Builder("aes",
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        secrets.generateKey();

        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        X509Certificate cert = (X509Certificate) ks.getCertificate("rsa");
        Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        rsa.init(Cipher.ENCRYPT_MODE, cert.getPublicKey());
        byte[] sealed = rsa.doFinal("pin".getBytes("UTF-8"));
        rsa.init(Cipher.DECRYPT_MODE, (PrivateKey) ks.getKey("rsa", null));
        String opened = new String(rsa.doFinal(sealed), "UTF-8");

        SecretKey aes = ((KeyStore.SecretKeyEntry) ks.getEntry("aes", null)).getSecretKey();
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE, aes);
        byte[] iv = gcm.getIV();
        byte[] box = gcm.doFinal("note".getBytes("UTF-8"));
        gcm.init(Cipher.DECRYPT_MODE, aes, new GCMParameterSpec(128, iv));
        String note = new String(gcm.doFinal(box), "UTF-8");
        // The nonce as a plain IvParameterSpec, as Conscrypt takes it (a 128-bit tag).
        gcm.init(Cipher.DECRYPT_MODE, aes, new javax.crypto.spec.IvParameterSpec(iv));
        String plainIv = new String(gcm.doFinal(box), "UTF-8");

        String auth;
        try {
            pairs.initialize(new KeyGenParameterSpec.Builder("auth", KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(true)
                    .build());
            auth = "ok";
        } catch (java.security.InvalidAlgorithmParameterException e) {
            auth = "InvalidAlgorithmParameter";
        }
        String stream;
        try {
            ks.store(new java.io.ByteArrayOutputStream(), null);
            stream = "ok";
        } catch (UnsupportedOperationException e) {
            stream = "Unsupported";
        }
        ks.deleteEntry("rsa");
        KeyStore again = KeyStore.getInstance("AndroidKeyStore");
        again.load(null);
        Log.d(MainActivity.TAG, "keystore init=" + init + " subject="
                + cert.getSubjectX500Principal().getName() + " serial=" + cert.getSerialNumber()
                + " rsa=" + opened + " aes=" + aes.getAlgorithm() + "," + note + ",iv"
                + iv.length + "," + plainIv + " auth=" + auth + " store=" + stream + " aliases="
                + java.util.Collections.list(again.aliases()) + " deleted="
                + !again.containsAlias("rsa"));
        again.deleteEntry("aes");
        caStore();
        platformTls();
        legacy(context);
    }

    /**
     * The deprecated KeyPairGeneratorSpec (Instagram, Ghost Commander): its key type overrides
     * the generator's algorithm, its subject and serial name the certificate, and the pair signs.
     */
    @SuppressWarnings("deprecation")
    private static void legacy(android.content.Context context) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
        g.initialize(new android.security.KeyPairGeneratorSpec.Builder(context)
                .setAlias("legacy").setKeyType("EC")
                .setSubject(new javax.security.auth.x500.X500Principal("CN=legacy"))
                .setSerialNumber(java.math.BigInteger.valueOf(7))
                .setStartDate(new java.util.Date(0))
                .setEndDate(new java.util.Date(4102444800000L)).build());
        java.security.KeyPair pair = g.generateKeyPair();
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        X509Certificate cert = (X509Certificate) ks.getCertificate("legacy");
        java.security.Signature s = java.security.Signature.getInstance("SHA256withECDSA");
        s.initSign((PrivateKey) ks.getKey("legacy", null));
        s.update(new byte[] {1, 2});
        byte[] sig = s.sign();
        s.initVerify(cert.getPublicKey());
        s.update(new byte[] {1, 2});
        Log.d(MainActivity.TAG, "keystore legacy type=" + pair.getPublic().getAlgorithm()
                + " subject=" + cert.getSubjectX500Principal().getName() + " serial="
                + cert.getSerialNumber() + " verify=" + s.verify(sig));
        ks.deleteEntry("legacy");
    }

    /**
     * The platform TLS provider, as libraries find it (grpc-okhttp: by class name among the
     * providers): its contexts make sockets and engines; the default context stays SunJSSE's.
     */
    private static void platformTls() throws Exception {
        java.security.Provider p = java.security.Security.getProvider("AndroidOpenSSL");
        javax.net.ssl.SSLContext tls = javax.net.ssl.SSLContext.getInstance("TLS", p);
        tls.init(null, null, null);
        Object socket = javax.net.ssl.SSLContext.getInstance("Default", p).getSocketFactory()
                .createSocket();
        Log.d(MainActivity.TAG, "platformTls " + p.getClass().getName() + " engine="
                + (tls.createSSLEngine() != null) + " socket="
                + (socket instanceof javax.net.ssl.SSLSocket) + " default="
                + javax.net.ssl.SSLContext.getDefault().getProvider().getName());
    }

    /**
     * AndroidCAStore, the system CA certificates (the host's bundle here), read-only: every
     * alias is system:<OpenSSL subject hash>.<n> naming a trusted certificate entry.
     */
    private static void caStore() throws Exception {
        KeyStore ca = KeyStore.getInstance("AndroidCAStore");
        ca.load(null);
        boolean named = true;
        for (String alias : java.util.Collections.list(ca.aliases())) {
            named &= alias.matches("system:[0-9a-f]{8}\\.[0-9]+") && ca.isCertificateEntry(alias)
                    && ca.getCertificate(alias) instanceof X509Certificate;
        }
        String first = ca.aliases().nextElement();
        String set;
        try {
            ca.setCertificateEntry("user:x", ca.getCertificate(first));
            set = "ok";
        } catch (UnsupportedOperationException e) {
            set = "Unsupported";
        }
        Log.d(MainActivity.TAG, "caStore some=" + (ca.size() > 10) + " named=" + named
                + " back=" + first.equals(ca.getCertificateAlias(ca.getCertificate(first)))
                + " set=" + set);
    }
}
