package droiduin.security;

import android.security.keystore.KeyProperties;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyException;
import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The app's Android Keystore: the keys and certificates it generated or imported under an
 * alias, kept in {@code <data dir>/.droiduin_keystore} (mode 0600, so clearing the app's data
 * drops them, as on Android). Android keeps such keys in secure hardware and never hands out
 * their material; here they are ordinary JCA keys, and the JDK's providers run the ciphers and
 * signatures on them. The file is sealed with a key of the app's own in the desktop's keyring
 * ({@link HostKey}); without a keyring only its mode and the sandbox protect it. Every process
 * of the app shares the file: a change made by another process is read back at the next access.
 *
 * <p>Sealed file: magic {@code DKS2}, a random 12-byte IV, then the plain format below under
 * AES-256-GCM (128-bit tag, the magic as associated data). A plain file is sealed when it is
 * next written with a key at hand. A sealed file that can't be opened (no key, the wrong one, a
 * damaged file) stays untouched: every access throws {@link java.security.ProviderException},
 * since starting empty would overwrite keys that the right keyring still opens.
 *
 * <p>Plain file (big-endian): magic {@code DKS1}, entry count, then per entry: alias (UTF),
 * kind (1 private key, 2 secret key, 3 trusted certificate), creation time (ms), key
 * algorithm (UTF, empty for a certificate), key bytes (int length + PKCS#8 or raw bytes) and
 * the certificate chain (count, then each X.509 DER with its length). After the entries: magic
 * {@code PURP} and each entry's purposes, in the same order. Files written before purposes were
 * kept end without that part; their keys are authorized for any purpose. Then magic
 * {@code LIMS} and each key's {@link KeyLimits}, in the same order (nothing for a certificate);
 * keys of files written before that report no limits. Then magic {@code AUTH} and the user
 * authentication each key requires, likewise; keys of files written before that require none.
 */
final class Keystore {
    static final int PRIVATE = 1;
    static final int SECRET = 2;
    static final int CERTIFICATE = 3;

    /** Purposes of a key stored before they were kept: every purpose bit. */
    static final int ANY_PURPOSE = -1;

    private static final int MAGIC = 0x444b5331; // "DKS1"
    private static final byte[] SEALED_MAGIC = {'D', 'K', 'S', '2'};
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int PURPOSES_MAGIC = 0x50555250; // "PURP"
    private static final int LIMITS_MAGIC = 0x4c494d53; // "LIMS"
    private static final int AUTH_MAGIC = 0x41555448; // "AUTH"

    /**
     * One alias's entry; the key is null for a trusted certificate. {@code purposes} are the
     * {@code KeyProperties.PURPOSE_*} bits the key is authorized for (0 for a certificate).
     * Only key import ({@link WrappedKeyImport}) and this provider's key agreement
     * ({@link AuthBoundCrypto.Ecdh}) check them: the JDK's ciphers don't.
     * {@code limits} is null for a certificate. {@code key} is the JDK's key, for the store's
     * own use; apps get {@link #handle}.
     */
    record Entry(int kind, long created, Key key, Certificate[] chain, int purposes,
            KeyLimits limits) {
        /** The key as apps get it: without its material when it needs user authentication. */
        Key handle() {
            return AuthBoundKey.handle(key, limits);
        }
    }

    /**
     * The key that seals the file, from the desktop's keyring: `droiduin run` gets it outside
     * the sandbox and the app's processes inherit it in memory (crates/droiduin/src/
     * keystore_key.rs). A class of its own, so only apps that use the Keystore load it.
     */
    private static final class HostKey {
        static {
            droiduin.Native.bind(HostKey.class);
        }

        private static native byte[] nGet();

        /** The 32-byte key, or null without a keyring (or outside Droiduin's runtime). */
        static byte[] get() {
            try {
                return nGet();
            } catch (UnsatisfiedLinkError e) {
                return null; // plain-JVM unit tests
            }
        }
    }

    private static Keystore sInstance;

    private final File mFile;
    private final LinkedHashMap<String, Entry> mEntries = new LinkedHashMap<>();
    private long mStamp = Long.MIN_VALUE;
    private SecretKeySpec mSealingKey;
    private boolean mSealingKeyRead;

    private Keystore(File file) {
        mFile = file;
    }

    /** A store sealed with {@code sealingKey} (32 bytes; null: not sealed), for tests. */
    private Keystore(File file, byte[] sealingKey) {
        mFile = file;
        setSealingKey(sealingKey);
    }

    static synchronized void init(File dataDir) {
        sInstance = new Keystore(new File(dataDir, ".droiduin_keystore"));
    }

    /** The process's keystore; throws before {@link #init}. */
    static synchronized Keystore get() {
        if (sInstance == null) throw new IllegalStateException("Android Keystore not initialized");
        return sInstance;
    }

    synchronized Entry entry(String alias) {
        refresh();
        return mEntries.get(alias);
    }

    /** What Android reports about {@code key}, or null when it isn't a key of this store. */
    synchronized android.security.keystore.KeyInfo info(Key key) {
        refresh();
        for (java.util.Map.Entry<String, Entry> e : mEntries.entrySet()) {
            Entry entry = e.getValue();
            if (key.equals(entry.handle())) return entry.limits().info(e.getKey(), entry);
        }
        return null;
    }

    synchronized List<String> aliases() {
        refresh();
        return new ArrayList<>(mEntries.keySet());
    }

    synchronized void put(String alias, Entry entry) {
        refresh();
        mEntries.put(alias, entry);
        save();
    }

    synchronized boolean remove(String alias) {
        refresh();
        if (mEntries.remove(alias) == null) return false;
        save();
        return true;
    }

    /** The file's identity: its modification time and size, or none without the file. */
    private long stamp() {
        return mFile.isFile() ? mFile.lastModified() * 31 + mFile.length() : -1;
    }

    private void setSealingKey(byte[] key) {
        mSealingKey = key != null ? new SecretKeySpec(key, "AES") : null;
        mSealingKeyRead = true;
    }

    /** The key that seals the file, or null: the file is written plain. */
    private SecretKeySpec sealingKey() {
        if (!mSealingKeyRead) {
            byte[] key = HostKey.get();
            setSealingKey(key);
            if (key != null) Arrays.fill(key, (byte) 0);
        }
        return mSealingKey;
    }

    private static boolean isSealed(byte[] file) {
        return file.length >= SEALED_MAGIC.length
                && Arrays.equals(file, 0, SEALED_MAGIC.length, SEALED_MAGIC, 0,
                        SEALED_MAGIC.length);
    }

    /** {@code plain} as a sealed file. */
    private static byte[] seal(SecretKeySpec key, byte[] plain) throws GeneralSecurityException {
        byte[] iv = new byte[IV_BYTES];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(SEALED_MAGIC);
        byte[] box = cipher.doFinal(plain);
        byte[] file = Arrays.copyOf(SEALED_MAGIC, SEALED_MAGIC.length + IV_BYTES + box.length);
        System.arraycopy(iv, 0, file, SEALED_MAGIC.length, IV_BYTES);
        System.arraycopy(box, 0, file, SEALED_MAGIC.length + IV_BYTES, box.length);
        return file;
    }

    /** The plain content of sealed {@code file}; throws when {@code key} doesn't open it. */
    private static byte[] unseal(SecretKeySpec key, byte[] file) throws GeneralSecurityException {
        if (key == null) throw new KeyException("its key is not available from the keyring");
        int start = SEALED_MAGIC.length + IV_BYTES;
        if (file.length < start + TAG_BITS / 8) throw new KeyException("the file is cut short");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(TAG_BITS, file, SEALED_MAGIC.length, IV_BYTES));
        cipher.updateAAD(SEALED_MAGIC);
        return cipher.doFinal(file, start, file.length - start);
    }

    /** Reads the file again when another process (or nothing yet) wrote it. */
    private void refresh() {
        long stamp = stamp();
        if (stamp == mStamp) return;
        mEntries.clear();
        mStamp = stamp;
        if (stamp == -1) return;
        byte[] content;
        try {
            content = Files.readAllBytes(mFile.toPath());
            if (isSealed(content)) content = unseal(sealingKey(), content);
        } catch (IOException | GeneralSecurityException e) {
            // Not read: the next access tries again instead of finding an empty store.
            mStamp = Long.MIN_VALUE;
            throw new java.security.ProviderException("Cannot open " + mFile, e);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(content))) {
            if (in.readInt() != MAGIC) throw new IOException("not a keystore file");
            CertificateFactory x509 = CertificateFactory.getInstance("X.509");
            for (int n = in.readInt(); n > 0; n--) {
                String alias = in.readUTF();
                int kind = in.readByte();
                long created = in.readLong();
                String algorithm = in.readUTF();
                byte[] material = new byte[in.readInt()];
                in.readFully(material);
                Certificate[] chain = new Certificate[in.readInt()];
                for (int i = 0; i < chain.length; i++) {
                    byte[] der = new byte[in.readInt()];
                    in.readFully(der);
                    chain[i] = x509.generateCertificate(new ByteArrayInputStream(der));
                }
                Key key = switch (kind) {
                    case PRIVATE -> KeyFactory.getInstance(algorithm)
                            .generatePrivate(new PKCS8EncodedKeySpec(material));
                    case SECRET -> new SecretKeySpec(material, algorithm);
                    default -> null;
                };
                mEntries.put(alias, new Entry(kind, created, key, chain, ANY_PURPOSE,
                        key != null ? KeyLimits.any(algorithm, KeyProperties.ORIGIN_UNKNOWN)
                                : null));
            }
            if (in.available() > 0) {
                if (in.readInt() != PURPOSES_MAGIC) throw new IOException("bad purposes");
                for (java.util.Map.Entry<String, Entry> e : mEntries.entrySet()) {
                    Entry entry = e.getValue();
                    e.setValue(new Entry(entry.kind(), entry.created(), entry.key(),
                            entry.chain(), in.readInt(), entry.limits()));
                }
            }
            if (in.available() > 0) {
                if (in.readInt() != LIMITS_MAGIC) throw new IOException("bad limits");
                for (java.util.Map.Entry<String, Entry> e : mEntries.entrySet()) {
                    Entry entry = e.getValue();
                    if (entry.key() == null) continue;
                    e.setValue(new Entry(entry.kind(), entry.created(), entry.key(),
                            entry.chain(), entry.purposes(), KeyLimits.read(in)));
                }
            }
            if (in.available() > 0) {
                if (in.readInt() != AUTH_MAGIC) throw new IOException("bad authentication");
                for (java.util.Map.Entry<String, Entry> e : mEntries.entrySet()) {
                    Entry entry = e.getValue();
                    if (entry.key() == null) continue;
                    e.setValue(new Entry(entry.kind(), entry.created(), entry.key(),
                            entry.chain(), entry.purposes(),
                            entry.limits().readAuthentication(in)));
                }
            }
        } catch (IOException | GeneralSecurityException e) {
            // A damaged store loses its keys, as a wiped keystore does on Android.
            android.util.Log.w("AndroidKeystore", "Cannot read " + mFile + ", starting empty", e);
            mEntries.clear();
        }
    }

    private void save() {
        File tmp = new File(mFile.getPath() + ".tmp");
        try {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(mEntries.size());
            for (java.util.Map.Entry<String, Entry> e : mEntries.entrySet()) {
                Entry entry = e.getValue();
                out.writeUTF(e.getKey());
                out.writeByte(entry.kind());
                out.writeLong(entry.created());
                Key key = entry.key();
                out.writeUTF(key != null ? key.getAlgorithm() : "");
                byte[] material = key != null ? key.getEncoded() : new byte[0];
                out.writeInt(material.length);
                out.write(material);
                out.writeInt(entry.chain().length);
                for (Certificate cert : entry.chain()) {
                    byte[] der = cert.getEncoded();
                    out.writeInt(der.length);
                    out.write(der);
                }
            }
            out.writeInt(PURPOSES_MAGIC);
            for (Entry entry : mEntries.values()) out.writeInt(entry.purposes());
            out.writeInt(LIMITS_MAGIC);
            for (Entry entry : mEntries.values()) {
                if (entry.key() != null) entry.limits().write(out);
            }
            out.writeInt(AUTH_MAGIC);
            for (Entry entry : mEntries.values()) {
                if (entry.key() != null) entry.limits().writeAuthentication(out);
            }
            out.flush();
            SecretKeySpec sealing = sealingKey();
            byte[] content = bytes.toByteArray();
            if (sealing != null) content = seal(sealing, content);
            Files.write(tmp.toPath(), new byte[0]);
            tmp.setReadable(false, false);
            tmp.setWritable(false, false);
            tmp.setReadable(true, true);
            tmp.setWritable(true, true);
            Files.write(tmp.toPath(), content);
            Files.move(tmp.toPath(), mFile.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            mStamp = stamp();
        } catch (IOException | GeneralSecurityException e) {
            tmp.delete();
            throw new java.security.ProviderException("Cannot write " + mFile, e);
        }
    }
}
