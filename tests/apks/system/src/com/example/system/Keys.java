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
        wrapped();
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
     * Secure key import (WrappedKeyEntry), wrapped as a server does it (CTS
     * ImportWrappedKeyTest): an AES-256 transport key sealed with the keystore's RSA wrapping key
     * (OAEP SHA-256, MGF1 SHA-1), the key AES-GCM-encrypted with the KeyDescription as associated
     * data. An AES key and an EC private key (its certificate's public key derived) import and
     * work; a changed tag and a missing wrapping key fail with KeyMint's codes.
     */
    private static void wrapped() throws Exception {
        KeyPairGenerator pairs = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
        pairs.initialize(new KeyGenParameterSpec.Builder("wrapping",
                KeyProperties.PURPOSE_WRAP_KEY)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .build());
        java.security.PublicKey wrappingPub = pairs.generateKeyPair().getPublic();
        KeyGenParameterSpec unwrap = new KeyGenParameterSpec.Builder("wrapping",
                KeyProperties.PURPOSE_WRAP_KEY).setDigests(KeyProperties.DIGEST_SHA256).build();
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);

        byte[] aesKey = new byte[32];
        new java.security.SecureRandom().nextBytes(aesKey);
        // purpose {ENCRYPT, DECRYPT}, AES, 256 bits, GCM, no padding, no user auth ([503]).
        byte[] aesAuths = tlv(0x30, tlv(0xa1, tlv(0x31, tlv(2, 0), tlv(2, 1))),
                tlv(0xa2, tlv(2, 32)), tlv(0xa3, tlv(2, 1, 0)), tlv(0xa4, tlv(0x31, tlv(2, 32))),
                tlv(0xa6, tlv(0x31, tlv(2, 1))), new byte[] {(byte) 0xbf, (byte) 0x83, 0x77, 2,
                        5, 0});
        ks.setEntry("imported", new android.security.keystore.WrappedKeyEntry(
                wrap(wrappingPub, 3, aesAuths, aesKey, false), "wrapping",
                "RSA/ECB/OAEPPadding", unwrap), null);
        SecretKey imported = ((KeyStore.SecretKeyEntry) ks.getEntry("imported", null))
                .getSecretKey();
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE, imported);
        byte[] box = gcm.doFinal("w".getBytes("UTF-8"));
        gcm.init(Cipher.DECRYPT_MODE, new javax.crypto.spec.SecretKeySpec(aesKey, "AES"),
                new GCMParameterSpec(128, gcm.getIV()));
        String aes = imported.getAlgorithm() + "," + new String(gcm.doFinal(box), "UTF-8");

        KeyPairGenerator ecGen = KeyPairGenerator.getInstance("EC");
        ecGen.initialize(256);
        java.security.KeyPair ec = ecGen.generateKeyPair();
        byte[] ecAuths = tlv(0x30, tlv(0xa1, tlv(0x31, tlv(2, 2))), tlv(0xa2, tlv(2, 3)),
                tlv(0xa5, tlv(0x31, tlv(2, 4))));
        ks.setEntry("importedEc", new android.security.keystore.WrappedKeyEntry(
                wrap(wrappingPub, 1, ecAuths, ec.getPrivate().getEncoded(), false), "wrapping",
                "RSA/ECB/OAEPPadding", unwrap), null);
        X509Certificate ecCert = (X509Certificate) ks.getCertificate("importedEc");
        String ecResult = ks.getKey("importedEc", null).getAlgorithm() + ","
                + ecCert.getPublicKey().equals(ec.getPublic()) + ","
                + ecCert.getSubjectX500Principal().getName();

        String tampered;
        try {
            ks.setEntry("bad", new android.security.keystore.WrappedKeyEntry(
                    wrap(wrappingPub, 3, aesAuths, aesKey, true), "wrapping",
                    "RSA/ECB/OAEPPadding", unwrap), null);
            tampered = "ok";
        } catch (java.security.KeyStoreException e) {
            tampered = e.getMessage();
        }
        String missing;
        try {
            ks.setEntry("bad", new android.security.keystore.WrappedKeyEntry(
                    wrap(wrappingPub, 3, aesAuths, aesKey, false), "nowhere",
                    "RSA/ECB/OAEPPadding", unwrap), null);
            missing = "ok";
        } catch (java.security.KeyStoreException e) {
            missing = e.getMessage();
        }
        Log.d(MainActivity.TAG, "keystore wrapped aes=" + aes + " ec=" + ecResult
                + " tampered=" + tampered + " missing=" + missing + " bad="
                + ks.containsAlias("bad"));
        ks.deleteEntry("imported");
        ks.deleteEntry("importedEc");
        ks.deleteEntry("wrapping");
    }

    /** A SecureKeyWrapper for {@code key} (format 1 PKCS#8, 3 raw), its tag broken on request. */
    private static byte[] wrap(java.security.PublicKey wrappingKey, int format, byte[] auths,
            byte[] key, boolean breakTag) throws Exception {
        byte[] transport = new byte[32];
        byte[] iv = new byte[12];
        java.security.SecureRandom random = new java.security.SecureRandom();
        random.nextBytes(transport);
        random.nextBytes(iv);
        Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPPadding");
        rsa.init(Cipher.ENCRYPT_MODE, wrappingKey, new javax.crypto.spec.OAEPParameterSpec(
                "SHA-256", "MGF1", java.security.spec.MGF1ParameterSpec.SHA1,
                javax.crypto.spec.PSource.PSpecified.DEFAULT));
        byte[] sealedTransport = rsa.doFinal(transport);
        byte[] description = tlv(0x30, tlv(2, format), auths);
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(transport, "AES"),
                new GCMParameterSpec(128, iv));
        gcm.updateAAD(description);
        byte[] sealed = gcm.doFinal(key);
        byte[] body = java.util.Arrays.copyOf(sealed, sealed.length - 16);
        byte[] tag = java.util.Arrays.copyOfRange(sealed, sealed.length - 16, sealed.length);
        if (breakTag) tag[0] ^= 1;
        return tlv(0x30, tlv(2, 0), tlv(4, sealedTransport), tlv(4, iv), description,
                tlv(4, body), tlv(4, tag));
    }

    /** A DER element with a small-integer or concatenated body. */
    private static byte[] tlv(int tag, int... bytes) {
        byte[] body = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) body[i] = (byte) bytes[i];
        return tlv(tag, new byte[][] {body});
    }

    private static byte[] tlv(int tag, byte[]... parts) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int length = 0;
        for (byte[] part : parts) length += part.length;
        out.write(tag);
        if (length < 0x80) {
            out.write(length);
        } else if (length < 0x100) {
            out.write(0x81);
            out.write(length);
        } else {
            out.write(0x82);
            out.write(length >> 8);
            out.write(length);
        }
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }

    /**
     * The platform TLS provider, as libraries find it (grpc-okhttp: by class name among the
     * providers): its contexts make sockets and engines; the default context is its own.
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
