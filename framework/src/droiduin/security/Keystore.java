package droiduin.security;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import javax.crypto.spec.SecretKeySpec;

/**
 * The app's Android Keystore: the keys and certificates it generated or imported under an
 * alias, kept in {@code <data dir>/.droiduin_keystore} (mode 0600, so clearing the app's data
 * drops them, as on Android). Android keeps such keys in secure hardware and never hands out
 * their material; here they are ordinary JCA keys, protected only by the file's mode and the
 * sandbox, and the JDK's providers run the ciphers and signatures on them. Every process of
 * the app shares the file: a change made by another process is read back at the next access.
 *
 * <p>File format (big-endian): magic {@code DKS1}, entry count, then per entry: alias (UTF),
 * kind (1 private key, 2 secret key, 3 trusted certificate), creation time (ms), key
 * algorithm (UTF, empty for a certificate), key bytes (int length + PKCS#8 or raw bytes) and
 * the certificate chain (count, then each X.509 DER with its length). After the entries: magic
 * {@code PURP} and each entry's purposes, in the same order. Files written before purposes were
 * kept end without that part; their keys are authorized for any purpose.
 */
final class Keystore {
    static final int PRIVATE = 1;
    static final int SECRET = 2;
    static final int CERTIFICATE = 3;

    /** Purposes of a key stored before they were kept: every purpose bit. */
    static final int ANY_PURPOSE = -1;

    private static final int MAGIC = 0x444b5331; // "DKS1"
    private static final int PURPOSES_MAGIC = 0x50555250; // "PURP"

    /**
     * One alias's entry; the key is null for a trusted certificate. {@code purposes} are the
     * {@code KeyProperties.PURPOSE_*} bits the key is authorized for (0 for a certificate).
     * Only key import checks them ({@link WrappedKeyImport}): the JDK's ciphers don't.
     */
    record Entry(int kind, long created, Key key, Certificate[] chain, int purposes) {
    }

    private static Keystore sInstance;

    private final File mFile;
    private final LinkedHashMap<String, Entry> mEntries = new LinkedHashMap<>();
    private long mStamp = Long.MIN_VALUE;

    private Keystore(File file) {
        mFile = file;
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

    /** Reads the file again when another process (or nothing yet) wrote it. */
    private void refresh() {
        long stamp = stamp();
        if (stamp == mStamp) return;
        mEntries.clear();
        mStamp = stamp;
        if (stamp == -1) return;
        try (DataInputStream in = new DataInputStream(
                new ByteArrayInputStream(Files.readAllBytes(mFile.toPath())))) {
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
                mEntries.put(alias, new Entry(kind, created, key, chain, ANY_PURPOSE));
            }
            if (in.available() > 0) {
                if (in.readInt() != PURPOSES_MAGIC) throw new IOException("bad purposes");
                for (java.util.Map.Entry<String, Entry> e : mEntries.entrySet()) {
                    Entry entry = e.getValue();
                    e.setValue(new Entry(entry.kind(), entry.created(), entry.key(),
                            entry.chain(), in.readInt()));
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
            out.flush();
            Files.write(tmp.toPath(), new byte[0]);
            tmp.setReadable(false, false);
            tmp.setWritable(false, false);
            tmp.setReadable(true, true);
            tmp.setWritable(true, true);
            Files.write(tmp.toPath(), bytes.toByteArray());
            Files.move(tmp.toPath(), mFile.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            mStamp = stamp();
        } catch (IOException | GeneralSecurityException e) {
            tmp.delete();
            throw new java.security.ProviderException("Cannot write " + mFile, e);
        }
    }
}
