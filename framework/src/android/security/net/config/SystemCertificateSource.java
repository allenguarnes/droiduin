/*
 * Copyright (C) 2015 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/security/net/config/SystemCertificateSource.java @ android-15.0.0_r36
package android.security.net.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.KeyStoreException;

/**
 * {@link CertificateSource} based on the system trusted CA store: Android reads
 * {@code /system/etc/security/cacerts}, Droiduin the same certificates {@code AndroidCAStore}
 * offers (the host's CA bundle, {@code droiduin.security.CaStoreProvider}), or the JDK's own
 * trust store on a host without a bundle. Read when first needed.
 */
public final class SystemCertificateSource extends KeyStoreCertificateSource {
    private static class NoPreloadHolder {
        private static final SystemCertificateSource INSTANCE = new SystemCertificateSource();
    }

    private SystemCertificateSource() {
        super(null);
    }

    public static SystemCertificateSource getInstance() {
        return NoPreloadHolder.INSTANCE;
    }

    @Override
    KeyStore keyStore() throws KeyStoreException {
        try {
            KeyStore store = KeyStore.getInstance("AndroidCAStore");
            store.load(null, null);
            if (store.size() > 0) {
                return store;
            }
            Path jdk = Path.of(System.getProperty("java.home"), "lib", "security", "cacerts");
            store = KeyStore.getInstance(KeyStore.getDefaultType());
            try (InputStream in = Files.newInputStream(jdk)) {
                store.load(in, null);
            }
            return store;
        } catch (GeneralSecurityException | IOException e) {
            throw new KeyStoreException("Cannot read the system CA certificates", e);
        }
    }
}
