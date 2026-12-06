package droiduin.security;

import android.security.keystore.WrappedKeyEntry;

import java.io.InputStream;
import java.io.OutputStream;
import java.security.Key;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.KeyStoreSpi;
import java.security.PrivateKey;
import java.security.UnrecoverableEntryException;
import java.security.cert.Certificate;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;

import javax.crypto.SecretKey;

/**
 * {@code KeyStore.getInstance("AndroidKeyStore")}: a view of the app's {@link Keystore}. As on
 * Android it is loaded with no stream and no password ({@code load(null)}), entries need no
 * password, and it cannot be stored to a stream (every change is saved at once).
 */
final class KeystoreSpi extends KeyStoreSpi {
    private static Keystore store() {
        return Keystore.get();
    }

    @Override
    public Key engineGetKey(String alias, char[] password) {
        Keystore.Entry e = store().entry(alias);
        return e != null ? e.key() : null;
    }

    @Override
    public Certificate[] engineGetCertificateChain(String alias) {
        Keystore.Entry e = store().entry(alias);
        return e != null && e.kind() == Keystore.PRIVATE ? e.chain().clone() : null;
    }

    @Override
    public Certificate engineGetCertificate(String alias) {
        Keystore.Entry e = store().entry(alias);
        return e != null && e.chain().length > 0 ? e.chain()[0] : null;
    }

    @Override
    public Date engineGetCreationDate(String alias) {
        Keystore.Entry e = store().entry(alias);
        return e != null ? new Date(e.created()) : null;
    }

    @Override
    public void engineSetKeyEntry(String alias, Key key, char[] password, Certificate[] chain)
            throws KeyStoreException {
        if (password != null && password.length > 0) {
            throw new KeyStoreException("entries cannot be protected with passwords");
        }
        if (key instanceof PrivateKey) {
            if (chain == null || chain.length == 0) {
                throw new KeyStoreException("a private key needs a certificate chain");
            }
            store().put(alias, new Keystore.Entry(Keystore.PRIVATE, System.currentTimeMillis(),
                    key, chain.clone()));
        } else if (key instanceof SecretKey) {
            if (key.getEncoded() == null) {
                throw new KeyStoreException("secret key " + key.getAlgorithm()
                        + " exposes no material to import");
            }
            store().put(alias, new Keystore.Entry(Keystore.SECRET, System.currentTimeMillis(),
                    key, new Certificate[0]));
        } else {
            throw new KeyStoreException("unsupported key type " + key);
        }
    }

    @Override
    public void engineSetKeyEntry(String alias, byte[] key, Certificate[] chain)
            throws KeyStoreException {
        throw new KeyStoreException("importing encoded keys is not supported");
    }

    @Override
    public void engineSetCertificateEntry(String alias, Certificate cert)
            throws KeyStoreException {
        if (cert == null) throw new NullPointerException("cert == null");
        Keystore.Entry e = store().entry(alias);
        if (e != null && e.kind() != Keystore.CERTIFICATE) {
            throw new KeyStoreException("entry exists and is not a trusted certificate");
        }
        store().put(alias, new Keystore.Entry(Keystore.CERTIFICATE, System.currentTimeMillis(),
                null, new Certificate[] {cert}));
    }

    @Override
    public void engineDeleteEntry(String alias) {
        store().remove(alias);
    }

    @Override
    public Enumeration<String> engineAliases() {
        return Collections.enumeration(store().aliases());
    }

    @Override
    public boolean engineContainsAlias(String alias) {
        return store().entry(alias) != null;
    }

    @Override
    public int engineSize() {
        return store().aliases().size();
    }

    @Override
    public boolean engineIsKeyEntry(String alias) {
        Keystore.Entry e = store().entry(alias);
        return e != null && e.kind() != Keystore.CERTIFICATE;
    }

    @Override
    public boolean engineIsCertificateEntry(String alias) {
        Keystore.Entry e = store().entry(alias);
        return e != null && e.kind() == Keystore.CERTIFICATE;
    }

    @Override
    public String engineGetCertificateAlias(Certificate cert) {
        if (cert == null) return null;
        String keyAlias = null;
        for (String alias : store().aliases()) {
            Keystore.Entry e = store().entry(alias);
            if (e == null || e.chain().length == 0 || !cert.equals(e.chain()[0])) continue;
            // Android prefers a trusted certificate entry over a key entry's certificate.
            if (e.kind() == Keystore.CERTIFICATE) return alias;
            if (keyAlias == null) keyAlias = alias;
        }
        return keyAlias;
    }

    /** Entries need no password: {@code getEntry(alias, null)} is how Android apps read them. */
    @Override
    public KeyStore.Entry engineGetEntry(String alias, KeyStore.ProtectionParameter protParam)
            throws UnrecoverableEntryException {
        Keystore.Entry e = store().entry(alias);
        if (e == null) return null;
        return switch (e.kind()) {
            case Keystore.PRIVATE -> new KeyStore.PrivateKeyEntry((PrivateKey) e.key(),
                    e.chain().clone());
            case Keystore.SECRET -> new KeyStore.SecretKeyEntry((SecretKey) e.key());
            default -> new KeyStore.TrustedCertificateEntry(e.chain()[0]);
        };
    }

    /**
     * Imports an entry; the protection ({@code KeyProtection} on Android) is not enforced. A
     * {@link WrappedKeyEntry} is unwrapped with a key already in the store
     * ({@link WrappedKeyImport}).
     */
    @Override
    public void engineSetEntry(String alias, KeyStore.Entry entry,
            KeyStore.ProtectionParameter protParam) throws KeyStoreException {
        if (entry == null) {
            throw new KeyStoreException("entry == null");
        }
        if (entry instanceof KeyStore.TrustedCertificateEntry t) {
            // setEntry replaces any entry, where setCertificateEntry keeps a key entry.
            engineDeleteEntry(alias);
            engineSetCertificateEntry(alias, t.getTrustedCertificate());
        } else if (entry instanceof KeyStore.PrivateKeyEntry p) {
            engineSetKeyEntry(alias, p.getPrivateKey(), null, p.getCertificateChain());
        } else if (entry instanceof KeyStore.SecretKeyEntry s) {
            engineSetKeyEntry(alias, s.getSecretKey(), null, null);
        } else if (entry instanceof WrappedKeyEntry w) {
            WrappedKeyImport.importEntry(alias, w, protParam);
        } else {
            throw new KeyStoreException("Entry must be a PrivateKeyEntry, SecretKeyEntry, "
                    + "WrappedKeyEntry or TrustedCertificateEntry; was " + entry);
        }
    }

    @Override
    public void engineStore(OutputStream stream, char[] password) {
        throw new UnsupportedOperationException("Can not serialize AndroidKeyStore to OutputStream");
    }

    @Override
    public void engineLoad(InputStream stream, char[] password) {
        if (stream != null) {
            throw new IllegalArgumentException("InputStream not supported");
        }
        if (password != null) {
            throw new IllegalArgumentException("password not supported");
        }
    }

    @Override
    public void engineLoad(KeyStore.LoadStoreParameter param) {
        if (param != null) {
            throw new IllegalArgumentException("Unsupported param type: " + param.getClass());
        }
    }
}
