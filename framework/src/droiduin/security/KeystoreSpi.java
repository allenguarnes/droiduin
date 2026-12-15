package droiduin.security;

import android.security.KeyStoreParameter;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;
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
        if (key instanceof PrivateKey p) {
            setPrivateKey(alias, p, chain, null);
        } else if (key instanceof SecretKey s) {
            setSecretKey(alias, s, null);
        } else {
            throw new KeyStoreException("Only PrivateKey and SecretKey are supported");
        }
    }

    private static void setPrivateKey(String alias, PrivateKey key, Certificate[] chain,
            KeyStore.ProtectionParameter param) throws KeyStoreException {
        if (param != null && !(param instanceof KeyProtection)
                && !(param instanceof KeyStoreParameter)) {
            throw new KeyStoreException("Unsupported protection parameter class:"
                    + param.getClass().getName() + ". Supported: "
                    + KeyProtection.class.getName() + ", " + KeyStoreParameter.class.getName());
        }
        if (chain == null || chain.length == 0) {
            throw new KeyStoreException("Must supply at least one Certificate with PrivateKey");
        }
        int purposes;
        if (param instanceof KeyProtection protection) {
            purposes = protection.getPurposes();
        } else if (holds(alias, key)) {
            // A new certificate chain for a key of the store: its authorizations stay.
            purposes = store().entry(alias).purposes();
        } else {
            // AOSP's getLegacyKeyProtectionParameter.
            purposes = KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY;
            if (KeyProperties.KEY_ALGORITHM_RSA.equalsIgnoreCase(key.getAlgorithm())) {
                purposes |= KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT;
            }
        }
        store().put(alias, new Keystore.Entry(Keystore.PRIVATE, System.currentTimeMillis(), key,
                chain.clone(), purposes));
    }

    private static void setSecretKey(String alias, SecretKey key,
            KeyStore.ProtectionParameter param) throws KeyStoreException {
        if (param != null && !(param instanceof KeyProtection)) {
            throw new KeyStoreException("Unsupported protection parameter class: "
                    + param.getClass().getName() + ". Supported: "
                    + KeyProtection.class.getName());
        }
        if (param == null) {
            if (holds(alias, key)) return; // already stored here, as AOSP
            throw new KeyStoreException(
                    "Protection parameters must be specified when importing a symmetric key");
        }
        if (key.getEncoded() == null) {
            throw new KeyStoreException(
                    "Only secret keys that export their key material are supported");
        }
        store().put(alias, new Keystore.Entry(Keystore.SECRET, System.currentTimeMillis(), key,
                new Certificate[0], ((KeyProtection) param).getPurposes()));
    }

    /** Whether {@code key} is the key stored under {@code alias}. */
    private static boolean holds(String alias, Key key) {
        Keystore.Entry e = store().entry(alias);
        return e != null && key.equals(e.key());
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
                null, new Certificate[] {cert}, 0));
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
     * Imports an entry. Of its {@link KeyProtection} only the purposes are kept; the JDK's
     * ciphers enforce none of it. A {@link WrappedKeyEntry} is unwrapped with a key already in
     * the store ({@link WrappedKeyImport}).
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
            setPrivateKey(alias, p.getPrivateKey(), p.getCertificateChain(), protParam);
        } else if (entry instanceof KeyStore.SecretKeyEntry s) {
            setSecretKey(alias, s.getSecretKey(), protParam);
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
